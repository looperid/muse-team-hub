package id.nova.museteam
// Jadwal kirim beralarm (P1): alarm exact memasukkan pesan ke antrean
// berstatus "menunggu-konfirmasi" + notifikasi. TIDAK PERNAH mengirim
// sendiri — pengiriman hanya setelah Nova mengonfirmasi di UI
// (enqueueSend). BootReceiver memasang ulang alarm setelah restart.
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONObject

object Scheduler {
    fun pendingIntent(ctx: Context, id: String): PendingIntent {
        val intent = Intent(ctx, ScheduleReceiver::class.java)
            .setAction("id.nova.museteam.JADWAL_KIRIM")
            .putExtra("scheduleId", id)
        return PendingIntent.getBroadcast(ctx, id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Pasang alarm; kembalikan true bila exact, false bila inexact. */
    fun arm(ctx: Context, id: String, epochMs: Long): Boolean {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pendingIntent(ctx, id)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            am.canScheduleExactAlarms()
        return try {
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, epochMs, pi)
                true
            } else {
                // Izin alarm exact belum diberikan: alarm inexact tetap
                // dipasang dan UI diberi tahu lewat field exact=false.
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, epochMs, pi)
                false
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, epochMs, pi)
            false
        }
    }

    fun cancel(ctx: Context, id: String) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pendingIntent(ctx, id))
    }

    /** Alarm berbunyi / jadwal lewat saat boot: masuk antrean menunggu konfirmasi. */
    fun fire(ctx: Context, scheduleId: String) {
        val schedule = NativeStore.getItem(ctx, "schedules", scheduleId) ?: return
        NativeStore.removeItem(ctx, "schedules", scheduleId)
        val queueId = schedule.optString("queueId", scheduleId)
        val existing = NativeStore.getItem(ctx, "queue", queueId)
        val item = (existing ?: JSONObject()
            .put("id", queueId)
            .put("accountId", schedule.optString("accountId"))
            .put("text", schedule.optString("text"))
            .put("kind", "jadwal")
            .put("ts", System.currentTimeMillis()))
            .put("status", "menunggu-konfirmasi")
        NativeStore.putItem(ctx, "queue", queueId, item)
        // REORDER_TO_FRONT (bukan CLEAR_TOP): Beranda dibawa ke depan di
        // task yang sama tanpa menghancurkan panel akun yang terbuka
        // sebagai tab di stack.
        val open = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        Notify.post(ctx, Notify.CHANNEL_JADWAL, scheduleId.hashCode(),
            "Jadwal kirim menunggu konfirmasi",
            "Akun ${schedule.optString("accountId")}: " +
                schedule.optString("text").take(120) +
                "\nBuka Muse Team untuk mengonfirmasi pengiriman.",
            open)
    }
}

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent?) {
        val id = intent?.getStringExtra("scheduleId") ?: return
        Scheduler.fire(ctx, id)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val now = System.currentTimeMillis()
        NativeStore.listItems(ctx, "schedules").forEach { s ->
            val id = s.optString("id")
            val epochMs = s.optLong("epochMs")
            if (epochMs <= now) Scheduler.fire(ctx, id)
            else Scheduler.arm(ctx, id, epochMs)
        }
    }
}
