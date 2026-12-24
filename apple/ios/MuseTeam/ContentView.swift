import SwiftUI
import WebKit
// Kerangka iOS orisinal: WKWebView dengan WKWebsiteDataStore per akun
// (isolasi cookie/storage), login manual oleh pengguna, tanpa otomasi
// login/kirim/persetujuan. Menu tim sama dengan prototipe web.
struct AccountWebView: UIViewRepresentable {
    let accountId: String
    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        if #available(iOS 17.0, *) {
            cfg.websiteDataStore = WKWebsiteDataStore(forIdentifier: UUID(uuidString: accountId) ?? UUID())
        } else {
            cfg.websiteDataStore = .default()
        }
        let wv = WKWebView(frame: .zero, configuration: cfg)
        wv.load(URLRequest(url: URL(string: "https://muse.ai")!))
        return wv
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}
struct ContentView: View {
    var body: some View {
        NavigationStack {
            List(["Akun Tim / Team Accounts","MCP / Papan Tugas","Skill","Ruang Obrolan / Chat Room",
                  "Broadcast","Preset Prompt","Jadwal Kirim / Schedule","Analitik / Analytics",
                  "VPN & Proxy","Pengaturan / Settings"], id: \.self) { Text($0) }
            .navigationTitle("Muse Team Hub")
        }
    }
}
