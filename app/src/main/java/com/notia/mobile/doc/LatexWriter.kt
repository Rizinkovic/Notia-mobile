package com.notia.mobile.doc

import com.notia.mobile.core.fmtNum
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Turns the note block model into a clean, readable LaTeX project: the kind of file you would type in Overleaf.
 * Headings become \section*, lists become itemize/enumerate, tables become tabularx, pictures go to images/.
 * No Android classes here, so the output is tested with a real pdflatex.
 *
 * A phone cannot run TeX, so the app hands out the .tex (or a .zip for Overleaf) and the PDF is one click away there.
 */
class LatexProject(val tex: String, val images: List<Pair<String, ByteArray>>, val engine: String) {
    /** Everything Overleaf needs, in one zip: main.tex, images/ and a short README. */
    fun zip(): ByteArray {
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            fun put(name: String, data: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() }
            put("main.tex", tex.toByteArray(Charsets.UTF_8))
            for ((n, b) in images) put("images/$n", b)
            put("README.txt", ("Open this project in Overleaf (New project > Upload project) or compile main.tex with $engine.\n").toByteArray(Charsets.UTF_8))
        }
        return bo.toByteArray()
    }
}

object LatexWriter {
    private val BABEL = mapOf("fr" to "french", "en" to "english", "es" to "spanish", "de" to "ngerman", "it" to "italian", "pt" to "portuguese", "nl" to "dutch")

    /** Characters pdfLaTeX (utf8 + T1) cannot print: they need XeLaTeX and a Unicode font. */
    private fun needsXe(s: String): Boolean {
        for (c in s) {
            val u = c.code
            if (u in 0x0370..0x1FFF || (u in 0x2E80..0xFFEF && u !in 0xD800..0xDFFF)) return true
        }
        return false
    }

    private val SYM = mapOf(
        '\u00A0' to "~", '\u202F' to "\\,", '\u2009' to "\\,", '\u2002' to "\\ ", '\u2003' to "\\quad ",
        '\u2013' to "--", '\u2014' to "---", '\u2018' to "`", '\u2019' to "'", '\u201C' to "``", '\u201D' to "''", '\u201E' to ",,",
        '\u2026' to "\\ldots{}", '\u2022' to "\\textbullet{}", '\u00B7' to "\\textperiodcentered{}", '\u25E6' to "\\textopenbullet{}",
        '\u2192' to "$\\rightarrow$", '\u2190' to "$\\leftarrow$", '\u21D2' to "$\\Rightarrow$", '\u2194' to "$\\leftrightarrow$",
        '\u2264' to "$\\leq$", '\u2265' to "$\\geq$", '\u2260' to "$\\neq$", '\u2248' to "$\\approx$", '\u00D7' to "\\texttimes{}", '\u00F7' to "\\textdiv{}",
        '\u2212' to "$-$", '\u00B1' to "\\textpm{}", '\u221E' to "$\\infty$", '\u2211' to "$\\sum$", '\u221A' to "$\\surd$",
        '\u2610' to "$\\square$", '\u2611' to "$\\boxtimes$", '\u2612' to "$\\boxtimes$", '\u2713' to "$\\checkmark$", '\u2714' to "$\\checkmark$",
        '\u20AC' to "\\texteuro{}", '\u2122' to "\\texttrademark{}", '\u00A9' to "\\textcopyright{}", '\u00AE' to "\\textregistered{}",
        '\u00B0' to "\\textdegree{}", '\u00A7' to "\\S{}", '\u00B6' to "\\P{}", '\u2020' to "\\dag{}", '\u2021' to "\\ddag{}",
        '\u2605' to "$\\star$", '\u2606' to "$\\star$", '\u00AB' to "\\guillemotleft{}", '\u00BB' to "\\guillemotright{}",
        '\u200B' to "", '\u200C' to "", '\u200D' to "", '\uFEFF' to "", '\uFE0F' to "", '\u2060' to "", '\u00AD' to "\\-",
    )

    /** Escapes [s] for running text. In pdfLaTeX mode anything it cannot print is dropped rather than breaking the build. */
    fun esc(s: String, xe: Boolean = false): String {
        val sb = StringBuilder(s.length + 16)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' -> sb.append("\\textbackslash{}")
                c == '&' || c == '%' || c == '$' || c == '#' || c == '_' || c == '{' || c == '}' -> sb.append('\\').append(c)
                c == '~' -> sb.append("\\textasciitilde{}")
                c == '^' -> sb.append("\\textasciicircum{}")
                c == '<' -> sb.append("\\textless{}")
                c == '>' -> sb.append("\\textgreater{}")
                c == '|' -> sb.append("\\textbar{}")
                c == '\r' -> {}
                c == '\n' -> sb.append("\\newline ")
                c == '\t' -> sb.append("~~~~")
                SYM.containsKey(c) -> sb.append(SYM[c])
                c.code < 32 -> {}
                c.code in 0x20..0x7E -> sb.append(c)
                Character.isSurrogate(c) -> {}                  // emoji: no standard font has them
                xe -> sb.append(c)
                c.code in 0xA1..0x24F -> sb.append(c)       // Latin-1 and Latin Extended: inputenc + T1 can print these
                else -> {}                                     // emoji and symbols without a LaTeX name are dropped
            }
            i++
        }
        return sb.toString()
    }

    private fun urlEsc(u: String) = u.replace("\\", "\\\\").replace("%", "\\%").replace("#", "\\#").replace("{", "\\{").replace("}", "\\}").replace("&", "\\&")

    private class Ctx(val xe: Boolean, val imgs: MutableList<Pair<String, ByteArray>>)

    private fun runs(rs: List<Inline>, c: Ctx, inCell: Boolean = false): String {
        val sb = StringBuilder()
        for (r in rs) when (r) {
            is LineBreak -> sb.append("\\newline ")
            is ImageRun -> sb.append(image(r, c, inCell))
            is TextRun -> {
                if (r.text.isEmpty()) continue
                var t = esc(r.text, c.xe)
                if (r.fmt.code) t = t.replace("  ", "~~")
                if (r.fmt.b) t = "\\textbf{$t}"
                if (r.fmt.i) t = "\\textit{$t}"
                if (r.fmt.u) t = "\\uline{$t}"
                if (r.fmt.code) t = "\\texttt{$t}"
                val col = r.fmt.color?.let { HtmlModel.hex(it) }
                if (col != null && col != "000000") t = "\\textcolor[HTML]{$col}{$t}"
                val link = r.fmt.link
                if (link != null && link.startsWith("http")) t = "\\href{${urlEsc(link)}}{$t}"
                sb.append(t)
            }
        }
        return sb.toString()
    }

    private fun image(r: ImageRun, c: Ctx, inCell: Boolean): String {
        val e = r.ext.lowercase()
        val ext = if (e.startsWith("jp")) "jpg" else if (e == "png") "png" else return ""   // LaTeX reads only PNG and JPEG
        val name = "img${c.imgs.size + 1}.$ext"
        c.imgs.add(name to r.bytes)
        val w = if (r.pct > 0) "%.2f\\linewidth".format(java.util.Locale.US, r.pct / 100.0) else "\\linewidth"
        return "\\includegraphics[width=$w,height=${if (inCell) "0.3" else "0.5"}\\textheight,keepaspectratio]{images/$name}"
    }

    private fun heading(p: Para): Int {
        val ts = p.runs.filterIsInstance<TextRun>().filter { it.text.isNotBlank() }
        if (ts.isEmpty() || p.prefix != null || ts.size != p.runs.size) return 0
        val sz = ts.minOf { it.fmt.size }
        return if (ts.all { it.fmt.b } && sz >= 26) (if (sz >= 36) 1 else if (sz >= 30) 2 else 3) else 0
    }

    private fun isCode(p: Para) = p.prefix == null && p.runs.isNotEmpty() && p.runs.all { it is TextRun && it.fmt.code }
    private fun blank(p: Para) = p.runs.all { (it is TextRun && it.text.isBlank()) || it is LineBreak }

    private val NUM = Regex("^\\s*(\\d+)[.)]")
    private val BULLETS = setOf("•", "-", "◦", "▪", "*", "–")

    private fun kind(prefix: String): String = if (NUM.containsMatchIn(prefix)) "enumerate" else "itemize"

    private fun body(blocks: List<Block>, c: Ctx, out: StringBuilder, inCell: Boolean = false) {
        var i = 0
        var gap = false
        val open = ArrayList<String>()                           // list environments currently open, outermost first
        fun closeTo(n: Int) { while (open.size > n) out.append("\\end{${open.removeAt(open.size - 1)}}\n") }
        while (i < blocks.size) {
            val b = blocks[i]
            if (b is Para && b.prefix != null) {
                val depth = Math.max(1, Math.min(4, b.listDepth))
                val k = kind(b.prefix)
                closeTo(Math.min(open.size, depth))
                if (open.size == depth && open.last() != k) closeTo(depth - 1)
                while (open.size < depth) {
                    val kk = if (open.size == depth - 1) k else "itemize"
                    out.append("\\begin{$kk}\n"); open.add(kk)
                }
                val p = b.prefix.trim()
                val label = when {
                    k == "enumerate" -> NUM.find(b.prefix)?.groupValues?.get(1)?.let { n -> "[$n.]" } ?: ""
                    p in BULLETS -> ""
                    else -> "[${esc(p, c.xe)}]"
                }
                out.append("\\item$label ").append(runs(b.runs, c, inCell)).append('\n')
                i++; continue
            }
            closeTo(0)
            when (b) {
                is Para -> {
                    if (blank(b)) { gap = true; i++; continue }
                    if (gap && out.isNotEmpty() && !out.endsWith("\n\n")) out.append('\n')
                    gap = false
                    val h = heading(b)
                    when {
                        h > 0 && !inCell -> out.append(if (h == 1) "\\section*{" else if (h == 2) "\\subsection*{" else "\\subsubsection*{")
                            .append(runs(b.runs.map { r -> if (r is TextRun) TextRun(r.text, r.fmt.copy(b = false, size = 0)) else r }, c)).append("}\n\n")
                        b.quote -> {
                            out.append("\\begin{quote}\n")
                            while (i < blocks.size && blocks[i].let { it is Para && it.quote && it.prefix == null }) {
                                val q = blocks[i] as Para
                                if (!blank(q)) out.append(runs(q.runs, c, inCell)).append("\n\n")
                                i++
                            }
                            out.append("\\end{quote}\n\n"); continue
                        }
                        isCode(b) -> {
                            out.append("{\\ttfamily\\small\\raggedright\n")
                            while (i < blocks.size && blocks[i].let { it is Para && isCode(it) }) {
                                out.append(runs((blocks[i] as Para).runs.map { r -> if (r is TextRun) TextRun(r.text, r.fmt.copy(code = false)) else r }, c).replace("  ", "~~")).append("\\par\n")
                                i++
                            }
                            out.append("}\n\n"); continue
                        }
                        b.align == "center" -> out.append("\\begin{center}\n").append(runs(b.runs, c, inCell)).append("\n\\end{center}\n\n")
                        b.align == "right" -> out.append("\\begin{flushright}\n").append(runs(b.runs, c, inCell)).append("\n\\end{flushright}\n\n")
                        else -> out.append(runs(b.runs, c, inCell)).append("\n\n")
                    }
                }
                is Rule -> out.append("\\medskip\\hrule\\medskip\n\n")
                is TableBlock -> table(b, c, out)
                is ChartBlock -> {
                    out.append("\\begin{center}\n\\textbf{").append(esc(b.title.ifBlank { "Chart" }, c.xe)).append("}\\par\\smallskip\n")
                    out.append("\\begin{tabular}{lr}\n\\toprule\n")
                    for (p in b.pts) out.append(esc(p.label, c.xe)).append(" & ").append(esc(fmtNum(p.value), c.xe)).append(" \\\\\n")
                    out.append("\\bottomrule\n\\end{tabular}\n\\end{center}\n\n")
                }
            }
            i++
        }
        closeTo(0)
    }

    private fun table(t: TableBlock, c: Ctx, out: StringBuilder) {
        val cols = t.rows.maxOfOrNull { it.size } ?: 0
        if (cols == 0) return
        out.append("\\begin{center}\n\\small\n\\begin{tabularx}{\\linewidth}{|").append("X|".repeat(cols)).append("}\n\\hline\n")
        for (row in t.rows) {
            val cells = (0 until cols).map { k ->
                val sb = StringBuilder()
                row.getOrNull(k)?.let { body(it, c, sb, true) }
                sb.toString().trim().replace(Regex("\\n{2,}"), " \\\\newline ").replace("\n", " ")
            }
            out.append(cells.joinToString(" & ")).append(" \\\\\n\\hline\n")
        }
        out.append("\\end{tabularx}\n\\end{center}\n\n")
    }

    /** [lang] is the language of the note ("fr", "en", ...). */
    fun build(title: String, blocks: List<Block>, lang: String = "en"): LatexProject {
        val all = StringBuilder(title)
        fun scan(bs: List<Block>) {
            for (b in bs) when (b) {
                is Para -> b.runs.forEach { if (it is TextRun) all.append(it.text) }
                is TableBlock -> b.rows.forEach { r -> r.forEach { scan(it) } }
                is ChartBlock -> all.append(b.title)
                else -> {}
            }
        }
        scan(blocks)
        val xe = needsXe(all.toString())
        val cjk = all.any { it.code in 0x2E80..0x9FFF || it.code in 0xF900..0xFAFF || it.code in 0xFF00..0xFFEF }
        val c = Ctx(xe, ArrayList())
        val doc = StringBuilder()
        body(blocks, c, doc)
        val babel = BABEL[lang] ?: "english"
        val engine = if (xe) "XeLaTeX" else "pdfLaTeX"
        val sb = StringBuilder()
        sb.append("% !TEX program = ").append(if (xe) "xelatex" else "pdflatex").append('\n')
        sb.append("% Made with Notia. Open in Overleaf or compile with ").append(engine).append(".\n")
        sb.append("\\documentclass[11pt,a4paper]{article}\n")
        if (xe) {
            sb.append("\\usepackage{fontspec}\n\\setmainfont{FreeSerif}\n\\setsansfont{FreeSans}\n\\setmonofont{FreeMono}\n")
            if (cjk) sb.append("\\usepackage{xeCJK}\n\\setCJKmainfont{FandolSong-Regular}[Extension=.otf,BoldFont=FandolSong-Bold]\n")
            sb.append("\\usepackage{polyglossia}\n\\setmainlanguage{").append(if (babel == "ngerman") "german" else babel).append("}\n")
        } else {
            sb.append("\\usepackage[utf8]{inputenc}\n\\usepackage[T1]{fontenc}\n\\usepackage{lmodern}\n")
            sb.append("\\usepackage[").append(babel).append("]{babel}\n")
        }
        sb.append("\\usepackage[a4paper,margin=2.5cm]{geometry}\n")
        sb.append("\\usepackage{microtype}\n\\usepackage{graphicx}\n\\usepackage[dvipsnames,table]{xcolor}\n")
        sb.append("\\usepackage{amssymb}\n\\usepackage{textcomp}\n\\usepackage{booktabs}\n\\usepackage{tabularx}\n\\usepackage[normalem]{ulem}\n")
        sb.append("\\usepackage{enumitem}\n\\setlist{itemsep=2pt,topsep=4pt}\n")
        sb.append("\\usepackage[hidelinks]{hyperref}\n")
        sb.append("\\setlength{\\parindent}{0pt}\n\\setlength{\\parskip}{0.7em}\n")
        sb.append("\\title{").append(esc(title.ifBlank { "Untitled" }, xe)).append("}\n\\date{}\n\\author{}\n")
        sb.append("\\begin{document}\n\\maketitle\n\n")
        sb.append(doc.toString().trim()).append("\n\n\\end{document}\n")
        return LatexProject(sb.toString(), c.imgs, engine)
    }
}
