package com.notia.mobile.sys

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.notia.mobile.ui.PdfWord
import java.io.File

/**
 * Text recognition (OCR) through Google Play services' ML Kit: no account, no API key, nothing to sign in to.
 * The recognition model is downloaded by Google Play services over the internet the first time (Notia asks for it at install),
 * after that pages are read on the phone itself. Latin scripts: English, French and other Latin-alphabet languages.
 */
object Ocr {
    private val client by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** The recognition model is not on the phone yet (no internet so far) or Play services is missing. */
    class Unavailable(msg: String) : Exception(msg)

    private fun recognise(bmp: Bitmap) = try { Tasks.await(client.process(InputImage.fromBitmap(bmp, 0))) } catch (e: Exception) { throw Unavailable(e.message ?: "ocr") }

    /** Blocking: call from a worker thread. */
    fun text(bmp: Bitmap): String = recognise(bmp).text.trim()

    /** One recognised line of text and its box as fractions of the picture. [block] numbers the paragraph it belongs to. */
    class Line(val text: String, val l: Float, val t: Float, val r: Float, val b: Float, val block: Int)

    /** Lines in reading order with their boxes (Notia Lens). Blocking. */
    fun lines(bmp: Bitmap): List<Line> {
        val tx = recognise(bmp); val w = bmp.width.toFloat(); val h = bmp.height.toFloat()
        val out = ArrayList<Line>()
        for ((bi, b) in tx.textBlocks.withIndex()) for (l in b.lines) {
            val r = l.boundingBox ?: continue
            if (l.text.isBlank()) continue
            out.add(Line(l.text, (r.left / w).coerceIn(0f, 1f), (r.top / h).coerceIn(0f, 1f), (r.right / w).coerceIn(0f, 1f), (r.bottom / h).coerceIn(0f, 1f), bi))
        }
        return out
    }

    /** Lines joined back into text: a new line for each line of the picture, a blank line between paragraphs. */
    fun join(ls: List<Line>): String {
        val sb = StringBuilder(); var last = -1
        for (l in ls) { if (sb.isNotEmpty()) sb.append(if (l.block != last) "\n\n" else "\n"); sb.append(l.text); last = l.block }
        return sb.toString()
    }

    /** Words with their boxes as fractions of the picture, in reading order; the first word of every line is flagged. */
    fun words(bmp: Bitmap): List<PdfWord> {
        val t = recognise(bmp); val w = bmp.width.toFloat(); val h = bmp.height.toFloat()
        val out = ArrayList<PdfWord>()
        for (b in t.textBlocks) for (l in b.lines) {
            var first = true
            for (e in l.elements) {
                val r = e.boundingBox ?: continue
                out.add(PdfWord(e.text, (r.left / w).coerceIn(0f, 1f), (r.top / h).coerceIn(0f, 1f), (r.right / w).coerceIn(0f, 1f), (r.bottom / h).coerceIn(0f, 1f), first))
                first = false
            }
        }
        return out
    }

    /** Draws one PDF page on white, [longEdge] pixels on its long side. Uses its own renderer, so it is safe next to the reader. */
    fun renderPage(file: File, index: Int, longEdge: Int): Bitmap? = try {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            val r = PdfRenderer(pfd)
            try {
                if (index < 0 || index >= r.pageCount) null else {
                    val pg = r.openPage(index)
                    try {
                        val k = longEdge.toFloat() / Math.max(pg.width, pg.height)
                        val bmp = Bitmap.createBitmap(Math.max(1, Math.round(pg.width * k)), Math.max(1, Math.round(pg.height * k)), Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    } finally { pg.close() }
                }
            } finally { r.close() }
        }
    } catch (e: Throwable) { null }

    fun pageWords(file: File, index: Int): List<PdfWord> {
        val b = renderPage(file, index, 2000) ?: return emptyList()
        try { return words(b) } finally { b.recycle() }
    }

    fun pageText(file: File, index: Int): String {
        val b = renderPage(file, index, 2000) ?: return ""
        try { return text(b) } finally { b.recycle() }
    }
}
