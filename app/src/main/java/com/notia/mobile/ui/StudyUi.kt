package com.notia.mobile.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.notia.mobile.MainActivity
import com.notia.mobile.R
import com.notia.mobile.core.StudyKit
import com.notia.mobile.core.Store
import com.notia.mobile.net.Groq
import com.notia.mobile.sys.Ocr
import com.notia.mobile.sys.Scanner
import java.io.File

/** Entry points of the study kit: choose a source (note, scan, document), choose what to make, wait for the AI, then study. */
object StudyUi {
    /** Settings entry: ask where the material comes from. */
    fun start(a: MainActivity) {
        val s = Sheet(a, L("Quiz & flashcards", "Quiz et fiches"))
        s.body.put(a.text(L("Choose what to learn from. Notia AI writes multiple-choice questions, course questions with answers, or flashcards.", "Choisissez ce que vous voulez réviser. Notia AI écrit des QCM, des questions de cours avec réponses, ou des fiches."), 13.5f, Th.sub).apply { setLineSpacing(0f, 1.15f) }, MATCH, WRAP, 0f, 0, 0, 0, 10)
        s.row(R.drawable.ic_edit, L("One of my notes (written)", "Une de mes notes (écrite)")) { pickNote(a) }
        s.row(R.drawable.ic_scan, L("Scan my notes with the camera", "Scanner mes notes avec l’appareil photo")) { scan(a) }
        s.row(R.drawable.ic_doc, L("A document (PDF, Word, EPUB, text…)", "Un document (PDF, Word, EPUB, texte…)")) { pickDoc(a) }
        s.show()
    }

    fun pickNote(a: MainActivity) {
        val s = Sheet(a, L("Choose a note", "Choisir une note"))
        val notes = Store.notes.filter { it.text.length > 40 }.sortedByDescending { it.modified }.take(80)
        if (notes.isEmpty()) s.body.put(a.text(L("You have no written notes long enough yet.", "Vous n’avez pas encore de note assez longue."), 14f, Th.sub))
        for (n in notes) s.body.put(a.vbox {
            background = a.pressable(Th.card, 16f, Th.line); setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10)); isClickable = true
            put(a.text(n.title.ifBlank { L("Untitled", "Sans titre") }, 15f, Th.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            put(a.text(n.preview, 12.5f, Th.sub).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, MATCH, WRAP, 0f, 0, 2, 0, 0)
            setOnClickListener { s.dismiss(); maker(a, n.title.ifBlank { L("Note", "Note") }, n.text) }
        }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.show()
    }

    private fun scan(a: MainActivity) {
        Scanner.scan(a, { pages ->
            if (pages.isEmpty()) return@scan
            a.toast(L("Reading the pages…", "Lecture des pages…"))
            Thread {
                val sb = StringBuilder()
                for (u in pages.take(12)) try {
                    val bmp = com.notia.mobile.doc.Images.load(a, u, 1600)
                    Ocr.best(a, bmp)?.let { sb.append(it).append("\n\n") }
                    bmp.recycle()
                } catch (e: Throwable) {}
                a.post(Runnable { if (sb.isBlank()) a.toast(L("No text could be read. Scan a clearer page.", "Aucun texte lisible. Scannez une page plus nette.")) else maker(a, L("Scanned notes", "Notes scannées"), sb.toString()) })
            }.start()
        }, { m -> a.post(Runnable { a.toast(L("The scanner is not available ($m).", "Le scanner n’est pas disponible ($m).")) }) })
    }

    private fun pickDoc(a: MainActivity) {
        a.pick(arrayOf("*/*")) { uri ->
            if (uri == null) return@pick
            a.toast(L("Reading the document…", "Lecture du document…"))
            Thread {
                var staged: File? = null
                try {
                    val (f, kind, name) = com.notia.mobile.sys.Library.stage(a, uri, File(a.cacheDir, "aidoc"))
                    staged = f
                    val txt = com.notia.mobile.sys.DocExtract.read(a, f, kind, { _, _ -> }, { false }).joinToString("\n") { it.text }.trim()
                    if (txt.isBlank()) throw IllegalStateException("empty")
                    a.post(Runnable { maker(a, name.substringBeforeLast('.'), txt) })
                } catch (e: OutOfMemoryError) {
                    a.post(Runnable { a.toast(L("This document is too large to read here.", "Ce document est trop volumineux.")) })
                } catch (e: Throwable) {
                    a.post(Runnable { a.toast(L("Could not read this document.", "Impossible de lire ce document.")) })
                } finally { try { staged?.delete() } catch (x: Exception) {} }
            }.start()
        }
    }

    /** Asks what to make (type and number of items), then calls the AI and opens the result. */
    fun maker(a: MainActivity, title: String, text: String) {
        if (text.isBlank()) { a.toast(L("There is no text to learn from.", "Il n’y a pas de texte à réviser.")); return }
        var kind = StudyKit.Kind.MCQ; var count = 10
        val s = Sheet(a, L("Make study material", "Créer du matériel de révision"))
        s.body.put(a.text(title, 14f, Th.sub).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, MATCH, WRAP, 0f, 0, 0, 0, 10)
        val kinds = a.hbox(); val counts = a.hbox()
        fun draw() {
            kinds.removeAllViews(); counts.removeAllViews()
            for ((k, label) in listOf(StudyKit.Kind.MCQ to L("Multiple choice", "QCM"), StudyKit.Kind.QUESTIONS to L("Course questions", "Questions de cours"), StudyKit.Kind.CARDS to L("Flashcards", "Fiches")))
                kinds.put(a.chip(label, kind == k, 0, { kind = k; draw() }), WRAP, WRAP, 0f, 0, 0, 8, 0)
            for (n in listOf(5, 10, 15, 20)) counts.put(a.chip("$n", count == n, 0, { count = n; draw() }), WRAP, WRAP, 0f, 0, 0, 8, 0)
        }
        draw()
        s.body.put(a.chipScroller(kinds, 0), MATCH, WRAP, 0f, 0, 0, 0, 12)
        s.body.put(a.text(L("How many?", "Combien ?"), 13f, Th.sub, true), MATCH, WRAP, 0f, 0, 0, 0, 6)
        s.body.put(a.chipScroller(counts, 0), MATCH, WRAP, 0f, 0, 0, 0, 14)
        if (text.length > StudyKit.BUDGET) s.body.put(a.text(L("This text is long: the AI reads a selection of passages from across it.", "Ce texte est long : l’IA lit une sélection de passages répartis sur l’ensemble."), 12f, Th.sub), MATCH, WRAP, 0f, 0, 0, 0, 10)
        s.body.put(a.pill(L("Create", "Créer")) {
            s.dismiss()
            if (!Groq.hasKey(a)) { AiUi.keySheet(a) { maker(a, title, text) }; return@pill }
            generate(a, title, text, kind, count)
        }, MATCH, WRAP)
        s.show()
    }

    private fun generate(a: MainActivity, title: String, text: String, kind: StudyKit.Kind, count: Int) {
        val wait = Sheet(a, null)
        wait.body.put(a.text(L("Notia AI is writing your ${when (kind) { StudyKit.Kind.MCQ -> "quiz"; StudyKit.Kind.QUESTIONS -> "questions"; else -> "flashcards" }}…", "Notia AI prépare vos ${when (kind) { StudyKit.Kind.MCQ -> "QCM"; StudyKit.Kind.QUESTIONS -> "questions"; else -> "fiches" }}…"), 15f, Th.ink, true).apply { gravity = Gravity.CENTER }, MATCH, WRAP, 0f, 0, 12, 0, 6)
        wait.body.put(a.text(L("This can take up to a minute with a free model.", "Cela peut prendre jusqu’à une minute avec un modèle gratuit."), 12.5f, Th.sub).apply { gravity = Gravity.CENTER }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        var cancelled = false
        wait.setOnCancelListener { cancelled = true }
        wait.show()
        val lang = com.notia.mobile.core.DocText.detect(text) ?: Store.lang
        Thread {
            var deck: StudyKit.Deck? = null; var err: Throwable? = null
            try {
                val msgs = listOf("system" to StudyKit.system(kind, count, lang), "user" to StudyKit.user(title, StudyKit.material(text)))
                val raw = Groq.stream(a, msgs, 600 + count * 260, { cancelled }, { }, { }, effort = "low")
                deck = StudyKit.parse(kind, title, raw)
                if (deck == null && !cancelled) {   // one retry: models sometimes wrap the answer in prose
                    val raw2 = Groq.stream(a, msgs + listOf("assistant" to raw.take(400), "user" to "Reply again with ONLY the JSON object."), 600 + count * 260, { cancelled }, { }, { }, effort = "low")
                    deck = StudyKit.parse(kind, title, raw2)
                }
            } catch (e: Throwable) { err = e }
            a.post(Runnable {
                try { wait.dismiss() } catch (e: Exception) {}
                if (cancelled) return@Runnable
                val d = deck
                if (d != null) a.push(StudyScreen(a, d))
                else a.toast(if (err != null) Groq.explain(err!!) else L("The AI could not make this. Try again, or choose fewer items.", "L’IA n’a pas pu le faire. Réessayez, ou choisissez moins d’éléments."))
            })
        }.start()
    }
}
