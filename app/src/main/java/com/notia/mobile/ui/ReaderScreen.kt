package com.notia.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.notia.mobile.MainActivity
import com.notia.mobile.R
import com.notia.mobile.books.BookException
import com.notia.mobile.books.TextBook
import com.notia.mobile.books.TocItem
import com.notia.mobile.books.openTextBook
import com.notia.mobile.core.Book
import com.notia.mobile.core.InkStore
import com.notia.mobile.core.Mark
import com.notia.mobile.core.Pen
import com.notia.mobile.core.Store
import com.notia.mobile.core.fmtTime
import com.notia.mobile.core.newId
import com.notia.mobile.sys.Ocr
import com.notia.mobile.sys.Reminders
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream

class ReaderScreen(private val a: MainActivity, bookId: String) : Screen() {
    private var aiPill: View? = null
    private val book: Book? = Store.books.firstOrNull { it.id == bookId }
    private val root = FrameLayout(a).apply { setBackgroundColor(Th.bg) }
    private val content = FrameLayout(a)
    private val stats = a.text("", 12f, Th.sub)
    private val bar = FrameLayout(a)
    private val ticker = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var pdf: PdfView? = null
    private val selBar = FrameLayout(a)
    private val penBar = PenBar(a) { undoInk() }
    private var inkSave: Runnable? = null
    private var webPen = false
    private var lastColor = HL_COLORS[0]
    private var webSel = ""
    private var tb: TextBook? = null
    private var toc: List<TocItem> = emptyList()
    private var pct = book?.pct ?: 0.0
    private var loaded = false
    private var visible = false
    private var destroyed = false
    private val page = Pages.nonce()

    private val tick = object : Runnable {
        override fun run() {
            val b = book ?: return
            if (loaded && visible && a.resumed) { Store.addRead(b, 5); updateStats() }
            if (!destroyed) ticker.postDelayed(this, 5000)
        }
    }

    init {
        val b = book
        val col = a.vbox()
        val hdr = a.pageHeader({ a.pop() }, a.vbox {
            put(a.text(b?.title ?: "", 16f, Th.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            put(stats, MATCH, WRAP, 0f, 0, 3, 0, 0)
        })
        col.put(hdr)
        col.put(content, MATCH, 0, 1f)
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        // glass toolbar: translucent tint, soft sheen and a hairline edge, floating above the page
        fun sep() = View(a).apply { setBackgroundColor(if (Store.dark) 0x33FFFFFF else 0x22000000) }
        val pill = a.hbox {
            background = a.glass(32f); elevation = a.dpf(10f); setPadding(a.dp(8), a.dp(6), a.dp(8), a.dp(6))
            put(a.iconBtn(R.drawable.ic_pen, L("Highlight", "Surligner"), lastColor, 22) { highlight(lastColor) }, a.dp(44), a.dp(44), 0f, 0, 0, 2, 0)
            put(a.iconBtn(R.drawable.ic_bookmark, L("Bookmark", "Marque-page"), Th.ink, 22) { bookmark() }, a.dp(44), a.dp(44), 0f, 0, 0, 2, 0)
            put(a.iconBtn(R.drawable.ic_ink, L("Draw with a stylus", "Dessiner avec un stylet"), Th.ink, 22) { penBar.toggle() }, a.dp(44), a.dp(44), 0f, 0, 0, 2, 0)
            if (b?.kind == "pdf") put(a.iconBtn(R.drawable.ic_doc, L("Extract the text of this page", "Extraire le texte de cette page"), Th.ink, 22) { pageText() }, a.dp(44), a.dp(44), 0f, 0, 0, 2, 0)
            put(sep(), 1, a.dp(24), 0f, 0, 0, 4, 0)
            put(a.iconBtn(R.drawable.ic_bullets, L("Contents, bookmarks and highlights", "Sommaire, marque-pages et surlignages"), Th.ink, 22) { panel(0) }, a.dp(44), a.dp(44))
        }
        bar.addView(pill, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        root.addView(bar, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).also { it.bottomMargin = a.dp(24) })

        // selection bar: appears while text is selected (long-press in a PDF, or select text in an ebook)
        val sel = a.hbox {
            background = a.glass(32f); elevation = a.dpf(10f); setPadding(a.dp(14), a.dp(6), a.dp(6), a.dp(6))
            for (c in HL_COLORS) put(View(a).apply {
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c); setStroke(a.dp(1), 0x66000000) }
                isClickable = true; contentDescription = L("Highlight in this colour", "Surligner dans cette couleur")
                setOnClickListener { lastColor = c; highlight(c) }
            }, a.dp(30), a.dp(30), 0f, 0, 0, 10, 0)
            put(a.iconBtn(R.drawable.ic_copy, L("Copy", "Copier"), Th.ink, 20) { copySelection() })
            if (b?.kind == "pdf") put(a.text(L("All", "Tout"), 14f, Th.accent, true).apply {
                setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10)); isClickable = true
                contentDescription = L("Select the whole page", "Sélectionner toute la page"); setOnClickListener { pdf?.selectAllOnPage() }
            }, WRAP, WRAP)
            put(a.iconBtn(R.drawable.ic_close, L("Clear selection", "Annuler la sélection"), Th.sub, 18) { clearSelection() })
        }
        selBar.addView(sel, FrameLayout.LayoutParams(WRAP, WRAP))
        selBar.visibility = View.GONE
        root.addView(selBar, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).also { it.bottomMargin = a.dp(92) })
        root.addView(penBar.view, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).also { it.bottomMargin = a.dp(92) })

        // the AI button: a glass pill at the top left of the page, under the header
        if (b != null) {
            val ai = a.hbox {
                background = a.glass(22f); elevation = a.dpf(8f); gravity = Gravity.CENTER_VERTICAL
                setPadding(a.dp(12), a.dp(8), a.dp(15), a.dp(8)); isClickable = true; alpha = 0f
                contentDescription = L("Ask the AI about this book", "Interroger l’IA sur ce livre")
                put(a.icon(R.drawable.ic_ai, 0xFF5B8CFF.toInt(), 18), a.dp(18), a.dp(18), 0f, 0, 0, 7, 0)
                put(a.text(L("Ask AI", "IA"), 14f, Th.ink, true))
                setOnClickListener { clearSelection(); a.push(AiChatScreen(a, b.id, pct)) }
                // a long press offers to remove the button, so it can be hidden right where it is
                setOnLongClickListener {
                    a.confirm(L("Hide the AI button?", "Masquer le bouton IA ?"), L("You can bring it back in Settings → AI → AI button in books.", "Vous pouvez le remettre dans Réglages → IA → Bouton IA dans les livres."), L("Hide", "Masquer")) {
                        Store.aiButton = false; Store.saveState(); Store.flush(); aiPill?.visibility = View.GONE
                    }
                    true
                }
            }
            aiPill = ai; ai.visibility = if (Store.aiButton) View.VISIBLE else View.GONE
            root.addView(ai, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).also { it.leftMargin = a.dp(16); it.topMargin = a.dp(72) })
            hdr.post { (ai.layoutParams as FrameLayout.LayoutParams).topMargin = hdr.height + a.dp(8); ai.requestLayout(); ai.animate().alpha(1f).setDuration(350).start() }
        }
        updateStats()
        if (b == null) message(L("This book is no longer in the library.", "Ce livre n’est plus dans la bibliothèque."), false) else open(b)
    }

    private fun updateStats() {
        val b = book ?: return
        val pg = if (b.total > 0) "  •  p. ${Math.max(1, Math.round(pct * (b.total - 1)).toInt() + 1)}/${b.total}" else ""
        stats.text = "${Math.round(pct * 100)}%$pg  •  ${fmtTime(b.time)}"
    }

    private fun message(msg: String, remove: Boolean) {
        content.removeAllViews()
        content.addView(a.vbox {
            gravity = Gravity.CENTER; setPadding(a.dp(32), 0, a.dp(32), 0)
            put(a.text(msg, 15f, Th.sub).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.2f) })
            if (remove && book != null) put(a.pill(L("Remove from library", "Retirer de la bibliothèque"), true, true) {
                com.notia.mobile.sys.Library.delete(book); Store.books.remove(book); Store.saveLib(); a.pop()
            }, WRAP, WRAP, 0f, 0, 20, 0, 0)
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        bar.visibility = View.GONE
    }

    private fun errorText(code: String) = when (code) {
        "drm" -> L("This book is protected by DRM and cannot be opened.", "Ce livre est protégé par DRM et ne peut pas être ouvert.")
        "kf8" -> L("This AZW3 uses a format Notia cannot read yet. Convert it to EPUB and add it again.", "Cet AZW3 utilise un format que Notia ne sait pas encore lire. Convertissez-le en EPUB puis ajoutez-le de nouveau.")
        "empty" -> L("This book appears to be empty.", "Ce livre semble vide.")
        "memory" -> L("This book is too large to open on this phone.", "Ce livre est trop volumineux pour être ouvert sur ce téléphone.")
        else -> L("This file could not be opened. It may be damaged.", "Ce fichier n’a pas pu être ouvert. Il est peut-être endommagé.")
    }

    private fun open(b: Book) {
        val file = Store.bookFile(b)
        content.addView(android.widget.ProgressBar(a).apply { isIndeterminate = true }, FrameLayout.LayoutParams(a.dp(32), a.dp(32), Gravity.CENTER))
        if (b.kind == "pdf") {
            val p = PdfView(a, file, pct, { f -> progress(f) }, { n -> if (b.total != n) { b.total = n; Store.saveLib() }; loaded = true; updateStats() },
                { message(L("This PDF could not be opened. It may be damaged or password-protected.", "Ce PDF n’a pas pu être ouvert. Il est peut-être endommagé ou protégé par mot de passe."), true) },
                { on -> selBar.visibility = if (on) View.VISIBLE else View.GONE })
            p.setHighlights(b.hl)
            if (b.page > 0) p.restore(b.page - 1, b.off.toFloat())
            p.setInk(InkStore.loadPdf(b.id), { saveInk() }, { penBar.show() })
            pdf = p
            // PdfScroll must be attached to get a width before it starts loading
            content.removeAllViews(); content.addView(p, FrameLayout.LayoutParams(MATCH, MATCH))
        } else {
            Thread {
                try {
                    val t = openTextBook(b.kind, file)
                    val items = t.toc()
                    a.post(Runnable { if (destroyed) t.close() else { tb = t; toc = items; startWeb(b) } })
                } catch (e: BookException) { a.post(Runnable { message(errorText(e.code), true) })
                } catch (e: Throwable) { a.post(Runnable { message(errorText("invalid"), true) }) }
            }.start()
        }
    }

    private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    private fun ok(mime: String, data: ByteArray) = WebResourceResponse(mime, "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(data))

    private inner class Bridge {
        @JavascriptInterface fun loaded() { a.post(Runnable {
            this@ReaderScreen.loaded = true
            for (i in content.childCount - 1 downTo 0) if (content.getChildAt(i) is android.widget.ProgressBar) content.removeViewAt(i)
            val hl = JSONArray(); book?.hl?.forEach { m -> m.text?.let { hl.put(JSONObject().put("t", it).put("c", hex(m.color))) } }
            web?.evaluateJavascript("applyHl($hl)", null)
            book?.let { web?.evaluateJavascript("applyInk(" + JSONObject.quote(InkStore.loadWeb(it.id)) + ")", null) }
        }) }
        @JavascriptInterface fun progress(p: Double) { a.post(Runnable { this@ReaderScreen.progress(p) }) }
        @JavascriptInterface fun anchor(i: Int, o: Double) { a.post(Runnable { book?.let { it.page = i + 1; it.off = o.coerceIn(0.0, 1.0); Store.saveLib() } }) }
        @JavascriptInterface fun highlight(text: String, color: String) { a.post(Runnable { addHighlight(text, try { Color.parseColor(color) } catch (e: Exception) { 0 }) }) }
        @JavascriptInterface fun sel(text: String) { a.post(Runnable { webSel = text; selBar.visibility = if (text.isNotBlank()) View.VISIBLE else View.GONE }) }
        @JavascriptInterface fun zoom(z: Double) { a.post(Runnable { Store.textZoom = z.toFloat().coerceIn(0.6f, 3f); Store.saveState() }) }
        @JavascriptInterface fun link(url: String) { a.post(Runnable { try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) {} }) }
        @JavascriptInterface fun ink(json: String) { book?.let { InkStore.saveWeb(it.id, json) } }
        @JavascriptInterface fun error() { a.post(Runnable { message(errorText("invalid"), true) }) }
    }

    private fun startWeb(b: Book) {
        val t = tb ?: return
        val w = WebView(a)
        web = w
        w.setBackgroundColor(Th.bg)
        w.settings.apply { javaScriptEnabled = true; allowFileAccess = false; allowContentAccess = false; setSupportZoom(false); blockNetworkLoads = false; mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW }
        w.addJavascriptInterface(Bridge(), "Notia")
        // Pinch to zoom is detected here, not in the page: a JavaScript touchmove handler would make the browser wait
        // for the script on every finger movement and make normal scrolling stutter.
        var acc = 1f; var lastZ = 0L
        val pinch = android.view.ScaleGestureDetector(a, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean { acc = 1f; lastZ = 0L; return true }
            override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                acc *= d.scaleFactor
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastZ > 80 && Math.abs(acc - 1f) > 0.02f) { w.evaluateJavascript("zoomMul($acc)", null); acc = 1f; lastZ = now }
                return true
            }
            override fun onScaleEnd(d: android.view.ScaleGestureDetector) { if (Math.abs(acc - 1f) > 0.005f) w.evaluateJavascript("zoomMul($acc)", null); acc = 1f }
        })
        val density = a.resources.displayMetrics.density
        fun cssPx(v: Float) = Math.round(v / density * 10) / 10.0
        w.setOnTouchListener { _, ev ->
            val tool = ev.getToolType(0)
            if (webPen || tool == android.view.MotionEvent.TOOL_TYPE_STYLUS || tool == android.view.MotionEvent.TOOL_TYPE_ERASER) {
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        webPen = true; penBar.show(); clearSelection()
                        val er = Pen.eraser || tool == android.view.MotionEvent.TOOL_TYPE_ERASER || (ev.buttonState and android.view.MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
                        w.evaluateJavascript("pb(${cssPx(ev.x)},${cssPx(ev.y)},'${Pen.css()}',${Pen.width},${Pen.highlighter},$er)", null)
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val sb = StringBuilder("[")
                        for (i in 0 until ev.historySize) sb.append(cssPx(ev.getHistoricalX(i))).append(',').append(cssPx(ev.getHistoricalY(i))).append(',')
                        sb.append(cssPx(ev.x)).append(',').append(cssPx(ev.y)).append(']')
                        w.evaluateJavascript("pm($sb)", null)
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { webPen = false; w.evaluateJavascript("pe()", null) }
                }
                true
            } else { pinch.onTouchEvent(ev); false }
        }
        val html = Pages.load(a, "reader.html", mapOf("%NONCE%" to page, "%BG%" to cssColor(Th.bg), "%INK%" to cssColor(Th.ink), "%SUB%" to cssColor(Th.sub),
            "%ACCENT%" to cssColor(Th.accent), "%HL%" to "#FFE08A", "%ZOOM%" to Store.textZoom.toString(), "%COMIC%" to t.comic.toString(), "%LOADING%" to L("Opening…", "Ouverture…"))).toByteArray(Charsets.UTF_8)
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                val u = r.url
                if (u.scheme != "https" || u.host != "notia.local") return blocked()
                val path = u.path ?: return blocked()
                return try {
                    when {
                        path == "/reader.html" -> ok("text/html", html)
                        path == "/content.html" -> ok("text/html", t.contentHtml().toByteArray(Charsets.UTF_8))
                        path.startsWith("/z/") || path.startsWith("/m/") -> t.resource(path.substring(3))?.let { WebResourceResponse(it.mime, null, 200, "OK", mapOf("Cache-Control" to "private, max-age=3600"), ByteArrayInputStream(it.data)) } ?: blocked()
                        else -> blocked()
                    }
                } catch (e: Exception) { blocked() }
            }
        }
        content.addView(w, 0, FrameLayout.LayoutParams(MATCH, MATCH))
        w.loadUrl("https://notia.local/reader.html?p=" + pct + (if (b.page > 0) "&a=" + (b.page - 1) + "&o=" + b.off else ""))
    }

    private fun progress(p: Double) {
        pct = p.coerceIn(0.0, 1.0)
        book?.let { b ->
            b.pct = pct
            pdf?.anchor()?.let { (pg, off) -> b.page = pg + 1; b.off = off.toDouble() }     // the exact page and spot, not just a percentage
            Store.saveLib()
        }
        updateStats()
    }

    private fun jump(p: Double) { pdf?.jump(p); web?.evaluateJavascript("jump($p)", null) }

    private fun hex(c: Int) = String.format("#%06X", (if (c != 0) c else HL_COLORS[0]) and 0xFFFFFF)

    private fun addHighlight(text: String, color: Int) {
        val b = book ?: return
        b.hl.add(Mark(newId(), pct, 0, text, color)); Store.saveLib(); a.toast(L("Highlight saved.", "Surlignage enregistré."))
    }

    /** Highlights the current selection in [color] (PDF: from the long-press selection, ebooks: from the text selection). */
    private fun highlight(color: Int) {
        val b = book ?: return
        val p = pdf
        if (p != null) {
            if (!p.hasSelection()) { a.toast(L("Long-press a word, drag the handles, then pick a colour.", "Appuyez longuement sur un mot, déplacez les poignées, puis choisissez une couleur.")); return }
            val m = p.highlightSelection(color) ?: return
            b.hl.add(m); Store.saveLib(); p.setHighlights(b.hl); a.toast(L("Highlight saved.", "Surlignage enregistré."))
            return
        }
        web?.evaluateJavascript("hl('${hex(color)}')") { v -> if (v != "true") a.toast(L("Select some text first, then pick a colour.", "Sélectionnez d’abord du texte, puis choisissez une couleur.")) }
    }

    private fun copySelection() {
        val t = pdf?.selectedText() ?: webSel
        if (t.isBlank()) return
        (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notia", t))
        a.toast(L("Copied.", "Copié."))
    }

    private fun clearSelection() {
        pdf?.clearSelection(); web?.evaluateJavascript("clearSel()", null); webSel = ""; selBar.visibility = View.GONE
    }

    private fun bookmark() {
        val b = book ?: return
        if (b.bm.any { Math.abs(it.pct - pct) < 0.004 }) { a.toast(L("Already bookmarked.", "Déjà dans les marque-pages.")); return }
        val pg = if (b.total > 0) Math.round(pct * (b.total - 1)).toInt() + 1 else 0
        b.bm.add(Mark(newId(), pct, pg, null)); b.bm.sortBy { it.pct }; Store.saveLib(); a.toast(L("Bookmark added.", "Marque-page ajouté."))
    }

    // ---- pen ink ----
    private fun saveInk() {
        val p = pdf ?: return; val b = book ?: return
        inkSave?.let { ticker.removeCallbacks(it) }
        inkSave = Runnable { InkStore.savePdf(b.id, p.inkMap()) }.also { ticker.postDelayed(it, 600) }
    }

    private fun undoInk() {
        val p = pdf
        if (p != null) { if (!p.undoInk()) a.toast(L("Nothing to undo.", "Rien à annuler.")); return }
        web?.evaluateJavascript("inkUndo()") { v -> if (v != "true") a.toast(L("Nothing to undo.", "Rien à annuler.")) }
    }

    // ---- text of the current page (OCR for scanned pages) ----
    private fun pageText() {
        val b = book ?: return; val p = pdf ?: return
        val idx = p.currentPage()
        val s = Sheet(a, L("Text of page ${idx + 1}", "Texte de la page ${idx + 1}"))
        val status = a.text(L("Reading the page…", "Lecture de la page…"), 14f, Th.sub)
        s.body.put(status, MATCH, WRAP, 0f, 0, 0, 0, 10)
        s.show()
        Thread {
            val f = Store.bookFile(b)
            val res: String? = try {
                val t = p.pageTextOrNull(idx)
                if (!t.isNullOrBlank()) t else Ocr.pageText(f, idx)
            } catch (e: Ocr.Unavailable) { null } catch (e: Throwable) { "" }
            a.post(Runnable {
                if (!s.isShowing) return@Runnable
                if (res == null) { status.text = L("Text recognition is not ready yet. Turn the internet on for a moment so Google Play services can download it, then try again.", "La reconnaissance de texte n’est pas prête. Activez Internet un instant pour que les services Google Play la téléchargent, puis réessayez."); return@Runnable }
                if (res.isBlank()) { status.text = L("No text was found on this page.", "Aucun texte trouvé sur cette page."); return@Runnable }
                s.body.removeView(status)
                s.body.put(a.text(res, 14f, Th.ink).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
                s.body.put(a.pill(L("Copy", "Copier"), false) {
                    (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notia", res)); a.toast(L("Copied.", "Copié."))
                }, MATCH, WRAP, 0f, 0, 0, 0, 8)
                s.body.put(a.pill(L("Save as a note", "Enregistrer dans une note")) {
                    val n = NoteMaker.create(b.title + " — p. ${idx + 1}", NoteMaker.htmlOfText(res)); s.dismiss(); a.push(EditorScreen(a, n.id))
                })
            })
        }.start()
    }

    // ---- panel: contents, bookmarks, highlights ----
    private fun panel(tab: Int) {
        val b = book ?: return
        val s = Sheet(a)
        val tabs = a.hbox(); val list = a.vbox()
        s.body.put(tabs, MATCH, WRAP, 0f, 0, 0, 0, 12); s.body.put(list)
        fun row(label: String, sub: String?, indent: Int, onTap: () -> Unit, onDelete: (() -> Unit)?) = list.put(a.hbox {
            background = a.pressable(Th.card, 14f, Th.line); setPadding(a.dp(14 + indent * 14), a.dp(10), a.dp(6), a.dp(10)); minimumHeight = a.dp(48)
            put(a.vbox {
                put(a.text(label, 15f, Th.ink, indent == 0).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
                if (sub != null) put(a.text(sub, 12f, Th.sub), MATCH, WRAP, 0f, 0, 2, 0, 0)
            }, 0, WRAP, 1f)
            if (onDelete != null) put(a.iconBtn(R.drawable.ic_delete, L("Delete", "Supprimer"), Th.sub, 18) { onDelete() })
            isClickable = true; setOnClickListener { s.dismiss(); onTap() }
        }, MATCH, WRAP, 0f, 0, 0, 0, 6)
        fun hint(t: String) = list.put(a.text(t, 14f, Th.sub).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 12, 0, 12)
        fun pageOf(m: Mark) = if (b.total > 0) "p. ${if (m.page > 0) m.page else Math.round(m.pct * (b.total - 1)).toInt() + 1}" else "${Math.round(m.pct * 100)}%"

        fun render(t: Int) {
            tabs.removeAllViews(); list.removeAllViews()
            for ((i, n) in listOf(L("Contents", "Sommaire"), L("Bookmarks", "Marque-pages"), L("Highlights", "Surlignages")).withIndex())
                tabs.put(a.chip(n, i == t, 0, { render(i) }), WRAP, WRAP, 0f, 0, 0, 8, 0)
            when (t) {
                0 -> if (b.kind == "pdf") {
                    hint(L("PDF files do not carry a table of contents here. Jump to any page:", "Les PDF n’ont pas de sommaire ici. Allez à une page :"))
                    val f = a.field(L("Page (1–${b.total})", "Page (1–${b.total})")).apply { inputType = InputType.TYPE_CLASS_NUMBER }
                    list.put(f, MATCH, WRAP, 0f, 0, 0, 0, 10)
                    list.put(a.pill(L("Go", "Aller")) {
                        val n = f.text.toString().toIntOrNull()
                        if (n != null && n in 1..Math.max(1, b.total)) { s.dismiss(); jump(if (b.total > 1) (n - 1).toDouble() / (b.total - 1) else 0.0) }
                    })
                } else if (toc.isNotEmpty()) toc.forEach { it -> row(it.title, null, Math.min(it.level, 3), { goTo(it.path, it.frag) }, null) }
                else {
                    hint(L("Loading…", "Chargement…"))
                    web?.evaluateJavascript("headings()") { v ->
                        try {
                            val arr = JSONArray(JSONTokener(v).nextValue() as String)
                            if (!s.isShowing) return@evaluateJavascript
                            list.removeAllViews()
                            if (arr.length() == 0) hint(L("This book has no table of contents.", "Ce livre n’a pas de sommaire."))
                            for (i in 0 until arr.length()) arr.getJSONObject(i).let { o -> row(o.getString("t"), null, Math.min(o.getInt("l"), 3), { goTo("", o.getString("f")) }, null) }
                        } catch (e: Exception) { list.removeAllViews(); hint(L("This book has no table of contents.", "Ce livre n’a pas de sommaire.")) }
                    }
                }
                1 -> { if (b.bm.isEmpty()) hint(L("No bookmarks yet. Tap the bookmark button while reading.", "Aucun marque-page. Touchez le bouton marque-page pendant la lecture."))
                    b.bm.forEach { m -> row(pageOf(m), "${Math.round(m.pct * 100)}%", 0, { jump(m.pct) }, { b.bm.remove(m); Store.saveLib(); render(1) }) } }
                else -> { if (b.hl.isEmpty()) hint(L("No highlights yet. Select text, then tap the pen.", "Aucun surlignage. Sélectionnez du texte puis touchez le stylo."))
                    b.hl.forEach { m -> row(m.text ?: "", pageOf(m), 0, { jump(m.pct) }, { b.hl.remove(m); Store.saveLib(); pdf?.setHighlights(b.hl); render(2) }) } }
            }
        }
        render(tab)
        s.show()
    }

    private fun goTo(path: String, frag: String) { web?.evaluateJavascript("goTo(${JSONObject.quote(path)},${JSONObject.quote(frag)})", null) }

    override fun view(): View = root
    override fun onShow() {
        aiPill?.visibility = if (Store.aiButton) View.VISIBLE else View.GONE
        visible = true; ticker.removeCallbacks(tick); ticker.postDelayed(tick, 5000)
    }
    override fun onHide() { visible = false; Store.flush() }

    override fun onDestroy() {
        destroyed = true; ticker.removeCallbacks(tick)
        inkSave?.let { ticker.removeCallbacks(it) }
        pdf?.let { p -> book?.let { InkStore.savePdf(it.id, p.inkMap()) } }
        pdf?.close(); pdf = null
        web?.let { w -> (w.parent as? ViewGroup)?.removeView(w); w.removeJavascriptInterface("Notia"); w.destroy() }; web = null
        tb?.close(); tb = null
        Store.flush(); Store.changed()
        Reminders.scheduleReading(a)
    }
}
