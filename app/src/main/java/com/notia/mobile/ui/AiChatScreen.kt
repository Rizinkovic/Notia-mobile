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
import com.notia.mobile.core.AiContext
import com.notia.mobile.core.ChatStore
import com.notia.mobile.core.Md
import com.notia.mobile.core.Msg
import com.notia.mobile.core.Note
import com.notia.mobile.core.Store
import com.notia.mobile.net.Groq
import com.notia.mobile.sys.BookText
import com.notia.mobile.sys.Exporter
import com.notia.mobile.sys.Ocr

/** The Groq key and model sheets, used by the chat and by Settings. The key is asked for once, then kept. */
object AiUi {
    private fun open(a: MainActivity, url: String) { try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { a.toast(url) } }

    fun keySheet(a: MainActivity, onSaved: () -> Unit) {
        val s = Sheet(a, L("Connect the AI", "Connecter l’IA"))
        s.body.put(a.text(L("Notia’s AI answers questions about your books and writes summaries with Groq, which is free and fast. You need your own free key. You only enter it once.",
            "L’IA de Notia répond à vos questions sur vos livres et écrit des résumés avec Groq, gratuit et rapide. Il vous faut votre propre clé gratuite. Vous ne la saisissez qu’une seule fois."), 14f, Th.ink).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        s.body.put(a.text(L("How to get your free key", "Comment obtenir votre clé gratuite"), 15f, Th.ink, true), MATCH, WRAP, 0f, 0, 0, 0, 6)
        val steps = listOf(
            L("Tap “Open Groq Console” below.", "Touchez « Ouvrir la console Groq » ci-dessous."),
            L("Sign up or log in with Google, GitHub or your email. No credit card is needed.", "Inscrivez-vous ou connectez-vous avec Google, GitHub ou votre e-mail. Aucune carte bancaire n’est nécessaire."),
            L("Tap “Create API Key”, type a name such as Notia, then tap Submit.", "Touchez « Create API Key », saisissez un nom comme Notia, puis touchez Submit."),
            L("Copy the key. It starts with gsk_ and is shown only once.", "Copiez la clé. Elle commence par gsk_ et ne s’affiche qu’une seule fois."),
            L("Come back to Notia, tap Paste, then Save and continue.", "Revenez dans Notia, touchez Coller, puis Enregistrer et continuer."),
        )
        s.body.put(a.vbox {
            background = a.rounded(Th.card, 14f, Th.line); setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10))
            steps.forEachIndexed { i, t -> put(a.text("${i + 1}.  $t", 13.5f, Th.ink).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, if (i == 0) 0 else 6, 0, 0) }
        }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        s.body.put(a.pill(L("Open Groq Console", "Ouvrir la console Groq"), false) { open(a, Groq.KEYS_URL) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        val f = a.field("gsk_…").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; setSingleLine(true) }
        s.body.put(f, MATCH, WRAP, 0f, 0, 0, 0, 6)
        s.body.put(a.text(L("Paste from the clipboard", "Coller depuis le presse-papiers"), 13f, Th.accent, true).apply {
            setPadding(0, a.dp(4), 0, a.dp(8)); isClickable = true
            setOnClickListener {
                val c = (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                val t = if (c != null && c.itemCount > 0) c.getItemAt(0).coerceToText(a).toString().trim() else ""
                if (t.isEmpty()) a.toast(L("The clipboard is empty.", "Le presse-papiers est vide.")) else f.setText(t)
            }
        }, WRAP, WRAP)
        val err = a.text("", 13f, Th.danger).apply { visibility = View.GONE; setLineSpacing(0f, 1.15f) }
        s.body.put(err, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(a.text(L("Your key is kept encrypted on this phone and sent only to Groq. Notia sends Groq only the passages of the book needed to answer. Needs the internet.",
            "Votre clé est conservée chiffrée sur ce téléphone et envoyée uniquement à Groq. Notia n’envoie à Groq que les passages du livre nécessaires pour répondre. Nécessite Internet."), 12f, Th.sub).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
        var working = false
        val save = a.pill(L("Save and continue", "Enregistrer et continuer")) {}
        save.setOnClickListener {
            val key = f.text.toString().trim()
            if (working) return@setOnClickListener
            if (key.length < 20) { err.text = L("Paste the whole key (it starts with gsk_).", "Collez la clé complète (elle commence par gsk_)."); err.visibility = View.VISIBLE; return@setOnClickListener }
            working = true; err.visibility = View.GONE; save.alpha = 0.5f
            Thread {
                var msg: String? = null
                if (!Groq.saveKey(a, key)) msg = L("This phone could not store the key. Try again.", "Ce téléphone n’a pas pu enregistrer la clé. Réessayez.")
                else try { Groq.models(a) }
                catch (e: Groq.ApiError) { Groq.removeKey(a); msg = Groq.explain(e) }
                catch (e: Throwable) { Groq.removeKey(a); msg = L("Could not reach Groq to check the key. Check your internet connection and try again.", "Impossible de joindre Groq pour vérifier la clé. Vérifiez votre connexion Internet et réessayez.") }
                a.post(Runnable { working = false; save.alpha = 1f; if (msg != null) { err.text = msg; err.visibility = View.VISIBLE } else { s.dismiss(); onSaved() } })
            }.start()
        }
        s.body.put(save)
        s.show()
    }

    fun settingsSheet(a: MainActivity) {
        val s = Sheet(a, L("AI (Groq)", "IA (Groq)"))
        val has = Groq.hasKey(a)
        val status = a.text(if (has) L("Your key is saved on this phone. You will not be asked for it again.", "Votre clé est enregistrée sur ce téléphone. Elle ne vous sera plus demandée.") else L("No key yet. Notia asks for it the first time you open the AI in a book.", "Pas encore de clé. Notia la demande la première fois que vous ouvrez l’IA dans un livre."), 14f, Th.ink).apply { setLineSpacing(0f, 1.2f) }
        s.body.put(status, MATCH, WRAP, 0f, 0, 0, 0, 14)
        s.body.put(a.text(L("Model", "Modèle"), 15f, Th.ink, true), MATCH, WRAP, 0f, 0, 0, 0, 6)
        val m = a.field(L("Automatic", "Automatique")).apply { setText(Store.aiModel); setSingleLine(true) }
        val chips = a.hbox()
        chips.put(a.chip(L("Automatic", "Automatique"), false, 0, { m.setText("") }), WRAP, WRAP, 0f, 0, 0, 8, 0)
        for ((label, id) in listOf("GPT-OSS 120B" to "openai/gpt-oss-120b", "GPT-OSS 20B" to "openai/gpt-oss-20b", "Qwen 3.8" to "qwen/qwen3.8-27b")) chips.put(a.chip(label, false, 0, { m.setText(id) }), WRAP, WRAP, 0f, 0, 0, 8, 0)
        s.body.put(a.chipScroller(chips, 0), MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(m, MATCH, WRAP, 0f, 0, 0, 0, 10)
        s.body.put(a.pill(L("Save model", "Enregistrer le modèle")) { Store.aiModel = m.text.toString().trim(); Store.saveState(); s.dismiss(); a.toast(L("Saved.", "Enregistré.")) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        val result = a.text("", 13f, Th.sub).apply { visibility = View.GONE; setLineSpacing(0f, 1.2f) }
        if (has) s.body.put(a.pill(L("Test the connection", "Tester la connexion"), false) {
            result.visibility = View.VISIBLE; result.setTextColor(Th.sub); result.text = L("Testing…", "Test en cours…")
            Thread {
                Groq.refresh()
                val r = try { Groq.models(a); Groq.stream(a, listOf("user" to "Reply with the single word OK."), 20, { false }, {}, {}); null } catch (e: Throwable) { Groq.explain(e) }
                a.post(Runnable { result.setTextColor(if (r == null) Th.accent else Th.danger); result.text = r ?: L("Everything works.", "Tout fonctionne.") })
            }.start()
        }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(result, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(a.pill(if (has) L("Change key", "Changer la clé") else L("Add key", "Ajouter la clé"), false) { s.dismiss(); keySheet(a) {} }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        if (has) s.body.put(a.pill(L("Remove key", "Supprimer la clé"), false, true) {
            s.dismiss(); a.confirm(L("Remove the key?", "Supprimer la clé ?"), L("You will have to enter a key again to use the AI.", "Il faudra saisir une clé à nouveau pour utiliser l’IA."), L("Remove", "Supprimer")) { Groq.removeKey(a); a.toast(L("Key removed.", "Clé supprimée.")) }
        })
        s.show()
    }
}

/**
 * A chat about one book (or scanned document). Each question sends the AI only the passages that matter (free accounts have small limits),
 * the answer streams in with real formatting while dots animate, and the conversation is kept on this phone, one chat per book.
 */
class AiChatScreen(private val a: MainActivity, private val bookId: String, private val pct: Double) : Screen() {
    private enum class Mode { ASK, BOOK, HERE }

    private val book = Store.books.firstOrNull { it.id == bookId }
    private val root = a.vbox { setBackgroundColor(Th.bg) }
    private val list = a.vbox()
    private val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false }
    private val status = a.text("", 12f, Th.sub)
    private val busyBar = BusyBar(a, Th.accent)
    private val input = a.field(L("Ask about this book…", "Posez une question sur ce livre…"), false, 1).apply { maxLines = 4 }
    private val msgs: MutableList<Msg> = if (book != null) ChatStore.load(bookId) else ArrayList()
    private var doc: String? = null
    private var scanned = false
    private var pending: Pair<String, Mode>? = null
    private var busy = false
    private var preparing = false
    private var destroyed = false
    private val maxW = (a.resources.displayMetrics.widthPixels * 0.88f).toInt()
    private val pal = AiMd.Pal(Th.ink, Th.accent, Th.sub, if (Store.dark) 0x33FFFFFF else 0x14000000, a.resources.displayMetrics.density)

    /** One AI bubble: the answer text, a "working" row with dots and a phase, and the actions that appear when it is done. */
    private inner class Bub {
        val text: TextView = a.text("", 15f, Th.ink).apply { background = a.rounded(Th.card, 18f, Th.line); setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10)); setLineSpacing(0f, 1.25f); maxWidth = maxW; setTextIsSelectable(true); visibility = View.GONE }
        val phase: TextView = a.text("", 13f, Th.sub)
        val working: LinearLayout = a.hbox {
            gravity = Gravity.CENTER_VERTICAL; background = a.rounded(Th.card, 18f, Th.line); setPadding(a.dp(12), a.dp(6), a.dp(16), a.dp(6)); visibility = View.GONE
            put(DotsView(a, Th.accent), WRAP, WRAP)
            put(phase, WRAP, WRAP, 0f, 2, 0, 0, 0)
        }
        val block: LinearLayout = a.vbox { put(working, WRAP, WRAP); put(text, WRAP, WRAP) }
        init { list.addView(block, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.START; setMargins(0, a.dp(6), 0, a.dp(6)) }) }
        fun wait(p: String) { phase.text = p; working.visibility = View.VISIBLE; if (text.text.isEmpty()) text.visibility = View.GONE }
        fun show(md: String, cursor: Boolean = false) { working.visibility = View.GONE; text.visibility = View.VISIBLE; text.text = AiMd.render(if (cursor) "$md ▍" else md, pal) }
    }

    init {
        root.put(a.pageHeader({ a.pop() }, a.vbox {
            put(a.text(L("AI assistant", "Assistant IA"), 16f, Th.ink, true))
            put(a.text(book?.title ?: "", 12f, Th.sub).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, MATCH, WRAP, 0f, 0, 2, 0, 0)
        }, a.iconBtn(R.drawable.ic_delete, L("Clear this chat", "Effacer cette discussion"), Th.sub) { clearChat() },
            a.iconBtn(R.drawable.ic_settings, L("AI settings", "Réglages de l’IA"), Th.ink) { AiUi.settingsSheet(a) }))
        root.put(busyBar, MATCH, WRAP)
        scroll.addView(list.apply { setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(12)) }, FrameLayout.LayoutParams(MATCH, WRAP))
        root.put(scroll, MATCH, 0, 1f)
        root.put(status, MATCH, WRAP, 0f, 20, 0, 20, 4)

        val lang = if (Store.lang == "fr") " Answer in French." else " Answer in English."
        val chips = a.hbox()
        val shortcuts = listOf(
            Triple(L("Summarize the book", "Résumer le livre"), "Summarize this whole document.$lang", Mode.BOOK),
            Triple(L("Summarize this chapter", "Résumer ce chapitre"), "Summarize the chapter or section where the reader is now.$lang", Mode.HERE),
            Triple(L("Key points", "Points clés"), "List the 10 most important points of this document, most important first.$lang", Mode.BOOK),
            Triple(L("Explain simply", "Expliquer simplement"), "Explain the part where the reader is now in simple words, as to a beginner, with one everyday example.$lang", Mode.HERE),
        )
        for ((label, prompt, mode) in shortcuts) chips.put(a.chip(label, false, 0, { send(prompt, label, mode) }), WRAP, WRAP, 0f, 0, 0, 8, 0)
        root.put(a.chipScroller(chips), MATCH, WRAP, 0f, 0, 6, 0, 6)

        val sendBtn = FrameLayout(a).apply {
            background = a.rounded(Th.accent, 24f); isClickable = true; contentDescription = L("Send", "Envoyer")
            addView(a.icon(R.drawable.ic_chat, Th.accentInk, 22), FrameLayout.LayoutParams(a.dp(22), a.dp(22), Gravity.CENTER))
            setOnClickListener { val q = input.text.toString().trim(); if (q.isNotEmpty()) send(q, q, classify(q)) }
        }
        root.put(a.hbox {
            gravity = Gravity.BOTTOM; setPadding(a.dp(16), 0, a.dp(16), a.dp(12))
            put(input, 0, WRAP, 1f, 0, 0, 8, 0)
            put(sendBtn, a.dp(48), a.dp(48))
        }, MATCH, WRAP)

        if (msgs.isEmpty()) welcome() else { for (m in msgs) if (m.mine) addMine(m.text) else { val b = Bub(); b.show(m.text); actions(b, m.text, m.summary) }; follow(true) }
        if (book == null) status.text = L("This book is no longer in the library.", "Ce livre n’est plus dans la bibliothèque.")
        else if (Groq.hasKey(a)) prepare() else AiUi.keySheet(a) { prepare() }
    }

    private fun welcome() {
        Bub().show(L("Hi! I have **${book?.title ?: ""}** open. Ask me anything about it, or tap a shortcut below. I can also summarize the whole book or the chapter you are reading, and save it to your Notes.",
            "Bonjour ! J’ai **${book?.title ?: ""}** sous les yeux. Posez-moi vos questions, ou touchez un raccourci ci-dessous. Je peux aussi résumer tout le livre ou le chapitre en cours, et l’enregistrer dans vos notes."))
    }

    private fun clearChat() {
        if (busy) { a.toast(L("Wait for the answer to finish.", "Attendez la fin de la réponse.")); return }
        if (msgs.isEmpty()) return
        a.confirm(L("Clear this chat?", "Effacer cette discussion ?"), L("The conversation about this book is deleted from this phone.", "La discussion sur ce livre est supprimée de ce téléphone."), L("Clear", "Effacer")) {
            msgs.clear(); ChatStore.delete(bookId); list.removeAllViews(); welcome()
        }
    }

    // ---- the book's text ----
    private fun prepare() {
        val b = book ?: return
        status.text = L("Reading the book…", "Lecture du livre…"); preparing = true; busyBar.setBusy(true)
        Thread {
            var msg: String? = null; var text: String? = null; var ocr = false
            try {
                val r = BookText.load(a, b) { i, n -> a.post(Runnable { if (!destroyed) status.text = L("Reading pages… $i/$n", "Lecture des pages… $i/$n") }) }
                if (r.text.isBlank()) msg = L("This document has no readable text (it may be a comic or an empty scan).", "Ce document n’a pas de texte lisible (bande dessinée ou scan vide ?).") else { text = r.text; ocr = r.ocr }
            } catch (e: Ocr.Unavailable) {
                msg = L("Text recognition is not ready yet. Turn the internet on for a moment so Google Play services can download it, then reopen this chat.", "La reconnaissance de texte n’est pas prête. Activez Internet un instant pour que les services Google Play la téléchargent, puis rouvrez cette discussion.")
            } catch (e: Throwable) { msg = L("This document could not be read.", "Ce document n’a pas pu être lu.") }
            a.post(Runnable {
                if (destroyed) return@Runnable
                preparing = false; doc = text; scanned = ocr; status.text = msg ?: ""; busyBar.setBusy(busy)
                val p = pending; pending = null
                if (p != null) { busy = false; if (text != null) ask(p.first, p.second) else Bub().show(msg ?: "") }
            })
        }.start()
    }

    private fun systemPrompt() = """You are Notia's reading assistant, inside a reading app on a phone. The user is reading "${book?.title ?: ""}"${if (scanned) " (scanned pages read with OCR, so small recognition mistakes are possible)" else ""}. You only see EXCERPTS of the document, chosen for this request, never all of it.

Rules:
- Answer from the excerpts. Give a page as (p. N) only when the excerpt is marked [Page N]. If the excerpts do not contain the answer, say so in one sentence and suggest a more specific question; you may then add general knowledge, labelled "General knowledge:".
- Reply in the language of the user's last message.
- Lead with the answer. No preamble such as "Based on the excerpts", no closing offers or questions. As short as the question allows.
- Simple Markdown for a small screen: **bold** for key terms, names and numbers; "- " bullets; "1." for steps; short paragraphs. "## " headings only for summaries. No tables, HTML, emojis or horizontal rules.
- Summaries: "## " plus a title, one short overview paragraph, "## Key points" as bullets that each start with a **bold** label, then "## Takeaways" with 3 bullets. If you only saw excerpts of a long document, start with one short line saying the summary is based on key passages. Never invent chapters, quotes or pages."""

    // ---- chat ----
    private fun classify(q: String): Mode {
        if (!SUMMARY.containsMatchIn(q) || Regex("\\d").containsMatchIn(q)) return Mode.ASK
        return if (Regex("(chapter|chapitre|section|this part|cette partie|here|ici|page)", RegexOption.IGNORE_CASE).containsMatchIn(q)) Mode.HERE else Mode.BOOK
    }

    private fun send(prompt: String, shown: String, mode: Mode) {
        if (busy || book == null) return
        if (!Groq.hasKey(a)) { AiUi.keySheet(a) { send(prompt, shown, mode) }; return }
        input.setText("")
        addMine(shown); msgs.add(Msg(true, shown)); ChatStore.save(bookId, msgs); follow(true)
        if (doc == null) {
            if (!preparing) { Bub().show(status.text.toString().ifEmpty { L("The book is not ready yet.", "Le livre n’est pas encore prêt.") }); return }
            pending = prompt to mode; busy = true; return
        }
        ask(prompt, mode)
    }

    /** Earlier turns of this chat, short, alternating and starting with the user (the free limits are small). */
    private fun history(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (m in msgs.dropLast(1).takeLast(6)) {
            val r = if (m.mine) "user" else "assistant"
            val t = m.text.take(if (m.mine) 500 else 800)
            if (out.isNotEmpty() && out.last().first == r) out[out.size - 1] = r to t else out.add(r to t)
        }
        while (out.isNotEmpty() && (out.first().first != "user" || out.last().first == "user")) { if (out.first().first != "user") out.removeAt(0) else out.removeAt(out.size - 1) }
        return out
    }

    private fun ask(prompt: String, mode: Mode) {
        val text = doc ?: return
        busy = true; busyBar.setBusy(true)
        val bub = Bub(); bub.wait(if (mode == Mode.ASK) L("Searching the book…", "Recherche dans le livre…") else L("Reading the key parts…", "Lecture des passages clés…")); follow(true)
        val earlier = history()
        val summary = SUMMARY.containsMatchIn(prompt)
        // a short follow-up ("and the second one?") is searched together with the question before it
        val query = if (AiContext.terms(prompt).size < 3) (msgs.dropLast(1).lastOrNull { it.mine }?.text.orEmpty() + " " + prompt) else prompt
        var last = 0L
        Thread {
            var answer: String? = null; var failure: Throwable? = null
            try {
                for (budget in intArrayOf(AiContext.BUDGET, 6500, 3500)) {
                    val excerpts = when (mode) { Mode.ASK -> AiContext.pick(text, query, pct, budget); Mode.BOOK -> AiContext.sampleBook(text, budget); Mode.HERE -> AiContext.here(text, pct, budget) }
                    val messages = ArrayList<Pair<String, String>>()
                    messages.add("system" to systemPrompt() + "\n\nEXCERPTS:\n" + excerpts)
                    messages.addAll(earlier); messages.add("user" to prompt)
                    a.post(Runnable { if (!destroyed) bub.wait(L("Thinking…", "Réflexion…")) })
                    try {
                        answer = Groq.stream(a, messages, if (summary) 1400 else 1000, { destroyed },
                            { s -> a.post(Runnable { if (!destroyed) bub.wait(L("Free limit reached, continuing in $s s…", "Limite gratuite atteinte, reprise dans $s s…")) }) },
                            { partial ->
                                val now = SystemClock.uptimeMillis()
                                if (now - last > 120) { last = now; a.post(Runnable { if (!destroyed) { bub.show(partial, true); follow() } }) }
                            })
                        break
                    } catch (e: Groq.ApiError) { if (e.code == 413 && budget > 3500) { failure = e; continue } else throw e }
                }
            } catch (e: Throwable) { failure = e }
            val t = answer; val e = failure
            a.post(Runnable {
                busy = false; busyBar.setBusy(false)
                if (t != null) { msgs.add(Msg(false, t, summary)); ChatStore.save(bookId, msgs) }   // kept even if the screen was left meanwhile
                if (destroyed) return@Runnable
                if (t != null) { bub.show(t); actions(bub, t, summary); follow(); if (summary) offerExport(t) }
                else {
                    bub.block.removeAllViews()
                    bub.block.addView(a.text(AiMd.render(Groq.explain(e ?: Exception()), pal), 15f, Th.ink).apply { background = a.rounded(Th.card, 18f, Th.line); setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10)); setLineSpacing(0f, 1.25f); maxWidth = maxW; setTextIsSelectable(true) }, LinearLayout.LayoutParams(WRAP, WRAP))
                    bub.block.addView(a.hbox { put(action(L("Try again", "Réessayer")) { list.removeView(bub.block); ask(prompt, mode) }) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { setMargins(0, a.dp(2), 0, 0) })
                    if (e is Groq.ApiError && (e.code == 401 || e.code == 403)) { Groq.removeKey(a); AiUi.keySheet(a) {} }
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

    private fun action(label: String, f: () -> Unit): TextView = a.text(label, 13f, Th.accent, true).apply { setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8)); isClickable = true; setOnClickListener { f() } }

    private fun actions(b: Bub, md: String, summary: Boolean) {
        b.block.addView(a.hbox {
            gravity = Gravity.CENTER_VERTICAL
            put(action(L("Copy", "Copier")) { (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notia", AiMd.render(md, pal).toString())); a.toast(L("Copied.", "Copié.")) })
            put(a.text(L("Export to Notes", "Exporter vers les notes"), 13f, Th.accentInk, true).apply {
                background = a.rounded(Th.accent, 16f); setPadding(a.dp(14), a.dp(7), a.dp(14), a.dp(7)); isClickable = true
                setOnClickListener { exportToNotes(md, summary) }
            }, WRAP, WRAP, 0f, 4, 0, 0, 0)
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { setMargins(0, a.dp(2), 0, 0) })
    }

    // ---- export to Notes ----
    /** After a summary: offer to keep it as a note. */
    private fun offerExport(t: String) {
        val s = Sheet(a, L("Export this summary to Notes?", "Exporter ce résumé vers les notes ?"))
        s.body.put(a.text(L("It becomes a new note you can edit, then share as PDF or Word.", "Il devient une nouvelle note que vous pouvez modifier, puis partager en PDF ou Word."), 14f, Th.ink).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
        s.body.put(a.pill(L("Export to Notes", "Exporter vers les notes")) { s.dismiss(); exportToNotes(t, true) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(a.pill(L("Not now", "Pas maintenant"), false) { s.dismiss() })
        s.show()
    }

    private fun exportToNotes(t: String, summary: Boolean) {
        val title = ((if (summary) L("Summary", "Résumé") else L("AI answer", "Réponse IA")) + " — " + (book?.title ?: "")).take(90)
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
    override fun onDestroy() { destroyed = true; busyBar.setBusy(false) }

    private companion object {
        val SUMMARY = Regex("(summar|résum|resum|synth[eè]se|tl;?dr|key points|points cl|most important points)", RegexOption.IGNORE_CASE)
    }
}
