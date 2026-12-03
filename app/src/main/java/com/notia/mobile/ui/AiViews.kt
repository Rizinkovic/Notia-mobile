package com.notia.mobile.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.animation.LinearInterpolator

/** Three dots that bounce one after another: "the AI is working". */
class DotsView(ctx: Context, color: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private var t = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(38), context.dp(22))
    override fun onDraw(c: Canvas) {
        val r = context.dpf(3.6f)
        for (i in 0..2) {
            val ph = ((t - i * 0.2f) % 1f + 1f) % 1f
            val k = if (ph < 0.5f) Math.sin(ph * 2 * Math.PI).toFloat() else 0f      // each dot hops, then rests
            p.alpha = (100 + 155 * k).toInt()
            c.drawCircle(context.dpf(8f) + i * context.dpf(11f), height / 2f - k * context.dpf(4.5f), r * (0.85f + 0.3f * k), p)
        }
    }
}

/** A thin bar with a gliding highlight, shown under the header while the AI is busy. */
class BusyBar(ctx: Context, private val color: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var t = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1300; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }
    init { visibility = GONE }
    fun setBusy(on: Boolean) { if (on) { visibility = VISIBLE; if (!anim.isStarted) anim.start() } else { anim.cancel(); visibility = GONE } }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(View.MeasureSpec.getSize(w), context.dp(3))
    override fun onDraw(c: Canvas) {
        p.color = color; p.alpha = 40; c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        val seg = width * 0.34f; val x = -seg + t * (width + seg)
        p.alpha = 230; c.drawRoundRect(x, 0f, x + seg, height.toFloat(), height / 2f, height / 2f, p)
    }
}
