package com.notia.mobile.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.style.ReplacementSpan
import android.view.View
import com.notia.mobile.core.MAcc
import com.notia.mobile.core.MBig
import com.notia.mobile.core.MDelim
import com.notia.mobile.core.MFrac
import com.notia.mobile.core.MMat
import com.notia.mobile.core.MNode
import com.notia.mobile.core.MRow
import com.notia.mobile.core.MScript
import com.notia.mobile.core.MSpace
import com.notia.mobile.core.MSqrt
import com.notia.mobile.core.MSym
import com.notia.mobile.core.MathTree

/**
 * Typesets a formula the way a textbook does: stacked fractions with a bar, roots with a roof, raised and lowered characters,
 * big sums and integrals with limits above and below, brackets that grow with their content, matrices and "cases".
 * The student never sees any LaTeX; only the finished formula.
 */
class MathBox internal constructor(internal val root: Box) {
    val width get() = root.w
    val ascent get() = root.a
    val descent get() = root.d
    /** Draws the formula with its left edge at [x] and its baseline at [y]. */
    fun draw(c: Canvas, x: Float, y: Float) = root.draw(c, x, y)

    internal abstract class Box { var w = 0f; var a = 0f; var d = 0f; abstract fun draw(c: Canvas, x: Float, y: Float) }

    companion object {
        private val cache = object : LinkedHashMap<String, MathBox>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, MathBox>?) = size > 300 }

        /** [size] is the text size in pixels; [display] makes big operators carry their limits above and below. */
        @Synchronized fun of(latex: String, size: Float, color: Int, display: Boolean): MathBox? {
            val key = latex + "\u0000" + size.toInt() + "\u0000" + color + display
            cache[key]?.let { return it }
            return try { MathBox(MathLayout(color).lay(MathTree.parse(latex), size, display, false)).also { cache[key] = it } } catch (e: Throwable) { null }
        }
    }
}

private class MathLayout(private val color: Int) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@MathLayout.color }
    private val roman = Typeface.SERIF
    private val italic = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
    private val bold = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    private val boldItalic = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
    private val sans = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)

    private fun stroke(w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = this@MathLayout.color; style = Paint.Style.STROKE; strokeWidth = w; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    // ------------------------------------------------------------------ boxes
    private inner class Text(val s: String, val size: Float, val tf: Typeface) : MathBox.Box() {
        init { paint.typeface = tf; paint.textSize = size; w = paint.measureText(s); a = size * 0.76f; d = size * 0.22f }
        override fun draw(c: Canvas, x: Float, y: Float) { paint.typeface = tf; paint.textSize = size; c.drawText(s, x, y, paint) }
    }

    private inner class Gap(width: Float) : MathBox.Box() { init { w = width }; override fun draw(c: Canvas, x: Float, y: Float) {} }

    private inner class Line(val items: List<MathBox.Box>) : MathBox.Box() {
        init { for (b in items) { w += b.w; a = Math.max(a, b.a); d = Math.max(d, b.d) } }
        override fun draw(c: Canvas, x: Float, y: Float) { var cx = x; for (b in items) { b.draw(c, cx, y); cx += b.w } }
    }

    private inner class Frac(val n: MathBox.Box, val m: MathBox.Box, val size: Float) : MathBox.Box() {
        val axis = size * 0.30f; val gap = size * 0.14f; val bar = Math.max(1f, size * 0.065f); val pad = size * 0.12f
        init { w = Math.max(n.w, m.w) + 2 * pad; a = axis + gap + n.d + n.a + bar / 2; d = m.a + m.d + gap + bar / 2 - axis }
        override fun draw(c: Canvas, x: Float, y: Float) {
            val ay = y - axis
            n.draw(c, x + (w - n.w) / 2, ay - gap - n.d)
            m.draw(c, x + (w - m.w) / 2, ay + gap + m.a)
            val p = stroke(bar); c.drawLine(x + pad / 2, ay, x + w - pad / 2, ay, p)
        }
    }

    private inner class Root(val body: MathBox.Box, val idx: MathBox.Box?, val size: Float) : MathBox.Box() {
        val gap = size * 0.14f; val rule = Math.max(1f, size * 0.06f); val rw = size * 0.62f
        val extra = if (idx != null) Math.max(0f, idx.w - rw * 0.35f) else 0f
        init { w = extra + rw + body.w + size * 0.12f; a = body.a + gap + rule; d = body.d }
        override fun draw(c: Canvas, x: Float, y: Float) {
            val top = y - a + rule / 2; val bot = y + d; val h = bot - top; val x0 = x + extra
            val p = stroke(rule); val path = Path()
            path.moveTo(x0, top + h * 0.62f); path.lineTo(x0 + rw * 0.22f, top + h * 0.55f); path.lineTo(x0 + rw * 0.52f, bot); path.lineTo(x0 + rw * 0.98f, top); path.lineTo(x + w, top)
            c.drawPath(path, p)
            body.draw(c, x0 + rw + size * 0.02f, y)
            idx?.draw(c, x, top + h * 0.5f - idx.d)
        }
    }

    private inner class Script(val base: MathBox.Box, val sup: MathBox.Box?, val sub: MathBox.Box?, val size: Float) : MathBox.Box() {
        var up = 0f; var down = 0f
        init {
            up = if (sup != null) Math.max(size * 0.38f, base.a - sup.d * 0.5f - size * 0.18f) else 0f
            down = if (sub != null) Math.max(size * 0.20f, base.d + sub.a * 0.45f) else 0f
            if (sup != null && sub != null) { val clear = (up - sup.d) - (sub.a - down); if (clear < size * 0.16f) { val k = (size * 0.16f - clear) / 2; up += k; down += k } }
            w = base.w + Math.max(sup?.w ?: 0f, sub?.w ?: 0f) + size * 0.04f
            a = Math.max(base.a, if (sup != null) up + sup.a else 0f); d = Math.max(base.d, if (sub != null) down + sub.d else 0f)
        }
        override fun draw(c: Canvas, x: Float, y: Float) {
            base.draw(c, x, y)
            sup?.draw(c, x + base.w + size * 0.03f, y - up); sub?.draw(c, x + base.w + size * 0.03f, y + down)
        }
    }

    /** A big operator whose limits sit above and below it (sums in display style, lim) or beside it. */
    private inner class Limits(val sym: MathBox.Box, val hi: MathBox.Box?, val lo: MathBox.Box?, val size: Float) : MathBox.Box() {
        val gap = size * 0.10f; val shift = size * 0.16f
        init { w = Math.max(sym.w, Math.max(hi?.w ?: 0f, lo?.w ?: 0f)); a = sym.a - shift + (if (hi != null) gap + hi.a + hi.d else 0f); d = sym.d + shift + (if (lo != null) gap + lo.a + lo.d else 0f) }
        override fun draw(c: Canvas, x: Float, y: Float) {
            val sy = y + shift
            sym.draw(c, x + (w - sym.w) / 2, sy)
            hi?.draw(c, x + (w - hi.w) / 2, sy - sym.a - gap - hi.d)
            lo?.draw(c, x + (w - lo.w) / 2, sy + sym.d + gap + lo.a)
        }
    }

    private inner class Shifted(val b: MathBox.Box, val dy: Float) : MathBox.Box() {
        init { w = b.w; a = b.a - dy; d = b.d + dy }
        override fun draw(c: Canvas, x: Float, y: Float) { b.draw(c, x, y + dy) }
    }

    private inner class Fence(val glyph: String, val h: Float, val top: Float, val size: Float) : MathBox.Box() {
        // h = total height of the content; the bracket is drawn a little taller than it
        val tall = h > size * 1.3f
        init { paint.typeface = roman; paint.textSize = size; w = if (glyph.isEmpty()) 0f else if (tall) size * 0.42f else paint.measureText(glyph) + size * 0.04f; a = top; d = h - top }
        override fun draw(c: Canvas, x: Float, y: Float) {
            if (glyph.isEmpty()) return
            val yTop = y - a - size * 0.06f; val yBot = y + d + size * 0.06f; val mid = (yTop + yBot) / 2
            val p = stroke(Math.max(1f, size * 0.07f))
            if (!tall) { paint.typeface = roman; paint.textSize = size; c.drawText(glyph, x, y, paint); return }
            val l = x + size * 0.08f; val r = x + w - size * 0.08f
            val path = Path()
            when (glyph) {
                "(" -> { path.moveTo(r, yTop); path.quadTo(l - size * 0.1f, mid, r, yBot) }
                ")" -> { path.moveTo(l, yTop); path.quadTo(r + size * 0.1f, mid, l, yBot) }
                "[" -> { path.moveTo(r, yTop); path.lineTo(l, yTop); path.lineTo(l, yBot); path.lineTo(r, yBot) }
                "]" -> { path.moveTo(l, yTop); path.lineTo(r, yTop); path.lineTo(r, yBot); path.lineTo(l, yBot) }
                "|" -> { path.moveTo(x + w / 2, yTop); path.lineTo(x + w / 2, yBot) }
                "‖" -> { path.moveTo(x + w * 0.35f, yTop); path.lineTo(x + w * 0.35f, yBot); path.moveTo(x + w * 0.65f, yTop); path.lineTo(x + w * 0.65f, yBot) }
                "{" -> { val m = x + w / 2; path.moveTo(r, yTop); path.quadTo(m, yTop, m, yTop + (mid - yTop) * 0.5f); path.lineTo(m, mid - size * 0.1f); path.quadTo(m, mid, l, mid); path.quadTo(m, mid, m, mid + size * 0.1f); path.lineTo(m, yBot - (yBot - mid) * 0.5f); path.quadTo(m, yBot, r, yBot) }
                "}" -> { val m = x + w / 2; path.moveTo(l, yTop); path.quadTo(m, yTop, m, yTop + (mid - yTop) * 0.5f); path.lineTo(m, mid - size * 0.1f); path.quadTo(m, mid, r, mid); path.quadTo(m, mid, m, mid + size * 0.1f); path.lineTo(m, yBot - (yBot - mid) * 0.5f); path.quadTo(m, yBot, l, yBot) }
                "⟨" -> { path.moveTo(r, yTop); path.lineTo(l, mid); path.lineTo(r, yBot) }
                "⟩" -> { path.moveTo(l, yTop); path.lineTo(r, mid); path.lineTo(l, yBot) }
                "⌊" -> { path.moveTo(l, yTop); path.lineTo(l, yBot); path.lineTo(r, yBot) }
                "⌋" -> { path.moveTo(r, yTop); path.lineTo(r, yBot); path.lineTo(l, yBot) }
                "⌈" -> { path.moveTo(l, yBot); path.lineTo(l, yTop); path.lineTo(r, yTop) }
                "⌉" -> { path.moveTo(r, yBot); path.lineTo(r, yTop); path.lineTo(l, yTop) }
                else -> { paint.typeface = roman; paint.textSize = size; c.drawText(glyph, x, y, paint); return }
            }
            c.drawPath(path, p)
        }
    }

    private inner class Grid(val cells: List<List<MathBox.Box>>, val align: Char, val size: Float) : MathBox.Box() {
        val colW = ArrayList<Float>(); val rowA = ArrayList<Float>(); val rowD = ArrayList<Float>()
        val cg = size * (if (align == 'a') 0.2f else 0.9f); val rg = size * 0.32f
        init {
            val cols = cells.maxOfOrNull { it.size } ?: 0
            for (j in 0 until cols) colW.add(cells.maxOf { it.getOrNull(j)?.w ?: 0f })
            for (r in cells) { rowA.add(r.maxOfOrNull { it.a } ?: size * 0.7f); rowD.add(r.maxOfOrNull { it.d } ?: size * 0.2f) }
            w = colW.sum() + cg * Math.max(0, cols - 1)
            val total = rowA.indices.sumOf { (rowA[it] + rowD[it]).toDouble() }.toFloat() + rg * Math.max(0, cells.size - 1)
            val axis = size * 0.30f
            a = total / 2 + axis; d = total / 2 - axis
        }
        override fun draw(c: Canvas, x: Float, y: Float) {
            var cy = y - a
            for ((i, r) in cells.withIndex()) {
                val by = cy + rowA[i]; var cx = x
                for ((j, b) in r.withIndex()) {
                    val ox = when (align) { 'l' -> 0f; 'a' -> if (j % 2 == 0) colW[j] - b.w else 0f; else -> (colW[j] - b.w) / 2 }
                    b.draw(c, cx + ox, by); cx += colW[j] + cg
                }
                cy += rowA[i] + rowD[i] + rg
            }
        }
    }

    private inner class Accent(val body: MathBox.Box, val kind: String, val size: Float) : MathBox.Box() {
        init { w = body.w; a = body.a + (if (kind == "underline") 0f else size * 0.22f); d = body.d + (if (kind == "underline") size * 0.16f else 0f) }
        override fun draw(c: Canvas, x: Float, y: Float) {
            body.draw(c, x, y)
            val p = stroke(Math.max(1f, size * 0.055f)); val top = y - body.a - size * 0.08f
            when (kind) {
                "overline", "bar", "widebar" -> c.drawLine(x + size * 0.04f, top, x + w - size * 0.04f, top, p)
                "underline" -> c.drawLine(x, y + body.d + size * 0.1f, x + w, y + body.d + size * 0.1f, p)
                "vec", "overrightarrow" -> { c.drawLine(x + size * 0.04f, top, x + w - size * 0.04f, top, p); c.drawLine(x + w - size * 0.16f, top - size * 0.08f, x + w - size * 0.04f, top, p); c.drawLine(x + w - size * 0.16f, top + size * 0.08f, x + w - size * 0.04f, top, p) }
                "hat", "widehat" -> { val m = x + w / 2; c.drawLine(m - size * 0.14f, top + size * 0.07f, m, top - size * 0.05f, p); c.drawLine(m, top - size * 0.05f, m + size * 0.14f, top + size * 0.07f, p) }
                "tilde", "widetilde" -> { val m = x + w / 2; val pa = Path(); pa.moveTo(m - size * 0.16f, top + size * 0.04f); pa.quadTo(m - size * 0.07f, top - size * 0.08f, m, top + size * 0.02f); pa.quadTo(m + size * 0.07f, top + size * 0.12f, m + size * 0.16f, top); c.drawPath(pa, p) }
                "dot" -> { val q = Paint(paint); q.style = Paint.Style.FILL; c.drawCircle(x + w / 2, top, size * 0.04f, q) }
                "ddot" -> { val q = Paint(paint); q.style = Paint.Style.FILL; c.drawCircle(x + w / 2 - size * 0.07f, top, size * 0.04f, q); c.drawCircle(x + w / 2 + size * 0.07f, top, size * 0.04f, q) }
                "boxed" -> { val r = android.graphics.RectF(x - size * 0.1f, y - body.a - size * 0.1f, x + w + size * 0.1f, y + body.d + size * 0.1f); c.drawRect(r, p) }
                else -> {}
            }
        }
    }

    // ------------------------------------------------------------------ layout
    private fun text(s: String, size: Float, tf: Typeface) = Text(s, size, tf)

    private fun sizeFor(size: Float, script: Boolean) = if (script) size * 0.72f else size

    fun lay(n: MNode, size: Float, disp: Boolean, script: Boolean): MathBox.Box = when (n) {
        is MSym -> sym(n, size)
        is MSpace -> Gap(n.em * size)
        is MRow -> row(n, size, disp, script)
        is MFrac -> { val s = if (disp) size * 0.92f else size * 0.78f; Frac(lay(n.num, s, false, true), lay(n.den, s, false, true), size) }
        is MSqrt -> Root(lay(n.body, size, false, script), n.idx?.let { lay(it, size * 0.55f, false, true) }, size)
        is MScript -> {
            val base = lay(n.base, size, disp, script); val s = size * 0.72f
            val sup = n.sup?.let { lay(it, s, false, true) }; val sub = n.sub?.let { lay(it, s, false, true) }
            Script(base, sup, sub, size)
        }
        is MBig -> big(n, size, disp)
        is MDelim -> {
            val body = lay(n.body, size, disp, script); val h = body.a + body.d
            val top = body.a
            Line(listOf(Fence(n.l, h, top, size), body, Fence(n.r, h, top, size)))
        }
        is MMat -> Grid(n.rows.map { r -> r.map { lay(it, size, false, script) } }, n.align, size)
        is MAcc -> Accent(lay(n.body, size, disp, script), n.kind, size)
    }

    private fun sym(n: MSym, size: Float): MathBox.Box = when {
        n.kind == 1 -> text(n.s, size, if (n.style == 1) bold else roman)
        n.kind == 3 -> text(n.s, size, if (n.style == 1) bold else roman).let { if (n.s.startsWith(" ") || n.s.endsWith(" ")) Line(listOf(it)) else it }
        n.kind == 4 -> text(n.s, size, roman)
        n.kind == 5 -> Line(listOf(text(n.s, size, roman), Gap(size * 0.16f)))
        n.kind == 2 -> Line(listOf(Gap(size * 0.2f), text(n.s, size, roman), Gap(size * 0.2f)))
        n.s.length == 1 && n.s[0].isLetter() && n.style == 0 -> text(n.s, size, italic)
        n.style == 1 -> text(n.s, size, if (n.s.length == 1 && n.s[0].isLetter()) boldItalic else bold)
        n.s.all { it.isLetter() } && n.s.length > 1 -> text(n.s, size, roman)
        else -> text(n.s, size, if (n.s.length == 1 && n.s[0].isLetter() && n.style == 0) italic else roman)
    }

    private fun row(n: MRow, size: Float, disp: Boolean, script: Boolean): MathBox.Box {
        val out = ArrayList<MathBox.Box>()
        for ((i, it) in n.items.withIndex()) {
            // a function name is followed by a thin space ("sin x"); a sign at the start of a row has no space before it
            val b = if (it is MSym && it.kind == 2 && (i == 0 || (n.items[i - 1] as? MSym)?.kind == 2)) text(it.s, size, roman) else lay(it, size, disp, script)
            out.add(b)
            if (it is MSym && it.kind == 4 && i + 1 < n.items.size) out.add(Gap(size * 0.14f))
        }
        return Line(out)
    }

    private fun big(n: MBig, size: Float, disp: Boolean): MathBox.Box {
        val isInt = n.sym.startsWith("∫") || n.sym == "∮" || n.sym == "∬" || n.sym == "∭"
        val glyph: MathBox.Box = if (n.upright) text(n.sym, size, roman) else text(n.sym, size * (if (disp && !isInt) 1.45f else 1.2f), roman).let { Shifted(it, size * 0.12f) }
        val s = size * 0.72f
        val hi = n.hi?.let { lay(it, s, false, true) }; val lo = n.lo?.let { lay(it, s, false, true) }
        if (hi == null && lo == null) return glyph
        return if ((n.upright || disp) && !isInt) Limits(glyph, hi, lo, size)
        else Script(glyph, hi, lo, size)                       // beside the symbol (integrals, or sums inside a sentence)
    }
}

/** A formula inside a line of text: it is drawn in place of the text it covers, with the line making room for it. */
class MathSpan(private val latex: String, private val color: Int, private val plain: String) : ReplacementSpan() {
    private var box: MathBox? = null
    private fun build(size: Float) = box ?: MathBox.of(latex, size, color, false).also { box = it }

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        val b = build(paint.textSize) ?: return paint.measureText(plain).toInt()
        if (fm != null) {
            val a = Math.ceil(b.ascent.toDouble() + 2).toInt(); val d = Math.ceil(b.descent.toDouble() + 2).toInt()
            fm.ascent = Math.min(fm.ascent, -a); fm.top = Math.min(fm.top, -a); fm.descent = Math.max(fm.descent, d); fm.bottom = Math.max(fm.bottom, d)
        }
        return Math.ceil(b.width.toDouble() + paint.textSize * 0.12).toInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val b = build(paint.textSize)
        if (b == null) { canvas.drawText(plain, x, y.toFloat(), paint); return }
        b.draw(canvas, x + paint.textSize * 0.06f, y.toFloat())
    }
}

/** A display formula on its own line. */
class MathView(ctx: Context, private val latex: String, private val sizePx: Float, private val color: Int) : View(ctx) {
    private val box = MathBox.of(latex, sizePx, color, true)
    private val pad = sizePx * 0.5f
    private val fallback = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@MathView.color; textSize = sizePx; typeface = Typeface.SERIF }
    private val plain = com.notia.mobile.core.MathText.plain(latex)

    override fun onMeasure(w: Int, h: Int) {
        val b = box
        if (b == null) { setMeasuredDimension((fallback.measureText(plain) + 2 * pad).toInt(), (sizePx * 2.2f).toInt()); return }
        setMeasuredDimension(Math.ceil((b.width + 2 * pad).toDouble()).toInt(), Math.ceil((b.ascent + b.descent + 2 * pad).toDouble()).toInt())
    }

    override fun onDraw(c: Canvas) {
        val b = box
        if (b == null) { c.drawText(plain, pad, height / 2f + sizePx / 3, fallback); return }
        b.draw(c, pad, pad + b.ascent)
    }
}
