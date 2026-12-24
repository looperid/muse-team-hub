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
import android.webkit.WebView
import android.widget.*

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val menus = listOf("Akun Tim","MCP / Papan Tugas","Skill","Ruang Obrolan",
            "Broadcast","Preset Prompt","Jadwal Kirim","Analitik","VPN & Proxy","Pengaturan")
        val list = ListView(this)
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, menus)
        list.setOnItemClickListener { _,_,i,_ ->
            if (menus[i]=="Akun Tim") openAccount("akun-utama")
            else Toast.makeText(this, menus[i]+" — lihat prototipe web", Toast.LENGTH_SHORT).show()
        }
        list.setOnItemLongClickListener { _,_,i,_ ->
            if (menus[i]=="Akun Tim") {
                SlotPool.release(this, "akun-utama")
                Toast.makeText(this, "Akun utama tidur, slot dilepas", Toast.LENGTH_SHORT).show()
                true
            } else false
        }
        setContentView(list)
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
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val id = intent.getStringExtra("accountId") ?: "akun-utama"
        WebView.setDataDirectorySuffix(id) // isolasi cookie/storage per akun
        val wv = WebView(this)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.loadUrl("https://muse.ai") // login manual oleh pengguna
        setContentView(wv)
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
