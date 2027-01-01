package id.nova.museteam
// Unduhan akun v0.6.6 (semua tipe: gambar/video/audio/dokumen/arsip): blob/data tidak bisa diberikan ke DownloadManager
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
        "video/x-msvideo" -> "avi"; "video/x-m4v" -> "m4v"
        "audio/mpeg" -> "mp3"; "audio/mp4", "audio/x-m4a" -> "m4a"
        "audio/wav", "audio/x-wav" -> "wav"; "audio/ogg" -> "ogg"
        "audio/flac", "audio/x-flac" -> "flac"; "audio/aac" -> "aac"
        "audio/opus" -> "opus"
        "image/png" -> "png"; "image/jpeg" -> "jpg"
        "image/webp" -> "webp"; "image/gif" -> "gif"
        "image/bmp", "image/x-ms-bmp" -> "bmp"; "image/svg+xml" -> "svg"
        "image/avif" -> "avif"; "image/heic" -> "heic"; "image/heif" -> "heif"
        "application/pdf" -> "pdf"; "application/json" -> "json"
        "application/vnd.android.package-archive" -> "apk"
        "application/x-msdownload" -> "exe"
        "application/x-apple-diskimage" -> "dmg"
        "application/zip" -> "zip"; "application/x-rar-compressed" -> "rar"
        "application/x-7z-compressed" -> "7z"; "application/gzip" -> "gz"
        "application/epub+zip" -> "epub"
        "application/msword" -> "doc"
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
        "application/vnd.ms-excel" -> "xls"
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
        "application/vnd.ms-powerpoint" -> "ppt"
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
        "application/vnd.oasis.opendocument.text" -> "odt"
        "application/vnd.oasis.opendocument.spreadsheet" -> "ods"
        "application/vnd.oasis.opendocument.presentation" -> "odp"
        "text/plain" -> "txt"; "text/markdown" -> "md"; "text/csv" -> "csv"
        "application/xml", "text/xml" -> "xml"; "text/html" -> "html"
        else -> null
    }

    fun mimeForName(name: String, fallback: String?): String {
        val byExt = when (name.substringAfterLast('.', "").lowercase()) {
            "mp4" -> "video/mp4"; "m4v" -> "video/x-m4v"
            "webm" -> "video/webm"; "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"; "avi" -> "video/x-msvideo"
            "mp3" -> "audio/mpeg"; "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"; "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"; "aac" -> "audio/aac"
            "opus" -> "audio/opus"
            "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"; "gif" -> "image/gif"
            "bmp" -> "image/bmp"; "svg" -> "image/svg+xml"
            "avif" -> "image/avif"; "heic" -> "image/heic"
            "heif" -> "image/heif"
            "pdf" -> "application/pdf"; "json" -> "application/json"
            "apk" -> "application/vnd.android.package-archive"
            "exe" -> "application/x-msdownload"
            "dmg" -> "application/x-apple-diskimage"
            "zip" -> "application/zip"; "rar" -> "application/x-rar-compressed"
            "7z" -> "application/x-7z-compressed"; "gz" -> "application/gzip"
            "tar" -> "application/x-tar"; "epub" -> "application/epub+zip"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "odt" -> "application/vnd.oasis.opendocument.text"
            "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
            "odp" -> "application/vnd.oasis.opendocument.presentation"
            "txt" -> "text/plain"; "md" -> "text/markdown"
            "csv" -> "text/csv"; "xml" -> "application/xml"
            "html", "htm" -> "text/html"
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
                when {
                    brand.startsWith("qt") -> "video/quicktime"
                    brand.startsWith("avif") || brand.startsWith("avis") ->
                        "image/avif"
                    brand.startsWith("heic") || brand.startsWith("heix") ->
                        "image/heic"
                    brand.startsWith("heif") || brand.startsWith("mif") ->
                        "image/heif"
                    brand.startsWith("M4A") || brand.startsWith("M4B") ->
                        "audio/mp4"
                    else -> "video/mp4"
                }
            }
            head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
                head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte() ->
                "video/webm"
            ascii(0, 4) == "%PDF" -> "application/pdf"
            head[0] == 0x89.toByte() && ascii(1, 3) == "PNG" -> "image/png"
            head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() -> "image/jpeg"
            ascii(0, 4) == "RIFF" && ascii(8, 4) == "WEBP" -> "image/webp"
            ascii(0, 4) == "RIFF" && ascii(8, 4) == "WAVE" -> "audio/wav"
            ascii(0, 4) == "RIFF" && ascii(8, 4) == "AVI " -> "video/x-msvideo"
            ascii(0, 4) == "fLaC" -> "audio/flac"
            head[0] == 'B'.code.toByte() && head[1] == 'M'.code.toByte() ->
                "image/bmp"
            ascii(0, 7).startsWith("Rar!") -> "application/x-rar-compressed"
            head[0] == 0x37.toByte() && head[1] == 0x7A.toByte() &&
                head[2] == 0xBC.toByte() && head[3] == 0xAF.toByte() ->
                "application/x-7z-compressed"
            head[0] == 0x1F.toByte() && head[1] == 0x8B.toByte() ->
                "application/gzip"
            head[0] == 0xD0.toByte() && head[1] == 0xCF.toByte() &&
                head[2] == 0x11.toByte() && head[3] == 0xE0.toByte() ->
                "application/x-ole-storage"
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
        return finalize(ctx, tmp, rawName, mime, size, head, headLen,
            deleteAfter = true, expectedSize = expectedSize)
    }

    private fun finalize(ctx: Context, tmp: File, rawName: String,
                         mime: String?, size: Long, head: ByteArray,
                         headLen: Int, deleteAfter: Boolean,
                         expectedSize: Long = -1): Result {
        if (expectedSize > 0 && size != expectedSize) {
            if (deleteAfter) tmp.delete()
            return Result(false, rawName, size,
                "unduhan terputus ($size/$expectedSize byte) — coba lagi")
        }
        if (size == 0L) {
            if (deleteAfter) tmp.delete()
            return Result(false, rawName, 0, "berkas kosong dari server")
        }
        val sniffed = sniff(head.copyOf(headLen))
        val declared = mime?.substringBefore(';')?.trim()?.lowercase()
        val extName = rawName.substringAfterLast('.', "").lowercase()
        // Keluarga tipe yang wajib cocok magic bytes-nya (semua tipe
        // unduhan agen: gambar, video, audio/musik, PDF, arsip, dokumen
        // Office lama). Teks/SVG/JSON/CSV dan Office OpenXML (zip)
        // divalidasi terpisah di bawah.
        val declaredFamily = when {
            declared?.startsWith("video/") == true ||
                extName in listOf("mp4", "webm", "mov", "mkv", "avi", "m4v") -> "video/"
            declared?.startsWith("audio/") == true ||
                extName in listOf("mp3", "m4a", "wav", "ogg", "flac", "aac", "opus") -> "audio/"
            (declared?.startsWith("image/") == true && declared != "image/svg+xml") ||
                extName in listOf("png", "jpg", "jpeg", "webp", "gif", "bmp",
                    "avif", "heic", "heif") -> "image/"
            declared == "application/pdf" || extName == "pdf" ->
                "application/pdf"
            declared in listOf("application/zip",
                "application/x-rar-compressed", "application/x-7z-compressed",
                "application/gzip") ||
                extName in listOf("zip", "rar", "7z", "gz", "apk") -> "archive"
            extName in listOf("doc", "xls", "ppt") -> "application/x-ole-storage"
            extName in listOf("docx", "xlsx", "pptx", "odt", "ods", "odp", "epub") ->
                "application/zip"
            else -> null
        }
        val wantsMedia = declaredFamily != null
        if (sniffed == null && looksLikeErrorPage(head.copyOf(headLen)) &&
            declared != "text/html" && declared != "application/xhtml+xml") {
            if (deleteAfter) tmp.delete()
            return Result(false, rawName, size,
                "server mengembalikan halaman error, bukan berkas " +
                    "(sesi/URL kedaluwarsa) — muat ulang chat lalu unduh lagi")
        }
        // Ogg bisa audio/video; zip adalah wadah docx/xlsx/pptx/epub.
        val familyOk = when (declaredFamily) {
            null -> true
            "archive" -> sniffed in listOf("application/zip",
                "application/x-rar-compressed", "application/x-7z-compressed",
                "application/gzip")
            "audio/" -> sniffed?.startsWith("audio/") == true ||
                sniffed == "video/webm" // opus/ogg sering terdeteksi webm-family
            else -> sniffed?.startsWith(declaredFamily) == true ||
                sniffed == declaredFamily
        }
        if (wantsMedia && !familyOk) {
            if (deleteAfter) tmp.delete()
            return Result(false, rawName, size,
                if (looksLikeErrorPage(head.copyOf(headLen)))
                    "server mengembalikan halaman error, bukan berkasnya " +
                        "(sesi/URL kedaluwarsa) — muat ulang chat lalu unduh lagi"
                else "isi berkas tidak cocok tipe ${declaredFamily} yang diminta")
        }
        val finalMime = when {
            // Wadah zip untuk dokumen: MIME dokumennya yang dipertahankan.
            sniffed == "application/zip" && extName in
                listOf("docx", "xlsx", "pptx", "odt", "ods", "odp", "epub") ->
                mimeForName(rawName, mime)
            sniffed == "application/x-ole-storage" ->
                mimeForName(rawName, mime)
            else -> sniffed ?: mimeForName(rawName, mime)
        }
        var name = sanitizeName(rawName, finalMime)
        // Ekstensi mengikuti isi sebenarnya (mis. .bin ternyata mp4).
        val ext = extensionForMime(finalMime)
        if (ext != null &&
            name.substringAfterLast('.', "").lowercase() != ext &&
            sniffed != null && extName !in
                listOf("docx", "xlsx", "pptx", "odt", "ods", "odp", "epub",
                    "doc", "xls", "ppt", "jpg", "jpeg", "htm", "apk", "exe", "dmg"))
            name = name.substringBeforeLast('.', name) + "." + ext
        val published = publish(ctx, tmp, name, finalMime)
        if (deleteAfter) tmp.delete()
        return if (published) Result(true, name, size, "")
            else Result(false, name, size, "gagal menulis ke folder Download")
    }

    /** v0.7.5: berkas .part blob sudah lengkap di cache; validasi
     *  kepala+ukuran lalu publish langsung. Jalur lama menyalin ulang
     *  seluruh video ke .part kedua (saveStream) sehingga video besar
     *  butuh 3x ruang (blob part + tmp + MediaStore) dan bisa gagal
     *  di tengah. Sekarang cukup .part + MediaStore. */
    fun saveExistingFile(ctx: Context, file: File, rawName: String,
                         mime: String?): Result {
        return try {
            val head = ByteArray(512)
            val headLen = file.inputStream().use { it.read(head) }
                .coerceAtLeast(0)
            finalize(ctx, file, rawName, mime, file.length(),
                head, headLen, deleteAfter = false)
        } catch (e: Exception) {
            Result(false, rawName, 0, e.message ?: "gagal membaca berkas")
        }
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
