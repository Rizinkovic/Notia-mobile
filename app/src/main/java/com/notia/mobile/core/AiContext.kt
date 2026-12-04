package com.notia.mobile.core

/**
 * Picks the few excerpts of a book that go to the AI with each request. Free AI accounts allow only a few thousand tokens a minute,
 * so instead of the whole book Notia sends about [BUDGET] characters: the passages that match the question, a spread of the whole
 * document for "summarize the book", or the section around the place the reader is at for "this chapter". Plain Kotlin, no Android.
 */
object AiContext {
    const val BUDGET = 11_000
    private val PAGE = Regex("\\n?\\[Page (\\d+)]\\n?")
    private val WORD = Regex("[\\p{L}\\p{N}]{3,}")
    private val STOP = setOf("the", "and", "for", "are", "but", "not", "you", "with", "this", "that", "from", "have", "was", "what", "which", "who", "how", "why", "does", "did",
        "about", "into", "than", "then", "they", "their", "there", "when", "where", "can", "could", "would", "should", "will", "tell", "explain", "give", "list", "please", "book", "document",
        "les", "des", "une", "est", "que", "qui", "dans", "pour", "pas", "sur", "avec", "par", "aux", "ses", "son", "sont", "quel", "quelle", "quels", "quelles", "comment", "pourquoi",
        "peux", "peut", "donne", "dis", "moi", "livre", "texte", "cette", "ces", "mais", "plus", "fait", "dit", "parle")

    class Chunk(val start: Int, val text: String, val page: Int)

    /** End of a piece starting at [from]: at a line end, else a sentence end, else a space, about [target] characters on. */
    private fun breakAt(text: String, from: Int, target: Int): Int {
        val hi = Math.min(text.length, from + target)
        if (hi >= text.length) return text.length
        val lo = from + target * 6 / 10
        var k = text.lastIndexOf('\n', hi); if (k >= lo) return k + 1
        k = text.lastIndexOf(". ", hi); if (k >= lo) return k + 2
        k = text.lastIndexOf(' ', hi); if (k >= lo) return k + 1
        return hi
    }

    fun chunks(text: String, size: Int = 1000): List<Chunk> {
        val marks = PAGE.findAll(text).map { it.range.first to it.groupValues[1].toInt() }.toList()
        val out = ArrayList<Chunk>()
        var i = 0
        while (i < text.length) {
            val end = breakAt(text, i, size)
            val t = PAGE.replace(text.substring(i, end), " ").trim()
            if (t.isNotEmpty()) {
                var lo = 0; var hi = marks.size - 1; var p = 0     // the last page marker before this piece
                while (lo <= hi) { val m = (lo + hi) / 2; if (marks[m].first <= i) { p = marks[m].second; lo = m + 1 } else hi = m - 1 }
                out.add(Chunk(i, t, p))
            }
            i = Math.max(end, i + 1)
        }
        return out
    }

    fun terms(q: String): List<String> = WORD.findAll(q.lowercase()).map { it.value }.filter { it !in STOP }.distinct().toList()
    private fun stem(t: String) = if (t.length > 5) t.substring(0, t.length - 2) else t

    /** Chunk indexes that match the words of [query], best first (BM25). */
    private fun rank(cs: List<Chunk>, ts: List<String>): List<Int> {
        val stems = ts.map { stem(it) }
        val toks = cs.map { c -> WORD.findAll(c.text.lowercase()).map { it.value }.toList() }
        val avg = Math.max(1.0, toks.sumOf { it.size }.toDouble() / cs.size)
        val df = IntArray(stems.size) { k -> toks.count { t -> t.any { it.startsWith(stems[k]) } } }
        val scores = DoubleArray(cs.size)
        for (i in cs.indices) for (k in stems.indices) {
            val tf = toks[i].count { it.startsWith(stems[k]) }
            if (tf == 0) continue
            val idf = Math.log(1.0 + (cs.size - df[k] + 0.5) / (df[k] + 0.5))
            scores[i] += idf * (tf * 2.2) / (tf + 1.2 * (0.25 + 0.75 * toks[i].size / avg))
        }
        return cs.indices.filter { scores[it] > 0 }.sortedByDescending { scores[it] }
    }

    private fun label(c: Chunk, total: Int) = if (c.page > 0) "[Page ${c.page}]" else "[about ${Math.round(100.0 * c.start / Math.max(1, total))}% into the document]"

    private fun render(cs: List<Chunk>, idx: List<Int>, total: Int, per: Int = Int.MAX_VALUE): String =
        idx.joinToString("\n\n") { label(cs[it], total) + "\n" + cs[it].text.take(per) }

    private val ASKED_NUMBER = Regex("\\b(question|questions|exercise|exercises|exercice|exercices|problem|problems|probl[eè]me|problemes|part|partie|q)\\s*[.:#n°]*\\s*(\\d{1,3})\\b", RegexOption.IGNORE_CASE)
    private val ASKED_PAGE = Regex("\\b(?:page|p\\.?)\\s*(\\d{1,4})\\b", RegexOption.IGNORE_CASE)

    /**
     * "Answer question 3", "exercice 2", "what is on page 12": goes straight to that place in the document instead of guessing by keywords.
     * Returns null when the request names no such place or the place is not found.
     */
    fun locate(text: String, query: String, budget: Int = BUDGET): String? {
        ASKED_PAGE.find(query)?.let { m ->
            val n = m.groupValues[1]
            val at = Regex("\\[Page $n]").find(text)
            if (at != null) {
                val end = breakAt(text, at.range.first, Math.min(budget, 6000))
                return "The page the user asked about, and what follows it:\n\n" + text.substring(at.range.first, end).trim()
            }
        }
        val asked = ASKED_NUMBER.find(query) ?: return null
        val n = asked.groupValues[2]
        // the line that starts that question: "3.", "3)", "Q3", "Question 3", "Exercice 3 :" ...
        val rx = Regex("(?im)^[ \\t]*(?:(?:question|exercise|exercice|problem|probl[eè]me|part|partie|q)[ \\t]*[.:#n°]*[ \\t]*)?$n(?!\\d)[ \\t]*[.):\\-–]?[ \\t]*(?=\\S)")
        val hit = rx.find(text) ?: return null
        val head = text.substring(0, Math.min(text.length, 900)).trim()      // the instructions at the top of a paper
        val from = hit.range.first
        val end = breakAt(text, from, Math.min(budget - head.length, 5000).coerceAtLeast(1500))
        return "Start of the document:\n" + head + "\n\nThe question the user asked about, and what follows it:\n\n" + text.substring(from, end).trim()
    }

    /** The passages that answer [query] (the question and, for a short follow-up, the one before it). */
    fun pick(text: String, query: String, pct: Double, budget: Int = BUDGET): String {
        if (text.length <= budget) return text
        locate(text, query, budget)?.let { return it }
        val cs = chunks(text); if (cs.isEmpty()) return ""
        val ts = terms(query)
        val ranked = if (ts.isEmpty()) emptyList() else rank(cs, ts)
        if (ranked.isEmpty()) return here(text, pct, budget)
        val chosen = LinkedHashSet<Int>(); var used = 0
        fun add(i: Int) { if (i !in cs.indices || i in chosen) return; val l = cs[i].text.length + 40; if (used + l <= budget) { chosen.add(i); used += l } }
        for ((k, i) in ranked.withIndex()) { add(i); if (k < 3) add(i + 1); if (chosen.size >= 14 || used > budget * 0.95) break }
        return render(cs, chosen.sorted(), text.length)
    }

    private fun isHeading(line: String): Boolean {
        val t = line.trim()
        if (t.length !in 3..80 || t.startsWith("[Page") || t.endsWith(".") || t.endsWith(",") || t.endsWith(";")) return false
        val words = t.split(Regex("\\s+")); if (words.size > 10) return false
        if (Regex("^(chapter|chapitre|part|partie|section|appendix|annexe|introduction|conclusion|preface|préface|foreword|summary|résumé|book|livre)\\b", RegexOption.IGNORE_CASE).containsMatchIn(t)) return true
        if (Regex("^\\d+(\\.\\d+)*[.)]?\\s+\\p{Lu}").containsMatchIn(t)) return true
        val letters = t.filter { it.isLetter() }
        if (letters.length >= 4 && letters.all { it.isUpperCase() }) return true
        return words.size in 2..8 && words.all { w -> w.length < 4 || w[0].isUpperCase() }
    }

    /** Heading-like lines and where they start. */
    fun headings(text: String): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>(); var i = 0
        while (i < text.length) {
            var e = text.indexOf('\n', i); if (e < 0) e = text.length
            val line = text.substring(i, e)
            if (isHeading(line)) out.add(i to line.trim())
            i = e + 1
        }
        return out
    }

    /** A spread over the whole document: its headings plus short passages at even distances. */
    fun sampleBook(text: String, budget: Int = BUDGET): String {
        if (text.length <= budget) return text
        val cs = chunks(text); if (cs.isEmpty()) return ""
        val hs = headings(text); val step = Math.max(1, hs.size / 30)
        val head = StringBuilder()
        for ((k, h) in hs.withIndex()) if (k % step == 0 && head.length < 1800) head.append("- ").append(h.second).append('\n')
        val n = Math.min(12, cs.size)
        val idx = (0 until n).map { Math.round(it * (cs.size - 1).toDouble() / Math.max(1, n - 1)).toInt() }.distinct()
        val per = Math.max(300, (budget - head.length) / idx.size - 40)
        return (if (head.isNotEmpty()) "Detected headings:\n$head\n" else "") + "Passages from across the document, in order:\n\n" + render(cs, idx, text.length, per)
    }

    /** The part of the document around where the reader is (from the heading above that spot when there is one). */
    fun here(text: String, pct: Double, budget: Int = BUDGET): String {
        if (text.length <= budget) return text
        val at = (text.length * pct.coerceIn(0.0, 1.0)).toInt().coerceIn(0, text.length - 1)
        val h = headings(text).lastOrNull { it.first <= at && at - it.first < 30_000 }
        var start = h?.first ?: Math.max(0, at - budget / 4)
        if (at - start > budget * 7 / 10) start = at - budget * 3 / 10
        start = Math.max(0, start)
        start = text.lastIndexOf('\n', start).let { if (it < 0) 0 else it + 1 }
        val end = breakAt(text, start, budget)
        return "Section around where the reader is" + (h?.let { " (heading: ${it.second})" } ?: "") + ":\n\n" + text.substring(start, end).trim()
    }
}
