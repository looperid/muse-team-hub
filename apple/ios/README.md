# iOS (kerangka SwiftUI + WKWebView v0.4.6)

Build simulator tanpa signing lewat GitHub Actions (`ios-simulator.yml`).
Untuk pasang di iPhone/TestFlight/App Store wajib akun Apple Developer
berbayar + signing; itu langkah Nova. VPN iOS butuh Network Extension
entitlement dari Apple Developer.

v0.4.6: layar utama memuat UI tim penuh dari bundle `MuseTeam/web/index.html`
(salin ke folder resources Xcode sebagai folder reference `web`), panel akun
per data store (iOS 17+), indikator loading + pesan error.

v0.4.6: jembatan teamNative (probe/antrean/jadwal notifikasi/keputusan/log), VPN tetap butuh entitlement.

v0.4.6: laporan token semua akun tampil dari hasil terakhir/manual; probe token berurutan native belum didukung iOS (dinyatakan jujur di UI), tombol tanya semua via Ruang Obrolan tetap tersedia.
