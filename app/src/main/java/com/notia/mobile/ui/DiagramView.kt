package com.notia.mobile.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import com.notia.mobile.core.Diagram

/** Draws a [Diagram.Model] as a clean top-to-bottom flowchart. Sizes follow the width it is given. */
class DiagramView(ctx: Context, private val m: Diagram.Model, private val ink: Int, private val accent: Int, private val sub: Int, private val fill: Int) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = fill }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = accent; strokeWidth = 1.6f * d }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = sub; strokeWidth = 1.5f * d }
    private val head = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = sub }
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; textSize = 13.5f * d }
    private val lp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = sub; textSize = 11f * d }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val rowGap = 38 * d
    private var rects = emptyList<RectF>()
    private var layouts = emptyList<StaticLayout>()
    private var h = 0

    private fun lay(s: String, w: Int) = StaticLayout(s, tp, Math.max(w, 1), Layout.Alignment.ALIGN_CENTER, 1.05f, 0f, false)

    private var broken = false

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        try { measureDiagram(wSpec) } catch (e: Throwable) { broken = true; setMeasuredDimension(Math.max(1, MeasureSpec.getSize(wSpec)), (40 * d).toInt()) }
    }

    private fun measureDiagram(wSpec: Int) {
        val w = Math.max((200 * d).toInt(), MeasureSpec.getSize(wSpec))
        val cols = Math.max(1, m.rowSize.maxOrNull() ?: 1)
        val pad = 10 * d; val gap = 14 * d
        val nodeW = Math.min(w - 2 * pad, Math.max(120 * d, (w - 2 * pad - gap * (cols - 1)) / cols)).let { Math.min(it, 220 * d) }
        val inner = (nodeW - 20 * d).toInt()
        val ls = m.nodes.map { lay(it.label, if (it.shape == 'd') (inner * 0.7f).toInt() else inner) }
        val rowH = FloatArray(m.rowSize.size)
        for (i in m.nodes.indices) rowH[m.layer[i]] = Math.max(rowH[m.layer[i]], ls[i].height + (if (m.nodes[i].shape == 'd') 34 * d else 22 * d))
        val rowTop = FloatArray(rowH.size); var y = pad
        for (r in rowH.indices) { rowTop[r] = y; y += rowH[r] + rowGap }
        val rs = ArrayList<RectF>()
        for (i in m.nodes.indices) {
            val r = m.layer[i]; val n = m.rowSize[r]
            val total = n * nodeW + (n - 1) * gap
            val left = (w - total) / 2f + m.slot[i] * (nodeW + gap)
            rs.add(RectF(left, rowTop[r], left + nodeW, rowTop[r] + rowH[r]))
        }
        rects = rs; layouts = ls; h = (y - rowGap + pad).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(c: Canvas) {
        if (broken || rects.size != m.nodes.size) return
        try { drawDiagram(c) } catch (e: Throwable) { broken = true }
    }

    private fun drawDiagram(c: Canvas) {
        val w = width.toFloat()
        // arrows first, so boxes sit on top of them
        for (e in m.edges) {
            val a = rects[e.from]; val b = rects[e.to]
            val p = Path()
            val forward = m.layer[e.to] > m.layer[e.from]
            val sx: Float; val sy: Float; val ex: Float; val ey: Float
            if (forward) { sx = a.centerX(); sy = a.bottom; ex = b.centerX(); ey = b.top; p.moveTo(sx, sy); p.cubicTo(sx, sy + rowGap / 2, ex, ey - rowGap / 2, ex, ey) }
            else if (e.from == e.to) { sx = a.right; sy = a.centerY(); ex = a.right; ey = a.centerY() + 10 * d; p.moveTo(sx, sy); p.cubicTo(sx + 26 * d, sy - 20 * d, sx + 26 * d, ey + 20 * d, ex, ey) }
            else { sx = a.right; sy = a.centerY(); ex = b.right; ey = b.centerY(); val out = Math.min(w - 4 * d, Math.max(a.right, b.right) + 22 * d); p.moveTo(sx, sy); p.cubicTo(out, sy, out, ey, ex, ey) }
            c.drawPath(p, line)
            // arrow head, pointing along the end of the curve
            val dir = if (forward) 0f to 1f else -1f to 0f
            val hp = Path(); val s = 6 * d
            hp.moveTo(ex, ey); hp.lineTo(ex - dir.first * s - dir.second * s * 0.55f, ey - dir.second * s + dir.first * s * 0.55f); hp.lineTo(ex - dir.first * s + dir.second * s * 0.55f, ey - dir.second * s - dir.first * s * 0.55f); hp.close()
            c.drawPath(hp, head)
            if (e.label.isNotBlank()) {
                val tw = lp.measureText(e.label); val mx = if (forward) (sx + ex) / 2 else Math.min(w - tw - 4 * d, Math.max(a.right, b.right) + 4 * d); val my = if (forward) (sy + ey) / 2 else (sy + ey) / 2
                bg.color = fill; c.drawRoundRect(mx - tw / 2 - 4 * d, my - 9 * d, mx + tw / 2 + 4 * d, my + 7 * d, 6 * d, 6 * d, bg)
                c.drawText(e.label, mx - tw / 2, my + 4 * d, lp)
            }
        }
        for (i in m.nodes.indices) {
            val r = rects[i]
            when (m.nodes[i].shape) {
                'd' -> { val p = Path(); p.moveTo(r.centerX(), r.top); p.lineTo(r.right, r.centerY()); p.lineTo(r.centerX(), r.bottom); p.lineTo(r.left, r.centerY()); p.close(); c.drawPath(p, box); c.drawPath(p, stroke) }
                'r' -> { c.drawRoundRect(r, r.height() / 2, r.height() / 2, box); c.drawRoundRect(r, r.height() / 2, r.height() / 2, stroke) }
                else -> { c.drawRoundRect(r, 10 * d, 10 * d, box); c.drawRoundRect(r, 10 * d, 10 * d, stroke) }
            }
            val l = layouts[i]
            c.save(); c.translate(r.left + (r.width() - l.width) / 2f, r.top + (r.height() - l.height) / 2f); l.draw(c); c.restore()
        }
    }
}
