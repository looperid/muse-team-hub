package id.nova.museteam
// v0.7.1 keep-alive opt-in jujur (prinsip Muse Deck 0.5.5, implementasi
// orisinal): mati bawaan, hanya menyala atas toggle Nova di Pengaturan.
// Menjaga proses aplikasi tetap hidup di latar dengan notifikasi permanen
// + aksi Stop. TIDAK ada auto-approve: keputusan tetap klik Nova.
// Force-stop tetap membunuh layanan ini.
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class KeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, KeepAliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Keep-alive Muse Team",
                    NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Muse Team keep-alive menyala")
            .setContentText("Panel/antrean dijaga hidup di latar. Keputusan tetap klik Nova — tanpa auto-approve.")
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)
        return START_STICKY
    }

    companion object {
        const val CHANNEL = "keepalive"
        const val NOTIF_ID = 7100
        const val ACTION_STOP = "id.nova.museteam.KEEPALIVE_STOP"
        fun set(ctx: Context, on: Boolean) {
            val i = Intent(ctx, KeepAliveService::class.java)
            try {
                if (on) {
                    if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
                    else ctx.startService(i)
                } else ctx.stopService(i)
            } catch (e: Exception) { /* gagal start tidak boleh crash UI */ }
        }
    }
}
