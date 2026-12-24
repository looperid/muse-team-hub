package id.nova.museteam
// Kerangka orisinal Muse Team (Android). Menu sama dengan prototipe web:
// Akun Tim, MCP/Papan Tugas, Skill, Ruang Obrolan, Broadcast, Preset Prompt,
// Jadwal Kirim, Analitik, VPN & Proxy, Pengaturan.
// Tiap akun dibuka di AccountActivity pada proses terpisah (pool proses di
// manifest) dengan WebView data-directory suffix = id akun, sehingga cookie/
// storage terisolasi dan banyak akun aktif bersamaan (tanpa batas 15 slot
// struktural: akun baru memakai proses pool yang bebas, akun tidur melepasnya).
// Login dilakukan pengguna sendiri; aplikasi TIDAK mengotomasi login/kirim/
// persetujuan atas nama akun.
import android.app.Activity
import android.content.Intent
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
            if (menus[i]=="Akun Tim") startActivity(Intent(this, AccountActivity::class.java)
                .putExtra("accountId","akun-utama"))
            else Toast.makeText(this, menus[i]+" — lihat prototipe web", Toast.LENGTH_SHORT).show()
        }
        setContentView(list)
    }
}

class AccountActivity : Activity() {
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
