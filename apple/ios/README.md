# iOS (kerangka SwiftUI + WKWebView v0.3.3)

Build simulator tanpa signing lewat GitHub Actions (`ios-simulator.yml`).
Untuk pasang di iPhone/TestFlight/App Store wajib akun Apple Developer
berbayar + signing; itu langkah Nova. VPN iOS butuh Network Extension
entitlement dari Apple Developer.

v0.3.3: layar utama memuat UI tim penuh dari bundle `MuseTeam/web/index.html`
(salin ke folder resources Xcode sebagai folder reference `web`), panel akun
per data store (iOS 17+), indikator loading + pesan error.

v0.3.3: jembatan teamNative (probe/antrean/jadwal notifikasi/keputusan/log), VPN tetap butuh entitlement.
