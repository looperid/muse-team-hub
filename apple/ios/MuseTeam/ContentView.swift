import SwiftUI
import WebKit
import CryptoKit

// Muse Team Hub iOS v0.1.2 — kerangka orisinal SwiftUI + WKWebView.
// Layar utama memuat UI tim penuh dari bundle (web/index.html, sama dengan
// prototipe web/Android/Windows/macOS). Tombol "buka panel" di UI web
// memanggil window.open('https://muse.ai/#akun-<id>', 'akun-<id>'):
// WKUIDelegate menangkapnya, id akun dibaca dari fragment URL (nama window
// tidak diekspos WKWebView), lalu panel akun dibuka dengan
// WKWebsiteDataStore per akun (iOS 17+; di bawahnya fallback .default()).
// Login manual oleh pengguna; tanpa otomasi login/kirim/persetujuan.
let museTeamVersion = "0.1.2"

/// UUID stabil dari accountId agar data store akun yang sama selalu sama
/// antar peluncuran (cookie/login awet per akun).
func stableUUID(for accountId: String) -> UUID {
    let digest = SHA256.hash(data: Data(accountId.utf8))
    var bytes = Array(digest.prefix(16))
    bytes[6] = (bytes[6] & 0x0F) | 0x40
    bytes[8] = (bytes[8] & 0x3F) | 0x80
    return UUID(uuid: (bytes[0], bytes[1], bytes[2], bytes[3],
                       bytes[4], bytes[5], bytes[6], bytes[7],
                       bytes[8], bytes[9], bytes[10], bytes[11],
                       bytes[12], bytes[13], bytes[14], bytes[15]))
}

struct AccountPanel: Identifiable {
    let id: String          // mis. "akun-3"
    let url: URL
}

final class LoadState: ObservableObject {
    @Published var isLoading = false
    @Published var loadError: String?
}

final class WebCoordinator: NSObject, WKNavigationDelegate {
    let state: LoadState
    init(_ state: LoadState) { self.state = state }
    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        state.isLoading = true; state.loadError = nil
    }
    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        state.isLoading = false
    }
    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        state.isLoading = false; state.loadError = error.localizedDescription
    }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!,
                 withError error: Error) {
        state.isLoading = false; state.loadError = error.localizedDescription
    }
}

struct TeamWebView: UIViewRepresentable {
    @Binding var accountPanel: AccountPanel?
    @ObservedObject var state: LoadState

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.websiteDataStore = .default()
        let wv = WKWebView(frame: .zero, configuration: cfg)
        wv.navigationDelegate = context.coordinator
        wv.uiDelegate = context.coordinator
        if let url = Bundle.main.url(forResource: "index", withExtension: "html",
                                     subdirectory: "web") {
            wv.loadFileURL(url, allowingReadAccessTo: url.deletingLastPathComponent())
        } else {
            state.loadError = "UI web tidak ditemukan di bundle / Web UI missing from bundle"
        }
        return wv
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: WebCoordinator, WKUIDelegate {
        let parent: TeamWebView
        init(_ parent: TeamWebView) { self.parent = parent; super.init(parent.state) }

        // window.open(muse.ai/#akun-<id>) -> panel akun terisolasi.
        func webView(_ webView: WKWebView,
                     createWebViewWith configuration: WKWebViewConfiguration,
                     for navigationAction: WKNavigationAction,
                     windowFeatures: WKWindowFeatures) -> WKWebView? {
            guard let url = navigationAction.request.url else { return nil }
            if url.host == "muse.ai" {
                let frag = url.fragment ?? ""
                let id = frag.hasPrefix("akun-") ? frag : "akun-utama"
                var clean = URLComponents(url: url, resolvingAgainstBaseURL: false)
                clean?.fragment = nil
                parent.accountPanel = AccountPanel(id: id, url: clean?.url ?? url)
            } else if url.scheme == "http" || url.scheme == "https" {
                UIApplication.shared.open(url)
            }
            return nil
        }
    }
}

struct AccountWebView: UIViewRepresentable {
    let panel: AccountPanel
    @ObservedObject var state: LoadState

    func makeCoordinator() -> WebCoordinator { WebCoordinator(state) }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        if #available(iOS 17.0, *) {
            cfg.websiteDataStore = WKWebsiteDataStore(
                forIdentifier: stableUUID(for: panel.id))
        } else {
            cfg.websiteDataStore = .default()
        }
        let wv = WKWebView(frame: .zero, configuration: cfg)
        wv.navigationDelegate = context.coordinator
        wv.load(URLRequest(url: panel.url))
        return wv
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

struct LoadOverlay: View {
    @ObservedObject var state: LoadState
    var body: some View {
        if state.isLoading { ProgressView("Memuat… / Loading…") }
        if let loadError = state.loadError {
            VStack(spacing: 8) {
                Text("Gagal memuat / Failed to load").bold()
                Text(loadError).font(.footnote).multilineTextAlignment(.center)
            }.padding().background(.thinMaterial).cornerRadius(12).padding()
        }
    }
}

struct ContentView: View {
    @State private var accountPanel: AccountPanel?
    @StateObject private var state = LoadState()

    var body: some View {
        ZStack {
            TeamWebView(accountPanel: $accountPanel, state: state)
                .ignoresSafeArea()
            LoadOverlay(state: state)
        }
        .sheet(item: $accountPanel) { panel in
            AccountSheet(panel: panel)
        }
    }
}

struct AccountSheet: View {
    let panel: AccountPanel
    @StateObject private var state = LoadState()
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ZStack {
                AccountWebView(panel: panel, state: state)
                    .ignoresSafeArea(edges: .bottom)
                LoadOverlay(state: state)
            }
            .navigationTitle(panel.id)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Tutup / Close") { dismiss() }
                }
            }
        }
    }
}
