package com.notia.mobile.core

/**
 * Finds LaTeX maths inside ordinary text: $$…$$ and \[…\] (display), \(…\) and $…$ (inline). A lone dollar sign that is a price
 * ("$5 and $10") is left alone: an inline $…$ must hug its content and must not be followed by a digit. Plain Kotlin.
 */
object MathSplit {
    class Seg(val text: String, val math: Boolean, val display: Boolean = false)

    private val CMD = Regex("\\\\(frac|dfrac|sqrt|sum|int|prod|lim|alpha|beta|gamma|theta|pi|infty|cdot|times|leq|geq|neq|approx|rightarrow|Rightarrow|begin)\\b")

    fun hasMath(s: String): Boolean = s.length >= 3 && (s.indexOf('$') >= 0 || s.indexOf('\\') >= 0) && split(s).any { it.math }

    fun split(s: String): List<Seg> {
        val out = ArrayList<Seg>()
        val buf = StringBuilder()
        fun flush() { if (buf.isNotEmpty()) { out.add(Seg(buf.toString(), false)); buf.setLength(0) } }
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i]
            if (c == '\\' && i + 1 < n && (s[i + 1] == '[' || s[i + 1] == '(')) {
                val close = if (s[i + 1] == '[') "\\]" else "\\)"
                val e = s.indexOf(close, i + 2)
                if (e > 0) { flush(); out.add(Seg(s.substring(i + 2, e).trim(), true, s[i + 1] == '[')); i = e + 2; continue }
            }
            if (c == '$') {
                if (i + 1 < n && s[i + 1] == '$') {
                    val e = s.indexOf("$$", i + 2)
                    if (e > 0) { flush(); out.add(Seg(s.substring(i + 2, e).trim(), true, true)); i = e + 2; continue }
                } else if (i + 1 < n && !s[i + 1].isWhitespace() && (i == 0 || s[i - 1] != '\\')) {
                    var e = i + 1
                    while (e < n) { if (s[e] == '$' && s[e - 1] != '\\') break; if (s[e] == '\n') { e = n; break }; e++ }
                    if (e < n && !s[e - 1].isWhitespace() && !(e + 1 < n && s[e + 1].isDigit()) && e > i + 1) {
                        flush(); out.add(Seg(s.substring(i + 1, e), true, false)); i = e + 1; continue
                    }
                }
            }
            buf.append(c); i++
        }
        flush()
        // an undelimited formula line (\frac{a}{b} = c on its own) is maths too
        if (out.size == 1 && !out[0].math) {
            val t = out[0].text.trim()
            if (t.startsWith("\\") && CMD.containsMatchIn(t) && !t.contains("  ")) return listOf(Seg(t, true, true))
        }
        return out
    }
}
