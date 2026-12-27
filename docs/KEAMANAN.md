# Catatan keamanan Muse Agent

Muse Agent adalah aplikasi pribadi tidak resmi dan tidak terafiliasi
dengan Muse atau Meta.

## Batas yang dijaga kode

- Izin Android hanya `INTERNET`; `allowBackup=false`; cleartext mati.
- Profil WebView terpisah per akun. Tanpa dukungan multi-profil,
  aplikasi menolak jalan; tidak ada fallback profil bersama.
- Navigasi di dalam profil hanya ke `muse.ai` dan keluarga domain
  autentikasi Meta yang disebut eksplisit, ditambah
  `accounts.google.com`. Domain lain dibuka di browser sistem.
  Skema `intent://` tidak diteruskan ke aplikasi lain.
- Tanpa JavaScript bridge, penyuntikan skrip, auto-approve kartu izin,
  impor/ekspor cookie, proxy/VPN, backup sesi, WebDAV, broadcast,
  polling, rotasi akun, dan pemalsuan user-agent/timezone/bahasa.
- Kamera, mikrofon, dan geolokasi ditolak; sertifikat SSL yang tidak
  valid membatalkan pemuatan.
- Cookie sesi hanya dipasang pada permintaan unduhan ke host muse.ai
  itu sendiri; redirect unduhan diikuti manual, wajib https dan host
  yang diizinkan, supaya cookie tidak bocor ke domain tujuan redirect.
- Hapus akun memverifikasi profil benar-benar hilang dari ProfileStore
  sebelum metadata dibuang.
- Diagnostik hanya nama host dan kode error, tersimpan lokal,
  maksimal 30 kejadian, bisa dihapus.
- Cadangan daftar akun hanya nama, urutan, dan terakhir dibuka.
  Tanpa UUID, cookie, atau sesi.

## Yang tetap jadi tanggung jawab pengguna

- Akun utama tetap di aplikasi resmi; aplikasi ini untuk akun sekunder.
- Tambah akun satu per satu dengan jeda, bukan sekaligus.
- Nyalakan kunci aplikasi dan layar kunci HP.
- Kunci penandatanganan build sendiri adalah milikmu; cadangkan
  terenkripsi di luar HP dan di luar repo. Kehilangan kunci berarti
  pasang ulang dan login ulang semua akun.
- Periksa checksum APK rilis sebelum memasang.
