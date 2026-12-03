package com.notia.mobile.sys

import android.content.Context
import com.notia.mobile.books.openTextBook
import com.notia.mobile.core.Book
import com.notia.mobile.core.Store
import com.notia.mobile.doc.HtmlModel
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

/** The plain text of a library book, for the Gemini assistant. Scanned (picture-only) PDF pages are read with OCR and remembered. */
object BookText {
    /** Pages OCR reads per document (a scan holds up to 100 pages). */
    private const val OCR_PAGES = 100
    /** Text sent to Gemini at most (about 110k tokens). Longer books keep the beginning and the part around the reader. */
    const val MAX_CHARS = 450_000
    const val HERE = "[[READER IS HERE]]"
    private const val OCR_MARK = "\u0001"


    class Result(val text: String, val ocr: Boolean)

    private fun cache(b: Book) = File(Store.dir, "txt/${b.id}.txt")

    private fun htmlToText(html: String): String {
        var s = Regex("</(p|div|h[1-6]|li|tr|blockquote|section|pre)>|<br\\s*/?>", RegexOption.IGNORE_CASE).replace(html, "\n")
        s = Regex("<(script|style)[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE).replace(s, " ")
        s = Regex("<[^>]*>").replace(s, " ")
        s = HtmlModel.dec(s)
        return s.replace(Regex("[ \\t\\u00A0]+"), " ").replace(Regex(" ?\\n ?"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    /** Blocking (worker thread). [progress] reports (page, pages) while scanned pages are being read. Throws Ocr.Unavailable when OCR is needed but not ready. */
    fun load(ctx: Context, b: Book, progress: (Int, Int) -> Unit): Result {
        val f = Store.bookFile(b)
        val c = cache(b)
        val stamp = "#" + f.length() + "\n"
        try { if (c.exists()) { val t = c.readText(); if (t.startsWith(stamp)) return Result(t.removePrefix(stamp).removePrefix(OCR_MARK), t.startsWith(stamp + OCR_MARK)) } } catch (e: Exception) {}
        if (b.kind != "pdf") {
            val tb = openTextBook(b.kind, f)
            try {
                val text = htmlToText(tb.contentHtml())
                try { c.parentFile?.mkdirs(); c.writeText(stamp + text) } catch (e: Exception) {}
                return Result(text, false)
            } finally { tb.close() }
        }

        PDFBoxResourceLoader.init(ctx.applicationContext)
        val sb = StringBuilder(); var ocr = false
        PDDocument.load(f).use { d ->
            val n = d.numberOfPages
            val st = PDFTextStripper(); st.setSortByPosition(true)
            var ocrLeft = OCR_PAGES
            for (i in 0 until n) {
                progress(i + 1, n)
                st.setStartPage(i + 1); st.setEndPage(i + 1)
                var t = try { st.getText(d).trim() } catch (e: Throwable) { "" }
                if (t.length < 15 && ocrLeft > 0) {          // a picture-only page: read it with OCR
                    ocrLeft--; ocr = true
                    t = Ocr.pageText(f, i)
                }
                if (t.isNotBlank()) sb.append("\n[Page ").append(i + 1).append("]\n").append(t).append('\n')
                if (!ocr && sb.length > MAX_CHARS * 2) break
            }
        }
        val text = sb.toString().trim()
        try { c.parentFile?.mkdirs(); c.writeText(stamp + (if (ocr) OCR_MARK else "") + text) } catch (e: Exception) {}
        return Result(text, ocr)
    }

    fun delete(b: Book) { try { cache(b).delete() } catch (e: Exception) {} }

    /** Fits the book into [MAX_CHARS] and marks where the reader is, so "this chapter" can be found. */
    fun forModel(text: String, pct: Double): String {
        val at = (text.length * pct.coerceIn(0.0, 1.0)).toInt()
        fun mark(t: String, k: Int) = t.substring(0, k) + "\n" + HERE + "\n" + t.substring(k)
        if (text.length <= MAX_CHARS) return mark(text, at)
        // too long: keep the beginning (title, contents) and a large window around the reader
        val head = MAX_CHARS / 4; val win = MAX_CHARS - head
        val from = Math.max(head, Math.min(text.length - win, at - win / 2))
        val a = text.substring(0, head); val w = text.substring(from, from + win)
        val first = if (at < head) mark(a, at) else a
        val second = if (at >= from && at <= from + win) mark(w, at - from) else w
        return first + "\n[… part of the book left out …]\n" + second
    }
}
