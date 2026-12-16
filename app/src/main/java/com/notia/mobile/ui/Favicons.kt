package com.notia.mobile.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.widget.ImageView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Website icons for the sources under an answer: fetched once, kept in the cache folder, a coloured letter while loading or when a site has none. */
object Favicons {
    private val io = Executors.newFixedThreadPool(3)
    private val mem = object : android.util.LruCache<String, Bitmap>(80) {}
    private val missing = HashSet<String>()

    fun trim() { mem.evictAll() }

    private fun file(ctx: Context, host: String) = File(File(ctx.cacheDir, "favicons").apply { mkdirs() }, host.replace(Regex("[^a-z0-9.-]"), "_") + ".png")

    fun letter(ctx: Context, host: String, sizePx: Int): Bitmap {
        val b = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val h = Math.abs(host.hashCode()) % 360
        c.drawColor(Color.HSVToColor(floatArrayOf(h.toFloat(), 0.45f, 0.78f)))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = sizePx * 0.52f; textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD }
        c.drawText((host.removePrefix("www.").firstOrNull() ?: '?').uppercaseChar().toString(), sizePx / 2f, sizePx / 2f - (p.ascent() + p.descent()) / 2f, p)
        return b
    }

    /** Puts the site's icon in [v] (a letter first, the real icon as soon as it is ready). */
    fun load(ctx: Context, v: ImageView, host: String, sizePx: Int) {
        v.tag = host
        mem.get(host)?.let { v.setImageBitmap(it); return }
        v.setImageBitmap(letter(ctx, host, sizePx))
        if (synchronized(missing) { host in missing }) return
        io.execute {
            var bmp: Bitmap? = null
            try {
                val f = file(ctx, host)
                if (f.exists() && f.length() > 0) bmp = BitmapFactory.decodeFile(f.path)
                if (bmp == null) {
                    val c = URL("https://icons.duckduckgo.com/ip3/$host.ico").openConnection() as HttpURLConnection
                    c.connectTimeout = 5000; c.readTimeout = 5000
                    try {
                        if (c.responseCode in 200..299) {
                            val bytes = c.inputStream.use { it.readBytes() }
                            bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        }
                    } finally { c.disconnect() }
                }
            } catch (e: Throwable) {}
            val got = bmp
            if (got == null) { synchronized(missing) { missing.add(host) }; return@execute }
            mem.put(host, got)
            v.post { if (v.tag == host) v.setImageBitmap(got) }
        }
    }
}
