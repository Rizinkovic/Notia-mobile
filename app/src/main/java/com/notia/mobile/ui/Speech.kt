package com.notia.mobile.ui

import android.animation.ObjectAnimator
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import com.notia.mobile.MainActivity
import com.notia.mobile.R
import com.notia.mobile.core.Store

/**
 * Speech to text in French or English, as long as you like. It uses the speech service of the phone (offline when a language pack is
 * installed, online otherwise) and restarts it after every pause in your voice, so you can dictate a whole page.
 * Start, pause, stop and cancel; the text can be edited before it is inserted.
 */
object SpeechUi {
    private enum class St { IDLE, LISTENING, PAUSED, STOPPED }

    fun langTag(code: String) = if (code == "fr") "fr-FR" else "en-US"
    fun defaultLang() = when (Store.speechLang) { "fr" -> "fr"; "en" -> "en"; else -> if (Store.lang == "fr") "fr" else "en" }

    /** Opens the dictation sheet. [insertLabel] names the final button; [onInsert] gets the edited text. */
    fun dictate(a: MainActivity, insertLabel: String, onInsert: (String) -> Unit) {
        if (!SpeechRecognizer.isRecognitionAvailable(a)) {
            val s = Sheet(a, L("Speech to text", "Dictée vocale"))
            s.body.put(a.text(L("This phone has no speech recognition service. Install or enable the Google app (or another voice service), then try again.", "Ce téléphone n’a pas de service de reconnaissance vocale. Installez ou activez l’application Google (ou un autre service vocal), puis réessayez."), 14.5f, Th.ink).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
            s.body.put(a.pill(L("Open voice settings", "Ouvrir les réglages vocaux")) { s.dismiss(); openVoiceSettings(a) })
            s.show(); return
        }
        a.requestMic { ok ->
            if (!ok) { a.toast(L("Allow the microphone to dictate.", "Autorisez le micro pour dicter.")); return@requestMic }
            sheet(a, insertLabel, onInsert)
        }
    }

    private fun openVoiceSettings(a: MainActivity) {
        try { a.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: Exception) { try { a.startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (e2: Exception) {} }
    }

    private fun sheet(a: MainActivity, insertLabel: String, onInsert: (String) -> Unit) {
        val ui = Handler(Looper.getMainLooper())
        val s = Sheet(a, L("Speech to text", "Dictée vocale"))
        var lang = defaultLang()
        var st = St.IDLE
        var offline = true            // try the offline pack first; fall back to online once if it is missing
        var triedOnline = false
        var rec: SpeechRecognizer? = null
        var gone = false

        val status = a.text("", 13.5f, Th.sub).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.2f) }
        val partial = a.text("", 14f, Th.sub).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        val box: EditText = a.field(L("Your words appear here. You can edit them.", "Vos mots apparaissent ici. Vous pouvez les modifier."), true, 4).apply { minLines = 4; maxLines = 8; gravity = Gravity.TOP or Gravity.START }
        val micIcon = a.icon(R.drawable.ic_mic, Th.accentInk, 30)
        val mic = FrameLayout(a).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Th.accent) }
            addView(micIcon, FrameLayout.LayoutParams(a.dp(30), a.dp(30), Gravity.CENTER)); isClickable = true
        }
        val pulse = ObjectAnimator.ofPropertyValuesHolder(mic, android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.14f), android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.14f)).apply {
            duration = 700; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; interpolator = AccelerateDecelerateInterpolator()
        }
        val startBtn = a.pill(L("Start", "Démarrer")) {}
        val stopBtn = a.pill(L("Stop", "Arrêter"), false) {}
        val cancelBtn = a.text(L("Cancel", "Annuler"), 14f, Th.sub, true).apply { setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10)); isClickable = true }
        val settingsBtn = a.text(L("Open voice settings", "Ouvrir les réglages vocaux"), 13.5f, Th.accent, true).apply { visibility = View.GONE; gravity = Gravity.CENTER; setPadding(0, a.dp(8), 0, a.dp(4)); isClickable = true; setOnClickListener { openVoiceSettings(a) } }
        val insertBtn = a.pill(insertLabel) {}
        val chips = a.hbox { gravity = Gravity.CENTER }

        fun intent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag(lang)); putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag(lang))
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true); putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offline)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, a.packageName)
        }

        fun ui2() {
            val on = st == St.LISTENING
            if (on) { if (!pulse.isRunning) pulse.start() } else { pulse.cancel(); mic.scaleX = 1f; mic.scaleY = 1f }
            mic.alpha = if (on) 1f else 0.85f
            status.text = when (st) {
                St.LISTENING -> L("Listening… speak naturally", "J’écoute… parlez naturellement")
                St.PAUSED -> L("Paused. Press Resume to continue.", "En pause. Appuyez sur Reprendre pour continuer.")
                St.STOPPED -> L("Stopped. Edit the text, then insert it.", "Arrêté. Modifiez le texte puis insérez-le.")
                St.IDLE -> L("Press Start and speak.", "Appuyez sur Démarrer et parlez.")
            }
            (startBtn as TextView).text = when (st) { St.LISTENING -> L("Pause", "Pause"); St.PAUSED -> L("Resume", "Reprendre"); else -> L("Start", "Démarrer") }
            stopBtn.visibility = if (st == St.LISTENING || st == St.PAUSED) View.VISIBLE else View.GONE
            insertBtn.alpha = if (box.text.isNotBlank()) 1f else 0.5f
            if (st != St.LISTENING) partial.text = ""
        }

        fun append(t: String) {
            val x = t.trim(); if (x.isEmpty()) return
            val cur = box.text.toString()
            val sep = if (cur.isEmpty() || cur.endsWith("\n") || cur.endsWith(" ")) "" else " "
            val piece = if (cur.isBlank() || cur.trimEnd().let { it.endsWith(".") || it.endsWith("!") || it.endsWith("?") }) x.replaceFirstChar { it.uppercase() } else x
            box.append(sep + piece); box.setSelection(box.text.length)
        }

        fun destroyRec() { try { rec?.setRecognitionListener(null); rec?.cancel(); rec?.destroy() } catch (e: Exception) {}; rec = null }

        fun problem(msg: String, voice: Boolean) { st = St.STOPPED; destroyRec(); ui2(); status.text = msg; settingsBtn.visibility = if (voice) View.VISIBLE else View.GONE }

        lateinit var begin: () -> Unit
        begin = {
            if (!gone && st == St.LISTENING) {
                destroyRec()
                val r = SpeechRecognizer.createSpeechRecognizer(a); rec = r
                r.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(p: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(v: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onEvent(t: Int, p: Bundle?) {}
                    override fun onPartialResults(b: Bundle?) { partial.text = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty() }
                    override fun onResults(b: Bundle?) {
                        append(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()); partial.text = ""
                        if (st == St.LISTENING) ui.postDelayed({ begin() }, 250)
                    }
                    override fun onError(e: Int) {
                        if (gone) return
                        when (e) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> if (st == St.LISTENING) ui.postDelayed({ begin() }, 250)
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> if (st == St.LISTENING) ui.postDelayed({ begin() }, 700)
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> problem(L("The microphone is not allowed. Allow it in the phone settings.", "Le micro n’est pas autorisé. Autorisez-le dans les réglages du téléphone."), false)
                            SpeechRecognizer.ERROR_AUDIO -> problem(L("The microphone is busy or not working.", "Le micro est occupé ou ne fonctionne pas."), false)
                            else -> {
                                // 12/13: language not installed; 1/2/4/5/11: no connection or service problem
                                val missing = e == 12 || e == 13 || e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT || e == SpeechRecognizer.ERROR_SERVER
                                if (offline && missing && !triedOnline) { offline = false; triedOnline = true; status.text = L("No offline pack for this language, trying online…", "Pas de pack hors ligne pour cette langue, essai en ligne…"); ui.postDelayed({ begin() }, 300) }
                                else if (missing) problem(L("Speech recognition for ${if (lang == "fr") "French" else "English"} needs internet or an offline pack. Turn on the internet, or download the pack in your phone’s voice settings (Offline speech recognition).", "La reconnaissance vocale en ${if (lang == "fr") "français" else "anglais"} demande Internet ou un pack hors ligne. Activez Internet, ou téléchargez le pack dans les réglages vocaux du téléphone (reconnaissance vocale hors ligne)."), true)
                                else problem(L("Speech recognition stopped (error $e). Try again.", "La reconnaissance vocale s’est arrêtée (erreur $e). Réessayez."), false)
                            }
                        }
                    }
                })
                try { r.startListening(intent()) } catch (e: Exception) { problem(L("Could not start listening.", "Impossible de démarrer l’écoute."), false) }
            }
        }

        fun start() { settingsBtn.visibility = View.GONE; st = St.LISTENING; triedOnline = false; ui2(); begin() }
        fun pause() { st = St.PAUSED; try { rec?.stopListening() } catch (e: Exception) {}; ui2() }          // the last words still arrive as a result
        fun stop() { st = St.STOPPED; try { rec?.stopListening() } catch (e: Exception) {}; ui2() }

        fun drawChips() {
            chips.removeAllViews()
            for ((id, label) in listOf("en" to "English", "fr" to "Français")) chips.put(a.chip(label, lang == id, 0, {
                if (lang == id) return@chip
                lang = id; offline = true; triedOnline = false; drawChips()
                if (st == St.LISTENING) { destroyRec(); begin() }          // switch the language on the fly
            }), WRAP, WRAP, 0f, 4, 0, 4, 0)
        }

        mic.setOnClickListener { if (st == St.LISTENING) pause() else start() }
        startBtn.setOnClickListener { if (st == St.LISTENING) pause() else start() }
        stopBtn.setOnClickListener { stop() }
        cancelBtn.setOnClickListener { gone = true; destroyRec(); s.dismiss() }
        insertBtn.setOnClickListener {
            val t = box.text.toString().trim()
            if (t.isEmpty()) { a.toast(L("Nothing to insert yet.", "Rien à insérer pour l’instant.")); return@setOnClickListener }
            gone = true; destroyRec(); s.dismiss(); onInsert(t)
        }
        box.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(x: CharSequence?, a1: Int, b: Int, c: Int) {}
            override fun onTextChanged(x: CharSequence?, a1: Int, b: Int, c: Int) { insertBtn.alpha = if (x.isNullOrBlank()) 0.5f else 1f }
            override fun afterTextChanged(x: android.text.Editable?) {}
        })
        s.setOnDismissListener { gone = true; pulse.cancel(); ui.removeCallbacksAndMessages(null); destroyRec() }

        drawChips()
        s.body.put(chips, MATCH, WRAP, 0f, 0, 0, 0, 14)
        s.body.put(mic, a.dp(76), a.dp(76), 0f, 0, 0, 0, 10).also { (mic.layoutParams as android.widget.LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL }
        s.body.put(status, MATCH, WRAP, 0f, 0, 0, 0, 4)
        s.body.put(partial, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(settingsBtn, MATCH, WRAP)
        s.body.put(a.hbox { put(startBtn, 0, WRAP, 1f, 0, 0, 8, 0); put(stopBtn, 0, WRAP, 1f, 0, 0, 0, 0) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        s.body.put(box, MATCH, WRAP, 0f, 0, 0, 0, 12)
        s.body.put(insertBtn, MATCH, WRAP, 0f, 0, 0, 0, 4)
        s.body.put(cancelBtn, WRAP, WRAP).also { (cancelBtn.layoutParams as android.widget.LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL }
        ui2(); s.show()
    }
}
