package com.notia.mobile.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** One message of an AI chat. [summary] marks an answer to a summary request. [src] is the web sources of an answer (JSON, see WebSearch.toJson). */
class Msg(val mine: Boolean, val text: String, val summary: Boolean = false, val img: String = "", val ctx: String = "", val src: String = "")

/** AI chat history, kept on this phone only: one chat per book, in chat/<book id>.json. */
object ChatStore {
    private const val KEEP = 200
    private val io = Executors.newSingleThreadExecutor()
    private fun file(id: String) = File(Store.dir, "chat/$id.json")

    fun load(id: String): MutableList<Msg> {
        val out = ArrayList<Msg>()
        try {
            val f = file(id); if (!f.exists()) return out
            val a = JSONArray(f.readText())
            for (i in 0 until a.length()) a.getJSONObject(i).let { out.add(Msg(it.optBoolean("u"), it.optString("t"), it.optBoolean("s"), it.optString("i"), it.optString("c"), it.optString("w"))) }
        } catch (e: Exception) {}
        return out
    }

    fun save(id: String, msgs: List<Msg>) {
        val json = JSONArray().also { a -> msgs.takeLast(KEEP).forEach { a.put(JSONObject().put("u", it.mine).put("t", it.text).put("s", it.summary).put("i", it.img).put("c", it.ctx).put("w", it.src)) } }.toString()
        io.execute {
            try {
                val f = file(id); f.parentFile?.mkdirs()
                val tmp = File(f.path + ".tmp"); tmp.writeText(json)
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            } catch (e: Exception) {}
        }
    }

    fun delete(id: String) { io.execute { try { file(id).delete() } catch (e: Exception) {} } }
}
