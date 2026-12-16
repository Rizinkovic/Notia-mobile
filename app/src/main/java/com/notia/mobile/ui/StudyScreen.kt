package com.notia.mobile.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.notia.mobile.MainActivity
import com.notia.mobile.core.StudyKit
import com.notia.mobile.core.Store

/** Studying a generated deck: an interactive quiz, model answers that open on tap, or flip cards. */
class StudyScreen(private val a: MainActivity, private val deck: StudyKit.Deck) : Screen() {
    private val root = a.vbox { setBackgroundColor(Th.bg) }
    private val stage = a.vbox()
    private val green = 0xFF2E9E5B.toInt()
    private var idx = 0
    private var score = 0
    private var answered = false
    private val order: List<Int> = (0 until deck.size).toList()
    private var flipped = false

    init {
        root.put(a.pageHeader({ a.pop() }, a.text(deck.title.ifBlank { L("Study", "Réviser") }, 20f, Th.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }))
        root.put(a.vscroll { setPadding(a.dp(20), a.dp(10), a.dp(20), a.dp(40)); put(stage) }, MATCH, 0, 1f)
        render()
    }

    override fun view(): View = root

    private fun render() {
        stage.removeAllViews()
        try {
            when (deck.kind) { StudyKit.Kind.MCQ -> quiz(); StudyKit.Kind.QUESTIONS -> questions(); StudyKit.Kind.CARDS -> cards() }
        } catch (e: Throwable) { stage.addView(a.text(L("Something went wrong showing this. Go back and try again.", "Une erreur s’est produite. Revenez en arrière et réessayez."), 14f, Th.sub)) }
    }

    private fun save() {
        val n = Store.addNote(null)
        n.title = (when (deck.kind) { StudyKit.Kind.MCQ -> L("Quiz: ", "QCM : "); StudyKit.Kind.QUESTIONS -> L("Questions: ", "Questions : "); else -> L("Flashcards: ", "Fiches : ") }) + deck.title
        n.html = StudyKit.toHtml(deck, Store.lang == "fr")
        Store.touch(n); Store.flush()
        a.toast(L("Saved as a note.", "Enregistré comme note."))
    }

    private fun saveBtn() = a.pill(L("Save as a note", "Enregistrer comme note"), false) { save() }

    // ------------------------------------------------------------------ multiple choice
    private fun quiz() {
        val items = deck.mcq
        if (idx >= items.size) {
            stage.put(a.text(L("Finished!", "Terminé !"), 24f, Th.ink, true).apply { gravity = Gravity.CENTER }, MATCH, WRAP, 0f, 0, 30, 0, 8)
            stage.put(a.text("$score / ${items.size}", 44f, Th.accent, true).apply { gravity = Gravity.CENTER }, MATCH, WRAP, 0f, 0, 0, 0, 6)
            val pct = score * 100 / Math.max(1, items.size)
            stage.put(a.text(when { pct >= 80 -> L("Excellent work.", "Excellent travail."); pct >= 50 -> L("Good, one more round will make it stick.", "Bien, un tour de plus et ce sera acquis."); else -> L("Keep going: review the notes and try again.", "Courage : relisez vos notes et réessayez.") }, 14f, Th.sub).apply { gravity = Gravity.CENTER }, MATCH, WRAP, 0f, 0, 0, 0, 22)
            stage.put(a.pill(L("Try again", "Recommencer")) { idx = 0; score = 0; answered = false; render() }, MATCH, WRAP, 0f, 0, 0, 0, 10)
            stage.put(saveBtn(), MATCH, WRAP)
            return
        }
        val q = items[order[idx]]
        stage.put(a.text(L("Question ${idx + 1} of ${items.size}", "Question ${idx + 1} sur ${items.size}"), 12.5f, Th.sub, true), MATCH, WRAP, 0f, 0, 0, 0, 8)
        stage.put(a.text(q.q, 18f, Th.ink, true).apply { setLineSpacing(0f, 1.15f) }, MATCH, WRAP, 0f, 0, 0, 0, 16)
        val optViews = ArrayList<LinearLayout>()
        val explain = a.vbox { visibility = View.GONE }
        val next = a.pill(if (idx == items.size - 1) L("See my score", "Voir mon score") else L("Next", "Suivante")) { idx++; answered = false; render() }.apply { visibility = View.GONE }
        for ((i, o) in q.options.withIndex()) {
            val row = a.hbox {
                gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12)); isClickable = true
                background = a.rounded(Th.card, 14f, Th.line)
                put(a.text(('A' + i).toString(), 14f, Th.accent, true), a.dp(26), WRAP)
                put(a.text(o, 15f, Th.ink).apply { setLineSpacing(0f, 1.1f) }, 0, WRAP, 1f)
            }
            optViews.add(row)
            row.setOnClickListener {
                if (answered) return@setOnClickListener
                answered = true
                if (i == q.answer) score++
                for ((k, v) in optViews.withIndex()) {
                    if (k == q.answer) v.background = a.rounded((green and 0x00FFFFFF) or 0x30000000, 14f, green, 1.6f)
                    else if (k == i) v.background = a.rounded((Th.danger and 0x00FFFFFF) or 0x30000000, 14f, Th.danger, 1.6f)
                }
                explain.removeAllViews()
                explain.put(a.text(if (i == q.answer) L("Correct!", "Correct !") else L("Not quite. The answer is ${'A' + q.answer}.", "Pas tout à fait. La réponse est ${'A' + q.answer}."), 15f, if (i == q.answer) green else Th.danger, true), MATCH, WRAP, 0f, 0, 0, 0, 4)
                if (q.why.isNotBlank()) explain.put(a.text(q.why, 14f, Th.ink).apply { setLineSpacing(0f, 1.15f) })
                explain.visibility = View.VISIBLE; next.visibility = View.VISIBLE
            }
            stage.put(row, MATCH, WRAP, 0f, 0, 0, 0, 10)
        }
        stage.put(explain, MATCH, WRAP, 0f, 2, 8, 2, 14)
        stage.put(next, MATCH, WRAP)
    }

    // ------------------------------------------------------------------ course questions
    private fun questions() {
        stage.put(a.text(L("Try to answer each question first, then tap it to see the model answer.", "Essayez d’abord de répondre à chaque question, puis touchez-la pour voir la réponse type."), 13f, Th.sub), MATCH, WRAP, 0f, 0, 0, 0, 12)
        for ((i, q) in deck.qa.withIndex()) {
            val ans = a.text(q.a, 14.5f, Th.ink).apply { setLineSpacing(0f, 1.2f); visibility = View.GONE; setTextIsSelectable(true) }
            stage.put(a.vbox {
                background = a.rounded(Th.card, 16f, Th.line); setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14)); isClickable = true
                put(a.text("${i + 1}. ${q.q}", 16f, Th.ink, true).apply { setLineSpacing(0f, 1.15f) })
                put(ans, MATCH, WRAP, 0f, 0, 10, 0, 0)
                put(a.text(L("Tap to show the answer", "Touchez pour voir la réponse"), 11.5f, Th.accent, true), MATCH, WRAP, 0f, 0, 8, 0, 0)
                setOnClickListener { ans.visibility = if (ans.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
            }, MATCH, WRAP, 0f, 0, 0, 0, 10)
        }
        stage.put(saveBtn(), MATCH, WRAP, 0f, 0, 8, 0, 0)
    }

    // ------------------------------------------------------------------ flashcards
    private fun cards() {
        val list = deck.cards
        val c = list[order[idx.coerceIn(0, list.size - 1)]]
        stage.put(a.text("${idx + 1} / ${list.size}", 12.5f, Th.sub, true).apply { gravity = Gravity.CENTER }, MATCH, WRAP, 0f, 0, 0, 0, 10)
        stage.put(a.vbox {
            gravity = Gravity.CENTER; isClickable = true; minimumHeight = a.dp(260)
            background = a.rounded(if (flipped) (Th.accent and 0x00FFFFFF) or 0x22000000 else Th.card, 22f, if (flipped) Th.accent else Th.line, 1.5f)
            setPadding(a.dp(22), a.dp(22), a.dp(22), a.dp(22))
            put(a.text(if (flipped) L("ANSWER", "RÉPONSE") else L("QUESTION", "QUESTION"), 11f, Th.accent, true).apply { gravity = Gravity.CENTER }, MATCH, WRAP, 0f, 0, 0, 0, 12)
            put(a.text(if (flipped) c.back else c.front, if (flipped) 17f else 20f, Th.ink, !flipped).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.2f) }, MATCH, WRAP)
            put(a.text(L("Tap to flip", "Touchez pour retourner"), 11.5f, Th.sub).apply { gravity = Gravity.CENTER }, MATCH, WRAP, 0f, 18, 0, 0, 0)
            setOnClickListener { flipped = !flipped; render() }
        }, MATCH, WRAP, 0f, 0, 0, 0, 16)
        stage.put(a.hbox {
            put(a.pill(L("Previous", "Précédente"), false) { if (idx > 0) { idx--; flipped = false; render() } }, 0, WRAP, 1f, 0, 0, 6, 0)
            put(a.pill(L("Next", "Suivante")) { if (idx < list.size - 1) { idx++; flipped = false; render() } else a.toast(L("That was the last card.", "C’était la dernière fiche.")) }, 0, WRAP, 1f, 6, 0, 0, 0)
        }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        stage.put(saveBtn(), MATCH, WRAP)
    }
}
