package com.notia.mobile.sys

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.content.Context
import com.google.mlkit.vision.text.Text
import com.notia.mobile.core.Store
import com.notia.mobile.net.Groq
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

    // ---------------------------------------------------------------- handwriting and difficult pages
    /**
     * A copy made easier to read: grayscale, contrast stretched between the darkest and lightest 2% of the page (pencil on grey paper,
     * a dim photo), and scaled so the pen strokes are thick enough for the recogniser (about 2200 px on the long side).
     */
    fun enhance(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val hist = IntArray(256); var n = 0
        val step = Math.max(1, Math.max(w, h) / 400)
        var y = 0
        while (y < h) { var x = 0; while (x < w) { val p = src.getPixel(x, y); hist[((Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000)]++; n++; x += step }; y += step }
        var lo = 0; var hi = 255; var acc = 0
        while (lo < 254 && acc + hist[lo] < n * 0.02) { acc += hist[lo]; lo++ }
        acc = 0; while (hi > lo + 1 && acc + hist[hi] < n * 0.02) { acc += hist[hi]; hi-- }
        val k = Math.max(1f, Math.min(2.5f, 2200f / Math.max(w, h))).let { if (Math.max(w, h) > 3000) 3000f / Math.max(w, h) else it }
        val out = Bitmap.createBitmap(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)), Bitmap.Config.ARGB_8888)
        val s = if (hi - lo < 30) 1f else 255f / (hi - lo); val t = if (hi - lo < 30) 0f else -lo * s
        val cm = ColorMatrix(floatArrayOf(0.299f * s, 0.587f * s, 0.114f * s, 0f, t, 0.299f * s, 0.587f * s, 0.114f * s, 0f, t, 0.299f * s, 0.587f * s, 0.114f * s, 0f, t, 0f, 0f, 0f, 1f, 0f))
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) }
        Canvas(out).apply { scale(k, k); drawBitmap(src, 0f, 0f, paint) }
        return out
    }

    /**
     * How much a line looks like real writing (0..1): share of letters, digits and spaces, and of words that contain a vowel or a digit.
     * Misread handwriting turns into symbols and consonant soup, so this ranks two readings of the same page without needing the engine's own scores.
     */
    private fun quality(t: String): Float {
        if (t.isBlank()) return 0f
        var ok = 0; for (ch in t) if (ch.isLetterOrDigit() || ch == ' ' || ch in ".,;:!?'’-()") ok++
        val words = t.split(' ').filter { it.isNotBlank() }
        val real = words.count { w -> w.length < 2 && w.any { it.isLetterOrDigit() } || w.any { it.isDigit() || it.lowercaseChar() in "aeiouyàâéèêëîïôöùûüœ" } }
        return 0.5f * ok / t.length + 0.5f * (if (words.isEmpty()) 0f else real.toFloat() / words.size)
    }

    /** Quality-weighted size of a recognition: more text that looks like real writing wins. */
    private class Reading(val text: String, val avg: Float, val weight: Float)

    private fun reading(t: Text): Reading {
        var sum = 0f; var len = 0
        val sb = StringBuilder(); var last = -1
        for ((bi, b) in t.textBlocks.withIndex()) for (l in b.lines) {
            if (l.text.isBlank()) continue
            if (sb.isNotEmpty()) sb.append(if (bi != last) "\n\n" else "\n"); sb.append(l.text); last = bi
            val c = quality(l.text)
            sum += c * l.text.length; len += l.text.length
        }
        return Reading(sb.toString(), if (len == 0) 0f else sum / len, sum)
    }

    /**
     * The best reading of a page, handwriting included: the original and the enhanced copy are both read and the more confident one is kept.
     * When [Store.ocrAi] is on, a key is set and the result is still doubtful, the picture is also transcribed by the vision model and that text is used
     * if it is at least as complete. Blocking: call from a worker thread.
     */
    fun best(ctx: Context, bmp: Bitmap): String {
        var a = reading(recognise(bmp))
        val enh = try { enhance(bmp) } catch (e: Throwable) { null }
        if (enh != null) try {
            val b = reading(recognise(enh))
            if (b.weight > a.weight * 1.03f) a = b
        } catch (e: Unavailable) {} finally { enh.recycle() }
        if (Store.ocrAi && Groq.hasKey(ctx) && (a.avg < 0.85f || a.text.length < 25)) {
            val ai = try { transcribe(ctx, bmp) } catch (e: Throwable) { null }
            if (!ai.isNullOrBlank() && (a.text.length < 25 || ai.length >= a.text.length * 0.6f)) return ai.trim()
        }
        return a.text.trim()
    }

    private const val HAND_PROMPT = "You are an expert at reading handwriting and difficult scans. Transcribe ALL the text of the picture exactly as written, in reading order, in its own language (French or English). Keep line breaks, lists and headings. Write formulas in plain text or LaTeX between dollar signs. Do not translate, correct, summarise or comment. If a word is unreadable write [?]. Output only the transcription."

    private fun transcribe(ctx: Context, bmp: Bitmap): String? {
        val k = Math.min(1f, 1500f / Math.max(bmp.width, bmp.height))
        val s = if (k < 1f) Bitmap.createScaledBitmap(bmp, Math.max(1, (bmp.width * k).toInt()), Math.max(1, (bmp.height * k).toInt()), true) else bmp
        val o = java.io.ByteArrayOutputStream(); s.compress(Bitmap.CompressFormat.JPEG, 85, o)
        if (s !== bmp) s.recycle()
        val uri = "data:image/jpeg;base64," + android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.NO_WRAP)
        return Groq.stream(ctx, listOf("system" to HAND_PROMPT, "user" to "Transcribe this picture."), 2000, { false }, { }, { }, image = uri)
    }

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
