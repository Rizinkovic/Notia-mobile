package com.notia.mobile.core

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

class Note(val id: String, var title: String, html: String, var cat: String?, val created: Long, var modified: Long) {
    var html: String = html
        set(v) { field = v; cache = null }
    private var cache: Derived? = null
    private class Derived(val text: String, val lower: String, val preview: String, val media: Boolean)
    private fun d(): Derived = cache ?: plain(html).let { Derived(it, it.lowercase(), it.take(140), hasMedia(html)) }.also { cache = it }
    val text: String get() = d().text
    val lower: String get() = d().lower
    val preview: String get() = d().preview
    val media: Boolean get() = d().media
}

class Cat(val id: String, var name: String, val color: String)
class Task(val id: String, var title: String, var due: Long?, var done: Boolean, var armed: Boolean = false)
/** A bookmark or highlight. [color] is an ARGB int (0 = default yellow); [rects] holds a PDF highlight as "l,t,r,b;..." fractions of the page. */
class Mark(val id: String, val pct: Double, val page: Int, val text: String?, val color: Int = 0, val rects: String? = null)
class Book(
    val id: String, var title: String, val kind: String, val file: String,
    var pct: Double = 0.0, var page: Int = 0, var total: Int = 0, var time: Long = 0, var last: Long = 0,
    val bm: MutableList<Mark> = ArrayList(), val hl: MutableList<Mark> = ArrayList(),
    /** Author from the file's metadata. null = not looked up yet, "" = the file has none. */
    var author: String? = null,
    /** Where the reader stopped: [page] (PDF page or ebook block, 1-based, 0 = unknown) and how far into it ([off], 0..1). Survives zoom and text-size changes. */
    var off: Double = 0.0,
)

val CAT_COLORS = listOf("#8B6CF6", "#F2B33D", "#3DA5E0", "#EF6B9A", "#3FBF7F")

/** All app data. Mutate on the main thread only; disk writes are debounced on a worker thread. */
object Store {
    lateinit var dir: File
    val notes = ArrayList<Note>()
    val cats = ArrayList<Cat>()
    val tasks = ArrayList<Task>()
    val books = ArrayList<Book>()
    var lang = "en"
    var dark = true
    var purged = 0
    /** Lifetime reading seconds. Kept apart from the books, so removing a book never lowers the total. */
    var readTotal = -1L
    // ---- user preferences (saved in state.json) ----
    var remInactive = true       // "come back" nudges after days away
    var remBooks = true          // evening "finish your book" reminder
    var textZoom = 1.0f          // ebook reader text size factor (pinch or +/- buttons), 1.0 = default
    var toolsAll = false         // editor toolbar: false = basics only, true = every tool
    var notifAsked = false       // the first-launch notification prompt was shown
    var aiModel = ""             // AI model the user picked (empty = automatic)
    var aiLen = 1                // answer length: 0 straight to the point, 1 balanced, 2 detailed (up to 2000 words)
    var exportToNotes = true     // "Export to Notes" button under AI answers (Settings can remove it)
    var ocrAi = false            // opt-in: let the AI vision model re-read doubtful pages and handwriting (the picture leaves the phone)
    var aiButton = true          // the "Ask AI" pill inside books (Settings can remove it)
    var aiTab = true             // the AI assistant tab (free questions, pictures, chat history)
    var speechLang = "auto"      // dictation language: auto (app language), en or fr
    var trSrc = "fr"             // last translation direction
    var trDst = "en"
    var trCtx = "auto"           // translation context: auto, none, or a field id (law, finance...)
    var webSearch = true         // Notia AI may look things up on the internet, only when a question needs it
    var trCtxOn = true           // translator: use the subject (context) at all; off = plain literal translation
    var trSmart = true           // use the AI (Groq key) for contextual translation when a key is saved
    var lastOpen = 0L            // when the app was last used (drives the "come back" nudges)
    @Volatile var loaded = false
    private val listeners = ArrayList<() -> Unit>()
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val dirty = LinkedHashSet<String>()
    private val deleted = LinkedHashSet<String>()
    private val flushRun = Runnable { flush() }

    fun listen(f: () -> Unit) { listeners.add(f) }
    fun unlisten(f: () -> Unit) { listeners.remove(f) }
    fun changed() { for (f in listeners.toList()) f() }

    @Synchronized fun ensureLoaded(ctx: Context) {
        if (loaded) return
        dir = ctx.applicationContext.filesDir
        File(dir, "notes").mkdirs(); File(dir, "covers").mkdirs()
        lang = if (Locale.getDefault().language == "fr") "fr" else "en"
        val fresh = !File(dir, "state.json").exists() && !File(dir, "library.json").exists() && !File(dir, "tasks.json").exists() &&
            File(dir, "notes").list().isNullOrEmpty()
        // A missing state.json alone is NOT a fresh install: treating it as one used to overwrite the library and tasks with empty files.
        if (!fresh) readAll() else {
            try { migrate(ctx) } catch (e: Exception) { /* nothing to migrate */ }
            if (cats.isEmpty()) { cats.add(Cat(newId(), if (lang == "fr") "Personnel" else "Personal", CAT_COLORS[0])); cats.add(Cat(newId(), if (lang == "fr") "Travail" else "Work", CAT_COLORS[2])) }
            dirty.addAll(listOf("state", "tasks", "lib")); notes.forEach { dirty.add("n:" + it.id) }
            flush()
        }
        loaded = true
    }

    private fun parse(f: File): Any? = try { if (f.exists() && f.length() > 1) org.json.JSONTokener(f.readText()).nextValue() else null } catch (e: Exception) { null }

    /** The file, or its last good copy (.bak) when it is missing, empty or damaged (power loss, full storage). */
    private fun readJson(f: File): Any? = parse(f) ?: parse(File(f.path + ".bak"))

    private fun readAll() {
        (readJson(File(dir, "state.json")) as? JSONObject)?.let { s ->
            lang = s.optString("lang", lang); dark = s.optBoolean("dark", true)
            remInactive = s.optBoolean("remInactive", true); remBooks = s.optBoolean("remBooks", true); readTotal = s.optLong("readTotal", -1L)
            aiModel = s.optString("aiModel", ""); aiLen = s.optInt("aiLen", 1).coerceIn(0, 2); aiButton = s.optBoolean("aiButton", true); exportToNotes = s.optBoolean("exportToNotes", true); ocrAi = s.optBoolean("ocrAi", false); aiTab = s.optBoolean("aiTab", true)
            speechLang = s.optString("speechLang", "auto"); trSrc = s.optString("trSrc", "fr"); trDst = s.optString("trDst", "en")
            trCtx = s.optString("trCtx", "auto"); trSmart = s.optBoolean("trSmart", true); trCtxOn = s.optBoolean("trCtxOn", true); webSearch = s.optBoolean("webSearch", true)
            textZoom = s.optDouble("textZoom", 1.0).toFloat().coerceIn(0.6f, 3.0f); toolsAll = s.optBoolean("toolsAll", false); notifAsked = s.optBoolean("notifAsked", false); lastOpen = s.optLong("lastOpen", 0L)
            s.optJSONArray("cats")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { cats.add(Cat(it.getString("id"), it.getString("name"), it.optString("color", CAT_COLORS[0]))) } }
        }
        File(dir, "notes").listFiles()?.forEach { f ->
            (readJson(f) as? JSONObject)?.let { o ->
                try { notes.add(Note(o.getString("id"), o.optString("title"), sanitize(o.optString("html")), o.optString("cat").ifEmpty { null }, o.optLong("created"), o.optLong("modified"))) } catch (e: Exception) {}
            }
        }
        notes.sortByDescending { it.modified }
        (readJson(File(dir, "tasks.json")) as? JSONArray)?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { o -> tasks.add(Task(o.getString("id"), o.optString("title"), if (o.has("due") && !o.isNull("due")) o.getLong("due") else null, o.optBoolean("done"), o.optBoolean("armed"))) }
        }
        (readJson(File(dir, "library.json")) as? JSONArray)?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { o ->
                try { books.add(bookFrom(o)) } catch (e: Exception) { /* one damaged entry must not hide the others */ }
            }
        }
        recoverBooks()
        if (readTotal < 0) { readTotal = books.sumOf { it.time }; dirty.add("state") }
    }

    /**
     * Book files that are on disk but missing from the library list (the list file was lost or damaged) are added back, so a
     * book never vanishes while its file still exists. Entries whose file is gone are kept and shown as missing instead.
     */
    private fun recoverBooks() {
        try {
            val known = books.map { it.file }.toSet()
            val rx = Regex("^\\d{10,}\\.(pdf|epub|mobi|docx|cbz|txt|html)$")
            var n = 0
            dir.listFiles()?.filter { rx.matches(it.name) && it.name !in known }?.sortedBy { it.name }?.forEach { f ->
                if (books.size >= 10) return@forEach
                val b = Book(newId(), "Book " + (++n), f.extension, f.name)
                try { com.notia.mobile.sys.Library.prepare(b) } catch (e: Throwable) {}
                books.add(b); purged++
            }
            if (purged > 0) dirty.add("lib")
        } catch (e: Exception) {}
    }

    private fun marks(a: JSONArray?): MutableList<Mark> {
        val l = ArrayList<Mark>()
        if (a != null) for (i in 0 until a.length()) a.optJSONObject(i)?.let { l.add(Mark(it.optString("id", newId()), it.optDouble("pct", 0.0), it.optInt("page"), it.optString("text").ifEmpty { null }, it.optInt("color", 0), it.optString("rects").ifEmpty { null })) }
        return l
    }

    private fun bookFrom(o: JSONObject) = Book(o.getString("id"), o.optString("title", "Book"), o.optString("kind", "txt"), o.getString("file"),
        o.optDouble("pct", 0.0), o.optInt("page"), o.optInt("total"), o.optLong("time"), o.optLong("last"), marks(o.optJSONArray("bm")), marks(o.optJSONArray("hl")),
        if (o.has("author") && !o.isNull("author")) o.optString("author") else null, o.optDouble("off", 0.0))

    // ---- Expo (AsyncStorage) migration: notes, categories, tasks and library carry over ----
    private fun migrate(ctx: Context) {
        val dbf = ctx.getDatabasePath("RKStorage")
        if (!dbf.exists()) return
        val db = SQLiteDatabase.openDatabase(dbf.path, null, SQLiteDatabase.OPEN_READONLY)
        val kv = HashMap<String, String>()
        try {
            db.rawQuery("SELECT key, value FROM catalystLocalStorage WHERE key IN ('notia:v1','notia:tasks','notia:lib')", null).use { c ->
                while (c.moveToNext()) kv[c.getString(0)] = c.getString(1)
            }
        } finally { db.close() }
        kv["notia:v1"]?.let { v ->
            val o = JSONObject(v)
            if (o.optString("lang") == "fr" || o.optString("lang") == "en") lang = o.optString("lang")
            dark = o.optString("mode", "dark") != "light"
            o.optJSONArray("cats")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { cats.add(Cat(it.getString("id"), it.getString("name"), it.optString("color", CAT_COLORS[0]))) } }
            o.optJSONArray("notes")?.let { a ->
                for (i in 0 until a.length()) a.getJSONObject(i).let {
                    notes.add(Note(it.getString("id"), it.optString("title"), sanitize(it.optString("html")), it.optString("cat").ifEmpty { null }, it.optLong("created"), it.optLong("modified")))
                }
            }
            notes.sortByDescending { it.modified }
        }
        kv["notia:tasks"]?.let { v ->
            val a = JSONArray(v)
            for (i in 0 until a.length()) a.getJSONObject(i).let { o ->
                tasks.add(Task(o.getString("id"), o.optString("title"), if (o.has("due") && !o.isNull("due")) o.getLong("due") else null, o.optBoolean("done")))
            }
        }
        kv["notia:lib"]?.let { v ->
            val a = JSONArray(v)
            for (i in 0 until a.length()) a.getJSONObject(i).let { o ->
                val file = o.optString("uri").substringAfterLast('/')
                if (file.isEmpty() || !File(dir, file).exists()) return@let
                val id = o.getString("id")
                val cov = o.optString("cover")
                if (cov.startsWith("data:") && !o.optBoolean("cg")) try {
                    File(dir, "covers/$id.jpg").writeBytes(android.util.Base64.decode(cov.substringAfter(','), android.util.Base64.DEFAULT))
                } catch (e: Exception) {}
                books.add(Book(id, o.optString("title", "Book"), o.optString("kind", "txt"), file, o.optDouble("pct", 0.0), o.optInt("page"), o.optInt("total"), o.optLong("time"), o.optLong("last"), marks(o.optJSONArray("bm")), marks(o.optJSONArray("hl"))))
            }
        }
    }

    // ---- persistence ----
    private fun mark(k: String) { dirty.add(k); handler.removeCallbacks(flushRun); handler.postDelayed(flushRun, 400) }
    fun saveState() = mark("state")
    fun saveTasks() = mark("tasks")
    fun saveLib() = mark("lib")

    /** Reading time: one place, so the total survives book removal. */
    fun addRead(b: Book, secs: Int) { b.time += secs; if (readTotal < 0) readTotal = 0; readTotal += secs; b.last = System.currentTimeMillis(); mark("lib"); dirty.add("state") }
    fun saveNote(n: Note) = mark("n:" + n.id)

    private fun marksJson(l: List<Mark>) = JSONArray().also { a -> l.forEach { m -> a.put(JSONObject().put("id", m.id).put("pct", m.pct).put("page", m.page).put("text", m.text ?: "").put("color", m.color).put("rects", m.rects ?: "")) } }

    /** Serialises dirty data now and writes it on the worker thread. Call from onPause. */
    fun flush() {
        handler.removeCallbacks(flushRun)
        val jobs = ArrayList<Pair<File, String>>(); val dels = ArrayList<File>()
        for (k in dirty) when {
            k == "state" -> jobs.add(File(dir, "state.json") to JSONObject().put("lang", lang).put("dark", dark)
                .put("remInactive", remInactive).put("remBooks", remBooks).put("textZoom", textZoom.toDouble())
                .put("toolsAll", toolsAll).put("notifAsked", notifAsked).put("lastOpen", lastOpen).put("readTotal", readTotal).put("aiModel", aiModel).put("aiLen", aiLen).put("aiButton", aiButton).put("exportToNotes", exportToNotes).put("ocrAi", ocrAi).put("aiTab", aiTab)
                .put("speechLang", speechLang).put("trSrc", trSrc).put("trDst", trDst).put("trCtx", trCtx).put("trSmart", trSmart).put("trCtxOn", trCtxOn).put("webSearch", webSearch)
                .put("cats", JSONArray().also { a -> cats.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("color", it.color)) } }).toString())
            k == "tasks" -> jobs.add(File(dir, "tasks.json") to JSONArray().also { a -> tasks.forEach { a.put(JSONObject().put("id", it.id).put("title", it.title).put("due", it.due ?: JSONObject.NULL).put("done", it.done).put("armed", it.armed)) } }.toString())
            k == "lib" -> jobs.add(File(dir, "library.json") to JSONArray().also { a -> books.forEach { b ->
                a.put(JSONObject().put("id", b.id).put("title", b.title).put("kind", b.kind).put("file", b.file).put("pct", b.pct).put("page", b.page).put("total", b.total)
                    .put("time", b.time).put("last", b.last).put("off", b.off).put("bm", marksJson(b.bm)).put("hl", marksJson(b.hl)).also { j -> b.author?.let { j.put("author", it) } }) } }.toString())
            k.startsWith("n:") -> notes.firstOrNull { it.id == k.substring(2) }?.let { n ->
                jobs.add(File(dir, "notes/${n.id}.json") to JSONObject().put("id", n.id).put("title", n.title).put("html", n.html).put("cat", n.cat ?: "").put("created", n.created).put("modified", n.modified).toString())
            }
        }
        dirty.clear()
        for (id in deleted) dels.add(File(dir, "notes/$id.json"))
        deleted.clear()
        if (jobs.isEmpty() && dels.isEmpty()) return
        io.execute {
            for ((f, s) in jobs) try {
                val tmp = File(f.parentFile, f.name + ".tmp")
                java.io.FileOutputStream(tmp).use { o -> o.write(s.toByteArray(Charsets.UTF_8)); o.fd.sync() }
                // keep the previous good version: if this file is ever damaged, the app falls back to it instead of starting empty
                if (f.length() > 1 && f.parentFile!!.name != "notes") try {
                    val bak = File(f.path + ".bak")
                    if (!bak.exists() || System.currentTimeMillis() - bak.lastModified() > 5 * 60_000L) f.copyTo(bak, true)
                } catch (e: Exception) {}
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            } catch (e: Exception) {}
            for (f in dels) f.delete()
        }
    }

    // ---- notes ----
    fun note(id: String) = notes.firstOrNull { it.id == id }

    fun addNote(cat: String?): Note {
        val n = Note(newId(), "", "", cat, System.currentTimeMillis(), System.currentTimeMillis())
        notes.add(0, n); saveNote(n); return n
    }

    fun touch(n: Note) { n.modified = System.currentTimeMillis(); notes.remove(n); notes.add(0, n); saveNote(n) }

    fun removeNote(id: String) { notes.removeAll { it.id == id }; deleted.add(id); dirty.remove("n:$id"); mark("state") }

    fun addCat(name: String): Cat {
        val c = Cat(newId(), name, CAT_COLORS[cats.size % CAT_COLORS.size]); cats.add(c); saveState(); return c
    }

    fun renameCat(id: String, name: String) {
        val n = name.trim(); if (n.isEmpty()) return
        cats.firstOrNull { it.id == id }?.let { it.name = n; saveState() }
    }

    fun removeCat(id: String) {
        cats.removeAll { it.id == id }
        notes.filter { it.cat == id }.forEach { it.cat = null; saveNote(it) }
        saveState()
    }

    /** Merges notes received from another device; returns how many were added or updated. */
    fun importNotes(list: List<IncomingNote>): Int {
        var n = 0
        for (inc in list) {
            var catId: String? = null
            if (inc.cat.isNotEmpty()) {
                catId = (cats.firstOrNull { it.name.equals(inc.cat, true) } ?: addCat(inc.cat)).id
            }
            val ex = note(inc.id)
            if (ex != null) {
                if (inc.modified > ex.modified) { ex.title = inc.title; ex.html = inc.html; ex.cat = catId; ex.modified = inc.modified; saveNote(ex); n++ }
            } else { val nn = Note(inc.id, inc.title, inc.html, catId, inc.created, inc.modified); notes.add(nn); saveNote(nn); n++ }
        }
        notes.sortByDescending { it.modified }
        return n
    }

    fun cover(b: Book) = File(dir, "covers/${b.id}.jpg").takeIf { it.exists() }
    fun bookFile(b: Book) = File(dir, b.file)
}

class IncomingNote(val id: String, val title: String, val html: String, val cat: String, val created: Long, val modified: Long)
