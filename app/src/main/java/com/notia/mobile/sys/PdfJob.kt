package com.notia.mobile.sys

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.notia.mobile.doc.HtmlModel
import com.notia.mobile.doc.PdfAndroid
import com.notia.mobile.doc.PdfWriter
import java.io.File

/**
 * Builds PDFs in a process of its own (":pdf" in the manifest). A very long document needs a lot of memory for a short while; if that
 * ever runs out, only this helper process stops, never Notia itself: the app just reports that the PDF could not be made.
 */
class PdfService : Service() {
    private val thread = HandlerThread("notia-pdf").also { it.start() }
    private val messenger = Messenger(Handler(thread.looper) { msg ->
        if (msg.what == PdfJob.BUILD) {
            val d = msg.data; var ok = false; var err = ""
            try {
                val html = File(d.getString("in") ?: "").readText()
                val bytes = PdfWriter(d.getString("title") ?: "", HtmlModel.parse(html) { _, b -> b }, PdfAndroid).build()
                val out = File(d.getString("out") ?: ""); val tmp = File(out.path + ".tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(out)) { out.delete(); tmp.renameTo(out) }
                ok = true
            } catch (e: Throwable) { err = (e.javaClass.simpleName + ": " + (e.message ?: "")).take(200) }
            try { msg.replyTo?.send(Message.obtain(null, PdfJob.DONE, if (ok) 1 else 0, 0).also { it.data = Bundle().apply { putString("err", err) } }) } catch (e: Exception) {}
        }
        true
    })
    override fun onBind(i: Intent?): IBinder = messenger.binder
    override fun onDestroy() { thread.quitSafely(); super.onDestroy() }
}

object PdfJob {
    const val BUILD = 1
    const val DONE = 2

    /** HTML text in, PDF file out (in the share folder), all heavy work in the helper process. [done] runs on the main thread: (file or null, reason). */
    fun make(ctx: Context, title: String, html: String, done: (File?, String) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        Thread {
            val dir = File(ctx.cacheDir, "pdfjobs").apply { mkdirs() }
            val share = File(ctx.cacheDir, "share").apply { mkdirs() }
            try { dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() } } catch (e: Exception) {}
            val inp = File(dir, "in_" + System.currentTimeMillis() + ".html")
            val name = title.replace(Regex("[^\\p{L}\\p{N} _.-]"), "").trim().ifEmpty { "Document" }.take(80) + ".pdf"
            val out = File(share, name)
            try { inp.writeText(html); out.delete() } catch (e: Throwable) { main.post { done(null, "write failed") }; return@Thread }
            main.post { run(ctx, inp, title, out) { ok, why -> try { inp.delete() } catch (e: Exception) {}; done(if (ok && out.exists()) out else null, why) } }
        }.start()
    }

    /**
     * Builds [out] from the note HTML in [html]. [done] runs on the main thread with (success, reason). If the helper process dies
     * or takes more than [timeoutMs], it reports a failure instead of hanging.
     */
    fun run(ctx: Context, html: File, title: String, out: File, timeoutMs: Long = 8 * 60_000L, done: (Boolean, String) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        var finished = false
        lateinit var conn: ServiceConnection
        fun finish(ok: Boolean, why: String) {
            if (finished) return
            finished = true; main.removeCallbacksAndMessages(null)
            try { ctx.unbindService(conn) } catch (e: Exception) {}
            done(ok, why)
        }
        val reply = Messenger(Handler(Looper.getMainLooper()) { m ->
            if (m.what == DONE) finish(m.arg1 == 1, m.data?.getString("err") ?: "")
            true
        })
        conn = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
                try {
                    val msg = Message.obtain(null, BUILD).also { it.replyTo = reply; it.data = Bundle().apply { putString("in", html.path); putString("out", out.path); putString("title", title) } }
                    Messenger(b).send(msg)
                } catch (e: Exception) { finish(false, "send failed") }
            }
            override fun onServiceDisconnected(n: ComponentName?) { finish(false, "The PDF helper stopped (not enough memory).") }
            override fun onBindingDied(n: ComponentName?) { finish(false, "The PDF helper stopped.") }
        }
        try {
            if (!ctx.bindService(Intent(ctx, PdfService::class.java), conn, Context.BIND_AUTO_CREATE)) { done(false, "bind failed"); return }
        } catch (e: Exception) { done(false, "bind failed"); return }
        main.postDelayed({ finish(false, "timeout") }, timeoutMs)
    }
}
