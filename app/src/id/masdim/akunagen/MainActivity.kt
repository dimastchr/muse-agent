package id.masdim.akunagen

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.ContextThemeWrapper
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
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
import android.provider.MediaStore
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
import android.widget.GridLayout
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Muse Agent — Tahap 11: perbaikan unggah gambar galeri untuk
 * avatar per agen (pemilih foto sistem, target akun persisten,
 * berkas dibaca sekali); di atas Tahap 10 (pilihan gambar 3D
 * bernama lucu, pemilih simetris) dan Tahap 9: pop up profesional dan avatar asli per
 * Muse (Aqua, Boo, Astro, Foxi, Pooh dari berkas avatar mereka,
 * Arvi karakter senada peran Experimental); di atas Tahap 8
 * (pemakaian harian enam akun, pengingat lembut kunci aplikasi,
 * dan ringkasan kelulusan uji).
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
// Ukuran sampel decode avatar: pangkat dua terkecil supaya sisi
// terpanjang hasil decode tidak lebih dari sekitar 2x maxDim,
// tanpa memperkecil gambar kecil. Fungsi murni, bisa diuji di JVM.
internal fun avatarSampleSize(width: Int, height: Int, maxDim: Int = 512): Int {
    if (width <= 0 || height <= 0) return 1
    var sample = 1
    while (maxOf(width, height) / (sample * 2) >= maxDim) sample *= 2
    return sample
}

// Baca seluruh aliran sekali saja dengan batas ukuran, supaya
// provider galeri tidak perlu dibuka berulang kali (sebagian
// provider hanya mengizinkan satu kali baca per URI pilihan).
internal fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > maxBytes) throw IllegalArgumentException("gambar terlalu besar")
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

class MainActivity : Activity() {

    private data class Account(val label: String, val profileUuid: String, var lastOpened: Long, var avatar: String? = null, var openCountToday: Int = 0, var openCountDate: String = "", var everEnteredMuse: Boolean = false)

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
    private var pendingAvatarAccountUuid: String? = null
    private var infoPageOpen = false
    private var infoReturnAccount: Account? = null
    // Tahap 12: grup pengaturan tidak lagi terbuka di dashboard;
    // semuanya hidup di halaman Pengaturan tersendiri.
    private var settingsOpen = false
    private var infoReturnToSettings = false
    private var releaseNotesChecked = false

    // Diagnostik login: hanya nama host dan kode error, TANPA jalur URL,
    // query, kode login, atau isi halaman (rencana v2 Bagian 3).
    private val diagEvents = ArrayDeque<String>()
    private fun diag(event: String) {
        diagEvents.addLast(event)
        while (diagEvents.size > 30) diagEvents.removeFirst()
        // Tahap 5: diagnostik disimpan lokal di HP (tetap hanya host
        // dan kode error) supaya tidak hilang bila aplikasi ditutup
        // sebelum Mas Dim sempat menyalinnya. Tidak dikirim ke mana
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
        private const val REQ_AVATAR_IMAGE = 1006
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
        // Mas Dim dialihkan ke luar aplikasi): daftar host persis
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


    // Palet redup profesional: abu-abu muda hangat, kartu hampir putih,
    // teks hitam lembut, aksen seperlunya. Warna terang menyilaukan
    // mata Mas Dim, jadi tidak ada warna mencolok; warna hanya muncul
    // sebagai pastel lembut pada avatar akun dan chip status.
    // Mode gelap mengikuti sistem.
    private data class Palette(
        val night: Boolean,
        val bg: Int, val card: Int, val border: Int,
        val text: Int, val secondary: Int, val ink: Int, val onInk: Int,
        val surfaceMuted: Int, val success: Int, val warning: Int
    )

    private fun themeMode(): String = prefs.getString("theme_mode", "system") ?: "system"

    private fun isNightMode(): Boolean = when (themeMode()) {
        "dark" -> true
        "light" -> false
        else -> (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private fun dialogBuilder(): AlertDialog.Builder {
        val theme = if (isNightMode()) android.R.style.Theme_Material_Dialog_Alert
            else android.R.style.Theme_Material_Light_Dialog_Alert
        return AlertDialog.Builder(ContextThemeWrapper(this, theme))
    }

    // Pop up profesional (Tahap 9): semua dialog aplikasi memakai
    // kartu membulat senada tema abu-abu muda redup / gelap pilihan,
    // lebar proporsional, judul dan isi mengikuti palet, tombol utama
    // terisi tinta dan tombol pendamping lembut. Bukan lagi dialog
    // bawaan polos. Isi dan keputusan tiap dialog tidak berubah.
    private fun AlertDialog.Builder.showStyled(): AlertDialog {
        val dialog = create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
        return dialog
    }

    private fun styleDialog(dialog: AlertDialog) {
        val pal = palette()
        dialog.window?.apply {
            setBackgroundDrawable(roundedBg(pal.card, 28, pal.border))
            setDimAmount(0.45f)
            val width = minOf(dp(430), (resources.displayMetrics.widthPixels * 0.92f).toInt())
            setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val titleId = resources.getIdentifier("alertTitle", "id", "android")
        if (titleId != 0) {
            dialog.findViewById<TextView>(titleId)?.apply {
                setTextColor(pal.text); textSize = 19f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        }
        dialog.findViewById<TextView>(android.R.id.message)?.apply {
            setTextColor(pal.secondary); textSize = 14.5f; setLineSpacing(0f, 1.32f)
        }
        listOf(
            AlertDialog.BUTTON_POSITIVE to true,
            AlertDialog.BUTTON_NEUTRAL to false,
            AlertDialog.BUTTON_NEGATIVE to false
        ).forEach { (which, primary) ->
            dialog.getButton(which)?.apply {
                isAllCaps = false; textSize = 14.5f; stateListAnimator = null
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                if (primary) {
                    setTextColor(pal.onInk); background = roundedBg(pal.ink, 14)
                } else {
                    setTextColor(pal.text); background = roundedBg(pal.surfaceMuted, 14, pal.border)
                }
                setPadding(dp(16), dp(10), dp(16), dp(10))
                (layoutParams as? LinearLayout.LayoutParams)?.apply {
                    leftMargin = dp(4); rightMargin = dp(4); topMargin = dp(6); bottomMargin = dp(8)
                }
            }
        }
    }

    private fun applyWindowTheme() {
        val pal = palette()
        window.statusBarColor = pal.bg
        window.navigationBarColor = pal.bg
        if (Build.VERSION.SDK_INT >= 23) {
            var flags = window.decorView.systemUiVisibility
            flags = if (!pal.night) flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                else flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            if (Build.VERSION.SDK_INT >= 26) {
                flags = if (!pal.night) flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                    else flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
            }
            @Suppress("DEPRECATION") window.decorView.systemUiVisibility = flags
        }
        root?.setBackgroundColor(pal.bg)
    }

    private fun palette(): Palette {
        val night = isNightMode()
        return if (night) Palette(
            night = true,
            bg = Color.rgb(22, 22, 21), card = Color.rgb(34, 34, 33),
            border = Color.rgb(50, 50, 48), text = Color.rgb(242, 242, 238),
            secondary = Color.rgb(168, 168, 162), ink = Color.rgb(232, 232, 226),
            onInk = Color.rgb(26, 26, 25), surfaceMuted = Color.rgb(44, 44, 42),
            success = Color.rgb(139, 184, 138), warning = Color.rgb(216, 178, 110)
        ) else Palette(
            night = false,
            bg = Color.rgb(236, 236, 232), card = Color.rgb(250, 250, 247),
            border = Color.rgb(222, 222, 216), text = Color.rgb(28, 28, 27),
            secondary = Color.rgb(112, 112, 108), ink = Color.rgb(38, 38, 36),
            onInk = Color.rgb(250, 250, 247), surfaceMuted = Color.rgb(238, 238, 233),
            success = Color.rgb(74, 124, 78), warning = Color.rgb(154, 106, 42)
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
        applyWindowTheme()
        if (pendingAvatarFresh()) {
            // Kembali dari pemilih gambar galeri (mungkin proses
            // sempat dibuat ulang Android): jangan kunci ulang dan
            // jangan luncurkan buka kunci, hasil pemilih harus
            // sampai ke onActivityResult lebih dulu. Pengguna tadi
            // sudah membuka kunci sebelum memilih gambar.
            unlocked = true
            showAccountList()
        } else if (lockEnabled() && keyguardSecure()) {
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
        if (unlocked && !pendingAvatarFresh() && lockEnabled() && keyguardSecure() && pausedAt > 0 &&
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
        if (infoPageOpen) {
            val back = infoReturnAccount
            val toSettings = infoReturnToSettings
            infoPageOpen = false
            infoReturnAccount = null
            infoReturnToSettings = false
            when {
                back != null && accounts.any { it.profileUuid == back.profileUuid } ->
                    openAccount(back)
                toSettings -> showSettings()
                else -> showAccountList()
            }
            return
        }
        if (settingsOpen) {
            showAccountList()
            return
        }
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
                val last = o.optLong("last", 0L).coerceAtLeast(0L)
                val countDate = o.optString("open_count_date")
                var count = o.optInt("open_count_today", 0).coerceAtLeast(0)
                if (count == 0 && last > 0 && SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(last)) == SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) count = 1
                accounts.add(Account(label, uuid, last, o.optString("avatar").ifBlank { null }, count, countDate, o.optBoolean("ever_entered_muse", last > 0)))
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
            val obj = JSONObject().put("label", a.label).put("uuid", a.profileUuid).put("last", a.lastOpened)
            a.avatar?.let { obj.put("avatar", it) }
            obj.put("open_count_today", a.openCountToday).put("open_count_date", a.openCountDate).put("ever_entered_muse", a.everEnteredMuse)
            arr.put(obj)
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
        infoPageOpen = false
        settingsOpen = false
        infoReturnToSettings = false
        maybeShowReleaseNotes()
        currentAccount = null
        webView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val pal = palette()

        val layout = column(padding = 20).apply {
            setBackgroundColor(pal.bg)
            setPadding(dp(20), dp(8), dp(20), dp(28))
        }
        layout.addView(dashboardHeader())

        if (!multiProfileSupported()) {
            layout.addView(Spacer(dp(16)))
            layout.addView(infoCard(
                "HP ini tidak mendukung profil WebView terpisah (MULTI_PROFILE), " +
                    "jadi aplikasi menolak membuat akun. Tanpa profil terpisah, sesi " +
                    "antar-akun bisa tercampur. Coba perbarui Android System WebView " +
                    "dari Play Store, lalu buka lagi aplikasi ini."
            ))
            layout.addView(settingsButton())
            layout.addView(footerNote())
            setRoot(scroll(layout))
            return
        }

        if (accounts.isEmpty()) {
            layout.addView(Spacer(dp(16)))
            layout.addView(infoCard(
                "Belum ada akun. Tambahkan akun agen sekunder satu per satu " +
                    "(Boo, Pooh, Astro, Foxi, Aqua), BUKAN akun utama Nobita. " +
                    "Akun utama tetap di aplikasi resmi."
            ))
            layout.addView(primaryButton("+  Tambah akun") { askAddAccount() })
        } else {
            layout.addView(Spacer(dp(18)))
            layout.addView(summaryCard())

            layout.addView(sectionTitle("Akun agen"))
            val accountsCard = cardLayout()
            accounts.forEachIndexed { index, account ->
                if (index > 0) accountsCard.addView(accountDivider())
                accountsCard.addView(accountCard(account))
            }
            layout.addView(accountsCard)
            layout.addView(softButton("+  Tambah akun") { askAddAccount() })
        }

        // Tahap 12: dashboard berhenti di sini. Keamanan,
        // Pengamatan & uji, dan Aplikasi & data (termasuk hasil uji
        // dan diagnostik) tersembunyi di halaman Pengaturan.
        layout.addView(settingsButton())
        layout.addView(footerNote())
        setRoot(scroll(layout))
    }

    // Satu baris ringkas di kaki dashboard: pintu ke semua
    // pengaturan yang dulu terbuka panjang di bawah daftar akun.
    private fun settingsButton(): View =
        softButton("⚙  Pengaturan") { showSettings() }

    // Halaman Pengaturan tersendiri (Tahap 12): isi dan urutan grup
    // sama persis seperti dulu di dashboard, tidak ada fungsi yang
    // hilang. Kunci aplikasi tetap paling atas di grup Keamanan,
    // dan penanda Kunci menyala/mati tetap di kepala dashboard.
    private fun showSettings() {
        settingsOpen = true
        infoPageOpen = false
        infoReturnToSettings = false
        currentAccount = null
        webView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val pal = palette()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(12), 0)
            setBackgroundColor(pal.card)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54)
            )
        }
        bar.addView(iconButton("←", "Kembali ke dashboard") { showAccountList() })
        bar.addView(TextView(this).apply {
            text = "Pengaturan"
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        })
        bar.addView(pill("v" + appVersion(), pal.surfaceMuted, pal.secondary))
        layout.addView(bar)
        layout.addView(View(this).apply {
            setBackgroundColor(pal.border)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            )
        })
        val content = column(padding = 20).apply {
            setPadding(dp(20), dp(2), dp(20), dp(28))
        }
        addSettingsGroups(content)
        if (!keyguardSecure()) {
            content.addView(infoCard(
                "Layar kunci HP belum memakai PIN/pola/biometrik, jadi kunci " +
                    "aplikasi tidak bisa bekerja. Atur kunci layar di pengaturan HP."
            ))
        }
        content.addView(footerNote())
        layout.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(content)
        })
        setRoot(layout)
    }

    // Muat ulang layar yang sedang terbuka: dialog dari halaman
    // Pengaturan kembali ke Pengaturan, bukan terlempar ke dashboard.
    private fun refreshCurrentScreen() {
        if (settingsOpen) showSettings() else showAccountList()
    }

    // Kepala dashboard: maskot dalam tile krem membulat, judul dan
    // subjudul sejajar, chip versi di kanan. Hierarki satu pandangan.
    private fun dashboardHeader(): View {
        val pal = palette()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(2))
        }
        val tile = FrameLayout(this).apply {
            background = roundedBg(
                if (pal.night) Color.rgb(43, 39, 35) else Color.rgb(255, 244, 239),
                18, pal.border
            )
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(58), dp(58))
        }
        tile.addView(appIcon(dp(58)).apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        })
        header.addView(tile)
        val headerText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        headerText.addView(TextView(this).apply {
            text = "Muse Agent"
            textSize = 24f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
            includeFontPadding = false
        })
        headerText.addView(TextView(this).apply {
            text = "Pengalih akun muse.ai, profil terpisah"
            textSize = 13f
            setTextColor(pal.secondary)
            setPadding(0, dp(4), 0, 0)
            includeFontPadding = false
        })
        header.addView(headerText)
        val headerBadges = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        headerBadges.addView(pill("v" + appVersion(), pal.surfaceMuted, pal.secondary))
        val secure = lockEnabled() && keyguardSecure()
        headerBadges.addView(pill(if (secure) "● Kunci menyala" else "○ Kunci mati",
            if (secure) (if (pal.night) Color.rgb(38,54,40) else Color.rgb(226,238,226)) else (if (pal.night) Color.rgb(58,46,30) else Color.rgb(246,233,214)),
            if (secure) pal.success else pal.warning).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
        })
        header.addView(headerBadges)
        return header
    }

    // Kartu ringkasan hari ini: satu-satunya bidang gelap di dashboard,
    // jadi mata langsung tahu keadaan enam akun. Indikator segmen per
    // akun dan satu tombol tindakan berikutnya di dalamnya. Murni
    // penanda lokal; aplikasi tidak membuka akun sendiri.
    private fun summaryCard(): View {
        val cream = Color.rgb(250, 250, 247)
        val creamSoft = Color.argb(175, 250, 250, 247)
        val openedTodayCount = accounts.count { openedToday(it) }
        val staleCount = accounts.count {
            it.lastOpened > 0 &&
                System.currentTimeMillis() - it.lastOpened > 3L * 86_400_000L
        }
        val neverCount = accounts.count { it.lastOpened <= 0L }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(43, 43, 41), Color.rgb(64, 64, 60))
            ).apply { cornerRadius = dp(24).toFloat() }
            clipToOutline = true
            elevation = dp(2).toFloat()
            setPadding(dp(20), dp(18), dp(20), dp(18))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            text = "RINGKASAN HARI INI"
            textSize = 11.5f
            letterSpacing = 0.14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(creamSoft)
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        })
        topRow.addView(TextView(this).apply {
            text = "${accounts.size} akun agen"
            textSize = 12f
            setTextColor(creamSoft)
            includeFontPadding = false
        })
        card.addView(topRow)
        card.addView(TextView(this).apply {
            text = "$openedTodayCount dari ${accounts.size} akun dibuka"
            textSize = 23f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(cream)
            includeFontPadding = false
            setPadding(0, dp(10), 0, 0)
        })
        card.addView(TextView(this).apply {
            text = when {
                staleCount > 0 ->
                    "$staleCount akun belum diperiksa lebih dari 3 hari"
                neverCount > 0 ->
                    "$neverCount akun belum pernah dibuka"
                openedTodayCount == accounts.size ->
                    "Semua akun sudah dibuka hari ini."
                else ->
                    "${accounts.size - openedTodayCount} akun belum dibuka hari ini."
            }
            textSize = 13f
            setTextColor(creamSoft)
            setPadding(0, dp(5), 0, 0)
            includeFontPadding = false
        })
val totalOpensToday = accounts.sumOf { if (openedToday(it)) it.openCountToday.coerceAtLeast(1) else 0 }
        val attention = staleCount + neverCount
        card.addView(TextView(this).apply {
            text = buildString {
                append("Total dibuka hari ini: ").append(totalOpensToday).append(" kali")
                if (attention > 0) append("  •  ").append(attention).append(" perlu perhatian")
                if (accounts.isNotEmpty() && accounts.all { it.lastOpened > 0 }) {
                    append("\nTerakhir semua akun dibuka: ")
                    append(formatLastOpened(accounts.minOf { it.lastOpened }))
                }
            }
            textSize = 12.5f; setTextColor(creamSoft); setLineSpacing(0f,1.25f)
            setPadding(0, dp(7), 0, 0); includeFontPadding = false
        })
        // Indikator segmen: satu segmen per akun, terang bila sudah
        // dibuka hari ini.
        val segments = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(16), 0, 0)
        }
        accounts.forEachIndexed { index, account ->
            segments.addView(View(this).apply {
                background = roundedBg(
                    if (openedToday(account)) cream
                    else Color.argb(64, 250, 250, 247), 3
                )
                layoutParams = LinearLayout.LayoutParams(0, dp(5), 1f).apply {
                    if (index < accounts.size - 1) rightMargin = dp(6)
                }
            })
        }
        card.addView(segments)

        // Putaran pemeriksaan harian (Tahap 6): satu ketuk membuka
        // akun yang paling lama belum dibuka hari ini. Bila semua
        // sudah dibuka dan pengamatan belum ditandai, tombolnya
        // menjadi ajakan menandai, tetap lewat dialog konfirmasi.
        val nextToCheck = accounts.filter { !openedToday(it) }
            .minByOrNull { it.lastOpened }
        when {
            nextToCheck != null -> card.addView(summaryButton(
                "Periksa berikutnya: ${nextToCheck.label}"
            ) { openAccount(nextToCheck) })
            todayKey() !in observationCheckDays() -> card.addView(summaryButton(
                "Tandai pengamatan hari ini"
            ) { confirmMarkObservation() })
        }
        return card
    }

    private fun summaryButton(text: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.rgb(38, 38, 36))
            background = roundedBg(Color.rgb(250, 250, 247), 14)
            stateListAnimator = null
            minHeight = dp(48)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
    }

    // Pengaturan terkelompok menurut maksudnya, bukan satu daftar
    // panjang: keamanan, pengamatan dan uji, aplikasi dan data.
    // Sejak Tahap 12 grup ini hanya tampil di halaman Pengaturan,
    // tidak lagi terbuka di dashboard.
    private fun addSettingsGroups(layout: LinearLayout) {
        val pal = palette()

        layout.addView(sectionTitle("Keamanan"))
        val securityCard = cardLayout()
        val lockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
        }
        val lockTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        lockTexts.addView(TextView(this).apply {
            text = "Kunci aplikasi"
            textSize = 15.5f
            setTextColor(pal.text)
            includeFontPadding = false
        })
        lockTexts.addView(TextView(this).apply {
            text = "PIN/pola/biometrik layar kunci"
            textSize = 12.5f
            setTextColor(pal.secondary)
            setPadding(0, dp(3), 0, 0)
            includeFontPadding = false
        })
        lockRow.addView(lockTexts)
        lockRow.addView(Switch(this).apply {
            isChecked = lockEnabled()
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.onInk, pal.secondary)
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.ink, pal.surfaceMuted)
            )
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("lock_enabled", checked).apply()
                if (checked && !keyguardSecure()) {
                    toast("Layar kunci HP belum aman. Atur PIN/pola di pengaturan HP dulu.")
                }
            }
        })
        securityCard.addView(lockRow)
        layout.addView(securityCard)

        if (!graduationPassed()) {
            layout.addView(sectionTitle("Pengamatan & uji"))
            val observationCard = cardLayout()
            observationCard.addView(observationSummaryRow())
            observationCard.addView(divider())
            observationCard.addView(settingsRow(
                "Ringkasan kelulusan uji", graduationSubtitle()
            ) { showGraduation() })
            layout.addView(observationCard)
        }

        layout.addView(sectionTitle("Aplikasi & data"))
        val appCard = cardLayout()
        appCard.addView(settingsRow("Mode tampilan", themeModeLabel()) { askThemeMode() })
        appCard.addView(divider())
        appCard.addView(settingsRow("Tentang", "Muse Agent versi " + appVersion()) { showAbout() })
        appCard.addView(divider())
        appCard.addView(settingsRow("Privasi", "Data lokal, tanpa pelacak, izin hanya internet") { showPrivacy() })
        appCard.addView(divider())
        appCard.addView(settingsRow("Bantuan", "Tambah akun, login kode, avatar, dan hapus profil") { showHelp() })
        appCard.addView(divider())
        appCard.addView(settingsRow("Catatan rilis", "Yang baru di versi " + appVersion()) { showReleaseNotes(false) })
        appCard.addView(divider())
        appCard.addView(settingsRow(
            "Cadangan daftar akun",
            "Simpan/pulihkan nama dan urutan akun, tanpa sesi login dan tanpa avatar"
        ) { showAccountBackup() })
        appCard.addView(divider())
        appCard.addView(settingsRow("Periksa kesiapan", "Profil terpisah, WebView, kunci, dan pengamatan") { showReadiness() })
        appCard.addView(divider())
        appCard.addView(settingsRow("Diagnostik", "Host dan kode error lokal saja") { showDiagnostics() })
        if (graduationPassed()) {
            appCard.addView(divider())
            appCard.addView(settingsRow("Ringkasan kelulusan uji", graduationSubtitle()) { showGraduation() })
        }
        appCard.addView(divider())
        appCard.addView(settingsRow(
            "Kriteria berhenti",
            "Tanda untuk berhenti dan kembali ke aplikasi resmi"
        ) { showStopCriteria() })
        layout.addView(appCard)
    }

    // Latar membulat seragam untuk tile, chip, dan tombol lembut.
    private fun roundedBg(color: Int, radiusDp: Int, strokeColor: Int? = null):
        GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    // Chip kecil membulat penuh: versi, status akun.
    private fun pill(text: String, bg: Int, fg: Int): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(fg)
            background = roundedBg(bg, 999)
            includeFontPadding = false
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
    }

    // Tombol sekunder proporsional: bidang kartu, garis tipis, teks
    // tinta. Untuk tindakan pendukung seperti Tambah akun, supaya
    // tidak bersaing dengan kartu ringkasan.
    private fun softButton(text: String, onClick: () -> Unit): Button {
        val pal = palette()
        return Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
            background = roundedBg(pal.card, 16, pal.border)
            stateListAnimator = null
            minHeight = dp(54)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2); bottomMargin = dp(4) }
        }
    }

    private fun accountDivider(): View {
        val pal = palette()
        return View(this).apply {
            setBackgroundColor(pal.border)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { leftMargin = dp(78); rightMargin = dp(16) }
        }
    }

    // Baris pengaturan yang bisa diketuk: judul + keterangan kecil.
    private fun settingsRow(title: String, subtitle: String, onClick: () -> Unit): View {
        val pal = palette()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(12), dp(13))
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
            textSize = 15.5f
            setTextColor(pal.text)
            includeFontPadding = false
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            textSize = 12.5f
            setTextColor(pal.secondary)
            setLineSpacing(0f, 1.2f)
            setPadding(0, dp(3), dp(8), 0)
            includeFontPadding = false
        })
        row.addView(texts)
        row.addView(TextView(this).apply {
            text = "›"
            textSize = 20f
            setTextColor(pal.secondary)
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(32))
        })
        return row
    }

    // Tahap 3 (rencana v2 Bagian 9): masa pengamatan sekitar satu pekan
    // pemakaian normal sesudah akun selebihnya ditambah satu per satu.
    // Penanda ini murni lokal (tanggal mulai di SharedPreferences),
    // tidak menghubungi muse.ai dan bukan polling.
    private fun themeModeLabel(): String = when (themeMode()) {
        "light" -> "Terang"; "dark" -> "Gelap"; else -> "Ikuti sistem"
    }

    private fun askThemeMode() {
        val labels = arrayOf("Ikuti sistem", "Terang", "Gelap")
        val values = arrayOf("system", "light", "dark")
        val checked = values.indexOf(themeMode()).coerceAtLeast(0)
        dialogBuilder().setTitle("Mode tampilan")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                prefs.edit().putString("theme_mode", values[which]).apply()
                dialog.dismiss(); applyWindowTheme(); refreshCurrentScreen()
            }
            .setNegativeButton("Batal", null).showStyled()
    }

    private fun observationSummaryRow(): View {
        val start = prefs.getLong("observation_start", 0L)
        val marked = observationCheckDays().size
        val subtitle = if (start <= 0L) "Belum dimulai • ketuk untuk mulai ±7 hari"
            else "Hari ke-${observationDay()} dari ±7 • $marked hari ditandai" +
                if (todayKey() in observationCheckDays()) " • hari ini diperiksa" else " • hari ini belum ditandai"
        return settingsRow("Masa pengamatan", subtitle) { showObservationActions() }
    }

    private fun showObservationActions() {
        val start = prefs.getLong("observation_start", 0L)
        val message = if (start <= 0L)
            "Masa pengamatan ±7 hari belum dimulai. Pakai aplikasi secara wajar, tambah akun satu per satu, dan tandai hari sesudah memeriksa sesi."
        else "Hari ke-${observationDay()} dari ±7, mulai ${formatLastOpened(start)}. ${observationCheckDays().size} hari ditandai. Perhatikan verifikasi berulang, sesi berakhir sendiri, atau tanda pembatasan. Muse Switcher jangan dihapus sampai lolos."
        dialogBuilder().setTitle("Masa pengamatan").setMessage(message)
            .setPositiveButton(if (start <= 0L) "Mulai" else "Tandai hari ini") { _, _ ->
                if (start <= 0L) {
                    prefs.edit().putLong("observation_start", System.currentTimeMillis()).apply()
                    toast("Masa pengamatan dimulai."); refreshCurrentScreen()
                } else confirmMarkObservation()
            }
            .setNeutralButton(if (start <= 0L) null else "Ulangi hitungan") { _, _ ->
                prefs.edit().putLong("observation_start", System.currentTimeMillis()).apply(); refreshCurrentScreen()
            }
            .setNegativeButton("Tutup", null).showStyled()
    }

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
                dialogBuilder()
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
                    .showStyled()
            }
        }
    }

    // Catatan pengamatan harian (Tahap 5): Mas Dim menandai hari ia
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
    // sudah diperiksa; itu tetap penilaian Mas Dim sendiri.
    private fun openedToday(account: Account): Boolean {
        if (account.lastOpened <= 0L) return false
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return fmt.format(Date(account.lastOpened)) == fmt.format(Date())
    }

    // Kartu pengingat lembut kunci aplikasi. "Nanti saja" menunda
    // pengingat 3 hari; kunci tidak pernah dinyalakan tanpa ketukan
    // Mas Dim sendiri.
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
            text = "Enam sesi agen ada di aplikasi ini. Menyalakan kunci " +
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
    // keputusan Mas Dim sesudah memeriksa, bukan otomatis karena
    // akun pernah dibuka.
    private fun confirmMarkObservation() {
        val started = prefs.getLong("observation_start", 0L) > 0L
        val alreadyToday = todayKey() in observationCheckDays()
        dialogBuilder()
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
                    refreshCurrentScreen()
                }
            }
            .setNegativeButton(if (alreadyToday) null else "Batal", null)
            .showStyled()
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
    // izin) ditandai sendiri oleh Mas Dim sesudah benar-benar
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
                        "Mas Dim memutuskan. Akun utama Nobita tetap " +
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
        dialogBuilder()
            .setTitle("Ringkasan kelulusan uji")
            .setMessage(text)
            .setPositiveButton("Salin ringkasan") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("kelulusan", text))
                toast("Ringkasan kelulusan tersalin. Tempel ke chat Nobita.")
            }
            .setNeutralButton("Tandai uji manual") { _, _ -> askManualChecks() }
            .setNegativeButton("Tutup", null)
            .showStyled()
    }

    private fun askManualChecks() {
        val labels = manualChecks.map { it.second }.toTypedArray()
        val checked = manualChecks.map { manualCheckDone(it.first) }
            .toBooleanArray()
        dialogBuilder()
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
                refreshCurrentScreen()
                showGraduation()
            }
            .setNegativeButton("Batal", null)
            .showStyled()
    }

    // Panel periksa kesiapan (Tahap 5): ringkasan keadaan lokal untuk
    // masa pengamatan dan laporan ke Nobita. Tanpa nama akun, tanpa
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
        dialogBuilder()
            .setTitle("Periksa kesiapan")
            .setMessage(text)
            .setPositiveButton("Salin ringkasan") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("kesiapan", text))
                toast("Ringkasan kesiapan tersalin. Tempel ke chat Nobita.")
            }
            .setNegativeButton("Tutup", null)
            .showStyled()
    }

    // Kriteria berhenti (rencana v2 Bagian 10), diringkas di dalam
    // aplikasi supaya keputusan berhenti diambil dari bukti.
    private fun showStopCriteria() {
        dialogBuilder()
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
            .showStyled()
    }

    // Penanda terakhir dibuka relatif. Status hari ini / perlu
    // diperiksa ditampilkan sebagai chip di baris akun, jadi teks
    // ini cukup waktu relatifnya saja, tidak berulang.
    private fun lastOpenedText(time: Long): String {
        if (time <= 0L) return "Belum pernah dibuka"
        val diff = System.currentTimeMillis() - time
        val rel = when {
            diff < 60_000L -> "baru saja"
            diff < 3_600_000L -> "${diff / 60_000L} menit lalu"
            diff < 86_400_000L -> "${diff / 3_600_000L} jam lalu"
            else -> "${diff / 86_400_000L} hari lalu"
        }
        return "Terakhir dibuka $rel"
    }

    // Keterangan tidak resmi: kecil, di bawah, tidak mengganggu.
    private fun footerNote(): TextView {
        val pal = palette()
        return TextView(this).apply {
            text = "Muse Agent Versi " + appVersion() +
                "\nAplikasi pribadi dikembangkan oleh Dimas Yuli Rakasiwi, S.Pd"
            textSize = 11.5f
            setTextColor(pal.secondary)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.3f)
            setPadding(dp(24), dp(20), dp(24), dp(6))
        }
    }

    private fun cardLayout(): LinearLayout {
        val pal = palette()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(pal.card, 22, pal.border)
            clipToOutline = true
            elevation = dp(1).toFloat()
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
            ).apply { leftMargin = dp(16); rightMargin = dp(16) }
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

    // Avatar per agen (Tahap 8): gambar bawaan digambar lokal oleh
    // aplikasi atau gambar galeri yang diperkecil dan disimpan hanya
    // di penyimpanan internal. Tidak diunggah, tidak ikut cadangan
    // daftar akun, dan tidak mengubah foto profil akun Muse.
    private data class DefaultAvatar(val key: String, val name: String, val bg: Int, val body: Int, val accent: Int, val kind: String)
    private val defaultAvatars = listOf(
        // Enam pertama adalah avatar Muse mereka sendiri (berkas
        // avatar_aqua/boo/astro/foxi/pooh dari avatar Muse masing-
        // masing; Arvi belum punya berkas avatar, dibuatkan karakter
        // burung hantu penjelajah berkompas senada peran Experimental).
        DefaultAvatar("aqua", "Aqua", Color.rgb(214,242,246), Color.rgb(64,178,199), Color.rgb(24,105,128), "drop"),
        DefaultAvatar("boo", "Boo", Color.rgb(237,228,246), Color.rgb(124,82,155), Color.rgb(78,48,105), "book"),
        DefaultAvatar("astro", "Astro", Color.rgb(228,234,242), Color.rgb(245,145,55), Color.rgb(70,92,120), "star"),
        DefaultAvatar("foxi", "Foxi", Color.rgb(250,231,218), Color.rgb(232,124,58), Color.rgb(150,72,32), "fox"),
        DefaultAvatar("pooh", "Pooh", Color.rgb(252,240,205), Color.rgb(242,183,64), Color.rgb(196,48,42), "bear"),
        DefaultAvatar("arvi", "Arvi", Color.rgb(224,234,243), Color.rgb(96,128,158), Color.rgb(28,140,140), "compass"),
        DefaultAvatar("mascot", "Mochi", Color.rgb(255,244,239), Color.rgb(216,190,160), Color.rgb(122,92,64), "mascot"),
        DefaultAvatar("chat", "Boba", Color.rgb(226,238,226), Color.rgb(116,171,122), Color.rgb(64,112,70), "chat"),
        DefaultAvatar("moon", "Bobo", Color.rgb(232,228,244), Color.rgb(150,140,196), Color.rgb(90,80,138), "moon"),
        DefaultAvatar("leaf", "Pucuk", Color.rgb(224,240,220), Color.rgb(124,184,116), Color.rgb(66,116,60), "leaf"),
        DefaultAvatar("rocket", "Wus", Color.rgb(246,226,220), Color.rgb(216,116,104), Color.rgb(138,64,54), "rocket"),
        DefaultAvatar("owl", "Kicau", Color.rgb(238,230,218), Color.rgb(168,140,104), Color.rgb(102,80,54), "owl")
    )

    // Otomatis sesuai nama akun: kata pertama nama dicocokkan, jadi
    // "Boo", "boo", dan "Boo (School)" sama-sama memakai avatar Boo.
    private fun defaultAvatarForLabel(label: String): DefaultAvatar? {
        val firstWord = label.trim().lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+")).firstOrNull { it.isNotEmpty() }
        return defaultAvatars.firstOrNull { it.key == firstWord }
    }

    // Bitmap avatar bawaan (Tahap 10): kedua belas pilihan memakai
    // gambar 3D yang dibundel sebagai drawable avatar_<kunci> —
    // enam avatar Muse asli dan enam gambar 3D hasil generate
    // bernama lucu (Mochi, Boba, Bobo, Pucuk, Wus, Kicau). Bila
    // drawable tidak ditemukan, kembali ke gambar lokal supaya
    // tidak pernah kosong.
    private fun defaultAvatarBitmap(a: DefaultAvatar, size: Int): Bitmap {
        val id = resources.getIdentifier("avatar_" + a.key, "drawable", packageName)
        if (id != 0) {
            try {
                val bmp = BitmapFactory.decodeResource(resources, id)
                if (bmp != null) return bmp
            } catch (e: Exception) { }
        }
        return drawDefaultAvatar(a, size)
    }

    private fun effectiveAvatar(account: Account): String? = when {
        account.avatar == "none" -> null
        !account.avatar.isNullOrBlank() -> account.avatar
        else -> defaultAvatarForLabel(account.label)?.let { "default:${it.key}" }
    }

    private fun avatarFile(account: Account): File =
        File(File(filesDir, "avatars"), account.profileUuid + ".png")

    private fun avatarBitmap(account: Account): Bitmap? {
        val eff = effectiveAvatar(account) ?: return null
        if (eff == "custom") {
            val f = avatarFile(account)
            if (!f.isFile) return null
            return try { BitmapFactory.decodeFile(f.absolutePath) } catch (e: Exception) { null }
        }
        if (eff.startsWith("default:")) {
            val key = eff.removePrefix("default:")
            return defaultAvatars.firstOrNull { it.key == key }?.let { defaultAvatarBitmap(it, 192) }
        }
        return null
    }

    private fun drawDefaultAvatar(a: DefaultAvatar, size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = a.bg; c.drawCircle(size/2f, size/2f, size/2f, paint)
        paint.color = a.body
        val cx = size/2f; val cy = size/2f
        when (a.kind) {
            "drop" -> { val path = Path(); path.moveTo(cx, size*0.16f); path.cubicTo(size*0.72f,size*0.48f,size*0.78f,size*0.62f,size*0.70f,size*0.76f); path.cubicTo(size*0.60f,size*0.90f,size*0.40f,size*0.90f,size*0.30f,size*0.76f); path.cubicTo(size*0.22f,size*0.62f,size*0.28f,size*0.48f,cx,size*0.16f); c.drawPath(path,paint) }
            "book" -> { c.drawRoundRect(RectF(size*.24f,size*.24f,size*.76f,size*.78f),size*.06f,size*.06f,paint); paint.color=Color.WHITE; c.drawRoundRect(RectF(size*.32f,size*.32f,size*.68f,size*.70f),size*.04f,size*.04f,paint); paint.color=a.accent; c.drawRect(cx-size*.015f,size*.32f,cx+size*.015f,size*.70f,paint) }
            "star" -> { val path=Path(); for(i in 0 until 10){ val r=if(i%2==0)size*.34f else size*.15f; val ang=Math.PI/2+i*Math.PI/5; val x=cx+(r*Math.cos(ang)).toFloat(); val y=cy-(r*Math.sin(ang)).toFloat(); if(i==0)path.moveTo(x,y)else path.lineTo(x,y)}; path.close(); c.drawPath(path,paint) }
            "fox" -> { val path=Path(); path.moveTo(size*.24f,size*.22f); path.lineTo(size*.42f,size*.36f); path.lineTo(size*.58f,size*.36f); path.lineTo(size*.76f,size*.22f); path.lineTo(size*.72f,size*.58f); path.lineTo(cx,size*.84f); path.lineTo(size*.28f,size*.58f); path.close(); c.drawPath(path,paint); paint.color=Color.WHITE; c.drawCircle(cx,size*.68f,size*.15f,paint) }
            "bear", "owl" -> { c.drawCircle(size*.30f,size*.30f,size*.14f,paint); c.drawCircle(size*.70f,size*.30f,size*.14f,paint); c.drawCircle(cx,cy,size*.32f,paint); paint.color=Color.rgb(255,248,232); c.drawOval(RectF(size*.34f,size*.46f,size*.66f,size*.78f),paint) }
            "compass" -> { c.drawCircle(cx,cy,size*.34f,paint); paint.color=Color.WHITE; c.drawCircle(cx,cy,size*.27f,paint); paint.color=a.accent; val path=Path(); path.moveTo(cx,size*.28f); path.lineTo(size*.60f,cy); path.lineTo(cx,size*.72f); path.lineTo(size*.40f,cy); path.close(); c.drawPath(path,paint) }
            "chat" -> { c.drawRoundRect(RectF(size*.20f,size*.26f,size*.80f,size*.68f),size*.16f,size*.16f,paint); val path=Path(); path.moveTo(size*.36f,size*.66f); path.lineTo(size*.34f,size*.84f); path.lineTo(size*.54f,size*.68f); path.close(); c.drawPath(path,paint); paint.color=Color.WHITE; listOf(.38f,.50f,.62f).forEach{c.drawCircle(size*it,size*.47f,size*.035f,paint)} }
            "moon" -> { c.drawCircle(cx,cy,size*.32f,paint); paint.color=a.bg; c.drawCircle(size*.62f,size*.40f,size*.27f,paint) }
            "leaf" -> { val path=Path(); path.moveTo(size*.28f,size*.76f); path.cubicTo(size*.24f,size*.38f,size*.50f,size*.22f,size*.78f,size*.22f); path.cubicTo(size*.78f,size*.56f,size*.58f,size*.78f,size*.28f,size*.76f); c.drawPath(path,paint); paint.color=a.accent; paint.strokeWidth=size*.035f; paint.style=Paint.Style.STROKE; c.drawLine(size*.30f,size*.74f,size*.72f,size*.30f,paint); paint.style=Paint.Style.FILL }
            "rocket" -> { c.drawOval(RectF(size*.36f,size*.16f,size*.64f,size*.72f),paint); paint.color=a.accent; c.drawCircle(cx,size*.40f,size*.09f,paint); val path=Path(); path.moveTo(size*.38f,size*.62f); path.lineTo(size*.22f,size*.82f); path.lineTo(size*.42f,size*.76f); path.moveTo(size*.62f,size*.62f); path.lineTo(size*.78f,size*.82f); path.lineTo(size*.58f,size*.76f); c.drawPath(path,paint) }
            else -> { c.drawRoundRect(RectF(size*.27f,size*.18f,size*.73f,size*.84f),size*.24f,size*.24f,paint); paint.color=Color.rgb(255,250,240); c.drawOval(RectF(size*.34f,size*.34f,size*.66f,size*.62f),paint) }
        }
        if (a.kind !in listOf("book","compass","chat","moon","leaf","rocket","star")) {
            paint.color = Color.rgb(48,40,34)
            c.drawCircle(size*.42f,size*.50f,size*.032f,paint); c.drawCircle(size*.58f,size*.50f,size*.032f,paint)
            paint.style=Paint.Style.STROKE; paint.strokeWidth=size*.028f; paint.strokeCap=Paint.Cap.ROUND
            c.drawArc(RectF(size*.43f,size*.50f,size*.57f,size*.64f),15f,150f,false,paint); paint.style=Paint.Style.FILL
            paint.color=Color.argb(150,244,160,160); c.drawCircle(size*.36f,size*.58f,size*.045f,paint); c.drawCircle(size*.64f,size*.58f,size*.045f,paint)
        }
        return bmp
    }

    private fun circularAvatarView(account: Account, sizeDp: Int): View {
        val bmp = avatarBitmap(account)
        if (bmp == null) {
            val (bg, fg) = avatarColors(account.label)
            return TextView(this).apply {
                text = account.label.trim().firstOrNull()?.uppercase() ?: "?"
                textSize = (sizeDp * 0.38f); gravity = Gravity.CENTER; includeFontPadding=false
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setTextColor(fg)
                background = GradientDrawable().apply { shape=GradientDrawable.OVAL; setColor(bg) }
                layoutParams = FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
                contentDescription = "Avatar " + account.label
            }
        }
        return ImageView(this).apply {
            setImageBitmap(bmp); scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape=GradientDrawable.OVAL; setColor(Color.TRANSPARENT) }
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setOval(0,0,view.width,view.height)
                }
            }
            layoutParams = FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            contentDescription = "Avatar " + account.label
        }
    }

    private fun askAvatar(account: Account) {
        val pal = palette()
        val content = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(8),dp(18),dp(8)) }
        content.addView(TextView(this).apply {
            text="Enam gambar pertama adalah avatar Muse Aqua, Boo, Astro, Foxi, Pooh, dan Arvi, otomatis terpasang sesuai nama akun. Enam lainnya gambar 3D bernama lucu: Mochi, Boba, Bobo, Pucuk, Wus, dan Kicau. Pilih gambar lain atau ambil dari galeri bila mau; gambar hanya tersimpan lokal di HP ini, tidak diunggah dan tidak ikut cadangan daftar akun."
            textSize=13f; setTextColor(pal.secondary); setLineSpacing(0f,1.25f); setPadding(0,0,0,dp(12))
        })
        // Grid simetris (Tahap 10): empat kolom berbobot sama dan
        // memenuhi lebar kartu, jadi jarak antar pilihan rata kiri
        // kanan tanpa ruang kosong timpang di kanan.
        val grid = GridLayout(this).apply {
            columnCount=4
            layoutParams=LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val dialogRef = arrayOfNulls<AlertDialog>(1)
        for ((index, a) in defaultAvatars.withIndex()) {
            val cell = LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER_HORIZONTAL
                setPadding(dp(2),dp(6),dp(2),dp(6)); isClickable=true; isFocusable=true; foreground=ripple()
                layoutParams=GridLayout.LayoutParams(
                    GridLayout.spec(index / 4),
                    GridLayout.spec(index % 4, 1f)
                ).apply { width=0 }
                setOnClickListener {
                    account.avatar = "default:${a.key}"; saveAccounts(); dialogRef[0]?.dismiss()
                    toast("Avatar ${account.label} diganti: ${a.name}."); showAccountList()
                }
            }
            cell.addView(ImageView(this).apply {
                setImageBitmap(defaultAvatarBitmap(a,160)); scaleType=ImageView.ScaleType.CENTER_CROP; clipToOutline=true
                outlineProvider=object:android.view.ViewOutlineProvider(){override fun getOutline(v:View,o:android.graphics.Outline){o.setOval(0,0,v.width,v.height)}}
                layoutParams=LinearLayout.LayoutParams(dp(60),dp(60)); contentDescription=a.name
            })
            cell.addView(TextView(this).apply { text=a.name; textSize=11f; gravity=Gravity.CENTER; setTextColor(pal.secondary); maxLines=1; includeFontPadding=false; setPadding(0,dp(5),0,0) })
            grid.addView(cell)
        }
        content.addView(grid)
        val dialog = dialogBuilder().setTitle("Gambar ${account.label}")
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("Pilih dari galeri") { _, _ -> startAvatarPicker(account) }
            .setNeutralButton("Hapus gambar") { _, _ -> removeAvatar(account) }
            .setNegativeButton("Batal", null).create()
        dialogRef[0]=dialog; dialog.setOnShowListener { styleDialog(dialog) }; dialog.show()
    }

    // Target avatar disimpan persisten, bukan hanya di memori:
    // bila Android membuat ulang proses saat pemilih galeri terbuka,
    // hasil pilihan tetap tahu akun mana yang diganti gambarnya.
    // Sebelumnya target hilang dan pilihan gagal diam-diam.
    private fun pendingAvatarFresh(): Boolean {
        val uuid = pendingAvatarAccountUuid
            ?: prefs.getString("pending_avatar_uuid", null)
        if (uuid.isNullOrBlank()) return false
        val at = prefs.getLong("pending_avatar_at", 0L)
        return at > 0L && System.currentTimeMillis() - at < 10L * 60 * 1000
    }

    private fun clearPendingAvatar() {
        pendingAvatarAccountUuid = null
        prefs.edit().remove("pending_avatar_uuid")
            .remove("pending_avatar_at").apply()
    }

    private fun startAvatarPicker(account: Account) {
        pendingAvatarAccountUuid = account.profileUuid
        prefs.edit()
            .putString("pending_avatar_uuid", account.profileUuid)
            .putLong("pending_avatar_at", System.currentTimeMillis())
            .apply()
        // Pemilih foto sistem (Android 13+) membuka galeri sungguhan
        // tanpa izin apa pun. ACTION_OPEN_DOCUMENT sebelumnya membuka
        // aplikasi Files, tempat foto galeri/unduhan sering tidak
        // terlihat. Cadangan untuk Android lama: ACTION_GET_CONTENT,
        // lalu ACTION_OPEN_DOCUMENT. Semua pemilih sistem, tanpa
        // izin penyimpanan/galeri baru.
        val intents = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= 33) {
            intents.add(Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                type = "image/*"
            })
        }
        intents.add(Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_MIME_TYPES,
                arrayOf("image/png", "image/jpeg", "image/webp", "image/gif"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        intents.add(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        for (intent in intents) {
            try {
                startActivityForResult(intent, REQ_AVATAR_IMAGE)
                return
            } catch (e: Exception) {
                // Coba pemilih berikutnya.
            }
        }
        clearPendingAvatar()
        toast("Pemilih gambar tidak tersedia di HP ini.")
    }

    private fun removeAvatar(account: Account) {
        try { avatarFile(account).delete() } catch (e: Exception) { }
        account.avatar = "none"; saveAccounts(); toast("Gambar ${account.label} dihapus, kembali ke inisial."); showAccountList()
    }

    private fun saveCustomAvatar(account: Account, source: Uri) {
        try {
            // Berkas dibaca SEKALI jadi byte di memori (batas 32 MB),
            // lalu batas ukuran, decode, dan EXIF semuanya dari byte
            // yang sama. Sebelumnya URI dibuka tiga kali; sebagian
            // provider galeri/foto awan hanya mengizinkan satu kali
            // baca, sehingga pembacaan kedua gagal dan gambar
            // ditolak padahal berkasnya sah.
            val bytes = contentResolver.openInputStream(source)?.use {
                readBoundedBytes(it, 32 * 1024 * 1024)
            } ?: throw Exception("gambar tidak bisa dibuka")
            if (bytes.isEmpty()) throw Exception("berkas gambar kosong")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(ByteArrayInputStream(bytes), null, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
                throw Exception("berkas bukan gambar PNG/JPG yang terbaca")
            val opts = BitmapFactory.Options().apply {
                inSampleSize = avatarSampleSize(bounds.outWidth, bounds.outHeight)
            }
            var bmp = BitmapFactory.decodeStream(ByteArrayInputStream(bytes), null, opts)
                ?: throw Exception("gambar tidak bisa dibaca, coba PNG atau JPG lain")
            // Orientasi EXIF bila ada, supaya foto potret tidak miring
            // dan foto cermin tidak terbalik.
            try {
                val exif = android.media.ExifInterface(ByteArrayInputStream(bytes))
                val orientation = exif.getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL)
                val matrix = Matrix()
                when (orientation) {
                    android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                        matrix.postScale(-1f, 1f)
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 ->
                        matrix.postRotate(180f)
                    android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                        matrix.postRotate(180f); matrix.postScale(-1f, 1f)
                    }
                    android.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
                        matrix.postRotate(270f); matrix.postScale(-1f, 1f)
                    }
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 ->
                        matrix.postRotate(90f)
                    android.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
                        matrix.postRotate(90f); matrix.postScale(-1f, 1f)
                    }
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 ->
                        matrix.postRotate(270f)
                }
                if (!matrix.isIdentity) {
                    bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
                }
            } catch (e: Exception) { }
            val side = minOf(bmp.width, bmp.height)
            val cropped = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
            val scaled = Bitmap.createScaledBitmap(cropped, 256, 256, true)
            val dir = File(filesDir, "avatars"); if (!dir.exists()) dir.mkdirs()
            // Tulis ke berkas sementara dulu, ganti yang lama hanya
            // bila penulisan terbukti utuh.
            val tmp = File(dir, account.profileUuid + ".tmp.png")
            val written = FileOutputStream(tmp).use {
                scaled.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            if (!written || tmp.length() <= 0L) {
                tmp.delete()
                throw Exception("gambar gagal disimpan")
            }
            val target = avatarFile(account)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true); tmp.delete()
            }
            account.avatar = "custom"; saveAccounts()
            toast("Avatar ${account.label} tersimpan lokal."); showAccountList()
        } catch (e: Exception) {
            toast("Gambar tidak bisa dipakai (${e.message}). Avatar tidak diubah.")
        }
    }

    // Baris akun dalam satu kartu terkelompok: avatar pastel lembut
    // berbeda per akun, titik status, chip status, ketuk langsung
    // membuka, menu titik tiga / tekan lama untuk tindakan lain.
    private fun accountCard(account: Account): View {
        val pal = palette()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(6), dp(14))
            isClickable = true
            isFocusable = true
            foreground = ripple()
            contentDescription = "Buka akun " + account.label
            setOnClickListener { openAccount(account) }
            setOnLongClickListener { showAccountMenu(this, account); true }
        }
        val avatarFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        avatarFrame.addView(circularAvatarView(account, 46))
        // Titik status: hijau lembut bila sudah dibuka hari ini,
        // abu-abu bila belum. Penanda lokal saja.
        avatarFrame.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(
                    if (openedToday(account)) pal.success
                    else if (pal.night) Color.rgb(96, 96, 92)
                    else Color.rgb(190, 190, 182)
                )
                setStroke(dp(2), pal.card)
            }
            layoutParams = FrameLayout.LayoutParams(dp(13), dp(13)).apply {
                gravity = Gravity.BOTTOM or Gravity.END
            }
        })
        row.addView(avatarFrame)
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = account.label
            textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
        })
        texts.addView(TextView(this).apply {
            text = buildString {
                append(lastOpenedText(account.lastOpened))
                append(" • ")
                append(if (openedToday(account)) "${account.openCountToday.coerceAtLeast(1)}× hari ini" else "belum dibuka hari ini")
                append(" • ")
                append(if (account.everEnteredMuse) "pernah masuk" else "belum pernah masuk")
            }
            textSize = 12.5f
            setTextColor(pal.secondary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
            includeFontPadding = false
        })
        row.addView(texts)
        row.addView(statusChip(account))
        val menuButton = iconButton("⋮", "Menu akun " + account.label) {}
        menuButton.setOnClickListener { anchor -> showAccountMenu(anchor, account) }
        row.addView(menuButton)
        return row
    }

    // Chip status akun: hari ini, perlu diperiksa, atau belum dibuka.
    private fun statusChip(account: Account): View {
        val pal = palette()
        val stale = account.lastOpened > 0 &&
            System.currentTimeMillis() - account.lastOpened > 3L * 86_400_000L
        val (label, bg, fg) = when {
            openedToday(account) -> Triple(
                "Hari ini",
                if (pal.night) Color.rgb(38, 54, 40) else Color.rgb(226, 238, 226),
                pal.success
            )
            stale -> Triple(
                "Perlu diperiksa",
                if (pal.night) Color.rgb(58, 46, 30) else Color.rgb(246, 233, 214),
                pal.warning
            )
            account.lastOpened <= 0L -> Triple(
                "Belum dibuka", pal.surfaceMuted, pal.secondary
            )
            // Dibuka kemarin atau lusa: keadaan biasa, tanpa chip
            // supaya chip yang tampil selalu berarti sesuatu.
            else -> return View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 0)
            }
        }
        return pill(label, bg, fg)
    }

    // Warna avatar pastel lembut, tetap per nama akun supaya tiap
    // agen mudah dikenali sekilas tanpa warna mencolok.
    private fun avatarColors(label: String): Pair<Int, Int> {
        val pal = palette()
        val lightBg = listOf(
            Color.rgb(220, 235, 231), Color.rgb(243, 227, 195),
            Color.rgb(228, 222, 242), Color.rgb(246, 221, 210),
            Color.rgb(247, 232, 184), Color.rgb(220, 230, 242),
            Color.rgb(231, 227, 216), Color.rgb(232, 221, 232)
        )
        val lightFg = listOf(
            Color.rgb(47, 93, 85), Color.rgb(122, 85, 24),
            Color.rgb(85, 71, 122), Color.rgb(138, 75, 45),
            Color.rgb(119, 96, 15), Color.rgb(54, 90, 125),
            Color.rgb(92, 85, 70), Color.rgb(107, 70, 104)
        )
        val darkBg = listOf(
            Color.rgb(36, 56, 52), Color.rgb(62, 50, 30),
            Color.rgb(50, 44, 70), Color.rgb(66, 44, 34),
            Color.rgb(64, 56, 28), Color.rgb(38, 52, 68),
            Color.rgb(54, 50, 42), Color.rgb(56, 42, 56)
        )
        val darkFg = listOf(
            Color.rgb(168, 216, 206), Color.rgb(238, 210, 156),
            Color.rgb(204, 194, 236), Color.rgb(242, 196, 172),
            Color.rgb(240, 220, 156), Color.rgb(178, 204, 232),
            Color.rgb(216, 208, 192), Color.rgb(222, 196, 222)
        )
        // Enam agen Mas Dim mendapat warna tetap yang berbeda;
        // nama lain memakai hash nama yang stabil.
        val idx = when (label.lowercase(Locale.ROOT)) {
            "aqua" -> 0
            "boo" -> 1
            "astro" -> 2
            "foxi" -> 3
            "pooh" -> 4
            "arvi" -> 5
            else -> kotlin.math.abs(
                label.lowercase(Locale.ROOT).hashCode()
            ) % lightBg.size
        }
        return if (pal.night) darkBg[idx] to darkFg[idx]
        else lightBg[idx] to lightFg[idx]
    }

    private fun showAccountMenu(anchor: View, account: Account) {
        val idx = accounts.indexOf(account)
        PopupMenu(this, anchor).apply {
            menu.add("Buka")
            if (idx > 0) menu.add("Naikkan")
            if (idx in 0 until accounts.size - 1) menu.add("Turunkan")
            menu.add("Ganti gambar")
            menu.add("Hapus gambar")
            menu.add("Ganti nama")
            menu.add("Hapus")
            setOnMenuItemClickListener { item ->
                when (item.title) {
                    "Buka" -> openAccount(account)
                    "Naikkan" -> moveAccount(account, -1)
                    "Turunkan" -> moveAccount(account, +1)
                    "Ganti gambar" -> askAvatar(account)
                    "Hapus gambar" -> removeAvatar(account)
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
        val input = dialogInput(hintText = "Nama akun, misalnya Boo")
        dialogBuilder()
            .setTitle("Tambah akun")
            .setMessage(
                "Akun agen sekunder saja, ditambahkan satu per satu, bukan " +
                    "akun utama Nobita. Tiap akun mendapat profil terpisah dan " +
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
            .showStyled()
    }

    private fun askRename(account: Account) {
        val input = dialogInput(initial = account.label)
        dialogBuilder()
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
            .showStyled()
    }

    private fun askDelete(account: Account) {
        dialogBuilder()
            .setTitle("Hapus akun \"${account.label}\"?")
            .setMessage(
                "Profil WebView akun ini beserta cookie, penyimpanan, cache, dan " +
                    "sesi loginnya akan dihapus. Akun lain tidak disentuh. " +
                    "Setelah dihapus, muse.ai akan meminta login dari awal."
            )
            .setPositiveButton("Hapus profil") { _, _ -> deleteAccount(account) }
            .setNegativeButton("Batal", null)
            .showStyled()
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
            try { avatarFile(account).delete() } catch (e: Exception) { }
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
        dialogBuilder()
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
            .showStyled()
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
            refreshCurrentScreen()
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
        settingsOpen = false
        infoReturnToSettings = false
        diag("buka akun: " + account.label)
        val today = todayKey()
        if (account.openCountDate != today) { account.openCountDate=today; account.openCountToday=0 }
        account.openCountToday += 1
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
        bar.addView(FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { leftMargin=dp(2); rightMargin=dp(4) }
            addView(circularAvatarView(account, 34))
        })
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
                    // jatuh ke semua berkas, pilihan tetap di tangan Mas Dim.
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
                val dialog = dialogBuilder()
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
                dialog.setOnShowListener { styleDialog(dialog) }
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
                if (isMuseHost(url?.let { Uri.parse(it).host }) && !account.everEnteredMuse) {
                    account.everEnteredMuse = true; saveAccounts()
                }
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
        // resmi dan mengeluarkan Mas Dim dari profil akun ini. Bila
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
        dialogBuilder()
            .setTitle("Diagnostik")
            .setMessage(text)
            .setPositiveButton("Salin hasil") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("diagnostik", text))
                toast("Diagnostik tersalin. Tempel ke chat Nobita.")
            }
            .setNeutralButton("Hapus") { _, _ ->
                diagEvents.clear()
                prefs.edit().remove("diagnostics").apply()
                toast("Diagnostik dihapus dari HP ini.")
            }
            .setNegativeButton("Tutup", null)
            .showStyled()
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
        // sebelum disimpan, Mas Dim yang memilih lokasi akhirnya.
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
        dialogBuilder()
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
            .showStyled()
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
            REQ_AVATAR_IMAGE -> {
                val uuid = pendingAvatarAccountUuid
                    ?: prefs.getString("pending_avatar_uuid", null)
                clearPendingAvatar()
                pausedAt = System.currentTimeMillis()
                val target = accounts.firstOrNull { it.profileUuid == uuid }
                // Sebagian pemilih mengembalikan URI lewat clipData,
                // bukan data; keduanya diterima.
                val source = data?.data ?: data?.clipData?.let { clip ->
                    if (clip.itemCount > 0) clip.getItemAt(0).uri else null
                }
                when {
                    resultCode != RESULT_OK ->
                        toast("Pemilihan gambar dibatalkan.")
                    target == null ->
                        toast("Akun tujuan tidak ditemukan, avatar tidak diubah.")
                    source == null ->
                        toast("Pemilih tidak mengembalikan gambar, avatar tidak diubah.")
                    else -> saveCustomAvatar(target, source)
                }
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

    private fun scroll(content: View): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(content)
    }

    private fun column(padding: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
    }

    // Judul bagian: huruf kapital kecil berjarak, tenang, konsisten.
    private fun sectionTitle(text: String): TextView {
        val pal = palette()
        return TextView(this).apply {
            this.text = text.uppercase(Locale.ROOT)
            textSize = 12f
            letterSpacing = 0.12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.secondary)
            includeFontPadding = false
            setPadding(dp(4), dp(18), 0, dp(9))
        }
    }

    // Tombol utama: tinta gelap di tema terang, terang di gelap,
    // tinggi proporsional, sudut membulat seragam dengan kartu.
    private fun primaryButton(text: String, onClick: () -> Unit): Button {
        val pal = palette()
        return Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.onInk)
            background = roundedBg(pal.ink, 16)
            stateListAnimator = null
            minHeight = dp(52)
            setPadding(dp(20), dp(12), dp(20), dp(12))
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
            textSize = 20f
            setTextColor(pal.secondary)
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
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(48))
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

    private fun showAbout() = infoPage("Tentang") { c ->
        val pal = palette()
        c.addView(appIcon(dp(92)).apply {
            layoutParams=LinearLayout.LayoutParams(dp(92),dp(92)).apply{gravity=Gravity.CENTER_HORIZONTAL}
        })
        c.addView(TextView(this).apply {
            text="Muse Agent"; textSize=25f; gravity=Gravity.CENTER
            typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL); setTextColor(pal.text)
            setPadding(0,dp(14),0,dp(4)); includeFontPadding=false
        })
        c.addView(TextView(this).apply {
            text="Versi " + appVersion(); textSize=13.5f; gravity=Gravity.CENTER; setTextColor(pal.secondary); includeFontPadding=false
        })
        infoHeading(c,"Sederhana, profil terpisah")
        infoBody(c,"Pengalih akun muse.ai dengan profil WebView terpisah per akun agen sekunder. Izin hanya INTERNET, tanpa pelacak, auto-approve, impor/ekspor cookie, proxy, atau backup sesi.")
        infoHeading(c,"Tidak resmi")
        infoBody(c,"Aplikasi pribadi tidak resmi dan tidak terafiliasi dengan Muse atau Meta. Akun utama tetap disarankan memakai aplikasi resmi.")
        infoHeading(c,"Lisensi")
        infoBody(c,"Kode sumber berlisensi MIT: boleh dipakai, disalin, diubah, dan dibagikan dengan menyertakan teks lisensi dan keterangan hak cipta, tanpa jaminan.")
        infoHeading(c,"Kode sumber")
        infoLink(c,"github.com/dimastchr/muse-agent","https://github.com/dimastchr/muse-agent")
        c.addView(softButton("Privasi") { showPrivacy() })
        c.addView(softButton("Bantuan") { showHelp() })
        c.addView(softButton("Catatan rilis") { showReleaseNotes(false) })
    }

    private fun maybeShowReleaseNotes() {
        if (releaseNotesChecked) return
        releaseNotesChecked = true
        val seen = prefs.getString("last_seen_version", "") ?: ""
        val current = appVersion()
        if (seen == current) return
        val existingUser = accounts.isNotEmpty() || prefs.getLong("observation_start",0L) > 0L
        if (seen.isEmpty() && !existingUser) {
            prefs.edit().putString("last_seen_version", current).apply(); return
        }
        Handler(Looper.getMainLooper()).postDelayed({ showReleaseNotes(true) }, 350L)
    }

    private fun infoPage(title: String, build: (LinearLayout) -> Unit) {
        infoPageOpen = true
        if (currentAccount != null) infoReturnAccount = currentAccount
        if (settingsOpen) infoReturnToSettings = true
        val pal = palette()
        val layout = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(pal.bg) }
        val bar = LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(4),0,dp(12),0); setBackgroundColor(pal.card)
            layoutParams=LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(54))
        }
        bar.addView(iconButton("←", "Kembali") { onBackPressed() })
        bar.addView(TextView(this).apply {
            text=title; textSize=18f; typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
            setTextColor(pal.text); layoutParams=LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f)
        })
        layout.addView(bar)
        layout.addView(View(this).apply { setBackgroundColor(pal.border); layoutParams=LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(1)) })
        val content = column(padding=20).apply { setPadding(dp(20),dp(18),dp(20),dp(32)) }
        build(content)
        layout.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled=false; overScrollMode=View.OVER_SCROLL_NEVER
            layoutParams=LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f); addView(content)
        })
        setRoot(layout)
    }

    private fun infoHeading(parent: LinearLayout, text: String) {
        val pal=palette(); parent.addView(TextView(this).apply {
            this.text=text; textSize=17f; typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
            setTextColor(pal.text); setPadding(0,dp(18),0,dp(7)); includeFontPadding=false
        })
    }
    private fun infoBody(parent: LinearLayout, text: String) {
        val pal=palette(); parent.addView(TextView(this).apply {
            this.text=text; textSize=14.5f; setTextColor(pal.secondary); setLineSpacing(0f,1.35f); includeFontPadding=false
        })
    }
    private fun infoLink(parent: LinearLayout, text: String, url: String) {
        val pal=palette(); parent.addView(TextView(this).apply {
            this.text=text; textSize=14.5f; setTextColor(pal.text)
            typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
            setPadding(0,dp(8),0,dp(8)); isClickable=true; isFocusable=true; foreground=ripple()
            setOnClickListener { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch(e:Exception){ toast("Browser tidak tersedia.") } }
        })
    }

    private fun showPrivacy() = infoPage("Privasi") { c ->
        infoBody(c, "Muse Agent dirancang sederhana dan lokal.")
        infoHeading(c,"Tidak mengumpulkan data")
        infoBody(c,"Aplikasi ini tidak memakai analitik atau pelacak, tidak membaca isi chat, dan tidak menyimpan kata sandi atau kode login. Izin Android hanya INTERNET.")
        infoHeading(c,"Sesi tetap di HP")
        infoBody(c,"Setiap akun memakai profil WebView terpisah. Cookie dan sesi login hanya hidup di profil akun itu di HP ini, tidak diekspor, tidak dicadangkan, dan tidak dikirim ke pengembang.")
        infoHeading(c,"Data lokal")
        infoBody(c,"Yang disimpan lokal hanya nama akun, urutan, waktu dan jumlah dibuka, status pengamatan, diagnostik host/kode error, pilihan tampilan, dan avatar. Avatar galeri diperkecil dan disimpan di penyimpanan internal; tidak diunggah dan tidak ikut cadangan daftar akun.")
        infoHeading(c,"Tautan luar")
        infoBody(c,"Hanya muse.ai dan keluarga domain autentikasi Meta yang dimuat di dalam profil. Tautan luar sungguhan dibuka di browser sistem.")
    }

    private fun showHelp() = infoPage("Bantuan") { c ->
        infoHeading(c,"Bagaimana menambah akun?")
        infoBody(c,"Ketuk Tambah akun, beri nama agen sekunder, lalu buka kartunya dan login sendiri di muse.ai. Tambahkan satu per satu. Akun utama tetap di aplikasi resmi.")
        infoHeading(c,"Kenapa login memakai kode?")
        infoBody(c,"Login mengikuti halaman resmi muse.ai. Aplikasi tidak membaca atau menyimpan kode dan kata sandi. Login Google tidak diakali; bila ditolak WebView, gunakan cara login resmi yang tersedia.")
        infoHeading(c,"Bagaimana mengganti gambar agen?")
        infoBody(c,"Avatar Aqua, Boo, Astro, Foxi, Pooh, dan Arvi otomatis sesuai gambar avatar Muse masing-masing. Pilihan bawaan lainnya gambar 3D bernama lucu: Mochi, Boba, Bobo, Pucuk, Wus, dan Kicau. Untuk mengganti, buka menu titik tiga pada baris akun lalu Ganti gambar: ada pilihan bawaan dan galeri HP. Hapus gambar mengembalikan inisial pastel.")
        infoHeading(c,"Apa arti status akun?")
        infoBody(c,"Status bersifat lokal dan jujur: sudah atau belum dibuka hari ini, terakhir dibuka, berapa kali dibuka hari ini, perlu diperiksa bila lebih dari 3 hari, dan pernah masuk muse.ai. Aplikasi tidak menampilkan persen token dan tidak menyuntikkan skrip untuk membaca akun.")
        infoHeading(c,"Bagaimana mengatur urutan?")
        infoBody(c,"Menu titik tiga atau tekan lama baris akun, lalu Naikkan atau Turunkan.")
        infoHeading(c,"Apa yang terjadi bila profil dihapus?")
        infoBody(c,"Cookie, penyimpanan, cache, avatar lokal, dan sesi akun itu dihapus terverifikasi. Akun lain tidak disentuh. Menambah lagi nama yang sama akan meminta login dari awal.")
        infoHeading(c,"Di mana pengaturan dan hasil uji?")
        infoBody(c,"Dashboard hanya menampilkan ringkasan dan daftar akun. Kunci aplikasi, masa pengamatan, ringkasan kelulusan uji, mode tampilan, Tentang, Privasi, Bantuan, catatan rilis, cadangan daftar akun, periksa kesiapan, diagnostik, dan kriteria berhenti ada di halaman Pengaturan, dibuka dari baris Pengaturan di bawah daftar akun.")
        infoHeading(c,"Cadangan daftar akun berisi apa?")
        infoBody(c,"Hanya nama, urutan, dan waktu terakhir dibuka. Tanpa sesi, cookie, kata sandi, kode, atau avatar.")
    }

    // Pop up catatan rilis profesional (Tahap 9): kartu membulat di
    // tengah dengan logo maskot, judul dan chip versi, daftar yang
    // baru berpenanda centang, bagian tetap sama ringkas dalam bidang
    // lembut, dan tombol utama proporsional. Menggantikan halaman
    // penuh teks polos dengan balok tombol besar. Mode gelap mengikuti
    // pilihan tema lewat palet yang sama.
    private fun showReleaseNotes(fromUpdate: Boolean) {
        val pal = palette()
        val dialog = Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(pal.card, 28, pal.border)
            setPadding(dp(22), dp(20), dp(22), dp(18))
        }

        // Kepala: tile maskot + judul/versi + chip versi.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tile = FrameLayout(this).apply {
            background = roundedBg(
                if (pal.night) Color.rgb(52, 46, 40) else Color.rgb(255, 244, 239), 18
            )
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
        }
        tile.addView(appIcon(dp(48)).apply {
            layoutParams = FrameLayout.LayoutParams(dp(48), dp(48)).apply {
                gravity = Gravity.CENTER
            }
        })
        header.addView(tile)
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        titles.addView(TextView(this).apply {
            text = "Yang baru"; textSize = 21f; includeFontPadding = false
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
        })
        titles.addView(TextView(this).apply {
            text = "Catatan rilis Muse Agent"; textSize = 13f
            includeFontPadding = false; setTextColor(pal.secondary)
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(titles)
        header.addView(pill(
            "v" + appVersion(),
            if (pal.night) Color.rgb(52, 52, 50) else Color.rgb(238, 238, 233),
            pal.secondary
        ))
        card.addView(header)

        card.addView(View(this).apply {
            setBackgroundColor(pal.border)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { topMargin = dp(16); bottomMargin = dp(4) }
        })

        // Isi yang bisa digulir, tinggi dibatasi supaya pop up tetap
        // kartu di tengah, bukan halaman penuh.
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(sectionTitle("Yang baru"))
        listOf(
            "Dashboard sekarang minimalis: kepala layar, kartu ringkasan hari ini, daftar akun, dan Tambah akun saja.",
            "Bagian bawah yang panjang disembunyikan ke halaman Pengaturan tersendiri, dibuka dari baris Pengaturan di bawah daftar akun.",
            "Pengamatan & uji serta Aplikasi & data, termasuk hasil uji, periksa kesiapan, dan diagnostik, ada di sana. Kunci aplikasi tetap paling atas dan penandanya tetap di kepala dashboard. Tidak ada fungsi yang hilang."
        ).forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(5), 0, dp(5))
            }
            row.addView(TextView(this).apply {
                text = "✓"; textSize = 12f; gravity = Gravity.CENTER
                includeFontPadding = false
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(pal.success)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(
                        if (pal.night) Color.rgb(38, 52, 38)
                        else Color.rgb(226, 240, 226)
                    )
                }
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                    topMargin = dp(1)
                }
            })
            row.addView(TextView(this).apply {
                text = item; textSize = 14.5f; setTextColor(pal.text)
                setLineSpacing(0f, 1.32f); includeFontPadding = false
                setPadding(dp(11), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            })
            body.addView(row)
        }

        body.addView(sectionTitle("Tetap sama"))
        val same = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(pal.surfaceMuted, 16)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        same.addView(TextView(this).apply {
            text = "Izin hanya INTERNET, profil terpisah per akun, tanpa " +
                "auto-approve, impor/ekspor cookie, proxy, backup sesi, " +
                "broadcast, polling, skrip suntikan, atau pemalsuan " +
                "user-agent. Sesi enam akun tetap ada sesudah update."
            textSize = 13.5f; setTextColor(pal.secondary)
            setLineSpacing(0f, 1.35f); includeFontPadding = false
        })
        body.addView(same)

        val maxBodyHeight = (resources.displayMetrics.heightPixels * 0.52f).toInt()
        card.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(body)
            post {
                if (height > maxBodyHeight) {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, maxBodyHeight
                    )
                }
            }
        })

        // Tombol utama proporsional, bukan balok besar.
        card.addView(Button(this).apply {
            text = if (fromUpdate) "Mengerti" else "Tutup"
            isAllCaps = false; textSize = 15f; stateListAnimator = null
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.onInk); background = roundedBg(pal.ink, 16)
            minHeight = dp(50); setPadding(dp(20), dp(12), dp(20), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(card)
        dialog.setCanceledOnTouchOutside(true)
        if (fromUpdate) {
            dialog.setOnDismissListener {
                prefs.edit().putString("last_seen_version", appVersion()).apply()
            }
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.45f)
            val width = minOf(
                dp(440),
                (resources.displayMetrics.widthPixels * 0.92f).toInt()
            )
            setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
        }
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
