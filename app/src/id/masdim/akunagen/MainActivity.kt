package id.masdim.akunagen

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Muse Agent — Tahap 6: pemakaian harian banyak akun (penanda dibuka
 * hari ini, periksa akun berikutnya, pindah akun dari bilah atas),
 * pengingat lembut kunci aplikasi, dan ringkasan kelulusan uji untuk
 * akhir masa pengamatan; di atas Tahap 5 (logo maskot krem, panel
 * periksa kesiapan, catatan pengamatan harian, diagnostik lokal).
 *
 * Aplikasi pribadi tidak resmi. Hanya membuka muse.ai dalam profil
 * WebView terpisah per akun (API multi-profil AndroidX WebKit).
 *
 * Yang sengaja TIDAK ada (rencana v2 Bagian 1.5): auto-approve kartu izin,
 * impor/ekspor cookie, backup sesi, WebDAV/sinkronisasi, proxy/VPN,
 * broadcast, pengiriman otomatis, polling, rotasi akun, pemalsuan
 * user-agent/timezone/bahasa, aksesibilitas, overlay, JavaScript bridge,
 * penyuntikan skrip, pembacaan isi chat/kredensial, analitik, dan
 * pembaruan otomatis. Metadata lokal hanya label, UUID profil, dan waktu
 * terakhir dibuka; sesi login hanya hidup di profil WebView masing-masing.
 */
class MainActivity : Activity() {

    private data class Account(val label: String, val profileUuid: String, var lastOpened: Long)

    private data class PendingDownload(
        val url: String,
        val userAgent: String?,
        val mimeType: String?,
        val fileName: String,
        val accountUuid: String
    )

    private val prefs by lazy { getSharedPreferences("akun_agen", Context.MODE_PRIVATE) }
    private val accounts = mutableListOf<Account>()

    private var root: FrameLayout? = null
    private var webView: WebView? = null
    private var webViewAccountUuid: String? = null
    private var currentAccount: Account? = null
    private var progressBar: ProgressBar? = null

    private val popupWebViews = mutableListOf<WebView>()
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingDownload: PendingDownload? = null

    private var unlocked = false

    // Diagnostik login: hanya nama host dan kode error, TANPA jalur URL,
    // query, kode login, atau isi halaman (rencana v2 Bagian 3).
    private val diagEvents = ArrayDeque<String>()
    private fun diag(event: String) {
        diagEvents.addLast(event)
        while (diagEvents.size > 30) diagEvents.removeFirst()
        // Tahap 5: diagnostik disimpan lokal di HP (tetap hanya host
        // dan kode error) supaya tidak hilang bila aplikasi ditutup
        // sebelum pengguna sempat menyalinnya. Tidak dikirim ke mana
        // pun; bisa dihapus dari dialog Diagnostik.
        try {
            prefs.edit()
                .putString("diagnostics", diagEvents.joinToString("\n"))
                .apply()
        } catch (e: Exception) {
            // Diagnostik gagal disimpan tidak boleh mengganggu aplikasi.
        }
    }

    private fun loadDiagnostics() {
        val raw = prefs.getString("diagnostics", "") ?: ""
        raw.split("\n").filter { it.isNotBlank() }.takeLast(30)
            .forEach { diagEvents.addLast(it) }
    }
    private var unlockInFlight = false
    private var pausedAt = 0L

    companion object {
        private const val REQ_FILE_CHOOSER = 1001
        private const val REQ_DOWNLOAD_SAF = 1002
        private const val REQ_UNLOCK = 1003
        private const val REQ_EXPORT_ACCOUNTS = 1004
        private const val REQ_IMPORT_ACCOUNTS = 1005
        private const val MAX_ACCOUNTS = 20
        private const val MAX_LABEL_CHARS = 40
        private const val MAX_IMPORT_BYTES = 64 * 1024
        private const val MAX_DOWNLOAD_BYTES = 200L * 1024 * 1024
        private const val RELOCK_AFTER_MS = 2L * 60 * 1000

        // Daftar domain eksplisit (rencana v2 Bagian 1.4). Navigasi utama
        // hanya ke muse.ai dan keluarga domain autentikasi Meta. Domain
        // lain dibuka di browser sistem.
        // Login Google TIDAK diakali: bila muse.ai mengarahkan ke Google
        // dan Google menolak WebView, itu batas yang diterima rencana.
        //
        // Perbaikan 27 Des 2026 (gejala: sesudah kode login dikonfirmasi,
        // pengguna dialihkan ke luar aplikasi): daftar host persis
        // sebelumnya tidak memuat subdomain autentikasi Meta yang
        // bervariasi (auth./accounts./www. dan sejenisnya), sehingga
        // pengalihan sesudah kode dilempar aplikasi sendiri ke
        // browser/aplikasi sistem dan sesi tidak kembali ke profil.
        // Karena itu yang diizinkan adalah keluarga domain autentikasi
        // Meta yang disebut eksplisit di bawah ini beserta subdomainnya,
        // bukan pola bebas: tetap tidak ada domain lain yang boleh
        // memuat halaman di dalam profil akun.
        private val AUTH_HOST_FAMILIES = listOf(
            "meta.com", "meta.ai", "facebook.com", "instagram.com"
        )
        private val AUTH_HOSTS_EXACT = setOf("accounts.google.com")

        private fun isMuseHost(host: String?): Boolean {
            val h = host?.lowercase(Locale.ROOT) ?: return false
            return h == "muse.ai" || h.endsWith(".muse.ai")
        }

        private fun isAllowedHost(host: String?): Boolean {
            val h = host?.lowercase(Locale.ROOT) ?: return false
            if (isMuseHost(h) || h in AUTH_HOSTS_EXACT) return true
            return AUTH_HOST_FAMILIES.any { h == it || h.endsWith(".$it") }
        }
    }


    // Palet monokrom redup: abu-abu muda, teks hitam, aksen seperlunya.
    // Warna terang menyilaukan mata pengguna, jadi tidak ada warna mencolok.
    // Mode gelap mengikuti sistem.
    private data class Palette(
        val bg: Int, val card: Int, val border: Int,
        val text: Int, val secondary: Int, val ink: Int, val onInk: Int
    )

    private fun palette(): Palette {
        val night = (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        return if (night) Palette(
            bg = Color.rgb(23, 23, 23), card = Color.rgb(35, 35, 35),
            border = Color.rgb(51, 51, 51), text = Color.rgb(240, 240, 236),
            secondary = Color.rgb(166, 166, 160), ink = Color.rgb(216, 216, 210),
            onInk = Color.rgb(23, 23, 23)
        ) else Palette(
            bg = Color.rgb(233, 233, 230), card = Color.rgb(246, 246, 243),
            border = Color.rgb(216, 216, 210), text = Color.rgb(27, 27, 26),
            secondary = Color.rgb(110, 110, 106), ink = Color.rgb(42, 42, 40),
            onInk = Color.rgb(246, 246, 243)
        )
    }

    private fun appVersion(): String = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName ?: "-"
    } catch (e: Exception) { "-" }

    // ------------------------------------------------------------------
    // Siklus hidup
    // ------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadDiagnostics()
        loadAccounts()
        root = FrameLayout(this).apply {
            setBackgroundColor(palette().bg)
            // Android 15 (targetSdk 35) memaksa edge-to-edge: tanpa ini
            // bilah atas aplikasi bertumpuk jam/ikon status dan isi
            // halaman menempel di bawahnya. Padding inset diterapkan di
            // root supaya berlaku untuk SEMUA layar (daftar, terkunci,
            // dan WebView akun).
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false)
            }
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(
                        WindowInsets.Type.statusBars() or
                            WindowInsets.Type.navigationBars() or
                            WindowInsets.Type.displayCutout()
                    )
                    val ime = insets.getInsets(WindowInsets.Type.ime())
                    v.setPadding(
                        bars.left, bars.top, bars.right,
                        maxOf(bars.bottom, ime.bottom)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(
                        insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom
                    )
                }
                insets
            }
        }
        setContentView(root)
        if (lockEnabled() && keyguardSecure()) {
            showLocked()
            requestUnlock()
        } else {
            unlocked = true
            showAccountList()
        }
    }

    override fun onPause() {
        super.onPause()
        pausedAt = System.currentTimeMillis()
        webView?.onPause()
        flushCurrentCookies()
    }

    // Cookie sesi ditulis ke profil segera saat aplikasi ke latar,
    // jangan menunggu halaman selesai dimuat atau aplikasi ditutup.
    private fun flushCurrentCookies() {
        val uuid = webViewAccountUuid ?: return
        try {
            ProfileStore.getInstance().getProfile(uuid)?.cookieManager?.flush()
        } catch (e: Exception) {
            // Profil mungkin sedang dihapus; tidak ada yang perlu dilakukan.
        }
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        if (unlocked && lockEnabled() && keyguardSecure() && pausedAt > 0 &&
            System.currentTimeMillis() - pausedAt > RELOCK_AFTER_MS
        ) {
            unlocked = false
            showLocked()
            requestUnlock()
        }
    }

    override fun onDestroy() {
        destroyWebView()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val wv = webView
        if (currentAccount != null && wv != null && wv.parent != null) {
            if (wv.canGoBack()) wv.goBack() else showAccountList()
        } else {
            super.onBackPressed()
        }
    }

    // ------------------------------------------------------------------
    // Kunci aplikasi: konfirmasi kredensial perangkat (PIN/pola/biometrik
    // layar kunci). Tanpa izin tambahan, tanpa menyimpan PIN sendiri.
    // ------------------------------------------------------------------

    private fun lockEnabled(): Boolean = prefs.getBoolean("lock_enabled", true)

    private fun keyguardSecure(): Boolean {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return km.isKeyguardSecure
    }

    private fun showLocked() {
        val pal = palette()
        val layout = column(padding = 32).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(pal.bg)
        }
        layout.addView(Spacer(dp(72)))
        layout.addView(appIcon(dp(76)).apply {
            layoutParams = LinearLayout.LayoutParams(dp(76), dp(76)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        layout.addView(TextView(this).apply {
            text = "Muse Agent"
            textSize = 24f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(8))
        })
        layout.addView(TextView(this).apply {
            text = "Aplikasi terkunci. Buka dengan PIN, pola, atau biometrik layar kunci HP."
            textSize = 15f
            setTextColor(pal.secondary)
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), dp(24))
        })
        layout.addView(primaryButton("Buka kunci") { requestUnlock() })
        setRoot(layout)
    }

    private fun requestUnlock() {
        if (unlockInFlight) return
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        @Suppress("DEPRECATION")
        val intent = km.createConfirmDeviceCredentialIntent(
            "Buka Muse Agent",
            "Konfirmasi untuk melihat daftar akun agen"
        )
        if (intent == null) {
            unlocked = true
            showAccountList()
            return
        }
        unlockInFlight = true
        startActivityForResult(intent, REQ_UNLOCK)
    }

    // ------------------------------------------------------------------
    // Data akun (metadata saja: label, UUID profil, terakhir dibuka)
    // ------------------------------------------------------------------

    private fun loadAccounts() {
        accounts.clear()
        val raw = prefs.getString("accounts", "[]") ?: "[]"
        // Audit Tahap 4: satu entri rusak tidak boleh menghapus seluruh
        // daftar. Entri tanpa label/UUID sah dilewati, UUID ganda
        // dilewati (dua label tidak boleh menunjuk profil yang sama),
        // dan label dibersihkan dari karakter kontrol.
        val seenUuid = mutableSetOf<String>()
        val seenLabel = mutableSetOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until minOf(arr.length(), MAX_ACCOUNTS)) {
                val o = arr.optJSONObject(i) ?: continue
                val label = cleanLabel(o.optString("label"))
                val uuid = o.optString("uuid")
                val uuidOk = try {
                    UUID.fromString(uuid).toString() == uuid.lowercase(Locale.ROOT)
                } catch (e: Exception) {
                    false
                }
                if (label.isEmpty() || !uuidOk || !seenUuid.add(uuid) ||
                    !seenLabel.add(label.lowercase(Locale.ROOT))
                ) continue
                accounts.add(Account(label, uuid, o.optLong("last", 0L).coerceAtLeast(0L)))
            }
        } catch (e: Exception) {
            // Metadata rusak total: mulai kosong. Profil WebView lama
            // tidak disentuh.
            accounts.clear()
        }
    }

    private fun cleanLabel(raw: String?): String =
        (raw ?: "").replace(Regex("[\\p{Cntrl}]"), " ")
            .trim().replace(Regex("\\s+"), " ").take(MAX_LABEL_CHARS)

    private fun labelTaken(label: String, exceptUuid: String? = null): Boolean =
        accounts.any {
            it.profileUuid != exceptUuid &&
                it.label.equals(label, ignoreCase = true)
        }

    private fun saveAccounts() {
        val arr = JSONArray()
        for (a in accounts) {
            arr.put(JSONObject().put("label", a.label).put("uuid", a.profileUuid).put("last", a.lastOpened))
        }
        // commit, bukan apply: metadata kecil ini tidak boleh hilang
        // bila proses dimatikan sesaat sesudah perubahan.
        prefs.edit().putString("accounts", arr.toString()).commit()
    }

    private fun multiProfileSupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    // ------------------------------------------------------------------
    // Layar daftar akun
    // ------------------------------------------------------------------

    private fun showAccountList() {
        currentAccount = null
        webView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val pal = palette()

        val layout = column(padding = 20).apply { setBackgroundColor(pal.bg) }

        // Kepala layar: logo maskot + judul, bersih tanpa teks ramai.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(4))
        }
        header.addView(appIcon(dp(44)).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        })
        val headerText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        headerText.addView(TextView(this).apply {
            text = "Muse Agent"
            textSize = 23f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
        })
        headerText.addView(TextView(this).apply {
            text = "Pengalih akun muse.ai, profil terpisah"
            textSize = 13f
            setTextColor(pal.secondary)
        })
        header.addView(headerText)
        layout.addView(header)
        layout.addView(Spacer(dp(14)))

        if (!multiProfileSupported()) {
            layout.addView(infoCard(
                "HP ini tidak mendukung profil WebView terpisah (MULTI_PROFILE), " +
                    "jadi aplikasi menolak membuat akun. Tanpa profil terpisah, sesi " +
                    "antar-akun bisa tercampur. Coba perbarui Android System WebView " +
                    "dari Play Store, lalu buka lagi aplikasi ini."
            ))
            layout.addView(footerNote())
            setRoot(scroll(layout))
            return
        }

        if (accounts.isEmpty()) {
            layout.addView(infoCard(
                "Belum ada akun. Tambahkan akun agen sekunder satu per satu " +
                    "BUKAN akun utama. " +
                    "Akun utama tetap di aplikasi resmi."
            ))
        }

        if (accounts.isNotEmpty()) {
            val staleCount = accounts.count {
                it.lastOpened > 0 &&
                    System.currentTimeMillis() - it.lastOpened > 3L * 86_400_000L
            }
            val neverCount = accounts.count { it.lastOpened <= 0L }
            val openedTodayCount = accounts.count { openedToday(it) }
            val summary = buildString {
                append("${accounts.size} akun agen sekunder")
                append(" • $openedTodayCount dari ${accounts.size} dibuka hari ini")
                if (neverCount > 0) append(" • $neverCount belum pernah dibuka")
                if (staleCount > 0) append(" • $staleCount belum diperiksa >3 hari")
            }
            layout.addView(TextView(this).apply {
                text = summary
                textSize = 13f
                setTextColor(pal.secondary)
                setPadding(dp(4), 0, dp(4), dp(10))
            })
            // Putaran pemeriksaan harian (Tahap 6): satu ketuk membuka
            // akun yang paling lama belum dibuka hari ini, supaya
            // memeriksa enam akun tidak perlu mengingat urutan.
            // Ini hanya membuka akun pilihan pengguna; aplikasi tidak
            // membuka akun sendiri dan tidak menghubungi muse.ai
            // di latar belakang.
            val nextToCheck = accounts.filter { !openedToday(it) }
                .minByOrNull { it.lastOpened }
            if (nextToCheck != null) {
                layout.addView(primaryButton(
                    "Periksa berikutnya: ${nextToCheck.label}"
                ) { openAccount(nextToCheck) })
            } else if (todayKey() !in observationCheckDays()) {
                layout.addView(primaryButton(
                    "Semua akun dibuka hari ini — tandai pengamatan"
                ) { confirmMarkObservation() })
            }
        }

        // Pengingat lembut kunci aplikasi (Tahap 6): kunci masih mati
        // padahal layar kunci HP aman. Ditampilkan sebagai kartu
        // tenang yang bisa ditunda 3 hari, tidak memaksa dan tidak
        // menghalangi pemakaian. Enam sesi agen di satu aplikasi
        // memang lebih aman di belakang PIN/pola/biometrik.
        if (accounts.isNotEmpty() && !lockEnabled() && keyguardSecure() &&
            System.currentTimeMillis() >
            prefs.getLong("lock_reminder_snooze_until", 0L)
        ) {
            layout.addView(lockReminderCard())
        }

        for (account in accounts) {
            layout.addView(accountCard(account))
        }

        layout.addView(primaryButton("Tambah akun") { askAddAccount() })

        // Pengaturan ringkas dalam satu kartu.
        layout.addView(sectionTitle("Pengaturan"))
        val settingsCard = cardLayout()
        val lockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        val lockTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        lockTexts.addView(TextView(this).apply {
            text = "Kunci aplikasi"
            textSize = 16f
            setTextColor(pal.text)
        })
        lockTexts.addView(TextView(this).apply {
            text = "PIN/pola/biometrik layar kunci"
            textSize = 13f
            setTextColor(pal.secondary)
        })
        lockRow.addView(lockTexts)
        lockRow.addView(Switch(this).apply {
            isChecked = lockEnabled()
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("lock_enabled", checked).apply()
                if (checked && !keyguardSecure()) {
                    toast("Layar kunci HP belum aman. Atur PIN/pola di pengaturan HP dulu.")
                }
            }
        })
        settingsCard.addView(lockRow)
        settingsCard.addView(divider())
        val aboutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            isClickable = true
            isFocusable = true
            foreground = ripple()
            setOnClickListener { showAbout() }
        }
        aboutRow.addView(TextView(this).apply {
            text = "Tentang"
            textSize = 16f
            setTextColor(pal.text)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        aboutRow.addView(TextView(this).apply {
            text = "versi " + appVersion() + "  ›"
            textSize = 13f
            setTextColor(pal.secondary)
        })
        settingsCard.addView(aboutRow)
        settingsCard.addView(divider())
        settingsCard.addView(observationRow())
        settingsCard.addView(divider())
        settingsCard.addView(observationNoteRow())
        settingsCard.addView(divider())
        settingsCard.addView(settingsRow(
            "Periksa kesiapan",
            "Profil terpisah, WebView, kunci, dan masa pengamatan"
        ) { showReadiness() })
        settingsCard.addView(divider())
        settingsCard.addView(settingsRow(
            "Ringkasan kelulusan uji",
            graduationSubtitle()
        ) { showGraduation() })
        settingsCard.addView(divider())
        settingsCard.addView(settingsRow(
            "Cadangan daftar akun",
            "Simpan/pulihkan nama dan urutan akun, tanpa sesi login"
        ) { showAccountBackup() })
        settingsCard.addView(divider())
        settingsCard.addView(settingsRow(
            "Kriteria berhenti",
            "Tanda untuk berhenti dan kembali ke aplikasi resmi"
        ) { showStopCriteria() })
        layout.addView(settingsCard)

        if (!keyguardSecure()) {
            layout.addView(infoCard(
                "Layar kunci HP belum memakai PIN/pola/biometrik, jadi kunci " +
                    "aplikasi tidak bisa bekerja. Atur kunci layar di pengaturan HP."
            ))
        }

        layout.addView(footerNote())
        setRoot(scroll(layout))
    }


    // Baris pengaturan yang bisa diketuk: judul + keterangan kecil.
    private fun settingsRow(title: String, subtitle: String, onClick: () -> Unit): View {
        val pal = palette()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            isClickable = true
            isFocusable = true
            foreground = ripple()
            setOnClickListener { onClick() }
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(pal.text)
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            textSize = 13f
            setTextColor(pal.secondary)
        })
        row.addView(texts)
        row.addView(TextView(this).apply {
            text = "›"
            textSize = 18f
            setTextColor(pal.secondary)
        })
        return row
    }

    // Tahap 3 (rencana v2 Bagian 9): masa pengamatan sekitar satu pekan
    // pemakaian normal sesudah akun selebihnya ditambah satu per satu.
    // Penanda ini murni lokal (tanggal mulai di SharedPreferences),
    // tidak menghubungi muse.ai dan bukan polling.
    private fun observationRow(): View {
        val start = prefs.getLong("observation_start", 0L)
        return if (start <= 0L) {
            settingsRow(
                "Masa pengamatan Tahap 3",
                "Belum dimulai. Ketuk untuk memulai hitungan ±7 hari"
            ) {
                prefs.edit()
                    .putLong("observation_start", System.currentTimeMillis())
                    .apply()
                toast("Masa pengamatan dimulai. Pakai wajar, tambah akun satu per satu.")
                showAccountList()
            }
        } else {
            val day = (((System.currentTimeMillis() - start) / 86_400_000L)
                .toInt() + 1).coerceAtLeast(1)
            val subtitle = if (day <= 7) {
                "Hari ke-$day dari ±7 hari, mulai " + formatLastOpened(start)
            } else {
                "Sudah $day hari sejak " + formatLastOpened(start) +
                    ". Nilai hasilnya; Muse Switcher boleh dihapus bila lolos"
            }
            settingsRow("Masa pengamatan Tahap 3", subtitle) {
                AlertDialog.Builder(this)
                    .setTitle("Masa pengamatan Tahap 3")
                    .setMessage(
                        "Selama ±7 hari pemakaian normal, perhatikan: " +
                            "verifikasi berulang yang tidak wajar, sesi yang " +
                            "sering berakhir sendiri, atau tanda pembatasan " +
                            "lain. Tambah akun sekunder satu per satu dengan " +
                            "jeda, bukan sekaligus. Muse Switcher jangan " +
                            "dihapus sampai masa ini lolos."
                    )
                    .setPositiveButton("Tutup", null)
                    .setNegativeButton("Ulangi hitungan") { _, _ ->
                        prefs.edit()
                            .putLong("observation_start", System.currentTimeMillis())
                            .apply()
                        showAccountList()
                    }
                    .show()
            }
        }
    }

    // Catatan pengamatan harian (Tahap 5): pengguna menandai hari ia
    // sudah memeriksa akun-akunnya selama masa pengamatan Tahap 3.
    // Murni catatan lokal tanggal; aplikasi tidak menghubungi
    // muse.ai, tidak membuka akun, dan tidak polling.
    private fun observationCheckDays(): List<String> =
        (prefs.getString("observation_check_days", "") ?: "")
            .split(",").filter { it.isNotBlank() }

    private fun todayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    // Penanda dibuka hari ini (Tahap 6), dari waktu terakhir dibuka
    // lokal saja. Bukan status dari server dan bukan bukti isi akun
    // sudah diperiksa; itu tetap penilaian pengguna sendiri.
    private fun openedToday(account: Account): Boolean {
        if (account.lastOpened <= 0L) return false
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return fmt.format(Date(account.lastOpened)) == fmt.format(Date())
    }

    // Kartu pengingat lembut kunci aplikasi. "Nanti saja" menunda
    // pengingat 3 hari; kunci tidak pernah dinyalakan tanpa ketukan
    // pengguna sendiri.
    private fun lockReminderCard(): View {
        val pal = palette()
        val card = cardLayout()
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(4))
        }
        texts.addView(TextView(this).apply {
            text = "Kunci aplikasi belum menyala"
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
        })
        texts.addView(TextView(this).apply {
            text = "Sesi agen ada di aplikasi ini. Menyalakan kunci " +
                "melindunginya dengan PIN/pola/biometrik layar kunci HP " +
                "bila HP berpindah tangan. Tidak wajib sekarang."
            textSize = 13f
            setTextColor(pal.secondary)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(4), 0, dp(8))
        })
        card.addView(texts)
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(dp(12), 0, dp(12), dp(10))
        }
        buttons.addView(Button(this).apply {
            text = "Nanti saja"
            isAllCaps = false
            textSize = 15f
            setTextColor(pal.secondary)
            background = null
            stateListAnimator = null
            setOnClickListener {
                prefs.edit().putLong(
                    "lock_reminder_snooze_until",
                    System.currentTimeMillis() + 3L * 86_400_000L
                ).apply()
                toast("Pengingat kunci ditunda 3 hari.")
                showAccountList()
            }
        })
        buttons.addView(Button(this).apply {
            text = "Nyalakan kunci"
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
            background = null
            stateListAnimator = null
            setOnClickListener {
                prefs.edit().putBoolean("lock_enabled", true).apply()
                toast(
                    "Kunci aplikasi menyala. Aplikasi terkunci otomatis " +
                        "sesudah 2 menit di latar belakang."
                )
                showAccountList()
            }
        })
        card.addView(buttons)
        return card
    }

    // Konfirmasi menandai catatan pengamatan hari ini, dipakai tombol
    // putaran harian dan baris Catatan pengamatan. Menandai tetap
    // keputusan pengguna sesudah memeriksa, bukan otomatis karena
    // akun pernah dibuka.
    private fun confirmMarkObservation() {
        val started = prefs.getLong("observation_start", 0L) > 0L
        val alreadyToday = todayKey() in observationCheckDays()
        AlertDialog.Builder(this)
            .setTitle("Catatan pengamatan")
            .setMessage(
                "Tandai hari ini bila akun-akun sudah diperiksa: sesi " +
                    "masih hidup, tidak ada verifikasi berulang yang " +
                    "tidak wajar, dan tidak ada tanda pembatasan. " +
                    "Catatan ini hanya tanggal di HP ini; aplikasi " +
                    "tidak menghubungi muse.ai." +
                    when {
                        alreadyToday -> "\n\nHari ini sudah ditandai."
                        !started -> "\n\nMasa pengamatan belum dimulai; " +
                            "menandai hari ini sekalian memulainya."
                        else -> ""
                    }
            )
            .setPositiveButton(
                if (alreadyToday) "Tutup" else "Tandai hari ini"
            ) { _, _ ->
                if (!alreadyToday) {
                    if (!started) {
                        prefs.edit()
                            .putLong("observation_start", System.currentTimeMillis())
                            .apply()
                    }
                    if (markObservationChecked()) {
                        toast("Hari ini ditandai sudah diperiksa.")
                    }
                    showAccountList()
                }
            }
            .setNegativeButton(if (alreadyToday) null else "Batal", null)
            .show()
    }

    private fun markObservationChecked(): Boolean {
        val days = observationCheckDays().toMutableList()
        val today = todayKey()
        if (today in days) return false
        days.add(today)
        prefs.edit()
            .putString(
                "observation_check_days",
                days.takeLast(60).joinToString(",")
            )
            .putLong("observation_last_check", System.currentTimeMillis())
            .commit()
        return true
    }

    private fun observationNoteRow(): View {
        val days = observationCheckDays()
        val last = prefs.getLong("observation_last_check", 0L)
        val subtitle = when {
            days.isEmpty() ->
                "Belum ada hari ditandai. Ketuk sesudah memeriksa akun hari ini"
            todayKey() in days ->
                "${days.size} hari ditandai, hari ini sudah diperiksa"
            else ->
                "${days.size} hari ditandai, terakhir " + formatLastOpened(last)
        }
        return settingsRow("Catatan pengamatan", subtitle) {
            confirmMarkObservation()
        }
    }

    // Ringkasan kelulusan uji (Tahap 6) untuk akhir masa pengamatan
    // Tahap 3. Butir yang bisa dibuktikan lokal dihitung aplikasi;
    // butir uji manual (isolasi, hapus profil, unggah, unduh, kartu
    // izin) ditandai sendiri oleh pengguna sesudah benar-benar
    // mencobanya, disimpan lokal sebagai pengakuan uji, bukan
    // dianggap lolos oleh aplikasi. Kesimpulan tidak pernah
    // menyatakan lolos sebelum masa ±7 hari dan butir manual penuh.
    private val manualChecks = listOf(
        "isolasi" to "Isolasi akun: sesi tidak tertukar antar-akun",
        "hapus" to "Hapus profil terbukti meminta login dari awal",
        "unggah" to "Unggah gambar/dokumen bekerja, batal bersih",
        "unduh" to "Unduh berkas utuh, dialog konfirmasi tampil",
        "kartu" to "Kartu izin nyata tampil dan bisa diputuskan"
    )

    private fun manualCheckDone(key: String): Boolean =
        prefs.getBoolean("uji_manual_$key", false)

    private fun observationDay(): Int {
        val start = prefs.getLong("observation_start", 0L)
        if (start <= 0L) return 0
        return (((System.currentTimeMillis() - start) / 86_400_000L)
            .toInt() + 1).coerceAtLeast(1)
    }

    private fun graduationLines(): List<Pair<Boolean, String>> {
        val day = observationDay()
        val marked = observationCheckDays().size
        val stale = accounts.count {
            it.lastOpened > 0 &&
                System.currentTimeMillis() - it.lastOpened > 3L * 86_400_000L
        }
        val never = accounts.count { it.lastOpened <= 0L }
        val lines = mutableListOf<Pair<Boolean, String>>()
        lines.add(multiProfileSupported() to
            "Profil terpisah (MULTI_PROFILE) didukung")
        lines.add((accounts.isNotEmpty() && never == 0) to
            "${accounts.size} akun agen sekunder, semua sudah pernah dibuka" +
            if (never > 0) " ($never belum)" else "")
        lines.add((stale == 0 && accounts.isNotEmpty()) to
            "Tidak ada akun belum diperiksa >3 hari" +
            if (stale > 0) " ($stale akun)" else "")
        lines.add(lockEnabled() to
            "Kunci aplikasi menyala" +
            if (!lockEnabled()) " (masih mati, disarankan menyala)" else "")
        lines.add((day >= 7) to
            "Masa pengamatan ±7 hari" +
            if (day == 0) " (belum dimulai)" else " (hari ke-$day)")
        lines.add((marked >= 5) to
            "Catatan pengamatan minimal 5 hari ditandai ($marked hari)")
        for ((key, label) in manualChecks) {
            lines.add(manualCheckDone(key) to label)
        }
        return lines
    }

    private fun graduationPassed(): Boolean =
        graduationLines().all { it.first }

    private fun graduationSubtitle(): String {
        val lines = graduationLines()
        val done = lines.count { it.first }
        return if (done == lines.size) {
            "Semua butir terpenuhi. Ketuk untuk ringkasan akhir"
        } else {
            "$done dari ${lines.size} butir terpenuhi. Ketuk untuk rincian"
        }
    }

    private fun showGraduation() {
        val lines = graduationLines()
        val passed = lines.all { it.first }
        val text = buildString {
            append("Muse Agent versi ").append(appVersion()).append("\n\n")
            for ((ok, label) in lines) {
                append(if (ok) "✓ " else "○ ").append(label).append("\n")
            }
            append("\n")
            if (passed) {
                append(
                    "Kesimpulan: seluruh butir kelulusan terpenuhi. " +
                        "Muse Agent layak jadi jalan utama akun agen " +
                        "sekunder; Muse Switcher boleh dihapus bila " +
                        "pengguna memutuskan. Akun utama tetap " +
                        "di aplikasi resmi, dan kriteria berhenti " +
                        "tetap berlaku selamanya."
                )
            } else {
                append(
                    "Kesimpulan: belum lolos. Selesaikan butir yang " +
                        "belum terpenuhi; Muse Switcher jangan dihapus " +
                        "dulu. Butir uji manual ditandai lewat tombol " +
                        "di bawah sesudah benar-benar dicoba."
                )
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Ringkasan kelulusan uji")
            .setMessage(text)
            .setPositiveButton("Salin ringkasan") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("kelulusan", text))
                toast("Ringkasan kelulusan tersalin. Tempel ke chat untuk laporan.")
            }
            .setNeutralButton("Tandai uji manual") { _, _ -> askManualChecks() }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun askManualChecks() {
        val labels = manualChecks.map { it.second }.toTypedArray()
        val checked = manualChecks.map { manualCheckDone(it.first) }
            .toBooleanArray()
        AlertDialog.Builder(this)
            // Tanpa setMessage: dialog pilihan jamak Android tidak
            // menampilkan pesan dan daftar sekaligus. Judulnya yang
            // mengingatkan supaya hanya mencentang yang sudah dicoba.
            .setTitle("Centang hanya uji yang sudah benar-benar dicoba")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("Simpan") { _, _ ->
                val editor = prefs.edit()
                manualChecks.forEachIndexed { i, (key, _) ->
                    editor.putBoolean("uji_manual_$key", checked[i])
                }
                editor.apply()
                showAccountList()
                showGraduation()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // Panel periksa kesiapan (Tahap 5): ringkasan keadaan lokal untuk
    // masa pengamatan dan laporan. Tanpa nama akun, tanpa
    // host, tanpa isi chat; hanya hitungan dan status perangkat.
    private fun showReadiness() {
        val neverCount = accounts.count { it.lastOpened <= 0L }
        val staleCount = accounts.count {
            it.lastOpened > 0 &&
                System.currentTimeMillis() - it.lastOpened > 3L * 86_400_000L
        }
        val webViewText = try {
            val pkg = WebView.getCurrentWebViewPackage()
            if (pkg == null) "tidak diketahui"
            else pkg.packageName + " " + (pkg.versionName ?: "")
        } catch (e: Exception) {
            "tidak diketahui"
        }
        val permissions = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(
                packageName, android.content.pm.PackageManager.GET_PERMISSIONS
            ).requestedPermissions?.joinToString(", ") ?: "-"
        } catch (e: Exception) {
            "-"
        }
        val start = prefs.getLong("observation_start", 0L)
        val observationText = if (start <= 0L) {
            "belum dimulai"
        } else {
            val day = (((System.currentTimeMillis() - start) / 86_400_000L)
                .toInt() + 1).coerceAtLeast(1)
            "hari ke-$day dari ±7, ${observationCheckDays().size} hari ditandai"
        }
        val text = buildString {
            append("Muse Agent versi ").append(appVersion()).append("\n")
            append("Profil terpisah (MULTI_PROFILE): ")
                .append(if (multiProfileSupported()) "didukung" else "TIDAK didukung")
                .append("\n")
            append("WebView: ").append(webViewText.trim()).append("\n")
            append("Akun agen sekunder: ").append(accounts.size)
                .append(" (belum pernah dibuka ").append(neverCount)
                .append(", belum diperiksa >3 hari ").append(staleCount)
                .append(")\n")
            append("Kunci aplikasi: ")
                .append(if (lockEnabled()) "menyala" else "mati")
                .append("; layar kunci HP ")
                .append(if (keyguardSecure()) "aman" else "belum aman")
                .append("\n")
            if (!lockEnabled() && keyguardSecure()) {
                append("Saran: nyalakan kunci aplikasi untuk melindungi ")
                    .append("sesi agen.\n")
            }
            append("Dibuka hari ini: ")
                .append(accounts.count { openedToday(it) })
                .append(" dari ").append(accounts.size).append(" akun\n")
            append("Masa pengamatan: ").append(observationText).append("\n")
            append("Kelulusan uji: ").append(graduationSubtitle()).append("\n")
            append("Izin aplikasi: ").append(permissions)
        }
        AlertDialog.Builder(this)
            .setTitle("Periksa kesiapan")
            .setMessage(text)
            .setPositiveButton("Salin ringkasan") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("kesiapan", text))
                toast("Ringkasan kesiapan tersalin. Tempel ke chat untuk laporan.")
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    // Kriteria berhenti (rencana v2 Bagian 10), diringkas di dalam
    // aplikasi supaya keputusan berhenti diambil dari bukti.
    private fun showStopCriteria() {
        AlertDialog.Builder(this)
            .setTitle("Kriteria berhenti")
            .setMessage(
                "Berhenti memakai aplikasi ini untuk akun yang terdampak, " +
                    "kembali ke aplikasi resmi/browser, dan jangan mengakali, bila:\n\n" +
                    "1. Profil terpisah berhenti didukung HP/WebView.\n" +
                    "2. Login hanya bisa dengan mengakali Google/pemalsuan perangkat.\n" +
                    "3. Ada tanda pembatasan akun atau verifikasi berulang tak wajar.\n" +
                    "4. Isolasi bocor: sesi satu akun muncul di akun lain.\n" +
                    "5. Unggah/unduh inti tidak bekerja tanpa melemahkan keamanan.\n" +
                    "6. Kartu izin tidak tampil atau tidak bisa diputuskan.\n" +
                    "7. muse.ai memblokir WebView atau login resmi berhenti bekerja.\n" +
                    "8. Kunci penandatanganan hilang tanpa cadangan.\n" +
                    "9. Kebutuhan fitur mulai menuntut hal terlarang (auto-approve, " +
                    "impor cookie, proxy, broadcast, polling)."
            )
            .setPositiveButton("Tutup", null)
            .show()
    }

    // Penanda terakhir dibuka relatif + penanda akun lama tidak
    // diperiksa (pengganti notifikasi yang jujur, rencana v2 Bagian
    // 2.3): data lokal saja, bukan status dari server.
    private fun lastOpenedText(time: Long): String {
        if (time <= 0L) return "Belum pernah dibuka"
        val diff = System.currentTimeMillis() - time
        val rel = when {
            diff < 60_000L -> "baru saja"
            diff < 3_600_000L -> "${diff / 60_000L} menit lalu"
            diff < 86_400_000L -> "${diff / 3_600_000L} jam lalu"
            else -> "${diff / 86_400_000L} hari lalu"
        }
        val stale = if (diff > 3L * 86_400_000L) " • belum diperiksa >3 hari" else ""
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .format(Date(time)) == todayKey()
        val todayMark = if (today) " • sudah dibuka hari ini" else ""
        return "Terakhir dibuka: $rel$todayMark$stale"
    }

    // Keterangan tidak resmi: kecil, di bawah, tidak mengganggu.
    private fun footerNote(): TextView {
        val pal = palette()
        return TextView(this).apply {
            text = "Aplikasi pribadi tidak resmi. Tidak terafiliasi dengan Muse."
            textSize = 12f
            setTextColor(pal.secondary)
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(18), dp(24), dp(10))
        }
    }

    private fun cardLayout(): LinearLayout {
        val pal = palette()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(pal.card)
                setStroke(dp(1), pal.border)
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
    }

    private fun infoCard(text: String): View {
        val pal = palette()
        val card = cardLayout()
        card.addView(TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(pal.secondary)
            setLineSpacing(0f, 1.25f)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        })
        return card
    }

    private fun divider(): View {
        val pal = palette()
        return View(this).apply {
            setBackgroundColor(pal.border)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { leftMargin = dp(18); rightMargin = dp(18) }
        }
    }

    private fun ripple(): RippleDrawable {
        val pal = palette()
        return RippleDrawable(
            ColorStateList.valueOf(pal.border), null,
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.WHITE)
            }
        )
    }

    @Suppress("FunctionName")
    private fun Spacer(height: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, height
        )
    }

    // Logo maskot krem untuk kepala daftar akun dan layar terkunci.
    // Memakai ic_app_logo (maskot besar memenuhi bidang), bukan
    // foreground adaptif yang menyisakan zona aman masker launcher.
    private fun appIcon(size: Int): ImageView = ImageView(this).apply {
        var id = resources.getIdentifier(
            "ic_app_logo", "drawable", packageName
        )
        if (id == 0) {
            id = resources.getIdentifier(
                "ic_launcher_foreground", "drawable", packageName
            )
        }
        if (id != 0) setImageResource(id)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "Ikon Muse Agent"
        layoutParams = LinearLayout.LayoutParams(size, size)
    }

    // Kartu akun bersih: ketuk langsung membuka, menu titik tiga / tekan
    // lama untuk Ganti nama dan Hapus. Tanpa deretan tombol ramai.
    private fun accountCard(account: Account): View {
        val pal = palette()
        val card = cardLayout()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(8), dp(16))
            isClickable = true
            isFocusable = true
            foreground = ripple()
            contentDescription = "Buka akun " + account.label
            setOnClickListener { openAccount(account) }
            setOnLongClickListener { showAccountMenu(this, account); true }
        }
        // Lingkaran inisial nama, monokrom.
        row.addView(TextView(this).apply {
            text = account.label.trim().firstOrNull()?.uppercase() ?: "?"
            textSize = 19f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.onInk)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(pal.ink)
            }
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = account.label
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        texts.addView(TextView(this).apply {
            text = lastOpenedText(account.lastOpened)
            textSize = 13f
            setTextColor(pal.secondary)
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(texts)
        val menuButton = iconButton("⋮", "Menu akun " + account.label) {}
        menuButton.setOnClickListener { anchor -> showAccountMenu(anchor, account) }
        row.addView(menuButton)
        card.addView(row)
        return card
    }

    private fun showAccountMenu(anchor: View, account: Account) {
        val idx = accounts.indexOf(account)
        PopupMenu(this, anchor).apply {
            menu.add("Buka")
            if (idx > 0) menu.add("Naikkan")
            if (idx in 0 until accounts.size - 1) menu.add("Turunkan")
            menu.add("Ganti nama")
            menu.add("Hapus")
            setOnMenuItemClickListener { item ->
                when (item.title) {
                    "Buka" -> openAccount(account)
                    "Naikkan" -> moveAccount(account, -1)
                    "Turunkan" -> moveAccount(account, +1)
                    "Ganti nama" -> askRename(account)
                    "Hapus" -> askDelete(account)
                }
                true
            }
            show()
        }
    }

    // Urutan daftar akun diatur manual lewat menu kartu. Urutan hanya
    // metadata tampilan; profil dan sesi tiap akun tidak disentuh.
    private fun moveAccount(account: Account, delta: Int) {
        val idx = accounts.indexOf(account)
        val target = idx + delta
        if (idx < 0 || target !in accounts.indices) return
        accounts.removeAt(idx)
        accounts.add(target, account)
        saveAccounts()
        showAccountList()
    }

    private fun askAddAccount() {
        if (!multiProfileSupported()) {
            toast("Profil terpisah tidak didukung; akun tidak dibuat.")
            return
        }
        val input = dialogInput(hintText = "Nama akun, misalnya Agen 1")
        AlertDialog.Builder(this)
            .setTitle("Tambah akun")
            .setMessage(
                "Akun agen sekunder saja, ditambahkan satu per satu, bukan " +
                    "akun utama. Tiap akun mendapat profil terpisah dan " +
                    "login sendiri di halaman muse.ai; aplikasi ini tidak " +
                    "membaca atau menyimpan kata sandi dan kode login."
            )
            .setView(input)
            .setPositiveButton("Tambah") { _, _ ->
                val label = cleanLabel(input.text.toString())
                when {
                    label.isEmpty() -> toast("Nama akun tidak boleh kosong.")
                    accounts.size >= MAX_ACCOUNTS ->
                        toast("Daftar akun sudah mencapai batas $MAX_ACCOUNTS akun.")
                    labelTaken(label) ->
                        toast("Sudah ada akun bernama \"$label\". Pakai nama lain supaya tidak tertukar.")
                    else -> {
                    val account = Account(label, UUID.randomUUID().toString(), 0L)
                    // Buat profil kosong sekarang supaya UUID stabil sejak awal.
                    ProfileStore.getInstance().getOrCreateProfile(account.profileUuid)
                    accounts.add(account)
                    saveAccounts()
                    showAccountList()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun askRename(account: Account) {
        val input = dialogInput(initial = account.label)
        AlertDialog.Builder(this)
            .setTitle("Ganti nama akun")
            .setMessage("Mengganti nama tidak menyentuh sesi login akun ini.")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val label = cleanLabel(input.text.toString())
                if (label.isEmpty()) {
                    toast("Nama akun tidak boleh kosong.")
                } else if (labelTaken(label, account.profileUuid)) {
                    toast("Sudah ada akun bernama \"$label\". Pakai nama lain supaya tidak tertukar.")
                } else {
                    val idx = accounts.indexOf(account)
                    if (idx >= 0) accounts[idx] = account.copy(label = label)
                    saveAccounts()
                    showAccountList()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun askDelete(account: Account) {
        AlertDialog.Builder(this)
            .setTitle("Hapus akun \"${account.label}\"?")
            .setMessage(
                "Profil WebView akun ini beserta cookie, penyimpanan, cache, dan " +
                    "sesi loginnya akan dihapus. Akun lain tidak disentuh. " +
                    "Setelah dihapus, muse.ai akan meminta login dari awal."
            )
            .setPositiveButton("Hapus profil") { _, _ -> deleteAccount(account) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun deleteAccount(account: Account) {
        // Perbaikan 27 Des 2026 (gejala: menghapus profil agen selalu
        // gagal). Penyebabnya: WebView tunggal dipertahankan hidup
        // antar-layar untuk dipakai ulang, dan ProfileStore menolak
        // menghapus profil yang masih dipegang WebView mana pun,
        // termasuk WebView pop-up login. Kode lama hanya menghancurkan
        // WebView bila akun yang dihapus adalah akun WebView saat ini,
        // padahal akun yang pernah dibuka tetap dipegang WebView itu.
        // Jadi: hancurkan WebView utama dan semua pop-up dulu, baru
        // hapus profil, lalu verifikasi profil benar-benar hilang dari
        // ProfileStore sebelum metadata dibuang.
        destroyWebView()
        attemptDeleteProfile(account, attempt = 1)
    }

    private fun attemptDeleteProfile(account: Account, attempt: Int) {
        val store = ProfileStore.getInstance()
        val profileExists = try {
            account.profileUuid in store.allProfileNames
        } catch (e: Exception) {
            true
        }
        if (!profileExists) {
            // Profil sudah tidak ada di ProfileStore (mis. terhapus pada
            // percobaan sebelumnya): metadata aman dibuang.
            finishDeleteAccount(account, verified = true)
            return
        }
        val deleted = try {
            store.deleteProfile(account.profileUuid)
        } catch (e: Exception) {
            false
        }
        val gone = try {
            account.profileUuid !in store.allProfileNames
        } catch (e: Exception) {
            false
        }
        when {
            deleted && gone -> finishDeleteAccount(account, verified = true)
            // Chromium kadang melepas profil sesaat sesudah WebView
            // dihancurkan; coba lagi beberapa kali dengan jeda pendek
            // sebelum menyatakan gagal.
            attempt < 6 -> Handler(Looper.getMainLooper()).postDelayed(
                { attemptDeleteProfile(account, attempt + 1) }, 400L
            )
            else -> {
                diag("hapus profil gagal: " + account.label)
                finishDeleteAccount(account, verified = false)
            }
        }
    }

    private fun finishDeleteAccount(account: Account, verified: Boolean) {
        if (verified) {
            accounts.removeAll { it.profileUuid == account.profileUuid }
            saveAccounts()
            diag("profil terhapus terverifikasi: " + account.label)
            toast(
                "Akun \"${account.label}\" dan profilnya sudah dihapus. " +
                    "Menambahnya lagi akan meminta login dari awal."
            )
        } else {
            // Metadata dipertahankan supaya akun tidak hilang dari daftar
            // sementara sesinya mungkin masih ada.
            toast(
                "Profil \"${account.label}\" belum berhasil dihapus, jadi akun " +
                    "tidak dibuang dari daftar. Tutup aplikasi sepenuhnya, " +
                    "buka lagi, lalu coba hapus sekali lagi."
            )
        }
        showAccountList()
    }


    // ------------------------------------------------------------------
    // Cadangan daftar akun: HANYA nama, urutan, dan terakhir dibuka.
    // Tanpa UUID profil, tanpa cookie/sesi login (rencana v2 Bagian 1.5
    // melarang backup sesi; berkas ini tidak bisa memindahkan sesi).
    // Memulihkan cadangan membuat profil kosong baru untuk tiap nama,
    // jadi tiap akun tetap login sendiri dari awal.
    // ------------------------------------------------------------------

    private fun showAccountBackup() {
        AlertDialog.Builder(this)
            .setTitle("Cadangan daftar akun")
            .setMessage(
                "Cadangan hanya berisi nama akun, urutannya, dan waktu " +
                    "terakhir dibuka. TIDAK berisi sesi login, cookie, kata " +
                    "sandi, atau kode login, jadi berkas ini tidak bisa " +
                    "memindahkan sesi ke HP lain. Memulihkan cadangan " +
                    "menambah akun yang belum ada dengan profil kosong; " +
                    "tiap akun tetap login sendiri dari awal."
            )
            .setPositiveButton("Simpan cadangan") { _, _ -> startExportAccounts() }
            .setNeutralButton("Pulihkan cadangan") { _, _ -> startImportAccounts() }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun startExportAccounts() {
        if (accounts.isEmpty()) {
            toast("Belum ada akun untuk dicadangkan.")
            return
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "daftar-akun-agen.json")
        }
        try {
            startActivityForResult(intent, REQ_EXPORT_ACCOUNTS)
        } catch (e: Exception) {
            toast("Pemilih lokasi simpan tidak tersedia.")
        }
    }

    private fun startImportAccounts() {
        if (!multiProfileSupported()) {
            toast("Profil terpisah tidak didukung; cadangan tidak dipulihkan.")
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
        }
        try {
            startActivityForResult(intent, REQ_IMPORT_ACCOUNTS)
        } catch (e: Exception) {
            toast("Pemilih berkas tidak tersedia.")
        }
    }

    private fun exportAccounts(target: Uri) {
        try {
            val arr = JSONArray()
            for (a in accounts) {
                arr.put(JSONObject().put("label", a.label).put("last", a.lastOpened))
            }
            val rootObj = JSONObject()
                .put("format", "akun-agen-pribadi-daftar-akun")
                .put("version", 1)
                .put("accounts", arr)
            val bytes = rootObj.toString(2).toByteArray(Charsets.UTF_8)
            contentResolver.openOutputStream(target, "wt")?.use { it.write(bytes) }
                ?: throw Exception("lokasi simpan tidak bisa dibuka")
            toast("Cadangan daftar akun tersimpan (${accounts.size} akun, tanpa sesi login).")
        } catch (e: Exception) {
            toast("Cadangan gagal disimpan (${e.message}).")
        }
    }

    private fun importAccounts(source: Uri) {
        try {
            val bytes = contentResolver.openInputStream(source)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_IMPORT_BYTES) {
                        throw Exception("berkas cadangan terlalu besar")
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            } ?: throw Exception("berkas tidak bisa dibuka")
            val rootObj = JSONObject(String(bytes, Charsets.UTF_8))
            if (rootObj.optString("format") != "akun-agen-pribadi-daftar-akun") {
                throw Exception("format berkas tidak dikenal")
            }
            val arr = rootObj.optJSONArray("accounts")
                ?: throw Exception("daftar akun tidak ditemukan")
            // Validasi seluruh berkas dulu sebelum daftar diubah:
            // nama kosong, kembar dengan daftar, kembar di dalam
            // berkas, dan melebihi batas akun dihitung dilewati.
            val labelsToAdd = mutableListOf<String>()
            val seenInFile = mutableSetOf<String>()
            var skipped = 0
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                val label = cleanLabel(o?.optString("label"))
                if (label.isEmpty() || labelTaken(label) ||
                    !seenInFile.add(label.lowercase(Locale.ROOT)) ||
                    accounts.size + labelsToAdd.size >= MAX_ACCOUNTS
                ) {
                    skipped++
                    continue
                }
                labelsToAdd.add(label)
            }
            val addedAccounts = mutableListOf<Account>()
            try {
                for (label in labelsToAdd) {
                    // Profil kosong BARU: UUID dari berkas tidak pernah
                    // dipakai (berkas memang tidak memuatnya), jadi
                    // cadangan tidak bisa menempelkan nama ke sesi
                    // yang sudah ada.
                    val account = Account(label, UUID.randomUUID().toString(), 0L)
                    ProfileStore.getInstance()
                        .getOrCreateProfile(account.profileUuid)
                    accounts.add(account)
                    addedAccounts.add(account)
                }
            } catch (e: Exception) {
                // Gagal di tengah: batalkan akun yang baru ditambah
                // supaya daftar tidak berubah sebagian.
                accounts.removeAll(addedAccounts)
                saveAccounts()
                throw e
            }
            val added = addedAccounts.size
            saveAccounts()
            showAccountList()
            toast(
                "Cadangan dipulihkan: $added akun ditambah, $skipped dilewati. " +
                    "Akun baru login sendiri dari awal."
            )
        } catch (e: Exception) {
            toast("Cadangan tidak bisa dipulihkan (${e.message}). Daftar akun tidak diubah.")
        }
    }

    // ------------------------------------------------------------------
    // Layar WebView akun
    // ------------------------------------------------------------------

    private fun openAccount(account: Account) {
        if (!multiProfileSupported()) {
            toast("Profil terpisah tidak didukung; akun tidak dibuka.")
            return
        }
        currentAccount = account
        diag("buka akun: " + account.label)
        account.lastOpened = System.currentTimeMillis()
        saveAccounts()

        val wv = obtainWebView(account)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette().bg)
        }
        // Bilah atas minimalis: kembali, nama akun, menu titik tiga.
        // Muat ulang/Diagnostik/Tentang masuk menu, bukan tombol teks
        // besar yang bertumpuk bilah status.
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            setBackgroundColor(palette().card)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            )
        }
        bar.addView(iconButton("←", "Kembali ke daftar akun") { showAccountList() })
        bar.addView(TextView(this).apply {
            text = account.label
            textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(palette().text)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(4), 0, dp(4), 0)
        })
        val menuButton = iconButton("⋮", "Menu") {}
        menuButton.setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                // Pindah akun langsung (Tahap 6): memeriksa enam akun
                // tidak perlu kembali ke daftar setiap kali. Berpindah
                // tetap menghancurkan WebView akun ini dan membuka
                // profil akun tujuan, sesi tidak dicampur.
                for (other in accounts) {
                    if (other.profileUuid != account.profileUuid) {
                        menu.add("Pindah ke ${other.label}")
                    }
                }
                menu.add("Daftar akun")
                menu.add("Muat ulang")
                menu.add("Diagnostik")
                menu.add("Tentang")
                setOnMenuItemClickListener { item ->
                    val title = item.title.toString()
                    val target = accounts.firstOrNull {
                        title == "Pindah ke ${it.label}"
                    }
                    when {
                        target != null -> openAccount(target)
                        title == "Daftar akun" -> showAccountList()
                        title == "Muat ulang" -> wv.reload()
                        title == "Diagnostik" -> showDiagnostics()
                        title == "Tentang" -> showAbout()
                    }
                    true
                }
                show()
            }
        }
        bar.addView(menuButton)
        layout.addView(bar)
        layout.addView(View(this).apply {
            setBackgroundColor(palette().border)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            )
        })

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(palette().secondary)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4)
            )
        }
        layout.addView(progressBar)

        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        )
        layout.addView(wv)
        setRoot(layout)

        if (wv.url == null) {
            wv.loadUrl("https://muse.ai/")
        }
    }

    private fun obtainWebView(account: Account): WebView {
        val existing = webView
        if (existing != null && webViewAccountUuid == account.profileUuid) return existing
        destroyWebView()

        // Profil dibuat/dipakai dan dipasang SEBELUM halaman apa pun dimuat.
        ProfileStore.getInstance().getOrCreateProfile(account.profileUuid)
        val wv = WebView(this)
        WebViewCompat.setProfile(wv, account.profileUuid)

        val settings = wv.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.allowFileAccess = false
        settings.allowContentAccess = true // perlu agar pemilih berkas SAF bisa melampirkan berkas
        settings.setGeolocationEnabled(false)
        settings.mediaPlaybackRequiresUserGesture = true
        @Suppress("DEPRECATION")
        settings.saveFormData = false
        settings.setSupportZoom(true)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        if (Build.VERSION.SDK_INT >= 26) settings.safeBrowsingEnabled = true
        // Jendela pop-up login didukung (onCreateWindow di bawah), tetap
        // di dalam profil akun yang sama.
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true
        // User-agent TIDAK diubah.
        // Cookie pihak ketiga DINYALAKAN untuk WebView akun ini.
        // Alasan tercatat (rencana v2 Bagian 1.4): uji Tahap 1 pertama
        // membuktikan login kode email berhenti sesudah kode dimasukkan
        // saat cookie pihak ketiga mati; alur autentikasi muse.ai
        // tampaknya memasang cookie sesi lintas-situs (domain auth
        // berbeda dari muse.ai). Cookie tetap terisolasi di profil
        // akun ini dan tidak diekspor ke mana pun.
        val cookieManager = ProfileStore.getInstance()
            .getOrCreateProfile(account.profileUuid).cookieManager
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(wv, true)

        wv.webViewClient = makeWebViewClient(account)

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progressBar?.let {
                    it.progress = newProgress
                    it.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
                }
            }

            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = callback
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    // acceptTypes halaman bisa berisi ekstensi (".pdf")
                    // yang bukan MIME dan membuat pemilih berkas kosong.
                    // Hanya tipe MIME sungguhan yang diteruskan; sisanya
                    // jatuh ke semua berkas, pilihan tetap di tangan pengguna.
                    val types = params.acceptTypes
                        ?.map { it.trim().lowercase(Locale.ROOT) }
                        ?.filter { it.contains("/") && !it.startsWith(".") }
                        ?.distinct()
                        ?: emptyList()
                    if (types.size == 1 && types[0] != "*/*") {
                        type = types[0]
                    } else {
                        type = "*/*"
                        val concrete = types.filter { it != "*/*" }
                        if (concrete.isNotEmpty()) {
                            putExtra(Intent.EXTRA_MIME_TYPES, concrete.toTypedArray())
                        }
                    }
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                }
                return try {
                    startActivityForResult(intent, REQ_FILE_CHOOSER)
                    true
                } catch (e: Exception) {
                    fileChooserCallback = null
                    callback.onReceiveValue(null)
                    toast("Pemilih berkas tidak tersedia.")
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                // Kamera, mikrofon, dan izin media lain ditolak di versi ini.
                request.deny()
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback
            ) {
                callback.invoke(origin, false, false)
            }

            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message
            ): Boolean {
                // Pop-up (mis. jendela login) dibuka sebagai WebView anak
                // dalam profil akun yang sama, bukan browser sistem,
                // supaya sesi login kembali ke profil ini.
                // Pop-up hanya untuk halaman muse.ai/autentikasi yang
                // memang sedang dibuka; halaman lain tidak boleh
                // membuka jendela di dalam profil akun ini.
                val openerHost = view.url?.let { Uri.parse(it).host }
                if (!isAllowedHost(openerHost)) {
                    diag("pop-up ditolak dari: ${openerHost ?: "?"}")
                    return false
                }
                diag("pop-up dibuka")
                val child = WebView(this@MainActivity)
                popupWebViews.add(child)
                WebViewCompat.setProfile(child, account.profileUuid)
                val cs = child.settings
                cs.javaScriptEnabled = true
                cs.domStorageEnabled = true
                cs.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cs.allowFileAccess = false
                cs.allowContentAccess = false
                cs.mediaPlaybackRequiresUserGesture = true
                cs.setSupportMultipleWindows(false)
                cs.javaScriptCanOpenWindowsAutomatically = false
                @Suppress("DEPRECATION")
                cs.saveFormData = false
                cs.setGeolocationEnabled(false)
                if (Build.VERSION.SDK_INT >= 26) cs.safeBrowsingEnabled = true
                ProfileStore.getInstance().getOrCreateProfile(account.profileUuid)
                    .cookieManager.setAcceptThirdPartyCookies(child, true)
                child.webViewClient = makeWebViewClient(account)
                val dialog = AlertDialog.Builder(this@MainActivity)
                    .setView(child)
                    .setNegativeButton("Tutup jendela") { _, _ -> destroyPopup(child) }
                    .create()
                child.webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(window: WebView) {
                        diag("pop-up ditutup oleh halaman")
                        dialog.dismiss()
                        destroyPopup(window)
                    }
                }
                dialog.setOnDismissListener { destroyPopup(child) }
                dialog.show()
                // Jendela login dibuat besar supaya formulir kode/login
                // tidak sempit di dialog bawaan.
                dialog.window?.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (resources.displayMetrics.heightPixels * 0.85).toInt()
                )
                val transport = resultMsg.obj as WebView.WebViewTransport
                transport.webView = child
                resultMsg.sendToTarget()
                return true
            }
        }

        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            onDownloadRequested(account, url, userAgent, contentDisposition, mimeType, contentLength)
        }

        webView = wv
        webViewAccountUuid = account.profileUuid
        return wv
    }

    private fun makeWebViewClient(account: Account): WebViewClient =
        object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = handleNavigation(view, request.url)

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                diag("muat: " + (url?.let { Uri.parse(it).host } ?: "?"))
            }

            override fun onPageFinished(view: WebView, url: String?) {
                diag("selesai: " + (url?.let { Uri.parse(it).host } ?: "?"))
                // Simpan cookie sesi ke profil segera, jangan menunggu
                // aplikasi ditutup.
                ProfileStore.getInstance().getProfile(account.profileUuid)
                    ?.cookieManager?.flush()
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (request.isForMainFrame) {
                    diag("error ${error.errorCode} di ${request.url.host}")
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                if (request.isForMainFrame) {
                    diag("HTTP ${errorResponse.statusCode} di ${request.url.host}")
                }
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: SslError
            ) {
                handler.cancel()
                diag("sertifikat bermasalah di ${Uri.parse(error.url).host}")
                toast("Koneksi tidak aman (sertifikat bermasalah). Halaman tidak dimuat.")
            }
        }

    private fun handleNavigation(view: WebView, uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme == "https" && isAllowedHost(uri.host)) {
            return false // muat di dalam profil akun ini
        }
        if (scheme == "http" && isAllowedHost(uri.host)) {
            view.loadUrl(uri.buildUpon().scheme("https").build().toString())
            return true
        }
        // Skema intent:// (tautan aplikasi) TIDAK diteruskan ke aplikasi
        // lain: sesudah login, tautan semacam itu dapat membuka aplikasi
        // resmi dan mengeluarkan pengguna dari profil akun ini. Bila
        // intent membawa alamat cadangan https ke domain yang diizinkan,
        // alamat itu dimuat tetap di dalam profil; selain itu diblokir.
        if (scheme == "intent") {
            val fallback = try {
                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                    .getStringExtra("browser_fallback_url")
            } catch (e: Exception) {
                null
            }
            val fallbackUri = fallback?.let { Uri.parse(it) }
            if (fallbackUri != null &&
                fallbackUri.scheme?.lowercase(Locale.ROOT) == "https" &&
                isAllowedHost(fallbackUri.host)
            ) {
                diag("intent dialihkan ke dalam profil: ${fallbackUri.host}")
                view.loadUrl(fallbackUri.toString())
            } else {
                diag("intent diblokir: ${uri.host ?: scheme}")
            }
            return true
        }
        // Tautan luar sungguhan: browser/aplikasi sistem, bukan di dalam
        // profil akun. Skema kustom lain (file:, content:, skema
        // aplikasi) ditolak diam-diam di dalam WebView, tidak diteruskan
        // ke aplikasi lain. Host yang dilempar dicatat di diagnostik
        // (host saja) supaya domain autentikasi yang belum terdaftar
        // bisa dikenali dari bukti, bukan tebakan.
        diag("dilempar keluar: ${uri.host ?: scheme}")
        if (scheme == "http" || scheme == "https" || scheme == "mailto" || scheme == "tel") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (e: Exception) {
                toast("Tidak ada aplikasi untuk membuka tautan itu.")
            }
        }
        return true
    }

    private fun showDiagnostics() {
        val text = buildString {
            append(
                "Diagnostik login (host dan kode error saja, tanpa kode " +
                    "login; tersimpan lokal di HP ini):\n\n"
            )
            if (diagEvents.isEmpty()) append("Belum ada peristiwa tercatat. Buka akun dulu.")
            else diagEvents.forEach { append(it).append("\n") }
        }
        AlertDialog.Builder(this)
            .setTitle("Diagnostik")
            .setMessage(text)
            .setPositiveButton("Salin hasil") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("diagnostik", text))
                toast("Diagnostik tersalin. Tempel ke chat untuk laporan.")
            }
            .setNeutralButton("Hapus") { _, _ ->
                diagEvents.clear()
                prefs.edit().remove("diagnostics").apply()
                toast("Diagnostik dihapus dari HP ini.")
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun destroyPopup(child: WebView) {
        popupWebViews.remove(child)
        (child.parent as? ViewGroup)?.removeView(child)
        try {
            child.stopLoading()
            child.destroy()
        } catch (e: Exception) {
            // Sudah dihancurkan jalur lain; tidak ada yang perlu dilakukan.
        }
    }

    private fun destroyWebView() {
        flushCurrentCookies()
        // Pop-up login ikut dihancurkan: WebView anak yang masih hidup
        // ikut memegang profil dan membuat hapus profil gagal.
        popupWebViews.toList().forEach { destroyPopup(it) }
        webView?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.destroy()
        }
        webView = null
        webViewAccountUuid = null
    }

    // ------------------------------------------------------------------
    // Unduhan lewat SAF. Cookie sesi hanya untuk domain muse.ai yang
    // sama, tidak dicatat dan tidak disimpan.
    // ------------------------------------------------------------------

    private fun onDownloadRequested(
        account: Account,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long
    ) {
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme == "blob" || scheme == "data") {
            toast("Unduhan jenis ini belum didukung aplikasi. Unduh lewat browser atau aplikasi resmi.")
            return
        }
        if (scheme != "https" || !isAllowedHost(uri.host)) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
                toast("Unduhan dari luar muse.ai dibuka di browser sistem.")
            } catch (e: Exception) {
                toast("Unduhan tidak bisa dibuka.")
            }
            return
        }
        val fileName = sanitizeFileName(URLUtil.guessFileName(url, contentDisposition, mimeType))
        val pending = PendingDownload(url, userAgent, mimeType, fileName, account.profileUuid)
        // Rencana v2 Bagian 2.5: nama dan tipe berkas ditampilkan
        // sebelum disimpan, pengguna yang memilih lokasi akhirnya.
        val sizeText = if (contentLength > 0) {
            formatBytes(contentLength)
        } else {
            "ukuran tidak diketahui"
        }
        val largeNote = if (contentLength > MAX_DOWNLOAD_BYTES) {
            "\n\nBerkas ini besar; unduhan berhenti bila melebihi " +
                formatBytes(MAX_DOWNLOAD_BYTES * 2) + "."
        } else {
            ""
        }
        AlertDialog.Builder(this)
            .setTitle("Unduh berkas?")
            .setMessage(
                "\"$fileName\"\n" +
                    "Tipe: " + (mimeType ?: "tidak diketahui") + "\n" +
                    "Ukuran: " + sizeText + largeNote
            )
            .setPositiveButton("Pilih lokasi simpan") { _, _ ->
                startDownloadSaf(pending)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024 ->
            String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
        bytes >= 1024 -> "${bytes / 1024} KB"
        else -> "$bytes byte"
    }

    private fun startDownloadSaf(pending: PendingDownload) {
        pendingDownload = pending
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = pending.mimeType?.takeIf { it.contains("/") } ?: "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, pending.fileName)
        }
        try {
            startActivityForResult(intent, REQ_DOWNLOAD_SAF)
        } catch (e: Exception) {
            pendingDownload = null
            toast("Pemilih lokasi simpan tidak tersedia.")
        }
    }

    private fun performDownload(pending: PendingDownload, target: Uri) {
        toast("Mengunduh \"${pending.fileName}\"…")
        Thread {
            try {
                // Audit Tahap 4 — celah nyata versi sebelumnya: redirect
                // diikuti otomatis (instanceFollowRedirects) sambil
                // header Cookie terpasang manual, sehingga cookie sesi
                // bisa ikut terkirim ke domain tujuan redirect. Sekarang
                // redirect diikuti manual, maks 5 lompatan: setiap
                // lompatan wajib https dan host yang diizinkan, dan
                // cookie HANYA dipasang pada permintaan ke host
                // muse.ai itu sendiri, tidak pernah ke host lain.
                var currentUrl = pending.url
                var connection: HttpURLConnection? = null
                var hops = 0
                while (true) {
                    val uri = Uri.parse(currentUrl)
                    if (uri.scheme?.lowercase(Locale.ROOT) != "https" ||
                        !isAllowedHost(uri.host)
                    ) {
                        throw Exception("tujuan unduhan di luar domain yang diizinkan")
                    }
                    connection = URL(currentUrl).openConnection() as HttpURLConnection
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 30_000
                    connection.readTimeout = 60_000
                    pending.userAgent?.let { connection.setRequestProperty("User-Agent", it) }
                    if (isMuseHost(uri.host)) {
                        val cookie = ProfileStore.getInstance()
                            .getProfile(pending.accountUuid)
                            ?.cookieManager?.getCookie(currentUrl)
                        if (!cookie.isNullOrEmpty()) {
                            connection.setRequestProperty("Cookie", cookie)
                        }
                    }
                    val code = connection.responseCode
                    if (code in setOf(301, 302, 303, 307, 308)) {
                        val location = connection.getHeaderField("Location")
                            ?: throw Exception("redirect tanpa tujuan")
                        connection.disconnect()
                        if (++hops > 5) throw Exception("terlalu banyak redirect")
                        currentUrl = URL(URL(currentUrl), location).toString()
                        continue
                    }
                    if (code !in 200..299) throw Exception("HTTP $code")
                    break
                }
                val conn = connection ?: throw Exception("koneksi unduhan gagal")
                try {
                    conn.inputStream.use { input ->
                        contentResolver.openOutputStream(target)?.use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > MAX_DOWNLOAD_BYTES * 2) {
                                    throw Exception("berkas melebihi batas ukuran")
                                }
                                output.write(buffer, 0, read)
                            }
                        } ?: throw Exception("lokasi simpan tidak bisa dibuka")
                    }
                } finally {
                    conn.disconnect()
                }
                diag("unduhan selesai: " + (Uri.parse(currentUrl).host ?: "?"))
                runOnUiThread { toast("Selesai diunduh: \"${pending.fileName}\"") }
            } catch (e: Exception) {
                diag("unduhan gagal: " + (e.message ?: "tidak diketahui"))
                runOnUiThread {
                    toast("Unduhan gagal (${e.message}). Berkas tujuan mungkin tidak utuh; coba lagi atau unduh lewat browser.")
                }
            }
        }.start()
    }

    private fun sanitizeFileName(name: String?): String {
        val cleaned = (name ?: "unduhan")
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .trimStart('.')
            .ifEmpty { "unduhan" }
        if (cleaned.length <= 120) return cleaned
        val dot = cleaned.lastIndexOf('.')
        return if (dot in 1..cleaned.length - 2 && cleaned.length - dot <= 10) {
            cleaned.substring(0, 120 - (cleaned.length - dot)) + cleaned.substring(dot)
        } else {
            cleaned.substring(0, 120)
        }
    }

    // ------------------------------------------------------------------
    // Hasil aktivitas lain (pemilih berkas, lokasi simpan, buka kunci)
    // ------------------------------------------------------------------

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_UNLOCK -> {
                unlockInFlight = false
                if (resultCode == RESULT_OK) {
                    unlocked = true
                    showAccountList()
                } else {
                    showLocked()
                }
            }
            REQ_FILE_CHOOSER -> {
                val callback = fileChooserCallback
                fileChooserCallback = null
                if (callback == null) return
                if (resultCode != RESULT_OK || data == null) {
                    callback.onReceiveValue(null) // batal bersih, halaman tidak menggantung
                    return
                }
                val uris = mutableListOf<Uri>()
                data.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
                }
                if (uris.isEmpty()) data.data?.let { uris.add(it) }
                callback.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
            }
            REQ_EXPORT_ACCOUNTS -> {
                val target = data?.data
                if (resultCode == RESULT_OK && target != null) exportAccounts(target)
            }
            REQ_IMPORT_ACCOUNTS -> {
                val source = data?.data
                if (resultCode == RESULT_OK && source != null) importAccounts(source)
            }
            REQ_DOWNLOAD_SAF -> {
                val pending = pendingDownload
                pendingDownload = null
                val target = data?.data
                if (resultCode == RESULT_OK && pending != null && target != null) {
                    performDownload(pending, target)
                } else if (pending != null) {
                    toast("Unduhan dibatalkan.")
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Pembantu tampilan
    // ------------------------------------------------------------------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun setRoot(view: View) {
        root?.removeAllViews()
        root?.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    private fun scroll(content: View): ScrollView = ScrollView(this).apply { addView(content) }

    private fun column(padding: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
    }

    private fun sectionTitle(text: String): TextView {
        val pal = palette()
        return TextView(this).apply {
            this.text = text
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.secondary)
            setPadding(dp(4), dp(16), 0, dp(8))
        }
    }

    // Tombol utama pil monokrom: tinta gelap di tema terang, terang di gelap.
    private fun primaryButton(text: String, onClick: () -> Unit): Button {
        val pal = palette()
        return Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.onInk)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(pal.ink)
            }
            stateListAnimator = null
            setPadding(dp(20), dp(14), dp(20), dp(14))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6); bottomMargin = dp(6) }
        }
    }

    private fun iconButton(glyph: String, description: String, onClick: () -> Unit): TextView {
        val pal = palette()
        return TextView(this).apply {
            text = glyph
            textSize = 22f
            setTextColor(pal.text)
            gravity = Gravity.CENTER
            contentDescription = description
            isClickable = true
            isFocusable = true
            background = RippleDrawable(
                ColorStateList.valueOf(pal.border), null,
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.WHITE)
                }
            )
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { onClick() }
        }
    }

    // Isian dialog senada: teks palet, jarak lega.
    private fun dialogInput(hintText: String? = null, initial: String? = null): EditText {
        val pal = palette()
        return EditText(this).apply {
            if (hintText != null) hint = hintText
            if (initial != null) {
                setText(initial)
                setSelection(initial.length)
            }
            setSingleLine(true)
            textSize = 16f
            setTextColor(pal.text)
            setHintTextColor(pal.secondary)
            val m = dp(20)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = m; rightMargin = m; topMargin = dp(8) }
        }
    }

    private fun showAbout() {
        AlertDialog.Builder(this)
            .setTitle("Tentang")
            .setMessage(
                "Muse Agent versi " + appVersion() + ".\n\n" +
                    "Aplikasi pribadi tidak resmi untuk membuka muse.ai dengan " +
                    "profil terpisah per akun. Tidak terafiliasi dengan Muse. " +
                    "Tanpa notifikasi, tanpa kamera/mikrofon, tanpa backup sesi. " +
                    "Tahap 6: putaran pemeriksaan harian, pindah akun " +
                    "dari bilah atas, pengingat lembut kunci, dan " +
                    "ringkasan kelulusan uji. " +
                    "Muse Switcher jangan dihapus sampai masa " +
                    "pengamatan Tahap 3 lolos."
            )
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun formatLastOpened(time: Long): String {
        if (time <= 0L) return "belum pernah"
        val fmt = SimpleDateFormat("d MMM yyyy HH.mm", Locale("in", "ID"))
        return fmt.format(Date(time))
    }
}
