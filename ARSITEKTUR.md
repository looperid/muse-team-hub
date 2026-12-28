# Aplikasi Tim Muse Multi-Akun — Arsitektur & Batas Nyata

Permintaan Nova 24 Des 2026: satu aplikasi Android + Windows membuka banyak
akun Muse aktif bersamaan (bukan bergantian), antar-akun bisa berkomunikasi
dan saling mengatur penugasan seperti tim produksi, plus VPN yang bisa
import konfigurasi / memakai VPN aplikasi lain.

## Yang bisa dibangun

### 1. Multi-akun aktif bersamaan
- Windows: Electron/Tauri, tiap akun = session partition terpisah
  (cookie/storage terisolasi), semua jendela/panel hidup bersamaan.
- Android: pool 30 proses (`:akun1`..`:akun30`), WebView per akun dengan
  data-directory suffix terpisah (Android 9+): hingga 30 akun aktif
  bersamaan, akun terdaftar tanpa batas, akun tidur melepas slot.
  Batas nyata berikutnya adalah RAM perangkat. Panel akun terasa sebagai
  tab di dalam aplikasi (strip tab akun di atas panel, satu task,
  perpindahan `REORDER_TO_FRONT` tanpa menghancurkan panel lain);
  secara teknis tiap akun tetap activity di proses slotnya sendiri demi
  isolasi sesi.
- Ini persis yang sudah dilakukan Muse Deck v0.4.0 (moccalatte, MIT):
  hub ratusan akun terisolasi, radar status, decision inbox, Android +
  Windows + macOS, VPN WireGuard bawaan import .conf. Panduan pasang
  sudah disiapkan 21 Des 2026, belum terkonfirmasi dipasang Nova.

### 2. Komunikasi & penugasan antar-akun
- Tidak ada API resmi Muse untuk mengendalikan akun lain; Muse resmi
  bersifat personal, satu pengguna satu agen, tanpa group chat.
- Jalur sah: Muse Network / koneksi antar-Muse dan side chat eksternal —
  agen bisa saling berkirim pesan bila terhubung, dengan persetujuan
  pemilik masing-masing.
- Jalur aplikasi kita: papan tugas lokal (task board) di atas panel akun —
  buat tugas, tetapkan ke akun, status, hasil; pengiriman tugas ke akun
  dilakukan dengan membuka panel akun itu dan menempelkan instruksi
  (manual/semi-otomatis). Otomasi penuh sesi web (klik/ketik otomatis
  atas nama akun) berisiko TOS/akun, pola yang sama dengan Muse4AI yang
  dinilai LEWATI 8 Des 2026.
- Alternatif tanpa multi-akun: Winova sendiri sudah punya subagen paralel,
  side chat per topik, dan penjadwalan — tim produksi dalam satu akun.

### 3. VPN
- Import konfigurasi: bisa — WireGuard .conf (dan OpenVPN .ovpn) diimpor
  ke aplikasi, tunnel khusus aplikasi (per-app) di Windows; di Android
  lewat VpnService.
- Memakai VPN aplikasi lain: Android hanya mengizinkan SATU VPN aktif
  sistem pada satu waktu. Bila VPN lain (mis. Pawxy) sudah aktif, trafik
  aplikasi kita otomatis lewat VPN itu — tidak perlu dan tidak bisa
  menumpuk tunnel kedua dari aplikasi kita. Pilihannya: (a) andalkan VPN
  sistem yang aktif, (b) matikan VPN lain lalu pakai tunnel bawaan
  aplikasi kita dari .conf yang diimpor.
- Windows: tunnel WireGuard per aplikasi bisa berdampingan dengan VPN
  sistem lain dengan routing yang diatur.

## Rekomendasi
1. Tercepat: pakai Muse Deck untuk multi-akun + VPN, tambahkan papan
   tugas tim buatan kita sebagai pendamping (web app lokal).
2. Bangun aplikasi orisinal Android + Windows (Electron + WebView
   multi-proses) dengan papan tugas terintegrasi — pekerjaan besar,
   risiko TOS sama, manfaat di atas Muse Deck terutama di papan tugas.
3. Tanpa multi-akun: maksimalkan tim subagen Winova + side chat topik.

## Skill MuseHub (keputusan arah Nova 24 Des 2026)
Nova ingin 206 skill MuseHub dipelajari, dipasang, dan dipindahkan/diaktifkan
ke aplikasi Android buatan kita nanti. Batas: isi skill itu karya pihak lain;
menyalin seluruhnya ke aplikasi kita = redistribusi tanpa lisensi. Jalur bersih:
(1) bedah prinsipnya, tempa versi orisinal untuk skill yang relevan;
(2) aplikasi kita punya menu Skill dengan impor SKILL.md/paket skill milik
pengguna sendiri + katalog skill orisinal Nova-Winova, aktif per akun/tim;
(3) skill pihak ketiga hanya masuk bila lisensinya mengizinkan.
