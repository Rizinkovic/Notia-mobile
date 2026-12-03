package com.notia.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.notia.mobile.MainActivity
import com.notia.mobile.R
import com.notia.mobile.core.ChatStore
import com.notia.mobile.core.Md
import com.notia.mobile.core.Msg
import com.notia.mobile.core.Note
import com.notia.mobile.core.Store
import com.notia.mobile.net.Gemini
import com.notia.mobile.sys.BookText
import com.notia.mobile.sys.Exporter
import com.notia.mobile.sys.Ocr

/** Gemini key and model sheets, used by the chat and by Settings. */
object AiUi {
    private const val KEY_URL = "https://aistudio.google.com/apikey"

    fun keySheet(a: MainActivity, onSaved: () -> Unit) {
        val s = Sheet(a, L("Connect Gemini", "Connecter Gemini"))
        s.body.put(a.text(L("Ask questions about your books and get summaries with Google’s Gemini, using your own free API key. It takes a minute: create a key in Google AI Studio, then paste it here.",
            "Posez des questions sur vos livres et obtenez des résumés avec Gemini de Google, grâce à votre propre clé API gratuite. Cela prend une minute : créez une clé dans Google AI Studio, puis collez-la ici."), 14f, Th.ink).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        s.body.put(a.pill(L("Get a free key", "Obtenir une clé gratuite"), false) {
            try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(KEY_URL))) } catch (e: Exception) { a.toast(KEY_URL) }
        }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        val f = a.field("AIza…").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; setSingleLine(true) }
        s.body.put(f, MATCH, WRAP, 0f, 0, 0, 0, 8)
        val err = a.text("", 13f, Th.danger).apply { visibility = View.GONE }
        s.body.put(err, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(a.text(L("Your key is kept encrypted on this phone and is sent only to Google. On Google’s free plan, what you send may be used to improve its products, so avoid private documents. Needs the internet.",
            "Votre clé est conservée chiffrée sur ce téléphone et envoyée uniquement à Google. Avec l’offre gratuite de Google, ce que vous envoyez peut servir à améliorer ses produits : évitez les documents privés. Nécessite Internet."), 12f, Th.sub).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
        var working = false
        s.body.put(a.pill(L("Save and continue", "Enregistrer et continuer")) {
            val key = f.text.toString().trim()
            if (key.length < 20 || working) { err.text = L("Paste the whole key from Google AI Studio.", "Collez la clé complète de Google AI Studio."); err.visibility = View.VISIBLE; return@pill }
            working = true; err.visibility = View.GONE
            Thread {
                var msg: String? = null
                Gemini.saveKey(a, key)
                try { Gemini.models(a) } catch (e: Throwable) { Gemini.removeKey(a); msg = Gemini.explain(e) }
                a.post(Runnable {
                    working = false
                    if (msg != null) { err.text = msg; err.visibility = View.VISIBLE } else { s.dismiss(); onSaved() }
                })
            }.start()
        })
        s.show()
    }

    fun settingsSheet(a: MainActivity) {
        val s = Sheet(a, "Gemini")
        val has = Gemini.hasKey(a)
        s.body.put(a.text(if (has) L("A key is saved on this phone.", "Une clé est enregistrée sur ce téléphone.") else L("No key yet. You will be asked for one the first time you open Gemini in a book.", "Pas encore de clé. Elle vous sera demandée à la première ouverture de Gemini dans un livre."), 14f, Th.ink).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        s.body.put(a.text(L("Model", "Modèle"), 15f, Th.ink, true), MATCH, WRAP, 0f, 0, 0, 0, 6)
        val m = a.field(L("Automatic (Gemini 3.5 Flash first)", "Automatique (Gemini 3.5 Flash d’abord)")).apply { setText(Store.aiModel) }
        val chips = a.hbox()
        chips.put(a.chip(L("Automatic", "Automatique"), false, 0, { m.setText("") }), WRAP, WRAP, 0f, 0, 0, 8, 0)
        chips.put(a.chip("Gemini 3.5 Flash", false, 0, { m.setText(Gemini.PREFERRED) }), WRAP, WRAP, 0f, 0, 0, 8, 0)
        s.body.put(a.chipScroller(chips, 0), MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(m, MATCH, WRAP, 0f, 0, 0, 0, 12)
        s.body.put(a.pill(L("Save model", "Enregistrer le modèle")) { Store.aiModel = m.text.toString().trim(); Store.saveState(); s.dismiss(); a.toast(L("Saved.", "Enregistré.")) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(a.pill(if (has) L("Change key", "Changer la clé") else L("Add key", "Ajouter la clé"), false) { s.dismiss(); keySheet(a) {} }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        if (has) s.body.put(a.pill(L("Remove key", "Supprimer la clé"), false, true) {
            s.dismiss(); a.confirm(L("Remove the Gemini key?", "Supprimer la clé Gemini ?"), null, L("Remove", "Supprimer")) { Gemini.removeKey(a); a.toast(L("Key removed.", "Clé supprimée.")) }
        })
        s.show()
    }
}

/**
 * A chat about one book (or scanned document), answered by Gemini from the document's own text. Answers stream in as they are written,
 * are shown with real formatting, and the conversation is kept on this phone, one chat per book.
 */
class AiChatScreen(private val a: MainActivity, private val bookId: String, private val pct: Double) : Screen() {
    private val book = Store.books.firstOrNull { it.id == bookId }
    private val root = a.vbox { setBackgroundColor(Th.bg) }
    private val list = a.vbox()
    private val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false }
    private val status = a.text("", 12f, Th.sub)
    private val input = a.field(L("Ask about this book…", "Posez une question sur ce livre…"), false, 1).apply { maxLines = 4 }
    private val msgs: MutableList<Msg> = if (book != null) ChatStore.load(bookId) else ArrayList()
    private var system: String? = null
    private var pending: String? = null
    private var busy = false
    private var preparing = false
    private var destroyed = false
    private val maxW = (a.resources.displayMetrics.widthPixels * 0.88f).toInt()
    private val pal = AiMd.Pal(Th.ink, Th.accent, Th.sub, if (Store.dark) 0x33FFFFFF else 0x14000000, a.resources.displayMetrics.density)

    private class Bub(val block: LinearLayout, val text: TextView)

    init {
        root.put(a.pageHeader({ a.pop() }, a.vbox {
            put(a.text("Gemini", 16f, Th.ink, true))
            put(a.text(book?.title ?: "", 12f, Th.sub).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, MATCH, WRAP, 0f, 0, 2, 0, 0)
        }, a.iconBtn(R.drawable.ic_delete, L("Clear this chat", "Effacer cette discussion"), Th.sub) { clearChat() },
            a.iconBtn(R.drawable.ic_settings, L("Gemini settings", "Réglages Gemini"), Th.ink) { AiUi.settingsSheet(a) }))
        scroll.addView(list.apply { setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(12)) }, FrameLayout.LayoutParams(MATCH, WRAP))
        root.put(scroll, MATCH, 0, 1f)
        root.put(status, MATCH, WRAP, 0f, 20, 0, 20, 4)

        val lang = if (Store.lang == "fr") " Answer in French." else " Answer in English."
        val chips = a.hbox()
        val ask = listOf(
            L("Summarize the book", "Résumer le livre") to "Summarize this whole document.$lang",
            L("Summarize this chapter", "Résumer ce chapitre") to "Summarize the chapter or section where the reader is now.$lang",
            L("Key points", "Points clés") to "List the 10 most important points of this document, most important first.$lang",
            L("Explain simply", "Expliquer simplement") to "Explain the part where the reader is now in simple words, as to a beginner, with one everyday example.$lang",
        )
        for ((label, prompt) in ask) chips.put(a.chip(label, false, 0, { send(prompt, label) }), WRAP, WRAP, 0f, 0, 0, 8, 0)
        root.put(a.chipScroller(chips), MATCH, WRAP, 0f, 0, 6, 0, 6)

        val sendBtn = FrameLayout(a).apply {
            background = a.rounded(Th.accent, 24f); isClickable = true; contentDescription = L("Send", "Envoyer")
            addView(a.icon(R.drawable.ic_chat, Th.accentInk, 22), FrameLayout.LayoutParams(a.dp(22), a.dp(22), Gravity.CENTER))
            setOnClickListener { val q = input.text.toString().trim(); if (q.isNotEmpty()) send(q, q) }
        }
        root.put(a.hbox {
            gravity = Gravity.BOTTOM; setPadding(a.dp(16), 0, a.dp(16), a.dp(12))
            put(input, 0, WRAP, 1f, 0, 0, 8, 0)
            put(sendBtn, a.dp(48), a.dp(48))
        }, MATCH, WRAP)

        if (msgs.isEmpty()) welcome() else { for (m in msgs) if (m.mine) addMine(m.text) else { val b = modelBubble(); show(b, m.text); actions(b, m.text, m.summary) }; follow(true) }
        if (book == null) status.text = L("This book is no longer in the library.", "Ce livre n’est plus dans la bibliothèque.")
        else if (Gemini.hasKey(a)) prepare() else AiUi.keySheet(a) { prepare() }
    }

    private fun welcome() {
        val b = modelBubble()
        show(b, L("Hi! I have **${book?.title ?: ""}** open. Ask me anything about it, or tap a shortcut below. I can also summarize the whole book or the chapter you are reading and save it to your Notes.",
            "Bonjour ! J’ai **${book?.title ?: ""}** sous les yeux. Posez-moi vos questions, ou touchez un raccourci ci-dessous. Je peux aussi résumer tout le livre ou le chapitre en cours et l’enregistrer dans vos notes."))
    }

    private fun clearChat() {
        if (busy) { a.toast(L("Wait for the answer to finish.", "Attendez la fin de la réponse.")); return }
        if (msgs.isEmpty()) return
        a.confirm(L("Clear this chat?", "Effacer cette discussion ?"), L("The conversation with Gemini about this book is deleted from this phone.", "La discussion avec Gemini sur ce livre est supprimée de ce téléphone."), L("Clear", "Effacer")) {
            msgs.clear(); ChatStore.delete(bookId); list.removeAllViews(); welcome()
        }
    }

    // ---- the book's text ----
    private fun prepare() {
        val b = book ?: return
        status.text = L("Reading the book…", "Lecture du livre…"); preparing = true
        Thread {
            var msg: String? = null; var sys: String? = null
            try {
                val r = BookText.load(a, b) { i, n -> a.post(Runnable { if (!destroyed) status.text = L("Reading pages… $i/$n", "Lecture des pages… $i/$n") }) }
                if (r.text.isBlank()) msg = L("This document has no readable text (it may be a comic or an empty scan).", "Ce document n’a pas de texte lisible (bande dessinée ou scan vide ?).")
                else sys = systemPrompt(b.title, BookText.forModel(r.text, pct), r.ocr)
            } catch (e: Ocr.Unavailable) {
                msg = L("Text recognition is not ready yet. Turn the internet on for a moment so Google Play services can download it, then reopen this chat.", "La reconnaissance de texte n’est pas prête. Activez Internet un instant pour que les services Google Play la téléchargent, puis rouvrez cette discussion.")
            } catch (e: Throwable) { msg = L("This document could not be read.", "Ce document n’a pas pu être lu.") }
            a.post(Runnable {
                if (destroyed) return@Runnable
                preparing = false; system = sys; status.text = msg ?: ""
                val p = pending; pending = null
                if (p != null) { busy = false; if (sys != null) ask(p) else addModel(msg ?: "") }
            })
        }.start()
    }

    private fun systemPrompt(title: String, text: String, scanned: Boolean) = """You are Notia's reading assistant, inside a reading app on a phone. The user is reading "$title"${if (scanned) " (scanned pages read with OCR, so small recognition mistakes are possible)" else ""}.

How to answer:
- Ground answers in the document below. When it has the answer, give it, and add the page as (p. N) when [Page N] markers are present. When it does not, say so in one short sentence, then add what you know from general knowledge and label it "General knowledge:".
- Reply in the language of the user's last message.
- Lead with the answer. No preamble such as "Based on the document", no closing offers or questions. Keep it as short as the question allows.
- Format for a small screen with simple Markdown: **bold** for key terms, names and numbers; "- " bullets; "1." for steps; short paragraphs. Use "## " headings only for summaries. No tables, no HTML, no emojis, no horizontal rules.
- Summaries: "## " plus the title of the document or chapter, one short overview paragraph, "## Key points" as bullets that each start with a **bold** label, then "## Takeaways" with 3 bullets. For a whole book that has chapters, add "## By chapter" before the takeaways, one bullet per chapter. Never invent chapters, quotes or page numbers.
- $MARK shows where the user is reading now. It is not part of the document and you never mention it. "This chapter", "here" or "this part" means the chapter or section that contains it.

DOCUMENT:
$text"""

    // ---- chat ----
    private fun send(prompt: String, shown: String) {
        if (busy || book == null) return
        if (!Gemini.hasKey(a)) { AiUi.keySheet(a) { send(prompt, shown) }; return }
        input.setText("")
        addMine(shown); msgs.add(Msg(true, shown)); ChatStore.save(bookId, msgs); follow(true)
        if (system == null) {
            if (!preparing) { addModel(status.text.toString().ifEmpty { L("The book is not ready yet.", "Le livre n’est pas encore prêt.") }); return }
            pending = prompt; busy = true; return
        }
        ask(prompt)
    }

    /** What Gemini is sent: the earlier turns of this chat (alternating, starting with the user) and the new question. */
    private fun context(prompt: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (m in msgs.dropLast(1).takeLast(13)) {
            val r = if (m.mine) "user" else "model"
            if (out.isNotEmpty() && out.last().first == r) out[out.size - 1] = r to m.text else out.add(r to m.text)
        }
        while (out.isNotEmpty() && (out.first().first != "user" || out.last().first == "user")) { if (out.first().first != "user") out.removeAt(0) else out.removeAt(out.size - 1) }
        out.add("user" to prompt)
        return out
    }

    private fun ask(prompt: String) {
        val sys = system ?: return
        busy = true
        val bub = modelBubble(); bub.text.text = "…"; follow(true)
        val ctx = context(prompt)
        val summary = SUMMARY.containsMatchIn(prompt)
        var last = 0L
        Thread {
            val out: Result<String> = try {
                Result.success(Gemini.stream(a, sys, ctx) { partial ->
                    val now = SystemClock.uptimeMillis()
                    if (now - last > 140) { last = now; a.post(Runnable { if (!destroyed) { show(bub, partial); follow() } }) }
                })
            } catch (e: Throwable) { Result.failure(e) }
            a.post(Runnable {
                busy = false
                val t = out.getOrNull()
                if (t != null) { msgs.add(Msg(false, t, summary)); ChatStore.save(bookId, msgs) }   // kept even if the screen was left meanwhile
                if (destroyed) return@Runnable
                if (t != null) { show(bub, t); actions(bub, t, summary); follow(); if (summary) offerExport(t) }
                else {
                    list.removeView(bub.block)
                    val e = out.exceptionOrNull() ?: Exception()
                    val eb = addModel(Gemini.explain(e))
                    eb.block.addView(a.hbox { put(action(L("Try again", "Réessayer")) { list.removeView(eb.block); ask(prompt) }) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { setMargins(0, a.dp(2), 0, 0) })
                    if (e is Gemini.ApiError && (e.code == 401 || e.code == 403 || (e.code == 400 && e.api.contains("API key", true)))) AiUi.keySheet(a) {}
                }
            })
        }.start()
    }

    // ---- bubbles ----
    private fun follow(force: Boolean = false) {
        val atBottom = scroll.scrollY + scroll.height >= list.height - a.dp(140)
        if (force || atBottom) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun addMine(t: String) {
        val v = a.text(t, 15f, Th.accentInk).apply { background = a.rounded(Th.accent, 18f); setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10)); setLineSpacing(0f, 1.2f); maxWidth = maxW; setTextIsSelectable(true) }
        list.addView(v, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END; setMargins(0, a.dp(6), 0, a.dp(6)) })
    }

    private fun modelBubble(): Bub {
        val tv = a.text("", 15f, Th.ink).apply { background = a.rounded(Th.card, 18f, Th.line); setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10)); setLineSpacing(0f, 1.25f); maxWidth = maxW; setTextIsSelectable(true) }
        val block = a.vbox { put(tv, WRAP, WRAP) }
        list.addView(block, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.START; setMargins(0, a.dp(6), 0, a.dp(6)) })
        return Bub(block, tv)
    }

    private fun show(b: Bub, md: String) { b.text.text = AiMd.render(md, pal) }

    private fun addModel(md: String): Bub { val b = modelBubble(); show(b, md); return b }

    private fun action(label: String, f: () -> Unit): TextView = a.text(label, 13f, Th.accent, true).apply { setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8)); isClickable = true; setOnClickListener { f() } }

    private fun actions(b: Bub, md: String, summary: Boolean) {
        b.block.addView(a.hbox {
            put(action(L("Copy", "Copier")) { (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notia", AiMd.render(md, pal).toString())); a.toast(L("Copied.", "Copié.")) })
            put(action(L("Export to Notes", "Exporter vers les notes")) { exportToNotes(md, summary) })
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { setMargins(0, a.dp(2), 0, 0) })
    }

    // ---- export to Notes ----
    /** After a summary: ask whether to keep it as a note. */
    private fun offerExport(t: String) {
        val s = Sheet(a, L("Save this summary?", "Enregistrer ce résumé ?"))
        s.body.put(a.text(L("Export it to a new note. From there you can edit it and share it as PDF or Word.", "Exportez-le dans une nouvelle note. Vous pourrez ensuite la modifier et la partager en PDF ou Word."), 14f, Th.ink).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
        s.body.put(a.pill(L("Export to Notes", "Exporter vers les notes")) { s.dismiss(); exportToNotes(t, true) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(a.pill(L("Not now", "Pas maintenant"), false) { s.dismiss() })
        s.show()
    }

    private fun exportToNotes(t: String, summary: Boolean) {
        val title = ((if (summary) L("Summary", "Résumé") else "Gemini") + " — " + (book?.title ?: "")).take(90)
        saved(NoteMaker.create(title, Md.toHtml(t)))
    }

    private fun saved(n: Note) {
        val s = Sheet(a, L("Saved to Notes", "Enregistré dans les notes"))
        s.row(R.drawable.ic_doc, L("Open the note", "Ouvrir la note")) { a.push(EditorScreen(a, n.id)) }
        s.row(R.drawable.ic_share, L("Share as PDF", "Partager en PDF")) { share(n, true) }
        s.row(R.drawable.ic_share, L("Share as Word (DOCX)", "Partager en Word (DOCX)")) { share(n, false) }
        s.show()
    }

    private fun share(n: Note, pdf: Boolean) {
        a.toast(L("Preparing file…", "Préparation du fichier…"))
        Thread {
            try { val f = Exporter.fileFor(a, n, pdf); a.post(Runnable { Exporter.shareFile(a, f, if (pdf) Exporter.MIME_PDF else Exporter.MIME_DOCX) }) }
            catch (e: Throwable) { a.post(Runnable { a.toast(L("Export failed.", "L’export a échoué.")) }) }
        }.start()
    }

    override fun view(): View = root
    override fun onDestroy() { destroyed = true }

    private companion object {
        const val MARK = BookText.HERE
        val SUMMARY = Regex("(summar|résum|resum|synth[eè]se|tl;?dr|key points|points cl|most important points)", RegexOption.IGNORE_CASE)
    }
}
