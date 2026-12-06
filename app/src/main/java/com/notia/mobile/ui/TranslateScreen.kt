package com.notia.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.notia.mobile.MainActivity
import com.notia.mobile.R
import com.notia.mobile.core.DocBlock
import com.notia.mobile.core.DocText
import com.notia.mobile.core.Note
import com.notia.mobile.core.Store
import com.notia.mobile.core.newId
import com.notia.mobile.sys.DocExtract
import com.notia.mobile.sys.Exporter
import com.notia.mobile.sys.KeepAlive
import com.notia.mobile.sys.Library
import com.notia.mobile.sys.Ocr
import com.notia.mobile.sys.ScanStore
import com.notia.mobile.sys.Tr
import java.io.File

/** A determinate progress bar in the app's style. */
class ProgressLine(ctx: Context) : View(ctx) {
    var fraction = 0f; set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Th.line }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Th.accent }
    private val r = RectF()
    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(MeasureSpec.getSize(w), (8 * resources.displayMetrics.density).toInt()) }
    override fun onDraw(c: Canvas) {
        val rad = height / 2f
        r.set(0f, 0f, width.toFloat(), height.toFloat()); c.drawRoundRect(r, rad, rad, track)
        if (fraction > 0f) { r.set(0f, 0f, Math.max(height.toFloat(), width * fraction), height.toFloat()); c.drawRoundRect(r, rad, rad, fill) }
    }
}

/**
 * The translator: type, dictate or scan a text, or import a whole document (PDF, EPUB, MOBI, DOCX, TXT) and get it back translated
 * with its headings, paragraphs and lists, saved as a separate note you can also export as PDF. It all runs on the phone with Google ML Kit;
 * a language model is downloaded once (about 30 MB). Long documents are checkpointed, so a stop in the middle loses nothing.
 */
class TranslateScreen(private val a: MainActivity, initial: String? = null, private val preBook: com.notia.mobile.core.Book? = null) : Screen() {
    private val root = a.vbox { setBackgroundColor(Th.bg) }
    private val content = a.vbox()
    private val langBar = a.hbox { gravity = Gravity.CENTER_VERTICAL }
    private val ui = Handler(Looper.getMainLooper())
    private var docMode = preBook != null
    private var src = Store.trSrc.takeIf { c -> Tr.LANGS.any { it.first == c } } ?: "fr"
    private var dst = Store.trDst.takeIf { c -> Tr.LANGS.any { it.first == c } && c != src } ?: if (src == "en") "fr" else "en"
    private var busy = false
    private var cancelled = false
    private var destroyed = false

    // text mode
    private val input: EditText = a.field(L("Type or paste text…", "Saisissez ou collez du texte…"), true, 5).apply { minLines = 5; maxLines = 10; gravity = Gravity.TOP or Gravity.START; setText(initial ?: "") }
    private val resultBox = a.vbox { visibility = View.GONE }
    private val resultText = a.text("", 16f, Th.ink).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.25f) }
    private val textStatus = a.text("", 12.5f, Th.sub).apply { setLineSpacing(0f, 1.15f) }
    private val textBar = BusyBar(a, Th.accent)

    // document mode
    private var staged: Triple<File, String, String>? = null
    private val docInfo = a.vbox()
    private val phase = a.text("", 15f, Th.ink, true)
    private val detail = a.text("", 12.5f, Th.sub).apply { setLineSpacing(0f, 1.15f) }
    private val line = ProgressLine(a)
    private val indet = BusyBar(a, Th.accent)
    private val panel = a.vbox { visibility = View.GONE }
    private val doneBox = a.vbox { visibility = View.GONE }
    private var resultNote: Note? = null

    init {
        root.put(a.pageHeader({ leave() }, a.text(L("Translator", "Traducteur"), 18f, Th.ink, true),
            a.iconBtn(R.drawable.ic_cloud, L("Offline language models", "Modèles de langue hors ligne"), Th.ink) { TranslateUi.modelsSheet(a) }))
        val modes = a.hbox()
        fun drawModes() {
            modes.removeAllViews()
            modes.put(a.chip(L("Text", "Texte"), !docMode, R.drawable.ic_translate, { if (!busy) { docMode = false; drawModes(); drawContent() } }), WRAP, WRAP, 0f, 0, 0, 8, 0)
            modes.put(a.chip(L("Document", "Document"), docMode, R.drawable.ic_doc, { if (!busy) { docMode = true; drawModes(); drawContent() } }), WRAP, WRAP)
        }
        drawModes()
        root.put(modes, MATCH, WRAP, 0f, 20, 4, 20, 10)
        root.put(langBar, MATCH, WRAP, 0f, 20, 0, 20, 12)
        drawLangs()
        root.put(a.vscroll { setPadding(a.dp(20), 0, a.dp(20), a.dp(40)); put(content) }, MATCH, 0, 1f)
        // leftovers of earlier jobs: staged copies after an hour, progress files after a week
        try { val now = System.currentTimeMillis(); dir().listFiles()?.forEach { f -> if ((f.name.startsWith("src_") && now - f.lastModified() > 3_600_000L) || (f.name.startsWith("ck_") && now - f.lastModified() > 7L * 86_400_000L)) f.delete() } } catch (e: Throwable) {}
        drawContent()
        if (preBook != null) stage(android.net.Uri.fromFile(Store.bookFile(preBook)))
        if (!initial.isNullOrBlank()) {
            DocText.detect(initial)?.let { d -> if (d == dst && d != src) { val t = src; src = dst; dst = t; drawLangs() } }
            a.post(Runnable { translateText() })
        }
    }

    // ---------------------------------------------------------------- languages
    private fun drawLangs() {
        Store.trSrc = src; Store.trDst = dst; Store.saveState()
        langBar.removeAllViews()
        fun pick(isSrc: Boolean) = a.text(Tr.name(if (isSrc) src else dst), 15f, Th.ink, true).apply {
            gravity = Gravity.CENTER; background = a.pressable(Th.card, 16f, Th.line); setPadding(a.dp(10), a.dp(12), a.dp(10), a.dp(12)); isClickable = true; maxLines = 1
            setOnClickListener { if (!busy) langSheet(isSrc) }
        }
        langBar.put(pick(true), 0, WRAP, 1f)
        langBar.put(a.iconBtn(R.drawable.ic_swap, L("Swap languages", "Inverser les langues"), Th.accent) { if (!busy) { val t = src; src = dst; dst = t; drawLangs(); if (resultBox.visibility == View.VISIBLE) { input.setText(resultText.text); resultBox.visibility = View.GONE } } }, a.dp(44), a.dp(44), 0f, 4, 0, 4, 0)
        langBar.put(pick(false), 0, WRAP, 1f)
    }

    private fun langSheet(isSrc: Boolean) {
        val s = Sheet(a, if (isSrc) L("Translate from", "Traduire depuis") else L("Translate to", "Traduire vers"))
        for ((code, _, _) in Tr.LANGS) {
            val cur = if (isSrc) src else dst
            s.body.put(a.hbox {
                background = a.pressable(if (code == cur) (Th.accent and 0x00FFFFFF) or 0x22000000 else Th.card, 14f, Th.line); setPadding(a.dp(16), a.dp(13), a.dp(16), a.dp(13)); isClickable = true
                put(a.text(Tr.name(code), 15.5f, Th.ink, code == cur), 0, WRAP, 1f)
                if (code == cur) put(a.icon(R.drawable.ic_check, Th.accent, 20), a.dp(20), a.dp(20))
                setOnClickListener {
                    s.dismiss()
                    if (isSrc) { if (code == dst) dst = src; src = code } else { if (code == src) src = dst; dst = code }
                    drawLangs()
                }
            }, MATCH, WRAP, 0f, 0, 0, 0, 6)
        }
        s.show()
    }

    // ---------------------------------------------------------------- screens
    private fun drawContent() { content.removeAllViews(); if (docMode) drawDoc() else drawText() }

    private fun drawText() {
        content.put(input, MATCH, WRAP, 0f, 0, 0, 0, 10)
        content.put(a.hbox {
            gravity = Gravity.CENTER_VERTICAL
            put(a.iconBtn(R.drawable.ic_mic, L("Dictate", "Dicter"), Th.accent) { SpeechUi.dictate(a, L("Use this text", "Utiliser ce texte")) { t -> input.append((if (input.text.isBlank()) "" else " ") + t) } })
            put(a.iconBtn(R.drawable.ic_lens, L("Scan text with the camera", "Scanner du texte avec la caméra"), Th.accent) { a.push(LensScreen(a)) })
            put(a.iconBtn(R.drawable.ic_paste, L("Paste", "Coller"), Th.accent) {
                val c = (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(a)?.toString()
                if (!c.isNullOrBlank()) input.append(c) else a.toast(L("Nothing to paste.", "Rien à coller."))
            })
            put(a.iconBtn(R.drawable.ic_close, L("Clear", "Effacer"), Th.sub) { input.setText(""); resultBox.visibility = View.GONE })
            put(View(a), 0, 1, 1f)
        }, MATCH, WRAP, 0f, 0, 0, 0, 10)
        content.put(a.pill(L("Translate", "Traduire")) { translateText() }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        content.put(textBar, MATCH, WRAP)
        content.put(textStatus, MATCH, WRAP, 0f, 2, 4, 2, 8)
        resultBox.removeAllViews()
        resultBox.put(a.vbox {
            background = a.rounded(Th.card, 18f, Th.line); setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(10))
            put(a.text(Tr.name(dst).uppercase(), 11f, Th.accent, true).apply { letterSpacing = 0.08f }, MATCH, WRAP, 0f, 0, 0, 0, 8)
            put(resultText)
            put(a.hbox {
                put(a.text(L("Copy", "Copier"), 13.5f, Th.accent, true).apply { setPadding(a.dp(4), a.dp(12), a.dp(14), a.dp(6)); isClickable = true
                    setOnClickListener { (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notia", resultText.text)); a.toast(L("Copied.", "Copié.")) } })
                put(a.text(L("Save as note", "Enregistrer en note"), 13.5f, Th.accent, true).apply { setPadding(a.dp(8), a.dp(12), a.dp(14), a.dp(6)); isClickable = true
                    setOnClickListener {
                        val n = NoteMaker.create(L("Translation", "Traduction") + " " + Tr.name(src) + " → " + Tr.name(dst), NoteMaker.htmlOfText(resultText.text.toString()))
                        a.toast(L("Saved as a note.", "Enregistré comme note.")); a.push(EditorScreen(a, n.id))
                    } })
            })
        }, MATCH, WRAP)
        content.put(resultBox, MATCH, WRAP)
    }

    private fun translateText() {
        if (busy) return
        val t = DocText.unwrap(input.text.toString().trim())
        if (t.isBlank()) { a.toast(L("Type or paste some text first.", "Saisissez ou collez d’abord du texte.")); return }
        busy = true; cancelled = false; textBar.setBusy(true); resultBox.visibility = View.GONE
        textStatus.text = L("Preparing the ${Tr.name(src)} → ${Tr.name(dst)} models…", "Préparation des modèles ${Tr.name(src)} → ${Tr.name(dst)}…")
        val s = src; val d = dst
        Thread {
            var out: String? = null; var err: String? = null
            val eng = Tr.Engine(s, d)
            try {
                eng.prepare({ destroyed }) { sec -> if (sec >= 2) a.post(Runnable { if (!destroyed) textStatus.text = L("Downloading the language models (about 30 MB each, once)… ${sec}s", "Téléchargement des modèles de langue (environ 30 Mo chacun, une seule fois)… ${sec}s") }) }
                a.post(Runnable { if (!destroyed) textStatus.text = L("Translating…", "Traduction…") })
                out = eng.text(t) { destroyed }
            } catch (e: Tr.Fail) { err = failText(e) } catch (e: Throwable) { err = L("The translation failed. Try again.", "La traduction a échoué. Réessayez.") } finally { eng.close() }
            a.post(Runnable {
                busy = false; if (destroyed) return@Runnable
                textBar.setBusy(false)
                if (out != null) { textStatus.text = ""; resultText.text = out; resultBox.visibility = View.VISIBLE } else textStatus.text = err ?: ""
            })
        }.start()
    }

    private fun failText(e: Tr.Fail) = when (e.kind) {
        "network" -> L("The language model could not be downloaded. Turn on the internet once; after that translation works offline.", "Le modèle de langue n’a pas pu être téléchargé. Activez Internet une fois ; ensuite la traduction fonctionne hors ligne.")
        "cancelled" -> L("Stopped.", "Arrêté.")
        else -> L("The translation failed. Try again.", "La traduction a échoué. Réessayez.")
    }

    // ---------------------------------------------------------------- documents
    private fun drawDoc() {
        content.put(a.vbox {
            background = a.rounded(Th.card, 20f, Th.line); setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16))
            put(a.text(L("Translate a whole document", "Traduire un document entier"), 17f, Th.ink, true), MATCH, WRAP, 0f, 0, 0, 0, 6)
            put(a.text(L("PDF, EPUB, MOBI, DOCX or TXT. Headings, paragraphs and lists keep their order. Everything is done on your phone, even a 200-page book; keep Notia open and the screen on.", "PDF, EPUB, MOBI, DOCX ou TXT. Titres, paragraphes et listes gardent leur ordre. Tout se fait sur votre téléphone, même un livre de 200 pages ; gardez Notia ouvert et l’écran allumé."), 13.5f, Th.sub).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
            put(a.pill(L("Choose a document", "Choisir un document")) { chooseFile() }, MATCH, WRAP, 0f, 0, 0, 0, 8)
            put(a.pill(L("From my library", "Depuis ma bibliothèque"), false) { fromLibrary() })
        }, MATCH, WRAP, 0f, 0, 0, 0, 14)
        content.put(docInfo, MATCH, WRAP)
        panel.removeAllViews()
        panel.put(a.vbox {
            background = a.rounded(Th.card, 20f, Th.line); setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16))
            put(phase, MATCH, WRAP, 0f, 0, 0, 0, 10)
            put(line, MATCH, WRAP, 0f, 0, 0, 0, 4)
            put(indet, MATCH, WRAP)
            put(detail, MATCH, WRAP, 0f, 0, 8, 0, 12)
            put(a.pill(L("Cancel", "Annuler"), false) { cancelled = true; phase.text = L("Stopping…", "Arrêt…") })
        }, MATCH, WRAP, 0f, 0, 0, 0, 14)
        content.put(panel, MATCH, WRAP)
        content.put(doneBox, MATCH, WRAP)
        drawStaged()
    }

    private fun chooseFile() {
        if (busy) return
        a.pick(arrayOf("application/pdf", "application/epub+zip", "application/x-mobipocket-ebook", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "text/plain", "application/octet-stream", "*/*")) { uri ->
            if (uri == null) return@pick
            stage(uri)
        }
    }

    private fun fromLibrary() {
        if (busy) return
        val books = Store.books.filter { it.kind != "cbz" }
        if (books.isEmpty()) { a.toast(L("Your library has no document to translate yet.", "Votre bibliothèque ne contient pas encore de document à traduire.")); return }
        val s = Sheet(a, L("Choose a book", "Choisir un livre"))
        for (b in books) s.body.put(a.hbox {
            background = a.pressable(Th.card, 14f, Th.line); setPadding(a.dp(16), a.dp(13), a.dp(16), a.dp(13)); isClickable = true
            put(a.text(b.title, 15f, Th.ink, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, 0, WRAP, 1f)
            put(a.text(b.kind.uppercase(), 11f, Th.sub, true), WRAP, WRAP, 0f, 8, 0, 0, 0)
            setOnClickListener { s.dismiss(); stage(android.net.Uri.fromFile(Store.bookFile(b))) }
        }, MATCH, WRAP, 0f, 0, 0, 0, 6)
        s.show()
    }

    private fun dir() = File(a.cacheDir, "tr").apply { mkdirs() }

    private fun stage(uri: android.net.Uri) {
        textStatusDoc(L("Opening the document…", "Ouverture du document…"))
        Thread {
            try {
                val r = Library.stage(a, uri, dir())
                a.post(Runnable { if (destroyed) return@Runnable; staged?.first?.delete(); staged = if (preBook != null) Triple(r.first, r.second, preBook.title) else r; doneBox.visibility = View.GONE; drawStaged() })
            } catch (e: Library.Fail) {
                a.post(Runnable { textStatusDoc(""); a.toast(when (e.code) { "unsupported" -> L("This format cannot be translated. Use PDF, EPUB, MOBI, DOCX or TXT.", "Ce format ne peut pas être traduit. Utilisez PDF, EPUB, MOBI, DOCX ou TXT."); "big" -> L("This file is too large (150 MB maximum).", "Ce fichier est trop volumineux (150 Mo maximum)."); else -> L("This file could not be opened.", "Ce fichier n’a pas pu être ouvert.") }) })
            } catch (e: Throwable) { a.post(Runnable { textStatusDoc(""); a.toast(L("This file could not be opened.", "Ce fichier n’a pas pu être ouvert.")) }) }
        }.start()
    }

    private fun textStatusDoc(t: String) { if (docMode) { docInfo.removeAllViews(); if (t.isNotEmpty()) docInfo.put(a.text(t, 13.5f, Th.sub)) } }

    private fun drawStaged() {
        docInfo.removeAllViews()
        val s = staged ?: return
        docInfo.put(a.vbox {
            background = a.rounded(Th.card, 20f, Th.line); setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16))
            put(a.hbox {
                put(a.icon(R.drawable.ic_doc, Th.accent, 26), a.dp(26), a.dp(26), 0f, 0, 0, 12, 0)
                put(a.vbox {
                    put(a.text(s.third, 15.5f, Th.ink, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                    put(a.text(s.second.uppercase() + "  ·  " + sizeText(s.first.length()), 12.5f, Th.sub), MATCH, WRAP, 0f, 0, 2, 0, 0)
                }, 0, WRAP, 1f)
            }, MATCH, WRAP, 0f, 0, 0, 0, 14)
            put(a.pill(L("Translate  ", "Traduire  ") + Tr.name(src) + " → " + Tr.name(dst)) { runDoc() })
        }, MATCH, WRAP, 0f, 0, 0, 0, 14)
    }

    private fun sizeText(n: Long) = if (n >= 1024 * 1024) String.format("%.1f MB", n / 1048576.0) else (n / 1024).toString() + " KB"

    private fun ckpt(s: Triple<File, String, String>): File = File(dir(), "ck_" + (s.third + s.first.length() + src + dst).hashCode().toString(16) + ".part")
    private fun esc(t: String) = t.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")
    private fun unesc(t: String): String { val sb = StringBuilder(); var i = 0; while (i < t.length) { val c = t[i]; if (c == '\\' && i + 1 < t.length) { i++; sb.append(when (t[i]) { 'n' -> '\n'; 't' -> '\t'; else -> t[i] }) } else sb.append(c); i++ }; return sb.toString() }

    private fun runDoc() {
        val s = staged ?: return
        if (busy) return
        busy = true; cancelled = false; doneBox.visibility = View.GONE; panel.visibility = View.VISIBLE
        a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val title = L("Translating", "Traduction en cours")
        KeepAlive.start(a, title, s.third, -1)
        phase.text = L("Reading the document…", "Lecture du document…"); detail.text = ""; line.fraction = 0f; line.visibility = View.GONE; indet.setBusy(true)
        val from = src; val to = dst
        Thread {
            var html: String? = null; var noteTitle = ""; var err: String? = null; var words = 0; var skipped = 0
            val eng = Tr.Engine(from, to)
            try {
                val blocks = DocExtract.read(a, s.first, s.second, { i, n -> if (i % 5 == 0 || i == n) a.post(Runnable { if (!destroyed) detail.text = L("Reading page $i of $n…", "Lecture de la page $i sur $n…") }) }, { cancelled || destroyed })
                if (blocks.none { it.translatable }) throw IllegalStateException("empty")
                a.post(Runnable { if (!destroyed) { phase.text = L("Preparing the language models…", "Préparation des modèles de langue…"); detail.text = "" } })
                eng.prepare({ cancelled || destroyed }) { sec -> if (sec >= 2) a.post(Runnable { if (!destroyed) detail.text = L("Downloading the models (about 30 MB each, once)… ${sec}s", "Téléchargement des modèles (environ 30 Mo chacun, une fois)… ${sec}s") }) }

                // earlier progress of this very translation
                val ck = ckpt(s); val done = HashMap<Int, String>()
                try { if (ck.exists()) ck.forEachLine { l -> val k = l.indexOf('\t'); if (k > 0) l.substring(0, k).toIntOrNull()?.let { done[it] = unesc(l.substring(k + 1)) } } } catch (e: Throwable) {}
                val total = blocks.sumOf { if (it.translatable) it.text.length.toLong() else 0L }.coerceAtLeast(1L)
                val texts = arrayOfNulls<String>(blocks.size)
                val doneChars = java.util.concurrent.atomic.AtomicLong(0); val freshChars = java.util.concurrent.atomic.AtomicLong(0)
                val doneBlocks = java.util.concurrent.atomic.AtomicInteger(0); val skippedN = java.util.concurrent.atomic.AtomicInteger(0)
                val stop = java.util.concurrent.atomic.AtomicBoolean(false)
                var fatal: Tr.Fail? = null
                val t0 = SystemClock.uptimeMillis()
                val out = try { ck.bufferedWriter().also { w -> done.forEach { (i, t) -> w.write("$i\t${esc(t)}\n") }; w.flush() } } catch (e: Throwable) { null }

                // what is left to do: paragraphs without letters and paragraphs finished earlier are settled at once
                val todo = ArrayList<Int>()
                for ((i, b) in blocks.withIndex()) {
                    if (!b.translatable) { texts[i] = b.text; doneBlocks.incrementAndGet(); continue }
                    words += b.text.split(' ').size
                    val prev = done[i]
                    if (prev != null) { texts[i] = prev; doneChars.addAndGet(b.text.length.toLong()); doneBlocks.incrementAndGet() } else todo.add(i)
                }
                // neighbouring short paragraphs travel together in one call to the translator
                val batches = ArrayList<IntArray>(); var cur = ArrayList<Int>(); var curLen = 0
                fun closeBatch() { if (cur.isNotEmpty()) { batches.add(cur.toIntArray()); cur = ArrayList(); curLen = 0 } }
                for (i in todo) {
                    val len = blocks[i].text.length
                    if (blocks[i].text.contains('\n') || len > 900) { closeBatch(); batches.add(intArrayOf(i)); continue }
                    if (cur.isNotEmpty() && (curLen + len > 1100 || cur.size >= 12)) closeBatch()
                    cur.add(i); curLen += len + 1
                }
                closeBatch()

                // two translators side by side when the phone has the memory for it
                val memClass = (a.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).memoryClass
                val workers = if (batches.size >= 4 && memClass >= 192 && Runtime.getRuntime().availableProcessors() >= 4) 2 else 1
                val shared = Tr.newCache()
                val next = java.util.concurrent.atomic.AtomicInteger(0)
                val lock = Any()
                a.post(Runnable { if (!destroyed) { phase.text = L("Translating…", "Traduction…"); indet.setBusy(false); line.visibility = View.VISIBLE } })
                val threads = (0 until workers).map { w ->
                    Thread {
                        val e2 = if (w == 0) eng else Tr.Engine(from, to, shared)
                        try {
                            if (w != 0) e2.prepare({ stop.get() }) {}
                            while (!stop.get()) {
                                val k = next.getAndIncrement(); if (k >= batches.size) break
                                val ids = batches[k]
                                val res: List<String> = try {
                                    if (ids.size == 1) listOf(e2.text(blocks[ids[0]].text) { stop.get() }) else e2.batch(ids.map { blocks[it].text }) { stop.get() }
                                } catch (e: Tr.Fail) {
                                    if (e.kind == "cancelled") break
                                    skippedN.addAndGet(ids.size); ids.map { blocks[it].text }          // a stubborn paragraph stays as it was instead of ending the job
                                }
                                synchronized(lock) {
                                    for ((j, i) in ids.withIndex()) { texts[i] = res[j]; try { out?.write("$i\t${esc(res[j])}\n") } catch (e: Throwable) {} }
                                }
                                var c = 0L; for (i in ids) c += blocks[i].text.length
                                doneChars.addAndGet(c); freshChars.addAndGet(c); doneBlocks.addAndGet(ids.size)
                            }
                        } catch (e: Tr.Fail) { if (e.kind != "cancelled") { synchronized(lock) { if (fatal == null) fatal = e }; stop.set(true) } }
                        catch (e: Throwable) { synchronized(lock) { if (fatal == null) fatal = Tr.Fail("other", e.message ?: "") }; stop.set(true) }
                        finally { if (w != 0) e2.close() }
                    }.also { it.start() }
                }
                var last = 0L
                while (threads.any { it.isAlive }) {
                    try { Thread.sleep(250) } catch (e: InterruptedException) {}
                    if (cancelled || destroyed) stop.set(true)
                    val now = SystemClock.uptimeMillis()
                    if (now - last > 600) {
                        last = now; try { synchronized(lock) { out?.flush() } } catch (e: Throwable) {}
                        val dc = doneChars.get(); val frac = dc.toFloat() / total
                        val rate = freshChars.get() * 1000f / Math.max(1L, now - t0)
                        val etaS = if (freshChars.get() > 1500 && rate > 20f) ((total - dc) / rate).toInt() else -1
                        val pct = (frac * 100).toInt(); val idx = doneBlocks.get()
                        a.post(Runnable { if (!destroyed) {
                            line.fraction = frac
                            detail.text = L("$pct %  ·  paragraph $idx of ${blocks.size}", "$pct %  ·  paragraphe $idx sur ${blocks.size}") + (if (etaS >= 0) "  ·  " + L("about ${etaText(etaS)} left", "environ ${etaText(etaS)} restantes") else "")
                        } })
                        KeepAlive.update(a, title, s.third + " · " + pct + " %", pct)
                    }
                }
                for (t in threads) try { t.join() } catch (e: InterruptedException) {}
                if (cancelled || destroyed) throw Tr.Fail("cancelled", "cancelled")
                fatal?.let { throw it }
                skipped = skippedN.get()
                val texts2 = ArrayList<String>(blocks.size)
                for ((i, b) in blocks.withIndex()) texts2.add(texts[i] ?: b.text)
                try { out?.close() } catch (e: Throwable) {}
                a.post(Runnable { if (!destroyed) { phase.text = L("Building the document…", "Construction du document…"); line.fraction = 1f; detail.text = "" } })
                html = DocText.toHtml(blocks, texts2)
                noteTitle = (s.third.substringBeforeLast('.', s.third) + " (" + to.uppercase() + ")").take(100)
                try { ck.delete() } catch (e: Throwable) {}
            } catch (e: Tr.Fail) { err = failText(e) }
            catch (e: Ocr.Unavailable) { err = L("Text recognition is not ready for scanned pages (turn the internet on once).", "La reconnaissance du texte n’est pas prête pour les pages scannées (activez Internet une fois).") }
            catch (e: OutOfMemoryError) { err = L("This document is too large for the phone’s memory. Split it into parts and try again.", "Ce document est trop volumineux pour la mémoire du téléphone. Découpez-le en parties et réessayez.") }
            catch (e: IllegalStateException) { err = L("No text was found in this document (a scan with unreadable text?).", "Aucun texte trouvé dans ce document (scan illisible ?).") }
            catch (e: Throwable) { err = L("The document could not be translated. Try again: your progress is kept.", "Le document n’a pas pu être traduit. Réessayez : votre progression est conservée.") }
            finally { eng.close(); KeepAlive.stop(a) }
            val h = html; val w = words; val sk = skipped; val nt = noteTitle
            a.post(Runnable {
                busy = false; a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                // the note is made here, on the main thread: the store is not safe to change from the worker
                var n: Note? = null
                if (h != null) try {
                    n = NoteMaker.create(nt, h)
                    val cat = Store.cats.firstOrNull { it.name == "Translations" || it.name == "Traductions" } ?: Store.addCat(L("Translations", "Traductions"))
                    n.cat = cat.id; Store.touch(n); Store.flush(); Store.changed()
                } catch (e: Throwable) { n = null; err = L("The translation is done but could not be saved. Try again: your progress is kept.", "La traduction est terminée mais n’a pas pu être enregistrée. Réessayez : votre progression est conservée.") }
                if (destroyed) return@Runnable
                indet.setBusy(false); panel.visibility = View.GONE
                if (n != null) { resultNote = n; showDone(n, w, sk) } else if (err != null) a.toast(err!!)
            })
        }.start()
    }

    private fun etaText(s: Int) = if (s >= 3600) (s / 3600).toString() + " h " + (s % 3600 / 60) + " min" else if (s >= 90) (s / 60).toString() + " min" else "$s s"

    private fun showDone(n: Note, words: Int, skipped: Int) {
        doneBox.removeAllViews(); doneBox.visibility = View.VISIBLE
        doneBox.put(a.vbox {
            background = a.rounded(Th.card, 20f, Th.line); setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16))
            put(a.hbox {
                put(a.icon(R.drawable.ic_check_circle, Th.accent, 26), a.dp(26), a.dp(26), 0f, 0, 0, 10, 0)
                put(a.text(L("Translation finished", "Traduction terminée"), 17f, Th.ink, true), 0, WRAP, 1f)
            }, MATCH, WRAP, 0f, 0, 0, 0, 6)
            put(a.text(L("Saved as a separate note in “Translations”: ${n.title}. About $words words.", "Enregistré comme note séparée dans « Traductions » : ${n.title}. Environ $words mots.") + (if (skipped > 0) "\n" + L("$skipped paragraph(s) could not be translated and were kept as they were.", "$skipped paragraphe(s) n’ont pas pu être traduits et sont restés tels quels.") else ""), 13.5f, Th.sub).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
            put(a.pill(L("Open the note", "Ouvrir la note")) { a.push(EditorScreen(a, n.id)) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
            put(a.pill(L("Read as PDF in my library", "Lire en PDF dans ma bibliothèque"), false) { savePdf(n, 2) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
            put(a.pill(L("Save as PDF", "Enregistrer en PDF"), false) { savePdf(n, 0) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
            put(a.pill(L("Share as PDF", "Partager en PDF"), false) { savePdf(n, 1) })
        }, MATCH, WRAP, 0f, 0, 0, 0, 12)
    }

    private var pdfBusy = false

    /** [mode] 0 save in Documents/Notia, 1 share, 2 add to the library. The PDF is built on a worker thread; a long document takes a little while. */
    private fun savePdf(n: Note, mode: Int) {
        if (pdfBusy) { a.toast(L("The PDF is already being built…", "Le PDF est déjà en cours de création…")); return }
        pdfBusy = true
        a.toast(L("Building the PDF… a long document can take a minute.", "Création du PDF… un long document peut prendre une minute."))
        a.requestStorage { ok ->
            Thread {
                var msg: String? = null; var file: File? = null
                try {
                    val bytes = Exporter.pdfBytes(n)
                    file = Exporter.write(a, n.title.replace(Regex("[^\\p{L}\\p{N} _.-]"), "").trim().ifEmpty { "Translation" } + ".pdf", bytes)
                    when (mode) {
                        2 -> { Library.import(a, android.net.Uri.fromFile(file)); msg = L("Added to your library as a PDF.", "Ajouté à votre bibliothèque en PDF.") }
                        0 -> { val where = if (ok) ScanStore.save(a, file) else null
                            msg = if (where != null) L("PDF saved in Documents/Notia.", "PDF enregistré dans Documents/Notia.") else L("The PDF could not be saved to your storage. Use “Read as PDF in my library” or Share.", "Le PDF n’a pas pu être enregistré sur votre stockage. Utilisez « Lire en PDF dans ma bibliothèque » ou Partager.") }
                    }
                } catch (e: OutOfMemoryError) { msg = L("This document is too large to turn into a PDF in one go. Try again after closing other apps.", "Ce document est trop volumineux pour être converti en PDF d’un coup. Réessayez après avoir fermé d’autres applications.")
                } catch (e: Throwable) { msg = L("The PDF could not be created.", "Le PDF n’a pas pu être créé.") }
                val f = file
                a.post(Runnable {
                    pdfBusy = false
                    if (mode == 1 && f != null && msg == null) Exporter.shareFile(a, f, Exporter.MIME_PDF) else if (msg != null) a.toast(msg)
                })
            }.start()
        }
    }

    // ---------------------------------------------------------------- leaving
    private fun leave() { if (!onBack()) a.pop() }

    override fun onBack(): Boolean {
        if (!busy) return false
        a.confirm(L("Stop the translation?", "Arrêter la traduction ?"), L("Your progress is kept: starting again resumes where it stopped.", "Votre progression est conservée : relancer reprend là où elle s’est arrêtée."), L("Stop", "Arrêter")) { cancelled = true; a.pop() }
        return true
    }

    override fun view(): View = root
    override fun onDestroy() {
        destroyed = true; cancelled = true; textBar.setBusy(false); indet.setBusy(false); ui.removeCallbacksAndMessages(null)
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try { staged?.first?.delete() } catch (e: Throwable) {}
    }
}

/** The language models stored on the phone: see them, download one in advance, or free the space. */
object TranslateUi {
    fun modelsSheet(a: MainActivity) {
        val s = Sheet(a, L("Offline language models", "Modèles de langue hors ligne"))
        s.body.put(a.text(L("Each language is about 30 MB, downloaded once by Google Play services. After that, translation works without internet.", "Chaque langue pèse environ 30 Mo, téléchargée une fois par les services Google Play. Ensuite, la traduction fonctionne sans Internet."), 13.5f, Th.sub).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        val bar = BusyBar(a, Th.accent).also { it.setBusy(true) }
        s.body.put(bar, MATCH, WRAP, 0f, 0, 0, 0, 8)
        val list = a.vbox()
        s.body.put(list, MATCH, WRAP)
        s.setOnDismissListener { bar.setBusy(false) }
        lateinit var load: () -> Unit
        load = {
            bar.setBusy(true)
            Thread {
                val have = Tr.downloaded()
                a.post(Runnable {
                    bar.setBusy(false); list.removeAllViews()
                    for ((code, _, _) in Tr.LANGS) {
                        val on = code in have
                        list.put(a.hbox {
                            gravity = Gravity.CENTER_VERTICAL
                            background = a.rounded(Th.card, 14f, Th.line); setPadding(a.dp(16), a.dp(10), a.dp(8), a.dp(10))
                            put(a.text(Tr.name(code), 15.5f, Th.ink, true), 0, WRAP, 1f)
                            put(a.text(if (on) L("Delete", "Supprimer") else L("Download", "Télécharger"), 13.5f, if (on) Th.sub else Th.accent, true).apply {
                                setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10)); isClickable = true
                                setOnClickListener {
                                    text = L("Please wait…", "Patientez…"); isClickable = false; bar.setBusy(true)
                                    Thread {
                                        var failed = false
                                        try { if (on) Tr.delete(code) else Tr.download(code) } catch (e: Throwable) { failed = true }
                                        a.post(Runnable { if (failed) a.toast(L("Download failed. Check the internet connection.", "Échec du téléchargement. Vérifiez la connexion Internet.")); if (s.isShowing) load() })
                                    }.start()
                                }
                            })
                        }, MATCH, WRAP, 0f, 0, 0, 0, 6)
                    }
                })
            }.start()
        }
        load(); s.show()
    }
}
