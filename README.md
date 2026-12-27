# Muse Agent

**Satu aplikasi kecil. Banyak akun agen. Tanpa ribet.**

Muse Agent adalah pengalih akun Android yang sangat sederhana untuk
[muse.ai](https://muse.ai). Ketuk satu kartu, akun itu terbuka.
Ketuk kartu lain, akun lain terbuka. Selesai.

<p align="center">
  <img src="screenshots/daftar-akun.svg" width="260" alt="Daftar akun Muse Agent">
  <img src="screenshots/pengaturan.svg" width="260" alt="Pengaturan Muse Agent">
  <img src="screenshots/kunci.svg" width="260" alt="Layar kunci Muse Agent">
</p>

> Tangkapan layar di atas adalah mockup sederhana dari tampilan aslinya,
> dengan nama akun contoh. Bukan akun sungguhan, bukan isi chat.

## Kenapa sesederhana ini?

Aplikasi multi-akun lain biasanya menambah banyak hal: proxy per akun,
impor cookie, backup sesi ke cloud, broadcast ke semua akun, persetujuan
otomatis kartu izin. Semua itu permukaan risiko.

Muse Agent sengaja **tidak** punya semua itu:

- **Izin Android hanya satu: `INTERNET`.** Tidak ada kamera, mikrofon,
  lokasi, kontak, penyimpanan luas, aksesibilitas, overlay, atau notifikasi.
- **Profil WebView terpisah per akun** (API multi-profil AndroidX WebKit).
  Cookie dan sesi tiap akun hidup di profilnya sendiri dan tidak tercampur.
  Bila HP tidak mendukung profil terpisah, aplikasi menolak jalan —
  tidak ada fallback profil bersama yang diam-diam mencampur sesi.
- **Tanpa pelacak dan analitik.** Tidak ada SDK pihak ketiga selain
  AndroidX WebKit untuk profil terpisah.
- **Tanpa auto-approve.** Kartu izin Muse tetap kamu putuskan sendiri.
- **Tanpa impor/ekspor cookie, tanpa proxy/VPN, tanpa backup sesi,
  tanpa WebDAV, tanpa broadcast, tanpa polling, tanpa pemalsuan
  user-agent/timezone/bahasa.**
- **Tanpa JavaScript bridge dan tanpa penyuntikan skrip.** Aplikasi tidak
  membaca isi chat atau kredensialmu.
- **Navigasi dibatasi** ke `muse.ai` dan keluarga domain autentikasi
  Meta yang disebut eksplisit. Tautan luar dibuka di browser sistem.
- **Kunci aplikasi** memakai PIN/pola/biometrik layar kunci HP,
  terkunci otomatis sesudah 2 menit di latar belakang.
- **Unggah dan unduh berkas** lewat pemilih berkas dan Storage Access
  Framework, dengan dialog konfirmasi unduhan (nama, tipe, ukuran).
- **Hapus profil terverifikasi:** menghapus akun menghancurkan WebView,
  menghapus profil, lalu memverifikasi profil benar-benar hilang sebelum
  akun dibuang dari daftar. Menambah lagi nama yang sama akan meminta
  login dari awal.
- **Cadangan daftar akun tanpa sesi:** hanya nama dan urutan akun.
  Tidak bisa memindahkan login; tiap akun tetap login dari awal.
- **Diagnostik lokal** hanya mencatat nama host dan kode error —
  tanpa jalur URL, query, kode login, atau isi halaman.

Metadata lokal hanya label akun, UUID profil, dan waktu terakhir dibuka.

## Cara pakai

1. Pasang APK dari rilis (lihat bagian Rilis di bawah), atau bangun
   sendiri dari kode sumber.
2. Tambahkan akun agen **sekunder** satu per satu dengan jeda.
   Akun utama tetap di aplikasi resmi.
3. Ketuk kartu akun, login seperti biasa di halaman muse.ai.
4. Pindah akun dari daftar, atau dari menu titik tiga di bilah atas
   ("Pindah ke …") tanpa bolak-balik.
5. Nyalakan kunci aplikasi di Pengaturan.

Syarat: Android dengan WebView yang mendukung multi-profil
(`MULTI_PROFILE`). Aplikasi akan memberi tahu bila HP tidak mendukungnya.

Catatan jujur: ini pembungkus WebView, bukan aplikasi resmi. Notifikasi
push resmi tidak ada. Login Google di dalam WebView bisa ditolak Google;
aplikasi ini tidak mengakali batas itu — login dengan kode email adalah
jalur yang teruji.

## Rilis

- **v0.9.0** — `muse-agent-v0.9.0.apk`
  SHA-256: `d2542c2c07af51eb363d398ad50ef88f5c290f5bad5b87719546a8f8ee4e85ed`

Periksa checksum sebelum memasang:

```bash
sha256sum muse-agent-v0.9.0.apk
```

## Bangun sendiri

Build manual tanpa Gradle: `aapt2 → kotlinc → d8 → zipalign → apksigner`.
Satu berkas Kotlin saja: `app/src/id/masdim/akunagen/MainActivity.kt`.

Yang dibutuhkan:

- JDK 17
- Android SDK platform 35 dan build-tools 35
- Kotlin compiler 2.0.x (termasuk `kotlin-stdlib.jar`)
- AndroidX WebKit 1.12.1 (`classes.jar` dari AAR-nya)
- Ikon PNG: jalankan `app/make-icon.py` dengan `LOGO_SRC` menunjuk
  berkas logo sumbermu, atau sediakan sendiri PNG di
  `app/res/drawable-nodpi/` dan `app/res/mipmap-*/`
  (ikon biner tidak disertakan di repo ini)

Buat kunci penandatangananmu sendiri, lalu:

```bash
export JAVA_HOME=/path/jdk17
export ANDROID_SDK=/path/android-sdk
export KOTLINC_HOME=/path/kotlinc
export WEBKIT_JAR=/path/webkit/classes.jar
export KEYSTORE=/path/keystore-milikmu.jks
export KEY_ALIAS=aliasmu
# kata sandi dibaca dari lingkungan, jangan ditulis ke berkas repo
read -s KEYSTORE_PASSWORD; export KEYSTORE_PASSWORD
./app/build.sh
```

Kunci penandatanganan dan kata sandinya adalah milikmu sendiri dan
tidak pernah ikut ke repo ini. Perlakukan seperti kata sandi.

## Struktur

```
app/
  AndroidManifest.xml        izin hanya INTERNET, allowBackup=false
  build.sh                   build manual tanpa Gradle
  make-icon.py               buat ikon dari logo sumber
  res/                       tema, string, latar ikon adaptif
  src/id/masdim/akunagen/
    MainActivity.kt          seluruh aplikasi, satu berkas
screenshots/                 mockup sederhana tampilan aplikasi
docs/                        catatan pemakaian dan keamanan
```

## Keterangan tidak resmi

Muse Agent adalah aplikasi pribadi **tidak resmi** dan **tidak
terafiliasi dengan Muse atau Meta**. Nama dan logo di repo ini dipakai
atas keputusan pemilik repo untuk pemakaian dan pembagian pribadi.
Muse adalah merek pemiliknya masing-masing. Gunakan dengan risiko
sendiri; periksa kode sumbernya sebelum memasang — memang itu gunanya
repo ini dibuka.

## Lisensi

MIT. Lihat [LICENSE](LICENSE).
