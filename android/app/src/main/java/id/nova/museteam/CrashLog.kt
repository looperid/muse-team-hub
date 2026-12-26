package id.nova.museteam
// Log crash lokal v0.4.3: stack trace terakhir disimpan di perangkat
// (filesDir/crash-log.txt + ringkasan native-state) agar crash pindah
// akun bisa didiagnosis dari bukti, bukan tebakan. Tidak dikirim ke mana
// pun; handler bawaan tetap dijalankan sesudah pencatatan.
import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

object CrashLog {
    @Volatile private var installed = false

    fun install(ctx: Context, label: String) {
        if (installed) return
        installed = true
        val appCtx = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { record(appCtx, label, thread.name, error) } catch (_: Exception) {}
            previous?.uncaughtException(thread, error)
        }
    }

    fun record(ctx: Context, label: String, where: String, error: Throwable) {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val entry = "\n=== ${System.currentTimeMillis()} $label [$where] ===\n" +
            sw.toString().take(8000)
        val file = File(ctx.filesDir, "crash-log.txt")
        val old = if (file.exists()) file.readText() else ""
        file.writeText((old + entry).takeLast(60000))
        NativeStore.putSingleton(ctx, "crash", JSONObject()
            .put("ts", System.currentTimeMillis()).put("label", label)
            .put("where", where)
            .put("message", (error.message ?: error.javaClass.simpleName).take(300)))
    }
}
