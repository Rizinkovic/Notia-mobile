package com.notia.mobile.core

/**
 * Everything the AI chat needs to understand an answer, in plain Kotlin (no Android), so it can be unit-tested on a PC:
 * the "where does this answer come from" tag, Markdown blocks (headings, lists, tables, code), inline styles
 * (bold, italic, code, strike, links) and mathematics written in LaTeX ($x^2$, $$\frac{a}{b}$$, \(..\), \[..\]).
 */
object AiParse {
    // ---------------------------------------------------------------- where the answer comes from
    /** [src] is "doc" (found in the document), "gen" (general knowledge, NOT from the document), "mix", or "" (no tag yet). */
    class Sourced(val src: String, val body: String)

    private val TAG = Regex("^\\s*\\[SRC:(DOC|GEN|MIX)]\\s*", RegexOption.IGNORE_CASE)
    private val TAGS = listOf("[SRC:DOC]", "[SRC:GEN]", "[SRC:MIX]")

    /** Splits the leading [SRC:..] tag off an answer. While the tag is still arriving (streaming) nothing is shown yet. */
    fun source(text: String): Sourced {
        val m = TAG.find(text)
        if (m != null) return Sourced(m.groupValues[1].lowercase(), text.substring(m.range.last + 1))
        val t = text.trimStart()
        if (t.isEmpty()) return Sourced("", "")
        if (t.length < TAGS[0].length && t[0] == '[' && TAGS.any { it.startsWith(t.uppercase()) }) return Sourced("", "")
        return Sourced("", text)
    }

    // ---------------------------------------------------------------- inline
    const val BOLD = 1; const val ITALIC = 2; const val CODE = 4; const val STRIKE = 8; const val LINK = 16; const val MATH = 32

    class Run(val text: String, val flags: Int)

    private fun findClose(s: String, marker: String, from: Int): Int {
        var j = s.indexOf(marker, from)
        while (j >= 0) {
            val before = if (j > 0) s[j - 1] else ' '
            val after = if (j + marker.length < s.length) s[j + marker.length] else ' '
            // a closing marker follows a non-space; a lone * or _ must not be the edge of a longer run
            if (j > from && !before.isWhitespace() && (marker.length > 1 || (after != marker[0] && before != marker[0])) && (marker[0] == '*' || !after.isLetterOrDigit())) return j
            j = s.indexOf(marker, j + 1)
        }
        return -1
    }

    /** End index (exclusive of the closing `$`) of an inline `$...$` formula starting at [i], or -1 when it is not a formula (a price, say). */
    private fun dollarClose(s: String, i: Int): Int {
        if (i + 1 >= s.length || s[i + 1].isWhitespace() || s[i + 1] == '$') return -1
        var j = i + 1
        while (j < s.length && j - i < 160) {
            if (s[j] == '\\') { j += 2; continue }
            if (s[j] == '$') {
                if (s[j - 1].isWhitespace()) return -1
                if (j + 1 < s.length && s[j + 1].isDigit()) return -1
                val body = s.substring(i + 1, j)
                if (Regex("^\\d[\\d.,]*$").matches(body)) return -1
                return j
            }
            j++
        }
        return -1
    }

    fun runs(s: String, flags: Int = 0, out: MutableList<Run> = ArrayList()): MutableList<Run> {
        val buf = StringBuilder()
        fun flush() { if (buf.isNotEmpty()) { out.add(Run(buf.toString(), flags)); buf.setLength(0) } }
        var i = 0; val n = s.length
        while (i < n) {
            val c = s[i]
            if (c == '\\' && i + 1 < n) {
                val d = s[i + 1]
                if (d == '(') { val e = s.indexOf("\\)", i + 2); if (e > i + 2) { flush(); out.add(Run(s.substring(i + 2, e), flags or MATH)); i = e + 2; continue } }
                if (d == '[') { val e = s.indexOf("\\]", i + 2); if (e > i + 2) { flush(); out.add(Run(s.substring(i + 2, e), flags or MATH)); i = e + 2; continue } }
                if ("*_`$~#|\\[]{}".indexOf(d) >= 0 && d != '{' && d != '}') { buf.append(d); i += 2; continue }
            }
            if (c == '$') {
                if (s.startsWith("$$", i)) { val e = s.indexOf("$$", i + 2); if (e > i + 2) { flush(); out.add(Run(s.substring(i + 2, e), flags or MATH)); i = e + 2; continue } }
                val e = dollarClose(s, i)
                if (e > 0) { flush(); out.add(Run(s.substring(i + 1, e), flags or MATH)); i = e + 1; continue }
            } else if (c == '*' || c == '_') {
                var k = 1; while (i + k < n && s[i + k] == c) k++
                val run = Math.min(k, 3)
                val opens = (run > 1 || i == 0 || !s[i - 1].isLetterOrDigit()) && i + run < n && !s[i + run].isWhitespace()
                val marker = c.toString().repeat(run)
                val close = if (opens) findClose(s, marker, i + run) else -1
                // a lone * or _ without a partner is just a character (5*3, 2 * 3, snake_case)
                if (opens && (close >= 0 || run > 1)) {
                    // an unclosed marker (the answer is still arriving) styles the rest of the text
                    val end = if (close >= 0) close else n
                    flush()
                    runs(s.substring(i + run, end), flags or (if (run == 1) ITALIC else if (run == 2) BOLD else BOLD or ITALIC), out)
                    i = if (close >= 0) close + run else n
                    continue
                }
                if (k >= 2) { i += k; continue }          // stray ** or __ vanish instead of showing as symbols
                if (i + k >= n && (i == 0 || s[i - 1].isWhitespace())) { i += k; continue }   // a lone * still arriving at the end of a streamed answer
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

    // ---------------------------------------------------------------- blocks of plain text
    class Block(val kind: Char, val depth: Int, val text: String, val tag: String = "")

    private val HEAD = Regex("^(#{1,6})\\s+(.*)$")
    private val RULE = Regex("^([-*_])(\\s*\\1){2,}$")
    private val BUL = Regex("^[-*+•–—·‣◦▪●○■□➢➤✓✔▸►]\\s+(.*)$")
    private val NUM = Regex("^(\\d+)[.)]\\s+(.*)$")
    private val SEP = Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?$")

    /** Kinds: h heading, b bullet, n number, q quote, r rule, p paragraph, e blank line. */
    fun blocks(md: String): List<Block> {
        val out = ArrayList<Block>()
        for (raw in md.split('\n')) {
            val line = raw.trimEnd(); val t = line.trim()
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
            out.add(Block('p', 0, t))
        }
        return out
    }

    // ---------------------------------------------------------------- segments: text, table, code, display maths
    sealed class Seg
    class Text(val md: String) : Seg()
    /** [aligns]: 0 left, 1 centre, 2 right. Every row has exactly as many cells as the header. */
    class Table(val rows: List<List<String>>, val aligns: List<Int>) : Seg()
    /** [closed] is false while the closing fence has not arrived yet (an answer still streaming). */
    class Code(val lang: String, val body: String, val closed: Boolean = true) : Seg()
    class Formula(val latex: String) : Seg()

    private fun cells(line: String): List<String> {
        var t = line.trim()
        if (t.startsWith("|")) t = t.substring(1)
        if (t.endsWith("|") && !t.endsWith("\\|")) t = t.substring(0, t.length - 1)
        val out = ArrayList<String>(); val sb = StringBuilder()
        var k = 0
        while (k < t.length) {
            if (t[k] == '\\' && k + 1 < t.length && t[k + 1] == '|') { sb.append('|'); k += 2; continue }
            if (t[k] == '|') { out.add(sb.toString().trim()); sb.setLength(0) } else sb.append(t[k])
            k++
        }
        out.add(sb.toString().trim())
        return out
    }

    private fun alignOf(c: String): Int { val t = c.trim(); val l = t.startsWith(":"); val r = t.endsWith(":"); return if (l && r) 1 else if (r) 2 else 0 }

    private val BARE_LATEX = Regex("\\\\(frac|dfrac|sqrt|sum|int|prod|lim|begin|left|cdot|times|leq|geq|neq|alpha|beta|theta|pi|infty|text)\\b")
    private val PROSE = Regex("[A-Za-zÀ-ÿ]{3,}\\s+[A-Za-zÀ-ÿ]{3,}\\s+[A-Za-zÀ-ÿ]{3,}")

    fun segments(md: String): List<Seg> {
        val lines = md.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = ArrayList<Seg>(); val text = StringBuilder()
        fun flushText() { val t = text.toString().trim('\n'); if (t.isNotBlank()) out.add(Text(t)); text.setLength(0) }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]; val t = line.trim()
            if (t.startsWith("```")) {
                flushText()
                val lang = t.removePrefix("```").trim(); val body = StringBuilder(); i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) { body.append(lines[i]).append('\n'); i++ }
                out.add(Code(lang, body.toString().trimEnd('\n'), i < lines.size)); i++; continue
            }
            if (t.startsWith("$$") || t.startsWith("\\[")) {
                val open = if (t.startsWith("$$")) "$$" else "\\["; val close = if (open == "$$") "$$" else "\\]"
                val rest = t.substring(open.length)
                val e = rest.indexOf(close)
                flushText()
                if (e >= 0) { out.add(Formula(rest.substring(0, e).trim())); i++; continue }
                val body = StringBuilder(rest); i++
                while (i < lines.size) {
                    val l2 = lines[i]; val k = l2.indexOf(close)
                    if (k >= 0) { body.append('\n').append(l2.substring(0, k)); i++; break }
                    body.append('\n').append(l2); i++
                    if (body.length > 4000) break
                }
                out.add(Formula(body.toString().trim())); continue
            }
            // a table: a header row, then a separator row, then body rows
            if (t.startsWith("|") && t.count { it == '|' } >= 2 && i + 1 < lines.size && SEP.matches(lines[i + 1].trim()) && lines[i + 1].trim().contains('-')) {
                flushText()
                val head = cells(t); val al = cells(lines[i + 1]).map { alignOf(it) }
                val rows = ArrayList<List<String>>(); rows.add(head)
                var k = i + 2
                while (k < lines.size && lines[k].trim().startsWith("|")) { rows.add(cells(lines[k])); k++ }
                val w = head.size
                val fixed = rows.map { r -> if (r.size == w) r else if (r.size > w) r.take(w) else r + List(w - r.size) { "" } }
                out.add(Table(fixed, List(w) { al.getOrElse(it) { 0 } })); i = k; continue
            }
            // a line of bare LaTeX the model forgot to put between $$ (no words around it): show it as an equation too
            if (t.length in 6..400 && !t.contains('$') && BARE_LATEX.containsMatchIn(t) && !PROSE.containsMatchIn(t)) { flushText(); out.add(Formula(t)); i++; continue }
            text.append(line).append('\n'); i++
        }
        flushText()
        return out
    }

    /** Replaces every formula of [md] (outside code blocks) with [f] of its LaTeX; used to put maths into notes as readable Unicode. */
    fun replaceMath(md: String, f: (String) -> String): String {
        val parts = md.split("```")
        val sb = StringBuilder()
        for ((k, part) in parts.withIndex()) {
            if (k > 0) sb.append("```")
            if (k % 2 == 1) { sb.append(part); continue }
            var i = 0; val s = part; val n = s.length
            while (i < n) {
                val c = s[i]
                if (c == '\\' && i + 1 < n && (s[i + 1] == '(' || s[i + 1] == '[')) {
                    val close = if (s[i + 1] == '(') "\\)" else "\\]"
                    val e = s.indexOf(close, i + 2)
                    if (e > i + 2) { sb.append(f(s.substring(i + 2, e))); i = e + 2; continue }
                }
                if (c == '\\' && i + 1 < n && s[i + 1] == '$') { sb.append('$'); i += 2; continue }
                if (c == '$') {
                    if (s.startsWith("$$", i)) { val e = s.indexOf("$$", i + 2); if (e > i + 2) { sb.append(f(s.substring(i + 2, e).trim())); i = e + 2; continue } }
                    val e = dollarClose(s, i)
                    if (e > 0) { sb.append(f(s.substring(i + 1, e))); i = e + 1; continue }
                }
                sb.append(c); i++
            }
        }
        return sb.toString()
    }

    /** The Markdown of an answer with its formulas written as Unicode text, ready for a note. */
    fun forNote(md: String): String = replaceMath(diagramsAsText(md)) { MathText.plain(it) }

    /** In a note a diagram becomes a plain list of arrows (the note editor has no flowchart block). */
    private fun diagramsAsText(md: String): String {
        if (!md.contains("```diagram")) return md
        return Regex("```\\s*diagram[^\\n]*\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).replace(md) { m ->
            m.groupValues[1].lines().filter { it.isNotBlank() }.joinToString("\n") { l ->
                "- " + l.replace(Regex("[\\w-]+\\s*[\\[({]([^\\])}]*)[\\])}]"), "$1").replace("->", "→").replace("-->", "→").trim()
            } + "\n"
        }
    }

    // ---------------------------------------------------------------- one line (history titles and previews)
    private val RX_MARK = Regex("[*_`#>~|]+|\\$+")
    private val RX_WS = Regex("\\s+")

    /** One clean line for the chat list: no Markdown symbols, no line breaks, at most [max] characters (cut at a word). */
    fun line(md: String, max: Int = 100): String {
        var t = try { plain(md) } catch (e: Throwable) { md }
        t = t.replace("•", " ").replace("—————", " ")
        t = RX_MARK.replace(t, " ")
        t = RX_WS.replace(t, " ").trim()
        if (t.length <= max) return t
        val cut = t.lastIndexOf(' ', max).let { if (it < max / 2) max else it }
        return t.substring(0, cut).trimEnd(',', ';', ':', ' ', '.') + "…"
    }

    /** Cheap clean-up for text stored by older versions (Markdown symbols and line breaks), safe to run on every redraw. */
    fun tidy(s: String): String = RX_WS.replace(RX_MARK.replace(s, " "), " ").trim()

    /** A short name for a chat, made from its first question: the first sentence, cut at a word. */
    fun title(md: String, max: Int = 46): String {
        val l = line(md, 200)
        val end = l.indexOfFirst { it == '?' || it == '!' || it == '.' || it == '\u2026' }.let { if (it in 8 until l.length) it + 1 else l.length }
        val t = l.substring(0, end).trim()
        return if (t.length <= max) t else line(t, max)
    }

    // ---------------------------------------------------------------- plain text (copy, export)
    /** The answer as readable plain text: no Markdown symbols, tables as tab-separated rows, maths in Unicode. */
    fun plain(md: String): String {
        val sb = StringBuilder()
        fun inline(s: String) = runs(s).joinToString("") { if (it.flags and MATH != 0) MathText.plain(it.text) else it.text }
        for (seg in segments(md)) {
            if (sb.isNotEmpty()) sb.append("\n\n")
            when (seg) {
                is Text -> {
                    var first = true
                    for (b in blocks(seg.md)) {
                        if (b.kind == 'e') { sb.append('\n'); first = true; continue }
                        if (!first) sb.append('\n'); first = false
                        when (b.kind) {
                            'b' -> sb.append("  ".repeat(b.depth)).append("• ").append(inline(b.text))
                            'n' -> sb.append("  ".repeat(b.depth)).append(b.tag).append(". ").append(inline(b.text))
                            'r' -> sb.append("—————")
                            else -> sb.append(inline(b.text))
                        }
                    }
                }
                is Table -> seg.rows.forEachIndexed { r, row -> if (r > 0) sb.append('\n'); sb.append(row.joinToString("\t") { inline(it) }) }
                is Code -> sb.append(seg.body)
                is Formula -> sb.append(MathText.plain(seg.latex))
            }
        }
        return sb.toString().trim()
    }
}

/**
 * A small LaTeX-to-text converter for the maths an AI usually writes: fractions, roots, powers, indices, Greek letters,
 * operators, sums and integrals. It returns runs flagged normal / superscript / subscript, so the chat can draw real
 * raised and lowered digits instead of relying on exotic Unicode characters, and a plain version for copying.
 */
object MathText {
    /** [pos]: 0 normal, 1 superscript, -1 subscript. */
    class MRun(val text: String, val pos: Int)

    internal val SYM = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η", "theta" to "θ", "vartheta" to "ϑ",
        "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π", "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ",
        "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
        "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓", "leq" to "≤", "le" to "≤", "geq" to "≥", "ge" to "≥", "neq" to "≠", "ne" to "≠", "approx" to "≈",
        "equiv" to "≡", "sim" to "∼", "simeq" to "≃", "cong" to "≅", "propto" to "∝", "infty" to "∞", "partial" to "∂", "nabla" to "∇", "forall" to "∀", "exists" to "∃",
        "in" to "∈", "notin" to "∉", "ni" to "∋", "subset" to "⊂", "subseteq" to "⊆", "supset" to "⊃", "supseteq" to "⊇", "cup" to "∪", "cap" to "∩", "emptyset" to "∅", "varnothing" to "∅",
        "to" to "→", "rightarrow" to "→", "longrightarrow" to "⟶", "leftarrow" to "←", "uparrow" to "↑", "downarrow" to "↓", "Rightarrow" to "⇒", "implies" to "⇒", "Leftarrow" to "⇐",
        "Leftrightarrow" to "⇔", "iff" to "⇔", "leftrightarrow" to "↔", "mapsto" to "↦", "ldots" to "…", "dots" to "…", "cdots" to "⋯", "vdots" to "⋮",
        "sum" to "∑", "prod" to "∏", "int" to "∫", "iint" to "∬", "oint" to "∮", "circ" to "∘", "degree" to "°", "angle" to "∠", "perp" to "⊥", "parallel" to "∥", "ll" to "≪", "gg" to "≫",
        "land" to "∧", "wedge" to "∧", "lor" to "∨", "vee" to "∨", "neg" to "¬", "lnot" to "¬", "therefore" to "∴", "because" to "∵", "langle" to "⟨", "rangle" to "⟩",
        "lfloor" to "⌊", "rfloor" to "⌋", "lceil" to "⌈", "rceil" to "⌉", "hbar" to "ℏ", "ell" to "ℓ", "Re" to "ℜ", "Im" to "ℑ", "aleph" to "ℵ", "prime" to "′", "star" to "⋆",
        "bullet" to "•", "oplus" to "⊕", "otimes" to "⊗", "setminus" to "∖", "mid" to "∣", "vert" to "|", "Vert" to "‖", "triangle" to "△", "square" to "□", "checkmark" to "✓",
        "quad" to " ", "qquad" to "  ", "space" to " ", "lbrace" to "{", "rbrace" to "}", "backslash" to "\\",
        "sin" to "sin", "cos" to "cos", "tan" to "tan", "cot" to "cot", "sec" to "sec", "csc" to "csc", "arcsin" to "arcsin", "arccos" to "arccos", "arctan" to "arctan",
        "sinh" to "sinh", "cosh" to "cosh", "tanh" to "tanh", "log" to "log", "ln" to "ln", "lg" to "lg", "exp" to "exp", "max" to "max", "min" to "min", "sup" to "sup", "inf" to "inf",
        "lim" to "lim", "det" to "det", "gcd" to "gcd", "deg" to "deg", "dim" to "dim", "ker" to "ker", "arg" to "arg", "Pr" to "Pr", "mod" to "mod", "bmod" to "mod",
    )
    private val WRAPPERS = setOf("text", "mathrm", "mathbf", "mathit", "mathsf", "mathtt", "textbf", "textit", "operatorname", "boldsymbol", "bm", "mathcal", "mathscr", "displaystyle", "textstyle", "rm", "bf", "it", "limits", "nolimits", "underline", "boxed", "cancel", "mbox", "hbox", "tfrac_", "substack")
    private val SKIP = setOf("left", "right", "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr", "biggl", "biggr", "middle", "label", "nonumber", "notag", "hline", "hfill", "phantom", "vphantom", "hphantom")
    private val COMBINE = mapOf("vec" to '\u20D7', "hat" to '\u0302', "bar" to '\u0304', "overline" to '\u0304', "dot" to '\u0307', "ddot" to '\u0308', "tilde" to '\u0303', "widehat" to '\u0302', "widetilde" to '\u0303', "overrightarrow" to '\u20D7', "acute" to '\u0301', "grave" to '\u0300')
    private val BB = mapOf('N' to "ℕ", 'Z' to "ℤ", 'Q' to "ℚ", 'R' to "ℝ", 'C' to "ℂ", 'P' to "ℙ", 'H' to "ℍ")
    private const val SUP = "0123456789+-=()niabcdefghjklmoprstuvwxyz"
    private const val SUP_TO = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿⁱᵃᵇᶜᵈᵉᶠᵍʰʲᵏˡᵐᵒᵖʳˢᵗᵘᵛʷˣʸᶻ"
    private const val SUB = "0123456789+-=()aehijklmnoprstuvx"
    private const val SUB_TO = "₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₕᵢⱼₖₗₘₙₒₚᵣₛₜᵤᵥₓ"

    private class P(val s: String) { var i = 0; fun more() = i < s.length; fun peek() = s[i] }

    fun parse(latex: String): List<MRun> {
        val out = ArrayList<MRun>()
        try { seq(P(latex.trim().take(2000)), out, 0, false, 0) } catch (e: Exception) { out.clear(); out.add(MRun(latex, 0)) }
        // merge neighbours with the same position
        val m = ArrayList<MRun>()
        for (r in out) { if (r.text.isEmpty()) continue; if (m.isNotEmpty() && m.last().pos == r.pos) m[m.size - 1] = MRun(m.last().text + r.text, r.pos) else m.add(r) }
        return m
    }

    private fun skipSpace(p: P) { while (p.more() && p.peek() == ' ') p.i++ }

    /** One argument: a {group}, a \command or a single character, as runs positioned at [pos]. */
    private fun arg(p: P, pos: Int, depth: Int): List<MRun> {
        skipSpace(p)
        val tmp = ArrayList<MRun>()
        if (!p.more()) return tmp
        when (p.peek()) {
            '{' -> { p.i++; seq(p, tmp, pos, true, depth + 1) }
            '\\' -> command(p, tmp, pos, depth + 1)
            else -> { tmp.add(MRun(p.peek().toString(), pos)); p.i++ }
        }
        return tmp
    }

    private fun flat(r: List<MRun>) = r.joinToString("") { it.text }
    private fun simple(r: List<MRun>) = r.all { it.pos == 0 } && flat(r).let { it.length <= 1 || it.all { c -> c.isLetterOrDigit() || c == '.' } }

    private fun seq(p: P, out: MutableList<MRun>, pos: Int, group: Boolean, depth: Int) {
        if (depth > 24) { p.i = p.s.length; return }
        while (p.more()) {
            val c = p.peek()
            when (c) {
                '}' -> { p.i++; if (group) return }
                '{' -> { p.i++; seq(p, out, pos, true, depth + 1) }
                '\\' -> command(p, out, pos, depth)
                '^' -> { p.i++; out.addAll(arg(p, 1, depth).map { MRun(it.text, 1) }) }
                '_' -> { p.i++; out.addAll(arg(p, -1, depth).map { MRun(it.text, -1) }) }
                '&', '~' -> { out.add(MRun(" ", pos)); p.i++ }
                '$' -> p.i++
                else -> { out.add(MRun(c.toString(), pos)); p.i++ }
            }
        }
    }

    private fun command(p: P, out: MutableList<MRun>, pos: Int, depth: Int) {
        p.i++                                           // the backslash
        if (!p.more()) return
        val c = p.peek()
        if (!c.isLetter()) {                            // \\ \, \; \{ \% ...
            p.i++
            when (c) { '\\' -> out.add(MRun("\n", pos)); ',', ';', ':', '!', ' ' -> out.add(MRun(" ", pos)); else -> out.add(MRun(c.toString(), pos)) }
            return
        }
        val st = p.i; while (p.more() && p.peek().isLetter()) p.i++
        val name = p.s.substring(st, p.i)
        when {
            name == "frac" || name == "dfrac" || name == "tfrac" || name == "cfrac" -> {
                val a = arg(p, pos, depth); val b = arg(p, pos, depth)
                if (simple(a)) out.addAll(a) else { out.add(MRun("(", pos)); out.addAll(a); out.add(MRun(")", pos)) }
                out.add(MRun("⁄", pos))
                if (simple(b)) out.addAll(b) else { out.add(MRun("(", pos)); out.addAll(b); out.add(MRun(")", pos)) }
            }
            name == "binom" -> { val a = arg(p, pos, depth); val b = arg(p, pos, depth); out.add(MRun("C(", pos)); out.addAll(a); out.add(MRun(", ", pos)); out.addAll(b); out.add(MRun(")", pos)) }
            name == "sqrt" -> {
                var idx = ""
                if (p.more() && p.peek() == '[') { val e = p.s.indexOf(']', p.i); if (e > 0) { idx = p.s.substring(p.i + 1, e).trim(); p.i = e + 1 } }
                val a = arg(p, pos, depth)
                out.add(MRun(when (idx) { "" , "2" -> "√"; "3" -> "∛"; "4" -> "∜"; else -> idx + "√" }, pos))
                if (simple(a)) out.addAll(a) else { out.add(MRun("(", pos)); out.addAll(a); out.add(MRun(")", pos)) }
            }
            name == "mathbb" -> { val a = arg(p, pos, depth); val t = flat(a); out.add(MRun(if (t.length == 1) (BB[t[0]] ?: t) else t, pos)) }
            name in COMBINE -> {
                val a = arg(p, pos, depth); val t = flat(a); val k = COMBINE[name]!!
                if (t.length == 1) out.add(MRun(t + k, pos)) else { out.addAll(a); out.add(MRun(k.toString(), pos)) }
            }
            name == "begin" || name == "end" -> arg(p, pos, depth)
            name == "choose" || name == "over" -> out.add(MRun("⁄", pos))
            name in WRAPPERS -> {
                // \text{...} keeps its spaces; \mathrm{d}x etc. just show the content
                skipSpace(p)
                if (p.more() && p.peek() == '{') { p.i++; seq(p, out, pos, true, depth + 1) }
            }
            name in SKIP -> { if (p.more() && p.peek() == '.') p.i++ }
            SYM.containsKey(name) -> {
                val t = SYM[name]!!; out.add(MRun(t, pos))
                // like LaTeX, a space after a symbol command ("\pi r") is only a separator, not text
                if (t[0].code > 127) { var k = p.i; while (k < p.s.length && p.s[k] == ' ') k++; if (k > p.i && k < p.s.length && p.s[k].isLetter()) p.i = k }
            }
            else -> out.add(MRun(name, pos))
        }
    }

    private fun mapped(t: String, from: String, to: String): String? {
        val sb = StringBuilder()
        for (ch in t) { val k = from.indexOf(ch); if (k < 0) return null; sb.append(to[k]) }
        return sb.toString()
    }

    /** The formula as plain Unicode text (raised and lowered characters become ⁿ and ₙ when they exist, else ^(..) and _(..)). */
    fun plain(latex: String): String {
        val sb = StringBuilder()
        for (r in parse(latex)) when (r.pos) {
            1 -> sb.append(mapped(r.text, SUP, SUP_TO) ?: ("^" + if (r.text.length == 1) r.text else "(" + r.text + ")"))
            -1 -> sb.append(mapped(r.text, SUB, SUB_TO) ?: ("_" + if (r.text.length == 1) r.text else "(" + r.text + ")"))
            else -> sb.append(r.text)
        }
        return sb.toString().replace(Regex("[ \\t]{2,}"), " ").trim()
    }
}
