package com.notia.mobile.core

import java.util.Calendar

/** How long the AI's answers are, and the small human touches of the assistant screen. Plain Kotlin (tested on a PC). */
object AiStyle {
    const val SHORT = 0
    const val BALANCED = 1
    const val DETAILED = 2

    /** The sentence added to the AI's instructions for each setting. */
    fun lengthRule(len: Int): String = when (len) {
        SHORT -> "LENGTH: straight to the point. Give the answer in at most about 80 words: the result first, then only the one or two things needed to trust it. No introduction, no recap, no extra context unless the user asks. For a calculation show the key line(s) only."
        DETAILED -> "LENGTH: detailed and thorough. Explain step by step with the reasoning, define the terms, give a worked example and name the common mistakes when they matter, using short headings. You may write up to about 2000 words when the question needs it. Never pad or repeat yourself, stay within the question and, for a document, within what it covers."
        else -> "LENGTH: balanced. Short for simple questions, a little more for exercises and explanations."
    }

    /** Room for the answer, in tokens (2000 words is about 2700 tokens, plus the model's own reasoning). */
    fun maxTokens(len: Int, solve: Boolean, summary: Boolean): Int = when (len) {
        SHORT -> if (solve) 900 else 600
        DETAILED -> 4200
        else -> if (summary) 1500 else if (solve) 2000 else 1200
    }

    /** How much of the document is sent with each question: a long answer leaves less room for the excerpts (the free limits are per minute). */
    fun excerptBudget(len: Int, base: Int): Int = if (len == DETAILED) Math.min(base, 7500) else base

    fun lengthName(len: Int, fr: Boolean) = when (len) {
        SHORT -> if (fr) "Droit au but" else "Straight to the point"
        DETAILED -> if (fr) "Détaillée (jusqu’à 2000 mots)" else "Detailed (up to 2000 words)"
        else -> if (fr) "Équilibrée" else "Balanced"
    }

    // ------------------------------------------------------------------ greetings
    private val EN_LINES = listOf("How can I help you today?", "Ask me anything.", "Good day, wanna do some research?", "What are we learning today?", "Got an exam question? Send me a picture.", "Let’s solve something together.", "What’s on your mind?", "Ready when you are.")
    private val FR_LINES = listOf("Comment puis-je vous aider aujourd’hui ?", "Posez-moi n’importe quelle question.", "Belle journée, on fait un peu de recherche ?", "Qu’apprenons-nous aujourd’hui ?", "Une question d’examen ? Envoyez-moi une photo.", "Résolvons quelque chose ensemble.", "À quoi pensez-vous ?", "Prêt quand vous l’êtes.")

    fun greeting(hour: Int, fr: Boolean): String = when {
        hour in 5..11 -> if (fr) "Bonjour" else "Good morning"
        hour in 12..17 -> if (fr) "Bon après-midi" else "Good afternoon"
        hour in 18..22 -> if (fr) "Bonsoir" else "Good evening"
        else -> if (fr) "Encore debout ?" else "Burning the midnight oil?"
    }

    /** A second line under the greeting; [seed] changes it from one new chat to the next. A touch of the day of the week when it fits. */
    fun subline(dayOfWeek: Int, hour: Int, fr: Boolean, seed: Int): String {
        val lines = if (fr) FR_LINES else EN_LINES
        if (seed % 5 == 0) {
            if (dayOfWeek == Calendar.MONDAY && hour < 12) return if (fr) "Nouvelle semaine, on s’y met ? Comment puis-je vous aider ?" else "New week, let’s go. How can I help you today?"
            if (dayOfWeek == Calendar.FRIDAY && hour >= 12) return if (fr) "Presque le week-end ! Comment puis-je vous aider ?" else "Almost the weekend! How can I help you today?"
            if (dayOfWeek == Calendar.SATURDAY || dayOfWeek == Calendar.SUNDAY) return if (fr) "Bon week-end. Une question à explorer ?" else "Enjoy your weekend. Something to explore?"
        }
        return lines[Math.abs(seed) % lines.size]
    }

    // ------------------------------------------------------------------ history groups
    /** 0 today, 1 yesterday, 2 previous 7 days, 3 older. */
    fun group(updated: Long, now: Long): Int {
        fun day(t: Long) = Calendar.getInstance().apply { timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val d = (day(now) - day(updated)) / 86_400_000L
        return when { d <= 0 -> 0; d == 1L -> 1; d < 7 -> 2; else -> 3 }
    }

    fun groupName(g: Int, fr: Boolean) = when (g) {
        0 -> if (fr) "Aujourd’hui" else "Today"
        1 -> if (fr) "Hier" else "Yesterday"
        2 -> if (fr) "7 derniers jours" else "Previous 7 days"
        else -> if (fr) "Plus ancien" else "Older"
    }
}
