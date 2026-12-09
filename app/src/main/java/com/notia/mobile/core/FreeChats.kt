package com.notia.mobile.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * The AI assistant's conversations (the ones that are not about one book). Everything stays on this phone, in the app's private storage:
 * an index (title and date of each chat), one file of messages per chat (see [ChatStore], ids "free_<id>") and the pictures that were sent.
 */
object FreeChats {
    class Chat(val id: String, var title: String, var updated: Long, var preview: String = "", var pinned: Boolean = false)

    private const val MAX_CHATS = 200
    private val io = Executors.newSingleThreadExecutor()
    private var list: MutableList<Chat>? = null
    private fun index() = File(Store.dir, "chat/free_index.json")
    fun imgDir() = File(Store.dir, "chat/img").apply { mkdirs() }

    @Synchronized fun all(): List<Chat> {
        list?.let { return it.sortedWith(order) }
        val out = ArrayList<Chat>()
        try {
            val f = index()
            if (f.exists()) { val a = JSONArray(f.readText()); for (i in 0 until a.length()) a.getJSONObject(i).let { out.add(Chat(it.getString("id"), it.optString("title"), it.optLong("updated"), it.optString("preview"), it.optBoolean("pinned", false))) } }
        } catch (e: Exception) {}
        list = out
        return out.sortedWith(order)
    }

    /** Pinned chats first, then the most recent. */
    private val order = compareByDescending<Chat> { it.pinned }.thenByDescending { it.updated }

    private fun write() {
        val json = JSONArray().also { a -> (list ?: return).forEach { c -> a.put(JSONObject().put("id", c.id).put("title", c.title).put("updated", c.updated).put("preview", c.preview).put("pinned", c.pinned)) } }.toString()
        io.execute {
            try {
                val f = index(); f.parentFile?.mkdirs()
                val tmp = File(f.path + ".tmp"); tmp.writeText(json)
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            } catch (e: Exception) {}
        }
    }

    @Synchronized fun get(id: String): Chat? { all(); return list?.firstOrNull { it.id == id } }

    @Synchronized fun create(): Chat {
        all()
        val c = Chat(newId(), "", System.currentTimeMillis())
        list!!.add(c)
        if (list!!.size > MAX_CHATS) list!!.sortedBy { it.updated }.take(list!!.size - MAX_CHATS).forEach { remove(it.id) }
        return c
    }

    /** Remembers a chat once it has a first message; [title] only sets the name while the chat has none. */
    @Synchronized fun touch(id: String, title: String?, preview: String) {
        val c = get(id) ?: return
        if (c.title.isBlank() && !title.isNullOrBlank()) c.title = AiParse.title(title)
        c.updated = System.currentTimeMillis(); c.preview = AiParse.line(preview, 120)
        write()
    }

    @Synchronized fun rename(id: String, title: String) {
        val c = get(id) ?: return
        val t = title.trim().replace(Regex("\\s+"), " ").take(60)
        if (t.isNotEmpty()) { c.title = t; write() }
    }

    @Synchronized fun pin(id: String, on: Boolean) { val c = get(id) ?: return; c.pinned = on; write() }

    @Synchronized fun remove(id: String) {
        all()
        list?.removeAll { it.id == id }
        ChatStore.delete("free_$id")
        io.execute { try { imgDir().listFiles()?.filter { it.name.startsWith(id + "_") }?.forEach { it.delete() } } catch (e: Exception) {} }
        write()
    }

    /** Chats with no message at all are not worth keeping. */
    @Synchronized fun dropEmpty(id: String) { val c = get(id) ?: return; if (c.title.isBlank()) { list?.remove(c); write() } }
}
