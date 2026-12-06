package com.notia.mobile.sys

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.notia.mobile.books.decodeText
import com.notia.mobile.books.openTextBook
import com.notia.mobile.core.DocBlock
import com.notia.mobile.core.DocText
import com.notia.mobile.core.Store
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * On-device translation with Google ML Kit. Each language is a model of about 30 MB that Google Play services downloads once;
 * after that nothing leaves the phone. Texts are cut into pieces the model handles well, repeated pieces are translated once,
 * and every call can be cancelled.
 */
object Tr {
    /** code, English name, French name */
    val LANGS = listOf(
        Triple("en", "English", "Anglais"), Triple("fr", "French", "Français"), Triple("es", "Spanish", "Espagnol"), Triple("de", "German", "Allemand"),
        Triple("pt", "Portuguese", "Portugais"), Triple("it", "Italian", "Italien"), Triple("ar", "Arabic", "Arabe"), Triple("zh", "Chinese", "Chinois"),
        Triple("ja", "Japanese", "Japonais"), Triple("ko", "Korean", "Coréen"), Triple("ru", "Russian", "Russe"), Triple("tr", "Turkish", "Turc"),
        Triple("nl", "Dutch", "Néerlandais"), Triple("sw", "Swahili", "Swahili"), Triple("hi", "Hindi", "Hindi"), Triple("pl", "Polish", "Polonais"),
        Triple("uk", "Ukrainian", "Ukrainien"), Triple("ro", "Romanian", "Roumain"), Triple("el", "Greek", "Grec"), Triple("vi", "Vietnamese", "Vietnamien"),
        Triple("id", "Indonesian", "Indonésien"),
    )
    fun name(code: String): String = LANGS.firstOrNull { it.first == code }?.let { if (Store.lang == "fr") it.third else it.second } ?: code

    /** [kind]: "network" (a model could not be downloaded), "cancelled", or "other". */
    class Fail(val kind: String, msg: String) : Exception(msg)

    private val mgr get() = RemoteModelManager.getInstance()
    private fun model(code: String) = TranslateRemoteModel.Builder(code).build()

    /** Language codes whose model is on the phone. Blocking. */
    fun downloaded(): Set<String> = try { Tasks.await(mgr.getDownloadedModels(TranslateRemoteModel::class.java), 20, TimeUnit.SECONDS).map { it.language }.toSet() } catch (e: Throwable) { emptySet() }
    fun download(code: String) { try { Tasks.await(mgr.download(model(code), DownloadConditions.Builder().build()), 20, TimeUnit.MINUTES) } catch (e: Throwable) { throw Fail("network", e.message ?: "download") } }
    fun delete(code: String) { try { Tasks.await(mgr.deleteDownloadedModel(model(code)), 30, TimeUnit.SECONDS) } catch (e: Throwable) {} }

    /** Sentences already translated, shared by the engines of one job (repeated headers, "Chapter", legal lines... are translated once). */
    fun newCache(): MutableMap<String, String> = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, String>(512, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 20000 })

    class Engine(val src: String, val dst: String, private val cache: MutableMap<String, String> = newCache()) {
        private val tr: Translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
        @Volatile var ready = false

        /** Downloads the models if needed, waiting in small steps so that [cancelled] works. [tick] gets the seconds waited. Blocking. */
        fun prepare(cancelled: () -> Boolean, tick: (Int) -> Unit) {
            val t = tr.downloadModelIfNeeded(DownloadConditions.Builder().build())
            val t0 = System.currentTimeMillis()
            while (!t.isComplete) {
                if (cancelled()) throw Fail("cancelled", "cancelled")
                tick(((System.currentTimeMillis() - t0) / 1000).toInt())
                Thread.sleep(400)
            }
            if (!t.isSuccessful) throw Fail("network", t.exception?.message ?: "download")
            ready = true
        }

        private fun one(s: String): String {
            cache[s]?.let { return it }
            val r = try { Tasks.await(tr.translate(s), 90, TimeUnit.SECONDS) } catch (e: Throwable) { throw Fail("other", e.message ?: "translate") }
            cache[s] = r
            return r
        }

        /**
         * Several short paragraphs in ONE call (the model's start-up cost is paid once instead of per paragraph, which is what makes a long
         * document slow). The paragraphs are joined by line breaks and split back; if the model changed the number of lines, each paragraph
         * is translated on its own, so the result is always the right paragraph in the right place.
         */
        fun batch(items: List<String>, cancelled: () -> Boolean = { false }): List<String> {
            val res = arrayOfNulls<String>(items.size); val miss = ArrayList<Int>()
            for ((i, t) in items.withIndex()) { val c = cache[t]; if (c != null) res[i] = c else miss.add(i) }
            if (miss.size == 1) res[miss[0]] = text(items[miss[0]], cancelled)
            else if (miss.size > 1) {
                if (cancelled()) throw Fail("cancelled", "cancelled")
                var ok = false
                try {
                    val parts = one(miss.joinToString("\n") { items[it].replace('\n', ' ') }).split('\n')
                    if (parts.size == miss.size && miss.indices.all { parts[it].isNotBlank() }) {
                        for ((k, i) in miss.withIndex()) { res[i] = parts[k].trim(); cache[items[i]] = res[i]!! }
                        ok = true
                    }
                } catch (e: Fail) { if (e.kind == "cancelled") throw e }
                if (!ok) for (i in miss) res[i] = text(items[i], cancelled)
            }
            return res.map { it ?: "" }
        }

        /**
         * Several short paragraphs in ONE call (each call has a fixed cost, so a book of thousands of paragraphs is several times faster).
         * Returns one translation per part, or null when the model did not keep the line breaks: the caller then translates one by one.
         */
        fun batch(parts: List<String>): List<String>? {
            val joined = parts.joinToString("\n")
            if (joined.length > 800 || parts.any { it.contains('\n') }) return null
            val r = one(joined)
            val lines = r.split('\n')
            return if (lines.size == parts.size && lines.none { it.isBlank() }) lines else null
        }

        /** A text of any length: paragraphs ("\n") are kept, long ones are cut after sentences. */
        fun text(t: String, cancelled: () -> Boolean = { false }): String {
            val sb = StringBuilder()
            for ((i, para) in t.split('\n').withIndex()) {
                if (i > 0) sb.append('\n')
                if (para.isBlank()) continue
                val out = ArrayList<String>()
                for (c in DocText.chunks(para, 1000)) { if (cancelled()) throw Fail("cancelled", "cancelled"); out.add(if (c.any { it.isLetter() }) one(c) else c) }
                sb.append(out.joinToString(" "))
            }
            return sb.toString()
        }

        fun close() { try { tr.close() } catch (e: Throwable) {} }
    }
}

/** Reads a document into headings, paragraphs and lists, in order. PDFs are read page by page; pages that are only a picture are read with OCR. */
object DocExtract {
    private const val OCR_PAGES = 250

    private class Word(val text: String, val size: Float, val x: Float, val right: Float, val y: Float)

    private class Stripper : PDFTextStripper() {
        val words = ArrayList<Word>()
        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            val tps = textPositions ?: return
            if (text.isNullOrBlank() || tps.isEmpty()) return
            val f = tps.first(); val l = tps.last()
            var size = 0f
            for (tp in tps) size = Math.max(size, tp.fontSizeInPt)
            words.add(Word(text, size, f.xDirAdj, l.xDirAdj + l.widthDirAdj, f.yDirAdj))
        }
    }

    private fun lines(words: List<Word>): List<DocText.PLine> {
        val out = ArrayList<DocText.PLine>()
        var sb = StringBuilder(); var x = 0f; var right = 0f; var y = 0f; var size = 0f
        for (w in words) {
            if (sb.isNotEmpty() && Math.abs(w.y - y) > Math.max(size, w.size) * 0.5f) { out.add(DocText.PLine(sb.toString(), size, x, right, y)); sb = StringBuilder() }
            if (sb.isEmpty()) { x = w.x; y = w.y; size = w.size } else sb.append(' ')
            sb.append(w.text); right = w.right; size = Math.max(size, w.size)
        }
        if (sb.isNotEmpty()) out.add(DocText.PLine(sb.toString(), size, x, right, y))
        return out
    }

    /**
     * Word documents are read straight from word/document.xml with a streaming parser: paragraph after paragraph, no pictures, no
     * giant HTML string. A 180-page document needs a few MB of memory this way instead of hundreds.
     */
    private fun docx(file: File, progress: (Int, Int) -> Unit, cancelled: () -> Boolean): List<DocBlock> {
        val out = ArrayList<DocBlock>()
        java.util.zip.ZipFile(file).use { z ->
            // which list ids are numbered (1, 2, 3) rather than bulleted
            val ordered = HashSet<String>()
            z.getEntry("word/numbering.xml")?.let { e ->
                try {
                    val p = android.util.Xml.newPullParser(); p.setInput(z.getInputStream(e), "UTF-8")
                    val absFmt = HashMap<String, String>(); val numAbs = HashMap<String, String>()
                    var abs = ""; var num = ""; var lvl0 = false
                    var ev = p.eventType
                    while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                        if (ev == org.xmlpull.v1.XmlPullParser.START_TAG) when (p.name) {
                            "abstractNum" -> { abs = p.getAttributeValue(null, "abstractNumId") ?: ""; lvl0 = false }
                            "lvl" -> lvl0 = (p.getAttributeValue(null, "ilvl") ?: "0") == "0"
                            "numFmt" -> if (lvl0 && abs.isNotEmpty() && !absFmt.containsKey(abs)) absFmt[abs] = p.getAttributeValue(null, "val") ?: ""
                            "num" -> num = p.getAttributeValue(null, "numId") ?: ""
                            "abstractNumId" -> if (num.isNotEmpty()) numAbs[num] = p.getAttributeValue(null, "val") ?: ""
                        }
                        ev = p.next()
                    }
                    for ((n, a) in numAbs) if (absFmt[a] == "decimal" || absFmt[a] == "lowerLetter" || absFmt[a] == "upperLetter" || absFmt[a] == "lowerRoman" || absFmt[a] == "upperRoman") ordered.add(n)
                } catch (e: Throwable) {}
            }
            val entry = z.getEntry("word/document.xml") ?: throw IllegalStateException("empty")
            val total = Math.max(1L, entry.size)
            val p = android.util.Xml.newPullParser(); p.setInput(z.getInputStream(entry), "UTF-8")
            val sb = StringBuilder()
            var style = ""; var numId = ""; var inText = false; var inPara = false; var inPPr = false; var fallback = 0
            var counter = 0; var lastNum = ""; var paras = 0
            fun finish() {
                val t = sb.toString().replace(Regex("[\\s\\u00A0]+"), " ").trim(); sb.setLength(0)
                if (t.isNotEmpty()) {
                    val st = style.lowercase().replace(" ", "")
                    val h = Regex("^(heading|titre|title)(\\d)?").find(st)
                    when {
                        h != null -> { counter = 0; lastNum = ""; out.add(DocBlock('h', if (h.groupValues[1] == "title") 1 else (h.groupValues[2].toIntOrNull() ?: 1).coerceIn(1, 3), t)) }
                        numId.isNotEmpty() && numId != "0" -> {
                            if (numId in ordered) { if (lastNum != numId) counter = 0; counter++; lastNum = numId; out.add(DocBlock('o', 0, t, counter.toString())) }
                            else { lastNum = ""; out.add(DocBlock('l', 0, t)) }
                        }
                        st.startsWith("listparagraph") -> { lastNum = ""; out.add(DocBlock('l', 0, t)) }
                        else -> { counter = 0; lastNum = ""; out.add(DocBlock('p', 0, t)) }
                    }
                }
                style = ""; numId = ""
            }
            var ev = p.eventType
            while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    org.xmlpull.v1.XmlPullParser.START_TAG -> when (p.name) {
                        "p" -> { inPara = true; style = ""; numId = ""; sb.setLength(0) }
                        "pPr" -> inPPr = true
                        "pStyle" -> if (inPPr) style = p.getAttributeValue(null, "val") ?: ""
                        "numId" -> if (inPPr) numId = p.getAttributeValue(null, "val") ?: ""
                        "Fallback" -> fallback++
                        "t" -> inText = true
                        "tab", "br", "cr" -> if (inPara && fallback == 0) sb.append(' ')
                    }
                    org.xmlpull.v1.XmlPullParser.TEXT -> if (inText && inPara && fallback == 0) sb.append(p.text)
                    org.xmlpull.v1.XmlPullParser.END_TAG -> when (p.name) {
                        "Fallback" -> fallback = Math.max(0, fallback - 1)
                        "t" -> inText = false
                        "pPr" -> inPPr = false
                        "p" -> { inPara = false; if (fallback == 0) finish() else sb.setLength(0); paras++
                            if (paras % 200 == 0) { if (cancelled()) throw Tr.Fail("cancelled", "cancelled"); progress(paras, 0) } }
                    }
                }
                ev = p.next()
            }
        }
        return out
    }

    /**
     * An EPUB is read chapter after chapter straight from its zip, following the reading order: no table of contents, no cover, no
     * pictures, no giant joined page. Memory stays at one chapter whatever the size of the book.
     */
    private fun epub(file: File, progress: (Int, Int) -> Unit, cancelled: () -> Boolean): List<DocBlock> {
        val out = ArrayList<DocBlock>()
        java.util.zip.ZipFile(file).use { z ->
            fun read(path: String): ByteArray? { val e = z.getEntry(path) ?: z.getEntry(java.net.URLDecoder.decode(path, "UTF-8")) ?: return null; return z.getInputStream(e).use { it.readBytes() } }
            val cont = read("META-INF/container.xml") ?: throw IllegalStateException("container")
            var opf = ""
            run {
                val p = android.util.Xml.newPullParser(); p.setInput(java.io.ByteArrayInputStream(cont), null)
                var ev = p.eventType
                while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) { if (ev == org.xmlpull.v1.XmlPullParser.START_TAG && p.name == "rootfile" && opf.isEmpty()) opf = p.getAttributeValue(null, "full-path") ?: ""; ev = p.next() }
            }
            if (opf.isEmpty()) throw IllegalStateException("opf")
            val manifest = HashMap<String, String>(); val types = HashMap<String, String>(); val spine = ArrayList<String>()
            val p = android.util.Xml.newPullParser(); p.setInput(java.io.ByteArrayInputStream(read(opf) ?: throw IllegalStateException("opf")), null)
            var ev = p.eventType
            while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (ev == org.xmlpull.v1.XmlPullParser.START_TAG) when (p.name) {
                    "item" -> { val id = p.getAttributeValue(null, "id") ?: ""; manifest[id] = p.getAttributeValue(null, "href") ?: ""; types[id] = p.getAttributeValue(null, "media-type") ?: "" }
                    "itemref" -> p.getAttributeValue(null, "idref")?.let { spine.add(it) }
                }
                ev = p.next()
            }
            val base = if ('/' in opf) opf.substringBeforeLast('/') + "/" else ""
            val chapters = spine.filter { (types[it] ?: "").contains("html") || (types[it] ?: "").contains("xml") }
            for ((i, id) in chapters.withIndex()) {
                if (cancelled()) throw Tr.Fail("cancelled", "cancelled")
                progress(i + 1, chapters.size)
                val href = (manifest[id] ?: continue).substringBefore('#')
                val path = try { java.net.URI(base.replace(" ", "%20")).resolve(href.replace(" ", "%20")).path.removePrefix("/") } catch (e: Exception) { base + href }
                val bytes = read(path) ?: read(base + href) ?: continue
                out.addAll(DocText.htmlBlocks(decodeText(bytes)))
            }
        }
        return out
    }

    /** Blocking (worker thread). [progress] gets (page, pages) for PDFs; [cancelled] is polled between pages. */
    fun read(ctx: Context, file: File, kind: String, progress: (Int, Int) -> Unit, cancelled: () -> Boolean): List<DocBlock> {
        if (kind == "txt") return DocText.textBlocks(decodeText(file.readBytes()))
        if (kind == "epub") {
            try { val r = epub(file, progress, cancelled); if (r.any { it.translatable }) return r } catch (e: Tr.Fail) { throw e } catch (e: Throwable) {}
        }
        if (kind == "docx") {
            try { val r = docx(file, progress, cancelled); if (r.any { it.translatable }) return r } catch (e: Tr.Fail) { throw e } catch (e: Throwable) {}
        }
        if (kind != "pdf") {
            val tb = openTextBook(kind, file)
            try { return DocText.htmlBlocks(tb.contentHtml()) } finally { tb.close() }
        }
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val pages = ArrayList<List<DocText.PLine>>(); val pageH = ArrayList<Float>()
        val ocrText = HashMap<Int, String>()
        PDDocument.load(file, MemoryUsageSetting.setupMixed(24L * 1024 * 1024)).use { d ->
            val n = d.numberOfPages
            var ocrLeft = OCR_PAGES
            for (i in 0 until n) {
                if (cancelled()) throw Tr.Fail("cancelled", "cancelled")
                progress(i + 1, n)
                val st = Stripper(); st.setSortByPosition(true); st.setStartPage(i + 1); st.setEndPage(i + 1)
                try { st.getText(d) } catch (e: Throwable) {}
                val ls = lines(st.words)
                val h = try { d.getPage(i).mediaBox.height } catch (e: Throwable) { 800f }
                pages.add(ls); pageH.add(h)
                if (ls.sumOf { it.text.length } < 15 && ocrLeft > 0) { ocrLeft--; try { ocrText[i] = Ocr.pageText(file, i) } catch (e: Ocr.Unavailable) { throw e } catch (e: Throwable) {} }
            }
        }
        // headers and footers: the same text (digits ignored) at the top or bottom of at least 3 pages
        val seen = HashMap<String, Int>()
        fun key(l: DocText.PLine) = l.text.lowercase().replace(Regex("\\d+"), "#").trim()
        for ((i, ls) in pages.withIndex()) {
            val h = pageH[i]
            for (l in ls) if (l.y < h * 0.07f || l.y > h * 0.93f) seen[key(l)] = (seen[key(l)] ?: 0) + 1
        }
        val out = ArrayList<DocBlock>()
        for ((i, ls0) in pages.withIndex()) {
            val h = pageH[i]
            val ls = ls0.filter { !((it.y < h * 0.07f || it.y > h * 0.93f) && (seen[key(it)] ?: 0) >= 3 && pages.size >= 3) }
            val blocks = if (ls.isNotEmpty()) DocText.pdfBlocks(ls, DocText.bodySize(ls)) else (ocrText[i]?.let { DocText.textBlocks(it) } ?: emptyList())
            var first = true
            for (b in blocks) {
                if (first && DocText.continues(out.lastOrNull(), b)) { val p = out.removeAt(out.size - 1); out.add(DocBlock('p', 0, p.text + " " + b.text)) } else out.add(b)
                first = false
            }
        }
        return out
    }
}

/** Keeps a long job (a 200-page translation) alive while Notia is in the background: a quiet notification, and the phone stays awake. */
class KeepAliveService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val n = KeepAlive.notification(this, i?.getStringExtra("t") ?: "Notia", i?.getStringExtra("s") ?: "", i?.getIntExtra("p", -1) ?: -1)
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(KeepAlive.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(KeepAlive.ID, n)
        } catch (e: Throwable) { stopSelf() }
        return START_NOT_STICKY
    }
}

object KeepAlive {
    const val ID = 4107
    private const val CH = "notia_work"
    private var lock: PowerManager.WakeLock? = null

    fun notification(ctx: Context, title: String, sub: String, pct: Int): Notification {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) nm.createNotificationChannel(NotificationChannel(CH, "Notia", NotificationManager.IMPORTANCE_LOW))
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH) else @Suppress("DEPRECATION") Notification.Builder(ctx)
        b.setSmallIcon(com.notia.mobile.R.drawable.ic_stat).setContentTitle(title).setContentText(sub).setOngoing(true).setOnlyAlertOnce(true)
        if (pct in 0..100) b.setProgress(100, pct, false) else b.setProgress(0, 0, true)
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        if (open != null) b.setContentIntent(android.app.PendingIntent.getActivity(ctx, 0, open, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT))
        return b.build()
    }

    fun start(ctx: Context, title: String, sub: String, pct: Int) {
        try {
            val i = Intent(ctx, KeepAliveService::class.java).putExtra("t", title).putExtra("s", sub).putExtra("p", pct)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            if (lock == null) lock = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notia:work").apply { setReferenceCounted(false) }
            lock?.acquire(90 * 60 * 1000L)
        } catch (e: Throwable) {}
    }

    fun update(ctx: Context, title: String, sub: String, pct: Int) {
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(ID, notification(ctx, title, sub, pct)) } catch (e: Throwable) {}
    }

    fun stop(ctx: Context) {
        try { ctx.stopService(Intent(ctx, KeepAliveService::class.java)) } catch (e: Throwable) {}
        try { lock?.let { if (it.isHeld) it.release() } } catch (e: Throwable) {}
    }
}
