package com.notia.mobile.net

import android.content.Context
import com.notia.mobile.core.Store
import com.notia.mobile.sys.Secret
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Groq (OpenAI-compatible chat completions) with the user's own free API key. The key is kept encrypted on the phone and goes only to Groq.
 * Free accounts have small per-minute token limits (about 8,000 tokens a minute per model), so Notia sends only the excerpts of the book
 * that matter, waits out a short rate limit instead of failing, and moves to the next model when one is out of its free quota.
 */
object Groq {
    private const val BASE = "https://api.groq.com/openai/v1"
    const val KEYS_URL = "https://console.groq.com/keys"
    /** Models tried in this order (each has its own free quota). Any other chat model the key lists is used after them. */
    val PREFERRED = listOf("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b", "llama-3.3-70b-versatile", "llama-3.1-8b-instant")
    /** Models that can look at a picture (tried only when a picture carries no readable text, e.g. a diagram or handwriting). */
    val VISION = listOf("meta-llama/llama-4-scout-17b-16e-instruct", "meta-llama/llama-4-maverick-17b-128e-instruct")
    private val NOT_CHAT = listOf("whisper", "orpheus", "guard", "safeguard", "tts", "embed", "compound", "distil")
    private var found: List<String>? = null
    /** Test hooks (a local fake server and a key that skips the Keystore). Null in the app. */
    var testBase: String? = null
    var testKey: String? = null
    private fun base() = testBase ?: BASE

    /** [retryAfter] is the wait in seconds Groq asked for (rate limits), 0 when unknown. */
    class ApiError(val code: Int, val api: String, val retryAfter: Int = 0) : Exception(api)

    private var cleaned = false
    fun hasKey(ctx: Context): Boolean {
        if (!cleaned) { cleaned = true; try { java.io.File(ctx.filesDir, "secret_gemini.bin").delete() } catch (e: Exception) {} }   // the key of the old Gemini build, once
        return Secret.has(ctx, "groq")
    }
    fun saveKey(ctx: Context, key: String): Boolean { found = null; return Secret.put(ctx, "groq", key.trim()) }
    fun removeKey(ctx: Context) { Secret.clear(ctx, "groq"); found = null }
    fun refresh() { found = null }

    private fun open(ctx: Context, url: String, method: String, readMs: Int): HttpURLConnection {
        val key = testKey ?: Secret.get(ctx, "groq") ?: throw ApiError(401, "no key")
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = 15000; c.readTimeout = readMs
        c.setRequestProperty("Authorization", "Bearer $key")
        c.setRequestProperty("User-Agent", "NotiaMobile/" + com.notia.mobile.BuildConfig.VERSION_NAME)
        c.setRequestProperty("Accept", if (method == "POST") "text/event-stream" else "application/json")
        return c
    }

    private fun failure(c: HttpURLConnection): ApiError {
        val code = c.responseCode
        val text = try { c.errorStream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: "" } catch (e: Exception) { "" }
        val o = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
        val msg = o.optJSONObject("error")?.optString("message").orEmpty().ifEmpty { text.take(200).ifEmpty { "HTTP $code" } }
        var wait = c.getHeaderField("retry-after")?.toDoubleOrNull()?.let { Math.ceil(it).toInt() } ?: 0
        if (wait == 0) Regex("try again in (?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+(?:\\.\\d+)?)s)?", RegexOption.IGNORE_CASE).find(msg)?.let { m ->
            wait = (m.groupValues[1].toIntOrNull() ?: 0) * 3600 + (m.groupValues[2].toIntOrNull() ?: 0) * 60 + Math.ceil(m.groupValues[3].toDoubleOrNull() ?: 0.0).toInt()
        }
        return ApiError(code, msg, wait)
    }

    /** Proves the key works (and lists the models it can use, best first). Network problems throw IOException; a refused key throws ApiError. */
    fun models(ctx: Context): List<String> {
        found?.let { return it }
        val c = open(ctx, base() + "/models", "GET", 20000)
        try {
            if (c.responseCode !in 200..299) throw failure(c)
            val arr = JSONObject(c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }).optJSONArray("data") ?: JSONArray()
            val ids = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { it.optBoolean("active", true) }.map { it.optString("id") }
                .filter { id -> id.isNotEmpty() && NOT_CHAT.none { id.contains(it, true) } }
            found = PREFERRED.filter { it in ids } + ids.filter { it !in PREFERRED }.take(3)
            if (found!!.isEmpty()) found = PREFERRED.take(3)
            return found!!
        } finally { c.disconnect() }
    }

    /** Hides a reasoning model's <think> block (also while it is still open). */
    fun clean(s: String): String {
        var t = Regex("<think>[\\s\\S]*?</think>").replace(s, "")
        val i = t.indexOf("<think>"); if (i >= 0) t = t.substring(0, i)
        return t.trimStart()
    }

    private fun extras(model: String, effort: String) = when {
        model.startsWith("openai/gpt-oss") -> JSONObject().put("reasoning_effort", effort)
        model.startsWith("qwen") -> JSONObject().put("reasoning_format", "hidden")
        else -> JSONObject()
    }

    private fun one(ctx: Context, model: String, messages: List<Pair<String, String>>, maxTokens: Int, withExtras: Boolean, effort: String, cancelled: () -> Boolean, image: String?, onText: (String) -> Unit): String {
        val body = JSONObject().put("model", model).put("stream", true).put("temperature", 0.25).put("max_completion_tokens", maxTokens)
            .put("messages", JSONArray().also { a ->
                messages.forEachIndexed { i, (r, t) ->
                    // a picture rides on the last user message
                    val content: Any = if (image != null && i == messages.size - 1 && r == "user")
                        JSONArray().put(JSONObject().put("type", "text").put("text", t)).put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", image)))
                    else t
                    a.put(JSONObject().put("role", r).put("content", content))
                }
            })
        if (withExtras) extras(model, effort).let { e -> for (k in e.keys()) body.put(k, e.get(k)) }
        val c = open(ctx, base() + "/chat/completions", "POST", 90000)
        try {
            c.doOutput = true; c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val bytes = body.toString().toByteArray(Charsets.UTF_8); c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            if (c.responseCode !in 200..299) throw failure(c)
            val raw = StringBuilder()
            c.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                while (true) {
                    if (cancelled()) break                       // "Stop": keep what has arrived
                    val line = r.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val j = line.substring(5).trim(); if (j.isEmpty()) continue
                    if (j == "[DONE]") break
                    val o = try { JSONObject(j) } catch (e: Exception) { continue }
                    o.optJSONObject("error")?.let { e -> if (raw.isEmpty()) throw ApiError(e.optInt("code", 0), e.optString("message")) else return@use }
                    val d = o.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")?.optString("content").orEmpty()
                    if (d.isNotEmpty()) { raw.append(d); val shown = clean(raw.toString()); if (shown.isNotEmpty()) onText(shown) }   // nothing while a reasoning block is still open
                }
            }
            val out = clean(raw.toString()).trim()
            if (out.isEmpty()) throw ApiError(if (cancelled()) -1 else 0, if (cancelled()) "stopped" else "empty answer")
            return out
        } finally { c.disconnect() }
    }

    /**
     * One streamed answer. [messages] are (role, text) with roles system, user, assistant. A short rate limit is waited out ([onWait] gets the
     * seconds left); a model that is missing, busy or out of free quota hands over to the next one. A request that is too large (413) is
     * thrown to the caller, which sends fewer excerpts.
     */
    fun stream(ctx: Context, messages: List<Pair<String, String>>, maxTokens: Int, cancelled: () -> Boolean, onWait: (Int) -> Unit, onText: (String) -> Unit, model: String = Store.aiModel, effort: String = "low", image: String? = null): String {
        val picked = model.trim()
        val tries = if (image != null) VISION else if (picked.isNotEmpty()) listOf(picked) else try { models(ctx).take(4) } catch (e: ApiError) { if (e.code == 401 || e.code == 403) throw e else PREFERRED.take(3) } catch (e: java.io.IOException) { PREFERRED.take(3) }
        var last: ApiError? = null
        for (m in tries) {
            var waits = 0; var extras = true
            while (true) {
                try { return one(ctx, m, messages, maxTokens, extras, effort, cancelled, image, onText) }
                catch (e: ApiError) {
                    last = e
                    if (e.code == 400 && extras && e.api.contains("reason", true)) { extras = false; continue }
                    if (e.code == 429 && e.retryAfter in 1..50 && waits < 2) {
                        waits++
                        var left = e.retryAfter + 1
                        while (left > 0 && !cancelled()) { onWait(left); Thread.sleep(1000); left-- }
                        if (cancelled()) throw e
                        continue
                    }
                    if (e.code == 404 || e.code == 429 || e.code == 500 || e.code == 502 || e.code == 503 || (e.code == 400 && e.api.contains("model", true))) break   // next model
                    throw e
                }
            }
        }
        throw last ?: ApiError(0, "failed")
    }

    /** A short, friendly reason for a failure, in the app language, with Groq's own words so a problem can be understood. */
    fun explain(e: Throwable): String {
        val fr = Store.lang == "fr"
        if (e is ApiError) {
            val why = when {
                e.code == 401 && e.api == "no key" -> if (fr) "Aucune clé API n’est enregistrée." else "No API key is saved."
                e.code == 401 || e.code == 403 -> if (fr) "Groq n’accepte pas cette clé (révoquée ou erronée). Ajoutez-en une nouvelle dans les réglages de l’IA." else "Groq does not accept this key (revoked or wrong). Add a new one in the AI settings."
                e.code == 413 -> if (fr) "La demande est trop grande pour la limite gratuite. Posez une question plus précise." else "The request is too large for the free limit. Ask a more specific question."
                e.code == 429 -> if (e.retryAfter > 3600) (if (fr) "La limite gratuite du jour est atteinte. Réessayez plus tard, ou choisissez un autre modèle dans les réglages de l’IA." else "Today's free limit is used up. Try again later, or pick another model in the AI settings.")
                    else (if (fr) "Limite gratuite par minute atteinte. Réessayez dans ${Math.max(5, e.retryAfter)} s." else "The free per-minute limit was reached. Try again in ${Math.max(5, e.retryAfter)} s.")
                e.code == 404 -> if (fr) "Ce modèle n’est pas disponible pour votre compte. Remettez le modèle sur Automatique dans les réglages de l’IA." else "That model is not available for your account. Set the model back to Automatic in the AI settings."
                e.code >= 500 -> if (fr) "Groq est surchargé. Réessayez dans un instant." else "Groq is busy. Try again in a moment."
                else -> if (fr) "Groq n’a pas pu répondre." else "Groq could not answer."
            }
            return if (e.code == 401 && e.api == "no key") why else why + "\n\n_(${e.code}: ${e.api.take(160)})_"
        }
        return if (e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException)
            (if (fr) "Pas de connexion à Internet, ou la réponse est trop lente. Vérifiez votre réseau." else "No internet connection, or the answer took too long. Check your network.")
        else (if (fr) "Impossible de joindre Groq (${e.javaClass.simpleName})." else "Could not reach Groq (${e.javaClass.simpleName}).")
    }
}
