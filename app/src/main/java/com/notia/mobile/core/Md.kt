package com.notia.mobile.core

/** Small Markdown / plain-text to note HTML converter, for files received from Notia Desktop (md and txt exports). */
object Md {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun inline(s0: String): String {
        var s = esc(s0)
        s = Regex("`([^`]+)`").replace(s) { "<code>${it.groupValues[1]}</code>" }
        s = Regex("\\*\\*\\*(.+?)\\*\\*\\*").replace(s) { "<b><i>${it.groupValues[1]}</i></b>" }
        s = Regex("\\*\\*(.+?)\\*\\*|(?<!\\w)__(.+?)__(?!\\w)").replace(s) { "<b>${it.groupValues[1].ifEmpty { it.groupValues[2] }}</b>" }
        s = Regex("(?<![*\\w])\\*([^*\\s][^*]*?)\\*(?![*\\w])").replace(s) { "<i>${it.groupValues[1]}</i>" }
        s = Regex("~~(.+?)~~").replace(s) { "<s>${it.groupValues[1]}</s>" }
        s = Regex("\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)").replace(s) { "<a href=\"${it.groupValues[2]}\">${it.groupValues[1]}</a>" }
        return s.replace("**", "")   // a marker that found no partner must not show up as symbols
    }

    fun toHtml(md: String): String {
        val out = StringBuilder()
        val lists = ArrayList<Pair<Int, String>>()      // open lists: indent and tag (nested lists follow the indentation)
        var code = false; var table = false
        fun closeList() { while (lists.isNotEmpty()) { out.append("</li></${lists.last().second}>"); lists.removeAt(lists.size - 1) } }
        fun closeTable() { if (table) { out.append("</table>"); table = false } }
        fun item(indent: Int, tag: String, html: String) {
            while (lists.isNotEmpty() && lists.last().first > indent) { out.append("</li></${lists.last().second}>"); lists.removeAt(lists.size - 1) }
            if (lists.isNotEmpty() && lists.last().first == indent) {
                if (lists.last().second != tag) { out.append("</li></${lists.last().second}><$tag>"); lists[lists.size - 1] = indent to tag } else out.append("</li>")
            } else { out.append("<$tag>"); lists.add(indent to tag) }
            out.append("<li>").append(html)
        }
        for (raw in md.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val line = raw.trimEnd()
            if (line.trimStart().startsWith("```")) { closeList(); closeTable(); if (code) out.append("</pre>") else out.append("<pre>"); code = !code; continue }
            if (code) { out.append(esc(raw)).append('\n'); continue }
            val t = line.trim()
            val indent = (line.length - line.trimStart().length) / 2
            if (t.startsWith("|") && t.count { it == '|' } >= 2) {
                closeList()
                if (Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?$").matches(t)) continue
                val head = !table
                if (head) { out.append("<table>"); table = true }
                val tag = if (head) "th" else "td"
                out.append("<tr>").append(t.trim('|').split('|').joinToString("") { "<$tag>" + inline(it.trim()) + "</$tag>" }).append("</tr>")
                continue
            }
            closeTable()
            val h = Regex("^(#{1,6})\\s+(.*)$").find(t)
            val ul = Regex("^[-*+]\\s+(?:\\[[ xX]]\\s+)?(.*)$").find(t)
            val ol = Regex("^\\d+[.)]\\s+(.*)$").find(t)
            when {
                t.isEmpty() -> Unit   // blank lines between list items keep one list (numbering continues)
                h != null -> { closeList(); val n = if (h.groupValues[1].length <= 1) 1 else 2; out.append("<h$n>").append(inline(h.groupValues[2])).append("</h$n>") }
                Regex("^([-*_])(\\s*\\1){2,}$").matches(t) -> { closeList(); out.append("<hr>") }
                ul != null -> item(indent, "ul", inline(ul.groupValues[1]))
                ol != null -> item(indent, "ol", inline(ol.groupValues[1]))
                t.startsWith(">") -> { closeList(); out.append("<blockquote>").append(inline(t.removePrefix(">").trim())).append("</blockquote>") }
                else -> { closeList(); out.append("<div>").append(inline(t)).append("</div>") }
            }
        }
        closeList(); closeTable(); if (code) out.append("</pre>")
        return out.toString()
    }

    /** First "# heading" of a Markdown file, or null. */
    fun title(md: String): String? = Regex("^#\\s+(.+)$", RegexOption.MULTILINE).find(md)?.groupValues?.get(1)?.trim()
}
