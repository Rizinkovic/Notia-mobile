package com.notia.mobile.core

/** One piece of a document, in reading order. [kind]: h heading (level 1..3), p paragraph, l bullet, o numbered item (tag = number), q quote, c code (never translated). */
class DocBlock(val kind: Char, val level: Int, val text: String, val tag: String = "") {
    val translatable get() = kind != 'c' && text.any { it.isLetter() }
}

/**
 * Turns the formats Notia can open (HTML-based ebooks, Word, plain text, PDF text lines) into a list of [DocBlock]s that keeps headings,
 * paragraphs, lists and order, cuts text into pieces the translator handles well, and builds the translated result as note HTML.
 * Plain Kotlin, no Android: it is unit-tested on a PC.
 */
object DocText {
    // ---------------------------------------------------------------- small helpers
    private val ENT = Regex("&#(x[0-9a-fA-F]+|[0-9]+);")

    fun dec(s: String): String {
        if (s.indexOf('&') < 0) return s
        return ENT.replace(s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&rsquo;", "’").replace("&lsquo;", "‘").replace("&ldquo;", "“").replace("&rdquo;", "”").replace("&hellip;", "…").replace("&ndash;", "–").replace("&mdash;", "—")) { m ->
            val v = m.groupValues[1]
            val cp = try { if (v[0] == 'x' || v[0] == 'X') v.substring(1).toInt(16) else v.toInt() } catch (e: Exception) { 32 }
            if (cp in 1..0x10FFFF) String(Character.toChars(cp)) else " "
        }.replace("&amp;", "&")
    }

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun squash(s: String) = s.replace(Regex("[\\s\\u00A0]+"), " ").trim()
    private fun endsSentence(s: String) = s.trimEnd().let { it.isNotEmpty() && (it.last() in ".!?…:;»”\"”)" || it.endsWith(".\"")) }

    // ---------------------------------------------------------------- HTML (EPUB, MOBI, DOCX, HTML)
    private val TOKEN = Regex("<!--[\\s\\S]*?-->|<(/?)([a-zA-Z][a-zA-Z0-9]*)\\b([^>]*)>|([^<]+)")
    private val DROP = Regex("<(script|style|head|svg|math|noscript)\\b[\\s\\S]*?</\\1\\s*>", RegexOption.IGNORE_CASE)
    private val BLOCKY = setOf("p", "div", "section", "article", "tr", "table", "td", "th", "figure", "figcaption", "dt", "dd", "header", "footer", "nav", "aside", "caption", "body", "main", "center")

    /**
     * Removes what is never translated, without a regular expression over the whole text (those can overflow the stack on a book of
     * several MB): scripts, styles, heads, svg and every <img> (a picture can be megabytes of base64 inside the page).
     */
    private fun clean(html: String): CharSequence {
        val sb = StringBuilder(html.length)
        var i = 0; val n = html.length
        while (i < n) {
            val lt = html.indexOf('<', i)
            if (lt < 0) { sb.append(html, i, n); break }
            sb.append(html, i, lt)
            val gt = html.indexOf('>', lt)
            if (gt < 0) break
            val tag = html.substring(lt + 1, Math.min(gt, lt + 24)).trimStart('/').lowercase()
            val name = tag.takeWhile { it.isLetterOrDigit() }
            if (name == "img" || name == "image" || name == "source" || name == "br" && false) { i = gt + 1; continue }
            if (html[lt + 1] != '/' && (name == "script" || name == "style" || name == "head" || name == "svg" || name == "noscript" || name == "math")) {
                val close = html.indexOf("</$name", gt, ignoreCase = true)
                if (close < 0) { i = n; continue }
                val e = html.indexOf('>', close)
                i = if (e < 0) n else e + 1; sb.append(' '); continue
            }
            sb.append(html, lt, gt + 1); i = gt + 1
        }
        return sb
    }

    fun htmlBlocks(html: String): List<DocBlock> {
        val out = ArrayList<DocBlock>()
        val buf = StringBuilder()
        var heading = 0; var inLi = false; var quote = 0; var pre = false
        val lists = ArrayList<Boolean>()                 // open lists: true = numbered
        val counters = ArrayList<Int>()
        var tag = ""
        fun flush() {
            val t = if (pre) buf.toString().trim('\n') else squash(buf.toString())
            buf.setLength(0)
            if (t.isEmpty()) return
            val kind = when { pre -> 'c'; heading > 0 -> 'h'; inLi -> if (lists.lastOrNull() == true) 'o' else 'l'; quote > 0 -> 'q'; else -> 'p' }
            out.add(DocBlock(kind, if (kind == 'h') Math.min(3, heading) else 0, t, if (kind == 'o') tag else ""))
        }
        for (m in TOKEN.findAll(clean(html))) {
            val text = m.groups[4]?.value
            if (text != null) { buf.append(if (pre) dec(text) else dec(text).replace('\n', ' ')); continue }
            val name = m.groups[2]?.value?.lowercase() ?: continue
            val closing = m.groupValues[1] == "/"
            when {
                name.length == 2 && name[0] == 'h' && name[1] in '1'..'6' -> { flush(); heading = if (closing) 0 else name[1] - '0' }
                name == "li" -> { flush(); if (closing) inLi = false else { inLi = true; if (counters.isNotEmpty()) { counters[counters.size - 1] = counters.last() + 1; tag = counters.last().toString() } } }
                name == "ul" || name == "ol" -> { flush(); if (closing) { if (lists.isNotEmpty()) { lists.removeAt(lists.size - 1); counters.removeAt(counters.size - 1) } } else { lists.add(name == "ol"); counters.add(0) } }
                name == "blockquote" -> { flush(); if (closing) quote = Math.max(0, quote - 1) else quote++ }
                name == "pre" -> { flush(); pre = !closing }
                name == "br" -> buf.append(if (pre) "\n" else " ")
                name in BLOCKY -> flush()
            }
        }
        flush()
        return out
    }

    // ---------------------------------------------------------------- plain text
    private val BULLET = Regex("^\\s*([•▪◦●‣·*]|[-–—])\\s+")
    private val NUMBERED = Regex("^\\s*(\\d{1,3})[.)]\\s+(?=\\S)")
    private val HEADWORD = Regex("^(chapter|chapitre|part|partie|section|appendix|annexe|introduction|conclusion|préface|preface|prologue|épilogue|epilogue|summary|résumé|livre|book|titre|unit|unité|lesson|leçon)\\b", RegexOption.IGNORE_CASE)

    private fun looksLikeHeading(line: String): Boolean {
        val t = line.trim()
        if (t.length < 2 || t.length > 80 || t.endsWith(".") || t.endsWith(",") || t.endsWith(";")) return false
        if (HEADWORD.containsMatchIn(t)) return true
        if (Regex("^\\d+(\\.\\d+)*[.)]?\\s+\\p{Lu}").containsMatchIn(t) && t.split(' ').size <= 10 && !t.endsWith("?")) return true
        val letters = t.filter { it.isLetter() }
        return letters.length >= 4 && letters.all { it.isUpperCase() } && t.split(' ').size <= 10
    }

    /** Plain text: paragraphs are separated by blank lines, hard-wrapped lines are joined, bullets and numbers become list items. */
    fun textBlocks(raw: String): List<DocBlock> {
        val out = ArrayList<DocBlock>()
        val text = raw.replace("\r\n", "\n").replace('\r', '\n').replace("\u00A0", " ")
        var paras = text.split(Regex("\\n[ \\t]*\\n+")).map { it.trim('\n') }.filter { it.isNotBlank() }
        // no blank lines at all and lines that all end like sentences: every line is its own paragraph
        if (paras.size == 1 && paras[0].count { it == '\n' } > 3) {
            val ls = paras[0].split('\n').filter { it.isNotBlank() }
            if (ls.count { endsSentence(it) } >= ls.size * 0.6) paras = ls
        }
        for (p in paras) {
            val lines = p.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            if (lines.size == 1 && looksLikeHeading(lines[0])) { out.add(DocBlock('h', if (HEADWORD.containsMatchIn(lines[0]) && lines[0].length < 30) 1 else 2, lines[0])); continue }
            if (lines.all { BULLET.containsMatchIn(it) }) { lines.forEach { out.add(DocBlock('l', 0, it.replace(BULLET, ""))) }; continue }
            if (lines.all { NUMBERED.containsMatchIn(it) }) { lines.forEach { l -> val m = NUMBERED.find(l)!!; out.add(DocBlock('o', 0, l.substring(m.range.last + 1), m.groupValues[1])) }; continue }
            val t = unwrap(lines.joinToString("\n"))
            if (t.isNotBlank()) out.add(DocBlock('p', 0, squash(t)))
        }
        return out
    }

    /** Joins the hard-wrapped lines of one paragraph (and de-hyphenates "trans-\nlation"). Blank lines are kept as "\n". */
    fun unwrap(text: String): String {
        val lines = text.replace("\r", "").split('\n')
        val sb = StringBuilder()
        for ((i, l0) in lines.withIndex()) {
            val l = l0.trim()
            if (l.isEmpty()) { if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n'); continue }
            if (sb.isEmpty() || sb.endsWith("\n")) { sb.append(l); continue }
            val prev = sb.toString().trimEnd()
            when {
                prev.endsWith("-") && prev.length > 1 && prev[prev.length - 2].isLetter() && l[0].isLowerCase() -> { sb.setLength(prev.length - 1); sb.append(l) }
                BULLET.containsMatchIn(l) || NUMBERED.containsMatchIn(l) -> sb.append('\n').append(l)
                else -> sb.append(' ').append(l)
            }
            if (i < 0) break
        }
        return sb.toString().trim()
    }

    /**
     * True when [text] looks like a paragraph that was broken into lines by a PDF or a page width (several long lines, few sentence
     * ends). Text typed on purpose, one phrase per line, is NOT unwrapped: its line breaks mean something.
     */
    fun looksWrapped(text: String): Boolean {
        val lines = text.replace("\r", "").split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size < 3) return false
        val avg = lines.sumOf { it.length } / lines.size
        val ended = lines.count { it.last() in ".!?:;…»”\")" }
        return avg >= 45 && ended * 10 < lines.size * 4
    }

    // ---------------------------------------------------------------- cutting text for the translator
    /** Pieces of at most [max] characters, cut after sentences (then commas, then spaces); never loses a character. */
    fun chunks(text: String, max: Int = 700): List<String> {
        val t = text.trim()
        if (t.length <= max) return if (t.isEmpty()) emptyList() else listOf(t)
        val out = ArrayList<String>()
        var rest = t
        while (rest.length > max) {
            var cut = -1
            for (re in listOf(Regex("[.!?…]+[\"”»)]?\\s"), Regex("[;:]\\s"), Regex(",\\s"), Regex("\\s"))) {
                var last = -1
                for (m in re.findAll(rest.substring(0, Math.min(rest.length, max + 1)))) last = m.range.last + 1
                if (last >= max / 3) { cut = last; break }
            }
            if (cut <= 0) cut = max
            out.add(rest.substring(0, cut).trim()); rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out.add(rest)
        return out
    }

    // ---------------------------------------------------------------- which language is this?
    private val FR = setOf("le", "la", "les", "des", "une", "un", "est", "sont", "que", "qui", "dans", "pour", "pas", "sur", "avec", "au", "aux", "du", "et", "ce", "cette", "ces", "nous", "vous", "ils", "elle", "je", "il", "ne", "se", "son", "sa", "ses", "mais", "ou", "où", "plus", "par", "comme", "être", "avoir", "fait", "été", "très", "bien", "tout", "leur", "entre", "aussi", "donc", "dont", "chez")
    private val EN = setOf("the", "and", "of", "to", "in", "is", "are", "was", "were", "that", "this", "with", "for", "not", "you", "they", "he", "she", "it", "we", "have", "has", "had", "be", "been", "from", "by", "on", "at", "as", "or", "an", "which", "their", "there", "would", "will", "can", "but", "what", "when", "all", "his", "her", "its", "more", "also", "than", "into", "these", "those")

    /** "fr", "en" or null when unsure. A guess for French/English only; it is used to suggest the direction of a translation. */
    fun detect(text: String): String? {
        val words = Regex("[\\p{L}']+").findAll(text.lowercase().take(4000)).map { it.value }.toList()
        if (words.size < 3) return null
        var fr = 0.0; var en = 0.0
        for (w in words) { if (w in FR) fr += 1.0; if (w in EN) en += 1.0 }
        fr += text.count { it in "éèêëàâçùûôîï" } * 0.6
        return when { fr >= 3 && fr > en * 1.25 -> "fr"; en >= 3 && en > fr * 1.25 -> "en"; else -> null }
    }

    // ---------------------------------------------------------------- the translated result as note HTML
    /** [texts] holds the text to show for every block (translated, or the original for blocks that are not translated). */
    fun toHtml(blocks: List<DocBlock>, texts: List<String>): String {
        val sb = StringBuilder(); var list = ' '
        fun closeList() { if (list == 'l') sb.append("</ul>") else if (list == 'o') sb.append("</ol>"); list = ' ' }
        for ((i, b) in blocks.withIndex()) {
            val t = esc(texts.getOrElse(i) { b.text })
            if (b.kind != 'l' && b.kind != 'o') closeList()
            when (b.kind) {
                'h' -> sb.append(if (b.level <= 1) "<h1>" else "<h2>").append(t).append(if (b.level <= 1) "</h1>" else "</h2>")
                'l' -> { if (list != 'l') { closeList(); sb.append("<ul>"); list = 'l' }; sb.append("<li>").append(t).append("</li>") }
                'o' -> { if (list != 'o') { closeList(); sb.append("<ol>"); list = 'o' }; sb.append("<li>").append(t).append("</li>") }
                'q' -> sb.append("<blockquote>").append(t).append("</blockquote>")
                'c' -> sb.append("<pre>").append(t).append("</pre>")
                else -> sb.append("<div>").append(t).append("</div>")
            }
        }
        closeList()
        return sb.toString()
    }

    /**
     * A long document as several notes of a comfortable size (about [max] characters each), cut at chapter headings when one is near,
     * otherwise between paragraphs. One giant note is slow to open and to export on a phone, ten ordinary ones are not.
     * Returns the HTML of each part.
     */
    fun parts(blocks: List<DocBlock>, texts: List<String>, max: Int = 80_000): List<String> {
        val out = ArrayList<String>()
        var from = 0; var size = 0
        fun cut(to: Int) { if (to > from) { out.add(toHtml(blocks.subList(from, to), texts.subList(from, to))); from = to; size = 0 } }
        for (i in blocks.indices) {
            val len = texts.getOrElse(i) { blocks[i].text }.length + 12
            // a heading starts a new part once the current one is more than half full; a part never grows past the limit
            if (size > 0 && ((blocks[i].kind == 'h' && blocks[i].level <= 2 && size > max / 2) || size + len > max)) cut(i)
            size += len
        }
        cut(blocks.size)
        return out
    }

    // ---------------------------------------------------------------- PDF pages
    /** One line of text on a PDF page. [y] grows downward; [x] and [right] are the left and right edges. */
    class PLine(val text: String, val size: Float, val x: Float, val right: Float, val y: Float)

    private val PAGE_NUM = Regex("^(?:page\\s*)?[-–—]?\\s*\\d{1,4}\\s*[-–—]?(?:\\s*/\\s*\\d{1,4})?$", RegexOption.IGNORE_CASE)

    /** The most common font size of a page, weighted by the amount of text: the size of the body text. */
    fun bodySize(lines: List<PLine>): Float {
        val w = HashMap<Int, Int>()
        for (l in lines) { val k = Math.round(l.size * 2); w[k] = (w[k] ?: 0) + l.text.length }
        return (w.maxByOrNull { it.value }?.key ?: 20) / 2f
    }

    /** Rebuilds headings, paragraphs and lists from the lines of one PDF page. Page numbers are dropped. */
    fun pdfBlocks(lines: List<PLine>, body: Float): List<DocBlock> {
        val out = ArrayList<DocBlock>()
        if (lines.isEmpty()) return out
        val minX = lines.minOf { it.x }; val colW = Math.max(1f, lines.maxOf { it.right } - minX)
        val cur = StringBuilder(); var kind = 'p'; var level = 0; var tag = ""
        fun flush() { val t = squash(cur.toString()); if (t.isNotEmpty()) out.add(DocBlock(kind, level, t, tag)); cur.setLength(0); kind = 'p'; level = 0; tag = "" }
        fun add(t: String) {
            if (cur.isEmpty()) { cur.append(t); return }
            val prev = cur.toString().trimEnd()
            if (prev.endsWith("-") && prev.length > 1 && prev[prev.length - 2].isLetter() && t.isNotEmpty() && t[0].isLowerCase()) { cur.setLength(prev.length - 1); cur.append(t) } else cur.append(' ').append(t)
        }
        var prev: PLine? = null; var prevHeading = false
        for (ln in lines) {
            val t = squash(ln.text)
            if (t.isEmpty() || PAGE_NUM.matches(t)) continue
            val big = ln.size >= body * 1.18f && t.length <= 160
            val caps = t.length <= 80 && t.count { it.isLetter() } >= 4 && t.filter { it.isLetter() }.all { it.isUpperCase() } && ln.size >= body * 0.98f && t.split(' ').size <= 10
            val heading = big || caps
            val p = prev
            val gap = if (p != null) ln.y - p.y else 0f
            val h = Math.max(ln.size, p?.size ?: ln.size)
            val bigGap = p != null && gap > h * 1.75f
            val shortPrev = p != null && (p.right - minX) < colW * 0.70f && endsSentence(p.text)
            val indented = p != null && ln.x - p.x > ln.size * 0.9f && endsSentence(p.text)
            val bullet = BULLET.find(t); val numbered = NUMBERED.find(t)
            when {
                heading -> {
                    val same = prevHeading && p != null && Math.abs(ln.size - p.size) < body * 0.1f && !bigGap
                    if (!same) { flush(); kind = 'h'; level = if (ln.size >= body * 1.6f) 1 else if (ln.size >= body * 1.3f) 2 else 3 }
                    add(t)
                }
                bullet != null -> { flush(); kind = 'l'; add(t.substring(bullet.range.last + 1)) }
                numbered != null && (p == null || bigGap || endsSentence(p.text) || prevHeading || kind == 'l' || kind == 'o') -> { flush(); kind = 'o'; tag = numbered.groupValues[1]; add(t.substring(numbered.range.last + 1)) }
                else -> {
                    val breakHere = p == null || prevHeading || bigGap || shortPrev || indented
                    if (breakHere && cur.isNotEmpty()) flush()
                    add(t)
                }
            }
            prevHeading = heading; prev = ln
        }
        flush()
        return out
    }

    /** True when [next] is the continuation of the paragraph [prev] that was cut by a page break. */
    fun continues(prev: DocBlock?, next: DocBlock?): Boolean =
        prev != null && next != null && prev.kind == 'p' && next.kind == 'p' && !endsSentence(prev.text) && next.text.isNotEmpty() && next.text[0].isLowerCase()
}
