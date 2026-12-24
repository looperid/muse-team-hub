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
import android.content.Intent
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*

class MainActivity : Activity() {
    private lateinit var wv: WebView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        wv = WebView(this)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.webViewClient = WebViewClient()
        wv.webChromeClient = WebChromeClient()
        // Tombol "buka panel" di UI web memanggil window.open(muse.ai):
        // arahkan ke AccountActivity slot proses terpisah, bukan jendela kosong.
        wv.addJavascriptInterface(object {
            @JavascriptInterface
            fun openAccount(accountId: String) {
                runOnUiThread { this@MainActivity.openAccount(accountId) }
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
        wv.loadUrl("file:///android_asset/web/index.html")
        setContentView(wv)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::wv.isInitialized && wv.canGoBack()) wv.goBack()
        else super.onBackPressed()
    }

    fun openAccount(accountId: String) {
        val slot = SlotPool.acquire(this, accountId)
        if (slot == null) {
            Toast.makeText(this, "30 slot akun aktif penuh — tidurkan akun lain dulu",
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

open class AccountActivity : Activity() {
    private lateinit var wv: WebView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val id = intent.getStringExtra("accountId") ?: "akun-utama"
        WebView.setDataDirectorySuffix(id) // isolasi cookie/storage per akun
        wv = WebView(this)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true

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

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress.isIndeterminate = false
                progress.progress = newProgress
                if (newProgress >= 100) progress.visibility = View.GONE
            }
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?,
                                       favicon: android.graphics.Bitmap?) {
                progress.visibility = View.VISIBLE
                status.visibility = View.VISIBLE
                status.text = "Memuat muse.ai…"
                retry.visibility = View.GONE
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                progress.visibility = View.GONE
                status.visibility = View.GONE
            }
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?,
                                         error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    progress.visibility = View.GONE
                    status.visibility = View.VISIBLE
                    status.text = "Gagal memuat muse.ai. Periksa koneksi internet/VPN, lalu coba lagi." +
                        (error?.description?.let { "
($it)" } ?: "")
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::wv.isInitialized && wv.canGoBack()) wv.goBack()
        else super.onBackPressed()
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
