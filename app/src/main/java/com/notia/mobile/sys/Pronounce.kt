package com.notia.mobile.sys

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.icu.text.Transliterator
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pronunciation of a translation: the written romanisation (pinyin, romaji, Hangul, Cyrillic, Devanagari...) and the voice.
 * Both are offline: the romanisation comes from the ICU library that ships with Android, the voice from the phone's own text-to-speech engine.
 */
object Pronounce {
    private val IDS = mapOf(
        "zh" to "Han-Latin; NFC", "ja" to "Hiragana-Latin; Katakana-Latin; NFC", "ko" to "Hangul-Latin; NFC",
        "ru" to "Cyrillic-Latin; NFC", "uk" to "Cyrillic-Latin; NFC", "el" to "Greek-Latin; NFC", "hi" to "Devanagari-Latin; NFC",
    )
    private val cache = HashMap<String, Transliterator?>()

    /** Languages for which Notia can show how the text sounds in Latin letters. */
    fun hasRoman(lang: String) = IDS.containsKey(lang)

    private fun hasHan(t: String): Boolean { for (c in t) if (Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN) return true; return false }

    /**
     * Romanisation of [text] written in [lang], or null when there is none (Latin scripts) or it would be wrong.
     * Japanese with kanji is left out on purpose: the library only knows the Chinese readings of those characters.
     */
    @Synchronized fun roman(text: String, lang: String): String? {
        val id = IDS[lang] ?: return null
        if (text.isBlank() || text.length > 1500) return null
        if (lang == "ja" && hasHan(text)) return null
        return try {
            val t = if (cache.containsKey(lang)) cache[lang] else try { Transliterator.getInstance(id) } catch (e: Throwable) { null }.also { cache[lang] = it }
            val r = t?.transliterate(text)?.trim()
            if (r.isNullOrBlank() || r == text.trim()) null else r
        } catch (e: Throwable) { null }
    }
}

/** Reads a text aloud with the phone's voice. One instance per screen; call [shutdown] when the screen closes. */
class Speaker(ctx: Context) {
    companion object {
        const val DONE = 0
        const val NO_VOICE = 1
        const val ERROR = 2
        fun locale(lang: String): Locale = when (lang) {
            "zh" -> Locale.SIMPLIFIED_CHINESE
            "pt" -> Locale("pt", "BR")
            "en" -> Locale.US
            else -> Locale.forLanguageTag(lang)
        }
    }

    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var failed = false
    @Volatile private var cb: ((Int) -> Unit)? = null
    @Volatile private var gen = 0
    private val left = AtomicInteger(0)
    private var queued: (() -> Unit)? = null

    private fun finish(code: Int) { val c = cb; cb = null; c?.invoke(code) }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(id: String?) {}
        override fun onDone(id: String?) { if (id != null && id.startsWith("g${gen}_") && left.decrementAndGet() <= 0) finish(DONE) }
        @Deprecated("Deprecated in Java") override fun onError(id: String?) { if (id != null && id.startsWith("g${gen}_")) finish(ERROR) }
    }

    init {
        tts = TextToSpeech(ctx.applicationContext) { st ->
            if (st == TextToSpeech.SUCCESS) { ready = true; tts?.setOnUtteranceProgressListener(listener); val q = queued; queued = null; q?.invoke() }
            else { failed = true; queued = null; finish(ERROR) }
        }
    }

    /** Pieces of at most ~3000 characters, cut after a sentence: the engines refuse very long inputs. */
    private fun chunks(t: String): List<String> {
        val out = ArrayList<String>(); var i = 0
        while (i < t.length) {
            var e = Math.min(t.length, i + 3000)
            if (e < t.length) { val c = t.lastIndexOfAny(charArrayOf('.', '!', '?', '。', '！', '？', '\n'), e - 1); if (c > i + 500) e = c + 1 }
            val p = t.substring(i, e).trim(); if (p.isNotEmpty()) out.add(p)
            i = e
        }
        return out
    }

    /** Speaks [text] in [lang]. [done] is called once with DONE, NO_VOICE (the voice is not installed) or ERROR; it is not called after [stop]. */
    fun speak(text: String, lang: String, slow: Boolean, done: (Int) -> Unit) {
        cb = done
        val go = {
            val t = tts
            val loc = locale(lang)
            if (t == null) finish(ERROR)
            else if (t.isLanguageAvailable(loc) < TextToSpeech.LANG_AVAILABLE) finish(NO_VOICE)
            else {
                try {
                    t.language = loc; t.setSpeechRate(if (slow) 0.55f else 1f)
                    val parts = chunks(text)
                    gen++; left.set(parts.size)
                    t.stop()
                    for ((i, p) in parts.withIndex()) t.speak(p, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "g${gen}_$i")
                } catch (e: Throwable) { finish(ERROR) }
            }
        }
        if (ready) go() else if (failed) finish(ERROR) else queued = go
    }

    fun stop() { cb = null; queued = null; try { tts?.stop() } catch (e: Throwable) {} }

    fun shutdown() { cb = null; queued = null; try { tts?.stop(); tts?.shutdown() } catch (e: Throwable) {}; tts = null }
}
