package com.notia.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import com.notia.mobile.MainActivity
import com.notia.mobile.R
import com.notia.mobile.core.AiParse

/**
 * The body of one AI answer. It turns Markdown into real views: text with bold, italic and formulas, tables with borders that
 * scroll sideways when wide, code blocks, and display equations on their own line. While an answer streams in, only the part
 * that changed is rebuilt, so a long table or an equation does not flicker.
 */
class AiBody(private val a: MainActivity, private val pal: AiMd.Pal, private val maxW: Int) : LinearLayout(a) {
    private val kinds = ArrayList<String>()
    private val keys = ArrayList<String>()
    private val views = ArrayList<View>()

    init { orientation = VERTICAL }

    private fun textView(md: String) = a.text("", 15f, Th.ink).apply {
        setLineSpacing(0f, 1.28f); setTextIsSelectable(true); maxWidth = maxW; text = AiMd.render(md, pal)
    }

    private fun tableView(t: AiParse.Table): View {
        val grid = TableLayout(a)
        val tint = if (Store_dark()) 0x26FFFFFF else 0x14000000
        t.rows.forEachIndexed { r, row ->
            val tr = TableRow(a)
            row.forEachIndexed { c, cell ->
                val tv = a.text(AiMd.inline(cell, pal, if (r == 0) AiParse.BOLD else 0), 13.5f, Th.ink).apply {
                    setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8)); setLineSpacing(0f, 1.15f); maxWidth = a.dp(230)
                    gravity = when (t.aligns.getOrElse(c) { 0 }) { 1 -> Gravity.CENTER_HORIZONTAL; 2 -> Gravity.END; else -> Gravity.START }
                    background = a.rounded(if (r == 0) tint else 0, 0f, Th.line, 0.6f)
                }
                tr.addView(tv, TableRow.LayoutParams(WRAP, MATCH))
            }
            grid.addView(tr, TableLayout.LayoutParams(WRAP, WRAP))
        }
        return HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER
            background = a.rounded(0, 12f, Th.line); clipRound(12f)
            addView(grid, FrameLayout.LayoutParams(WRAP, WRAP))
        }
    }

    /** A ```diagram block drawn as a flowchart; if it cannot be read, it stays a normal code block. */
    private fun diagramView(c: AiParse.Code): View? {
        val m = com.notia.mobile.core.Diagram.parse(c.body) ?: return null
        if (m.layer.size != m.nodes.size) return null
        return a.vbox {
            background = a.rounded(pal.codeBg, 12f)
            put(DiagramView(a, m, pal.ink, pal.accent, pal.sub, pal.codeBg), MATCH, WRAP, 0f, 4, 6, 4, 6)
        }
    }

    private fun codeView(c: AiParse.Code): View = a.vbox {
        background = a.rounded(pal.codeBg, 12f)
        put(a.hbox {
            setPadding(a.dp(12), a.dp(6), a.dp(6), 0)
            put(a.text(c.lang.ifBlank { L("code", "code") }, 11f, Th.sub, true), 0, WRAP, 1f)
            put(a.iconBtn(R.drawable.ic_copy, L("Copy", "Copier"), Th.sub, 18) {
                (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notia", c.body)); a.toast(L("Copied.", "Copié."))
            }, a.dp(36), a.dp(36))
        })
        put(HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER
            addView(a.text(c.body, 12.5f, Th.ink).apply { typeface = Typeface.MONOSPACE; setPadding(a.dp(12), a.dp(2), a.dp(12), a.dp(12)); setLineSpacing(0f, 1.15f); setTextIsSelectable(true) }, FrameLayout.LayoutParams(WRAP, WRAP))
        }, MATCH, WRAP)
    }

    /** A display equation on its own line, typeset like a textbook and centred (it scrolls sideways when it is wider than the screen). */
    private fun formulaView(f: AiParse.Formula): View = HorizontalScrollView(a).apply {
        isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; isFillViewport = true
        background = a.rounded(pal.codeBg, 12f)
        val px = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 19f, a.resources.displayMetrics)
        addView(MathView(a, f.latex, px, Th.ink), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        setOnLongClickListener { (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notia", com.notia.mobile.core.MathText.plain(f.latex))); a.toast(L("Formula copied.", "Formule copiée.")); true }
    }

    private fun Store_dark() = com.notia.mobile.core.Store.dark

    /** Shows [md]; [streaming] adds a live cursor at the end. */
    fun set(md: String, streaming: Boolean = false) {
        val segs = ArrayList(AiParse.segments(md))
        if (streaming) { val last = segs.lastOrNull(); if (last is AiParse.Text) segs[segs.size - 1] = AiParse.Text(last.md + " ▍") else segs.add(AiParse.Text("▍")) }
        for ((i, s) in segs.withIndex()) {
            val kind: String; val key: String
            when (s) {
                is AiParse.Text -> { kind = "t"; key = s.md }
                is AiParse.Table -> { kind = "tb"; key = s.rows.toString() + s.aligns }
                is AiParse.Code -> { kind = "c"; key = s.lang + "\u0000" + s.body + s.closed }
                is AiParse.Formula -> { kind = "m"; key = s.latex }
            }
            if (i < views.size && keys[i] == key && kinds[i] == kind) continue
            if (i < views.size && kinds[i] == "t" && kind == "t") { (views[i] as TextView).text = AiMd.render((s as AiParse.Text).md, pal); keys[i] = key; continue }
            val v = try {
                when (s) {
                    is AiParse.Text -> textView(s.md); is AiParse.Table -> tableView(s); is AiParse.Formula -> formulaView(s)
                    is AiParse.Code -> when {
                        s.lang.trim().lowercase() != "diagram" -> codeView(s)
                        !s.closed -> a.text(L("Drawing the diagram…", "Dessin du schéma…"), 13f, Th.sub).apply { setPadding(a.dp(4), a.dp(8), a.dp(4), a.dp(8)) }   // drawn once the block is complete
                        else -> diagramView(s) ?: codeView(s)
                    }
                }
            } catch (e: Throwable) {
                // one block that cannot be built must never take the app down: show its text instead
                a.text(when (s) { is AiParse.Text -> s.md; is AiParse.Code -> s.body; is AiParse.Formula -> s.latex; is AiParse.Table -> s.rows.joinToString("\n") { it.joinToString("  |  ") } }, 14f, Th.ink)
            }
            val lp = LayoutParams(if (kind == "t") WRAP else MATCH, WRAP).also { it.topMargin = if (i == 0) 0 else a.dp(8) }
            if (i < views.size) { removeViewAt(i); addView(v, i, lp); views[i] = v; kinds[i] = kind; keys[i] = key }
            else { addView(v, lp); views.add(v); kinds.add(kind); keys.add(key) }
        }
        while (views.size > segs.size) { val k = views.size - 1; removeViewAt(k); views.removeAt(k); kinds.removeAt(k); keys.removeAt(k) }
    }
}
