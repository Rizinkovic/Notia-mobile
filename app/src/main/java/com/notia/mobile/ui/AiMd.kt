package com.notia.mobile.ui

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.QuoteSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.TypefaceSpan
import com.notia.mobile.core.AiParse
import com.notia.mobile.core.MathText

/**
 * Turns the Markdown of an AI answer into styled text for a chat bubble: real bold and italic (never the raw asterisks),
 * headings, bullets and numbers with hanging indents, quotes, inline code and mathematics with raised and lowered characters.
 * Tables, code blocks and display formulas are separate views (see [AiBody]); the parsing itself lives in [AiParse].
 */
object AiMd {
    class Pal(val ink: Int, val accent: Int, val sub: Int, val codeBg: Int, val density: Float)

    private const val F = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE

    /** A formula as styled text: serif italic, with real superscripts and subscripts. [scale] enlarges display formulas. */
    fun math(latex: String, p: Pal, scale: Float = 1f): CharSequence {
        val sb = SpannableStringBuilder()
        for (r in MathText.parse(latex)) {
            val st = sb.length; sb.append(r.text); val en = sb.length
            if (en == st) continue
            when (r.pos) {
                1 -> { sb.setSpan(SuperscriptSpan(), st, en, F); sb.setSpan(RelativeSizeSpan(0.72f), st, en, F) }
                -1 -> { sb.setSpan(SubscriptSpan(), st, en, F); sb.setSpan(RelativeSizeSpan(0.72f), st, en, F) }
            }
        }
        if (sb.isEmpty()) return sb
        sb.setSpan(TypefaceSpan("serif"), 0, sb.length, F)
        sb.setSpan(StyleSpan(Typeface.ITALIC), 0, sb.length, F)
        if (scale != 1f) sb.setSpan(RelativeSizeSpan(scale), 0, sb.length, F)
        return sb
    }

    /** Inline Markdown (bold, italic, code, strike, links, formulas) appended to [sb]. */
    fun append(sb: SpannableStringBuilder, text: String, p: Pal, baseFlags: Int = 0) {
        for (r in AiParse.runs(text, baseFlags)) {
            if (r.flags and AiParse.MATH != 0) {
                // typeset in place (fractions stacked, roots, raised digits); the plain Unicode form is what gets copied
                val plain = MathText.plain(r.text).ifBlank { " " }
                val st = sb.length; sb.append(plain)
                sb.setSpan(MathSpan(r.text, p.ink, plain), st, sb.length, F)
                continue
            }
            val st = sb.length; sb.append(r.text); val en = sb.length
            if (en == st) continue
            val style = (if (r.flags and AiParse.BOLD != 0) Typeface.BOLD else 0) or (if (r.flags and AiParse.ITALIC != 0) Typeface.ITALIC else 0)
            if (style != 0) sb.setSpan(StyleSpan(style), st, en, F)
            if (r.flags and AiParse.CODE != 0) { sb.setSpan(TypefaceSpan("monospace"), st, en, F); sb.setSpan(BackgroundColorSpan(p.codeBg), st, en, F); sb.setSpan(RelativeSizeSpan(0.92f), st, en, F) }
            if (r.flags and AiParse.STRIKE != 0) sb.setSpan(StrikethroughSpan(), st, en, F)
            if (r.flags and AiParse.LINK != 0) sb.setSpan(ForegroundColorSpan(p.accent), st, en, F)
        }
    }

    /** One table cell or short label. */
    fun inline(text: String, p: Pal, baseFlags: Int = 0): CharSequence = SpannableStringBuilder().also { append(it, text, p, baseFlags) }

    /** Headings, paragraphs, lists and quotes of one text segment. */
    fun render(md: String, p: Pal): CharSequence {
        val sb = SpannableStringBuilder()
        val d = p.density
        fun gap() { if (sb.isNotEmpty()) { val s = sb.length; sb.append('\n'); sb.setSpan(RelativeSizeSpan(0.5f), s, s + 1, F) } }
        var prev = ' '
        for (b in AiParse.blocks(md)) {
            if (b.kind == 'e') continue
            val listy = b.kind == 'b' || b.kind == 'n'; val prevListy = prev == 'b' || prev == 'n'
            if (sb.isNotEmpty() && b.kind != 'r' && !(listy && prevListy) && !(b.kind == 'h' && prev == 'h')) gap()
            val st = sb.length
            when (b.kind) {
                'h' -> { append(sb, b.text, p, AiParse.BOLD); sb.setSpan(RelativeSizeSpan(if (b.depth <= 2) 1.18f else 1.06f), st, sb.length, F); sb.setSpan(ForegroundColorSpan(p.ink), st, sb.length, F) }
                'b' -> { sb.append(when (b.depth) { 0 -> "•  "; 1 -> "◦  "; else -> "▪  " }); append(sb, b.text, p) }
                'n' -> { sb.append(b.tag).append(".  "); append(sb, b.text, p) }
                'q' -> { append(sb, b.text, p, AiParse.ITALIC) }
                'r' -> { prev = 'r'; continue }
                else -> append(sb, b.text, p)
            }
            if (b.kind == 'b' || b.kind == 'n') {
                val first = ((10 + 16 * b.depth) * d).toInt(); val rest = first + ((if (b.kind == 'n') 20 else 14) * d).toInt()
                sb.append('\n'); sb.setSpan(LeadingMarginSpan.Standard(first, rest), st, sb.length, F)
            } else if (b.kind == 'q') {
                sb.append('\n'); sb.setSpan(QuoteSpan(p.accent), st, sb.length, F)
            } else sb.append('\n')
            prev = b.kind
        }
        var end = sb.length
        while (end > 0 && sb[end - 1].isWhitespace()) end--
        return sb.subSequence(0, end)
    }
}
