package id.nova.museteam
// Muse Team Android v0.2.0 — layar utama WebView UI tim + jembatan native
// "AndroidTeam" (kontrak di bawah). Pool 50 proses akun (:akun1..:akun50):
// tiap akun WebView data-directory suffix = id akun, cookie/storage
// terisolasi. Login manual; kirim/keputusan hanya atas konfirmasi Nova di
// UI; jadwal tidak pernah mengirim sendiri. Tanpa heartbeat/bridge publik/
// ekspor cookie hanya lewat ekspor terenkripsi kata sandi di UI.
// Kontrak bridge:
//   getNativeState(): String JSON {probes,downloads,decisions,queue,vpn,ip,...}
//   wakeAll(idsJson), probeTokens(idsJson), enqueueSend(accountId,text,kind),
//   scheduleSend(id,epochMs,accountId,text), cancelSchedule(id),
//   decide(decisionId,choice), startVpn(configText,type), stopVpn(),
//   checkIp(), setAccountProxy(accountId,proxyUrl),
//   syncAccountTabs(json) — daftar akun UI untuk strip tab di panel akun
//   notify(title,body), diagnostics(), downloadUpdate(url,name,sha256)
//   v0.6.8: radar/hub/room-notify/changelog-tour/diagnostik/update checksum
//   + kompatibilitas lama: openAccount(accountId), saveExport(b64,name,mime)
// Event balik: window.__nativeEvent(jsonString)
import android.Manifest
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class MainActivity : ComponentActivity() {
    private lateinit var wv: WebView
    private val handler = Handler(Looper.getMainLooper())
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingExport: Pair<ByteArray, String>? = null
    @Volatile private var destroyed = false

    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = pendingExport; pendingExport = null
        val uri = result.data?.data
        if (result.resultCode != RESULT_OK || uri == null || pending == null) {
            if (pending != null) toastExport(false)
            return@registerForActivityResult
        }
        val ok = try {
            contentResolver.openOutputStream(uri)?.use { it.write(pending.first) } != null
        } catch (e: Exception) { false }
        if (ok) NativeStore.logDownload(this, pending.second, "", pending.first.size.toLong())
        toastExport(ok)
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

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()) { /* hasil terlihat di notifikasi */ }

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()) { result ->
        TeamVpn.onPermissionResult(this, result.resultCode == RESULT_OK)
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        CrashLog.install(this, "utama")
        Notify.ensureChannels(this)
        TeamVpn.onStateChanged = { _, _ -> emitNativeEvent("vpn") }
        wv = WebView(this)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        // v0.6.7: window.open panel akun ditangkap native (onCreateWindow)
        // walau override JS belum terpasang, agar tidak terlempar keluar.
        wv.settings.setSupportMultipleWindows(true)
        wv.settings.javaScriptCanOpenWindowsAutomatically = true
        wv.addJavascriptInterface(Bridge(), "AndroidTeam")
        wv.webChromeClient = object : WebChromeClient() {
            // window.open dari UI utama: URL ditangkap WebView sementara,
            // lalu diarahkan internal (panel akun) atau browser luar
            // hanya bila domainnya tidak tepercaya.
            override fun onCreateWindow(view: WebView?, isDialog: Boolean,
                                        isUserGesture: Boolean,
                                        resultMsg: android.os.Message?): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport
                    ?: return false
                val capture = WebView(this@MainActivity)
                capture.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        v: WebView?, request: WebResourceRequest?): Boolean {
                        val uri = request?.url
                        if (uri != null) routeHomeUrl(uri, null)
                        return true
                    }
                }
                transport.webView = capture
                resultMsg.sendToTarget()
                return true
            }
            override fun onShowFileChooser(view: WebView?,
                                           callback: ValueCallback<Array<Uri>>?,
                                           params: FileChooserParams?): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = callback
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*" // .conf/.ovpn sering tanpa MIME; isi divalidasi UI web
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE,
                        params?.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                }
                return try { fileChooserLauncher.launch(intent); true }
                catch (e: Exception) {
                    fileChooserCallback = null; callback?.onReceiveValue(null)
                    Toast.makeText(this@MainActivity,
                        "Pemilih berkas tidak tersedia / File picker unavailable",
                        Toast.LENGTH_LONG).show()
                    false
                }
            }
        }
        wv.webViewClient = object : WebViewClient() {
            // Navigasi UI utama: domain tepercaya membuka panel akun
            // internal; hanya domain tak tepercaya ke browser luar.
            override fun shouldOverrideUrlLoading(
                view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                if (request?.isForMainFrame != true) return false
                return routeHomeUrl(uri, null)
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                // Tombol "buka panel" UI web memanggil window.open(muse.ai):
                // arahkan ke AccountActivity slot proses terpisah.
                view?.evaluateJavascript(
                    "window.open=function(u,n){try{var h=new URL(u,location.href).hostname;" +
                    "var ok=['muse.ai','meta.com','meta.ai','facebook.com','fb.com','instagram.com','google.com','googleusercontent.com','googleapis.com','gstatic.com']" +
                    ".some(function(d){return h===d||h.slice(-(d.length+1))==='.'+d;});" +
                    "if(ok){var f=(u.split('#')[1]||'');" +
                    "AndroidTeam.openAccount(n&&n!='_blank'?n:(f.indexOf('akun-')==0?f:'akun-utama'));return null;}" +
                    "}catch(e){}return null;};", null)
                emitNativeEvent("state")
            }
        }
        wv.setDownloadListener { url, _, contentDisposition, mimeType, contentLength ->
            val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
            when {
                url.startsWith("blob:") || url.startsWith("data:") ->
                    wv.evaluateJavascript(
                        "(async()=>{try{const r=await fetch(" + JSONObject.quote(url) +
                        ");const buf=new Uint8Array(await r.arrayBuffer());let bin='';" +
                        "buf.forEach(c=>bin+=String.fromCharCode(c));" +
                        "AndroidTeam.saveExport(btoa(bin)," + JSONObject.quote(name) +
                        "," + JSONObject.quote(mimeType ?: "application/octet-stream") +
                        ")}catch(e){AndroidTeam.saveExport('','','')}})()", null)
                url.startsWith("http") -> Thread {
                    val r = Downloader.downloadHttp(
                        this, url, null, name, mimeType)
                    runOnUiThread {
                        if (r.ok) NativeStore.logDownload(
                            this, r.name, "", r.size)
                        toastExport(r.ok)
                    }
                }.start()
                else -> toastExport(false)
            }
        }
        wv.loadUrl("file:///android_asset/web/index.html")
        setContentView(wv)
    }

    override fun onResume() {
        super.onResume()
        if (::wv.isInitialized) try { wv.onResume() } catch (_: Exception) {}
        // Probe/antrean bisa berubah selama panel akun terbuka.
        if (::wv.isInitialized) handler.postDelayed({ emitNativeEvent("state") }, 600)
    }

    private var emitPending = false
    fun emitNativeEvent(type: String) {
        if (destroyed || !::wv.isInitialized || emitPending) return
        emitPending = true
        handler.postDelayed({ emitPending = false; emitNativeEventNow(type) }, 300)
    }

    private fun emitNativeEventNow(type: String) {
        if (destroyed || !::wv.isInitialized) return
        val payload = JSONObject().put("type", type)
            .put("state", NativeStore.stateJson(this)).toString()
        runOnUiThread {
            if (destroyed) return@runOnUiThread
            try { wv.evaluateJavascript(
                "window.__nativeEvent&&window.__nativeEvent(" +
                    JSONObject.quote(payload) + ")", null)
            } catch (e: Exception) {
                CrashLog.record(this, "utama", "emitNativeEvent", e)
            }
        }
    }

    override fun onPause() {
        if (::wv.isInitialized) try { wv.onPause() } catch (_: Exception) {}
        super.onPause()
    }

    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        if (::wv.isInitialized) {
            try { wv.stopLoading() } catch (_: Exception) {}
            try { (wv.parent as? android.view.ViewGroup)?.removeView(wv) }
            catch (_: Exception) {}
            try { wv.destroy() } catch (_: Exception) {}
        }
        super.onDestroy()
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // v0.6.7: rute URL dari UI utama. Domain tepercaya (muse.ai/meta/
    // facebook/google + subdomain) SELALU panel akun internal Muse
    // Team; hanya domain tak tepercaya yang dibuka di browser luar.
    // Mengembalikan true bila navigasi WebView utama dicegat.
    fun routeHomeUrl(uri: Uri, frameName: String?): Boolean {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "file" || scheme == "data" || scheme == "about" ||
            scheme == "blob") return false
        val host = uri.host?.lowercase() ?: return true
        val trusted = listOf("muse.ai", "meta.com", "meta.ai",
            "facebook.com", "fb.com", "instagram.com", "google.com",
            "googleusercontent.com", "googleapis.com", "gstatic.com")
            .any { host == it || host.endsWith("." + it) }
        if ((scheme == "https" || scheme == "http") && trusted) {
            val frag = uri.fragment ?: ""
            val id = when {
                !frameName.isNullOrBlank() && frameName != "_blank" -> frameName
                frag.startsWith("akun-") -> frag
                else -> "akun-utama"
            }
            openAccount(id)
            return true
        }
        if (scheme == "https" || scheme == "http") {
            try { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            catch (e: Exception) { /* tidak ada browser: abaikan */ }
        }
        return true
    }

    fun openAccount(rawAccountId: String, extras: Bundle? = null): Boolean {
        val accountId = SlotPool.canonical(rawAccountId)
        val slot = SlotPool.acquire(this, accountId)
        if (slot == null) {
            Toast.makeText(this, "50 slot akun aktif penuh — tidurkan akun lain dulu",
                Toast.LENGTH_LONG).show()
            return false
        }
        // Tab di dalam aplikasi: panel yang sudah terbuka di task yang
        // sama dibawa ke depan (REORDER_TO_FRONT) tanpa menghancurkan
        // panel akun lain di stack — bukan window/task baru.
        val intent = Intent(this, SlotPool.activityClass(slot))
            .putExtra("accountId", accountId).putExtra("slot", slot)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        if (extras != null) intent.putExtras(extras)
        startActivity(intent)
        return true
    }

    private fun toastExport(ok: Boolean) {
        Toast.makeText(this,
            if (ok) "Ekspor tersimpan di folder Download / Export saved to Downloads"
            else "Ekspor gagal disimpan / Export could not be saved",
            Toast.LENGTH_LONG).show()
    }

    private fun saveToDownloads(bytes: ByteArray, fileName: String, mimeType: String) {
        if (bytes.isEmpty()) { toastExport(false); return }
        val safeName = Downloader.sanitizeName(fileName.ifBlank { "muse-team-data.json" }, mimeType)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri == null) { toastExport(false); return }
            val ok = try {
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null
            } catch (e: Exception) { false }
            if (ok) {
                values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                NativeStore.logDownload(this, safeName, "", bytes.size.toLong())
                emitNativeEvent("download")
            } else contentResolver.delete(uri, null, null)
            toastExport(ok)
        } else {
            pendingExport = bytes to safeName
            try {
                createDocumentLauncher.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = mimeType.ifBlank { "application/octet-stream" }
                    putExtra(Intent.EXTRA_TITLE, safeName)
                })
            } catch (e: Exception) { pendingExport = null; toastExport(false) }
        }
    }

    inner class Bridge {
        /** v0.7.3 clipboard native UI lokal: file:// WebView sering
         *  menolak navigator.clipboard, jadi tombol Salin/Tempel UI
         *  memakai ClipboardManager sistem. Hanya UI utama lokal yang
         *  punya bridge ini; panel muse.ai memakai seleksi native. */
        @JavascriptInterface
        fun copyText(text: String): Boolean = try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Muse Team", text)); true
        } catch (_: Exception) { false }

        @JavascriptInterface
        fun pasteText(): String = try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString() ?: ""
        } catch (_: Exception) { "" }

        /** v0.7.3 keep-alive opt-in (mati bawaan, tanpa auto-approve). */
        @JavascriptInterface
        fun setKeepAlive(on: Boolean) {
            KeepAliveService.set(this@MainActivity, on)
        }

        /** v0.7.3 gerbang unduhan fail-closed: UI menulis status rute;
         *  unduhan panel ditahan bila VPN dipilih tapi belum terbukti. */
        @JavascriptInterface
        fun setRouteGate(desired: String, state: String) {
            NativeStore.putSingleton(this@MainActivity, "route-gate",
                org.json.JSONObject().put("desired", desired).put("state", state)
                    .put("ts", System.currentTimeMillis()))
        }

        @JavascriptInterface
        fun releaseSlot(accountId: String) {
            // v0.6.0: slot pool 50 tidak pernah dilepas sebelumnya,
            // sehingga akun tidur/terhapus tetap memakan slot selamanya.
            SlotPool.release(this@MainActivity, SlotPool.canonical(accountId))
        }


        /** v0.6.8 notifikasi room/keputusan dari UI (mute/nada di UI). */
        @JavascriptInterface
        fun notify(title: String, body: String) {
            runOnUiThread {
                ensureNotificationPermission()
                val open = Intent(this@MainActivity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                Notify.post(this@MainActivity, Notify.CHANNEL_AKUN,
                    7000 + (title + body).hashCode().mod(100000),
                    title.take(120).ifBlank { "Muse Team" },
                    body.take(300), open)
            }
        }

        /** v0.6.8 diagnostik mentah lokal; UI yang meredaksi sebelum tampil/bagikan. */
        @JavascriptInterface
        fun diagnostics(): String {
            val crash = NativeStore.getSingleton(this@MainActivity, "crash")
            val tail = try {
                val f = java.io.File(filesDir, "crash-log.txt")
                if (f.exists()) f.readText().takeLast(12000) else ""
            } catch (e: Exception) { "" }
            return (crash?.toString() ?: "{}") + "\n" + tail
        }

        /** v0.6.8 unduh aset update resmi + verifikasi SHA-256.
         *  Hanya rilis looperid/muse-team-hub; checksum wajib cocok
         *  sebelum diterbitkan ke Download. Tidak pasang otomatis. */
        @JavascriptInterface
        fun downloadUpdate(url: String, name: String, sha256: String): String {
            val expected = sha256.lowercase()
            val first = try { java.net.URL(url) } catch (e: Exception) { null }
            if (first == null || first.protocol != "https" ||
                first.host != "github.com" ||
                !first.path.startsWith("/looperid/muse-team-hub/releases/download/") ||
                !expected.matches(Regex("[a-f0-9]{64}"))) {
                return JSONObject().put("ok", false)
                    .put("detail", "URL/checksum bukan aset rilis resmi").toString()
            }
            val safeName = Downloader.sanitizeName(name, null)
            Thread {
                var result = JSONObject().put("ok", false)
                    .put("name", safeName).put("ts", System.currentTimeMillis())
                var current = url
                val allowed = setOf("github.com",
                    "objects.githubusercontent.com",
                    "release-assets.githubusercontent.com")
                val tmp = java.io.File(cacheDir, "update-$safeName.part")
                try {
                    var done = false
                    repeat(6) {
                        if (done) return@repeat
                        val u = java.net.URL(current)
                        if (u.protocol != "https" || u.host !in allowed)
                            throw IllegalStateException("pengalihan ke host tak diizinkan: ${u.host}")
                        val conn = u.openConnection() as java.net.HttpURLConnection
                        conn.instanceFollowRedirects = false
                        conn.connectTimeout = 30_000
                        conn.readTimeout = 120_000
                        conn.setRequestProperty("User-Agent", "MuseTeam/0.6.8")
                        val code = conn.responseCode
                        if (code in 301..308 && code != 304) {
                            val loc = conn.getHeaderField("Location")
                            conn.disconnect()
                            if (loc.isNullOrBlank())
                                throw IllegalStateException("pengalihan tanpa tujuan")
                            current = java.net.URL(u, loc).toString()
                            return@repeat
                        }
                        if (code !in 200..299) {
                            conn.disconnect()
                            throw IllegalStateException("HTTP $code")
                        }
                        val digest = java.security.MessageDigest.getInstance("SHA-256")
                        conn.inputStream.use { input ->
                            tmp.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    digest.update(buf, 0, n)
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                        val got = digest.digest().joinToString("") {
                            "%02x".format(it) }
                        if (got != expected) {
                            tmp.delete()
                            throw IllegalStateException("checksum tidak cocok")
                        }
                        val mime = Downloader.mimeForName(safeName, null)
                        val saved = Downloader.saveFile(
                            this@MainActivity, tmp, safeName, mime)
                        tmp.delete()
                        if (!saved.ok)
                            throw IllegalStateException(saved.detail)
                        NativeStore.logDownload(this@MainActivity,
                            saved.name, "", saved.size)
                        result = JSONObject().put("ok", true)
                            .put("name", saved.name)
                            .put("path", "Download/" + saved.name)
                            .put("sha256", got)
                            .put("ts", System.currentTimeMillis())
                        done = true
                    }
                    if (!done) throw IllegalStateException("terlalu banyak pengalihan")
                } catch (e: Exception) {
                    tmp.delete()
                    result.put("detail", e.message ?: e.javaClass.simpleName)
                        .put("ts", System.currentTimeMillis())
                }
                NativeStore.putSingleton(this@MainActivity,
                    "updateDownload", result)
                runOnUiThread {
                    Notify.post(this@MainActivity, Notify.CHANNEL_AKUN,
                        7100, "Pembaruan Muse Team",
                        if (result.optBoolean("ok"))
                            "Checksum cocok, berkas di folder Download. Pasang manual."
                        else "Unduh/verifikasi gagal: " +
                            result.optString("detail"),
                        Intent(this@MainActivity, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                    emitNativeEvent("updateDownload")
                }
            }.start()
            return JSONObject().put("pending", true)
                .put("name", safeName).toString()
        }

        @JavascriptInterface
        fun openAccount(accountId: String) {
            runOnUiThread { this@MainActivity.openAccount(accountId) }
        }

        /** Daftar akun dari UI (id/nama/tidur) untuk strip tab akun di
         *  AccountActivity: panel berjalan di proses slot sendiri dan
         *  tidak bisa membaca localStorage UI, jadi UI menyinkronkannya
         *  ke NativeStore bersama tiap save(). */
        @JavascriptInterface
        fun syncAccountTabs(json: String) {
            try {
                val arr = JSONArray(json)
                val out = JSONArray()
                val seen = mutableSetOf<String>()
                for (i in 0 until minOf(arr.length(), 200)) {
                    val item = arr.optJSONObject(i) ?: continue
                    val id = SlotPool.canonical(item.optString("id"))
                    if (!seen.add(id)) continue
                    out.put(JSONObject()
                        .put("id", id)
                        .put("name", item.optString("name").trim().take(80))
                        .put("sleep", item.optBoolean("sleep", false)))
                }
                NativeStore.putSingleton(this@MainActivity, "account-tabs",
                    JSONObject().put("accounts", out)
                        .put("ts", System.currentTimeMillis()))
            } catch (e: Exception) {
                CrashLog.record(this@MainActivity, "utama", "syncAccountTabs", e)
            }
        }

        @JavascriptInterface
        fun saveExport(base64: String, fileName: String, mimeType: String) {
            runOnUiThread {
                try {
                    saveToDownloads(Base64.decode(base64, Base64.DEFAULT), fileName, mimeType)
                } catch (e: Exception) { toastExport(false) }
            }
        }

        @JavascriptInterface
        fun getNativeState(): String = NativeStore.stateJson(this@MainActivity).toString()

        /** Ekspor sesi: buka tiap panel akun berurutan (proses slotnya
         *  sendiri) untuk membaca cookie domain login; hasil dikumpulkan
         *  di NativeStore lalu diambil UI untuk dienkripsi kata sandi.
         *  UI memanggil getSessionExport(requestId) sampai ready=true;
         *  pengambilan menghapus salinan plaintext lokal. */
        @JavascriptInterface
        fun collectSessions(idsJson: String): String {
            val ids = try {
                val arr = JSONArray(idsJson)
                (0 until arr.length()).map { SlotPool.canonical(arr.optString(it)) }
                    .filter { it.isNotBlank() }.distinct()
            } catch (e: Exception) { emptyList() }
            val requestId = "ses-" + UUID.randomUUID().toString().take(12)
            NativeStore.putSingleton(this@MainActivity, "sessionOp", JSONObject()
                .put("requestId", requestId).put("kind", "export")
                .put("total", ids.size).put("done", 0).put("ready", ids.isEmpty())
                .put("ts", System.currentTimeMillis()))
            runOnUiThread {
                ids.forEachIndexed { index, accountId ->
                    handler.postDelayed({
                        openAccount(accountId, Bundle().apply {
                            putString("sessionOp", "export")
                            putString("sessionRequestId", requestId)
                        })
                        if (index == ids.size - 1) handler.postDelayed({
                            val op = NativeStore.getSingleton(this@MainActivity, "sessionOp")
                            if (op?.optString("requestId") == requestId) {
                                op.put("ready", true).put("done", ids.size)
                                NativeStore.putSingleton(this@MainActivity, "sessionOp", op)
                            }
                            emitNativeEvent("session")
                        }, 2500)
                    }, index * 3000L)
                }
            }
            return JSONObject().put("requestId", requestId).put("total", ids.size).toString()
        }

        @JavascriptInterface
        fun getSessionExport(requestId: String): String {
            val op = NativeStore.getSingleton(this@MainActivity, "sessionOp")
            if (op == null || op.optString("requestId") != requestId ||
                op.optString("kind") != "export")
                return JSONObject().put("ready", false).toString()
            if (!op.optBoolean("ready"))
                return JSONObject().put("ready", false).toString()
            val accounts = JSONArray()
            NativeStore.listItems(this@MainActivity, "session-export")
                .filter { it.optString("requestId") == requestId }
                .forEach { item ->
                    accounts.put(JSONObject()
                        .put("accountId", item.optString("accountId"))
                        .put("cookies", item.optJSONArray("cookies") ?: JSONArray()))
                    NativeStore.removeItem(this@MainActivity, "session-export",
                        item.optString("id"))
                }
            NativeStore.removeItem(this@MainActivity, "meta", "sessionOp")
            return JSONObject().put("ready", true).put("accounts", accounts).toString()
        }

        /** Impor sesi: cookie hasil dekripsi UI ditulis ke antrean
         *  pemulihan per akun; panel akun (proses slotnya) memasangnya
         *  ke CookieManager-nya lalu menghapus salinan plaintext. */
        @JavascriptInterface
        fun restoreSessions(sessionsJson: String): String {
            val sessions = try { JSONArray(sessionsJson) } catch (e: Exception) { JSONArray() }
            val requestId = "ses-" + UUID.randomUUID().toString().take(12)
            val ids = mutableListOf<String>()
            for (i in 0 until sessions.length()) {
                val item = sessions.optJSONObject(i) ?: continue
                val accountId = SlotPool.canonical(item.optString("accountId"))
                if (accountId.isBlank()) continue
                ids.add(accountId)
                NativeStore.putItem(this@MainActivity, "session-restore", accountId,
                    JSONObject().put("id", accountId).put("requestId", requestId)
                        .put("accountId", accountId)
                        .put("cookies", item.optJSONArray("cookies") ?: JSONArray())
                        .put("ts", System.currentTimeMillis()))
            }
            NativeStore.putSingleton(this@MainActivity, "sessionOp", JSONObject()
                .put("requestId", requestId).put("kind", "import")
                .put("total", ids.size).put("done", 0).put("ready", ids.isEmpty())
                .put("ts", System.currentTimeMillis()))
            runOnUiThread {
                ids.forEachIndexed { index, accountId ->
                    handler.postDelayed({
                        openAccount(accountId, Bundle().apply {
                            putString("sessionOp", "import")
                            putString("sessionRequestId", requestId)
                        })
                        if (index == ids.size - 1) handler.postDelayed({
                            val op = NativeStore.getSingleton(this@MainActivity, "sessionOp")
                            if (op?.optString("requestId") == requestId) {
                                op.put("ready", true).put("done", ids.size)
                                NativeStore.putSingleton(this@MainActivity, "sessionOp", op)
                            }
                            emitNativeEvent("session")
                        }, 2500)
                    }, index * 3000L)
                }
            }
            return JSONObject().put("requestId", requestId)
                .put("total", ids.size).toString()
        }

        @JavascriptInterface
        fun getSessionRestore(requestId: String): String {
            val op = NativeStore.getSingleton(this@MainActivity, "sessionOp")
            if (op == null || op.optString("requestId") != requestId ||
                op.optString("kind") != "import")
                return JSONObject().put("ready", false).toString()
            val ready = op.optBoolean("ready")
            val restored = if (ready) op.optInt("total") else 0
            if (ready) NativeStore.removeItem(this@MainActivity, "meta", "sessionOp")
            return JSONObject().put("ready", ready)
                .put("restored", restored).toString()
        }

        /** Bangunkan semua akun: notifikasi per akun berjeda; ketuk membuka
         *  panel akun (probe berjalan saat panel dimuat). */
        @JavascriptInterface
        fun wakeAll(idsJson: String) {
            runOnUiThread {
                ensureNotificationPermission()
                val ids = try {
                    val arr = JSONArray(idsJson)
                    (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                } catch (e: Exception) { emptyList() }
                ids.map { SlotPool.canonical(it) }.forEachIndexed { index, accountId ->
                    handler.postDelayed({
                        val slot = SlotPool.acquire(this@MainActivity, accountId)
                        val open = if (slot != null)
                            Intent(this@MainActivity, SlotPool.activityClass(slot))
                                .putExtra("accountId", accountId).putExtra("slot", slot)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        else null
                        Notify.post(this@MainActivity, Notify.CHANNEL_AKUN,
                            1000 + accountId.hashCode().mod(100000),
                            "Akun $accountId dibangunkan",
                            if (slot != null) "Ketuk untuk membuka panel akun dan memperbarui status."
                            else "50 slot akun aktif penuh — tidurkan akun lain dulu.",
                            open)
                        if (index == ids.size - 1) emitNativeEvent("wake")
                    }, index * 1500L)
                }
                if (ids.isEmpty()) emitNativeEvent("wake")
            }
        }

        /** Probe token semua akun BERURUTAN: satu panel pada satu waktu,
         *  jeda aman antar-akun agar renderer tidak berebut memori
         *  (pelajaran crash transfer v0.4.4). Panel menutup sendiri
         *  sesudah probe; hasil tersimpan di probes + status tokenProbe. */
        @JavascriptInterface
        fun probeTokens(idsJson: String) {
            runOnUiThread {
                val prev = NativeStore.getSingleton(this@MainActivity, "tokenProbe")
                if (prev?.optBoolean("running") == true &&
                    System.currentTimeMillis() - prev.optLong("startedAt") < 10 * 60_000) {
                    emitNativeEvent("tokenProbe"); return@runOnUiThread
                }
                val ids = try {
                    val arr = JSONArray(idsJson)
                    (0 until arr.length()).map { SlotPool.canonical(arr.optString(it)) }
                        .filter { it.isNotBlank() }.distinct()
                } catch (e: Exception) { emptyList() }
                if (ids.isEmpty()) { emitNativeEvent("tokenProbe"); return@runOnUiThread }
                val startedAt = System.currentTimeMillis()
                fun step(index: Int) {
                    if (index >= ids.size) {
                        NativeStore.putSingleton(this@MainActivity, "tokenProbe", JSONObject()
                            .put("running", false).put("current", "")
                            .put("done", ids.size).put("total", ids.size)
                            .put("startedAt", startedAt)
                            .put("finishedAt", System.currentTimeMillis()))
                        emitNativeEvent("tokenProbe")
                        return
                    }
                    val accountId = ids[index]
                    NativeStore.putSingleton(this@MainActivity, "tokenProbe", JSONObject()
                        .put("running", true).put("current", accountId)
                        .put("done", index).put("total", ids.size)
                        .put("startedAt", startedAt).put("finishedAt", 0))
                    emitNativeEvent("tokenProbe")
                    openAccount(accountId, Bundle().apply {
                        putBoolean("tokenProbe", true) })
                    // Panel probe menutup sendiri <=28 dtk (termasuk
                    // membuka Settings -> General -> Usage); akun berikut
                    // hanya dibuka sesudah jeda ini (satu-satu, aman).
                    handler.postDelayed({ step(index + 1) }, 30000)
                }
                step(0)
            }
        }

        /** Antrean kirim terverifikasi. UI hanya memanggil ini SETELAH
         *  konfirmasi Nova; panel akun mengirim + memverifikasi. */
        @JavascriptInterface
        fun enqueueSend(rawAccountId: String, text: String, kind: String) {
            val accountId = SlotPool.canonical(rawAccountId)
            runOnUiThread {
                if (accountId.isBlank() || text.isBlank()) return@runOnUiThread
                // Konfirmasi atas jadwal yang menunggu: pakai ulang itemnya
                // supaya tidak ada duplikat "menunggu-konfirmasi" tertinggal.
                val waiting = NativeStore.listItems(this@MainActivity, "queue")
                    .firstOrNull { it.optString("accountId") == accountId &&
                        it.optString("text") == text &&
                        it.optString("status") == "menunggu-konfirmasi" }
                val id = waiting?.optString("id")
                    ?: ("q-" + UUID.randomUUID().toString().take(12))
                val capped = if (text.length > 60_000) {
                    Toast.makeText(this@MainActivity,
                        "Teks dipotong ke 60.000 karakter agar panel tidak crash",
                        Toast.LENGTH_LONG).show()
                    text.take(60_000)
                } else text
                NativeStore.putItem(this@MainActivity, "queue", id, JSONObject()
                    .put("id", id).put("accountId", accountId).put("text", capped)
                    .put("kind", kind.ifBlank { "kirim" }).put("status", "antre")
                    .put("ts", System.currentTimeMillis()))
                // Pangkas riwayat antrean selesai: simpan 60 terakhir.
                val done = NativeStore.listItems(this@MainActivity, "queue")
                    .filter { val st = it.optString("status")
                        st.startsWith("terkirim") || st.startsWith("gagal") }
                if (done.size > 60) done.take(done.size - 60).forEach {
                    NativeStore.removeItem(this@MainActivity, "queue",
                        it.optString("id")) }
                emitNativeEvent("queue")
                openAccount(accountId)
            }
        }

        /** Jadwal beralarm: saat berbunyi masuk antrean menunggu konfirmasi,
         *  tidak mengirim sendiri. */
        @JavascriptInterface
        fun scheduleSend(id: String, epochMs: Long, rawAccountId: String, text: String) {
            val accountId = SlotPool.canonical(rawAccountId)
            runOnUiThread {
                ensureNotificationPermission()
                val scheduleId = id.ifBlank { "s-" + UUID.randomUUID().toString().take(12) }
                val queueId = "q-$scheduleId"
                NativeStore.putItem(this@MainActivity, "queue", queueId, JSONObject()
                    .put("id", queueId).put("accountId", accountId).put("text", text)
                    .put("kind", "jadwal").put("status", "terjadwal")
                    .put("ts", System.currentTimeMillis()))
                val exact = Scheduler.arm(this@MainActivity, scheduleId,
                    epochMs.coerceAtLeast(System.currentTimeMillis() + 1000))
                NativeStore.putItem(this@MainActivity, "schedules", scheduleId, JSONObject()
                    .put("id", scheduleId).put("queueId", queueId)
                    .put("accountId", accountId).put("text", text)
                    .put("epochMs", epochMs).put("exact", exact)
                    .put("ts", System.currentTimeMillis()))
                if (!exact) Toast.makeText(this@MainActivity,
                    "Izin alarm exact belum diberikan — jadwal dipasang inexact. " +
                        "Aktifkan di Pengaturan > Aplikasi > Muse Team > Alarm & pengingat.",
                    Toast.LENGTH_LONG).show()
                emitNativeEvent("schedule")
            }
        }

        @JavascriptInterface
        fun cancelSchedule(id: String) {
            runOnUiThread {
                Scheduler.cancel(this@MainActivity, id)
                val schedule = NativeStore.getItem(this@MainActivity, "schedules", id)
                NativeStore.removeItem(this@MainActivity, "schedules", id)
                val queueId = schedule?.optString("queueId", "q-$id") ?: "q-$id"
                NativeStore.getItem(this@MainActivity, "queue", queueId)?.let { item ->
                    item.put("status", "dibatalkan")
                    NativeStore.putItem(this@MainActivity, "queue", queueId, item)
                }
                emitNativeEvent("schedule")
            }
        }

        /** Klik kartu keputusan hanya atas pilihan pengguna dari UI. */
        @JavascriptInterface
        fun decide(decisionId: String, choice: String) {
            runOnUiThread {
                val item = NativeStore.getItem(this@MainActivity, "decisions", decisionId)
                    ?: return@runOnUiThread
                val accountId = item.optString("accountId")
                emitNativeEvent("decision")
                openAccount(accountId, Bundle().apply {
                    putString("decisionId", decisionId)
                    putString("choice", choice)
                })
            }
        }

        @JavascriptInterface
        fun startVpn(configText: String, type: String) {
            runOnUiThread {
                val prepare = TeamVpn.start(this@MainActivity, configText, type)
                if (prepare != null) {
                    try { vpnPermissionLauncher.launch(prepare) }
                    catch (e: Exception) {
                        TeamVpn.onPermissionResult(this@MainActivity, false)
                    }
                }
                emitNativeEvent("vpn")
            }
        }

        @JavascriptInterface
        fun stopVpn() {
            TeamVpn.stop(this@MainActivity)
            emitNativeEvent("vpn")
        }

        @JavascriptInterface
        fun checkIp() {
            TeamVpn.checkIp(this@MainActivity) { emitNativeEvent("ip") }
        }

        /** Proxy per akun diterapkan di proses slot akun saat panel dibuka
         *  (ProxyController bersifat per proses); kosong = tanpa proxy. */
        @JavascriptInterface
        fun setAccountProxy(rawAccountId: String, proxyUrl: String) {
            val accountId = SlotPool.canonical(rawAccountId)
            runOnUiThread {
                if (proxyUrl.isBlank())
                    NativeStore.removeItem(this@MainActivity, "proxies", accountId)
                else NativeStore.putItem(this@MainActivity, "proxies", accountId, JSONObject()
                    .put("accountId", accountId).put("proxyUrl", proxyUrl.trim())
                    .put("ts", System.currentTimeMillis()))
                Toast.makeText(this@MainActivity,
                    if (proxyUrl.isBlank()) "Proxy akun $accountId dihapus"
                    else "Proxy akun $accountId disimpan — berlaku saat panel akun dibuka ulang",
                    Toast.LENGTH_LONG).show()
                emitNativeEvent("proxy")
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::wv.isInitialized && wv.canGoBack()) wv.goBack()
        else super.onBackPressed()
    }
}

/** Penugasan slot proses 1..50 yang konsisten per accountId (v0.6.5:
 *  naik dari 30 agar akun ke-31..50 juga bisa aktif; proses slot hanya
 *  berjalan saat panel akunnya dibuka, akun terdaftar tanpa batas). */
object SlotPool {
    const val MAX_ACTIVE = 50
    /** Id kanonis tunggal per akun: UI panel memakai "akun-<id>",
     *  antrean/broadcast memakai "<id>" mentah. Tanpa kanonikalisasi
     *  keduanya menjadi suffix storage WebView berbeda -> sesi login
     *  terpisah dan pengguna tampak harus login ulang. Bentuk
     *  "akun-<id>" dipertahankan agar storage login lama tetap terbaca. */
    fun canonical(raw: String): String {
        val id = raw.trim().removePrefix("akun-").ifBlank { "utama" }
        return "akun-$id"
    }
    private const val PREFS = "slot-pool"

    // Penugasan slot kini di NativeStore (berkas per akun) karena strip
    // tab akun berpindah panel dari proses slot, dan SharedPreferences
    // tidak aman ditulis multi-proses. Penugasan lama di prefs tetap
    // diadopsi (migrasi) agar akun tidak berpindah slot tanpa perlu.
    private fun legacyAssignments(ctx: Context): Map<String, Int> = try {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.entries
            .mapNotNull { (k, v) ->
                (v as? Int)?.takeIf { it in 1..MAX_ACTIVE }?.let { k to it } }
            .toMap()
    } catch (e: Exception) { emptyMap() }

    private fun fileAssignments(ctx: Context): Map<String, Int> =
        NativeStore.listItems(ctx, "slots").mapNotNull { item ->
            val id = item.optString("accountId")
            val slot = item.optInt("slot", 0)
            if (id.isNotBlank() && slot in 1..MAX_ACTIVE) id to slot else null
        }.toMap()

    /** Semua penugasan yang diketahui (berkas menang atas prefs lama). */
    fun assigned(ctx: Context): Map<String, Int> =
        legacyAssignments(ctx) + fileAssignments(ctx)

    /** Slot terblokir bila proses slotnya masih hidup tetapi terikat
     *  akun lain (suffix WebView proses itu sudah terkunci ke akun
     *  tersebut; memakai slotnya untuk akun lain hanya menghasilkan
     *  panel bentrok). Pemilik dicatat AccountActivity saat panel
     *  dibuat; proses yang sudah mati tidak memblokir. */
    private fun liveForeignOwners(ctx: Context, accountId: String): Set<Int> {
        val owners = NativeStore.listItems(ctx, "slot-owners")
        if (owners.isEmpty()) return emptySet()
        val running = try {
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
                ?.runningAppProcesses.orEmpty()
        } catch (e: Exception) { emptyList() }
        if (running.isEmpty()) return emptySet()
        return owners.mapNotNull { owner ->
            val slot = owner.optInt("slot", 0)
            if (slot !in 1..MAX_ACTIVE) return@mapNotNull null
            if (owner.optString("accountId") == accountId) return@mapNotNull null
            val pid = owner.optInt("pid", -1)
            val alive = running.any { it.pid == pid &&
                it.processName.endsWith(":akun$slot") }
            if (alive) slot else null
        }.toSet()
    }

    @Synchronized
    fun acquire(ctx: Context, accountId: String): Int? {
        val blocked = liveForeignOwners(ctx, accountId)
        val files = fileAssignments(ctx)
        val legacy = legacyAssignments(ctx)
        val current = files[accountId] ?: legacy[accountId]
        if (current != null && current !in blocked) {
            if (files[accountId] != current) writeAssignment(ctx, accountId, current)
            return current
        }
        // Slot lama terblokir proses akun lain yang masih hidup, atau
        // belum ada penugasan: pilih slot bebas lain (penugasan berkas
        // diperbarui; sesi login tidak hilang karena suffix = accountId,
        // bukan nomor slot).
        // Gabung nilai berkas DAN prefs lama secara terpisah: akun yang
        // berpindah slot (berkas != prefs lama) memblokir kedua nomornya
        // sampai prefs lamanya dibersihkan saat release.
        val usedByOthers = files.filterKeys { it != accountId }.values.toSet() +
            legacy.filterKeys { it != accountId }.values.toSet() + blocked
        val preferred = (accountId.hashCode() and Int.MAX_VALUE) % MAX_ACTIVE + 1
        val candidates = (listOf(preferred) + (1..MAX_ACTIVE)).distinct()
        for (slot in candidates) {
            if (slot in usedByOthers) continue
            val ts = writeAssignment(ctx, accountId, slot)
            // Balapan antar-proses memilih slot sama: yang menulis lebih
            // akhir mengalah dan mencoba slot berikutnya.
            val clash = NativeStore.listItems(ctx, "slots").any { other ->
                other.optString("accountId") != accountId &&
                    other.optInt("slot", 0) == slot &&
                    (other.optLong("ts") < ts ||
                        (other.optLong("ts") == ts &&
                            other.optString("accountId") < accountId)) }
            if (!clash) return slot
            NativeStore.removeItem(ctx, "slots", accountId)
        }
        return null
    }

    private fun writeAssignment(ctx: Context, accountId: String, slot: Int): Long {
        val ts = System.currentTimeMillis()
        NativeStore.putItem(ctx, "slots", accountId, JSONObject()
            .put("id", accountId).put("accountId", accountId)
            .put("slot", slot).put("ts", ts))
        return ts
    }

    fun release(ctx: Context, accountId: String) {
        NativeStore.removeItem(ctx, "slots", accountId)
        // Hanya dipanggil dari proses utama (Bridge.releaseSlot), jadi
        // membersihkan prefs lama di sini aman dari tulis multi-proses.
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(accountId).commit()
        } catch (e: Exception) { /* berkas sudah dilepas; prefs menyusul */ }
    }

    fun activityClass(slot: Int): Class<out AccountActivity> = when (slot) {
        1 -> AccountActivity1::class.java
        2 -> AccountActivity2::class.java
        3 -> AccountActivity3::class.java
        4 -> AccountActivity4::class.java
        5 -> AccountActivity5::class.java
        6 -> AccountActivity6::class.java
        7 -> AccountActivity7::class.java
        8 -> AccountActivity8::class.java
        9 -> AccountActivity9::class.java
        10 -> AccountActivity10::class.java
        11 -> AccountActivity11::class.java
        12 -> AccountActivity12::class.java
        13 -> AccountActivity13::class.java
        14 -> AccountActivity14::class.java
        15 -> AccountActivity15::class.java
        16 -> AccountActivity16::class.java
        17 -> AccountActivity17::class.java
        18 -> AccountActivity18::class.java
        19 -> AccountActivity19::class.java
        20 -> AccountActivity20::class.java
        21 -> AccountActivity21::class.java
        22 -> AccountActivity22::class.java
        23 -> AccountActivity23::class.java
        24 -> AccountActivity24::class.java
        25 -> AccountActivity25::class.java
        26 -> AccountActivity26::class.java
        27 -> AccountActivity27::class.java
        28 -> AccountActivity28::class.java
        29 -> AccountActivity29::class.java
        30 -> AccountActivity30::class.java
        31 -> AccountActivity31::class.java
        32 -> AccountActivity32::class.java
        33 -> AccountActivity33::class.java
        34 -> AccountActivity34::class.java
        35 -> AccountActivity35::class.java
        36 -> AccountActivity36::class.java
        37 -> AccountActivity37::class.java
        38 -> AccountActivity38::class.java
        39 -> AccountActivity39::class.java
        40 -> AccountActivity40::class.java
        41 -> AccountActivity41::class.java
        42 -> AccountActivity42::class.java
        43 -> AccountActivity43::class.java
        44 -> AccountActivity44::class.java
        45 -> AccountActivity45::class.java
        46 -> AccountActivity46::class.java
        47 -> AccountActivity47::class.java
        48 -> AccountActivity48::class.java
        49 -> AccountActivity49::class.java
        50 -> AccountActivity50::class.java
        else -> AccountActivity1::class.java
    }
}
