package com.notia.mobile.net

import android.content.Context
import com.notia.mobile.core.Store
import com.notia.mobile.sys.Secret
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Google Gemini (generateContent) with the user's own API key. The key is kept encrypted on the phone and goes only to Google.
 * Model names change often, so the model is found automatically from the list the key can use (newest Flash first) and the
 * next one is tried when a model is missing or busy; a model typed in Settings wins.
 */
object Gemini {
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta"
    /** Gemini 3.5 Flash is the model Notia asks for first. */
    const val PREFERRED = "gemini-3.5-flash"
    private val FALLBACK = listOf(PREFERRED, "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-2.5-flash-lite")
    private var found: List<String>? = null

    class ApiError(val code: Int, val api: String) : Exception(api)

    fun hasKey(ctx: Context) = Secret.has(ctx, "gemini")
    fun saveKey(ctx: Context, key: String): Boolean { found = null; return Secret.put(ctx, "gemini", key.trim()) }
    fun removeKey(ctx: Context) { Secret.clear(ctx, "gemini"); found = null }

    private fun call(ctx: Context, method: String, url: String, body: String?, readMs: Int): JSONObject {
        val key = Secret.get(ctx, "gemini") ?: throw ApiError(401, "no key")
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.connectTimeout = 15000; c.readTimeout = readMs
            c.setRequestProperty("x-goog-api-key", key)
            if (body != null) {
                c.doOutput = true; c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = body.toByteArray(Charsets.UTF_8); c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            val o = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
            if (code !in 200..299) throw ApiError(code, o.optJSONObject("error")?.optString("message").orEmpty().ifEmpty { "HTTP $code" })
            return o
        } finally { c.disconnect() }
    }

    /** Models this key can chat with, best first: stable names like gemini-3.8-flash (newest version first, Flash before Flash-Lite). Also proves the key works. */
    fun models(ctx: Context): List<String> {
        found?.let { return it }
        val arr = call(ctx, "GET", "$BASE/models?pageSize=200", null, 20000).optJSONArray("models") ?: JSONArray()
        val rx = Regex("^gemini-(\\d+(?:\\.\\d+)?)-flash(-lite)?$")
        val list = ArrayList<Triple<Double, Int, String>>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val name = m.optString("name").removePrefix("models/")
            val ok = m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).any { a.optString(it) == "generateContent" } } ?: true
            val g = rx.find(name) ?: continue
            if (ok) list.add(Triple(g.groupValues[1].toDouble(), if (g.groupValues[2].isEmpty()) 0 else 1, name))
        }
        val sorted = list.sortedWith(compareBy({ -it.first }, { it.second })).map { it.third }
        found = (listOf(PREFERRED) + sorted + FALLBACK).distinct()
        return found!!
    }

    private fun errorOf(code: Int, text: String): ApiError {
        val o = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
        return ApiError(code, o.optJSONObject("error")?.optString("message").orEmpty().ifEmpty { "HTTP $code" })
    }

    private fun textOf(o: JSONObject): String {
        val parts = o.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
        return sb.toString()
    }

    private fun request(system: String, history: List<Pair<String, String>>): String = JSONObject()
        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        .put("contents", JSONArray().also { a -> history.forEach { (r, t) -> a.put(JSONObject().put("role", r).put("parts", JSONArray().put(JSONObject().put("text", t)))) } })
        .put("generationConfig", JSONObject().put("temperature", 0.3)).toString()

    /** One model, streamed: [onText] gets the whole answer so far every time more of it arrives. */
    private fun streamOne(ctx: Context, model: String, body: String, onText: (String) -> Unit): String {
        val key = Secret.get(ctx, "gemini") ?: throw ApiError(401, "no key")
        val c = URL("$BASE/models/$model:streamGenerateContent?alt=sse").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 90000
            c.setRequestProperty("x-goog-api-key", key); c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.doOutput = true
            val bytes = body.toByteArray(Charsets.UTF_8); c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            if (code !in 200..299) throw errorOf(code, c.errorStream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: "")
            val sb = StringBuilder(); var blocked = ""
            c.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val j = line.substring(5).trim(); if (j.isEmpty() || j == "[DONE]") continue
                    val o = try { JSONObject(j) } catch (e: Exception) { continue }
                    o.optJSONObject("error")?.let { e -> if (sb.isEmpty()) throw ApiError(e.optInt("code", 0), e.optString("message")) else return@use }
                    val d = textOf(o)
                    if (d.isNotEmpty()) { sb.append(d); onText(sb.toString()) }
                    else o.optJSONObject("promptFeedback")?.optString("blockReason")?.let { if (it.isNotEmpty()) blocked = it }
                }
            }
            if (sb.isBlank()) throw ApiError(0, blocked.ifEmpty { "empty answer" })
            return sb.toString().trim()
        } finally { c.disconnect() }
    }

    /**
     * One answer, streamed. [history] is (role, text) with role "user" or "model" and ends with the new question.
     * The next model is tried when one is missing, busy or out of free quota, but only before any text has arrived.
     */
    fun stream(ctx: Context, system: String, history: List<Pair<String, String>>, onText: (String) -> Unit): String {
        val body = request(system, history)
        val picked = Store.aiModel.trim()
        val tries = if (picked.isNotEmpty()) listOf(picked) else try { models(ctx).take(3) } catch (e: ApiError) { if (e.code == 400 || e.code == 401 || e.code == 403) throw e else FALLBACK.take(3) }
        // a model the key cannot use (404) or one that is busy or out of free quota (429, 503) hands over to the next one
        var last: ApiError? = null
        for (m in tries) {
            try {
                return streamOne(ctx, m, body, onText)
            } catch (e: ApiError) {
                last = e
                if (e.code != 404 && e.code != 429 && e.code != 503 && e.code != 500) throw e   // a bad key or request: another model will not help
            }
        }
        throw last ?: ApiError(0, "failed")
    }

    /** A short, friendly reason for a failure, in the app language. */
    fun explain(e: Throwable): String {
        val fr = Store.lang == "fr"
        if (e is ApiError) return when {
            e.code == 401 -> if (fr) "Aucune clé Gemini enregistrée." else "No Gemini key is saved."
            e.code == 400 && e.api.contains("API key", true) || e.code == 403 -> if (fr) "Google n’accepte pas cette clé. Vérifiez-la dans les réglages." else "Google does not accept this key. Check it in Settings."
            e.code == 429 -> if (fr) "Limite gratuite atteinte. Patientez une minute puis réessayez (ou changez de modèle dans les réglages)." else "The free limit was reached. Wait a minute and try again (or pick another model in Settings)."
            e.code == 404 -> if (fr) "Ce modèle n’est pas disponible pour votre clé. Laissez le modèle en automatique dans les réglages." else "That model is not available for your key. Leave the model on automatic in Settings."
            e.code == 503 || e.code == 500 -> if (fr) "Gemini est surchargé. Réessayez dans un instant." else "Gemini is busy. Try again in a moment."
            e.code == 0 -> if (fr) "Gemini n’a pas pu répondre (${e.api})." else "Gemini could not answer (${e.api})."
            else -> if (fr) "Erreur Gemini (${e.code}) : ${e.api}" else "Gemini error (${e.code}): ${e.api}"
        }
        return if (e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException)
            (if (fr) "Pas de connexion à Internet, ou la réponse est trop lente. Vérifiez votre réseau." else "No internet connection, or the answer took too long. Check your network.")
        else (if (fr) "Impossible de joindre Gemini." else "Could not reach Gemini.")
    }
}
