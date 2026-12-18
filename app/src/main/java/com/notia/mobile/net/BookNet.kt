package com.notia.mobile.net

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Book transfer over Wi-Fi, shared with Notia Desktop. The token is 32 lowercase hex characters, new for every session.
 *
 *   sender    GET  http://<ip>:<port>/<token>/info        -> {"v":1,"name":"Title.pdf","size":123}
 *             GET  http://<ip>:<port>/<token>/book        -> the file; header X-Notia-Name = percent-encoded file name
 *   receiver  POST http://<ip>:<port>/<token>/book-inbox  -> body = the file; header X-Notia-Name = percent-encoded file name
 *                                                           (Notia Desktop, "Receive a book"): 200 {"ok":true}, 400 damaged, 413 too large, 415 type
 *
 * Files are streamed (never held in memory). Network failures are thrown as exceptions; the screens explain them (BookShare.explain).
 */
object BookNet {
    class Info(val name: String, val size: Long)
    class TooBig : IOException("too large")
    class Cancelled : IOException("cancelled")

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    /** Percent-decoding that keeps a literal '+' (the other side encodes spaces as %20). */
    fun dec(s: String): String = try { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") } catch (e: Exception) { s }

    fun newToken(): String = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** The file name offered to the other device: "<title>.<kind>" without characters that are not allowed in file names. */
    fun fileName(title: String, kind: String): String {
        val stem = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').trim().ifEmpty { "Book" }.take(100)
        return "$stem.$kind"
    }

    private fun bookUrl(u: URL) = URL(u.protocol, u.host, u.port, u.path.trimEnd('/').let { if (it.endsWith("/book")) it else "$it/book" })
    private fun infoUrl(u: URL) = URL(u.protocol, u.host, u.port, bookUrl(u).path.removeSuffix("/book") + "/info")

    // ------------------------------------------------------------ receiving (this phone pulls a book)

    /** What the sender offers. Throws Net.HttpError (404 = no longer shared) or IOException (unreachable). Blocking. */
    fun info(ctx: Context, u: URL): Info {
        val body = Net.get(ctx, infoUrl(u), 64_000).second
        val o = JSONObject(String(body, Charsets.UTF_8))
        val name = o.optString("name", "")
        val size = o.optLong("size", -1L)
        if (name.isEmpty() || size <= 0) throw IOException("bad answer")
        return Info(name, size)
    }

    /**
     * Downloads the book into [dest]. [onProgress] (done, total) runs on the calling thread. Throws Cancelled when [cancelled] turns true,
     * TooBig above [max] bytes, Net.HttpError for a bad status. Returns the file name the sender gave it. Blocking.
     * Tries the Wi-Fi network first, then Android's default route (some phones and VPN setups only work with one of the two).
     */
    fun download(ctx: Context, u: URL, dest: File, max: Long, onProgress: (Long, Long) -> Unit, cancelled: () -> Boolean): String {
        var last: Exception? = null
        val routes = if (Net.lan(ctx) != null) booleanArrayOf(true, false) else booleanArrayOf(false)
        for (bound in routes) {
            try {
                val c = Net.open(ctx, bookUrl(u), bound)
                c.connectTimeout = 8000; c.readTimeout = 30000; c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", "NotiaMobile/1.5.0")
                try {
                    val code = c.responseCode
                    if (code != 200) throw Net.HttpError(code)
                    val total = c.contentLengthLong
                    if (total <= 0) throw IOException("empty")
                    if (total > max) throw TooBig()
                    val name = dec(c.getHeaderField("X-Notia-Name") ?: "")
                    var done = 0L
                    c.inputStream.use { ins ->
                        dest.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                if (cancelled()) throw Cancelled()
                                val r = ins.read(buf); if (r < 0) break
                                out.write(buf, 0, r); done += r
                                if (done > max) throw TooBig()
                                onProgress(done, total)
                            }
                        }
                    }
                    if (done != total) throw IOException("incomplete ($done of $total bytes)")
                    return name
                } finally { c.disconnect() }
            } catch (e: Net.HttpError) { throw e } catch (e: TooBig) { throw e } catch (e: Cancelled) { throw e } catch (e: Exception) { last = e }
        }
        throw last ?: IOException("failed")
    }

    // ------------------------------------------------------------ sending to Notia Desktop

    /**
     * POSTs the book to the desktop's "Receive a book" address. Returns the HTTP status, or 0 when unreachable. Blocking.
     * The desktop stores a book received twice only once, so retrying on the other route cannot create a duplicate.
     */
    fun upload(ctx: Context, u: URL, file: File, name: String, onProgress: (Long, Long) -> Unit): Int {
        val routes = if (Net.lan(ctx) != null) booleanArrayOf(true, false) else booleanArrayOf(false)
        for (bound in routes) {
            try {
                val c = Net.open(ctx, u, bound)
                try {
                    c.requestMethod = "POST"; c.connectTimeout = 8000; c.readTimeout = 60000; c.doOutput = true
                    val total = file.length()
                    c.setFixedLengthStreamingMode(total)
                    c.setRequestProperty("Content-Type", "application/octet-stream"); c.setRequestProperty("X-Notia-Name", enc(name))
                    try {
                        file.inputStream().use { ins ->
                            c.outputStream.use { out ->
                                val buf = ByteArray(64 * 1024); var done = 0L
                                while (true) { val r = ins.read(buf); if (r < 0) break; out.write(buf, 0, r); done += r; onProgress(done, total) }
                            }
                        }
                    } catch (e: IOException) {
                        // The desktop may have refused the book early (e.g. its code is outdated) and closed the connection while we were
                        // still sending: its answer, if it reached us, tells why. Without one, this is a normal failure.
                        val early = try { c.responseCode } catch (x: Exception) { -1 }
                        if (early > 0) return early
                        throw e
                    }
                    return c.responseCode
                } finally { c.disconnect() }
            } catch (e: Exception) { /* try the other route */ }
        }
        return 0
    }

    // ------------------------------------------------------------ sending to another phone or computer (this phone serves a book)

    private fun readHead(ins: InputStream): String? {
        val sb = ByteArrayOutputStream(); var m = 0 // how many bytes of CR LF CR LF have been seen in a row
        while (sb.size() < 8192) {
            val b = ins.read(); if (b < 0) return null
            sb.write(b)
            m = when { b == 13 && (m == 0 || m == 2) -> m + 1; b == 10 && (m == 1 || m == 3) -> m + 1; b == 13 -> 1; else -> 0 }
            if (m == 4) return sb.toString("ISO-8859-1")
        }
        return null
    }

    /**
     * Serves one book at http://<ip>:<port>/<token>/book (and /info) until [stop]. The address is shown as a QR code (and as text,
     * to paste on a computer). [onServed] runs on a worker thread after a complete download.
     */
    class Offer(private val token: String, private val file: File, private val name: String, private val onServed: () -> Unit) {
        @Volatile private var running = false
        private var ss: ServerSocket? = null
        val port: Int get() = ss?.localPort ?: 0
        private val route = Regex("^GET /" + Regex.escape(token) + "/(info|book)(\\?\\S*)? HTTP/1\\.[01]$")

        fun start(): Boolean {
            try { ss = ServerSocket(0, 8, InetAddress.getByName("0.0.0.0")) } catch (e: Exception) { return false }
            running = true
            Thread { while (running) try { val s = ss!!.accept(); Thread { handle(s) }.start() } catch (e: Exception) { break } }.start()
            return true
        }

        fun stop() { running = false; try { ss?.close() } catch (e: Exception) {} }

        private fun handle(s: Socket) {
            try {
                s.soTimeout = 15000
                val head = readHead(s.getInputStream()) ?: return
                val out = s.getOutputStream()
                val m = route.find(head.substringBefore("\r\n"))
                if (m == null || !file.isFile) { out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); out.flush(); return }
                val len = file.length()
                if (m.groupValues[1] == "info") {
                    val body = JSONObject().put("v", 1).put("name", name).put("size", len).toString().toByteArray(Charsets.UTF_8)
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nCache-Control: no-store\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(body); out.flush(); return
                }
                val ascii = name.map { if (it.code in 32..126 && it != '"' && it != '\\') it else '_' }.joinToString("")
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: $len\r\n" +
                    "Content-Disposition: attachment; filename=\"$ascii\"; filename*=UTF-8''${enc(name)}\r\nX-Notia-Name: ${enc(name)}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
                var sent = 0L
                file.inputStream().use { ins ->
                    val buf = ByteArray(64 * 1024)
                    while (sent < len) { val r = ins.read(buf, 0, Math.min(buf.size.toLong(), len - sent).toInt()); if (r < 0) break; out.write(buf, 0, r); sent += r }
                }
                out.flush()
                if (sent == len) onServed()
            } catch (e: Exception) {
            } finally { try { s.close() } catch (e: Exception) {} }
        }
    }
}
