# Muse Agent

**Satu aplikasi kecil. Banyak akun agen. Tanpa ribet.**

Muse Agent adalah pengalih akun Android yang sangat sederhana untuk
[muse.ai](https://muse.ai). Ketuk satu kartu, akun itu terbuka.
Ketuk kartu lain, akun lain terbuka. Selesai.

<p align="center">
  <img src="screenshots/daftar-akun.svg" width="210" alt="Dashboard minimalis Muse Agent">
  <img src="screenshots/pemilih-gambar.svg" width="210" alt="Pemilih gambar 3D simetris Muse Agent">
  <img src="screenshots/pengaturan.svg" width="210" alt="Pengaturan Muse Agent">
  <img src="screenshots/catatan-rilis.svg" width="210" alt="Pop up catatan rilis Muse Agent">
</p>

> Tangkapan layar di atas adalah mockup sederhana dari tampilan aslinya,
> dengan nama akun contoh. Bukan akun sungguhan, bukan isi chat.

## Yang baru di v0.14.1

- **Logo biru 3D baru:** maskot biru lembut dengan wajah krem dan
  pipi pink, digenerate dari awal supaya warnanya natural.
- **Tulisan bawah baru:** "Muse Agent Versi 0.14.1" dan
  "Aplikasi pribadi dikembangkan oleh Dimas Yuli Rakasiwi, S.Pd".

## Yang baru di v0.14.0

- **Dashboard minimalis:** isinya hanya kepala layar (maskot, judul,
  chip versi, penanda Kunci menyala/mati), kartu ringkasan hari
  ini, daftar akun agen, tombol Tambah akun, dan satu baris ringkas
  **Pengaturan** di bawah daftar akun. Grup Keamanan; Pengamatan
  & uji; Aplikasi & data tidak lagi terbuka panjang di dashboard.
- **Halaman Pengaturan tersendiri:** dibuka dari baris Pengaturan
  itu, dengan bilah atas berisi tombol kembali, judul
  "Pengaturan", dan chip versi. Isi dan urutan grupnya sama:
  Kunci aplikasi tetap paling atas di Keamanan; Masa pengamatan
  dan Ringkasan kelulusan uji (hasil uji) di Pengamatan & uji;
  Mode tampilan, Tentang, Privasi, Bantuan, Catatan rilis,
  Cadangan daftar akun, Periksa kesiapan, Diagnostik, dan
  Kriteria berhenti di Aplikasi & data. Tidak ada fungsi yang
  hilang, dan tombol kembali dari halaman info yang dibuka dari
  Pengaturan kembali ke Pengaturan.
- **Pilih dari galeri diperbaiki:** "Pilih dari galeri" membuka
  pemilih foto sistem (galeri sungguhan, tanpa izin baru), bukan
  aplikasi Files. Gambar pilihan dibaca sekali lalu disimpan
  lokal jadi avatar lingkaran.
- **Pilihan gambar bawaan 3D bernama lucu:** Mochi, Boba, Bobo,
  Pucuk, Wus, dan Kicau — gambar 3D lembut satu keluarga visual
  dengan logo maskot — ditambah enam pilihan generik lain yang
  digambar lokal oleh aplikasi. Pemilih gambarnya simetris dan
  proporsional: grid empat kolom memenuhi lebar kartu, tanpa ruang
  kosong timpang. Repo publik ini tidak membundel gambar avatar
  pribadi siapa pun.
- **Avatar per agen:** pilihan bawaan di atas, gambar dari galeri
  HP yang diperkecil dan disimpan hanya di penyimpanan internal,
  dan hapus gambar kembali ke inisial pastel. Avatar tidak
  diunggah, tidak ikut cadangan daftar akun, dan tidak mengubah
  foto profil akun Muse.
- **Status lokal tiap agen:** sudah atau belum dibuka hari ini,
  terakhir dibuka, berapa kali dibuka hari ini, chip *Hari ini* /
  *Perlu diperiksa* / *Belum dibuka*, dan pernah masuk muse.ai.
  Status ini jujur dan lokal — aplikasi tidak menampilkan persen
  token dan tidak menyuntikkan skrip untuk membaca akun.
- **Halaman Tentang, Privasi, Bantuan, dan Catatan rilis** di dalam
  aplikasi. Catatan rilis tampil sekali sesudah pembaruan.
- **Mode Terang, Gelap, atau Ikuti sistem.**
- **Pop up profesional:** catatan rilis dan dialog lain tampil
  sebagai kartu membulat rapi dengan tombol proporsional, senada
  tema pilihanmu.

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

Metadata lokal hanya label akun, UUID profil, waktu dan jumlah dibuka,
status lokal, pilihan tampilan, dan avatar lokal.

## Cara pakai

1. Pasang APK dari rilis (lihat bagian Rilis di bawah), atau bangun
   sendiri dari kode sumber.
2. Tambahkan akun agen **sekunder** satu per satu dengan jeda.
   Akun utama tetap di aplikasi resmi.
3. Ketuk kartu akun, login seperti biasa di halaman muse.ai.
4. Pindah akun dari daftar, atau dari menu titik tiga di bilah atas
   ("Pindah ke …") tanpa bolak-balik.
5. Nyalakan kunci aplikasi di Pengaturan.
6. Ganti gambar agen lewat menu titik tiga pada baris akun:
   pilihan bawaan 3D bernama lucu, pilihan generik lain, atau
   galeri HP. Pengaturan lain ada di balik satu baris Pengaturan
   di bawah daftar akun.

Syarat: Android dengan WebView yang mendukung multi-profil
(`MULTI_PROFILE`). Aplikasi akan memberi tahu bila HP tidak mendukungnya.

Catatan jujur: ini pembungkus WebView, bukan aplikasi resmi. Notifikasi
push resmi tidak ada. Login Google di dalam WebView bisa ditolak Google;
aplikasi ini tidak mengakali batas itu — login dengan kode email adalah
jalur yang teruji.

## Rilis

- **v0.14.1** — `muse-agent-v0.14.1.apk`
  SHA-256: `06c3ac79e0303a9417dda1b15576f37c78c0c2e0f4e4e2cdae209211d7d6ca02`
- **v0.14.0** — `muse-agent-v0.14.0.apk`
  SHA-256: `d6c603674ae8407acc44583e1b26390be5fe99f09b2a5c2bd0d9978f8762c71e`

Periksa checksum sebelum memasang:

```bash
sha256sum muse-agent-v0.14.1.apk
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
  (ikon biner tidak disertakan di repo ini; enam gambar avatar
  3D bernama lucu disertakan di `app/res/drawable-nodpi/`)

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
  res/                       tema, string, latar ikon adaptif,
                            enam avatar 3D bernama lucu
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
