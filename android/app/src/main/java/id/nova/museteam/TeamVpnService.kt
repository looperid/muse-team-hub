package id.nova.museteam
// Tunnel WireGuard asli: impor .conf pengguna, simpan terenkripsi
// (Android Keystore), jalankan lewat VpnService + backend WireGuard Go.
// Android hanya mengizinkan SATU VPN sistem aktif: bila VPN lain menyala,
// trafik aplikasi otomatis lewat VPN itu dan tunnel ini tidak ditumpuk.
// VPN tidak menjamin akses wilayah/fitur dan tidak mengubah kuota akun.
import android.net.VpnService
import android.content.Intent

class TeamVpnService : VpnService() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // TODO native: parse .conf terpilih, Builder().addAddress/addRoute/
        // addDnsServer, establish(), lalu jalankan backend WireGuard pada fd.
        return START_STICKY
    }
    override fun onDestroy() { /* tutup tunnel */ super.onDestroy() }
}
