package com.notia.mobile.sys

import android.content.Context
import java.io.File

/**
 * Remembers why the app closed and how many times in a row it failed to start, so that one bad piece of data can never lock you out of
 * Notia: after three failed starts the app starts in recovery mode (see MainActivity), and the last error is kept for the developer.
 */
object CrashGuard {
    private fun log(ctx: Context) = File(ctx.filesDir, "crash.log")
    private fun counter(ctx: Context) = File(ctx.filesDir, "launch.cnt")

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                log(app).writeText((java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "  thread=" + t.name + "\n" + sw.toString()).take(6000))
            } catch (x: Throwable) {}
            old?.uncaughtException(t, e)
        }
    }

    /** Call at the start of the main screen: counts this start. Returns how many starts in a row have not yet reached "running fine". */
    fun starting(ctx: Context): Int {
        val f = counter(ctx)
        val n = (try { f.readText().trim().toInt() } catch (e: Exception) { 0 }) + 1
        try { f.writeText(n.toString()) } catch (e: Exception) {}
        return n
    }

    /** Call a few seconds after the app is up: this start was fine. */
    fun healthy(ctx: Context) { try { counter(ctx).delete() } catch (e: Exception) {} }

    fun lastCrash(ctx: Context): String? = try { log(ctx).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() } } catch (e: Exception) { null }
    fun clear(ctx: Context) { try { log(ctx).delete() } catch (e: Exception) {} }
}

/** Very large notes that were set aside so the app could start again. They are plain HTML files that can still be exported as PDF. */
object Recovery {
    const val LIMIT = 250_000
    fun dir(ctx: Context) = File(ctx.filesDir, "recovered").apply { mkdirs() }
    fun files(ctx: Context): List<File> = dir(ctx).listFiles()?.filter { it.name.endsWith(".html") }?.sortedByDescending { it.lastModified() } ?: emptyList()
    fun titleOf(f: File) = f.nameWithoutExtension.substringBeforeLast("__")

    /** Moves every note longer than [LIMIT] characters out of the notes (call on the main thread). Returns how many. */
    fun quarantine(ctx: Context): Int {
        var n = 0
        for (note in com.notia.mobile.core.Store.notes.toList()) {
            if (note.html.length <= LIMIT) continue
            try {
                val safe = note.title.replace(Regex("[^\\p{L}\\p{N} _.-]"), "").trim().ifEmpty { "Note" }.take(60)
                File(dir(ctx), safe + "__" + note.id + ".html").writeText(note.html)
                com.notia.mobile.core.Store.removeNote(note.id); n++
            } catch (e: Throwable) {}
        }
        if (n > 0) { com.notia.mobile.core.Store.flush(); com.notia.mobile.core.Store.changed() }
        return n
    }
}
