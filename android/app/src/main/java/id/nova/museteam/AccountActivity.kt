package id.nova.museteam
// Panel akun muse.ai per proses slot (:akun1..:akun50), cookie/storage
// terisolasi per accountId. Login manual oleh pengguna.
// v0.2.0: probe status baca-saja, deteksi kartu keputusan, antrean kirim
// terverifikasi (hanya item berstatus "antre" yang sudah dikonfirmasi Nova
// di UI), permission selektif per origin, popup login model tab, proxy
// per akun (ProxyController per proses), log unduhan nyata.
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceResponse
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import androidx.webkit.WebSettingsCompat
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.Executors
import java.io.File
import java.io.FileOutputStream
import android.util.Base64

open class AccountActivity : ComponentActivity() {
    private lateinit var accountId: String
    // Strip tab akun (di bawah header): chip per akun terdaftar, ketuk
    // berpindah panel akun lain di task yang sama. Beda visual dari
    // tabBar popup OAuth di bawahnya (tombol persegi, hanya bila >1 tab).
    private lateinit var accountStrip: LinearLayout
    private lateinit var accountStripScroll: HorizontalScrollView
    private var stripScrolledOnce = false
    private lateinit var tabBar: LinearLayout
    private lateinit var contentBox: FrameLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var errorBox: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var statusText: TextView
    private val handler = Handler(Looper.getMainLooper())

    private class Tab(val label: String, val webView: WebView, val button: Button)
    private val tabs = mutableListOf<Tab>()
    private var activeTab = 0
    private var mainLoaded = false
    private var sendingQueueId: String? = null
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingPermission: PermissionRequest? = null
    @Volatile private var destroyed = false
    private var tokenProbePending = false
    private var pendingProbeDone: (() -> Unit)? = null
    // Pemulihan renderer v0.6.0: layar putih saat chat umumnya berarti
    // proses renderer WebView dibunuh sistem (tekanan memori), bukan sesi
    // login hilang. Pulihkan otomatis terbatas tanpa clear cache/cookie.
    private val rendererRecoveryTimes = mutableListOf<Long>()
    private var rendererRecoveryPending = false
    private var mainWebView: WebView? = null
    // Koordinat sentuh terakhir (px layar) untuk tekan-lama: menu konteks
    // menyelesaikan elemen media asli di titik itu lewat JS.
    @Volatile private var lastTouchX = 0f
    @Volatile private var lastTouchY = 0f

    companion object {
        // setDataDirectorySuffix hanya boleh sekali per proses; proses slot
        // tetap hidup setelah panel ditutup, jadi pemanggilan kedua saat
        // akun dibuka lagi melempar IllegalStateException (crash pindah
        // akun v0.4.2). Ingat suffix yang sudah terpasang di proses ini.
        @Volatile private var suffixApplied: String? = null
        private const val MAX_TABS = 3 // utama + maks 2 popup login
    }


    // Domain login yang cookie-nya ikut ekspor sesi terenkripsi.
    private val sessionDomains = listOf(
        "muse.ai", "meta.com", "facebook.com", "google.com",
        "googleusercontent.com")

    // v0.5.4 keamanan panel: hanya domain Muse/login resmi yang boleh
    // dimuat di WebView akun dan memanggil bridge AndroidAccount.
    private fun isTrustedHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return sessionDomains.any { h == it || h.endsWith("." + it) }
    }

    // v0.6.7: domain NAVIGASI tepercaya lebih luas dari sessionDomains
    // (bridge/cookie tetap sempit). Alur login Muse bisa melewati
    // meta.ai, instagram.com (Accounts Center), googleapis.com, dan
    // gstatic.com; sebelumnya hop itu dilempar ke browser luar
    // sehingga akun baru (ke-13+) tampak tidak bisa dimasukkan.
    private val navDomains = listOf(
        "muse.ai", "meta.com", "meta.ai", "facebook.com", "fb.com",
        "instagram.com", "google.com", "googleusercontent.com",
        "googleapis.com", "gstatic.com")
    private fun isTrustedNavHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return navDomains.any { h == it || h.endsWith("." + it) }
    }
    @Volatile private var lastMainUrl: String? = null
    private fun currentPageTrusted(): Boolean = try {
        val u = lastMainUrl
        u != null && isTrustedHost(Uri.parse(u).host)
    } catch (_: Exception) { false }

    /** Ekspor/impor cookie sesi di proses slot akun ini (satu-satunya
     *  proses yang bisa melihat CookieManager akun ini). Dipanggil dari
     *  UI lewat ekspor terenkripsi kata sandi; plaintext hanya singgah
     *  di NativeStore lokal lalu dihapus setelah diambil/dipasang. */
    private fun handleSessionOp(op: String?, requestId: String?): Boolean {
        if (op.isNullOrBlank() || requestId.isNullOrBlank()) return false
        try {
            // WebView sementara memastikan CookieManager terinisialisasi
            // dengan data-directory suffix akun ini.
            val probeView = WebView(this)
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(probeView, true)
            if (op == "export") {
                val cookies = JSONArray()
                val seen = mutableSetOf<String>()
                for (domain in sessionDomains) {
                    val raw = cm.getCookie("https://$domain/") ?: continue
                    for (pair in raw.split(";")) {
                        val kv = pair.trim()
                        val eq = kv.indexOf('=')
                        if (eq <= 0) continue
                        val name = kv.substring(0, eq).trim()
                        val value = kv.substring(eq + 1).trim()
                        if (name.isBlank() || value.isBlank()) continue
                        if (!seen.add("$domain|$name")) continue
                        cookies.put(JSONObject().put("name", name)
                            .put("value", value).put("domain", domain)
                            .put("path", "/").put("secure", true))
                    }
                }
                NativeStore.putItem(this, "session-export",
                    "$requestId-$accountId", JSONObject()
                        .put("id", "$requestId-$accountId")
                        .put("requestId", requestId)
                        .put("accountId", accountId)
                        .put("cookies", cookies)
                        .put("ts", System.currentTimeMillis()))
            } else if (op == "import") {
                val item = NativeStore.getItem(this, "session-restore", accountId)
                if (item != null && item.optString("requestId") == requestId) {
                    val cookies = item.optJSONArray("cookies") ?: JSONArray()
                    for (i in 0 until cookies.length()) {
                        val c = cookies.optJSONObject(i) ?: continue
                        val domain = c.optString("domain").lowercase()
                            .removePrefix(".")
                        if (sessionDomains.none { domain == it || domain.endsWith(".$it") })
                            continue
                        val name = c.optString("name").trim()
                        val value = c.optString("value")
                        if (name.isBlank() || value.isBlank()) continue
                        val path = c.optString("path", "/").ifBlank { "/" }
                        // Umur panjang agar sesi bertahan; server tetap
                        // berhak menolak cookie kedaluwarsa/dicabut.
                        cm.setCookie("https://$domain/",
                            "$name=$value; Domain=.$domain; Path=$path; " +
                            "Secure; Max-Age=31536000")
                    }
                    cm.flush()
                    NativeStore.removeItem(this, "session-restore", accountId)
                }
            }
            destroyWebView(probeView)
        } catch (e: Exception) {
            CrashLog.record(this, "panel-$accountId", "sessionOp-$op", e)
        }
        Toast.makeText(this,
            if (op == "export") "Sesi $accountId terkumpul untuk ekspor terenkripsi"
            else "Sesi $accountId dipulihkan dari impor terenkripsi",
            Toast.LENGTH_SHORT).show()
        finish()
        return true
    }

    private fun flushCookies() {
        try { CookieManager.getInstance().flush() } catch (_: Exception) {}
    }

    private fun safeEvaluate(view: WebView, js: String,
                             cb: ValueCallback<String>? = null) {
        if (destroyed || tabs.none { it.webView === view }) return
        try { view.evaluateJavascript(js, cb) } catch (e: Exception) {
            CrashLog.record(this, "panel-$accountId", "evaluateJavascript", e)
        }
    }

    private fun destroyWebView(view: WebView) {
        try { view.stopLoading() } catch (_: Exception) {}
        try { (view.parent as? ViewGroup)?.removeView(view) } catch (_: Exception) {}
        try { view.removeAllViews() } catch (_: Exception) {}
        try { view.destroy() } catch (_: Exception) {}
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = fileChooserCallback; fileChooserCallback = null
        if (result.resultCode != RESULT_OK) { callback?.onReceiveValue(null); return@registerForActivityResult }
        val uris = mutableListOf<Uri>()
        result.data?.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(uris::add)
        }
        if (uris.isEmpty()) result.data?.data?.let(uris::add)
        callback?.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
    }

    private val runtimePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val req = pendingPermission; pendingPermission = null
        if (req == null) return@registerForActivityResult
        val needed = req.resources.mapNotNull { androidPermissionFor(it) }
        if (needed.all { grants[it] == true ||
                ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED })
            req.grant(req.resources)
        else req.deny()
    }

    private fun androidPermissionFor(resource: String): String? = when (resource) {
        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA
        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO
        else -> null
    }

    // ---------- konfigurasi WebView akun ----------
    @Suppress("DEPRECATION")
    private fun configure(view: WebView) {
        // v0.2.2 anti-layar-hitam: latar putih + matikan force/algorithmic
        // dark (tema gelap membuat muse.ai dirender hitam total di sebagian
        // perangkat), akselerasi hardware, zoom teks normal.
        view.setBackgroundColor(Color.WHITE)
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK))
            WebSettingsCompat.setForceDark(view.settings, WebSettingsCompat.FORCE_DARK_OFF)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING))
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(view.settings, false)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            safeBrowsingEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            mediaPlaybackRequiresUserGesture = false
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            textZoom = 100
            layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
            offscreenPreRaster = false // hemat RAM saat banyak akun
            userAgentString = userAgentString
                .replace("; wv)", ")")
                .replace("Version/4.0 ", "")
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        // v0.7.1: JANGAN registerForContextMenu global. Itu penyebab
        // tekan-lama teks chat selalu membuka menu "Unduh" dan seleksi
        // teks/copy tidak pernah muncul. Menu unduhan kini hanya untuk
        // gambar/tautan berkas; teks/edit dikembalikan ke seleksi
        // native WebView (handle + Salin/Tempel sistem).
        view.setOnLongClickListener {
            val hit = view.hitTestResult
            val extra = hit.extra ?: ""
            val media = hit.type == WebView.HitTestResult.IMAGE_TYPE ||
                hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ||
                (hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE &&
                    Regex("(?i)\\.(mp4|webm|mov|mkv|mp3|m4a|wav|ogg|png|jpe?g|webp|gif|pdf|zip|docx?|xlsx?|pptx?|txt|md|csv|json)(\\?|#|$)").containsMatchIn(extra))
            if (media) { showDownloadMenu(view); true } else false
        }
        view.setOnTouchListener { _, ev ->
            if (ev.action == android.view.MotionEvent.ACTION_DOWN ||
                ev.action == android.view.MotionEvent.ACTION_MOVE) {
                lastTouchX = ev.x; lastTouchY = ev.y
            }
            false // jangan ganggu scroll/klik halaman
        }
        view.addJavascriptInterface(AccountBridge(), "AndroidAccount")
        view.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            // v0.6.0: blob:/data: hanya hidup di konteks halaman, jadi
            // dibaca di halaman per potongan lalu disimpan native;
            // DownloadManager menolak skema itu ("Download failed").
            // http(s) diunduh native dengan cookie host tujuan + Referer
            // dan divalidasi magic bytes sebelum dinyatakan berhasil.
            val name = Downloader.nameFromDisposition(contentDisposition)
                ?: URLUtil.guessFileName(url, contentDisposition, mimeType)
            handleDownloadRequest(view, url, name, mimeType)
        }
    }


    private data class BlobDownload(val file: File, val out: FileOutputStream,
                                    val name: String, val mime: String?,
                                    val expected: Long, var received: Long = 0,
                                    var failed: String? = null)
    private val blobDownloads = java.util.Collections.synchronizedMap(mutableMapOf<String, BlobDownload>())

    private fun reportDownload(r: Downloader.Result) {
        if (r.ok) {
            NativeStore.logDownload(this, r.name, accountId, r.size)
            Toast.makeText(this,
                "Tersimpan di Download: ${r.name} / Saved to Downloads",
                Toast.LENGTH_LONG).show()
        } else {
            CrashLog.record(this, "panel-$accountId", "download",
                RuntimeException(r.detail))
            Toast.makeText(this, "Unduhan gagal: ${r.detail} / Download failed",
                Toast.LENGTH_LONG).show()
        }
    }

    /** Unduh blob/data lewat hook halaman: registry Blob (tahan revoke),
     *  fetch langsung, lalu fallback URL CDN native/canvas di JS.
     *  Berlaku semua tipe: gambar, video, audio/musik, dokumen, arsip. */
    private fun startBlobDownload(view: WebView, url: String, name: String,
                                  mimeType: String?) {
        Toast.makeText(this, "Mengunduh $name…", Toast.LENGTH_SHORT).show()
        val js = downloadHooksJs() +
            ";window.__mtDownloadUrl(" + JSONObject.quote(url) + "," +
            JSONObject.quote(name) + "," +
            JSONObject.quote(mimeType ?: "") + ");"
        safeEvaluate(view, js)
    }

    /** v0.7.0 unduhan fail-closed: bila Nova memilih rute VPN tetapi
     *  IP belum terbukti berubah, unduhan ditahan (bukan jatuh direct). */
    private fun downloadBlockedByRoute(): Boolean {
        val g = NativeStore.getSingleton(this, "route-gate") ?: return false
        return g.optString("desired") == "vpn" && g.optString("state") != "verified"
    }

    private fun handleDownloadRequest(view: WebView, url: String,
                                      rawName: String, mime: String?) {
        if (downloadBlockedByRoute()) {
            Toast.makeText(this,
                "Unduhan ditahan: rute VPN belum terbukti (IP belum berubah). " +
                    "Periksa menu VPN & Proxy. / Download held: VPN route not proven.",
                Toast.LENGTH_LONG).show()
            return
        }
        val name = Downloader.sanitizeName(rawName.ifBlank {
            URLUtil.guessFileName(url, null, mime) }, mime)
        when {
            url.startsWith("blob:") || url.startsWith("data:") ->
                startBlobDownload(view, url, name, mime)
            url.startsWith("https://") || url.startsWith("http://") ->
                downloadNative(view, url, name, mime)
            else -> Toast.makeText(this,
                "Unduhan gagal: skema tautan tidak didukung / Download failed",
                Toast.LENGTH_LONG).show()
        }
    }

    /** Unduh http(s) native: tanpa CORS, cookie host tujuan + Referer
     *  halaman chat. Jalur utama URL CDN dan fallback blob gagal. */
    private fun downloadNative(view: WebView?, url: String, name: String,
                               mime: String?) {
        Toast.makeText(this, "Mengunduh $name…", Toast.LENGTH_SHORT).show()
        val ua = view?.settings?.userAgentString
        val referer = view?.url ?: lastMainUrl
        Thread {
            val r = Downloader.downloadHttp(this, url, ua, name, mime, referer)
            runOnUiThread { reportDownload(r) }
        }.start()
    }

    /** Coba beberapa URL kandidat (resource timing/DOM) berurutan sampai
     *  satu berkas valid tersimpan; validasi magic bytes menolak kandidat
     *  salah tipe/halaman error sehingga fallback aman untuk semua tipe. */
    private fun downloadNativeCandidates(view: WebView?, urls: List<String>,
                                         name: String, mime: String?) {
        val clean = urls.filter {
            it.startsWith("https://") || it.startsWith("http://") }.distinct()
        if (clean.isEmpty()) {
            reportDownload(Downloader.Result(false, name, 0,
                "sumber berkas tidak ditemukan di halaman — tekan lama " +
                    "gambar/video/dokumennya lalu pilih Simpan ke Download"))
            return
        }
        Toast.makeText(this, "Mengunduh $name…", Toast.LENGTH_SHORT).show()
        val ua = view?.settings?.userAgentString
        val referer = view?.url ?: lastMainUrl
        Thread {
            var last: Downloader.Result? = null
            for (u in clean.take(6)) {
                val r = Downloader.downloadHttp(this, u, ua, name, mime, referer)
                last = r
                if (r.ok) break
            }
            val result = last ?: Downloader.Result(false, name, 0, "tidak ada kandidat")
            runOnUiThread {
                if (result.ok) reportDownload(result)
                else reportDownload(Downloader.Result(false, name, 0,
                    result.detail + " — tekan lama berkasnya lalu pilih " +
                        "Simpan ke Download"))
            }
        }.start()
    }

    /** Hook unduhan halaman tepercaya (semua tipe berkas):
     *  1) Registry URL.createObjectURL -> Blob, jadi blob yang langsung
     *     di-revoke muse.ai sesudah klik programatis tetap terbaca
     *     (penyebab "Failed to fetch" pada PNG avatar Nox v0.6.3).
     *  2) Override HTMLAnchorElement.click untuk anchor download/blob
     *     yang tidak terpasang di DOM (kliknya tidak sampai document).
     *  3) Interceptor klik anchor download/blob/data/berkas di DOM.
     *  4) Fallback berurutan: fetch blob/data -> URL media DOM +
     *     resource timing ke unduh native ber-cookie (tanpa CORS) ->
     *     canvas untuk gambar yang sudah termuat. */
    private fun downloadHooksJs(): String = """
(function(){
if(window.__mtDownloadHook)return;window.__mtDownloadHook=1;
var blobs=new Map();
try{
  var origCreate=URL.createObjectURL.bind(URL);
  URL.createObjectURL=function(o){
    var u=origCreate(o);
    try{
      if(o&&typeof o==='object'&&typeof o.size==='number'){
        blobs.set(u,o);
        var total=0;blobs.forEach(function(b){total+=b.size||0;});while(blobs.size>24||total>268435456){var k=blobs.keys().next().value;if(k===u)break;total-=blobs.get(k).size||0;blobs.delete(k);}
      }
    }catch(_){}
    return u;
  };
  var origRevoke=URL.revokeObjectURL.bind(URL);
  URL.revokeObjectURL=function(u){
    /* Sengaja tidak menghapus registry: unduhan kita membaca Blob-nya
       langsung, revoke halaman tidak lagi menggagalkan fetch. */
    return origRevoke(u);
  };
}catch(_){}
function extOf(name,mime){
  var m=/\.([a-z0-9]{2,5})($|\?|#)/i.exec(name||'');
  if(m)return m[1].toLowerCase();
  var map={'image/png':'png','image/jpeg':'jpg','image/webp':'webp','image/gif':'gif','video/mp4':'mp4','video/webm':'webm','video/quicktime':'mov','audio/mpeg':'mp3','audio/mp4':'m4a','audio/wav':'wav','audio/ogg':'ogg','audio/flac':'flac','application/pdf':'pdf','application/zip':'zip','application/json':'json','text/plain':'txt','text/csv':'csv','text/markdown':'md'};
  return map[(mime||'').split(';')[0].toLowerCase()]||'';
}
function family(ext,mime){
  mime=(mime||'').split(';')[0].toLowerCase();
  if(mime.indexOf('image/')===0||/^(png|jpe?g|webp|gif|bmp|svg|avif|heic|heif)$/.test(ext))return'image';
  if(mime.indexOf('video/')===0||/^(mp4|webm|mov|mkv|avi|m4v)$/.test(ext))return'video';
  if(mime.indexOf('audio/')===0||/^(mp3|m4a|wav|ogg|flac|aac|opus)$/.test(ext))return'audio';
  if(mime==='application/pdf'||ext==='pdf')return'pdf';
  if(/^(zip|rar|7z|tar|gz|epub)$/.test(ext))return'archive';
  if(/^(docx?|xlsx?|pptx?|odt|ods|odp)$/.test(ext))return'doc';
  return'file';
}
function sendChunk(id,part){
  /* v0.7.5: potongan bridge maks 96 KB + ack sinkron (backpressure).
     Reader lama bisa menyerahkan chunk sangat besar; mengubahnya jadi
     string biner+base64 utuh membuat renderer/bridge kehabisan memori
     pada video >50 MB dan unduhan mati tanpa batas eksplisit. */
  for(var off=0;off<part.length;off+=98304){
    var sub=part.subarray(off,off+98304),bin='';
    for(var j=0;j<sub.length;j+=32768)
      bin+=String.fromCharCode.apply(null,sub.subarray(j,j+32768));
    if(AndroidAccount.downloadChunk(id,btoa(bin))===false)
      throw new Error('potongan unduhan ditolak penyimpanan');
  }
}
async function streamBlob(blob,name,mime,srcUrl){
  var id='dl-'+Date.now()+'-'+Math.floor(Math.random()*1e9);
  try{
    if(AndroidAccount.downloadBegin(id,name||'unduhan',
        mime||blob.type||'',blob.size||0)===false)
      throw new Error('ruang penyimpanan tidak cukup untuk berkas ini');
    /* Slice 192 KB: tidak pernah memuat blob utuh (arrayBuffer) dan
       tidak bergantung ukuran chunk reader yang tak terkendali. */
    for(var i=0,n=0;i<blob.size;i+=196608,n++){
      var part=new Uint8Array(
        await blob.slice(i,i+196608).arrayBuffer());
      sendChunk(id,part);
      if(n%16===15)await new Promise(function(r){setTimeout(r,0);});
    }
    AndroidAccount.downloadFinish(id,true,'');
    return true;
  }catch(e){
    try{AndroidAccount.downloadFinish(id,false,
      String(e&&e.message||e));}catch(_){}
    return false;
  }finally{
    if(srcUrl)blobs.delete(srcUrl);
  }
}
function domCandidates(fam){
  var out=[];
  try{
    var els=[].slice.call(document.querySelectorAll(
      fam==='image'?'img':fam==='video'?'video':fam==='audio'?'audio,video':'img,video,audio'));
    els.map(function(el){
      var r=el.getBoundingClientRect();
      return{el:el,area:Math.max(0,r.width)*Math.max(0,r.height),
        visible:r.bottom>0&&r.top<innerHeight&&r.width>40&&r.height>40};
    }).filter(function(x){return x.visible;})
      .sort(function(a,b){return b.area-a.area;})
      .forEach(function(x){
        var el=x.el;
        var src=el.currentSrc||el.src||'';
        if(src)out.push(src);
        var ss=el.srcset||'';
        if(ss){
          var parts=ss.split(',').map(function(p){return p.trim().split(/\s+/)[0];})
            .filter(Boolean);
          if(parts.length)out.push(parts[parts.length-1]);
        }
        if(el.querySelectorAll)
          [].forEach.call(el.querySelectorAll('source[src]'),function(s){
            if(s.src)out.push(s.src);});
      });
  }catch(_){}
  return out;
}
function resourceCandidates(ext,fam){
  var out=[];
  try{
    var entries=performance.getEntriesByType('resource').slice().reverse();
    for(var i=0;i<entries.length&&out.length<8;i++){
      var e=entries[i],u=e.name||'';
      if(!/^https?:/.test(u))continue;
      if(/\.(js|css|woff2?|ttf|ico)(\?|#|$)/i.test(u))continue;
      var uext=extOf(u,'');
      var init=e.initiatorType||'';
      if(ext&&uext===ext){out.push(u);continue;}
      if((fam==='image'&&init==='img')||(fam==='video'&&init==='video')||
         (fam==='audio'&&(init==='audio'||init==='video'))){out.push(u);continue;}
      /* URL CDN bertanda tangan sering tanpa ekstensi: fetch/xhr
         terbaru yang bukan aset aplikasi adalah kandidat berkas. */
      if((init==='fetch'||init==='xmlhttprequest')&&
         u.indexOf(location.origin+'/api/')!==0&&
         !/\/(api|auth|session|telemetry|analytics)\//i.test(u))
        out.push(u);
    }
  }catch(_){}
  return out;
}
async function canvasFallback(name){
  try{
    var imgs=[].slice.call(document.querySelectorAll('img'))
      .filter(function(im){
        var r=im.getBoundingClientRect();
        return im.naturalWidth>40&&r.bottom>0&&r.top<innerHeight;})
      .sort(function(a,b){
        return b.naturalWidth*b.naturalHeight-a.naturalWidth*a.naturalHeight;});
    if(!imgs.length)return false;
    var im=imgs[0];
    var c=document.createElement('canvas');
    c.width=im.naturalWidth;c.height=im.naturalHeight;
    c.getContext('2d').drawImage(im,0,0);
    var blob=await new Promise(function(res){
      try{c.toBlob(res,'image/png');}catch(_){res(null);}});
    if(!blob)return false;
    var nm=/\.png$/i.test(name||'')?name:
      ((name||'gambar').replace(/\.[a-z0-9]+$/i,'')+'.png');
    return await streamBlob(blob,nm,'image/png');
  }catch(_){return false;}
}
window.__mtDownloadUrl=async function(url,name,mime){
  name=name||'';mime=mime||'';
  try{
    if(url.indexOf('blob:')===0&&blobs.has(url)){
      await streamBlob(blobs.get(url),name,mime,url);return;
    }
    if(url.indexOf('blob:')===0||url.indexOf('data:')===0){
      try{
        var r=await fetch(url,{credentials:'include'});
        if(!r.ok)throw new Error('HTTP '+r.status);
        await streamBlob(await r.blob(),name,
          mime||r.headers.get('content-type')||'');
        return;
      }catch(fetchErr){
        var ext=extOf(name,mime),fam=family(ext,mime);
        var cand=domCandidates(fam).concat(resourceCandidates(ext,fam))
          .filter(function(u,i,a){return /^https?:/.test(u)&&a.indexOf(u)===i;});
        if(cand.length){
          AndroidAccount.requestNativeDownloadList(
            JSON.stringify(cand.slice(0,6)),name,mime);
          return;
        }
        if(fam==='image'&&await canvasFallback(name))return;
        AndroidAccount.downloadFinish('dl-gagal',false,
          'blob sudah dicabut halaman dan sumber asli tidak ditemukan '+
          '('+String(fetchErr&&fetchErr.message||fetchErr)+')');
        return;
      }
    }
    if(/^https?:/.test(url)){
      AndroidAccount.requestNativeDownload(url,name,mime);return;
    }
  }catch(e){
    try{AndroidAccount.downloadFinish('dl-gagal',false,
      String(e&&e.message||e));}catch(_){}
  }
};
window.__mtDownloadAtPoint=function(x,y){
  try{
    var el=document.elementFromPoint(x,y);
    for(var n=el;n;n=n.parentElement){
      if(n.tagName==='IMG'||n.tagName==='VIDEO'||n.tagName==='AUDIO'){
        var src=n.currentSrc||n.src||'';
        if(src){window.__mtDownloadUrl(src,'',n.tagName==='IMG'?'image/*':
          n.tagName==='VIDEO'?'video/*':'audio/*');return true;}
      }
      if(n.tagName==='A'&&n.href){
        window.__mtDownloadUrl(n.href,n.getAttribute('download')||'',
          n.type||'');return true;
      }
      var media=n.querySelector?n.querySelector('img,video,audio'):null;
      if(media&&(media.currentSrc||media.src)){
        window.__mtDownloadUrl(media.currentSrc||media.src,'','');
        return true;
      }
    }
  }catch(_){}
  return false;
};
var fileRe=/\.(mp4|webm|mov|mkv|avi|m4v|mp3|m4a|wav|ogg|flac|aac|opus|png|jpe?g|webp|gif|bmp|svg|avif|heic|heif|pdf|zip|rar|7z|tar|gz|epub|docx?|xlsx?|pptx?|odt|ods|odp|txt|md|csv|json|xml|html?)(\?|#|$)/i;
function isDownloadAnchor(a){
  if(!a||!a.href)return false;
  var u=a.href;
  return a.hasAttribute('download')||u.indexOf('blob:')===0||
    u.indexOf('data:')===0||fileRe.test(u);
}
try{
  var origClick=HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click=function(){
    if(isDownloadAnchor(this)){
      window.__mtDownloadUrl(this.href,
        this.getAttribute('download')||'',this.type||'');
      return;
    }
    return origClick.apply(this,arguments);
  };
}catch(_){}
document.addEventListener('click',function(e){
  try{
    var a=e.target&&e.target.closest?e.target.closest('a[href]'):null;
    if(!isDownloadAnchor(a))return;
    e.preventDefault();e.stopPropagation();
    window.__mtDownloadUrl(a.href,a.getAttribute('download')||'',a.type||'');
  }catch(_){}
},true);
})();
"""

    private fun installDownloadInterceptor(view: WebView) {
        safeEvaluate(view, downloadHooksJs())
    }

    /** v0.7.1 seleksi teks percakapan agen: sebagian UI chat memasang
     *  user-select:none/touch-callout none. Paksa teks isi bisa
     *  diseleksi; tombol/kontrol tetap tidak ikut terseleksi. */
    /** v0.7.2 seleksi teks + popup reaksi muse.ai disembunyikan
     *  selama seleksi aktif agar tidak menutupi teks yang mau disalin;
     *  popup kembali saat seleksi dilepas. Chat tidak diubah. */
    private fun installSelectionCss(view: WebView) {
        safeEvaluate(view, """(function(){if(window.__mtSelWatch)return;window.__mtSelWatch=1;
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
""")
    }

    /** Menu unduhan tekan-lama HANYA media/tautan berkas (v0.7.1).
     *  Teks chat tidak masuk sini: seleksi native WebView yang jalan. */
    private fun showDownloadMenu(wv: WebView) {
        val extra = wv.hitTestResult.extra
        val items = mutableListOf("Simpan ke Download / Save to Downloads")
        if (!extra.isNullOrBlank() &&
            (extra.startsWith("https://") || extra.startsWith("http://")))
            items.add("Simpan tautan langsung (native)")
        android.app.AlertDialog.Builder(this)
            .setTitle("Unduh / Download")
            .setItems(items.toTypedArray()) { _, which ->
                if (which == 1 && !extra.isNullOrBlank()) {
                    handleDownloadRequest(wv, extra, "", null)
                } else {
                    val density = resources.displayMetrics.density
                    val x = (lastTouchX / density).toInt()
                    val y = (lastTouchY / density).toInt()
                    val js = downloadHooksJs() +
                        ";window.__mtDownloadAtPoint($x,$y)||" +
                        (if (!extra.isNullOrBlank())
                            "window.__mtDownloadUrl(" + JSONObject.quote(extra) +
                                ",'','')"
                         else "false") + ";"
                    safeEvaluate(wv, js)
                }
            }.show()
    }

    /** Tombol header ⬇: unduh media di titik sentuh terakhir, pengganti
     *  tekan-lama video yang kini tidak lagi menimpa seleksi teks. */
    private fun downloadAtLastTouch() {
        val wv = tabs.getOrNull(activeTab)?.webView ?: return
        val density = resources.displayMetrics.density
        val x = (lastTouchX / density).toInt()
        val y = (lastTouchY / density).toInt()
        safeEvaluate(wv, downloadHooksJs() +
            ";if(!window.__mtDownloadAtPoint($x,$y))" +
            "AndroidAccount.downloadFinish('dl-gagal',false," +
            "'sentuh gambar/video yang mau diunduh dulu, lalu tekan tombol unduh');")
    }

    private fun webViewClient(isMain: Boolean): WebViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?,
                                              request: WebResourceRequest?): Boolean {
            val uri = request?.url ?: return false
            // Subframe (embed/iframe chat) tidak pernah dilempar keluar.
            if (request?.isForMainFrame != true) return false
            if (uri.scheme == "about" || uri.scheme == "blob" ||
                uri.scheme == "data") return false
            if ((uri.scheme == "https" || uri.scheme == "http") &&
                isTrustedNavHost(uri.host)) {
                // Tetap internal di panel akun; http dinaikkan ke https.
                if (uri.scheme == "http") {
                    view?.loadUrl(uri.buildUpon().scheme("https").build().toString())
                    return true
                }
                return false
            }
            return try { startActivity(Intent(Intent.ACTION_VIEW, uri)); true }
            catch (e: Exception) { true }
        }
        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            if (isMain) { if (!url.isNullOrBlank()) lastMainUrl = url
                progressBar.visibility = View.VISIBLE; errorBox.visibility = View.GONE
                statusText.text = "Memuat muse.ai…" }
        }
        override fun doUpdateVisitedHistory(view: WebView?, url: String?,
                                            isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            if (isMain && !url.isNullOrBlank()) lastMainUrl = url
        }
        override fun onPageFinished(view: WebView?, url: String?) {
            if (isMain) { lastMainUrl = url; progressBar.visibility = View.GONE; statusText.text = "muse.ai" }
            flushCookies()
            if (view != null && isTrustedHost(try { Uri.parse(url ?: "").host } catch (_: Exception) { null })) {
                installDownloadInterceptor(view); installSelectionCss(view)
            }
            if (isMain && view != null && (url?.contains("muse.ai") == true)) {
                mainLoaded = true
                // SPA butuh waktu render; probe + proses antrean sesudahnya.
                handler.postDelayed({
                    if (tokenProbePending) probe(view, deep = true) { finishTokenProbe() }
                    else probe(view)
                    processQueue(); processDecision() }, 2500)
            }
            refreshTabLabels()
        }
        override fun onReceivedError(view: WebView?, request: WebResourceRequest?,
                                     error: WebResourceError?) {
            if (isMain && request?.isForMainFrame == true) {
                showError("Gagal memuat muse.ai. Periksa koneksi/VPN lalu coba lagi." +
                    (error?.description?.let { "\n($it)" } ?: ""))
            }
        }
        override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?,
                                         response: WebResourceResponse?) {
            if (isMain && request?.isForMainFrame == true && (response?.statusCode ?: 0) >= 500)
                showError("Server muse.ai bermasalah (HTTP ${response?.statusCode}). Coba muat ulang.")
        }
        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            // Renderer mati (sering tekanan memori saat banyak akun):
            // WebView ini tidak bisa dipakai lagi dan harus dibuang.
            // v0.6.0 memulihkan panel utama otomatis ke URL terakhir,
            // tanpa menghapus cache apalagi cookie/sesi login. Batas
            // 3x/2 menit mencegah loop; sesudah itu overlay manual tampil.
            val restoreUrl = safeRestoreUrl(view?.url ?: lastMainUrl)
            CrashLog.record(this@AccountActivity, "panel-$accountId",
                "renderProcessGone didCrash=${detail?.didCrash()} " +
                    "main=${view === tabs.firstOrNull()?.webView} " +
                    "url=${redactedUrl(restoreUrl)}",
                RuntimeException("render process gone"))
            if (view != null) {
                val idx = tabs.indexOfFirst { it.webView === view }
                if (idx > 0 && view !== mainWebView) {
                    closeTab(idx)
                    Toast.makeText(this@AccountActivity,
                        "Tab login dipulihkan; sesi akun utama tetap tersimpan.",
                        Toast.LENGTH_SHORT).show()
                } else if (idx >= 0 && view === mainWebView) {
                    val tab = tabs.removeAt(idx)
                    mainWebView = null
                    tabBar.removeView(tab.button)
                    destroyWebView(tab.webView)
                    mainLoaded = false
                    flushCookies()
                    requeueSending("proses tampilan berhenti di tengah kirim")
                    scheduleRendererRecovery(restoreUrl)
                }
            }
            return true
        }
    }

    private fun safeRestoreUrl(raw: String?): String {
        val uri = try { Uri.parse(raw ?: "") } catch (_: Exception) { null }
        return if (uri?.scheme == "https" && isTrustedHost(uri.host)) raw!!
            else "https://muse.ai"
    }
    private fun redactedUrl(raw: String): String = try {
        val u = Uri.parse(raw); "${u.scheme}://${u.host}${u.path ?: "/"}"
    } catch (_: Exception) { "https://muse.ai/" }

    private fun scheduleRendererRecovery(restoreUrl: String) {
        if (destroyed || rendererRecoveryPending) return
        val now = System.currentTimeMillis()
        rendererRecoveryTimes.removeAll { now - it > 120_000 }
        if (rendererRecoveryTimes.size >= 3) {
            showError("Panel akun berhenti berulang kali, kemungkinan memori perangkat penuh. " +
                "Sesi login tidak dihapus. Tutup panel akun lain lalu tekan Muat ulang. " +
                "Bersihkan cache hanya bila muat ulang biasa tetap gagal; pilihan itu tidak menghapus cookie login.")
            return
        }
        rendererRecoveryTimes.add(now)
        rendererRecoveryPending = true
        val attempt = rendererRecoveryTimes.size
        val delay = when (attempt) { 1 -> 800L; 2 -> 2000L; else -> 5000L }
        runOnUiThread {
            errorBox.visibility = View.GONE
            progressBar.visibility = View.VISIBLE
            statusText.text = "Memulihkan panel akun… ($attempt/3)"
        }
        CrashLog.record(this, "panel-$accountId",
            "rendererRecovery attempt=$attempt delayMs=$delay url=${redactedUrl(restoreUrl)}",
            RuntimeException("renderer recovery scheduled"))
        handler.postDelayed({
            rendererRecoveryPending = false
            if (!destroyed && mainWebView == null) {
                recreateMainIfNeeded(restoreUrl)
            }
        }, delay)
    }

    private fun showError(message: String) {
        runOnUiThread {
            progressBar.visibility = View.GONE
            errorText.text = message
            errorBox.visibility = View.VISIBLE
            statusText.text = "Tidak termuat"
        }
    }

    private fun chromeClient(): WebChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            if (view === tabs.firstOrNull()?.webView) {
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }
        }
        override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<Uri>>?,
                                       params: FileChooserParams?): Boolean {
            fileChooserCallback?.onReceiveValue(null)
            fileChooserCallback = callback
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*" // .conf/.ovpn sering tanpa MIME; isi divalidasi UI
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE,
                    params?.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
            }
            return try { fileChooserLauncher.launch(intent); true }
            catch (e: Exception) {
                fileChooserCallback = null; callback?.onReceiveValue(null)
                Toast.makeText(this@AccountActivity,
                    "Pemilih berkas tidak tersedia / File picker unavailable",
                    Toast.LENGTH_LONG).show()
                false
            }
        }

        // Permission selektif per origin: hanya muse.ai/meta/google.
        override fun onPermissionRequest(request: PermissionRequest?) {
            if (request == null) return
            if (!OriginPolicy.allowed(request.origin?.toString())) { request.deny(); return }
            val missing = request.resources.mapNotNull { androidPermissionFor(it) }
                .filter { ContextCompat.checkSelfPermission(this@AccountActivity, it) !=
                    PackageManager.PERMISSION_GRANTED }
            if (missing.isEmpty()) request.grant(request.resources)
            else {
                pendingPermission?.deny()
                pendingPermission = request
                runtimePermissionLauncher.launch(missing.toTypedArray())
            }
        }

        override fun onGeolocationPermissionsShowPrompt(
            origin: String?, callback: GeolocationPermissions.Callback?) {
            callback?.invoke(origin, OriginPolicy.allowed(origin), false)
        }

        // Popup login/OAuth menjadi tab dalam jendela akun yang sama.
        override fun onCreateWindow(view: WebView?, isDialog: Boolean,
                                    isUserGesture: Boolean, resultMsg: Message?): Boolean {
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            // Batasi WebView hidup per akun: tutup popup tertua dulu.
            while (tabs.size >= MAX_TABS) closeTab(1)
            val popup = WebView(this@AccountActivity)
            configure(popup)
            popup.webViewClient = webViewClient(isMain = false)
            popup.webChromeClient = chromeClient()
            addTab("Login…", popup, select = true)
            transport.webView = popup
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView?) {
            val idx = tabs.indexOfFirst { it.webView === window }
            if (idx > 0) closeTab(idx)
        }
    }

    // ---------- tab ----------
    private fun addTab(label: String, webView: WebView, select: Boolean,
                       insertAt: Int = -1) {
        val button = Button(this).apply {
            text = label
            setOnClickListener {
                val idx = tabs.indexOfFirst { it.webView === webView }
                if (idx >= 0) selectTab(idx)
            }
            setOnLongClickListener {
                val idx = tabs.indexOfFirst { it.webView === webView }
                if (idx > 0) closeTab(idx)
                true
            }
        }
        val at = if (insertAt in 0..tabs.size) insertAt else tabs.size
        tabs.add(at, Tab(label, webView, button))
        tabBar.addView(button, at)
        contentBox.addView(webView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (select) selectTab(at) else refreshTabLabels()
    }

    private fun selectTab(idx: Int) {
        activeTab = idx
        tabs.forEachIndexed { i, tab ->
            tab.webView.visibility = if (i == idx) View.VISIBLE else View.GONE
        }
        refreshTabLabels()
    }

    private fun closeTab(idx: Int) {
        if (idx <= 0 || idx >= tabs.size) return
        val tab = tabs.removeAt(idx)
        tabBar.removeView(tab.button)
        contentBox.removeView(tab.webView)
        destroyWebView(tab.webView)
        flushCookies()
        selectTab(0)
        // Popup login selesai ditutup: probe ulang status akun.
        handler.postDelayed({ tabs.firstOrNull()?.let { probe(it.webView) } }, 1200)
    }

    private fun refreshTabLabels() {
        (tabBar.parent as? View)?.visibility = if (tabs.size > 1) View.VISIBLE else View.GONE
        tabs.forEachIndexed { i, tab ->
            val host = try { Uri.parse(tab.webView.url ?: "").host } catch (e: Exception) { null }
            val name = if (i == 0) "Muse" else (host ?: tab.label)
            tab.button.text = (if (i == activeTab) "● " else "") + name +
                if (i > 0) "  (tahan: tutup)" else ""
        }
    }

    // ---------- strip tab akun ----------
    // Pengalaman pengguna: tab di dalam aplikasi Muse Team. Secara
    // teknis tiap akun tetap activity di proses slotnya sendiri demi
    // isolasi sesi WebView (suffix hanya sekali per proses); perpindahan
    // memakai REORDER_TO_FRONT di task yang sama sehingga panel lain
    // tidak dihancurkan dan tidak muncul window/task baru.
    private data class AccountTabInfo(val id: String, val name: String,
                                      val sleep: Boolean)

    private fun loadAccountTabs(): List<AccountTabInfo> {
        val synced = NativeStore.getSingleton(this, "account-tabs")
            ?.optJSONArray("accounts")
        val list = mutableListOf<AccountTabInfo>()
        if (synced != null) {
            for (i in 0 until synced.length()) {
                val item = synced.optJSONObject(i) ?: continue
                val id = SlotPool.canonical(item.optString("id"))
                if (list.any { it.id == id }) continue
                list.add(AccountTabInfo(id,
                    item.optString("name").trim().ifBlank { id },
                    item.optBoolean("sleep", false)))
            }
        }
        if (list.isEmpty()) {
            // UI belum pernah menyinkronkan (data lama): turunkan dari
            // penugasan slot + probe yang sudah ada; nama = id.
            val ids = (SlotPool.assigned(this).keys +
                NativeStore.listItems(this, "probes")
                    .map { it.optString("accountId") })
                .filter { it.isNotBlank() }.distinct()
            ids.forEach { list.add(AccountTabInfo(it, it, false)) }
        }
        if (list.none { it.id == accountId })
            list.add(AccountTabInfo(accountId, accountId, false))
        // Batas tampilan masuk akal; akun saat ini selalu ikut tampil.
        if (list.size <= 60) return list
        val head = list.take(60)
        return if (head.any { it.id == accountId }) head
            else list.take(59) + list.first { it.id == accountId }
    }

    private fun refreshAccountStrip() {
        if (!::accountStrip.isInitialized) return
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val keepScrollX = accountStripScroll.scrollX
        accountStrip.removeAllViews()
        // Chip Beranda di ujung kiri strip: geser kiri untuk kembali ke
        // menu Beranda, geser kanan memilih tab agen lain (v0.7.5).
        accountStrip.addView(TextView(this).apply {
            text = "⌂ Beranda"; textSize = 13f; maxLines = 1
            gravity = Gravity.CENTER
            setPadding(px(12), px(6), px(12), px(6))
            setTextColor(Color.rgb(13, 148, 136))
            background = GradientDrawable().apply {
                cornerRadius = px(16).toFloat()
                setColor(Color.rgb(204, 251, 241))
            }
            contentDescription = "Tab Beranda Muse Team"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = px(6)
            }
            setOnClickListener { goHome() }
        })
        accountStrip.addView(TextView(this).apply {
            text = "Akun:"; textSize = 11f
            setTextColor(Color.rgb(107, 114, 128))
            setPadding(px(2), 0, px(6), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        var activeChip: View? = null
        for (info in loadAccountTabs()) {
            val active = info.id == accountId
            val chip = TextView(this).apply {
                text = info.name
                textSize = 13f
                maxLines = 1
                maxWidth = px(180)
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPadding(px(12), px(6), px(12), px(6))
                typeface = if (active) Typeface.DEFAULT_BOLD
                    else Typeface.DEFAULT
                setTextColor(if (active) Color.WHITE
                    else Color.rgb(55, 65, 81))
                background = GradientDrawable().apply {
                    cornerRadius = px(16).toFloat()
                    setColor(when {
                        active -> Color.rgb(13, 148, 136)
                        info.sleep -> Color.rgb(243, 244, 246)
                        else -> Color.rgb(229, 231, 235)
                    })
                }
                alpha = if (!active && info.sleep) 0.55f else 1f
                contentDescription = "Tab akun ${info.name}" +
                    (if (active) " (aktif)" else "") +
                    (if (info.sleep) " (tidur)" else "")
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = px(6)
                }
                setOnClickListener { switchToAccount(info.id) }
            }
            if (active) activeChip = chip
            accountStrip.addView(chip)
        }
        // Gulir chip aktif ke tampilan hanya pada refresh pertama;
        // sesudah itu posisi geser pengguna dipertahankan (v0.7.5).
        val chip = activeChip
        accountStripScroll.post {
            if (!stripScrolledOnce && chip != null) {
                stripScrolledOnce = true
                accountStripScroll.smoothScrollTo(
                    (chip.left - px(48)).coerceAtLeast(0), 0)
            } else {
                accountStripScroll.scrollTo(keepScrollX, 0)
            }
        }
    }

    private fun switchToAccount(targetId: String) {
        if (targetId == accountId || destroyed) return
        flushCookies()
        val slot = SlotPool.acquire(this, targetId)
        if (slot == null) {
            Toast.makeText(this,
                "50 slot akun aktif penuh — tidurkan akun lain dulu",
                Toast.LENGTH_LONG).show()
            return
        }
        // Intent sama seperti jalur buka panel dari MainActivity
        // (accountId + slot), ditambah REORDER_TO_FRONT: panel tujuan
        // yang sudah terbuka dibawa ke depan di task yang sama, panel
        // ini tetap hidup di bawahnya seperti tab yang tidak aktif.
        startActivity(Intent(this, SlotPool.activityClass(slot))
            .putExtra("accountId", targetId).putExtra("slot", slot)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private fun goHome() {
        // Beranda dibawa ke depan di task yang sama; panel akun tetap
        // hidup di stack (tab tidak aktif), bukan ditutup/dihancurkan.
        // Panel probe/sesi tetap menutup dirinya sendiri via finish().
        flushCookies()
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    // ---------- probe + keputusan (baca saja) ----------
    private fun finishTokenProbe() {
        if (!tokenProbePending || destroyed) return
        tokenProbePending = false
        flushCookies()
        handler.postDelayed({ if (!destroyed) finish() }, 700)
    }

    private fun armTokenProbeTimeout() {
        // Panel gagal muat/renderer mati: jangan tahan antrean probe
        // berurutan di MainActivity; tutup panel sesudah batas aman.
        handler.postDelayed({ finishTokenProbe() }, 28000)
    }

    private fun probe(view: WebView, deep: Boolean = false,
                      onDone: (() -> Unit)? = null) {
        // Hasil datang asinkron via AndroidAccount.onProbeResult karena
        // probe deep membuka dialog Usage dan menunggu render-nya.
        var finished = false
        val finishOnce = {
            if (!finished) { finished = true; pendingProbeDone = null; onDone?.invoke() }
        }
        pendingProbeDone = finishOnce
        handler.postDelayed({ finishOnce() }, if (deep) 20000 else 8000)
        safeEvaluate(view, PageScripts.probeJs(deep))
    }

    private fun handleProbeResult(jsonText: String) {
        try {
            val result = JSONObject(jsonText)
            if (!result.has("error")) {
                val ts = System.currentTimeMillis()
                val old = NativeStore.getItem(this, "probes", accountId)
                // Nilai lama yang sudah terbaca tidak ditimpa null oleh
                // probe halaman chat yang memang tidak menampilkan token.
                fun keepNum(key: String): Any =
                    if (!result.isNull(key)) result.optDouble(key)
                    else if (old != null && !old.isNull(key)) old.optDouble(key)
                    else JSONObject.NULL
                fun keepText(key: String): String =
                    result.optString(key, "").ifBlank { old?.optString(key, "") ?: "" }
                NativeStore.putItem(this, "probes", accountId, JSONObject()
                    .put("accountId", accountId)
                    .put("loggedIn", if (result.isNull("loggedIn")) JSONObject.NULL
                        else result.optBoolean("loggedIn"))
                    .put("quotaPct", keepNum("quotaPct"))
                    .put("quotaText", keepText("quotaText").ifBlank { "belum terbaca" })
                    .put("weeklyPct", keepNum("weeklyPct"))
                    .put("weeklyText", keepText("weeklyText"))
                    .put("redeemPct", keepNum("redeemPct"))
                    .put("redeemText", keepText("redeemText"))
                    .put("weeklyResetText", keepText("weeklyResetText"))
                    .put("weeklyResetAt",
                        if (!result.isNull("weeklyResetAt")) result.optLong("weeklyResetAt")
                        else if (old != null && !old.isNull("weeklyResetAt"))
                            old.optLong("weeklyResetAt")
                        else JSONObject.NULL)
                    .put("avatar", keepText("avatar"))
                    .put("plan", keepText("plan"))
                    .put("ts", ts))
                val found = result.optJSONArray("decisions")
                if (found != null) for (i in 0 until found.length()) {
                    val text = found.optJSONObject(i)?.optString("text") ?: continue
                    if (text.isBlank()) continue
                    val id = "dec-" + (accountId + "|" + text).hashCode()
                        .toString().replace("-", "m")
                    if (NativeStore.getItem(this, "decisions", id) == null) {
                        NativeStore.putItem(this, "decisions", id, JSONObject()
                            .put("id", id).put("accountId", accountId)
                            .put("text", text).put("ts", ts)
                            .put("status", "menunggu"))
                        Notify.post(this, Notify.CHANNEL_AKUN, id.hashCode(),
                            "Keputusan menunggu di akun $accountId",
                            text.take(160), null)
                    }
                }
            }
        } catch (e: Exception) { /* probe gagal: state lama tetap */ }
        pendingProbeDone?.invoke()
    }

    // ---------- antrean kirim terverifikasi ----------
    // Satu kiriman global pada satu waktu: transfer ke beberapa akun
    // sekaligus membuat banyak renderer muse.ai bekerja bersamaan
    // sampai memori habis dan aplikasi crash. Item "mengirim" basi
    // (>120 dtk, panel/proses mati di tengah) dikembalikan ke antrean.
    private fun resetStaleSending() {
        val now = System.currentTimeMillis()
        NativeStore.listItems(this, "queue")
            .filter { it.optString("status") == "mengirim" &&
                now - it.optLong("sendTs", it.optLong("ts")) > 120_000 }
            .forEach {
                it.put("status", "antre")
                NativeStore.putItem(this, "queue", it.optString("id"), it)
            }
    }

    private fun requeueSending(reason: String) {
        val id = sendingQueueId ?: return
        sendingQueueId = null
        val item = NativeStore.getItem(this, "queue", id) ?: return
        if (item.optString("status") != "mengirim") return
        val attempts = item.optInt("attempts", 0) + 1
        item.put("attempts", attempts)
        item.put("status", if (attempts < 3) "antre"
            else "gagal: $reason (sudah $attempts kali dicoba)")
        item.put("doneTs", System.currentTimeMillis())
        NativeStore.putItem(this, "queue", id, item)
    }

    private fun processQueue() {
        if (destroyed || tabs.isEmpty() || sendingQueueId != null || !mainLoaded) return
        resetStaleSending()
        // Akun lain sedang mengirim: tunggu, coba lagi 5 detik lagi.
        val busyElsewhere = NativeStore.listItems(this, "queue").any {
            it.optString("status") == "mengirim" &&
                it.optString("accountId") != accountId }
        if (busyElsewhere) {
            handler.postDelayed({ processQueue() }, 5000)
            return
        }
        val next = NativeStore.listItems(this, "queue")
            .firstOrNull { it.optString("accountId") == accountId &&
                it.optString("status") == "antre" } ?: return
        sendingQueueId = next.optString("id")
        next.put("status", "mengirim")
        next.put("sendTs", System.currentTimeMillis())
        NativeStore.putItem(this, "queue", sendingQueueId!!, next)
        selectTab(0)
        safeEvaluate(tabs[0].webView,
            PageScripts.sendJs(sendingQueueId!!, next.optString("text")))
        // Pengaman berskala payload: JS tidak membalas -> coba ulang
        // jujur (maks 3x), bukan macet di "mengirim" selamanya.
        val guardId = sendingQueueId
        val guardMs = 30_000L + (next.optString("text").length / 1000L) * 1000L
        handler.postDelayed({
            if (sendingQueueId == guardId && guardId != null) {
                requeueSending("tidak ada balasan verifikasi dari halaman")
                handler.postDelayed({ processQueue() }, 3000)
            }
        }, guardMs.coerceAtMost(120_000L))
    }

    private fun finishSend(queueId: String, ok: Boolean, detail: String) {
        if (sendingQueueId != queueId) return // balasan basi/duplikat
        val item = NativeStore.getItem(this, "queue", queueId) ?: run {
            sendingQueueId = null; return }
        sendingQueueId = null
        if (ok) {
            item.put("status", "terkirim-terverifikasi")
        } else {
            val attempts = item.optInt("attempts", 0) + 1
            item.put("attempts", attempts)
            // Composer belum siap/renderer baru pulih: coba ulang maks 3x.
            item.put("status", if (attempts < 3) "antre"
                else "gagal: $detail (sudah $attempts kali dicoba)")
        }
        item.put("doneTs", System.currentTimeMillis())
        NativeStore.putItem(this, "queue", queueId, item)
        handler.postDelayed({
            tabs.firstOrNull()?.let { probe(it.webView) }
            processQueue()
        }, if (ok) 1500 else 4000)
    }

    // ---------- keputusan atas pilihan pengguna ----------
    private var pendingDecision: Pair<String, Boolean>? = null
    private fun processDecision() {
        val pending = pendingDecision ?: return
        if (destroyed || tabs.isEmpty() || !mainLoaded) return
        pendingDecision = null
        val (decisionId, allow) = pending
        val item = NativeStore.getItem(this, "decisions", decisionId) ?: return
        item.put("status", if (allow) "mengklik-izinkan" else "mengklik-tolak")
        NativeStore.putItem(this, "decisions", decisionId, item)
        selectTab(0)
        safeEvaluate(tabs[0].webView,
            PageScripts.decideJs(decisionId, item.optString("text"), allow))
        handler.postDelayed({
            val now = NativeStore.getItem(this, "decisions", decisionId)
            if (now != null && now.optString("status").startsWith("mengklik")) {
                now.put("status", "gagal: tidak ada balasan dari halaman")
                NativeStore.putItem(this, "decisions", decisionId, now)
            }
        }, 10000)
    }

    inner class AccountBridge {
        @JavascriptInterface
        fun onProbeResult(json: String) {
            if (!currentPageTrusted()) return
            runOnUiThread { handleProbeResult(json) }
        }

        @JavascriptInterface
        fun requestDownload(url: String, name: String, mime: String) {
            if (!currentPageTrusted()) return
            runOnUiThread {
                val view = tabs.getOrNull(activeTab)?.webView ?: mainWebView
                if (view != null) handleDownloadRequest(
                    view, url, name, mime.ifBlank { null })
            }
        }
        @JavascriptInterface
        fun requestNativeDownload(url: String, name: String, mime: String) {
            if (!currentPageTrusted()) return
            runOnUiThread {
                val view = tabs.getOrNull(activeTab)?.webView ?: mainWebView
                val cleanName = Downloader.sanitizeName(name.ifBlank {
                    URLUtil.guessFileName(url, null, mime.ifBlank { null }) },
                    mime.ifBlank { null })
                downloadNative(view, url, cleanName, mime.ifBlank { null })
            }
        }
        @JavascriptInterface
        fun requestNativeDownloadList(urlsJson: String, name: String,
                                      mime: String) {
            if (!currentPageTrusted()) return
            runOnUiThread {
                val view = tabs.getOrNull(activeTab)?.webView ?: mainWebView
                val urls = try {
                    val arr = JSONArray(urlsJson)
                    (0 until arr.length()).map { arr.optString(it) }
                } catch (_: Exception) { emptyList() }
                val cleanName = Downloader.sanitizeName(name.ifBlank {
                    "muse-team-" + System.currentTimeMillis() },
                    mime.ifBlank { null })
                downloadNativeCandidates(view, urls, cleanName,
                    mime.ifBlank { null })
            }
        }
        @JavascriptInterface
        fun downloadBegin(id: String, name: String, mime: String, size: Long): Boolean {
            if (!currentPageTrusted()) return false
            // Sinkron di thread bridge: potongan pertama bisa tiba
            // sebelum runnable UI berjalan dan akan hilang.
            return try {
                // v0.7.5: cek ruang sebelum mulai (berkas .part + salinan
                // MediaStore sesudahnya); gagal jujur di awal, bukan mati
                // di tengah video besar.
                if (size > 0 && cacheDir.usableSpace < size + 16L*1024*1024)
                    return false
                val f = File(cacheDir, "$id.part")
                blobDownloads[id] = BlobDownload(
                    f, FileOutputStream(f), name, mime.ifBlank { null }, size)
                true
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this@AccountActivity,
                    "Unduhan gagal: ${e.message}", Toast.LENGTH_LONG).show() }
                false
            }
        }
        @JavascriptInterface
        fun downloadChunk(id: String, base64: String): Boolean {
            if (!currentPageTrusted()) return false
            // Tulis sinkron + ack: JS menunggu ack tiap potongan
            // (backpressure), antrean bridge tidak menumpuk video utuh.
            return try {
                val dl = blobDownloads[id] ?: return false
                if (dl.failed != null) return false
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                dl.out.write(bytes); dl.received += bytes.size
                true
            } catch (e: Exception) {
                blobDownloads[id]?.failed = e.message ?: "potongan unduhan rusak"
                CrashLog.record(this@AccountActivity, "panel-$accountId",
                    "downloadChunk", e)
                false
            }
        }
        @JavascriptInterface
        fun downloadFinish(id: String, ok: Boolean, detail: String) {
            if (!currentPageTrusted()) return
            val dl = blobDownloads.remove(id)
            try { dl?.out?.close() } catch (_: Exception) {}
            val incomplete = dl != null && dl.expected > 0 &&
                dl.received != dl.expected
            if (!ok || dl == null || dl.failed != null || incomplete) {
                dl?.file?.delete()
                runOnUiThread { reportDownload(Downloader.Result(false,
                    dl?.name ?: "unduhan", 0,
                    (detail.ifBlank { dl?.failed ?: if (incomplete)
                        "unduhan terputus (${dl?.received}/${dl?.expected} byte)"
                        else "blob tidak terbaca di halaman" }) +
                        " — tekan lama berkasnya lalu pilih Simpan ke Download")) }
                return
            }
            Thread {
                val r = Downloader.saveExistingFile(
                    this@AccountActivity, dl.file, dl.name, dl.mime)
                dl.file.delete()
                runOnUiThread { reportDownload(r) }
            }.start()
        }
        @JavascriptInterface
        fun onSendResult(queueId: String, ok: Boolean, detail: String) {
            if (!currentPageTrusted()) return
            runOnUiThread { finishSend(queueId, ok, detail) }
        }
        @JavascriptInterface
        fun onDecideResult(decisionId: String, ok: Boolean, detail: String) {
            if (!currentPageTrusted()) return
            runOnUiThread {
                val item = NativeStore.getItem(this@AccountActivity, "decisions", decisionId)
                    ?: return@runOnUiThread
                val allow = item.optString("status").contains("izinkan")
                item.put("status", if (ok) (if (allow) "diklik-izinkan" else "diklik-tolak")
                    else "gagal: $detail")
                item.put("doneTs", System.currentTimeMillis())
                NativeStore.putItem(this@AccountActivity, "decisions", decisionId, item)
                handler.postDelayed({ tabs.firstOrNull()?.let { probe(it.webView) } }, 1500)
            }
        }
    }

    // ---------- proxy per akun (per proses slot) ----------
    private fun applyProxyThenLoad(main: WebView) {
        val proxyUrl = NativeStore.getItem(this, "proxies", accountId)
            ?.optString("proxyUrl", "") ?: ""
        val load = Runnable { main.loadUrl("https://muse.ai") }
        if (proxyUrl.isBlank()) { load.run(); return }
        /* Tahap 0 fail-closed: proxy terpilih yang tidak bisa diterapkan
           tidak boleh jatuh ke koneksi langsung. */
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            Toast.makeText(this,
                "Proxy akun terpilih tetapi WebView tidak mendukung override — terblokir fail-closed, tidak dimuat langsung",
                Toast.LENGTH_LONG).show()
            main.loadUrl("about:blank"); return
        }
        try {
            val valid = Regex("""^(https?|socks[45])://[^\s/:@]+(:[^\s/@]+)?@?[^\s/:]+:\d{1,5}$""",
                RegexOption.IGNORE_CASE).matches(proxyUrl) ||
                Regex("""^[^\s/:]+:\d{1,5}$""").matches(proxyUrl)
            val rule = if (valid) proxyUrl else "socks5://127.0.0.1:9"
            if (!valid) Toast.makeText(this,
                "Proxy akun tidak valid — terblokir fail-closed (dead-end)",
                Toast.LENGTH_LONG).show()
            val config = ProxyConfig.Builder().addProxyRule(rule).build()
            var loaded = false
            val once = Runnable { if (!loaded) { loaded = true; load.run() } }
            ProxyController.getInstance().setProxyOverride(
                config, Executors.newSingleThreadExecutor()) {
                handler.post(once)
            }
            handler.postDelayed(once, 3000) // jangan gantung bila callback hilang
        } catch (e: Exception) {
            /* Tanpa menampilkan proxyUrl (bisa berisi kredensial) dan
               tanpa memuat langsung: dead-end fail-closed. */
            Toast.makeText(this,
                "Proxy akun gagal diterapkan — terblokir fail-closed, tidak dimuat langsung",
                Toast.LENGTH_LONG).show()
            try {
                val dead = ProxyConfig.Builder()
                    .addProxyRule("socks5://127.0.0.1:9").build()
                ProxyController.getInstance().setProxyOverride(
                    dead, Executors.newSingleThreadExecutor()) {
                    handler.post { load.run() }
                }
            } catch (_: Exception) { main.loadUrl("about:blank") }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        accountId = SlotPool.canonical(intent.getStringExtra("accountId") ?: "akun-utama")
        CrashLog.install(this, "panel-$accountId")
        // Isolasi cookie/storage per akun; hanya sekali per proses.
        val applied = suffixApplied
        if (applied == null) {
            try {
                WebView.setDataDirectorySuffix(accountId)
                suffixApplied = accountId
            } catch (e: IllegalStateException) {
                // Proses lama ternyata sudah memasang suffix: lanjutkan
                // dengan storage yang ada, jangan crash.
                suffixApplied = accountId
                CrashLog.record(this, "panel-$accountId", "setDataDirectorySuffix", e)
            }
        } else if (applied != accountId) {
            // Slot dipakai akun lain dalam proses yang sama: storage tidak
            // bisa diganti. Tutup panel ini daripada menampilkan akun salah.
            CrashLog.record(this, "panel-$accountId", "suffix-mismatch",
                IllegalStateException("suffix proses=$applied diminta=$accountId"))
            Toast.makeText(this,
                "Panel akun bentrok slot — tutup aplikasi lalu buka lagi akun ini.",
                Toast.LENGTH_LONG).show()
            finish(); return
        }
        // Catat pemilik hidup slot ini agar SlotPool tidak memberikan
        // slot yang prosesnya sudah terikat suffix akun ini ke akun lain
        // (mis. sesudah akun ditidurkan/dihapus saat panel masih di stack).
        val slot = intent.getIntExtra("slot", 0)
        if (slot in 1..SlotPool.MAX_ACTIVE) {
            NativeStore.putItem(this, "slot-owners", "slot-$slot", JSONObject()
                .put("id", "slot-$slot").put("slot", slot)
                .put("accountId", accountId)
                .put("pid", android.os.Process.myPid())
                .put("ts", System.currentTimeMillis()))
        }
        if (handleSessionOp(intent.getStringExtra("sessionOp"),
                intent.getStringExtra("sessionRequestId"))) return
        readDecisionExtra(intent)
        tokenProbePending = intent.getBooleanExtra("tokenProbe", false)
        if (tokenProbePending) armTokenProbeTimeout()

        // Header tipis satu baris: ikon kembali ke Beranda/Muse Team +
        // status kecil + ikon refresh. Tanpa avatar/nama besar/chip akun.
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        statusText = TextView(this).apply {
            text = "muse.ai"; setTextColor(Color.rgb(107, 114, 128)); textSize = 11f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        fun headerButton(label: String, desc: String, action: () -> Unit) = Button(this).apply {
            text = label; contentDescription = desc
            setTextColor(Color.rgb(17, 24, 39)); setBackgroundColor(Color.TRANSPARENT)
            textSize = 16f; minWidth = 0; minimumWidth = 0; setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(px(40), px(36))
            setOnClickListener { action() }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE); setPadding(px(4), 0, px(4), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(36))
            addView(headerButton("⌂", "Kembali ke Beranda Muse Team") { goHome() })
            addView(statusText)
            addView(headerButton("⬇", "Unduh media yang disentuh") {
                downloadAtLastTouch() })
            addView(headerButton("⟳", "Muat ulang") {
                errorBox.visibility = View.GONE
                rendererRecoveryTimes.clear()
                if (mainWebView == null) recreateMainIfNeeded(safeRestoreUrl(lastMainUrl))
                else tabs.getOrNull(activeTab)?.webView?.reload() })
        }
        accountStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE); setPadding(px(6), px(4), px(6), px(4)) }
        accountStripScroll = HorizontalScrollView(this).apply {
            setBackgroundColor(Color.WHITE); isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(px(24))
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(accountStrip) }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE }
        tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.WHITE) }
        val tabScroll = HorizontalScrollView(this).apply {
            setBackgroundColor(Color.WHITE); visibility = View.GONE; addView(tabBar) }
        contentBox = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        // Overlay kesalahan: pesan jelas + muat ulang + hapus cache
        // (cookie login TIDAK dihapus).
        errorText = TextView(this).apply {
            setTextColor(Color.rgb(55, 65, 81)); textSize = 15f; gravity = Gravity.CENTER }
        errorBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(Color.WHITE); setPadding(px(32), px(32), px(32), px(32))
            visibility = View.GONE
            addView(TextView(this@AccountActivity).apply {
                text = "Panel akun tidak termuat"; textSize = 19f
                typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
                setTextColor(Color.rgb(17, 24, 39)) })
            addView(errorText)
            addView(Button(this@AccountActivity).apply {
                text = "Muat ulang"
                setOnClickListener {
                    errorBox.visibility = View.GONE
                    rendererRecoveryTimes.clear()
                    recreateMainIfNeeded(safeRestoreUrl(lastMainUrl)) } })
            addView(Button(this@AccountActivity).apply {
                text = "Bersihkan cache lalu muat ulang (sesi tetap)"
                setOnClickListener {
                    errorBox.visibility = View.GONE
                    rendererRecoveryTimes.clear()
                    // clearCache hanya cache HTTP; cookie/login, DOM
                    // storage, dan data akun tidak dihapus.
                    tabs.forEach { try { it.webView.clearCache(true) } catch (_: Exception) {} }
                    recreateMainIfNeeded(safeRestoreUrl(lastMainUrl)) } })
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.WHITE)
            val column = LinearLayout(this@AccountActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(header)
                addView(accountStripScroll, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(progressBar, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, px(3)))
                addView(tabScroll, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(contentBox, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            }
            addView(column, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(errorBox, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        val main = WebView(this)
        configure(main)
        main.webViewClient = webViewClient(isMain = true)
        main.webChromeClient = chromeClient()
        // Sekali di v0.2.2: bersihkan cache/service-worker lama yang bisa
        // menyajikan halaman hitam; cookie sesi login dipertahankan.
        val prefs = getSharedPreferences("panel-akun", MODE_PRIVATE)
        if (!prefs.getBoolean("cache-bersih-022", false)) {
            main.clearCache(true)
            prefs.edit().putBoolean("cache-bersih-022", true).apply()
        }
        mainWebView = main
        addTab("Akun: $accountId", main, select = true)
        setContentView(root)
        refreshAccountStrip()
        applyProxyThenLoad(main) // login manual oleh pengguna
    }

    private fun recreateMainIfNeeded(restoreUrl: String = "https://muse.ai") {
        if (destroyed) return
        val target = safeRestoreUrl(restoreUrl)
        val existing = tabs.firstOrNull { it.webView === mainWebView }
        if (existing != null) {
            // WebView utama masih hidup (error jaringan/manual): muat URL
            // terakhir, jangan buat renderer tambahan.
            try { existing.webView.loadUrl(target) } catch (_: Exception) {}
            return
        }
        val main = WebView(this)
        configure(main)
        main.webViewClient = webViewClient(isMain = true)
        main.webChromeClient = chromeClient()
        mainWebView = main
        addTab("Akun: $accountId", main, select = true, insertAt = 0)
        // applyProxyThenLoad memuat beranda; untuk pemulihan chat, pasang
        // proxy dulu lewat jalur yang sama lalu arahkan ke URL terakhir.
        applyProxyThenLoad(main)
        if (target != "https://muse.ai") {
            handler.postDelayed({
                if (!destroyed && mainWebView === main) {
                    try { main.loadUrl(target) } catch (_: Exception) {}
                }
            }, 350)
        }
    }

    private fun readDecisionExtra(intent: Intent?) {
        val decisionId = intent?.getStringExtra("decisionId") ?: return
        val choice = intent.getStringExtra("choice") ?: return
        pendingDecision = decisionId to
            (choice.lowercase() in listOf("allow", "once", "always", "izinkan", "approve", "setujui", "ya"))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Instance slot ini terikat akun lain (slot dipakai ulang saat
        // panel masih di stack): jangan tampilkan akun salah dan jangan
        // jalankan probe/antrean akun tujuan di panel ini. SlotPool
        // menghindari slot ber-pemilik-hidup, ini pengaman terakhir.
        val requested = intent.getStringExtra("accountId")
        if (!requested.isNullOrBlank() &&
            SlotPool.canonical(requested) != accountId) {
            CrashLog.record(this, "panel-$accountId", "onNewIntent-mismatch",
                IllegalStateException(
                    "panel=$accountId diminta=${SlotPool.canonical(requested)}"))
            Toast.makeText(this,
                "Panel akun berganti slot — buka lagi akun itu dari Beranda.",
                Toast.LENGTH_LONG).show()
            finish()
            return
        }
        refreshAccountStrip()
        if (handleSessionOp(intent.getStringExtra("sessionOp"),
                intent.getStringExtra("sessionRequestId"))) return
        readDecisionExtra(intent)
        tokenProbePending = intent.getBooleanExtra("tokenProbe", false)
        if (tokenProbePending) {
            armTokenProbeTimeout()
            if (mainLoaded) handler.postDelayed({
                tabs.firstOrNull()?.let { probe(it.webView, deep = true) { finishTokenProbe() } }
            }, 1500)
        }
        handler.postDelayed({ processQueue(); processDecision() }, 800)
    }

    private val cookieFlush = object : Runnable {
        override fun run() {
            flushCookies()
            handler.postDelayed(this, 15000)
        }
    }

    override fun onResume() {
        super.onResume()
        // Nama/status tidur bisa berubah di Beranda saat panel ini
        // menjadi tab tidak aktif di stack.
        refreshAccountStrip()
        tabs.forEach { try { it.webView.onResume() } catch (_: Exception) {} }
        handler.removeCallbacks(cookieFlush)
        handler.postDelayed(cookieFlush, 15000)
        if (mainLoaded) handler.postDelayed({
            tabs.firstOrNull()?.let { probe(it.webView) }
            processQueue(); processDecision()
        }, 1000)
    }

    override fun onPause() {
        flushCookies()
        // Panel tidak terlihat: jeda WebView agar 4+ akun tidak berebut
        // CPU/RAM dan renderer tidak dibunuh sistem.
        tabs.forEach { try { it.webView.onPause() } catch (_: Exception) {} }
        super.onPause()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            tabs.drop(1).forEach {
                try { it.webView.clearCache(false) } catch (_: Exception) {} }
            flushCookies()
        }
    }

    override fun onStop() {
        handler.removeCallbacks(cookieFlush)
        flushCookies()
        super.onStop()
    }

    override fun onDestroy() {
        requeueSending("panel akun ditutup di tengah kirim")
        destroyed = true
        rendererRecoveryPending = false
        mainWebView = null
        // Batalkan semua callback tertunda (probe/antrean/keputusan) agar
        // tidak menyentuh WebView yang sudah dihancurkan.
        handler.removeCallbacksAndMessages(null)
        flushCookies()
        val copy = tabs.toList(); tabs.clear()
        copy.forEach { destroyWebView(it.webView) }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val current = tabs.getOrNull(activeTab)?.webView
        when {
            current?.canGoBack() == true -> current.goBack()
            activeTab > 0 -> closeTab(activeTab)
            else -> super.onBackPressed()
        }
    }
}

// 50 subclass slot proses (manifest :akun1..:akun50, v0.6.5).
class AccountActivity1 : AccountActivity()
class AccountActivity2 : AccountActivity()
class AccountActivity3 : AccountActivity()
class AccountActivity4 : AccountActivity()
class AccountActivity5 : AccountActivity()
class AccountActivity6 : AccountActivity()
class AccountActivity7 : AccountActivity()
class AccountActivity8 : AccountActivity()
class AccountActivity9 : AccountActivity()
class AccountActivity10 : AccountActivity()
class AccountActivity11 : AccountActivity()
class AccountActivity12 : AccountActivity()
class AccountActivity13 : AccountActivity()
class AccountActivity14 : AccountActivity()
class AccountActivity15 : AccountActivity()
class AccountActivity16 : AccountActivity()
class AccountActivity17 : AccountActivity()
class AccountActivity18 : AccountActivity()
class AccountActivity19 : AccountActivity()
class AccountActivity20 : AccountActivity()
class AccountActivity21 : AccountActivity()
class AccountActivity22 : AccountActivity()
class AccountActivity23 : AccountActivity()
class AccountActivity24 : AccountActivity()
class AccountActivity25 : AccountActivity()
class AccountActivity26 : AccountActivity()
class AccountActivity27 : AccountActivity()
class AccountActivity28 : AccountActivity()
class AccountActivity29 : AccountActivity()
class AccountActivity30 : AccountActivity()
class AccountActivity31 : AccountActivity()
class AccountActivity32 : AccountActivity()
class AccountActivity33 : AccountActivity()
class AccountActivity34 : AccountActivity()
class AccountActivity35 : AccountActivity()
class AccountActivity36 : AccountActivity()
class AccountActivity37 : AccountActivity()
class AccountActivity38 : AccountActivity()
class AccountActivity39 : AccountActivity()
class AccountActivity40 : AccountActivity()
class AccountActivity41 : AccountActivity()
class AccountActivity42 : AccountActivity()
class AccountActivity43 : AccountActivity()
class AccountActivity44 : AccountActivity()
class AccountActivity45 : AccountActivity()
class AccountActivity46 : AccountActivity()
class AccountActivity47 : AccountActivity()
class AccountActivity48 : AccountActivity()
class AccountActivity49 : AccountActivity()
class AccountActivity50 : AccountActivity()
