package id.nova.museteam
// VPN native v0.2.0.
// WireGuard: tunnel asli lewat library resmi com.wireguard.android:tunnel
// (GoBackend). Izin VPN sistem diminta ke pengguna (VpnService.prepare),
// config .conf hanya di memori selama proses hidup — TIDAK disimpan
// plaintext (berisi private key).
// OpenVPN: BELUM dibundel. Library yang tersedia (ics-openvpn) berlisensi
// GPLv2 dan besar (native OpenVPN + UI profil); memasukkannya mengubah
// lisensi aplikasi dan ukuran APK secara signifikan, jadi antarmuka
// startVpn(type="openvpn") disiapkan tetapi menjawab jujur
// "tidak-didukung" sampai Nova memutuskan soal lisensi/ukuran.
// Android hanya mengizinkan SATU VPN sistem aktif.
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

object TeamVpn {
    @Volatile var onStateChanged: ((String, String) -> Unit)? = null
    private var backend: GoBackend? = null
    private var pendingConfigText: String? = null
    /* Tahap 0 generation counter: hasil async basi tidak membalik rute. */
    private val generation = AtomicInteger(0)

    private val tunnel = object : Tunnel {
        override fun getName(): String = "muse-team"
        override fun onStateChange(newState: Tunnel.State) {
            // Status akhir ditetapkan pemanggil setState; callback ini
            // hanya meneruskan perubahan dari backend.
        }
    }

    private fun setState(ctx: Context, state: String, detail: String) {
        NativeStore.putSingleton(ctx, "vpn", JSONObject()
            .put("state", state).put("detail", detail)
            .put("gen", generation.get())
            .put("ts", System.currentTimeMillis()))
        onStateChanged?.invoke(state, detail)
    }


    /* Tahap 0 parser whitelist WireGuard: tolak kunci berbahaya
       (PostUp/Table/SaveConfig/dll), batas 64KB, kunci base64 32 byte,
       endpoint/CIDR ketat. Galat hanya nama kunci, tidak pernah nilai. */
    private fun validateWireGuard(configText: String): String? {
        if (configText.toByteArray(Charsets.UTF_8).size > 65536) return "berkas >64KB"
        val allow = mapOf(
            "interface" to setOf("privatekey", "address", "dns", "listenport", "mtu"),
            "peer" to setOf("publickey", "presharedkey", "allowedips", "endpoint", "persistentkeepalive"))
        var section = ""
        val kv = mutableMapOf<String, String>()
        for (raw in configText.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            val sec = Regex("""^\[([A-Za-z]+)\]$""").matchEntire(line)
            if (sec != null) {
                section = sec.groupValues[1].lowercase()
                if (section !in allow) return "bagian WireGuard ditolak: ${sec.groupValues[1]}"
                continue
            }
            val eq = line.indexOf('=')
            if (eq < 0) return "baris WireGuard tanpa = ditolak"
            val key = line.substring(0, eq).trim()
            if (section.isEmpty() || key.lowercase() !in allow.getValue(section))
                return "kunci WireGuard ditolak: $key"
            kv["$section.${key.lowercase()}"] = line.substring(eq + 1).trim()
        }
        fun keyOk(v: String?): Boolean = try {
            v != null && Regex("""^[A-Za-z0-9+/]{43}=$""").matches(v) &&
                Base64.getDecoder().decode(v).size == 32
        } catch (e: Exception) { false }
        if (!keyOk(kv["interface.privatekey"])) return "PrivateKey WireGuard tidak valid"
        if (!keyOk(kv["peer.publickey"])) return "PublicKey WireGuard tidak valid"
        val psk = kv["peer.presharedkey"]
        if (psk != null && !keyOk(psk)) return "PresharedKey WireGuard tidak valid"
        val ep = kv["peer.endpoint"] ?: ""
        val epm = Regex("""^(\[[0-9A-Fa-f:]+\]|[A-Za-z0-9._-]+):(\d{1,5})$""").matchEntire(ep)
        if (epm == null || epm.groupValues[2].toInt() !in 1..65535)
            return "Endpoint WireGuard tidak valid"
        fun cidrOk(v: String?): Boolean = v != null && v.split(',').all { c ->
            val m = Regex("""^([0-9]{1,3}(?:\.[0-9]{1,3}){3}|[0-9A-Fa-f:]+)/(\d{1,3})$""")
                .matchEntire(c.trim())
            m != null && m.groupValues[2].toInt() <= if (m.groupValues[1].contains(':')) 128 else 32
        }
        if (!cidrOk(kv["peer.allowedips"])) return "AllowedIPs WireGuard tidak valid"
        val addr = kv["interface.address"]
        if (addr != null && !cidrOk(addr)) return "Address WireGuard tidak valid"
        return null
    }

    /**
     * Mulai VPN. Mengembalikan Intent izin VPN sistem bila pengguna harus
     * menyetujui dulu (pemanggil meluncurkannya, lalu memanggil
     * [onPermissionResult]); null bila langsung diproses/ditolak jujur.
     */
    fun start(ctx: Context, configText: String, type: String): Intent? {
        generation.incrementAndGet()
        val kind = type.lowercase()
        if (kind == "openvpn" || kind == "ovpn") {
            val looksOvpn = configText.contains("remote ") || configText.contains("client")
            setState(ctx, "blocked",
                if (looksOvpn) "Config OpenVPN terbaca, tetapi tunnel OpenVPN belum " +
                    "dibundel (library ics-openvpn GPLv2 + native besar). " +
                    "Gunakan WireGuard (.conf) atau proxy per akun."
                else "Config tidak terlihat seperti .ovpn dan tunnel OpenVPN " +
                    "belum dibundel (library GPLv2 besar). Gunakan WireGuard/proxy.")
            return null
        }
        if (kind != "wireguard" && kind != "wg" && kind.isNotBlank()) {
            setState(ctx, "blocked", "Tipe VPN tidak dikenal — fail-closed, tidak jatuh ke langsung")
            return null
        }
        // Whitelist dulu, lalu parser library; galat tanpa nilai secret.
        val rejected = validateWireGuard(configText)
        if (rejected != null) {
            setState(ctx, "blocked", "Konfigurasi ditolak demi keamanan: $rejected")
            return null
        }
        try {
            Config.parse(ByteArrayInputStream(configText.toByteArray(Charsets.UTF_8)))
        } catch (e: Exception) {
            setState(ctx, "blocked", "Config WireGuard tidak valid (detail disembunyikan demi keamanan)")
            return null
        }
        pendingConfigText = configText
        val prepare = VpnService.prepare(ctx)
        if (prepare != null) {
            setState(ctx, "menyiapkan", "Menunggu izin VPN sistem dari pengguna")
            return prepare
        }
        launchTunnel(ctx)
        return null
    }

    fun onPermissionResult(ctx: Context, granted: Boolean) {
        if (!granted) {
            pendingConfigText = null
            setState(ctx, "blocked", "Izin VPN sistem ditolak pengguna — fail-closed")
            return
        }
        launchTunnel(ctx)
    }

    private fun launchTunnel(ctx: Context) {
        val configText = pendingConfigText
        if (configText.isNullOrBlank()) {
            setState(ctx, "blocked", "Tidak ada config WireGuard menunggu — fail-closed")
            return
        }
        val gen = generation.get()
        setState(ctx, "menyiapkan", "Menyalakan tunnel WireGuard… (belum terbukti IP berubah)")
        thread(name = "wg-start") {
            try {
                val config = Config.parse(
                    ByteArrayInputStream(configText.toByteArray(Charsets.UTF_8)))
                val be = backend ?: GoBackend(ctx.applicationContext).also { backend = it }
                be.setState(tunnel, Tunnel.State.UP, config)
                if (gen != generation.get()) {
                    /* Generasi basi (Nova sudah mematikan/mengganti rute):
                       jangan hidupkan kembali status/tunnel lama. */
                    try { be.setState(tunnel, Tunnel.State.DOWN, null) } catch (_: Exception) {}
                    return@thread
                }
                pendingConfigText = null
                setState(ctx, "menyala",
                    "Tunnel WireGuard menyala (backend ${be.version}); ON hijau hanya sesudah IP terbukti berubah")
            } catch (e: Exception) {
                if (gen == generation.get())
                    setState(ctx, "blocked", "Tunnel WireGuard gagal — fail-closed, tidak jatuh ke langsung")
            }
        }
    }

    fun stop(ctx: Context) {
        generation.incrementAndGet()
        pendingConfigText = null
        thread(name = "wg-stop") {
            try {
                backend?.setState(tunnel, Tunnel.State.DOWN, null)
                setState(ctx, "mati", "Tunnel dimatikan")
            } catch (e: Exception) {
                setState(ctx, "blocked", "Gagal mematikan tunnel — status tidak diklaim mati")
            }
        }
    }

    /** Cek IP publik; disimpan sebagai before (VPN mati) / after (menyala). */
    fun checkIp(ctx: Context, onDone: (String) -> Unit) {
        val gen = generation.get()
        thread(name = "cek-ip") {
            val ip = try {
                val conn = URL("https://api.ipify.org?format=json")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                val body = conn.inputStream.bufferedReader().readText()
                JSONObject(body).optString("ip", "")
            } catch (e: Exception) { "" }
            if (gen != generation.get()) { onDone(ip); return@thread }
            val vpnState = NativeStore.getSingleton(ctx, "vpn")
                ?.optString("state", "mati") ?: "mati"
            val stored = NativeStore.getSingleton(ctx, "ip") ?: JSONObject()
            if (ip.isNotBlank()) {
                if (vpnState == "menyala") {
                    stored.put("after", ip)
                    val before = stored.optString("before", "")
                    if (before.isNotBlank() && before == ip)
                        setState(ctx, "blocked",
                            "IP sama sebelum/sesudah — rute tidak terbukti, fail-closed")
                } else stored.put("before", ip)
                stored.put("ts", System.currentTimeMillis())
                NativeStore.putSingleton(ctx, "ip", stored)
            }
            onDone(ip)
        }
    }
}
