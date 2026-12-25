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
import kotlin.concurrent.thread

object TeamVpn {
    @Volatile var onStateChanged: ((String, String) -> Unit)? = null
    private var backend: GoBackend? = null
    private var pendingConfigText: String? = null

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
            .put("ts", System.currentTimeMillis()))
        onStateChanged?.invoke(state, detail)
    }

    /**
     * Mulai VPN. Mengembalikan Intent izin VPN sistem bila pengguna harus
     * menyetujui dulu (pemanggil meluncurkannya, lalu memanggil
     * [onPermissionResult]); null bila langsung diproses/ditolak jujur.
     */
    fun start(ctx: Context, configText: String, type: String): Intent? {
        val kind = type.lowercase()
        if (kind == "openvpn" || kind == "ovpn") {
            val looksOvpn = configText.contains("remote ") || configText.contains("client")
            setState(ctx, "tidak-didukung",
                if (looksOvpn) "Config OpenVPN terbaca, tetapi tunnel OpenVPN belum " +
                    "dibundel (library ics-openvpn GPLv2 + native besar). " +
                    "Gunakan WireGuard (.conf) atau proxy per akun."
                else "Config tidak terlihat seperti .ovpn dan tunnel OpenVPN " +
                    "belum dibundel (library GPLv2 besar). Gunakan WireGuard/proxy.")
            return null
        }
        if (kind != "wireguard" && kind != "wg" && kind.isNotBlank()) {
            setState(ctx, "gagal", "Tipe VPN tidak dikenal: $type")
            return null
        }
        // Validasi config dulu supaya galat format jelas sebelum izin sistem.
        try {
            Config.parse(ByteArrayInputStream(configText.toByteArray(Charsets.UTF_8)))
        } catch (e: Exception) {
            setState(ctx, "gagal", "Config WireGuard tidak valid: ${e.message}")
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
            setState(ctx, "gagal", "Izin VPN sistem ditolak pengguna")
            return
        }
        launchTunnel(ctx)
    }

    private fun launchTunnel(ctx: Context) {
        val configText = pendingConfigText
        if (configText.isNullOrBlank()) {
            setState(ctx, "gagal", "Tidak ada config WireGuard menunggu")
            return
        }
        setState(ctx, "menyiapkan", "Menyalakan tunnel WireGuard…")
        thread(name = "wg-start") {
            try {
                val config = Config.parse(
                    ByteArrayInputStream(configText.toByteArray(Charsets.UTF_8)))
                val be = backend ?: GoBackend(ctx.applicationContext).also { backend = it }
                be.setState(tunnel, Tunnel.State.UP, config)
                pendingConfigText = null
                setState(ctx, "menyala",
                    "Tunnel WireGuard menyala (backend ${be.version})")
            } catch (e: Exception) {
                setState(ctx, "gagal", "Tunnel WireGuard gagal: ${e.message}")
            }
        }
    }

    fun stop(ctx: Context) {
        pendingConfigText = null
        thread(name = "wg-stop") {
            try {
                backend?.setState(tunnel, Tunnel.State.DOWN, null)
                setState(ctx, "mati", "Tunnel dimatikan")
            } catch (e: Exception) {
                setState(ctx, "gagal", "Gagal mematikan tunnel: ${e.message}")
            }
        }
    }

    /** Cek IP publik; disimpan sebagai before (VPN mati) / after (menyala). */
    fun checkIp(ctx: Context, onDone: (String) -> Unit) {
        thread(name = "cek-ip") {
            val ip = try {
                val conn = URL("https://api.ipify.org?format=json")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                val body = conn.inputStream.bufferedReader().readText()
                JSONObject(body).optString("ip", "")
            } catch (e: Exception) { "" }
            val vpnState = NativeStore.getSingleton(ctx, "vpn")
                ?.optString("state", "mati") ?: "mati"
            val stored = NativeStore.getSingleton(ctx, "ip") ?: JSONObject()
            if (ip.isNotBlank()) {
                if (vpnState == "menyala") stored.put("after", ip)
                else stored.put("before", ip)
                stored.put("ts", System.currentTimeMillis())
                NativeStore.putSingleton(ctx, "ip", stored)
            }
            onDone(ip)
        }
    }
}
