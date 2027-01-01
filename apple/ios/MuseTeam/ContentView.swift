import SwiftUI
import UIKit
import WebKit
import CryptoKit
import UserNotifications

// Muse Team Hub iOS v0.6.8 — kerangka orisinal SwiftUI + WKWebView.
// Layar utama memuat UI tim penuh dari bundle (web/index.html, sama dengan
// prototipe web/Android/Windows/macOS). Tombol "buka panel" di UI web
// memanggil window.open('https://muse.ai/#akun-<id>', 'akun-<id>'):
// WKUIDelegate menangkapnya, id akun dibaca dari fragment URL (nama window
// tidak diekspos WKWebView), lalu akun dibuka sebagai TAB di dalam
// aplikasi (overlay full-screen + strip tab, bukan sheet/window baru)
// dengan WKWebsiteDataStore per akun (iOS 17+; di bawahnya fallback
// .default()). WKWebView tiap tab dipertahankan hidup selama tabnya ada,
// jadi pindah tab tidak memuat ulang halaman.
// Login manual oleh pengguna; tanpa otomasi login/kirim/persetujuan.
let museTeamVersion = "0.7.5"

/// v0.6.7: domain navigasi tepercaya (muse.ai/meta/facebook/google
/// + subdomain, termasuk meta.ai/instagram.com/googleapis.com/
/// gstatic.com untuk hop login) selalu tetap INTERNAL di Muse Team;
/// hanya domain tak tepercaya yang dibuka di Safari.
func isTrustedNavURL(_ url: URL?) -> Bool {
    guard let u = url, u.scheme == "https" || u.scheme == "http",
          let h = u.host?.lowercased() else { return false }
    return ["muse.ai", "meta.com", "meta.ai", "facebook.com", "fb.com",
            "instagram.com", "google.com", "googleusercontent.com",
            "googleapis.com", "gstatic.com"]
        .contains { h == $0 || h.hasSuffix("." + $0) }
}

/// v0.7.1 seleksi teks percakapan agen di WKWebView: sebagian UI chat
/// memasang user-select/touch-callout none sehingga tekan-lama tidak
/// memunculkan handle + Salin. Paksa isi teks bisa diseleksi; kontrol
/// tetap tidak. Copy/paste sendiri native iOS (callout sistem).
func addSelectionScript(_ cfg: WKWebViewConfiguration) {
    let js = """
(function(){if(window.__mtSelWatch)return;window.__mtSelWatch=1;
var st=document.createElement('style');st.id='mt-selection';
st.textContent='body,main,article,p,li,pre,code,blockquote,td,th,[class*="message"],[class*="markdown"],[contenteditable]{-webkit-user-select:text!important;user-select:text!important;-webkit-touch-callout:default!important}button,[role="button"],nav,header,footer{-webkit-user-select:none;user-select:none}html.mt-selecting [role="menu"],html.mt-selecting [role="dialog"],html.mt-selecting [data-radix-popper-content-wrapper]{visibility:hidden!important;pointer-events:none!important}';
(document.head||document.documentElement).appendChild(st);
function isPopup(el){try{if(!el||el.id==='mt-bar')return false;var t=(el.innerText||'').slice(0,400);if(!(/Reply/.test(t)&&/Copy/.test(t)))return false;var r=el.getBoundingClientRect();if(r.width<80||r.height<40||r.width>window.innerWidth*0.98)return false;var p=getComputedStyle(el).position;return p==='fixed'||p==='absolute';}catch(e){return false}}
function hide(){document.querySelectorAll('div,section').forEach(function(el){if(isPopup(el)&&el.dataset.mtHidden===undefined){el.dataset.mtHidden=el.style.visibility||'';el.style.setProperty('visibility','hidden','important');el.style.setProperty('pointer-events','none','important');}});}
function show(){document.querySelectorAll('[data-mt-hidden]').forEach(function(el){el.style.visibility=el.dataset.mtHidden;el.style.pointerEvents='';delete el.dataset.mtHidden;});}
function sync(){var s=window.getSelection();var a=!!(s&&!s.isCollapsed&&String(s).trim());document.documentElement.classList.toggle('mt-selecting',a);if(a)hide();else show();}
document.addEventListener('selectionchange',sync);
try{new MutationObserver(function(){if(document.documentElement.classList.contains('mt-selecting'))hide();}).observe(document.documentElement,{childList:true,subtree:true});}catch(e){}
})()
(function(){if(window.__mtUploadSplit)return;window.__mtUploadSplit=1;
var LIMIT=47185920;
function toast(msg){try{var b=document.getElementById('mt-upbar');
if(!b){b=document.createElement('div');b.id='mt-upbar';
b.style.cssText='position:fixed;left:12px;right:12px;bottom:84px;z-index:999999;background:#0f766e;color:#fff;padding:10px 14px;border-radius:12px;font:14px system-ui;box-shadow:0 4px 18px rgba(0,0,0,.35)';
document.body.appendChild(b);}
b.textContent=msg;b.style.display='block';
clearTimeout(b._t);b._t=setTimeout(function(){b.style.display='none';},20000);}catch(_){}}
document.addEventListener('change',function(e){
var inp=e.target;
if(!inp||inp.tagName!=='INPUT'||inp.type!=='file'||inp.dataset.mtSplit)return;
var files=[].slice.call(inp.files||[]);
if(!files.some(function(f){return f.size>LIMIT;}))return;
e.preventDefault();e.stopImmediatePropagation();
var dt=new DataTransfer();var made=0;
files.forEach(function(f){
 if(f.size<=LIMIT){dt.items.add(f);return;}
 var n=Math.ceil(f.size/LIMIT);
 for(var i=0;i<n;i++){
  var part=f.slice(i*LIMIT,(i+1)*LIMIT,'application/octet-stream');
  dt.items.add(new File([part],
   f.name+'.part'+String(i+1).padStart(3,'0')+'of'+String(n).padStart(3,'0'),
   {type:'application/octet-stream',lastModified:f.lastModified}));
  made++;toast('Menyiapkan unggahan besar: '+made+' bagian…');}
 var man='MUSE TEAM UPLOAD BESAR / LARGE UPLOAD\n'+
  'Berkas asli: '+f.name+'\nUkuran: '+f.size+' byte\nBagian: '+n+
  ' (maks 45 MiB per bagian, batas unggah muse.ai ±50 MB)\n'+
  'Gabung berurutan part001..part'+String(n).padStart(3,'0')+
  ' menjadi berkas asli, manifest ini dibuang.\n'+
  'Contoh: cat "'+f.name+'.part"* > "'+f.name+'"\n';
 dt.items.add(new File([man],f.name+'.manifest.txt',{type:'text/plain'}));
});
inp.multiple=true;inp.dataset.mtSplit='1';inp.files=dt.files;
toast('Mengunggah '+dt.files.length+' berkas bagian (tiap bagian <45 MiB)…');
inp.dispatchEvent(new Event('change',{bubbles:true}));
setTimeout(function(){delete inp.dataset.mtSplit;},1500);
},true);})()
"""
    cfg.userContentController.addUserScript(WKUserScript(
        source: js, injectionTime: .atDocumentEnd, forMainFrameOnly: false))
}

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

/// State native iOS v0.6.8 (probe/unduhan/antrean/keputusan) di UserDefaults.
enum NativeStore {
    static var json: String {
        get { UserDefaults.standard.string(forKey: "nativeState") ??
            "{\"probes\":{},\"downloads\":[],\"decisions\":[],\"queue\":[],\"vpn\":{\"state\":\"tidak-didukung\",\"detail\":\"VPN iOS butuh Network Extension entitlement Apple Developer.\"},\"ip\":{\"before\":\"\",\"after\":\"\"}}" }
        set { UserDefaults.standard.set(newValue, forKey: "nativeState") }
    }
    static func rendererLog(_ kind: String, accountId: String,
                            detail: String, url: URL?) {
        let safe = url.map { "\($0.scheme ?? "https")://\($0.host ?? "")\($0.path)" } ?? ""
        let entry: [String: Any] = ["ts": Int(Date().timeIntervalSince1970 * 1000),
            "kind": kind, "accountId": accountId,
            "detail": String(detail.prefix(300)), "url": safe]
        let line = (try? JSONSerialization.data(withJSONObject: entry))
            .flatMap { String(data: $0, encoding: .utf8) } ?? kind
        let old = UserDefaults.standard.string(forKey: "rendererLog") ?? ""
        UserDefaults.standard.set(String((old + "\n" + line).suffix(60000)),
                                  forKey: "rendererLog")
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
    @Published var recoveryMessage: String?
}

class WebCoordinator: NSObject, WKNavigationDelegate, WKUIDelegate, WKDownloadDelegate, WKScriptMessageHandler {
    weak var mainWebView: WKWebView?
    let state: LoadState
    var accountId = "main-ui"
    private var recoveryTimes: [Date] = []
    private var recoveryPending = false
    private var downloadDest: URL?
    private var downloadMime: String?
    init(_ state: LoadState) { self.state = state }

    // Pemulihan renderer v0.6.0: proses konten WKWebView dapat dibunuh
    // iOS saat tekanan memori sehingga panel putih. Muat ulang URL yang
    // sama pada WKWebsiteDataStore akun yang sama, maks 3x/2 menit,
    // tanpa menghapus cache/cookie/sesi login.
    private func scheduleRecovery(_ webView: WKWebView, reason: String) {
        guard !recoveryPending else { return }
        let now = Date()
        recoveryTimes.removeAll { now.timeIntervalSince($0) > 120 }
        guard recoveryTimes.count < 3 else {
            NativeStore.rendererLog("renderer-recovery-exhausted",
                accountId: accountId, detail: reason, url: webView.url)
            state.isLoading = false
            state.recoveryMessage = nil
            state.loadError = "Panel berhenti berulang kali, kemungkinan memori penuh. " +
                "Sesi login tidak dihapus. Tutup panel lain lalu coba lagi."
            return
        }
        recoveryTimes.append(now)
        recoveryPending = true
        let attempt = recoveryTimes.count
        let delay = [0.8, 2.0, 5.0][attempt - 1]
        NativeStore.rendererLog("renderer-recovery", accountId: accountId,
            detail: "\(reason) attempt=\(attempt) delay=\(delay)", url: webView.url)
        state.isLoading = true
        state.loadError = nil
        state.recoveryMessage = "Memulihkan panel akun… (\(attempt)/3)"
        DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self, weak webView] in
            guard let self, let webView else { return }
            self.recoveryPending = false
            if webView.url != nil {
                webView.reload()
            } else if self.accountId != "main-ui" {
                webView.load(URLRequest(url: URL(string: "https://muse.ai")!))
            }
        }
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        NativeStore.rendererLog("web-content-process-terminated",
            accountId: accountId, detail: "WKWebView renderer terminated",
            url: webView.url)
        scheduleRecovery(webView, reason: "web-content-process-terminated")
    }

    private func handleFailure(_ webView: WKWebView, _ error: Error) {
        let ns = error as NSError
        // -999 dibatalkan navigasi baru; bukan kegagalan pengguna.
        if ns.domain == NSURLErrorDomain && ns.code == NSURLErrorCancelled { return }
        NativeStore.rendererLog("did-fail-load", accountId: accountId,
            detail: "\(ns.domain) \(ns.code) \(error.localizedDescription)",
            url: webView.url)
        let transient: Set<Int> = [NSURLErrorTimedOut,
            NSURLErrorCannotFindHost, NSURLErrorCannotConnectToHost,
            NSURLErrorNetworkConnectionLost, NSURLErrorNotConnectedToInternet,
            NSURLErrorDNSLookupFailed, NSURLErrorResourceUnavailable]
        if ns.domain == NSURLErrorDomain && transient.contains(ns.code) {
            scheduleRecovery(webView, reason: "did-fail-load \(ns.code)")
        } else {
            state.isLoading = false
            state.recoveryMessage = nil
            state.loadError = error.localizedDescription
        }
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        state.isLoading = true; state.loadError = nil
    }
    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        state.isLoading = false
        state.recoveryMessage = nil
    }
    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        handleFailure(webView, error)
    }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!,
                 withError error: Error) {
        handleFailure(webView, error)
    }
    // Unduhan v0.6.0: video/audio/attachment selalu jadi WKDownload
    // walau WKWebView bisa memutarnya, supaya berkas tersimpan valid di
    // Documents dan bisa dibagikan; bukan hanya diputar di panel.
    func webView(_ webView: WKWebView,
                 decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        if navigationAction.shouldPerformDownload {
            decisionHandler(.download)
        } else {
            decisionHandler(.allow)
        }
    }
    func webView(_ webView: WKWebView,
                 navigationAction: WKNavigationAction,
                 didBecome download: WKDownload) {
        download.delegate = self
    }
    func webView(_ webView: WKWebView,
                 decidePolicyFor navigationResponse: WKNavigationResponse,
                 decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
        let mime = navigationResponse.response.mimeType?.lowercased() ?? ""
        let disposition = (navigationResponse.response as? HTTPURLResponse)?
            .value(forHTTPHeaderField: "Content-Disposition")?
            .lowercased() ?? ""
        if !navigationResponse.canShowMIMEType || mime.hasPrefix("video/")
            || mime.hasPrefix("audio/")
            || disposition.contains("attachment") {
            decisionHandler(.download)
        } else {
            decisionHandler(.allow)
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
        downloadMime = response.mimeType?.lowercased()
        var name = (suggestedFilename as NSString).lastPathComponent
            .replacingOccurrences(of: ":", with: "_")
        let extByMime = ["video/mp4": "mp4", "video/webm": "webm",
            "video/quicktime": "mov", "audio/mpeg": "mp3",
            "audio/mp4": "m4a", "image/png": "png",
            "image/jpeg": "jpg", "application/pdf": "pdf",
            "application/json": "json", "application/zip": "zip"]
        if (name as NSString).pathExtension.isEmpty,
           let ext = extByMime[downloadMime ?? ""] {
            name += "." + ext
        }
        if name.isEmpty { name = "unduhan" }
        var dest = docs.appendingPathComponent(name)
        var i = 1
        while FileManager.default.fileExists(atPath: dest.path) {
            let base = (name as NSString).deletingPathExtension
            let ext = (name as NSString).pathExtension
            dest = docs.appendingPathComponent(
                ext.isEmpty ? "\(base) (\(i))" : "\(base) (\(i)).\(ext)")
            i += 1
        }
        downloadDest = dest
        completionHandler(dest)
    }
    func downloadDidFinish(_ download: WKDownload) {
        // Validasi ukuran + magic bytes media; halaman error berlabel
        // .mp4 dihapus dan dilaporkan jujur, bukan dinyatakan tersimpan.
        guard let dest = downloadDest else { return }
        downloadDest = nil
        let size = (try? FileManager.default.attributesOfItem(
            atPath: dest.path)[.size] as? Int) ?? 0
        var sniffed: String?
        if let handle = try? FileHandle(forReadingFrom: dest) {
            let head = handle.readData(ofLength: 512)
            try? handle.close()
            if head.count >= 12,
               String(decoding: head[4..<8], as: UTF8.self) == "ftyp" {
                sniffed = String(decoding: head[8..<12], as: UTF8.self)
                    .hasPrefix("qt") ? "video/quicktime" : "video/mp4"
            } else if head.count >= 4, head[0] == 0x1A, head[1] == 0x45,
                      head[2] == 0xDF, head[3] == 0xA3 {
                sniffed = "video/webm"
            }
        }
        let mime = downloadMime ?? ""
        let wantsMedia = mime.hasPrefix("video/")
            || mime.hasPrefix("audio/")
            || ["mp4", "webm", "mov", "mkv", "mp3", "m4a", "wav"]
                .contains(dest.pathExtension.lowercased())
        if size == 0 || (wantsMedia && sniffed == nil
                            && mime.hasPrefix("video/")) {
            try? FileManager.default.removeItem(at: dest)
            state.loadError = "Unduhan gagal: isi berkas bukan media valid " +
                "(kemungkinan halaman error/sesi kedaluwarsa). " +
                "Muat ulang chat lalu unduh lagi. / Download failed"
            return
        }
        state.loadError = "Tersimpan di Documents: \(dest.lastPathComponent) " +
            "/ Saved to Documents"
    }
    /// v0.6.8 unduh aset update resmi + verifikasi SHA-256 ke Documents.
    /// Hanya rilis looperid/muse-team-hub; checksum wajib cocok, berkas
    /// salah checksum dihapus. Tidak pasang otomatis (iOS/TestFlight).
    func verifyUpdate(url: String, name: String, sha256: String) {
        let expected = sha256.lowercased()
        func report(_ ok: Bool, _ detail: String) {
            let safe = detail.replacingOccurrences(of: "'", with: "")
                .replacingOccurrences(of: "\\", with: "")
            DispatchQueue.main.async {
                self.mainWebView?.evaluateJavaScript(
                    "window._updateMsg='" +
                    (ok ? "Checksum cocok ✓ berkas tersimpan: "
                        : "Unduh/verifikasi gagal: ") + safe +
                    "';if(window.views&&window.cur)views[cur]()")
            }
        }
        guard let u = URL(string: url), u.scheme == "https",
              u.host == "github.com",
              u.path.hasPrefix("/looperid/muse-team-hub/releases/download/"),
              expected.range(of: "^[a-f0-9]{64}$",
                             options: .regularExpression) != nil else {
            report(false, "URL/checksum bukan aset rilis resmi"); return
        }
        let safe = (name as NSString).lastPathComponent
        URLSession.shared.downloadTask(with: u) { tmp, _, error in
            guard let tmp, error == nil else {
                report(false, error?.localizedDescription ?? "unduhan gagal")
                return
            }
            do {
                var hasher = SHA256()
                let handle = try FileHandle(forReadingFrom: tmp)
                while true {
                    let chunk = handle.readData(ofLength: 64 * 1024)
                    if chunk.isEmpty { break }
                    hasher.update(data: chunk)
                }
                try handle.close()
                let got = hasher.finalize()
                    .map { String(format: "%02x", $0) }.joined()
                guard got == expected else {
                    try? FileManager.default.removeItem(at: tmp)
                    report(false, "checksum tidak cocok"); return
                }
                let docs = FileManager.default.urls(
                    for: .documentDirectory, in: .userDomainMask).first!
                let dest = docs.appendingPathComponent(safe)
                try? FileManager.default.removeItem(at: dest)
                try FileManager.default.copyItem(at: tmp, to: dest)
                report(true, "Documents/" + safe)
            } catch {
                report(false, error.localizedDescription)
            }
        }.resume()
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
            if action == "copyText" {
                UIPasteboard.general.string = body["value"] as? String ?? ""
            }
            if action == "pasteText" {
                let value = UIPasteboard.general.string ?? ""
                let data = (try? JSONSerialization.data(
                    withJSONObject: [value])) ?? Data("[\"\"]".utf8)
                let json = String(data: data, encoding: .utf8) ?? "[\"\"]"
                DispatchQueue.main.async {
                    self.mainWebView?.evaluateJavaScript(
                        "window.__pasteResolve&&window.__pasteResolve((\(json))[0])")
                }
            }
            if action == "downloadUpdate" {
                verifyUpdate(url: body["url"] as? String ?? "",
                             name: body["name"] as? String ?? "",
                             sha256: body["sha256"] as? String ?? "")
            }
            return
        }
        guard message.name == "saveExport",
              let body = message.body as? [String: Any],
              let b64 = body["base64"] as? String,
              let data = Data(base64Encoded: b64), !data.isEmpty else {
            state.loadError = "Ekspor gagal / Export failed"; return
        }
        let name = ((body["fileName"] as? String)
            ?? "muse-team-data.json") as NSString
        let safeName = name.lastPathComponent.isEmpty
            ? "muse-team-data.json" : name.lastPathComponent
        let docs = FileManager.default.urls(for: .documentDirectory,
                                            in: .userDomainMask).first!
        do {
            try data.write(to: docs.appendingPathComponent(safeName))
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
    // Model tab akun (kelas, referensi stabil): coordinator yang dibuat
    // sekali tetap menunjuk model yang sama walau struct ini dibuat ulang.
    let accountTabs: AccountTabsModel
    @ObservedObject var state: LoadState

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.userContentController.add(context.coordinator, name: "saveExport")
        cfg.userContentController.add(context.coordinator, name: "teamNative")
        let diagJson = (try? JSONSerialization.data(
            withJSONObject: [UserDefaults.standard.string(forKey: "rendererLog") ?? ""]))
            .flatMap { String(data: $0, encoding: .utf8) } ?? "[\"\"]"
        let shim = """
        window.__iosDiag = (\(diagJson))[0] || '';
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
          setAccountProxy: (a,p) => window.__iosMut(s => { if(p)s.proxies[a]=p; else delete s.proxies[a]; }),
          notify: (title,body) => window.webkit.messageHandlers.teamNative.postMessage(
            {action:'notify',title:String(title||'Muse Team'),body:String(body||''),after:1}),
          diagnostics: () => window.__iosDiag || '',
          copyText: t => { window.webkit.messageHandlers.teamNative
            .postMessage({action:'copyText',value:String(t ?? '')});
            return true; },
          pasteText: () => new Promise(resolve => {
            window.__pasteResolve = resolve;
            window.webkit.messageHandlers.teamNative
              .postMessage({action:'pasteText'});
            setTimeout(() => resolve(''), 1500); }),
          downloadUpdate: (url,name,sha256) => {
            window.webkit.messageHandlers.teamNative.postMessage(
              {action:'downloadUpdate',url:String(url||''),name:String(name||''),
               sha256:String(sha256||'')});
            return JSON.stringify({pending:true,name:String(name||'')}); }
        };
"""
        addSelectionScript(cfg)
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

        // window.open(muse.ai/#akun-<id>) -> tab akun terisolasi di
        // dalam aplikasi; tab yang sudah ada diaktifkan, bukan diduplikat.
        func webView(_ webView: WKWebView,
                     createWebViewWith configuration: WKWebViewConfiguration,
                     for navigationAction: WKNavigationAction,
                     windowFeatures: WKWindowFeatures) -> WKWebView? {
            guard let url = navigationAction.request.url else { return nil }
            if isTrustedNavURL(url) {
                // Buka panel akun: selalu tab akun internal (akun
                // ke-13/20/50 sama saja), tidak pernah Safari.
                let frag = url.fragment ?? ""
                let id = frag.hasPrefix("akun-") ? frag : "akun-utama"
                var clean = URLComponents(url: url, resolvingAgainstBaseURL: false)
                clean?.fragment = nil
                clean?.scheme = "https"
                let host = url.host?.lowercased() ?? ""
                let dest = (host == "muse.ai" || host.hasSuffix(".muse.ai"))
                    ? (clean?.url ?? url)
                    : URL(string: "https://muse.ai")!
                parent.accountTabs.open(AccountPanel(id: id, url: dest))
            } else if url.scheme == "http" || url.scheme == "https" {
                UIApplication.shared.open(url)
            }
            return nil
        }
    }
}

/// Satu tab akun (v0.6.7 lazy/hibernasi): tab TIDAK dibatasi jumlahnya
/// (akun ke-13/20/50 sama saja), WKWebView hanya dibuat saat tab
/// diaktifkan dan ditidurkan (dilepas) bila tab hidup melebihi anggaran
/// memori — tabnya tetap ada di strip (label 💤), klik membangunkan lagi
/// dari data store akun yang sama (stableUUID), sesi login tidak berubah.
final class AccountTab: Identifiable {
    let id: String          // mis. "akun-3"
    let state: LoadState
    let coordinator: AccountWebView.AccountCoordinator
    private(set) var webView: WKWebView?
    private var url: URL
    var lastActivated = Date()
    var isLive: Bool { webView != nil }

    /// Label strip tab dari id akun (nama akun tidak diekspos ke native);
    /// tab tidur ditandai 💤.
    var label: String {
        let raw = id.hasPrefix("akun-") ? String(id.dropFirst(5)) : id
        return "Akun " + raw + (isLive ? "" : " 💤")
    }

    init(panel: AccountPanel) {
        id = panel.id
        url = panel.url
        let loadState = LoadState()
        state = loadState
        let coord = AccountWebView.AccountCoordinator(loadState)
        coord.accountId = panel.id
        coordinator = coord
        // WKWebView sengaja TIDAK dibuat di sini (lazy): tab terdaftar
        // tanpa memakan memori renderer sampai diaktifkan.
    }

    @discardableResult
    func ensureWebView() -> WKWebView {
        if let wv = webView { return wv }
        let cfg = WKWebViewConfiguration()
        cfg.preferences.javaScriptCanOpenWindowsAutomatically = true
        cfg.allowsInlineMediaPlayback = true
        cfg.mediaTypesRequiringUserActionForPlayback = []
        cfg.userContentController.add(coordinator, name: "saveExport")
        addSelectionScript(cfg)
        if #available(iOS 17.0, *) {
            cfg.websiteDataStore = WKWebsiteDataStore(
                forIdentifier: stableUUID(for: id))
        } else {
            cfg.websiteDataStore = .default()
        }
        let wv = WKWebView(frame: .zero, configuration: cfg)
        wv.navigationDelegate = coordinator
        // WKWebView menampilkan document picker bawaan untuk <input type=file>
        // (impor .conf/.ovpn/.txt) tanpa delegate khusus; uiDelegate dipasang
        // agar window.open dari panel akun tidak hilang diam-diam.
        wv.uiDelegate = coordinator
        // UA WKWebView bawaan dapat ditolak login Google/Meta; samakan
        // dengan Safari iOS modern. Login tetap manual oleh pengguna.
        wv.customUserAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
        webView = wv
        wv.load(URLRequest(url: url))
        return wv
    }

    /// Tidurkan tab: simpan URL terakhir, lepas WKWebView (memori bebas).
    /// Cookie/sesi tetap di data store akun; tab tetap di strip.
    func hibernate() {
        guard let wv = webView else { return }
        if let u = wv.url { url = u }
        wv.stopLoading()
        wv.removeFromSuperview()
        webView = nil
        state.isLoading = false
    }
}

/// Model panel tab akun dalam aplikasi (pengganti sheet per akun).
/// Jumlah tab tidak dibatasi; maks `maxLive` WKWebView hidup sekaligus
/// (aktif + terbaru), sisanya tidur (💤) dan dibangunkan lazy saat
/// diklik. Kembali ke Beranda hanya menyembunyikan panel.
final class AccountTabsModel: ObservableObject {
    static let maxLive = 3
    @Published private(set) var tabs: [AccountTab] = []
    @Published private(set) var activeId: String?
    @Published var isPresented = false

    var activeTab: AccountTab? { tabs.first { $0.id == activeId } }

    func open(_ panel: AccountPanel) {
        if let existing = tabs.first(where: { $0.id == panel.id }) {
            activate(existing)
        } else {
            let tab = AccountTab(panel: panel)
            tabs.append(tab)
            activate(tab)
        }
        isPresented = true
    }

    func activate(_ tab: AccountTab) {
        activeId = tab.id
        tab.lastActivated = Date()
        tab.ensureWebView()
        hibernateOverflow(keeping: tab.id)
        objectWillChange.send()
    }

    func close(_ tab: AccountTab) {
        let wasActive = tab.id == activeId
        tab.hibernate()
        tabs.removeAll { $0.id == tab.id }
        if wasActive {
            activeId = tabs.last?.id
            if let next = activeTab { next.ensureWebView() }
        }
        if tabs.isEmpty { isPresented = false }
        objectWillChange.send()
    }

    private func hibernateOverflow(keeping id: String) {
        var live = tabs.filter { $0.isLive }
        while live.count > Self.maxLive {
            let candidates = live.filter { $0.id != id && $0.id != activeId }
            let idle = candidates.filter { !$0.state.isLoading }
            guard let victim = (idle.isEmpty ? candidates : idle)
                .min(by: { $0.lastActivated < $1.lastActivated }) else { break }
            victim.hibernate()
            live = tabs.filter { $0.isLive }
        }
    }
}

struct AccountWebView: UIViewRepresentable {
    let tab: AccountTab

    func makeCoordinator() -> AccountCoordinator { tab.coordinator }

    // Kembalikan WKWebView milik tab apa adanya; SwiftUI melepasnya dari
    // hierarki saat tab lain aktif, tetapi model mempertahankannya hidup.
    // Pemanggil wajib memberi .id(tab.id) agar pindah tab membuat ulang
    // representable ini, bukan memakai ulang webview tab sebelumnya.
    func makeUIView(context: Context) -> WKWebView { tab.ensureWebView() }
    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class AccountCoordinator: WebCoordinator {
        private var popups: [WKWebView] = []
        // v0.5.5: panel akun hanya domain Muse/login resmi; domain lain
        // dibuka di Safari, bukan di sesi akun.
        private func trusted(_ url: URL?) -> Bool { isTrustedNavURL(url) }
        override func webView(_ webView: WKWebView,
                     decidePolicyFor navigationAction: WKNavigationAction,
                     decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            let url = navigationAction.request.url
            if navigationAction.shouldPerformDownload {
                decisionHandler(.download)
            } else if navigationAction.targetFrame?.isMainFrame == false {
                // Subframe (embed/iframe chat) tidak dilempar ke Safari.
                decisionHandler(.allow)
            } else if trusted(url) {
                if url?.scheme == "http", let u = url,
                   var c = URLComponents(url: u, resolvingAgainstBaseURL: false) {
                    c.scheme = "https"
                    decisionHandler(.cancel)
                    if let dest = c.url { webView.load(URLRequest(url: dest)) }
                } else {
                    decisionHandler(.allow)
                }
            } else if url?.scheme == "about" || url?.scheme == "blob" ||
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
        if state.isLoading {
            ProgressView(state.recoveryMessage ?? "Memuat… / Loading…")
        }
        if let loadError = state.loadError {
            VStack(spacing: 8) {
                Text("Gagal memuat / Failed to load").bold()
                Text(loadError).font(.footnote).multilineTextAlignment(.center)
            }.padding().background(.thinMaterial).cornerRadius(12).padding()
        }
    }
}

struct ContentView: View {
    @StateObject private var accountTabs = AccountTabsModel()
    @StateObject private var state = LoadState()

    var body: some View {
        ZStack {
            TeamWebView(accountTabs: accountTabs, state: state)
                .ignoresSafeArea()
            LoadOverlay(state: state)
            // Panel tab akun: overlay full-screen di dalam aplikasi,
            // bukan sheet/window baru. UI utama tetap hidup di bawahnya.
            if accountTabs.isPresented {
                AccountTabsView(model: accountTabs)
                    .ignoresSafeArea(edges: .bottom)
                    .zIndex(1)
            }
        }
    }
}

/// Panel akun bertab: strip tab di atas (Beranda untuk kembali ke UI
/// utama tanpa menutup tab + satu tab per akun yang pernah dibuka dalam
/// sesi ini), halaman akun aktif mengisi sisa layar.
struct AccountTabsView: View {
    @ObservedObject var model: AccountTabsModel

    var body: some View {
        VStack(spacing: 0) {
            tabStrip
            Divider()
            ZStack {
                if let tab = model.activeTab {
                    AccountWebView(tab: tab)
                        .id(tab.id)
                    LoadOverlay(state: tab.state)
                        .id("overlay-" + tab.id)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        // Latar menutup seluruh layar termasuk area status bar, strip
        // tab sendiri tetap di dalam safe area.
        .background(Color(.systemBackground).ignoresSafeArea())
    }

    private var tabStrip: some View {
        ScrollViewReader { proxy in
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                Button { model.isPresented = false } label: {
                    Label("Beranda", systemImage: "house")
                        .font(.subheadline.weight(.semibold))
                }
                .buttonStyle(.bordered)
                .fixedSize()
                .id("beranda")
                .accessibilityLabel("Kembali ke Beranda")
                ForEach(model.tabs) { tab in
                    AccountTabChip(tab: tab,
                                   isActive: tab.id == model.activeId,
                                   onSelect: { model.activate(tab) },
                                   onClose: { model.close(tab) })
                        .fixedSize()
                        .id(tab.id)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
        }
        // Geser strip ke tab aktif saat berpindah; Beranda di ujung kiri
        // tercapai dengan menggeser strip ke kiri (v0.7.5).
        .onAppear {
            if let id = model.activeId {
                withAnimation { proxy.scrollTo(id, anchor: .center) }
            }
        }
        .onChange(of: model.activeId) { id in
            if let id {
                withAnimation { proxy.scrollTo(id, anchor: .center) }
            }
        }
        }
    }
}

struct AccountTabChip: View {
    let tab: AccountTab
    let isActive: Bool
    let onSelect: () -> Void
    let onClose: () -> Void
    @ObservedObject private var state: LoadState

    init(tab: AccountTab, isActive: Bool,
         onSelect: @escaping () -> Void, onClose: @escaping () -> Void) {
        self.tab = tab
        self.isActive = isActive
        self.onSelect = onSelect
        self.onClose = onClose
        _state = ObservedObject(wrappedValue: tab.state)
    }

    var body: some View {
        HStack(spacing: 6) {
            Button(action: onSelect) {
                HStack(spacing: 6) {
                    if state.isLoading {
                        ProgressView().controlSize(.small)
                    }
                    Text(tab.label)
                        .font(.subheadline.weight(isActive ? .semibold : .regular))
                        .lineLimit(1)
                }
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(isActive ? .isSelected : [])
            Button(action: onClose) {
                Image(systemName: "xmark")
                    .font(.caption2.weight(.bold))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Tutup tab \(tab.label)")
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 7)
        .background(isActive ? Color.accentColor.opacity(0.18)
                             : Color(.secondarySystemBackground))
        .foregroundColor(isActive ? .accentColor : .primary)
        .cornerRadius(9)
        .overlay(RoundedRectangle(cornerRadius: 9)
            .stroke(isActive ? Color.accentColor : Color.clear, lineWidth: 1))
    }
}
