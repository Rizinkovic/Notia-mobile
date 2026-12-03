package com.notia.mobile.ui

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.notia.mobile.MainActivity
import com.notia.mobile.R
import com.notia.mobile.core.Note
import com.notia.mobile.core.Pen
import com.notia.mobile.core.Store
import com.notia.mobile.core.esc

/** The pen toolbar shared by the readers and the note editor: colours (the last one is the highlighter), size, eraser, undo. */
class PenBar(private val a: MainActivity, private val onUndo: () -> Unit) {
    private val row = a.hbox()
    val view = HorizontalScrollView(a).apply {
        isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
        background = a.glass(28f); elevation = a.dpf(10f); visibility = View.GONE
        setPadding(a.dp(10), a.dp(4), a.dp(6), a.dp(4))
        addView(row, FrameLayout.LayoutParams(WRAP, WRAP))
    }

    init { draw() }

    fun show() { if (view.visibility != View.VISIBLE) view.visibility = View.VISIBLE }
    fun hide() { view.visibility = View.GONE }
    fun toggle() { if (view.visibility == View.VISIBLE) hide() else show() }

    private fun draw() {
        row.removeAllViews()
        for ((i, c) in Pen.COLORS.withIndex()) {
            val on = i == Pen.colorIdx && !Pen.eraser
            val hl = i == Pen.COLORS.size - 1
            row.put(FrameLayout(a).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(if (hl) (c and 0xFFFFFF) or 0x99000000.toInt() else c)
                    setStroke(a.dp(if (on) 3 else 1), if (on) Th.accent else 0x66808080)
                }
                contentDescription = if (hl) L("Highlighter", "Surligneur") else L("Pen colour", "Couleur du stylo")
                if (hl) addView(a.text("H", 12f, 0xFF1B1830.toInt(), true), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
                isClickable = true; setOnClickListener { Pen.colorIdx = i; Pen.eraser = false; draw() }
            }, a.dp(30), a.dp(30), 0f, 0, 0, 8, 0)
        }
        val d = intArrayOf(6, 10, 15)[Pen.sizeIdx]
        row.put(FrameLayout(a).apply {
            contentDescription = L("Pen size", "Taille du stylo"); isClickable = true
            addView(View(a).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Th.ink) } }, FrameLayout.LayoutParams(a.dp(d), a.dp(d), Gravity.CENTER))
            setOnClickListener { Pen.nextSize(); draw() }
        }, a.dp(36), a.dp(40), 0f, 0, 0, 2, 0)
        row.put(a.iconBtn(R.drawable.ic_eraser, L("Eraser", "Gomme"), if (Pen.eraser) Th.accent else Th.ink, 22) { Pen.eraser = !Pen.eraser; draw() })
        row.put(a.iconBtn(R.drawable.ic_undo, L("Undo", "Annuler"), Th.ink, 22) { onUndo() })
        row.put(a.iconBtn(R.drawable.ic_close, L("Hide the pen tools", "Masquer les outils du stylo"), Th.sub, 18) { hide() })
    }
}

/** Creating notes from text (OCR results, Gemini summaries). */
object NoteMaker {
    fun htmlOfText(t: String): String = t.trim().split("\n").joinToString("") { if (it.isBlank()) "<div><br></div>" else "<div>${esc(it)}</div>" }

    fun create(title: String, html: String): Note {
        val n = Store.addNote(null)
        n.title = title; n.html = html
        Store.touch(n); Store.flush(); Store.changed()
        return n
    }
}
