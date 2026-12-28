package id.nova.museteam
// Unduhan akun v0.6.3: blob/data tidak bisa diberikan ke DownloadManager
// (melempar IllegalArgument -> "Download failed"), dan URL CDN bertanda
// tangan sering butuh cookie host-nya sendiri + Referer, bukan hanya
// cookie muse.ai. Berkas disimpan streaming ke MediaStore Downloads
// lalu divalidasi (ukuran + magic bytes video) sebelum dinyatakan
// berhasil, supaya yang dibagikan ke WhatsApp benar-benar video valid,
// bukan halaman error HTML berlabel .mp4.
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

object Downloader {
    data class Result(val ok: Boolean, val name: String, val size: Long,
                      val detail: String)

    fun sanitizeName(raw: String, mime: String?): String {
        var name = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001f<>:\"/\\\\|?*]"), "_")
            .trim().trim('.')
        if (name.isBlank() || name == "download" || name == "blob")
            name = "muse-team-" + System.currentTimeMillis()
        val ext = extensionForMime(mime)
        val current = name.substringAfterLast('.', "").lowercase()
        // Nama tanpa ekstensi / ekstensi generik: lengkapi dari MIME agar
        // WhatsApp mengenali berkas sebagai video.
        if (ext != null && (current.isBlank() || current == name.lowercase() ||
                current in listOf("bin", "octet-stream", "tmp", "part")))
            name = name.substringBeforeLast('.', name) + "." + ext
        return name.take(180)
    }

    fun extensionForMime(mime: String?): String? = when (
        mime?.substringBefore(';')?.trim()?.lowercase()) {
        "video/mp4" -> "mp4"; "video/webm" -> "webm"
        "video/quicktime" -> "mov"; "video/x-matroska" -> "mkv"
        "audio/mpeg" -> "mp3"; "audio/mp4", "audio/x-m4a" -> "m4a"
        "audio/wav", "audio/x-wav" -> "wav"; "audio/ogg" -> "ogg"
        "image/png" -> "png"; "image/jpeg" -> "jpg"
        "image/webp" -> "webp"; "image/gif" -> "gif"
        "application/pdf" -> "pdf"; "application/json" -> "json"
        "application/zip" -> "zip"; "text/plain" -> "txt"
        "text/markdown" -> "md"; "text/csv" -> "csv"
        else -> null
    }

    fun mimeForName(name: String, fallback: String?): String {
        val byExt = when (name.substringAfterLast('.', "").lowercase()) {
            "mp4", "m4v" -> "video/mp4"; "webm" -> "video/webm"
            "mov" -> "video/quicktime"; "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"; "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"; "ogg" -> "audio/ogg"
            "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"; "gif" -> "image/gif"
            "pdf" -> "application/pdf"; "json" -> "application/json"
            "zip" -> "application/zip"; "txt" -> "text/plain"
            "md" -> "text/markdown"; "csv" -> "text/csv"
            else -> null
        }
        val fb = fallback?.substringBefore(';')?.trim()?.lowercase()
        return byExt ?: fb?.takeIf { it.contains('/') }
            ?: "application/octet-stream"
    }

    /** Deteksi format dari magic bytes; null bila tidak dikenal. */
    fun sniff(head: ByteArray): String? {
        if (head.size < 12) return null
        fun ascii(from: Int, len: Int) =
            String(head, from, len, Charsets.US_ASCII)
        return when {
            ascii(4, 4) == "ftyp" -> {
                val brand = ascii(8, 4)
                if (brand.startsWith("qt")) "video/quicktime" else "video/mp4"
            }
            head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
                head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte() ->
                "video/webm"
            ascii(0, 4) == "%PDF" -> "application/pdf"
            head[0] == 0x89.toByte() && ascii(1, 3) == "PNG" -> "image/png"
            head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() -> "image/jpeg"
            ascii(0, 4) == "RIFF" && ascii(8, 4) == "WEBP" -> "image/webp"
            ascii(0, 4) == "RIFF" && ascii(8, 4) == "WAVE" -> "audio/wav"
            ascii(0, 6).startsWith("GIF8") -> "image/gif"
            ascii(0, 3) == "ID3" ||
                (head[0] == 0xFF.toByte() &&
                    (head[1].toInt() and 0xE0) == 0xE0) -> "audio/mpeg"
            ascii(0, 4) == "OggS" -> "audio/ogg"
            head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() ->
                "application/zip"
            else -> null
        }
    }

    private fun looksLikeErrorPage(head: ByteArray): Boolean {
        val text = String(head, Charsets.UTF_8).trimStart().lowercase()
        return text.startsWith("<!doctype") || text.startsWith("<html") ||
            text.startsWith("<?xml") ||
            (text.startsWith("{") && (text.contains("\"error\"") ||
                text.contains("\"message\"")))
    }

    /** Simpan stream ke Downloads publik; validasi sebelum sukses. */
    fun saveStream(ctx: Context, input: InputStream, rawName: String,
                   mime: String?, expectedSize: Long = -1): Result {
        val tmp = File(ctx.cacheDir,
            "unduh-" + System.nanoTime() + ".part")
        var size = 0L
        val head = ByteArray(512)
        var headLen = 0
        try {
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (headLen < head.size) {
                        val take = minOf(n, head.size - headLen)
                        System.arraycopy(buf, 0, head, headLen, take)
                        headLen += take
                    }
                    out.write(buf, 0, n); size += n
                }
            }
        } catch (e: Exception) {
            tmp.delete()
            return Result(false, rawName, size, "koneksi terputus: ${e.message}")
        }
        if (expectedSize > 0 && size != expectedSize) {
            tmp.delete()
            return Result(false, rawName, size,
                "unduhan terputus ($size/$expectedSize byte) — coba lagi")
        }
        if (size == 0L) {
            tmp.delete()
            return Result(false, rawName, 0, "berkas kosong dari server")
        }
        val sniffed = sniff(head.copyOf(headLen))
        val declared = mime?.substringBefore(';')?.trim()?.lowercase()
        val wantsMedia = declared?.startsWith("video/") == true ||
            declared?.startsWith("audio/") == true ||
            rawName.substringAfterLast('.', "").lowercase() in
                listOf("mp4", "webm", "mov", "mkv", "mp3", "m4a", "wav")
        if (sniffed == null && looksLikeErrorPage(head.copyOf(headLen)) &&
            declared != "text/html" && declared != "application/xhtml+xml") {
            tmp.delete()
            return Result(false, rawName, size,
                "server mengembalikan halaman error, bukan berkas " +
                    "(sesi/URL kedaluwarsa) — muat ulang chat lalu unduh lagi")
        }
        if (wantsMedia && sniffed == null) {
            tmp.delete()
            return Result(false, rawName, size,
                if (looksLikeErrorPage(head.copyOf(headLen)))
                    "server mengembalikan halaman error, bukan berkas media " +
                        "(sesi/URL kedaluwarsa) — muat ulang chat lalu unduh lagi"
                else "isi berkas tidak dikenali sebagai media valid")
        }
        val finalMime = sniffed ?: mimeForName(rawName, mime)
        var name = sanitizeName(rawName, finalMime)
        // Ekstensi mengikuti isi sebenarnya (mis. .bin ternyata mp4).
        val ext = extensionForMime(finalMime)
        if (ext != null &&
            name.substringAfterLast('.', "").lowercase() != ext &&
            sniffed != null)
            name = name.substringBeforeLast('.', name) + "." + ext
        val published = publish(ctx, tmp, name, finalMime)
        tmp.delete()
        return if (published) Result(true, name, size, "")
            else Result(false, name, size, "gagal menulis ke folder Download")
    }

    fun saveFile(ctx: Context, file: File, rawName: String,
                 mime: String?): Result =
        try { file.inputStream().use { saveStream(ctx, it, rawName, mime) } }
        catch (e: Exception) {
            Result(false, rawName, 0, e.message ?: "gagal membaca berkas")
        }

    private fun publish(ctx: Context, tmp: File, name: String,
                        mime: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return false
            val ok = try {
                var copied = -1L
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    tmp.inputStream().use { copied = it.copyTo(out) }
                }
                copied == tmp.length()
            } catch (_: Exception) { false }
            if (!ok) {
                try { ctx.contentResolver.delete(uri, null, null) }
                catch (_: Exception) {}
                return false
            }
            values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
            return ctx.contentResolver.update(uri, values, null, null) > 0
        }
        // Android 9 ke bawah: folder unduhan khusus aplikasi (tanpa izin
        // penyimpanan luas); berkas tetap valid dan bisa dibagikan.
        val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: return false
        var dest = File(dir, name)
        var i = 1
        while (dest.exists()) {
            dest = File(dir, name.substringBeforeLast('.', name) +
                " ($i)." + name.substringAfterLast('.', "bin")); i++
        }
        return try { tmp.copyTo(dest); true } catch (_: Exception) { false }
    }

    /** Unduh http(s) dengan cookie host tujuan + Referer muse.ai. */
    fun downloadHttp(ctx: Context, url: String, userAgent: String?,
                     rawName: String, mime: String?,
                     referer: String? = null): Result {
        var current = url
        repeat(6) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(current).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 30_000
                conn.readTimeout = 120_000
                conn.setRequestProperty("User-Agent",
                    userAgent?.ifBlank { null } ?: "Mozilla/5.0")
                conn.setRequestProperty("Referer",
                    referer?.takeIf { it.startsWith("https://") } ?: "https://muse.ai/")
                conn.setRequestProperty("Accept", "*/*")
                // Cookie hanya dikirim ke host pemiliknya (CookieManager
                // menyaring per URL), termasuk host CDN bertanda tangan.
                val cookie = try {
                    CookieManager.getInstance().getCookie(current)
                } catch (_: Exception) { null }
                if (!cookie.isNullOrBlank())
                    conn.setRequestProperty("Cookie", cookie)
                val code = conn.responseCode
                if (code in 301..308 && code != 304) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (loc.isNullOrBlank())
                        return Result(false, rawName, 0,
                            "pengalihan server tanpa tujuan (HTTP $code)")
                    current = URL(URL(current), loc).toString()
                    return@repeat
                }
                if (code !in 200..299) {
                    conn.disconnect()
                    return Result(false, rawName, 0,
                        "server menolak unduhan (HTTP $code) — " +
                            "muat ulang chat lalu unduh lagi")
                }
                val type = conn.contentType?.substringBefore(';')
                    ?.trim()?.lowercase()
                val name = nameFromDisposition(
                    conn.getHeaderField("Content-Disposition")) ?: rawName
                val effectiveMime =
                    if (type.isNullOrBlank() ||
                        type == "application/octet-stream") mime else type
                conn.inputStream.use { input ->
                    return saveStream(ctx, input, name, effectiveMime,
                        conn.contentLengthLong)
                }
            } catch (e: Exception) {
                conn?.disconnect()
                return Result(false, rawName, 0,
                    "unduhan gagal: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        return Result(false, rawName, 0, "terlalu banyak pengalihan server")
    }

    fun nameFromDisposition(disposition: String?): String? {
        if (disposition.isNullOrBlank()) return null
        val star = Regex("filename\\*=(?:UTF-8'')?\"?([^\";]+)",
            RegexOption.IGNORE_CASE).find(disposition)?.groupValues?.get(1)
        val plain = Regex("filename=\"?([^\";]+)",
            RegexOption.IGNORE_CASE).find(disposition)?.groupValues?.get(1)
        val raw = (star ?: plain)?.trim() ?: return null
        return try {
            java.net.URLDecoder.decode(raw, "UTF-8")
        } catch (_: Exception) { raw }
    }
}
