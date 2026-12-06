package com.notia.mobile.core

/** The parsed shape of a formula; [com.notia.mobile.ui.MathLayout] turns it into something drawable. */
sealed class MNode
/** [kind]: 0 letter or symbol, 1 number, 2 operator or relation (gets spacing), 3 upright text, 4 function name (sin, lim), 5 comma. [style]: 0 normal, 1 bold, 2 upright. */
class MSym(val s: String, val kind: Int, val style: Int = 0) : MNode()
class MRow(val items: List<MNode>) : MNode()
class MFrac(val num: MNode, val den: MNode) : MNode()
class MSqrt(val idx: MNode?, val body: MNode) : MNode()
class MScript(val base: MNode, val sup: MNode?, val sub: MNode?) : MNode()
/** A big operator (sum, product, integral, lim) with its limits. */
class MBig(val sym: String, val upright: Boolean, val lo: MNode?, val hi: MNode?) : MNode()
class MDelim(val l: String, val r: String, val body: MNode) : MNode()
/** [align]: 'c' centred columns, 'l' left aligned, 'a' alternating right/left (aligned equations). */
class MMat(val rows: List<List<MNode>>, val align: Char) : MNode()
class MAcc(val kind: String, val body: MNode) : MNode()
class MSpace(val em: Float) : MNode()

/** A recursive-descent reader for the LaTeX an AI writes. It never throws: what it cannot read becomes plain text. */
object MathTree {
    private val OPS = "+-=<>±∓×÷·∗≤≥≠≈≡∼≃≅∝→←↔⇒⇐⇔↦∈∉∋⊂⊆⊃⊇∪∩∧∨≪≫⊕⊗∖∘∣∥⊥"
    private val FUNS = setOf("sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh", "log", "ln", "lg", "exp", "max", "min", "sup", "inf", "lim", "det", "gcd", "deg", "dim", "ker", "arg", "Pr", "mod")
    private val BIG = mapOf("sum" to "∑", "prod" to "∏", "int" to "∫", "iint" to "∬", "iiint" to "∭", "oint" to "∮", "bigcup" to "⋃", "bigcap" to "⋂", "coprod" to "∐")
    private val ACC = setOf("vec", "hat", "bar", "overline", "dot", "ddot", "tilde", "widehat", "widetilde", "underline", "overrightarrow", "boxed", "acute", "grave")
    private val ENV = mapOf("pmatrix" to ("(" to ")"), "bmatrix" to ("[" to "]"), "Bmatrix" to ("{" to "}"), "vmatrix" to ("|" to "|"), "Vmatrix" to ("‖" to "‖"), "matrix" to ("" to ""),
        "cases" to ("{" to ""), "array" to ("" to ""), "aligned" to ("" to ""), "align" to ("" to ""), "align*" to ("" to ""), "split" to ("" to ""), "gathered" to ("" to ""), "eqnarray" to ("" to ""), "smallmatrix" to ("" to ""))
    private val BB = mapOf('N' to "ℕ", 'Z' to "ℤ", 'Q' to "ℚ", 'R' to "ℝ", 'C' to "ℂ", 'P' to "ℙ", 'H' to "ℍ", 'E' to "𝔼")

    private class P(val s: String) { var i = 0; fun more() = i < s.length; fun peek() = s[i]; fun starts(t: String) = s.startsWith(t, i) }

    fun parse(latex: String): MNode {
        return try { val p = P(latex.trim().take(3000)); val r = row(p, 0, false); if (r.items.size == 1) r.items[0] else r } catch (e: Throwable) { MSym(latex.take(200), 3) }
    }

    private fun skipWs(p: P) { while (p.more() && (p.peek() == ' ' || p.peek() == '\n' || p.peek() == '\t')) p.i++ }

    /** Reads atoms until the end, a closing brace (when [group]), or \right / \end / & / \\ (left for the caller). */
    private fun row(p: P, depth: Int, group: Boolean): MRow {
        val items = ArrayList<MNode>()
        if (depth > 30) { p.i = p.s.length; return MRow(items) }
        while (p.more()) {
            skipWs(p)
            if (!p.more()) break
            val c = p.peek()
            if (c == '}') { if (group) { p.i++; break } else { p.i++; continue } }
            if (c == '&') break
            if (p.starts("\\\\")) break
            if (p.starts("\\right") || p.starts("\\end")) break
            val atom = atom(p, depth) ?: continue
            items.add(scripts(p, atom, depth))
        }
        return MRow(items)
    }

    /** Attaches ^ and _ (and primes) that follow an atom. */
    private fun scripts(p: P, base: MNode, depth: Int): MNode {
        var sup: MNode? = null; var sub: MNode? = null
        while (true) {
            skipWs(p)
            if (!p.more()) break
            val c = p.peek()
            if (c == '^') { p.i++; sup = arg(p, depth) }
            else if (c == '_') { p.i++; sub = arg(p, depth) }
            else if (c == '\'') { p.i++; sup = MSym("′", 0) }
            else break
        }
        if (sup == null && sub == null) return base
        if (base is MBig && base.lo == null && base.hi == null) return MBig(base.sym, base.upright, sub, sup)
        return MScript(base, sup, sub)
    }

    /** One argument: {group}, a \command, or one character. */
    private fun arg(p: P, depth: Int): MNode {
        skipWs(p)
        if (!p.more()) return MRow(emptyList())
        val c = p.peek()
        if (c == '{') { p.i++; return row(p, depth + 1, true).let { if (it.items.size == 1) it.items[0] else it } }
        if (c == '\\') return atom(p, depth + 1) ?: MRow(emptyList())
        p.i++
        return charAtom(c)
    }

    private fun charAtom(c: Char): MNode = when {
        c.isDigit() -> MSym(c.toString(), 1)
        c == ',' || c == ';' -> MSym(c.toString(), 5)
        c == '-' -> MSym("−", 2)
        c == '*' -> MSym("∗", 2)
        c in OPS -> MSym(c.toString(), 2)
        else -> MSym(c.toString(), 0)
    }

    private fun atom(p: P, depth: Int): MNode? {
        val c = p.peek()
        when {
            c == '{' -> { p.i++; return row(p, depth + 1, true) }
            c == '\\' -> return command(p, depth)
            c == '$' -> { p.i++; return null }
            c == '~' -> { p.i++; return MSpace(0.3f) }
            c.isDigit() -> { val st = p.i; while (p.more() && (p.peek().isDigit() || ((p.peek() == '.' || p.peek() == ',') && p.i + 1 < p.s.length && p.s[p.i + 1].isDigit()))) p.i++; return MSym(p.s.substring(st, p.i), 1) }
            c.isLetter() -> { p.i++; return MSym(c.toString(), 0) }
            else -> { p.i++; return charAtom(c) }
        }
    }

    private fun group(p: P, depth: Int): MNode { val a = arg(p, depth); return a }

    private fun rawGroup(p: P): String {
        skipWs(p)
        if (!p.more() || p.peek() != '{') { return if (p.more()) p.s[p.i++].toString() else "" }
        var d = 0; val st = p.i + 1
        while (p.more()) { val c = p.peek(); if (c == '{') d++ else if (c == '}') { d--; if (d == 0) { val r = p.s.substring(st, p.i); p.i++; return r } }; p.i++ }
        return p.s.substring(st)
    }

    private fun delim(p: P): String {
        skipWs(p)
        if (!p.more()) return ""
        val c = p.peek()
        if (c == '\\') {
            p.i++
            if (!p.more()) return ""
            if (!p.peek().isLetter()) { val d = p.peek(); p.i++; return when (d) { '{' -> "{"; '}' -> "}"; '|' -> "‖"; else -> d.toString() } }
            val st = p.i; while (p.more() && p.peek().isLetter()) p.i++
            return when (p.s.substring(st, p.i)) { "langle" -> "⟨"; "rangle" -> "⟩"; "lfloor" -> "⌊"; "rfloor" -> "⌋"; "lceil" -> "⌈"; "rceil" -> "⌉"; "lbrace" -> "{"; "rbrace" -> "}"; "vert" -> "|"; "Vert" -> "‖"; else -> "" }
        }
        p.i++
        return if (c == '.') "" else c.toString()
    }

    private fun environment(p: P, name: String, depth: Int): MNode {
        val rows = ArrayList<List<MNode>>(); var cells = ArrayList<MNode>()
        if (name == "array" && p.more() && p.peek() == '{') rawGroup(p)       // column spec
        while (p.more()) {
            val r = row(p, depth + 1, false)
            cells.add(if (r.items.size == 1) r.items[0] else r)
            if (p.starts("\\end")) { p.i += 4; rawGroup(p); break }
            if (p.more() && p.peek() == '&') { p.i++; continue }
            if (p.starts("\\\\")) { p.i += 2; rows.add(cells); cells = ArrayList(); if (p.more() && p.peek() == '[') { val e = p.s.indexOf(']', p.i); if (e > 0) p.i = e + 1 }; continue }
            if (p.starts("\\right")) break
            if (!p.more()) break
            p.i++
        }
        if (cells.isNotEmpty() && !(cells.size == 1 && cells[0].let { it is MRow && it.items.isEmpty() })) rows.add(cells)
        val (l, r) = ENV[name] ?: ("" to "")
        val align = when (name) { "cases" -> 'l'; "aligned", "align", "align*", "split", "eqnarray", "gathered" -> 'a'; else -> 'c' }
        val m = MMat(rows, align)
        return if (l.isEmpty() && r.isEmpty()) m else MDelim(l, r, m)
    }

    private fun command(p: P, depth: Int): MNode? {
        p.i++
        if (!p.more()) return null
        val c = p.peek()
        if (!c.isLetter()) {
            p.i++
            return when (c) {
                ',', ';', ':', ' ' -> MSpace(0.2f); '!' -> null
                '{', '}', '%', '$', '&', '#', '_' -> MSym(c.toString(), 0, 2)
                '|' -> MSym("‖", 0, 2)
                else -> MSym(c.toString(), 0)
            }
        }
        val st = p.i; while (p.more() && p.peek().isLetter()) p.i++
        val name = p.s.substring(st, p.i)
        when {
            name == "frac" || name == "dfrac" || name == "tfrac" || name == "cfrac" -> { val a = arg(p, depth); val b = arg(p, depth); return MFrac(a, b) }
            name == "binom" || name == "dbinom" -> { val a = arg(p, depth); val b = arg(p, depth); return MDelim("(", ")", MMat(listOf(listOf(a), listOf(b)), 'c')) }
            name == "sqrt" -> {
                var idx: MNode? = null
                skipWs(p)
                if (p.more() && p.peek() == '[') { val e = p.s.indexOf(']', p.i); if (e > 0) { idx = parse(p.s.substring(p.i + 1, e)); p.i = e + 1 } }
                return MSqrt(idx, arg(p, depth))
            }
            name == "left" -> {
                val l = delim(p); val body = row(p, depth + 1, false)
                var r = ""
                if (p.starts("\\right")) { p.i += 6; r = delim(p) }
                return MDelim(l, r, body)
            }
            name == "begin" -> { val env = rawGroup(p); return environment(p, env, depth) }
            name == "text" || name == "mbox" || name == "hbox" || name == "textrm" || name == "textit" || name == "textbf" -> return MSym(rawGroup(p), 3, if (name == "textbf") 1 else 2)
            name == "operatorname" || name == "mathop" -> return MSym(rawGroup(p), 4)
            name == "mathbb" -> { val t = rawGroup(p); return MSym(if (t.length == 1) (BB[t[0]] ?: t) else t, 0, 2) }
            name == "mathbf" || name == "boldsymbol" || name == "bm" || name == "bf" -> return styled(arg(p, depth), 1)
            name == "mathrm" || name == "rm" || name == "mathsf" || name == "mathtt" || name == "mathit" || name == "mathcal" || name == "mathscr" -> return styled(arg(p, depth), 2)
            name in ACC -> return MAcc(name, arg(p, depth))
            name == "cancel" || name == "displaystyle" || name == "textstyle" || name == "limits" || name == "nolimits" || name == "big" || name == "Big" || name == "bigg" || name == "Bigg" || name == "bigl" || name == "bigr" || name == "Bigl" || name == "Bigr" || name == "middle" || name == "label" || name == "nonumber" || name == "notag" || name == "hline" || name == "phantom" || name == "vphantom" || name == "hphantom" -> return null
            name == "quad" -> return MSpace(1f)
            name == "qquad" -> return MSpace(2f)
            name == "over" || name == "choose" -> return MSym("/", 2)
            name == "stackrel" || name == "overset" -> { val top = arg(p, depth); val base = arg(p, depth); return MScript(base, top, null) }
            name == "underset" -> { val bot = arg(p, depth); val base = arg(p, depth); return MScript(base, null, bot) }
            name == "dots" || name == "ldots" || name == "cdots" -> return MSym("…", 0, 2)
            BIG.containsKey(name) -> return MBig(BIG[name]!!, false, null, null)
            name == "lim" || name == "limsup" || name == "liminf" || name == "max" || name == "min" || name == "sup" || name == "inf" -> return MBig(if (name == "limsup") "lim sup" else if (name == "liminf") "lim inf" else name, true, null, null)
            name in FUNS -> return MSym(name, 4)
            MathText.SYM.containsKey(name) -> {
                val t = MathText.SYM[name]!!
                return MSym(t, if (t.isNotEmpty() && t[0] in OPS) 2 else 0, if (t.length > 1 && t.all { it.isLetter() }) 2 else 0)
            }
        }
        return MSym(name, 3, 2)
    }

    private fun styled(n: MNode, style: Int): MNode = when (n) {
        is MSym -> MSym(n.s, n.kind, style)
        is MRow -> MRow(n.items.map { styled(it, style) })
        else -> n
    }

    /** A readable dump of the tree, for tests. */
    fun dump(n: MNode?): String = when (n) {
        null -> "∅"
        is MSym -> "'${n.s}'${n.kind}"
        is MRow -> "[" + n.items.joinToString(" ") { dump(it) } + "]"
        is MFrac -> "frac(${dump(n.num)}, ${dump(n.den)})"
        is MSqrt -> "sqrt(${dump(n.idx)}; ${dump(n.body)})"
        is MScript -> "script(${dump(n.base)} ^${dump(n.sup)} _${dump(n.sub)})"
        is MBig -> "big(${n.sym} lo=${dump(n.lo)} hi=${dump(n.hi)})"
        is MDelim -> "delim(${n.l}${dump(n.body)}${n.r})"
        is MMat -> "mat" + n.align + n.rows.joinToString(";", "{", "}") { r -> r.joinToString(",") { dump(it) } }
        is MAcc -> "acc(${n.kind} ${dump(n.body)})"
        is MSpace -> "sp"
    }
}
