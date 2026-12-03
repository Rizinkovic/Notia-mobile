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
import android.text.style.TypefaceSpan

/**
 * Gemini answers are Markdown. This turns them into styled text for a chat bubble: real bold and italic (never the raw asterisks),
 * headings, bullets and numbers with hanging indents, quotes, code and simple tables. It also copes with half-finished text,
 * so an answer can be shown while it is still streaming in.
 */
object AiMd {
    class Run(val text: String, val flags: Int)
    class Block(val kind: Char, val depth: Int, val text: String, val tag: String = "")
    class Pal(val ink: Int, val accent: Int, val sub: Int, val codeBg: Int, val density: Float)

    const val BOLD = 1; const val ITALIC = 2; const val CODE = 4; const val STRIKE = 8; const val LINK = 16

    // ---- inline: **bold**, *italic*, ***both***, __bold__, _italic_, `code`, ~~strike~~, [text](url) ----
    private fun findClose(s: String, marker: String, from: Int): Int {
        var j = s.indexOf(marker, from)
        while (j >= 0) {
            val before = s[j - 1]
            val after = if (j + marker.length < s.length) s[j + marker.length] else ' '
            // a closing marker follows a non-space; a lone * or _ must not be the edge of a longer run
            if (j > from && !before.isWhitespace() && (marker.length > 1 || (after != marker[0] && before != marker[0])) && (marker[0] == '*' || !after.isLetterOrDigit())) return j
            j = s.indexOf(marker, j + 1)
        }
        return -1
    }

    fun runs(s: String, flags: Int = 0, out: MutableList<Run> = ArrayList()): MutableList<Run> {
        val buf = StringBuilder()
        fun flush() { if (buf.isNotEmpty()) { out.add(Run(buf.toString(), flags)); buf.setLength(0) } }
        var i = 0; val n = s.length
        while (i < n) {
            val c = s[i]
            if (c == '*' || c == '_') {
                var k = 1; while (i + k < n && s[i + k] == c) k++
                val run = Math.min(k, 3)
                val opens = (run > 1 || i == 0 || !s[i - 1].isLetterOrDigit()) && i + run < n && !s[i + run].isWhitespace()
                val marker = c.toString().repeat(run)
                val close = if (opens) findClose(s, marker, i + run) else -1
                // a lone * or _ without a partner is just a character (5*3, 2 * 3)
                if (opens && (close >= 0 || run > 1)) {
                    // an unclosed marker (the answer is still arriving) styles the rest of the text
                    val end = if (close >= 0) close else n
                    flush()
                    runs(s.substring(i + run, end), flags or (if (run == 1) ITALIC else if (run == 2) BOLD else BOLD or ITALIC), out)
                    i = if (close >= 0) close + run else n
                    continue
                }
                if (k >= 2) { i += k; continue }          // stray ** or __ vanish instead of showing as symbols
            } else if (c == '`') {
                val e = s.indexOf('`', i + 1)
                if (e > i + 1) { flush(); out.add(Run(s.substring(i + 1, e), flags or CODE)); i = e + 1; continue }
            } else if (c == '~' && s.startsWith("~~", i)) {
                val e = s.indexOf("~~", i + 2)
                if (e > i + 2) { flush(); runs(s.substring(i + 2, e), flags or STRIKE, out); i = e + 2; continue }
            } else if (c == '[') {
                val m = LINK_RX.find(s, i)
                if (m != null && m.range.first == i) { flush(); runs(m.groupValues[1], flags or LINK, out); i = m.range.last + 1; continue }
            }
            buf.append(c); i++
        }
        flush()
        return out
    }

    private val LINK_RX = Regex("\\[([^\\]]+)]\\(([^)\\s]+)\\)")
    private val HEAD = Regex("^(#{1,6})\\s+(.*)$")
    private val RULE = Regex("^([-*_])(\\s*\\1){2,}$")
    private val BUL = Regex("^[-*+•]\\s+(.*)$")
    private val NUM = Regex("^(\\d+)[.)]\\s+(.*)$")
    private val SEP = Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?$")

    // ---- blocks ----
    fun parse(md: String): List<Block> {
        val out = ArrayList<Block>(); var code = StringBuilder(); var inCode = false
        for (raw in md.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val line = raw.trimEnd(); val t = line.trim()
            if (t.startsWith("```")) { if (inCode) { out.add(Block('c', 0, code.toString().trimEnd('\n'))); code = StringBuilder() }; inCode = !inCode; continue }
            if (inCode) { code.append(raw).append('\n'); continue }
            if (t.isEmpty()) { if (out.isNotEmpty() && out.last().kind != 'e') out.add(Block('e', 0, "")); continue }
            val depth = Math.min(3, (line.length - line.trimStart().length) / 2)
            val hm = HEAD.find(t)
            if (hm != null) { out.add(Block('h', hm.groupValues[1].length, hm.groupValues[2].trim().trim('*', '#', ' '))); continue }
            if (RULE.matches(t)) { out.add(Block('r', 0, "")); continue }
            val bm = BUL.find(t)
            if (bm != null) { out.add(Block('b', depth, bm.groupValues[1])); continue }
            val nm = NUM.find(t)
            if (nm != null) { out.add(Block('n', depth, nm.groupValues[2], nm.groupValues[1])); continue }
            if (t.startsWith(">")) { out.add(Block('q', 0, t.removePrefix(">").trim())); continue }
            if (t.startsWith("|")) {
                if (SEP.matches(t)) continue
                out.add(Block('t', if (out.lastOrNull()?.kind == 't') 1 else 0, t.trim('|').split('|').joinToString("  ·  ") { it.trim() })); continue
            }
            out.add(Block('p', 0, t))
        }
        if (inCode && code.isNotEmpty()) out.add(Block('c', 0, code.toString().trimEnd('\n')))
        return out
    }

    private fun append(sb: SpannableStringBuilder, text: String, p: Pal, baseFlags: Int = 0) {
        for (r in runs(text, baseFlags)) {
            val st = sb.length; sb.append(r.text); val en = sb.length
            if (en == st) continue
            val f = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            val style = (if (r.flags and BOLD != 0) Typeface.BOLD else 0) or (if (r.flags and ITALIC != 0) Typeface.ITALIC else 0)
            if (style != 0) sb.setSpan(StyleSpan(style), st, en, f)
            if (r.flags and CODE != 0) { sb.setSpan(TypefaceSpan("monospace"), st, en, f); sb.setSpan(BackgroundColorSpan(p.codeBg), st, en, f); sb.setSpan(RelativeSizeSpan(0.92f), st, en, f) }
            if (r.flags and STRIKE != 0) sb.setSpan(StrikethroughSpan(), st, en, f)
            if (r.flags and LINK != 0) sb.setSpan(ForegroundColorSpan(p.accent), st, en, f)
        }
    }

    fun render(md: String, p: Pal): CharSequence {
        val sb = SpannableStringBuilder()
        val d = p.density
        fun gap() { if (sb.isNotEmpty()) { val s = sb.length; sb.append('\n'); sb.setSpan(RelativeSizeSpan(0.5f), s, s + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } }
        var prev = ' '; var blank = false
        for (b in parse(md)) {
            if (b.kind == 'e') { blank = true; continue }
            val listy = b.kind == 'b' || b.kind == 'n'; val prevListy = prev == 'b' || prev == 'n'
            if (sb.isNotEmpty() && b.kind != 'r' && !(listy && prevListy) && !(b.kind == 't' && prev == 't') && !(b.kind == 'h' && prev == 'h')) gap()
            blank = false
            val st = sb.length
            when (b.kind) {
                'h' -> { append(sb, b.text, p, BOLD); sb.setSpan(RelativeSizeSpan(if (b.depth <= 2) 1.18f else 1.06f), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                'b' -> { sb.append(if (b.depth == 0) "•  " else "–  "); append(sb, b.text, p) }
                'n' -> { sb.append(b.tag).append(".  "); append(sb, b.text, p) }
                'q' -> { append(sb, b.text, p, ITALIC) }
                'c' -> { val s2 = sb.length; sb.append(b.text); sb.setSpan(TypefaceSpan("monospace"), s2, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); sb.setSpan(BackgroundColorSpan(p.codeBg), s2, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); sb.setSpan(RelativeSizeSpan(0.9f), s2, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                'r' -> { prev = 'r'; continue }
                't' -> append(sb, b.text, p, if (b.depth == 0) BOLD else 0)
                else -> append(sb, b.text, p)
            }
            if (b.kind == 'b' || b.kind == 'n') {
                val first = ((10 + 16 * b.depth) * d).toInt(); val rest = first + ((if (b.kind == 'n') 20 else 14) * d).toInt()
                sb.append('\n'); sb.setSpan(LeadingMarginSpan.Standard(first, rest), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (b.kind == 'q') {
                sb.append('\n'); sb.setSpan(QuoteSpan(p.accent), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else sb.append('\n')
            prev = b.kind
        }
        var end = sb.length
        while (end > 0 && sb[end - 1].isWhitespace()) end--
        return sb.subSequence(0, end)
    }
}
