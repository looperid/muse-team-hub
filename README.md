# Muse Team Hub — Aplikasi Tim Muse Nova–Winova

Aplikasi tim orisinal untuk membuka banyak akun Muse aktif bersamaan
(Android: hingga 30 akun aktif bersamaan lewat pool 30 proses; akun terdaftar tanpa batas, batas nyata RAM perangkat), papan tugas/MCP, menu Skill, ruang obrolan,
broadcast, preset prompt, jadwal kirim, analitik, dan VPN & proxy
(impor konfigurasi WireGuard `.conf` / OpenVPN `.ovpn` milik pengguna).
Dwibahasa Indonesia–Inggris, side menu penuh setinggi jendela.

*Original team app to keep many Muse accounts active side by side
(Android: up to 30 accounts active at once via a 30-process pool; unlimited registered accounts, real limit is device RAM), with a task board/MCP, Skill menu, chat room,
broadcast, prompt presets, scheduling, analytics, and VPN & proxy
(import your own WireGuard `.conf` / OpenVPN `.ovpn`). Bilingual
Indonesian–English, full-height side menu.*

## Platform
- `web/` — prototipe web, buka `web/index.html` di browser.
- `android/` — Kotlin, pool 30 proses WebView per akun (`:akun1`..`:akun30`, slot konsisten per accountId, akun tidur melepas slot) + VpnService.
  Build APK debug: GitHub Actions `android.yml`. Sejak v0.4.2 APK
  ditandatangani keystore tetap dari secret repo
  `MUSETEAM_KEYSTORE_B64` (terpasang 26 Des 2026), sehingga update
  berikutnya terpasang menimpa versi lama tanpa uninstall dan
  pengaturan/sesi terbawa; satu transisi terakhir dari build
  bertanda tangan runner lama tetap perlu ekspor data + uninstall.
  v0.4.3: perbaikan crash pindah akun (suffix WebView sekali per proses,
  panel singleTask, WebView dijeda saat tidak terlihat, maks 3 tab per
  akun, renderer mati dibuang + dibuat ulang, log crash lokal di
  perangkat tanpa dikirim ke mana pun).
  v0.4.4: perbaikan crash transfer skill ke beberapa akun (satu kiriman
  global pada satu waktu, payload diisi bertahap, teks antrean tidak lagi
  dikirim penuh ke UI, item macet di tengah kirim diantrekan ulang maks
  3x, riwayat antrean dipangkas).
  v0.4.5: Ruang Obrolan kirim-ke-semua (@semua bawaan, semua akun
  tercentang) lewat antrean aman satu-satu setelah konfirmasi Nova,
  relay balasan antar-akun dengan batas ronde yang bisa diatur,
  commander pengoordinasi, status terkirim per akun di tiap pesan.
  v0.4.6–v0.4.9: laporan token semua akun di Beranda + Monitor (sisa
  mingguan gratis, sisa redeem/tambahan, tanggal reset mingguan bila
  terbaca di halaman akun, waktu probe terakhir). Probe token semua
  berjalan berurutan satu panel pada satu waktu (Android panel menutup
  sendiri sesudah probe; Windows/macOS panel tersembunyi), hasil
  terakhir disimpan lokal dan tetap tampil sesudah aplikasi dibuka
  lagi. Tombol Tanya semua via Ruang Obrolan mengisi pertanyaan token
  ke semua akun untuk dikirim setelah konfirmasi Nova. iOS: probe
  native belum didukung, hasil terakhir/manual + tanya semua tetap ada.
  v0.5.2: perbaikan probe token — angka token tidak tampil di halaman
  chat (penyebab "belum terbaca" di hampir semua akun), jadi probe
  eksplisit kini membuka Settings → General → Usage di panel akun,
  membaca token mingguan + token tambahan/redeem (% atau jumlah) +
  tanggal/jam reset (termasuk format "Resets Thu 9:00 AM"), lalu
  menutup dialognya. Pola konteks multi-baris + progressbar; nilai
  lama yang sudah terbaca tidak ditimpa hasil kosong. Probe rutin
  tetap hanya membaca halaman, tidak mengklik apa pun.
  v0.5.3: ekspor-impor sesi login terenkripsi kata sandi pengguna
  (PBKDF2-SHA256 310.000 iterasi + AES-GCM): tombol Ekspor + sesi
  login mengumpulkan cookie domain login semua akun berurutan,
  mengenkripsinya bersama data tim, dan impor memulihkan cookie ke
  panel/session tiap akun. Ekspor biasa tetap tanpa sesi. Berkas
  terenkripsi setara kunci akun — kata sandi lemah/hilang tidak bisa
  dipulihkan, cookie kedaluwarsa/dicabut server tetap bisa ditolak,
  dan atribut cookie Android (HttpOnly/umur asli) tidak terbaca dari
  CookieManager sehingga dipasang ulang Secure Path=/ umur panjang.
  v0.6.0: pemulihan layar putih panel akun di semua platform. Renderer
  WebView/Chromium/WKWebView yang mati atau tidak responsif saat chat
  (umumnya tekanan memori/GPU) dimuat ulang otomatis ke URL terakhir
  maks 3x/2 menit pada storage/session akun yang sama, tanpa menghapus
  cache apalagi cookie/sesi login; kegagalan jaringan sementara juga
  dicoba ulang terbatas. Bila tetap gagal, overlay manual tetap ada dan
  pilihan bersihkan cache dinyatakan tidak menghapus sesi. Kejadian dan
  percobaan pemulihan dicatat lokal (Android crash-log, Electron
  renderer-log.txt, iOS UserDefaults) tanpa query URL, tidak dikirim.
  v0.6.1: Workflow Studio — studio konten workflow node (prinsip
  Atelier, orisinal): kanvas Referensi -> Storyboard -> Gambar ->
  Video -> Caption dengan template (UGC, miniatur ASMR, clay, robot,
  GIS explainer, seminggu konten), tiap node prompt/akun/status/versi,
  Run mengirim instruksi node + konteks versi sebelumnya ke akun agen
  lewat antrean terverifikasi setelah konfirmasi pengguna, hasil
  ditempel kembali sebagai versi. Panel job mencatat status dan kuota
  lokal (catatan studio, bukan kuota server Muse); caption bisa
  dikirim ke Stok Konten. Berlaku sama Android/Windows/macOS/iOS/web.
  v0.6.3: MCP lokal pola Humanoit (orisinal, tanpa membundel
  Humanoit/asetnya): kartu MCP Hub dengan pairing sekali pakai
  5 menit (hanya hash SHA-256 disimpan), izin inspect/control/
  capture/file terpisah (bawaan hanya inspect), cabut pasangan,
  checkpoint snapshot + Undo, log lokal. Bila aktif, ambil papan
  butuh inspect dan kirim papan butuh control; penimpaan papan
  membuat checkpoint dulu. Skill katalog karakter-3d-mcp-aman.
  v0.6.4: kegagalan muat tab akun desktop (Windows/macOS) tidak lagi
  menimpa UI Beranda/tab bar. Halaman "Gagal memuat" berkode error
  hanya tampil di tab akun/popup yang gagal sesudah retry terbatas;
  view internal dipulihkan dari berkas lokal, klik tab Beranda juga
  memulihkan UI yang tertimpa, dan navigasi Beranda ke halaman akun
  membuka tab akun terpisah.
  v0.6.5: akun lebih dari 12 sampai 20+ di semua platform. Desktop
  (Windows/macOS): pool 12 yang menutup tab dihapus, tab lazy/hibernasi
  tanpa batas jumlah (maks 4 renderer hidup, tab tidur 💤 dibangunkan
  dari sesi yang sama saat diklik; wake/probe semua akun berurutan
  satu-satu lalu ditidurkan). Android: slot proses 30 -> 50. iOS: tab
  lazy tanpa batas jumlah (maks 3 WKWebView hidup, sisanya tidur 💤).
  Beranda tetap utuh (v0.6.4).
  v0.6.6: unduh Android semua tipe berkas dari percakapan agen
  (gambar, video, audio/musik, dokumen, arsip). Penyebab "Failed to
  fetch" (PNG avatar Nox): muse.ai membuat anchor blob programatis
  lalu langsung me-revoke blob-nya, sehingga fetch sesudah klik gagal.
  Perbaikan: registry Blob tahan-revoke + override anchor.click +
  fallback berurutan fetch -> URL CDN native ber-cookie (tanpa CORS,
  kandidat DOM/resource-timing) -> canvas gambar; tekan-lama
  menyelesaikan elemen media asli di titik sentuh. Validasi magic
  bytes diperluas per keluarga tipe.
  v0.6.7: buka panel akun (ke-13+) tidak lagi terlempar ke browser
  luar di semua platform. Navigasi/window.open domain tepercaya
  (muse.ai, meta.com, meta.ai, facebook.com, fb.com, instagram.com,
  google.com, googleusercontent.com, googleapis.com, gstatic.com +
  subdomain) tetap internal: dari Beranda membuka tab/panel akun,
  dari panel akun muse.ai dimuat di panel yang sama dan login OAuth
  meta/facebook/google di popup internal sesi akun yang sama.
  Subframe/embed tidak dilempar keluar; hanya domain tak tepercaya
  yang dibuka di browser luar. Izin perangkat/bridge tetap sempit.
  v0.7.5 (lokal, belum publish): unduh video >50 MB Windows/Android/
  macOS — tidak ada batas 50 MB eksplisit; penyebabnya blob dimuat/
  diserahkan utuh (chunk reader Android + string base64 tanpa
  backpressure, salinan berkas berulang; blob-download Chromium
  desktop + dialog simpan menahan aliran). Perbaikan: slice
  192-256 KB dengan ack tiap potongan, registry blob dibatasi total
  byte, cek ruang Android di awal, publish tanpa salinan kedua,
  desktop preload unduhan khusus + .part + validasi sebelum rename.
  Jeda klik->Save As: dialog hanya bisa muncul sesudah muse.ai
  selesai mengambil/membuat blob utuh di renderer (makin besar video
  makin lama, tanpa progres dari situs); indikator Menyiapkan
  unduhan kini muncul seketika saat tombol unduh diklik.
  Upload >50 MB (semua platform): batas unggah muse.ai ±50 MB
  tidak bisa dilewati dari aplikasi; berkas besar yang dipilih di
  panel agen otomatis dipecah File.slice (lazy, tanpa base64/
  memuat utuh) menjadi bagian <45 MiB + manifest gabung, lalu
  diunggah sebagai beberapa lampiran dengan indikator progres.
  Agen menggabungkan part001.. berurutan menjadi berkas asli.
  v0.7.5 (lokal, belum publish): strip tab akun agen bisa digeser/
  slide kiri-kanan semua platform (Windows/macOS seret+roda+tombol
  ‹ › dan posisi geser dipertahankan, Android chip Beranda di ujung
  kiri strip, iOS strip mengikuti tab aktif).
  v0.7.3: tab semua agen terdaftar tampil di
  Windows/macOS sejak aplikasi dibuka (lazy/tidur, nama agen), registry
  tab dipersist; sebelumnya strip desktop hanya Beranda sampai panel
  dibuka sesi itu.
  v0.7.2: popup reaksi muse.ai disembunyikan
  selama seleksi teks aktif (Android/iOS/Windows/macOS) agar tidak
  menutupi teks yang mau disalin; kembali saat seleksi dilepas.
  v0.7.1: copy-paste dua arah semua platform —
  seleksi teks percakapan/chat agen lalu salin, tempel ke kotak pesan;
  Android tekan-lama teks tidak lagi tertimpa menu unduhan (menu hanya
  gambar/tautan berkas, tombol ⬇ header untuk media disentuh),
  Windows/macOS menu klik-kanan Cut/Copy/Paste/Select All + izin
  clipboard origin tepercaya, iOS seleksi WKWebView + UIPasteboard,
  UI bersama tombol Salin per bubble + Tempel di composer.
  v0.7.0: prinsip Muse Deck 0.5.5 — keep-alive
  opt-in tanpa auto-approve, status menunggu dibuktikan ulang (tombol
  nonaktif bukan prompt hidup), unduhan fail-closed saat rute VPN belum
  terbukti, tour di samping target, rollback impor; katalog +24
  skill/repo baru Winova versi 2027-01-01 (metadata saja) dan penanda
  versi skill per agen (⬆️ update belum terpasang per skill/per agen).
  v0.6.9: Tahap 0 kejujuran status (prinsip RJ Musmul, adaptasi
  orisinal) — VPN/proxy hanya ON/hijau bila probe IP membuktikan IP
  keluar berubah dari baseline; selain itu pending/blocked
  fail-closed (desktop dead-end socks5://127.0.0.1:9, kegagalan muat
  tidak memaksa direct, proxy per akun tidak valid terblokir),
  generation counter anti-balapan rute, parser .conf whitelist
  (tolak PostUp/Table/SaveConfig/up/script-security, batas 64KB,
  galat tanpa nilai secret), redaksi secret kanonis diperkuat dan
  diuji secret palsu (tests/tahap0.test.js). Belum dipublish —
  menunggu uji perangkat Nova.
  v0.6.8: adaptasi orisinal Muse Deck 0.5.3 — radar status agen
  (merah perlu keputusan, biru bekerja, hijau selesai belum dilihat,
  oranye senyap lama, abu tidur, teal siaga) + chip/lonceng Perlu
  keputusan; Account Hub pin-di-atas/filter/urutan/folder beragregat
  radar yang bisa dilipat; bulk sleep/wake hanya akun yang terlihat
  (termasuk per folder); notifikasi room mute/nada/unread; tombol
  skenario Brainstorm/Review/Rencana/Putuskan/Serah terima (hanya
  mengisi kotak pesan) + balas-mengutip; papan changelog + tour per
  topik; diagnostik teredaksi (tanpa nama akun/email/kunci/kata
  sandi/cookie/token/IP/isi pesan); cek pembaruan GitHub resmi
  looperid/muse-team-hub dengan verifikasi checksum SHA-256 aset
  sebelum dinyatakan tersimpan (pasang tetap manual, bisa melewati
  versi). Auto-approve Muse Deck DITOLAK: tidak ada persetujuan
  otomatis, semua kirim/keputusan/unduh hanya atas klik Nova.
- `windows/` — Electron, session partition per akun. Installer:
  Actions `windows.yml`.
- `apple/macos/` — Electron macOS, dmg unsigned (Gatekeeper:
  klik kanan > Open; signing/notarization perlu Apple Developer ID).
- `apple/ios/` — kerangka SwiftUI/WKWebView; simulator tanpa signing
  via Actions. Device/TestFlight wajib Apple Developer berbayar.

## Batas jujur / Honest limits
- Login manual oleh pengguna; tidak ada otomasi login/kirim/persetujuan
  atas nama akun. *Manual sign-in; no automation on behalf of accounts.*
- VPN tidak menjamin akses wilayah/fitur dan tidak mengubah
  kuota/limit waktu video akun. *A VPN does not change account quotas.*
- Jangan commit kredensial, `.ovpn`/`.conf` pribadi, atau API key
  (sudah di-.gitignore). *Never commit credentials or private configs.*

Aplikasi ini dibuat oleh Nova Teddy C (087741406981) & Winova (AI agent/assistant)
