package com.notia.mobile.sys

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import com.notia.mobile.core.IncomingNote
import com.notia.mobile.core.Note
import com.notia.mobile.core.Store
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted backup of the notes (and, if asked, the saved passwords) in one file that can be restored after a reinstall or on another phone.
 *
 * File layout: "NOTIABK1", iterations (int), salt (16), nonce prefix (8), then chunks of [length int][AES-256-GCM ciphertext].
 * Every chunk holds up to 64 KB of the JSON text and is authenticated with its position and a "last chunk" flag, so a wrong password,
 * a damaged file and a truncated file are all detected. The key comes from the password with PBKDF2-HMAC-SHA256 (done by hand, it
 * needs no newer Android). Reading and writing are streamed: a big library never needs to fit in memory twice.
 */
object Backup {
    private val MAGIC = "NOTIABK1".toByteArray(Charsets.US_ASCII)
    private const val ITER = 150_000
    private const val CHUNK = 64 * 1024

    class BadPassword : Exception()
    class Corrupt : Exception()

    class Restored(val notes: List<IncomingNote>, val vault: List<VaultEntry>)

    private fun pbkdf2(pw: CharArray, salt: ByteArray, iter: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        val pb = String(pw).toByteArray(Charsets.UTF_8)
        mac.init(SecretKeySpec(pb, "HmacSHA256"))
        mac.update(salt); mac.update(byteArrayOf(0, 0, 0, 1))
        var u = mac.doFinal(); val t = u.copyOf()
        for (i in 1 until iter) { u = mac.doFinal(u); for (k in t.indices) t[k] = (t[k].toInt() xor u[k].toInt()).toByte() }
        java.util.Arrays.fill(pb, 0)
        return t
    }

    private fun nonce(prefix: ByteArray, counter: Int): ByteArray = ByteBuffer.allocate(12).put(prefix).putInt(counter).array()
    private fun aad(counter: Int, last: Boolean): ByteArray = ByteBuffer.allocate(5).putInt(counter).put(if (last) 1 else 0).array()

    private class SealOut(val out: DataOutputStream, val key: SecretKeySpec, val prefix: ByteArray) : OutputStream() {
        private val buf = ByteArray(CHUNK); private var n = 0; private var counter = 0
        override fun write(b: Int) { if (n == CHUNK) flushChunk(false); buf[n++] = b.toByte() }
        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off; var l = len
            while (l > 0) { if (n == CHUNK) flushChunk(false); val c = Math.min(l, CHUNK - n); System.arraycopy(b, o, buf, n, c); n += c; o += c; l -= c }
        }
        private fun flushChunk(last: Boolean) {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce(prefix, counter)))
            c.updateAAD(aad(counter, last))
            val ct = c.doFinal(buf, 0, n)
            out.writeInt(ct.size); out.write(ct); counter++; n = 0
        }
        fun finish() { flushChunk(true); out.flush() }
    }

    private class OpenIn(val inp: DataInputStream, val key: SecretKeySpec, val prefix: ByteArray) : InputStream() {
        private var cur = ByteArray(0); private var pos = 0; private var counter = 0; private var done = false
        private fun next(): Boolean {
            if (done) return false
            val len = try { inp.readInt() } catch (e: EOFException) { throw Corrupt() }
            if (len < 16 || len > CHUNK + 64) throw Corrupt()
            val ct = ByteArray(len); try { inp.readFully(ct) } catch (e: EOFException) { throw Corrupt() }
            // the writer tells the last chunk apart by a flag; try "not last" first, then "last"
            var plain: ByteArray? = null; var last = false
            for (flag in booleanArrayOf(false, true)) {
                try {
                    val c = Cipher.getInstance("AES/GCM/NoPadding")
                    c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce(prefix, counter)))
                    c.updateAAD(aad(counter, flag)); plain = c.doFinal(ct); last = flag; break
                } catch (e: Exception) {}
            }
            if (plain == null) throw if (counter == 0) BadPassword() else Corrupt()
            counter++; cur = plain; pos = 0; if (last) done = true
            return true
        }
        override fun read(): Int { while (pos >= cur.size) { if (!next()) return -1 }; return cur[pos++].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (pos >= cur.size) { if (!next()) return -1 }
            val c = Math.min(len, cur.size - pos); System.arraycopy(cur, pos, b, off, c); pos += c; return c
        }
        /** After the JSON ended the file must have ended too (the last chunk was seen). */
        fun verifyComplete() { while (!done) { if (!next()) break }; if (!done) throw Corrupt() }
    }

    fun write(out: OutputStream, password: CharArray, notes: List<Note>, catName: (String?) -> String, vault: List<VaultEntry>?) {
        val rnd = SecureRandom(); val salt = ByteArray(16).also { rnd.nextBytes(it) }; val prefix = ByteArray(8).also { rnd.nextBytes(it) }
        val key = SecretKeySpec(pbkdf2(password, salt, ITER), "AES")
        val d = DataOutputStream(out)
        d.write(MAGIC); d.writeInt(ITER); d.write(salt); d.write(prefix)
        val seal = SealOut(d, key, prefix)
        val w = JsonWriter(OutputStreamWriter(seal, Charsets.UTF_8))
        w.beginObject()
        w.name("v").value(1L); w.name("created").value(System.currentTimeMillis())
        w.name("notes").beginArray()
        for (n in notes) {
            w.beginObject()
            w.name("id").value(n.id); w.name("title").value(n.title); w.name("html").value(n.html)
            w.name("cat").value(catName(n.cat)); w.name("created").value(n.created); w.name("modified").value(n.modified)
            w.endObject()
        }
        w.endArray()
        w.name("vault").beginArray()
        if (vault != null) for (e in vault) { w.beginObject(); w.name("id").value(e.id); w.name("site").value(e.site); w.name("user").value(e.user); w.name("pass").value(e.pass); w.endObject() }
        w.endArray()
        w.endObject(); w.flush()
        seal.finish()
    }

    fun read(inp: InputStream, password: CharArray): Restored {
        val d = DataInputStream(inp)
        val magic = ByteArray(MAGIC.size)
        try { d.readFully(magic) } catch (e: EOFException) { throw Corrupt() }
        if (!magic.contentEquals(MAGIC)) throw Corrupt()
        val iter = d.readInt(); if (iter < 1000 || iter > 5_000_000) throw Corrupt()
        val salt = ByteArray(16); d.readFully(salt); val prefix = ByteArray(8); d.readFully(prefix)
        val key = SecretKeySpec(pbkdf2(password, salt, iter), "AES")
        val src = OpenIn(d, key, prefix)
        val notes = ArrayList<IncomingNote>(); val vault = ArrayList<VaultEntry>()
        try {
            val r = JsonReader(InputStreamReader(src, Charsets.UTF_8))
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "notes" -> { r.beginArray(); while (r.hasNext()) notes.add(readNote(r)); r.endArray() }
                    "vault" -> { r.beginArray(); while (r.hasNext()) vault.add(readEntry(r)); r.endArray() }
                    else -> r.skipValue()
                }
            }
            r.endObject()
            src.verifyComplete()
        } catch (e: BadPassword) { throw e } catch (e: Corrupt) { throw e }
        catch (e: java.io.IOException) { throw Corrupt() } catch (e: IllegalStateException) { throw Corrupt() }
        return Restored(notes, vault)
    }

    private fun str(r: JsonReader): String = if (r.peek() == JsonToken.NULL) { r.nextNull(); "" } else r.nextString()

    private fun readNote(r: JsonReader): IncomingNote {
        var id = ""; var title = ""; var html = ""; var cat = ""; var created = 0L; var modified = 0L
        r.beginObject()
        while (r.hasNext()) when (r.nextName()) {
            "id" -> id = str(r); "title" -> title = str(r); "html" -> html = str(r); "cat" -> cat = str(r)
            "created" -> created = r.nextLong(); "modified" -> modified = r.nextLong(); else -> r.skipValue()
        }
        r.endObject()
        return IncomingNote(id.ifEmpty { com.notia.mobile.core.newId() }, title, html, cat, created, modified)
    }

    private fun readEntry(r: JsonReader): VaultEntry {
        var id = ""; var site = ""; var user = ""; var pass = ""
        r.beginObject()
        while (r.hasNext()) when (r.nextName()) { "id" -> id = str(r); "site" -> site = str(r); "user" -> user = str(r); "pass" -> pass = str(r); else -> r.skipValue() }
        r.endObject()
        return VaultEntry(id.ifEmpty { com.notia.mobile.core.newId() }, site, user, pass)
    }

    /** Adds the restored passwords to the vault without duplicating what is already there. Returns how many were added. */
    fun mergeVault(ctx: android.content.Context, incoming: List<VaultEntry>): Int {
        if (incoming.isEmpty()) return 0
        val cur = Vault.load(ctx)
        var added = 0
        for (e in incoming) {
            if (cur.any { it.id == e.id || (it.site.equals(e.site, true) && it.user == e.user && it.pass == e.pass) }) continue
            cur.add(e); added++
        }
        if (added > 0) Vault.save(ctx, cur)
        return added
    }
}
