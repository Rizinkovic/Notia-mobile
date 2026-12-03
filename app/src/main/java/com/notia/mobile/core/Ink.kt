package com.notia.mobile.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** One pen stroke on a PDF page. [pts] holds x,y pairs as fractions (0..1) of the page; [w] is the line width as a fraction of the page width. */
class Stroke(val color: Int, val w: Float, val hl: Boolean, var pts: FloatArray)

/** Pen settings shared by every reader and by the note editor. */
object Pen {
    val COLORS = intArrayOf(0xFF1B1830.toInt(), 0xFF1E5BD6.toInt(), 0xFFE5484D.toInt(), 0xFF2E9E5B.toInt(), 0xFFF2C21B.toInt())
    private val SIZES = floatArrayOf(2.2f, 4f, 7f)   // dp
    var colorIdx = 1
    var sizeIdx = 1
    var eraser = false
    /** The last colour is the highlighter: a wide, see-through stroke. */
    val highlighter get() = colorIdx == COLORS.size - 1 && !eraser
    val color get() = COLORS[colorIdx]
    val width get() = SIZES[sizeIdx] * (if (highlighter) 4f else 1f)
    fun nextSize() { sizeIdx = (sizeIdx + 1) % SIZES.size }
    fun css(c: Int = color) = String.format("#%06X", c and 0xFFFFFF)
}

/** Pen ink of one book, saved next to the library in ink/<book id>.json (kept apart so the library file stays small). */
object InkStore {
    private val io = Executors.newSingleThreadExecutor()
    private fun file(id: String) = File(Store.dir, "ink/$id.json")

    private fun read(id: String): String? = try { file(id).takeIf { it.exists() }?.readText() } catch (e: Exception) { null }

    private fun write(id: String, text: String) = io.execute {
        try {
            val f = file(id); f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp"); tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (e: Exception) {}
    }

    fun delete(id: String) { try { file(id).delete() } catch (e: Exception) {} }

    /** PDF ink: page index -> strokes. */
    fun loadPdf(id: String): MutableMap<Int, MutableList<Stroke>> {
        val out = HashMap<Int, MutableList<Stroke>>()
        try {
            val o = JSONObject(read(id) ?: return out)
            for (k in o.keys()) {
                val a = o.getJSONArray(k); val list = ArrayList<Stroke>()
                for (i in 0 until a.length()) a.getJSONObject(i).let { s ->
                    val p = s.getString("d").split(',').mapNotNull { it.toFloatOrNull() }.toFloatArray()
                    if (p.size >= 2) list.add(Stroke(s.getInt("c"), s.getDouble("w").toFloat(), s.optBoolean("h"), p))
                }
                out[k.toInt()] = list
            }
        } catch (e: Exception) {}
        return out
    }

    fun savePdf(id: String, m: Map<Int, List<Stroke>>) {
        val o = JSONObject()
        for ((page, list) in m) if (list.isNotEmpty()) o.put(page.toString(), JSONArray().also { a -> list.forEach { s ->
            a.put(JSONObject().put("c", s.color).put("w", s.w.toDouble()).put("h", s.hl)
                .put("d", s.pts.joinToString(",") { String.format(java.util.Locale.US, "%.4f", it) })) } })
        write(id, o.toString())
    }

    /** Ebook ink is a JSON array produced and read by reader.html. */
    fun loadWeb(id: String): String = read(id) ?: "[]"
    fun saveWeb(id: String, json: String) = write(id, json)
}
