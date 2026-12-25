package id.nova.museteam
// Panel akun muse.ai per proses slot (:akun1..:akun30), cookie/storage
// terisolasi per accountId. Login manual oleh pengguna.
// v0.2.0: probe status baca-saja, deteksi kartu keputusan, antrean kirim
// terverifikasi (hanya item berstatus "antre" yang sudah dikonfirmasi Nova
// di UI), permission selektif per origin, popup login model tab, proxy
// per akun (ProxyController per proses), log unduhan nyata.
import android.Manifest
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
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
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.Executors

open class AccountActivity : ComponentActivity() {
    private lateinit var accountId: String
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
            offscreenPreRaster = true
            userAgentString = userAgentString
                .replace("; wv)", ")")
                .replace("Version/4.0 ", "")
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        view.addJavascriptInterface(AccountBridge(), "AndroidAccount")
        view.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            try {
                val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
                val req = DownloadManager.Request(Uri.parse(url))
                    .setMimeType(mimeType)
                    .addRequestHeader("User-Agent", userAgent)
                    .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
                    .setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                NativeStore.logDownload(this, name, accountId, contentLength)
            } catch (e: Exception) {
                Toast.makeText(this, "Unduhan gagal / Download failed", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun webViewClient(isMain: Boolean): WebViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?,
                                              request: WebResourceRequest?): Boolean {
            val uri = request?.url ?: return false
            if (uri.scheme == "http" || uri.scheme == "https") return false
            return try { startActivity(Intent(Intent.ACTION_VIEW, uri)); true }
            catch (e: Exception) { true }
        }
        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            if (isMain) { progressBar.visibility = View.VISIBLE; errorBox.visibility = View.GONE
                statusText.text = "Memuat muse.ai…" }
        }
        override fun onPageFinished(view: WebView?, url: String?) {
            if (isMain) { progressBar.visibility = View.GONE; statusText.text = "muse.ai" }
            CookieManager.getInstance().flush()
            if (isMain && view != null && (url?.contains("muse.ai") == true)) {
                mainLoaded = true
                // SPA butuh waktu render; probe + proses antrean sesudahnya.
                handler.postDelayed({ probe(view); processQueue(); processDecision() }, 2500)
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
            // Renderer crash: jangan biarkan layar hitam; tampilkan pemulihan.
            if (isMain) showError("Proses tampilan berhenti. Tekan Muat ulang untuk memulihkan panel akun.")
            return true
        }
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
    private fun addTab(label: String, webView: WebView, select: Boolean) {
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
        tabs.add(Tab(label, webView, button))
        tabBar.addView(button)
        contentBox.addView(webView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (select) selectTab(tabs.size - 1) else refreshTabLabels()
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
        tab.webView.destroy()
        CookieManager.getInstance().flush()
        selectTab(0)
        // Popup login selesai ditutup: probe ulang status akun.
        handler.postDelayed({ tabs.firstOrNull()?.let { probe(it.webView) } }, 1200)
    }

    private fun refreshTabLabels() {
        tabs.forEachIndexed { i, tab ->
            val host = try { Uri.parse(tab.webView.url ?: "").host } catch (e: Exception) { null }
            val name = if (i == 0) "Akun: $accountId" else (host ?: tab.label)
            tab.button.text = (if (i == activeTab) "● " else "") + name +
                if (i > 0) "  (tahan: tutup)" else ""
        }
    }

    // ---------- probe + keputusan (baca saja) ----------
    private fun probe(view: WebView) {
        view.evaluateJavascript(PageScripts.PROBE_JS) { raw ->
            try {
                val jsonText = JSONTokener(raw ?: "null").nextValue() as? String
                    ?: return@evaluateJavascript
                val result = JSONObject(jsonText)
                if (result.has("error")) return@evaluateJavascript
                val ts = System.currentTimeMillis()
                NativeStore.putItem(this, "probes", accountId, JSONObject()
                    .put("accountId", accountId)
                    .put("loggedIn", if (result.isNull("loggedIn")) JSONObject.NULL
                        else result.optBoolean("loggedIn"))
                    .put("quotaPct", if (result.isNull("quotaPct")) JSONObject.NULL
                        else result.optDouble("quotaPct"))
                    .put("quotaText", result.optString("quotaText", "belum terbaca"))
                    .put("weeklyPct", if (result.isNull("weeklyPct")) JSONObject.NULL else result.optDouble("weeklyPct"))
                    .put("weeklyText", result.optString("weeklyText", ""))
                    .put("redeemPct", if (result.isNull("redeemPct")) JSONObject.NULL else result.optDouble("redeemPct"))
                    .put("redeemText", result.optString("redeemText", ""))
                    .put("avatar", result.optString("avatar", ""))
                    .put("plan", result.optString("plan", ""))
                    .put("ts", ts))
                val found = result.optJSONArray("decisions")
                if (found != null) for (i in 0 until found.length()) {
                    val text = found.optJSONObject(i)?.optString("text") ?: continue
                    if (text.isBlank()) continue
                    val id = "dec-" + (accountId + "|" + text).hashCode()
                        .toString().replace("-", "m")
                    // Kartu yang sama tidak menimpa status keputusan lama.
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
            } catch (e: Exception) { /* probe gagal: state lama tetap, ts jujur */ }
        }
    }

    // ---------- antrean kirim terverifikasi ----------
    private fun processQueue() {
        if (sendingQueueId != null || !mainLoaded) return
        val next = NativeStore.listItems(this, "queue")
            .firstOrNull { it.optString("accountId") == accountId &&
                it.optString("status") == "antre" } ?: return
        sendingQueueId = next.optString("id")
        next.put("status", "mengirim")
        NativeStore.putItem(this, "queue", sendingQueueId!!, next)
        selectTab(0)
        tabs[0].webView.evaluateJavascript(
            PageScripts.sendJs(sendingQueueId!!, next.optString("text")), null)
        // Pengaman: JS tidak membalas dalam 20 detik -> tandai gagal jujur.
        val guardId = sendingQueueId
        handler.postDelayed({
            if (sendingQueueId == guardId && guardId != null)
                finishSend(guardId, false, "tidak ada balasan verifikasi dari halaman")
        }, 20000)
    }

    private fun finishSend(queueId: String, ok: Boolean, detail: String) {
        val item = NativeStore.getItem(this, "queue", queueId) ?: return
        item.put("status", if (ok) "terkirim-terverifikasi" else "gagal: $detail")
        item.put("doneTs", System.currentTimeMillis())
        NativeStore.putItem(this, "queue", queueId, item)
        if (sendingQueueId == queueId) sendingQueueId = null
        handler.postDelayed({
            tabs.firstOrNull()?.let { probe(it.webView) }
            processQueue()
        }, 1500)
    }

    // ---------- keputusan atas pilihan pengguna ----------
    private var pendingDecision: Pair<String, Boolean>? = null
    private fun processDecision() {
        val pending = pendingDecision ?: return
        if (!mainLoaded) return
        pendingDecision = null
        val (decisionId, allow) = pending
        val item = NativeStore.getItem(this, "decisions", decisionId) ?: return
        item.put("status", if (allow) "mengklik-izinkan" else "mengklik-tolak")
        NativeStore.putItem(this, "decisions", decisionId, item)
        selectTab(0)
        tabs[0].webView.evaluateJavascript(
            PageScripts.decideJs(decisionId, item.optString("text"), allow), null)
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
        fun onSendResult(queueId: String, ok: Boolean, detail: String) {
            runOnUiThread { finishSend(queueId, ok, detail) }
        }
        @JavascriptInterface
        fun onDecideResult(decisionId: String, ok: Boolean, detail: String) {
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
        if (proxyUrl.isBlank() ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            load.run(); return
        }
        try {
            val config = ProxyConfig.Builder().addProxyRule(proxyUrl).build()
            var loaded = false
            val once = Runnable { if (!loaded) { loaded = true; load.run() } }
            ProxyController.getInstance().setProxyOverride(
                config, Executors.newSingleThreadExecutor()) {
                handler.post(once)
            }
            handler.postDelayed(once, 3000) // jangan gantung bila callback hilang
        } catch (e: Exception) {
            Toast.makeText(this, "Proxy akun tidak valid: $proxyUrl",
                Toast.LENGTH_LONG).show()
            load.run()
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        accountId = SlotPool.canonical(intent.getStringExtra("accountId") ?: "akun-utama")
        WebView.setDataDirectorySuffix(accountId) // isolasi cookie/storage per akun
        readDecisionExtra(intent)

        // Header menyerupai aplikasi Muse: avatar inisial, nama akun,
        // status, tombol kembali + muat ulang. Latar terang (anti hitam).
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val avatar = TextView(this).apply {
            text = accountId.removePrefix("akun-").take(1).uppercase().ifBlank { "M" }
            setTextColor(Color.WHITE); textSize = 18f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.rgb(13, 148, 136)) }
            layoutParams = LinearLayout.LayoutParams(px(42), px(42))
        }
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@AccountActivity).apply {
                text = accountId.replaceFirstChar { it.uppercase() }
                setTextColor(Color.rgb(17, 24, 39)); textSize = 17f
                typeface = Typeface.DEFAULT_BOLD })
            statusText = TextView(this@AccountActivity).apply {
                text = "muse.ai"; setTextColor(Color.rgb(107, 114, 128)); textSize = 12f }
            addView(statusText)
        }
        fun headerButton(label: String, action: () -> Unit) = Button(this).apply {
            text = label; setTextColor(Color.rgb(17, 24, 39))
            setBackgroundColor(Color.TRANSPARENT); textSize = 18f
            layoutParams = LinearLayout.LayoutParams(px(48), px(48))
            setOnClickListener { action() }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE); setPadding(px(12), px(8), px(4), px(8))
            addView(avatar)
            addView(Space(this@AccountActivity).apply {
                layoutParams = LinearLayout.LayoutParams(px(10), 1) })
            addView(titleBox)
            addView(headerButton("‹") { onBackPressed() })
            addView(headerButton("⟳") {
                errorBox.visibility = View.GONE
                tabs.getOrNull(activeTab)?.webView?.reload() })
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE }
        tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.WHITE) }
        val tabScroll = HorizontalScrollView(this).apply {
            setBackgroundColor(Color.WHITE); addView(tabBar) }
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
                    tabs.firstOrNull()?.webView?.loadUrl("https://muse.ai") } })
            addView(Button(this@AccountActivity).apply {
                text = "Hapus cache lalu muat ulang"
                setOnClickListener {
                    errorBox.visibility = View.GONE
                    tabs.forEach { it.webView.clearCache(true) }
                    tabs.firstOrNull()?.webView?.loadUrl("https://muse.ai") } })
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.WHITE)
            val column = LinearLayout(this@AccountActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(header)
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
        addTab("Akun: $accountId", main, select = true)
        setContentView(root)
        applyProxyThenLoad(main) // login manual oleh pengguna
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
        readDecisionExtra(intent)
        handler.postDelayed({ processQueue(); processDecision() }, 800)
    }

    private val cookieFlush = object : Runnable {
        override fun run() {
            CookieManager.getInstance().flush()
            handler.postDelayed(this, 15000)
        }
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(cookieFlush)
        handler.postDelayed(cookieFlush, 15000)
        if (mainLoaded) handler.postDelayed({
            tabs.firstOrNull()?.let { probe(it.webView) }
            processQueue(); processDecision()
        }, 1000)
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onStop() {
        handler.removeCallbacks(cookieFlush)
        CookieManager.getInstance().flush()
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(cookieFlush)
        CookieManager.getInstance().flush()
        tabs.forEach { it.webView.destroy() }
        tabs.clear()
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

// 30 subclass slot proses (manifest :akun1..:akun30).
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
