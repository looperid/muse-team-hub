import SwiftUI
import WebKit
import CryptoKit
import UserNotifications

// Muse Team Hub iOS v0.5.3 — kerangka orisinal SwiftUI + WKWebView.
// Layar utama memuat UI tim penuh dari bundle (web/index.html, sama dengan
// prototipe web/Android/Windows/macOS). Tombol "buka panel" di UI web
// memanggil window.open('https://muse.ai/#akun-<id>', 'akun-<id>'):
// WKUIDelegate menangkapnya, id akun dibaca dari fragment URL (nama window
// tidak diekspos WKWebView), lalu panel akun dibuka dengan
// WKWebsiteDataStore per akun (iOS 17+; di bawahnya fallback .default()).
// Login manual oleh pengguna; tanpa otomasi login/kirim/persetujuan.
let museTeamVersion = "0.5.3"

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

/// State native iOS v0.5.3 (probe/unduhan/antrean/keputusan) di UserDefaults.
enum NativeStore {
    static var json: String {
        get { UserDefaults.standard.string(forKey: "nativeState") ??
            "{\"probes\":{},\"downloads\":[],\"decisions\":[],\"queue\":[],\"vpn\":{\"state\":\"tidak-didukung\",\"detail\":\"VPN iOS butuh Network Extension entitlement Apple Developer.\"},\"ip\":{\"before\":\"\",\"after\":\"\"}}" }
        set { UserDefaults.standard.set(newValue, forKey: "nativeState") }
    }
    static func notify(_ title: String, _ body: String, after: TimeInterval = 1) {
        let c = UNUserNotificationCenter.current()
        c.requestAuthorization(options: [.alert, .sound]) { _, _ in }
        let content = UNMutableNotificationContent()
        content.title = title; content.body = body
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: max(1, after), repeats: false)
        c.add(UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: trigger))
    }
}

/// Ekspor/impor cookie sesi per akun (iOS 17+ data store per akun).
/// Hanya domain login; plaintext hanya singgah di memori menuju UI
/// untuk dienkripsi kata sandi pengguna.
enum SessionCookies {
    static let domains = ["muse.ai", "meta.com", "facebook.com",
                          "google.com", "googleusercontent.com"]
    static func allowed(_ domain: String) -> Bool {
        let d = domain.lowercased().hasPrefix(".")
            ? String(domain.lowercased().dropFirst()) : domain.lowercased()
        return domains.contains { d == $0 || d.hasSuffix("." + $0) }
    }
    static func store(for accountId: String) -> WKWebsiteDataStore {
        let id = accountId.hasPrefix("akun-") ? accountId : "akun-" + accountId
        if #available(iOS 17.0, *) {
            return WKWebsiteDataStore(forIdentifier: stableUUID(for: id))
        }
        return .default()
    }
    static func collect(ids: [String], done: @escaping (String) -> Void) {
        var results: [[String: Any]] = []
        func step(_ index: Int) {
            if index >= ids.count {
                let data = (try? JSONSerialization.data(withJSONObject: results)) ?? Data("[]".utf8)
                done(String(data: data, encoding: .utf8) ?? "[]")
                return
            }
            let raw = ids[index]
            let id = raw.hasPrefix("akun-") ? raw : "akun-" + raw
            store(for: id).httpCookieStore.getAllCookies { cookies in
                let mapped = cookies.filter { allowed($0.domain) }.map { c in
                    ["name": c.name, "value": c.value,
                     "domain": c.domain.hasPrefix(".") ? String(c.domain.dropFirst()) : c.domain,
                     "path": c.path, "secure": c.isSecure,
                     "httpOnly": c.isHTTPOnly] as [String: Any]
                }
                results.append(["accountId": id, "cookies": mapped])
                step(index + 1)
            }
        }
        step(0)
    }
    static func restore(json: String, done: @escaping (String) -> Void) {
        guard let data = json.data(using: .utf8),
              let sessions = (try? JSONSerialization.jsonObject(with: data))
                as? [[String: Any]] else { done("{\"restored\":0}"); return }
        var restored = 0
        func step(_ index: Int) {
            if index >= sessions.count { done("{\"restored\":\(restored)}"); return }
            let item = sessions[index]
            let raw = item["accountId"] as? String ?? ""
            let id = raw.hasPrefix("akun-") ? raw : "akun-" + raw
            let cookies = item["cookies"] as? [[String: Any]] ?? []
            let store = store(for: id).httpCookieStore
            var pending = 0
            var any = false
            for c in cookies {
                let domain = (c["domain"] as? String ?? "").lowercased()
                guard allowed(domain),
                      let name = c["name"] as? String, !name.isEmpty,
                      let value = c["value"] as? String, !value.isEmpty else { continue }
                var props: [HTTPCookiePropertyKey: Any] = [
                    .name: name, .value: value,
                    .domain: "." + (domain.hasPrefix(".") ? String(domain.dropFirst()) : domain),
                    .path: c["path"] as? String ?? "/",
                    .secure: "TRUE",
                    .expires: Date(timeIntervalSinceNow: 31536000)
                ]
                if (c["httpOnly"] as? Bool) == true { props[.init("HttpOnly")] = "TRUE" }
                guard let cookie = HTTPCookie(properties: props) else { continue }
                pending += 1; any = true
                store.setCookie(cookie) {
                    pending -= 1
                    if pending == 0 { if any { restored += 1 }; step(index + 1) }
                }
            }
            if pending == 0 { step(index + 1) }
        }
        step(0)
    }
}

struct AccountPanel: Identifiable {
    let id: String          // mis. "akun-3"
    let url: URL
}

final class LoadState: ObservableObject {
    @Published var isLoading = false
    @Published var loadError: String?
}

class WebCoordinator: NSObject, WKNavigationDelegate, WKUIDelegate, WKDownloadDelegate, WKScriptMessageHandler {
    weak var mainWebView: WKWebView?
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
    // Ekspor/unduhan (blob JSON tim): jadikan WKDownload, simpan ke Documents.
    func webView(_ webView: WKWebView,
                 decidePolicyFor navigationResponse: WKNavigationResponse,
                 decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
        if navigationResponse.canShowMIMEType {
            decisionHandler(.allow)
        } else {
            decisionHandler(.download)
        }
    }
    func webView(_ webView: WKWebView, navigationResponse: WKNavigationResponse,
                 didBecome download: WKDownload) {
        download.delegate = self
    }
    func download(_ download: WKDownload,
                  decideDestinationUsing response: URLResponse,
                  suggestedFilename: String,
                  completionHandler: @escaping (URL?) -> Void) {
        let docs = FileManager.default.urls(for: .documentDirectory,
                                            in: .userDomainMask).first!
        let dest = docs.appendingPathComponent(suggestedFilename)
        try? FileManager.default.removeItem(at: dest)
        completionHandler(dest)
    }
    func downloadDidFinish(_ download: WKDownload) {
        state.loadError = "Ekspor tersimpan di Documents / Export saved to Documents"
    }
    // Jembatan ekspor JSON tim dari UI web -> Documents.
    func userContentController(_ userContentController: WKUserContentController,
                               didReceive message: WKScriptMessage) {
        if message.name == "teamNative" {
            let body = message.body as? [String: Any] ?? [:]
            let action = body["action"] as? String ?? ""
            if action == "state", let v = body["value"] as? String { NativeStore.json = v }
            if action == "collectSessions" {
                let ids = body["ids"] as? [String] ?? []
                SessionCookies.collect(ids: ids) { json in
                    DispatchQueue.main.async {
                        self.mainWebView?.evaluateJavaScript(
                            "window.__sessionCollectResolve&&window.__sessionCollectResolve(\(json))")
                    }
                }
            }
            if action == "restoreSessions" {
                SessionCookies.restore(json: body["sessions"] as? String ?? "[]") { json in
                    DispatchQueue.main.async {
                        self.mainWebView?.evaluateJavaScript(
                            "window.__sessionRestoreResolve&&window.__sessionRestoreResolve(\(json))")
                    }
                }
            }
            if action == "notify" {
                NativeStore.notify(body["title"] as? String ?? "Muse Team",
                                   body["body"] as? String ?? "",
                                   after: body["after"] as? TimeInterval ?? 1)
            }
            return
        }
        guard message.name == "saveExport",
              let body = message.body as? [String: Any],
              let b64 = body["base64"] as? String,
              let data = Data(base64Encoded: b64) else {
            state.loadError = "Ekspor gagal / Export failed"; return
        }
        let name = (body["fileName"] as? String) ?? "muse-team-data.json"
        let docs = FileManager.default.urls(for: .documentDirectory,
                                            in: .userDomainMask).first!
        do {
            try data.write(to: docs.appendingPathComponent(name))
            state.loadError = "Ekspor tersimpan di Documents / Export saved to Documents"
        } catch {
            state.loadError = "Ekspor gagal / Export failed: \(error.localizedDescription)"
        }
    }
    func download(_ download: WKDownload, didFailWithError error: Error,
                  resumeData: Data?) {
        state.loadError = "Ekspor gagal / Export failed: \(error.localizedDescription)"
    }
}

struct TeamWebView: UIViewRepresentable {
    @Binding var accountPanel: AccountPanel?
    @ObservedObject var state: LoadState

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.userContentController.add(context.coordinator, name: "saveExport")
        cfg.userContentController.add(context.coordinator, name: "teamNative")
        let shim = """
        window.__iosState = localStorage.getItem('iosNativeState') ||
          JSON.stringify({probes:{},downloads:[],decisions:[],queue:[],
            vpn:{state:'tidak-didukung',detail:'VPN iOS butuh Network Extension entitlement.'},
            ip:{before:'',after:''},proxies:{},schedules:{},tokenProbe:{}});
        window.__iosSave = () => { localStorage.setItem('iosNativeState', window.__iosState);
          window.webkit.messageHandlers.teamNative.postMessage({action:'state',value:window.__iosState});
          if (window.__nativeEvent) window.__nativeEvent(window.__iosState); };
        window.__iosMut = fn => { const s = JSON.parse(window.__iosState); fn(s);
          window.__iosState = JSON.stringify(s); window.__iosSave(); return 'ok'; };
        window.teamNative = {
          getNativeState: () => window.__iosState,
          wakeAll: j => window.__iosMut(s => { JSON.parse(j).forEach((id,i) =>
            window.webkit.messageHandlers.teamNative.postMessage(
              {action:'notify',title:'Bangunkan akun',body:id,after:1+i*2})); }),
          enqueueSend: (a,t,k) => window.__iosMut(s => s.queue.unshift(
            {id:'q'+Date.now(),accountId:a,text:t,kind:k,status:'menunggu-panel',ts:Date.now()})),
          scheduleSend: (id,e,a,t) => window.__iosMut(s => { s.schedules[id]={epochMs:e,accountId:a,text:t};
            window.webkit.messageHandlers.teamNative.postMessage({action:'notify',
              title:'Jadwal jatuh tempo',body:a+' menunggu konfirmasi kirim',
              after:Math.max(1,(e-Date.now())/1000)}); }),
          cancelSchedule: id => window.__iosMut(s => delete s.schedules[id]),
          decide: (id,c) => window.__iosMut(s => { const d=s.decisions.find(x=>x.id===id);
            if(d) d.status=c; }),
          startVpn: () => 'tidak-didukung', stopVpn: () => 'ok',
          checkIp: () => { fetch('https://api.ipify.org?format=json').then(r=>r.json())
            .then(j=>window.__iosMut(s=>{ if(!s.ip.before)s.ip.before=j.ip; else s.ip.after=j.ip; }));
            return 'ok'; },
          setAccountProxy: (a,p) => window.__iosMut(s => { if(p)s.proxies[a]=p; else delete s.proxies[a]; })
        };
        """
        cfg.userContentController.addUserScript(WKUserScript(
            source: shim, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        cfg.websiteDataStore = .default()
        let wv = WKWebView(frame: .zero, configuration: cfg)
        context.coordinator.mainWebView = wv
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

    final class Coordinator: WebCoordinator {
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

    func makeCoordinator() -> AccountCoordinator { AccountCoordinator(state) }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.preferences.javaScriptCanOpenWindowsAutomatically = true
        cfg.allowsInlineMediaPlayback = true
        cfg.mediaTypesRequiringUserActionForPlayback = []
        cfg.userContentController.add(context.coordinator, name: "saveExport")
        if #available(iOS 17.0, *) {
            cfg.websiteDataStore = WKWebsiteDataStore(
                forIdentifier: stableUUID(for: panel.id))
        } else {
            cfg.websiteDataStore = .default()
        }
        let wv = WKWebView(frame: .zero, configuration: cfg)
        wv.navigationDelegate = context.coordinator
        // WKWebView menampilkan document picker bawaan untuk <input type=file>
        // (impor .conf/.ovpn/.txt) tanpa delegate khusus; uiDelegate dipasang
        // agar window.open dari panel akun tidak hilang diam-diam.
        wv.uiDelegate = context.coordinator
        // UA WKWebView bawaan dapat ditolak login Google/Meta; samakan
        // dengan Safari iOS modern. Login tetap manual oleh pengguna.
        wv.customUserAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
        wv.load(URLRequest(url: panel.url))
        return wv
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class AccountCoordinator: WebCoordinator {
        private var popups: [WKWebView] = []
        // v0.5.5: panel akun hanya domain Muse/login resmi; domain lain
        // dibuka di Safari, bukan di sesi akun.
        private func trusted(_ url: URL?) -> Bool {
            guard let u = url, u.scheme == "https", let h = u.host?.lowercased()
            else { return false }
            return ["muse.ai", "meta.com", "facebook.com", "google.com",
                    "googleusercontent.com"].contains { h == $0 || h.hasSuffix("." + $0) }
        }
        func webView(_ webView: WKWebView,
                     decidePolicyFor navigationAction: WKNavigationAction,
                     decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            let url = navigationAction.request.url
            if trusted(url) || url?.scheme == "about" || url?.scheme == "blob" ||
               url?.scheme == "data" {
                decisionHandler(.allow)
            } else {
                decisionHandler(.cancel)
                if let u = url, u.scheme == "http" || u.scheme == "https" {
                    UIApplication.shared.open(u)
                }
            }
        }

        // Popup OAuth: WKWebView anak dari configuration yang diberikan
        // sistem berbagi data store/cookie akun; tanpa ini window.open
        // login hilang diam-diam (return nil).
        func webView(_ webView: WKWebView,
                     createWebViewWith configuration: WKWebViewConfiguration,
                              for navigationAction: WKNavigationAction,
                              windowFeatures: WKWindowFeatures) -> WKWebView? {
            guard trusted(navigationAction.request.url) else {
                if let u = navigationAction.request.url,
                   u.scheme == "http" || u.scheme == "https" {
                    UIApplication.shared.open(u)
                }
                return nil
            }
            let popup = WKWebView(frame: webView.bounds, configuration: configuration)
            popup.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            popup.navigationDelegate = self
            popup.uiDelegate = self
            popup.customUserAgent = webView.customUserAgent
            webView.addSubview(popup)
            popups.append(popup)
            return popup
        }
        func webViewDidClose(_ webView: WKWebView) {
            webView.removeFromSuperview()
            popups.removeAll { $0 === webView }
        }
    }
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
            .navigationTitle("Muse")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button { dismiss() } label: { Image(systemName: "house") }
                }
            }
        }
    }
}
