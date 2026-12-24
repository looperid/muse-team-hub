package id.nova.museteam
// Kerangka orisinal Muse Team (Android). Menu sama dengan prototipe web:
// Akun Tim, MCP/Papan Tugas, Skill, Ruang Obrolan, Broadcast, Preset Prompt,
// Jadwal Kirim, Analitik, VPN & Proxy, Pengaturan.
// Pool 30 proses akun (:akun1..:akun30 di manifest): hingga 30 akun aktif
// bersamaan, tiap akun WebView data-directory suffix = id akun sehingga
// cookie/storage terisolasi. Akun terdaftar tanpa batas; SlotPool memberi
// slot bebas secara konsisten per accountId, akun tidur melepas slotnya.
// Batas nyata berikutnya adalah RAM perangkat.
// Login dilakukan pengguna sendiri; aplikasi TIDAK mengotomasi login/kirim/
// persetujuan atas nama akun.
import android.app.Activity
import android.app.DownloadManager
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.URLUtil
import android.content.Intent
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.app.Dialog
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebSettings
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.net.Uri
import android.webkit.ValueCallback
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.*

class MainActivity : ComponentActivity() {
    private lateinit var wv: WebView
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingExport: Pair<ByteArray, String>? = null

    // Android 9 (API 28) belum punya MediaStore Downloads: pengguna memilih
    // lokasi simpan lewat SAF CreateDocument.
    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = pendingExport; pendingExport = null
        val uri = result.data?.data
        if (result.resultCode != RESULT_OK || uri == null || pending == null) {
            if (pending != null) toastExport(false)
            return@registerForActivityResult
        }
        toastExport(try {
            contentResolver.openOutputStream(uri)?.use { it.write(pending.first) } != null
        } catch (e: Exception) { false })
    }

    // WebView tidak membuka pemilih berkas sendiri: hasil ACTION_OPEN_DOCUMENT
    // diteruskan ke <input type=file> (impor .conf/.ovpn/.txt, skill, data).
    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = fileChooserCallback
        fileChooserCallback = null
        if (result.resultCode != RESULT_OK) {
            callback?.onReceiveValue(null)
            return@registerForActivityResult
        }
        val data = result.data
        val uris = mutableListOf<Uri>()
        data?.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(uris::add)
        }
        if (uris.isEmpty()) data?.data?.let(uris::add)
        callback?.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        wv = WebView(this)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.webViewClient = WebViewClient()
        wv.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView?, callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = callback
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    // Ekstensi .conf/.ovpn sering tidak punya MIME terdaftar di
                    // Android; */* menjaga berkas tetap bisa
                    // dipilih, validasi isi dilakukan UI web.
                    type = "*/*"
                    // Jangan batasi EXTRA_MIME_TYPES: provider berkas memberi
                    // MIME tak konsisten untuk .conf/.ovpn sehingga berkas bisa
                    // tampil abu-abu; isi berkas divalidasi UI web setelah dipilih.
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE,
                        params?.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                }
                return try {
                    fileChooserLauncher.launch(intent)
                    true
                } catch (e: Exception) {
                    fileChooserCallback = null
                    callback?.onReceiveValue(null)
                    Toast.makeText(this@MainActivity,
                        "Pemilih berkas tidak tersedia / File picker unavailable",
                        Toast.LENGTH_LONG).show()
                    false
                }
            }
        }
        // Tombol "buka panel" di UI web memanggil window.open(muse.ai):
        // arahkan ke AccountActivity slot proses terpisah, bukan jendela kosong.
        wv.addJavascriptInterface(object {
            @JavascriptInterface
            private fun toastExport(ok: Boolean) {
        Toast.makeText(this@MainActivity,
            if (ok) "Ekspor tersimpan di folder Download / Export saved to Downloads"
            else "Ekspor gagal disimpan / Export could not be saved",
            Toast.LENGTH_LONG).show()
    }

    private fun saveToDownloads(bytes: ByteArray, fileName: String, mimeType: String) {
        if (bytes.isEmpty()) { toastExport(false); return }
        val safeName = fileName.substringAfterLast('/').ifBlank { "muse-team-data.json" }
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

    fun openAccount(accountId: String) {
                runOnUiThread { this@MainActivity.openAccount(accountId) }
            }
            // Ekspor JSON tim dari UI web (blob tidak bisa diunduh WebView).
            @JavascriptInterface
            fun saveExport(base64: String, fileName: String, mimeType: String) {
                runOnUiThread {
                    try {
                        saveToDownloads(Base64.decode(base64, Base64.DEFAULT),
                            fileName, mimeType)
                    } catch (e: Exception) { toastExport(false) }
                }
            }
        }, "AndroidTeam")
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                view?.evaluateJavascript(
                    "window.open=function(u,n){if(u&&u.indexOf('muse.ai')>=0)" +
                    "{var f=(u.split('#')[1]||'');AndroidTeam.openAccount(n&&n!='_blank'?n:(f.indexOf('akun-')==0?f:'akun-utama'));return null;}" +
                    "return null;};", null)
            }
        }
        // Unduhan lain: blob/data diambil isinya lewat fetch di halaman lalu
        // dikirim ke jembatan saveExport; http(s) diserahkan ke DownloadManager.
        wv.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
            when {
                url.startsWith("blob:") || url.startsWith("data:") ->
                    wv.evaluateJavascript(
                        "(async()=>{try{const r=await fetch(" + org.json.JSONObject.quote(url) +
                        ");const buf=new Uint8Array(await r.arrayBuffer());let bin='';" +
                        "buf.forEach(c=>bin+=String.fromCharCode(c));" +
                        "AndroidTeam.saveExport(btoa(bin)," + org.json.JSONObject.quote(name) +
                        "," + org.json.JSONObject.quote(mimeType ?: "application/octet-stream") +
                        ")}catch(e){AndroidTeam.saveExport('','','')}})()", null)
                url.startsWith("http") -> try {
                    val req = DownloadManager.Request(Uri.parse(url))
                        .setNotificationVisibility(
                            DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(
                            Environment.DIRECTORY_DOWNLOADS, name)
                    (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                    toastExport(true)
                } catch (e: Exception) { toastExport(false) }
                else -> toastExport(false)
            }
        }
        wv.loadUrl("file:///android_asset/web/index.html")
        setContentView(wv)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::wv.isInitialized && wv.canGoBack()) wv.goBack()
        else super.onBackPressed()
    }

    private fun toastExport(ok: Boolean) {
        Toast.makeText(this@MainActivity,
            if (ok) "Ekspor tersimpan di folder Download / Export saved to Downloads"
            else "Ekspor gagal disimpan / Export could not be saved",
            Toast.LENGTH_LONG).show()
    }

    private fun saveToDownloads(bytes: ByteArray, fileName: String, mimeType: String) {
        if (bytes.isEmpty()) { toastExport(false); return }
        val safeName = fileName.substringAfterLast('/').ifBlank { "muse-team-data.json" }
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

    fun openAccount(accountId: String) {
        val slot = SlotPool.acquire(this, accountId)
        if (slot == null) {
            Toast.makeText(this@MainActivity, "30 slot akun aktif penuh — tidurkan akun lain dulu",
                Toast.LENGTH_LONG).show()
            return
        }
        startActivity(Intent(this, SlotPool.activityClass(slot))
            .putExtra("accountId", accountId).putExtra("slot", slot))
    }
}

/** Penugasan slot proses 1..30 yang konsisten per accountId.
 *  Slot tersimpan di SharedPreferences; akun tidur (release) melepasnya. */
object SlotPool {
    const val MAX_ACTIVE = 30
    private const val PREFS = "slot-pool"

    fun acquire(ctx: Context, accountId: String): Int? {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getInt(accountId, 0).takeIf { it in 1..MAX_ACTIVE }?.let { return it }
        val used = prefs.all.values.filterIsInstance<Int>().toSet()
        val preferred = (accountId.hashCode() and Int.MAX_VALUE) % MAX_ACTIVE + 1
        val slot = (listOf(preferred) + (1..MAX_ACTIVE)).firstOrNull { it !in used }
            ?: return null
        prefs.edit().putInt(accountId, slot).apply()
        return slot
    }

    fun release(ctx: Context, accountId: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(accountId).apply()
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
        else -> AccountActivity1::class.java
    }
}

open class AccountActivity : ComponentActivity() {
    private lateinit var wv: WebView
    private var popupWebView: WebView? = null
    private var popupDialog: Dialog? = null
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null

    private fun showAccountFileChooser(callback: ValueCallback<Array<Uri>>?,
                                       params: WebChromeClient.FileChooserParams?): Boolean {
        fileChooserCallback?.onReceiveValue(null)
        fileChooserCallback = callback
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE,
                params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
        }
        return try {
            fileChooserLauncher.launch(intent); true
        } catch (e: Exception) {
            fileChooserCallback = null
            callback?.onReceiveValue(null)
            Toast.makeText(this@AccountActivity,
                "Pemilih berkas tidak tersedia / File picker unavailable",
                Toast.LENGTH_LONG).show()
            false
        }
    }

    // Login Muse/Google/Meta gagal di WebView bawaan karena UA memuat
    // penanda "; wv", cookie pihak ketiga mati, dan popup OAuth tidak
    // punya jendela. Samakan perilaku panel dengan Chrome Android modern
    // tanpa mengotomasi login: pengguna tetap masuk sendiri.
    @Suppress("DEPRECATION")
    private fun configureAccountWebView(view: WebView) {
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
            userAgentString = userAgentString
                .replace("; wv)", ")")
                .replace("Version/4.0 ", "")
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        view.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
                val req = DownloadManager.Request(Uri.parse(url))
                    .setMimeType(mimeType)
                    .addRequestHeader("User-Agent", userAgent)
                    .addRequestHeader("Cookie",
                        CookieManager.getInstance().getCookie(url) ?: "")
                    .setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            } catch (e: Exception) {
                Toast.makeText(this@AccountActivity, "Unduhan gagal / Download failed",
                    Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun accountWebViewClient(): WebViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?,
                                              request: WebResourceRequest?): Boolean {
            val uri = request?.url ?: return false
            if (uri.scheme == "http" || uri.scheme == "https") return false
            return try {
                startActivity(Intent(Intent.ACTION_VIEW, uri)); true
            } catch (e: Exception) { true }
        }
        override fun onPageFinished(view: WebView?, url: String?) {
            CookieManager.getInstance().flush()
        }
    }

    private fun closePopup() {
        val dialog = popupDialog; popupDialog = null
        dialog?.dismiss()
        popupWebView?.destroy(); popupWebView = null
        CookieManager.getInstance().flush()
    }

    private fun accountChromeClient(onProgress: ((Int) -> Unit)? = null): WebChromeClient =
        object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView?,
                                           callback: ValueCallback<Array<Uri>>?,
                                           params: FileChooserParams?): Boolean =
                showAccountFileChooser(callback, params)
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onProgress?.invoke(newProgress)
            }
            override fun onPermissionRequest(request: PermissionRequest?) {
                request?.grant(request.resources)
            }
            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: android.webkit.GeolocationPermissions.Callback?) {
                callback?.invoke(origin, true, false)
            }
            // Popup OAuth/login (Google/Meta/Muse): jendela anak berbagi
            // cookie/storage akun yang sama, bukan dibuang diam-diam.
            override fun onCreateWindow(view: WebView?, isDialog: Boolean,
                                        isUserGesture: Boolean,
                                        resultMsg: Message?): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport
                    ?: return false
                val popup = WebView(this@AccountActivity)
                configureAccountWebView(popup)
                popup.webViewClient = accountWebViewClient()
                popup.webChromeClient = accountChromeClient()
                val close = Button(this@AccountActivity).apply {
                    text = "Tutup / Close"
                    setOnClickListener { closePopup() }
                }
                val root = FrameLayout(this@AccountActivity)
                root.addView(popup, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT))
                root.addView(close, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
                popupWebView = popup
                popupDialog = Dialog(this@AccountActivity,
                    android.R.style.Theme_Material_NoActionBar).apply {
                    setContentView(root)
                    window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT)
                    setOnDismissListener {
                        if (popupDialog === this) {
                            popupDialog = null
                            popupWebView?.destroy(); popupWebView = null
                        }
                        CookieManager.getInstance().flush()
                    }
                    show()
                }
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }
            override fun onCloseWindow(window: WebView?) { closePopup() }
        }

    // Choose File di panel akun (mis. unggah lampiran di muse.ai) juga
    // harus bisa browsing berkas HP, sama seperti layar utama.
    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = fileChooserCallback
        fileChooserCallback = null
        if (result.resultCode != RESULT_OK) {
            callback?.onReceiveValue(null)
            return@registerForActivityResult
        }
        val data = result.data
        val uris = mutableListOf<Uri>()
        data?.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(uris::add)
        }
        if (uris.isEmpty()) data?.data?.let(uris::add)
        callback?.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val id = intent.getStringExtra("accountId") ?: "akun-utama"
        WebView.setDataDirectorySuffix(id) // isolasi cookie/storage per akun
        wv = WebView(this)
        configureAccountWebView(wv)

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.isIndeterminate = true
        val status = TextView(this)
        status.gravity = Gravity.CENTER
        status.text = "Memuat muse.ai…"
        val retry = Button(this)
        retry.text = "Coba lagi"
        retry.visibility = View.GONE
        retry.setOnClickListener {
            retry.visibility = View.GONE
            status.visibility = View.VISIBLE
            status.text = "Memuat muse.ai…"
            progress.visibility = View.VISIBLE
            wv.reload()
        }
        val overlay = LinearLayout(this)
        overlay.orientation = LinearLayout.VERTICAL
        overlay.gravity = Gravity.CENTER
        overlay.addView(progress)
        overlay.addView(status)
        overlay.addView(retry)

        wv.webChromeClient = accountChromeClient { newProgress ->
            progress.isIndeterminate = false
            progress.progress = newProgress
            if (newProgress >= 100) progress.visibility = View.GONE
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?,
                                       favicon: android.graphics.Bitmap?) {
                progress.visibility = View.VISIBLE
                status.visibility = View.VISIBLE
                status.text = "Memuat muse.ai…"
                retry.visibility = View.GONE
            }
            override fun shouldOverrideUrlLoading(view: WebView?,
                                                  request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                if (uri.scheme == "http" || uri.scheme == "https") return false
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri)); true
                } catch (e: Exception) { true }
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                progress.visibility = View.GONE
                status.visibility = View.GONE
                CookieManager.getInstance().flush()
            }
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?,
                                         error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    progress.visibility = View.GONE
                    status.visibility = View.VISIBLE
                    status.text = "Gagal memuat muse.ai. Periksa koneksi internet/VPN, lalu coba lagi." +
                        (error?.description?.let { "\n($it)" } ?: "")
                    retry.visibility = View.VISIBLE
                }
            }
        }

        val root = FrameLayout(this)
        root.addView(wv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(overlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP))
        wv.loadUrl("https://muse.ai") // login manual oleh pengguna
        setContentView(root)
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        closePopup()
        if (::wv.isInitialized) wv.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            popupWebView?.canGoBack() == true -> popupWebView?.goBack()
            popupDialog != null -> closePopup()
            ::wv.isInitialized && wv.canGoBack() -> wv.goBack()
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
