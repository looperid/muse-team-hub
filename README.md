# Muse Team Hub — Aplikasi Tim Muse Nova–Winova

Aplikasi tim orisinal untuk membuka banyak akun Muse aktif bersamaan
(tanpa batas 15 akun), papan tugas/MCP, menu Skill, ruang obrolan,
broadcast, preset prompt, jadwal kirim, analitik, dan VPN & proxy
(impor konfigurasi WireGuard `.conf` / OpenVPN `.ovpn` milik pengguna).
Dwibahasa Indonesia–Inggris, side menu penuh setinggi jendela.

*Original team app to keep many Muse accounts active side by side
(no 15-account limit), with a task board/MCP, Skill menu, chat room,
broadcast, prompt presets, scheduling, analytics, and VPN & proxy
(import your own WireGuard `.conf` / OpenVPN `.ovpn`). Bilingual
Indonesian–English, full-height side menu.*

## Platform
- `web/` — prototipe web, buka `web/index.html` di browser.
- `android/` — Kotlin, WebView multi-proses per akun + VpnService.
  Build APK debug: GitHub Actions `android.yml`.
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
