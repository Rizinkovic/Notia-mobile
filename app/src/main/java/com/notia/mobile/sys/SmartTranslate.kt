package com.notia.mobile.sys

import android.content.Context
import com.notia.mobile.core.SmartPrompt
import com.notia.mobile.net.Groq

/**
 * Translation by meaning, in context, with the language model the app already uses for the AI assistant (the user's own free Groq key).
 * The on-device translator sees one sentence and guesses; this one is told the subject area and the user's hint, so "droit de la bourse"
 * becomes "stock exchange law" and "bourse d'études" stays "scholarship". Only the text to translate is sent.
 */
object SmartTr {
    /** What fits comfortably in the free per-minute limit; longer texts use the on-device translator. */
    const val MAX_CHARS = 6000

    class Result(val text: String, val domain: String, val notes: List<String>)

    fun available(ctx: Context): Boolean = Groq.hasKey(ctx)

    /**
     * Blocking (worker thread). [fields] are the English labels of the subject areas found or chosen, [hint] is the user's own context.
     * [onPartial] gets the translation as it arrives. Throws [Tr.Fail] ("cancelled"), [Groq.ApiError] or an IOException.
     */
    fun translate(ctx: Context, src: String, dst: String, text: String, fields: List<String>, hint: String, cancelled: () -> Boolean, onWait: (Int) -> Unit, onPartial: (String) -> Unit): Result {
        val messages = listOf(
            "system" to SmartPrompt.system(languageName(src), languageName(dst)),
            "user" to SmartPrompt.user(text, fields, hint),
        )
        // output is about as long as the input; the extra covers the DOMAIN / NOTES lines and a language that needs more characters
        val budget = (text.length / 2 + 400).coerceIn(500, 4000)
        val raw = Groq.stream(ctx, messages, budget, cancelled, onWait, { r -> onPartial(SmartPrompt.live(r)) })
        if (cancelled()) throw Tr.Fail("cancelled", "cancelled")
        val p = SmartPrompt.parse(raw)
        if (p.translation.isBlank()) throw Tr.Fail("other", "empty")
        return Result(p.translation, p.domain, p.notes)
    }

    /** Always the English name: it is what the model understands best, whatever the app language. */
    private fun languageName(code: String): String = Tr.LANGS.firstOrNull { it.first == code }?.second ?: code
}
