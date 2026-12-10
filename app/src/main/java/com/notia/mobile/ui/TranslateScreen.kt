package com.notia.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.widget.ImageView
import android.widget.Switch
import com.notia.mobile.sys.Pronounce
import com.notia.mobile.sys.Speaker
import android.graphics.RectF
import android.os.Handler
import android.text.Editable
import android.text.TextWatcher
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.notia.mobile.MainActivity
import com.notia.mobile.R
import com.notia.mobile.core.DocBlock
import com.notia.mobile.core.DocText
import com.notia.mobile.core.Note
import com.notia.mobile.core.Store
import com.notia.mobile.core.TrContext
import com.notia.mobile.net.Groq
import com.notia.mobile.sys.SmartTr
import com.notia.mobile.core.newId
import com.notia.mobile.sys.DocExtract
import com.notia.mobile.sys.Exporter
import com.notia.mobile.sys.KeepAlive
import com.notia.mobile.sys.Library
import com.notia.mobile.sys.PdfJob
import com.notia.mobile.sys.Ocr
import com.notia.mobile.sys.ScanStore
import com.notia.mobile.sys.Tr
import java.io.File

/** A determinate progress bar in the app's style. */
class ProgressLine(ctx: Context) : View(ctx) {
    var fraction = 0f; set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Th.line }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Th.accent }
    private val r = RectF()
    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(MeasureSpec.getSize(w), (8 * resources.displayMetrics.density).toInt()) }
    override fun onDraw(c: Canvas) {
        val rad = height / 2f
        r.set(0f, 0f, width.toFloat(), height.toFloat()); c.drawRoundRect(r, rad, rad, track)
        if (fraction > 0f) { r.set(0f, 0f, Math.max(height.toFloat(), width * fraction), height.toFloat()); c.drawRoundRect(r, rad, rad, fill) }
    }
}

/**
 * The translator: type, dictate or scan a text, or import a whole document (PDF, EPUB, MOBI, DOCX, TXT) and get it back translated
 * with its headings, paragraphs and lists, saved as a separate note you can also export as PDF. It all runs on the phone with Google ML Kit;
 * a language model is downloaded once (about 30 MB). Long documents are checkpointed, so a stop in the middle loses nothing.
 */
class TranslateScreen(private val a: MainActivity, initial: String? = null, private val preBook: com.notia.mobile.core.Book? = null) : Screen() {
    private val root = a.vbox { setBackgroundColor(Th.bg) }
    private val content = a.vbox()
    private val langBar = a.hbox { gravity = Gravity.CENTER_VERTICAL }
    private val ui = Handler(Looper.getMainLooper())
    private var docMode = preBook != null
    private var src = Store.trSrc.takeIf { c -> Tr.LANGS.any { it.first == c } } ?: "fr"
    private var dst = Store.trDst.takeIf { c -> Tr.LANGS.any { it.first == c } && c != src } ?: if (src == "en") "fr" else "en"
    private var busy = false
    private var cancelled = false
    private var destroyed = false

    // text mode: two panels of the same shape (source and result), built once
    private val textPage = a.vbox()
    private val docPage = a.vbox()
    private val bodyMin = a.dp(132)
    private val input: EditText = a.field(L("Type or paste text…", "Saisissez ou collez du texte…"), false, 1).apply {
        background = null; setPadding(0, 0, 0, 0); textSize = 16.5f; setLineSpacing(0f, 1.2f)
        minHeight = bodyMin; maxLines = 12; gravity = Gravity.TOP or Gravity.START; setText(initial ?: "")
    }
    private val srcLabel = a.text("", 11f, Th.accent, true).apply { letterSpacing = 0.08f }
    private val srcCount = a.text("", 11.5f, Th.sub)
    private val resultLabel = a.text("", 11f, Th.accent, true).apply { letterSpacing = 0.08f }
    private val engineText = a.text("", 11.5f, Th.accent, true)
    private val resultText = a.text("", 16.5f, Th.ink).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.2f); minHeight = bodyMin; gravity = Gravity.TOP or Gravity.START }
    private val ctxLine = a.text("", 12.5f, Th.sub).apply { setLineSpacing(0f, 1.15f); visibility = View.GONE }
    // pronunciation: the romanisation of the translation and a button that reads it aloud
    private var speaker: Speaker? = null
    private var resultLang = ""
    private var slow = false
    private var speaking = false
    private val pronLabel = a.text(L("PRONUNCIATION", "PRONONCIATION"), 10.5f, Th.sub, true).apply { letterSpacing = 0.08f; visibility = View.GONE }
    private val pronText = a.text("", 16f, Th.accent).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.25f); typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC); visibility = View.GONE }
    private val playIcon: ImageView = a.icon(R.drawable.ic_volume, Th.accentInk, 18)
    private val playText = a.text(L("Listen", "Écouter"), 14f, Th.accentInk, true)
    private val slowBox = a.hbox()
    private val pronBox = a.vbox { visibility = View.GONE }
    private val resultBody = a.vbox { put(resultText, MATCH, WRAP); put(pronBox, MATCH, WRAP, 0f, 0, 14, 0, 0); put(ctxLine, MATCH, WRAP, 0f, 0, 10, 0, 0) }
    private var resultCard: LinearLayout? = null
    private var result = ""
    private val textStatus = a.text("", 12.5f, Th.sub).apply { setLineSpacing(0f, 1.15f) }
    private val textBar = BusyBar(a, Th.accent)

    // context (the subject): shared by both modes
    private var ctxId = Store.trCtx.takeIf { it == TrContext.AUTO || it == TrContext.NONE || TrContext.domain(it) != null } ?: TrContext.AUTO
    private val ctxRows = ArrayList<LinearLayout>()
    private val ctxHint = a.field(L("Optional: add context, e.g. “stock exchange course”", "Facultatif : ajoutez un contexte, ex. « cours de bourse »"), true, 1).apply { textSize = 14f }
    private val smartBox = a.hbox()
    private var ctxOn = Store.trCtxOn
    private val ctxBodies = ArrayList<View>()
    private val ctxSwitches = ArrayList<Switch>()
    private val ctxStates = ArrayList<TextView>()
    private val ctxOffNotes = ArrayList<TextView>()

    // document mode
    private var staged: Triple<File, String, String>? = null
    private val docInfo = a.vbox()
    private val phase = a.text("", 15f, Th.ink, true)
    private val detail = a.text("", 12.5f, Th.sub).apply { setLineSpacing(0f, 1.15f) }
    private val line = ProgressLine(a)
    private val indet = BusyBar(a, Th.accent)
    private val panel = a.vbox { visibility = View.GONE }
    private val doneBox = a.vbox { visibility = View.GONE }
    private var resultNote: Note? = null

    init {
        root.put(a.pageHeader({ leave() }, a.text(L("Translator", "Traducteur"), 18f, Th.ink, true),
            a.iconBtn(R.drawable.ic_cloud, L("Offline language models", "Modèles de langue hors ligne"), Th.ink) { TranslateUi.modelsSheet(a) }))
        val modes = a.hbox()
        fun drawModes() {
            modes.removeAllViews()
            modes.put(a.chip(L("Text", "Texte"), !docMode, R.drawable.ic_translate, { if (!busy) { docMode = false; drawModes(); drawContent() } }), WRAP, WRAP, 0f, 0, 0, 8, 0)
            modes.put(a.chip(L("Document", "Document"), docMode, R.drawable.ic_doc, { if (!busy) { docMode = true; drawModes(); drawContent() } }), WRAP, WRAP)
        }
        drawModes()
        root.put(modes, MATCH, WRAP, 0f, 20, 4, 20, 10)
        root.put(langBar, MATCH, WRAP, 0f, 20, 0, 20, 12)
        drawLangs()
        root.put(a.vscroll { setPadding(a.dp(20), 0, a.dp(20), a.dp(40)); put(content) }, MATCH, 0, 1f)
        // leftovers of earlier jobs: staged copies after an hour, progress files after a week
        try { val now = System.currentTimeMillis(); dir().listFiles()?.forEach { f -> if ((f.name.startsWith("src_") && now - f.lastModified() > 3_600_000L) || (f.name.startsWith("ck_") && now - f.lastModified() > 7L * 86_400_000L)) f.delete() } } catch (e: Throwable) {}
        buildText(); buildDoc(); drawSmart()
        content.put(textPage, MATCH, WRAP); content.put(docPage, MATCH, WRAP)
        drawContent()
        if (preBook != null) stage(android.net.Uri.fromFile(Store.bookFile(preBook)))
        if (!initial.isNullOrBlank()) {
            DocText.detect(initial)?.let { d -> if (d == dst && d != src) { val t = src; src = dst; dst = t; drawLangs() } }
            a.post(Runnable { translateText() })
        }
    }

    // ---------------------------------------------------------------- languages
    private fun drawLangs() {
        Store.trSrc = src; Store.trDst = dst; Store.saveState()
        srcLabel.text = Tr.name(src).uppercase(); resultLabel.text = Tr.name(dst).uppercase()
        langBar.removeAllViews()
        fun pick(isSrc: Boolean) = a.text(Tr.name(if (isSrc) src else dst), 15f, Th.ink, true).apply {
            gravity = Gravity.CENTER; background = a.pressable(Th.card, 16f, Th.line); setPadding(a.dp(10), 0, a.dp(10), 0); minHeight = a.dp(48); isClickable = true; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { if (!busy) langSheet(isSrc) }
        }
        langBar.put(pick(true), 0, WRAP, 1f)
        langBar.put(a.iconBtn(R.drawable.ic_swap, L("Swap languages", "Inverser les langues"), Th.accent) { if (!busy) { val t = src; src = dst; dst = t; drawLangs(); if (result.isNotBlank()) input.setText(result); showResult("") } }, a.dp(44), a.dp(44), 0f, 4, 0, 4, 0)
        langBar.put(pick(false), 0, WRAP, 1f)
    }

    private fun langSheet(isSrc: Boolean) {
        val s = Sheet(a, if (isSrc) L("Translate from", "Traduire depuis") else L("Translate to", "Traduire vers"))
        for ((code, _, _) in Tr.LANGS) {
            val cur = if (isSrc) src else dst
            s.body.put(a.hbox {
                background = a.pressable(if (code == cur) (Th.accent and 0x00FFFFFF) or 0x22000000 else Th.card, 14f, Th.line); setPadding(a.dp(16), a.dp(13), a.dp(16), a.dp(13)); isClickable = true
                put(a.text(Tr.name(code), 15.5f, Th.ink, code == cur), 0, WRAP, 1f)
                if (code == cur) put(a.icon(R.drawable.ic_check, Th.accent, 20), a.dp(20), a.dp(20))
                setOnClickListener {
                    s.dismiss()
                    if (isSrc) { if (code == dst) dst = src; src = code } else { if (code == src) src = dst; dst = code }
                    drawLangs()
                }
            }, MATCH, WRAP, 0f, 0, 0, 0, 6)
        }
        s.show()
    }

    // ---------------------------------------------------------------- screens
    /** Both pages are built once and only shown or hidden: rebuilding them re-used views that still had a parent, which crashed when you went Text -> Document -> Text. */
    private fun drawContent() { textPage.visibility = if (docMode) View.GONE else View.VISIBLE; docPage.visibility = if (docMode) View.VISIBLE else View.GONE }

    private fun hideKeyboard() { try { (a.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0); input.clearFocus() } catch (e: Throwable) {} }

    /** The two panels of the text translator are made by the same function, so they always have the same shape. */
    private fun card(label: View, right: View, body: View, footerLeft: List<View>, footerRight: View?): LinearLayout = a.vbox {
        background = a.rounded(Th.card, 20f, Th.line)
        put(a.hbox { minimumHeight = a.dp(20); put(label, 0, WRAP, 1f); put(right, WRAP, WRAP) }, MATCH, WRAP, 0f, 18, 14, 18, 0)
        put(body, MATCH, WRAP, 0f, 18, 8, 18, 10)
        put(View(a).apply { setBackgroundColor(Th.line) }, MATCH, 1, 0f, 14, 0, 14, 0)
        put(a.hbox { minimumHeight = a.dp(52); setPadding(a.dp(6), a.dp(4), a.dp(10), a.dp(4)); for (v in footerLeft) put(v, a.dp(44), a.dp(44)); put(View(a), 0, 1, 1f); if (footerRight != null) put(footerRight, WRAP, WRAP) }, MATCH, WRAP)
    }

    private fun labeled(res: Int, label: String, tint: Int = Th.accent, onClick: () -> Unit): View = a.hbox {
        background = a.pressable(Th.field, 18f); setPadding(a.dp(12), 0, a.dp(14), 0); minimumHeight = a.dp(36); isClickable = true
        put(a.icon(res, tint, 16), a.dp(16), a.dp(16), 0f, 0, 0, 6, 0)
        put(a.text(label, 13.5f, tint, true), WRAP, WRAP)
        setOnClickListener { onClick() }
    }

    private fun buildPron() {
        pronBox.background = a.rounded(Th.field, 14f)
        pronBox.setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
        pronBox.put(pronLabel, MATCH, WRAP, 0f, 0, 0, 0, 4)
        pronBox.put(pronText, MATCH, WRAP, 0f, 0, 0, 0, 10)
        val playBtn = a.hbox {
            gravity = Gravity.CENTER_VERTICAL; background = a.pressable(Th.accent, 20f); setPadding(a.dp(16), 0, a.dp(18), 0); minimumHeight = a.dp(40); isClickable = true
            put(playIcon, a.dp(18), a.dp(18), 0f, 0, 0, 8, 0); put(playText, WRAP, WRAP)
            setOnClickListener { playVoice() }
        }
        pronBox.put(a.hbox { gravity = Gravity.CENTER_VERTICAL; put(playBtn, WRAP, WRAP); put(View(a), 0, 1, 1f); put(slowBox, WRAP, WRAP) }, MATCH, WRAP)
        fillSlow()
    }

    private fun fillSlow() { slowBox.removeAllViews(); slowBox.put(a.chip(L("Slow", "Lent"), slow, 0, { slow = !slow; fillSlow() }), WRAP, WRAP) }

    private fun setSpeaking(on: Boolean) {
        speaking = on
        playIcon.setImageResource(if (on) R.drawable.ic_stop else R.drawable.ic_volume)
        playText.text = if (on) L("Stop", "Arrêter") else L("Listen", "Écouter")
    }

    /** Reads the translation aloud with the phone's own voice, in the language it was translated into. */
    private fun playVoice() {
        if (result.isBlank()) return
        if (speaking) { speaker?.stop(); setSpeaking(false); return }
        val sp = speaker ?: Speaker(a).also { speaker = it }
        val lang = resultLang
        setSpeaking(true)
        sp.speak(result, lang, slow) { code ->
            a.post(Runnable {
                if (destroyed) return@Runnable
                setSpeaking(false)
                if (code == Speaker.NO_VOICE) a.confirm(L("Voice not installed", "Voix non installée"),
                    L("This phone has no ${Tr.name(lang)} voice yet. You can install it in the text-to-speech settings.", "Ce téléphone n’a pas encore de voix ${Tr.name(lang)}. Vous pouvez l’installer dans les réglages de la synthèse vocale."),
                    L("Open settings", "Ouvrir les réglages"), false) {
                    try { a.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) } catch (e: Throwable) { try { a.startActivity(Intent("com.android.settings.TTS_SETTINGS")) } catch (e2: Throwable) {} }
                } else if (code == Speaker.ERROR) a.toast(L("The voice could not start. Check the text-to-speech settings of your phone.", "La voix n’a pas pu démarrer. Vérifiez les réglages de synthèse vocale du téléphone."))
            })
        }
    }

    private fun buildText() {
        buildPron()
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(x: CharSequence?, s1: Int, c: Int, a1: Int) {}
            override fun onTextChanged(x: CharSequence?, s1: Int, b: Int, c: Int) { srcCount.text = if (x.isNullOrEmpty()) "" else L("${x.length} characters", "${x.length} caractères") }
            override fun afterTextChanged(x: Editable?) {}
        })
        srcCount.text = if (input.text.isEmpty()) "" else L("${input.text.length} characters", "${input.text.length} caractères")
        val source = card(srcLabel, srcCount, input, listOf(
            a.iconBtn(R.drawable.ic_mic, L("Dictate", "Dicter"), Th.accent, 20) { SpeechUi.dictate(a, L("Use this text", "Utiliser ce texte")) { t -> input.append((if (input.text.isBlank()) "" else " ") + t) } },
            a.iconBtn(R.drawable.ic_lens, L("Scan text with the camera", "Scanner du texte avec la caméra"), Th.accent, 20) { a.push(LensScreen(a)) },
            a.iconBtn(R.drawable.ic_paste, L("Paste", "Coller"), Th.accent, 20) {
                val c = (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(a)?.toString()
                if (!c.isNullOrBlank()) input.append(c) else a.toast(L("Nothing to paste.", "Rien à coller."))
            }),
            labeled(R.drawable.ic_close, L("Clear", "Effacer"), Th.sub) { input.setText(""); showResult("") })

        val resCard = card(resultLabel, engineText, resultBody, listOf(
            a.iconBtn(R.drawable.ic_copy, L("Copy", "Copier"), Th.accent, 20) { if (result.isNotBlank()) { (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notia", result)); a.toast(L("Copied.", "Copié.")) } },
            a.iconBtn(R.drawable.ic_share, L("Share", "Partager"), Th.accent, 20) { if (result.isNotBlank()) Exporter.shareText(a, result) }),
            labeled(R.drawable.ic_doc, L("Save as note", "Enregistrer en note")) {
                if (result.isNotBlank()) {
                    val n = NoteMaker.create(L("Translation", "Traduction") + " " + Tr.name(src) + " → " + Tr.name(dst), NoteMaker.htmlOfText(result))
                    a.toast(L("Saved as a note.", "Enregistré comme note.")); a.push(EditorScreen(a, n.id))
                }
            })
        resultCard = resCard

        textPage.put(source, MATCH, WRAP, 0f, 0, 0, 0, 14)
        textPage.put(contextBox(true), MATCH, WRAP, 0f, 0, 0, 0, 14)
        textPage.put(a.pill(L("Translate", "Traduire")) { translateText() }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        textPage.put(textBar, MATCH, WRAP)
        textPage.put(textStatus, MATCH, WRAP, 0f, 2, 4, 2, 8)
        textPage.put(resCard, MATCH, WRAP, 0f, 0, 6, 0, 0)
        showResult("")
    }

    /** What the panel shows: the translation, or a quiet placeholder. The buttons of the panel dim while there is nothing to act on. */
    private fun showResult(t: String, badge: String = "", note: String = "", lang: String = dst) {
        speaker?.stop(); setSpeaking(false)
        result = t; resultLang = lang
        val has = t.isNotBlank()
        pronBox.visibility = if (has) View.VISIBLE else View.GONE
        pronLabel.visibility = View.GONE; pronText.visibility = View.GONE
        // how it sounds in Latin letters (pinyin, romaji...), worked out off the main thread the first time ICU loads its data
        if (has && Pronounce.hasRoman(lang)) Thread {
            val r = Pronounce.roman(t, lang)
            if (r != null) a.post(Runnable { if (!destroyed && result == t) { pronText.text = r; pronText.visibility = View.VISIBLE; pronLabel.visibility = View.VISIBLE } })
        }.start()
        resultText.text = if (has) t else L("Your translation appears here.", "Votre traduction apparaît ici.")
        resultText.setTextColor(if (has) Th.ink else Th.sub)
        engineText.text = badge
        ctxLine.text = note; ctxLine.visibility = if (note.isBlank()) View.GONE else View.VISIBLE
        resultCard?.let { c -> val foot = c.getChildAt(c.childCount - 1); foot.alpha = if (has) 1f else 0.35f }
    }

    // ---- context: the field the text belongs to decides what an ambiguous word means
    private fun fillCtx(row: LinearLayout) {
        row.removeAllViews()
        fun add(id: String, label: String) = row.put(a.chip(label, ctxId == id, 0, { if (!busy) { ctxId = id; Store.trCtx = id; Store.saveState(); ctxRows.forEach { fillCtx(it) } } }), WRAP, WRAP, 0f, 0, 0, 8, 0)
        add(TrContext.AUTO, L("Auto", "Auto"))
        for (d in TrContext.DOMAINS) add(d.id, if (Store.lang == "fr") d.fr else d.en)
        add(TrContext.NONE, L("General", "Général"))
    }

    private fun drawSmart() {
        smartBox.removeAllViews()
        if (Groq.hasKey(a)) {
            val on = Store.trSmart
            smartBox.put(a.text(if (on) L("Smart AI · on", "IA intelligente · activée") else L("Smart AI · off", "IA intelligente · désactivée"), 12.5f, if (on) Th.accent else Th.sub, true).apply {
                setPadding(a.dp(10), a.dp(6), 0, a.dp(6)); isClickable = true
                setOnClickListener { Store.trSmart = !Store.trSmart; Store.saveState(); drawSmart() }
            }, WRAP, WRAP)
        } else {
            smartBox.put(a.text(L("Enable smart AI", "Activer l’IA intelligente"), 12.5f, Th.accent, true).apply {
                setPadding(a.dp(10), a.dp(6), 0, a.dp(6)); isClickable = true
                setOnClickListener { AiUi.keySheet(a) { drawSmart() } }
            }, WRAP, WRAP)
        }
    }

    /** The on/off switch of the context: when off the text is translated as it is, with no subject, no rewriting and no AI. */
    private fun setCtxOn(on: Boolean) {
        ctxOn = on; Store.trCtxOn = on; Store.saveState()
        for (b in ctxBodies) b.visibility = if (on) View.VISIBLE else View.GONE
        for (sw in ctxSwitches) if (sw.isChecked != on) sw.isChecked = on
        for (t in ctxStates) t.text = if (on) L("On", "Activé") else L("Off", "Désactivé")
        for (t in ctxOffNotes) t.visibility = if (on) View.GONE else View.VISIBLE
    }

    private fun contextBox(withHint: Boolean): View = a.vbox {
        val state = a.text(if (ctxOn) L("On", "Activé") else L("Off", "Désactivé"), 12.5f, Th.sub, true); ctxStates.add(state)
        val sw = Switch(a).apply {
            isChecked = ctxOn
            val st = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = android.content.res.ColorStateList(st, intArrayOf(0xFFFFFFFF.toInt(), 0xFFB8B4CC.toInt()))
            trackTintList = android.content.res.ColorStateList(st, intArrayOf(Th.accent, Th.line))
            setOnCheckedChangeListener { _, c -> if (busy) { isChecked = ctxOn } else setCtxOn(c) }
        }
        ctxSwitches.add(sw)
        put(a.hbox {
            gravity = Gravity.CENTER_VERTICAL
            put(a.text(L("CONTEXT", "CONTEXTE"), 11f, Th.accent, true).apply { letterSpacing = 0.08f }, 0, WRAP, 1f)
            if (withHint) put(smartBox, WRAP, WRAP)
            put(state, WRAP, WRAP, 0f, 8, 0, 8, 0)
            put(sw, WRAP, WRAP)
        }, MATCH, WRAP, 0f, 2, 0, 2, 6)
        val body = a.vbox { visibility = if (ctxOn) View.VISIBLE else View.GONE }
        ctxBodies.add(body)
        val row = a.hbox(); ctxRows.add(row); fillCtx(row)
        body.put(a.chipScroller(row, 0), MATCH, WRAP, 0f, 0, 0, 0, 8)
        if (withHint) {
            body.put(ctxHint, MATCH, WRAP, 0f, 0, 0, 0, 6)
            body.put(a.text(L("The subject changes the meaning of words: “bourse” is the stock exchange in a law course and a scholarship in education.", "Le sujet change le sens des mots : « bourse » est la Bourse dans un cours de droit et une aide financière en éducation."), 12f, Th.sub).apply { setLineSpacing(0f, 1.15f) }, MATCH, WRAP, 0f, 2, 0, 2, 0)
        } else body.put(a.text(L("Auto reads the subject from the document. Pick one to be sure.", "Auto lit le sujet dans le document. Choisissez-en un pour être sûr."), 12f, Th.sub), MATCH, WRAP, 0f, 2, 0, 2, 0)
        put(body, MATCH, WRAP)
        if (!withHint) put(a.text(L("Turn the switch off to translate literally, with no subject.", "Désactivez l’interrupteur pour traduire littéralement, sans sujet."), 11.5f, Th.sub).apply { visibility = if (ctxOn) View.GONE else View.VISIBLE; ctxOffNotes.add(this) }, MATCH, WRAP, 0f, 2, 0, 2, 0)
    }

    /** If the text is clearly in another language than the one chosen, translate from the language it is in. */
    private fun autoDirection(t: String): String {
        val d = DocText.detect(t) ?: return ""
        if (d == src || Tr.LANGS.none { it.first == d }) return ""
        if (d == dst) { val x = src; src = dst; dst = x } else src = d
        drawLangs()
        return L("This text is in ${Tr.name(d)}: translating ${Tr.name(src)} → ${Tr.name(dst)}.", "Ce texte est en ${Tr.name(d)} : traduction ${Tr.name(src)} → ${Tr.name(dst)}.")
    }

    private fun translateText() {
        if (busy) return
        val raw = input.text.toString().trim()
        if (raw.isBlank()) { a.toast(L("Type or paste some text first.", "Saisissez ou collez d’abord du texte.")); return }
        val t = if (DocText.looksWrapped(raw)) DocText.unwrap(raw) else raw      // a list typed line by line keeps its lines
        val dirNote = autoDirection(t)
        hideKeyboard()
        val s = src; val d = dst
        val on = ctxOn
        val hint = if (on) ctxHint.text.toString().trim() else ""
        val fields = if (on) TrContext.fields(ctxId, t, s, hint) else emptyList()
        val smart = on && Store.trSmart && SmartTr.available(a) && t.length <= SmartTr.MAX_CHARS
        val fr = Store.lang == "fr"
        busy = true; cancelled = false; textBar.setBusy(true); showResult("")
        textStatus.text = (if (dirNote.isNotEmpty()) dirNote + "\n" else "") + (if (smart) L("Translating in context…", "Traduction en contexte…") else L("Preparing the ${Tr.name(s)} → ${Tr.name(d)} models…", "Préparation des modèles ${Tr.name(s)} → ${Tr.name(d)}…"))
        Thread {
            var out: String? = null; var err: String? = null; var badge = ""; var note = ""
            var lastPost = 0L
            if (smart) try {
                val r = SmartTr.translate(a, s, d, t, fields.map { TrContext.label(it, false) }, hint, { destroyed }, { sec -> a.post(Runnable { if (!destroyed) textStatus.text = L("Free limit reached, continuing in $sec s…", "Limite gratuite atteinte, reprise dans $sec s…") }) }) { part ->
                    val now = SystemClock.uptimeMillis()
                    if (part.isNotBlank() && now - lastPost > 100) { lastPost = now; a.post(Runnable { if (!destroyed && busy) { textStatus.text = ""; resultText.text = part; resultText.setTextColor(Th.ink) } }) }
                }
                out = r.text; badge = L("● Smart AI", "● IA intelligente")
                note = (if (r.domain.isNotBlank()) L("Context: ", "Contexte : ") + r.domain else "") + r.notes.joinToString("") { "  ·  $it" }.let { if (r.domain.isBlank()) it.removePrefix("  ·  ") else it }
            } catch (e: Tr.Fail) { if (e.kind == "cancelled") err = failText(e) }
            catch (e: Throwable) { note = L("The AI could not answer right now, so your phone translated.", "L’IA n’a pas pu répondre, votre téléphone a donc traduit.") }
            if (out == null && err == null) {
                val rw = TrContext.rewrite(t, s, fields)
                val eng = Tr.Engine(s, d)
                try {
                    eng.prepare({ destroyed }) { sec -> if (sec >= 2) a.post(Runnable { if (!destroyed) textStatus.text = L("Downloading the language models (about 30 MB each, once)… ${sec}s", "Téléchargement des modèles de langue (environ 30 Mo chacun, une seule fois)… ${sec}s") }) }
                    a.post(Runnable { if (!destroyed) textStatus.text = L("Translating…", "Traduction…") })
                    out = eng.text(rw.text) { destroyed }
                    badge = L("On your phone", "Sur votre téléphone")
                    val ctxNote = TrContext.summary(fields, rw.applied, fr)
                    note = listOf(note, ctxNote).filter { it.isNotBlank() }.joinToString("\n")
                } catch (e: Tr.Fail) { err = failText(e) } catch (e: Throwable) { err = L("The translation failed. Try again.", "La traduction a échoué. Réessayez.") } finally { eng.close() }
            }
            a.post(Runnable {
                busy = false; if (destroyed) return@Runnable
                textBar.setBusy(false)
                if (out != null) { textStatus.text = ""; showResult(out!!, badge, note, d) } else { textStatus.text = err ?: ""; showResult("") }
            })
        }.start()
    }

    private fun failText(e: Tr.Fail) = when (e.kind) {
        "network" -> L("The language model could not be downloaded. Turn on the internet once; after that translation works offline.", "Le modèle de langue n’a pas pu être téléchargé. Activez Internet une fois ; ensuite la traduction fonctionne hors ligne.")
        "cancelled" -> L("Stopped.", "Arrêté.")
        else -> L("The translation failed. Try again.", "La traduction a échoué. Réessayez.")
    }

    // ---------------------------------------------------------------- documents
    private fun buildDoc() {
        docPage.put(a.vbox {
            background = a.rounded(Th.card, 20f, Th.line); setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16))
            put(a.text(L("Translate a whole document", "Traduire un document entier"), 17f, Th.ink, true), MATCH, WRAP, 0f, 0, 0, 0, 6)
            put(a.text(L("PDF, EPUB, MOBI, DOCX or TXT. Headings, paragraphs and lists keep their order. Everything is done on your phone, even a 200-page book; keep Notia open and the screen on.", "PDF, EPUB, MOBI, DOCX ou TXT. Titres, paragraphes et listes gardent leur ordre. Tout se fait sur votre téléphone, même un livre de 200 pages ; gardez Notia ouvert et l’écran allumé."), 13.5f, Th.sub).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
            put(a.pill(L("Choose a document", "Choisir un document")) { chooseFile() }, MATCH, WRAP, 0f, 0, 0, 0, 8)
            put(a.pill(L("From my library", "Depuis ma bibliothèque"), false) { fromLibrary() })
        }, MATCH, WRAP, 0f, 0, 0, 0, 14)
        docPage.put(contextBox(false), MATCH, WRAP, 0f, 0, 0, 0, 14)
        docPage.put(docInfo, MATCH, WRAP)
        panel.put(a.vbox {
            background = a.rounded(Th.card, 20f, Th.line); setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16))
            put(phase, MATCH, WRAP, 0f, 0, 0, 0, 10)
            put(line, MATCH, WRAP, 0f, 0, 0, 0, 4)
            put(indet, MATCH, WRAP)
            put(detail, MATCH, WRAP, 0f, 0, 8, 0, 12)
            put(a.pill(L("Cancel", "Annuler"), false) { cancelled = true; phase.text = L("Stopping…", "Arrêt…") })
        }, MATCH, WRAP, 0f, 0, 0, 0, 14)
        docPage.put(panel, MATCH, WRAP)
        docPage.put(doneBox, MATCH, WRAP)
        drawStaged()
    }

    private fun chooseFile() {
        if (busy) return
        a.pick(arrayOf("application/pdf", "application/epub+zip", "application/x-mobipocket-ebook", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "text/plain", "application/octet-stream", "*/*")) { uri ->
            if (uri == null) return@pick
            stage(uri)
        }
    }

    private fun fromLibrary() {
        if (busy) return
        val books = Store.books.filter { it.kind != "cbz" }
        if (books.isEmpty()) { a.toast(L("Your library has no document to translate yet.", "Votre bibliothèque ne contient pas encore de document à traduire.")); return }
        val s = Sheet(a, L("Choose a book", "Choisir un livre"))
        for (b in books) s.body.put(a.hbox {
            background = a.pressable(Th.card, 14f, Th.line); setPadding(a.dp(16), a.dp(13), a.dp(16), a.dp(13)); isClickable = true
            put(a.text(b.title, 15f, Th.ink, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, 0, WRAP, 1f)
            put(a.text(b.kind.uppercase(), 11f, Th.sub, true), WRAP, WRAP, 0f, 8, 0, 0, 0)
            setOnClickListener { s.dismiss(); stage(android.net.Uri.fromFile(Store.bookFile(b))) }
        }, MATCH, WRAP, 0f, 0, 0, 0, 6)
        s.show()
    }

    private fun dir() = File(a.cacheDir, "tr").apply { mkdirs() }

    private fun stage(uri: android.net.Uri) {
        textStatusDoc(L("Opening the document…", "Ouverture du document…"))
        Thread {
            try {
                val r = Library.stage(a, uri, dir())
                a.post(Runnable { if (destroyed) return@Runnable; staged?.first?.delete(); staged = if (preBook != null) Triple(r.first, r.second, preBook.title) else r; doneBox.visibility = View.GONE; drawStaged() })
            } catch (e: Library.Fail) {
                a.post(Runnable { textStatusDoc(""); a.toast(when (e.code) { "unsupported" -> L("This format cannot be translated. Use PDF, EPUB, MOBI, DOCX or TXT.", "Ce format ne peut pas être traduit. Utilisez PDF, EPUB, MOBI, DOCX ou TXT."); "big" -> L("This file is too large (150 MB maximum).", "Ce fichier est trop volumineux (150 Mo maximum)."); else -> L("This file could not be opened.", "Ce fichier n’a pas pu être ouvert.") }) })
            } catch (e: Throwable) { a.post(Runnable { textStatusDoc(""); a.toast(L("This file could not be opened.", "Ce fichier n’a pas pu être ouvert.")) }) }
        }.start()
    }

    private fun textStatusDoc(t: String) { if (docMode) { docInfo.removeAllViews(); if (t.isNotEmpty()) docInfo.put(a.text(t, 13.5f, Th.sub)) } }

    private fun drawStaged() {
        docInfo.removeAllViews()
        val s = staged ?: return
        docInfo.put(a.vbox {
            background = a.rounded(Th.card, 20f, Th.line); setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16))
            put(a.hbox {
                put(a.icon(R.drawable.ic_doc, Th.accent, 26), a.dp(26), a.dp(26), 0f, 0, 0, 12, 0)
                put(a.vbox {
                    put(a.text(s.third, 15.5f, Th.ink, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                    put(a.text(s.second.uppercase() + "  ·  " + sizeText(s.first.length()), 12.5f, Th.sub), MATCH, WRAP, 0f, 0, 2, 0, 0)
                }, 0, WRAP, 1f)
            }, MATCH, WRAP, 0f, 0, 0, 0, 14)
            put(a.pill(L("Translate  ", "Traduire  ") + Tr.name(src) + " → " + Tr.name(dst)) { runDoc() })
        }, MATCH, WRAP, 0f, 0, 0, 0, 14)
    }

    private fun sizeText(n: Long) = if (n >= 1024 * 1024) String.format("%.1f MB", n / 1048576.0) else (n / 1024).toString() + " KB"

    private fun ckpt(s: Triple<File, String, String>): File = File(dir(), "ck_" + (s.third + s.first.length() + src + dst + (if (ctxOn) ctxId + ctxHint.text else "off")).hashCode().toString(16) + ".part")
    private fun esc(t: String) = t.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")
    private fun unesc(t: String): String { val sb = StringBuilder(); var i = 0; while (i < t.length) { val c = t[i]; if (c == '\\' && i + 1 < t.length) { i++; sb.append(when (t[i]) { 'n' -> '\n'; 't' -> '\t'; else -> t[i] }) } else sb.append(c); i++ }; return sb.toString() }

    private fun runDoc() {
        val s = staged ?: return
        if (busy) return
        busy = true; cancelled = false; doneBox.visibility = View.GONE; panel.visibility = View.VISIBLE
        a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val title = L("Translating", "Traduction en cours")
        KeepAlive.start(a, title, s.third, -1)
        phase.text = L("Reading the document…", "Lecture du document…"); detail.text = ""; line.fraction = 0f; line.visibility = View.GONE; indet.setBusy(true)
        val from = src; val to = dst; val ctx = ctxId; val ctxActive = ctxOn; val ctxHintText = if (ctxOn) ctxHint.text.toString().trim() else ""
        Thread {
            var html: String? = null; var partHtmls: List<String> = emptyList(); var noteTitle = ""; var err: String? = null; var words = 0; var skipped = 0
            val eng = Tr.Engine(from, to)
            try {
                val blocks = DocExtract.read(a, s.first, s.second, { i, n -> if (i % 5 == 0 || i == n) a.post(Runnable { if (!destroyed) detail.text = L("Reading page $i of $n…", "Lecture de la page $i sur $n…") }) }, { cancelled || destroyed })
                if (blocks.none { it.translatable }) throw IllegalStateException("empty")
                // the subject of the whole document decides what its ambiguous words mean
                val sample = StringBuilder(); for (b in blocks) { if (b.translatable) { sample.append(b.text).append('\n'); if (sample.length > 8000) break } }
                val fields = if (ctxActive) TrContext.fields(ctx, sample.toString(), from, ctxHintText) else emptyList()
                fun prep(t: String) = TrContext.rewrite(t, from, fields).text
                a.post(Runnable { if (!destroyed) { phase.text = L("Preparing the language models…", "Préparation des modèles de langue…"); detail.text = "" } })
                eng.prepare({ cancelled || destroyed }) { sec -> if (sec >= 2) a.post(Runnable { if (!destroyed) detail.text = L("Downloading the models (about 30 MB each, once)… ${sec}s", "Téléchargement des modèles (environ 30 Mo chacun, une fois)… ${sec}s") }) }

                // earlier progress of this very translation
                val ck = ckpt(s); val done = HashMap<Int, String>()
                try { if (ck.exists()) ck.forEachLine { l -> val k = l.indexOf('\t'); if (k > 0) l.substring(0, k).toIntOrNull()?.let { done[it] = unesc(l.substring(k + 1)) } } } catch (e: Throwable) {}
                val total = blocks.sumOf { if (it.translatable) it.text.length.toLong() else 0L }.coerceAtLeast(1L)
                val texts = arrayOfNulls<String>(blocks.size)
                val doneChars = java.util.concurrent.atomic.AtomicLong(0); val freshChars = java.util.concurrent.atomic.AtomicLong(0)
                val doneBlocks = java.util.concurrent.atomic.AtomicInteger(0); val skippedN = java.util.concurrent.atomic.AtomicInteger(0)
                val stop = java.util.concurrent.atomic.AtomicBoolean(false)
                var fatal: Tr.Fail? = null
                val t0 = SystemClock.uptimeMillis()
                val out = try { ck.bufferedWriter().also { w -> done.forEach { (i, t) -> w.write("$i\t${esc(t)}\n") }; w.flush() } } catch (e: Throwable) { null }

                // what is left to do: paragraphs without letters and paragraphs finished earlier are settled at once
                val todo = ArrayList<Int>()
                for ((i, b) in blocks.withIndex()) {
                    if (!b.translatable) { texts[i] = b.text; doneBlocks.incrementAndGet(); continue }
                    words += b.text.split(' ').size
                    val prev = done[i]
                    if (prev != null) { texts[i] = prev; doneChars.addAndGet(b.text.length.toLong()); doneBlocks.incrementAndGet() } else todo.add(i)
                }
                // neighbouring short paragraphs travel together in one call to the translator
                val batches = ArrayList<IntArray>(); var cur = ArrayList<Int>(); var curLen = 0
                fun closeBatch() { if (cur.isNotEmpty()) { batches.add(cur.toIntArray()); cur = ArrayList(); curLen = 0 } }
                for (i in todo) {
                    val len = blocks[i].text.length
                    if (blocks[i].text.contains('\n') || len > 900) { closeBatch(); batches.add(intArrayOf(i)); continue }
                    if (cur.isNotEmpty() && (curLen + len > 1100 || cur.size >= 12)) closeBatch()
                    cur.add(i); curLen += len + 1
                }
                closeBatch()

                // two translators side by side when the phone has the memory for it
                val memClass = (a.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).memoryClass
                val mi = android.app.ActivityManager.MemoryInfo().also { (a.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(it) }
                val roomy = mi.totalMem >= 5_500_000_000L && android.os.Build.VERSION.SDK_INT >= 29
                val workers = if (batches.size >= 4 && roomy && memClass >= 256 && Runtime.getRuntime().availableProcessors() >= 6) 2 else 1
                val shared = Tr.newCache()
                val next = java.util.concurrent.atomic.AtomicInteger(0)
                val lock = Any()
                a.post(Runnable { if (!destroyed) { phase.text = L("Translating…", "Traduction…"); indet.setBusy(false); line.visibility = View.VISIBLE } })
                val threads = (0 until workers).map { w ->
                    Thread {
                        val e2 = if (w == 0) eng else Tr.Engine(from, to, shared)
                        try {
                            if (w != 0) e2.prepare({ stop.get() }) {}
                            while (!stop.get()) {
                                val k = next.getAndIncrement(); if (k >= batches.size) break
                                val ids = batches[k]
                                val res: List<String> = try {
                                    if (ids.size == 1) listOf(e2.text(prep(blocks[ids[0]].text)) { stop.get() }) else e2.batch(ids.map { prep(blocks[it].text) }) { stop.get() }
                                } catch (e: Tr.Fail) {
                                    if (e.kind == "cancelled") break
                                    skippedN.addAndGet(ids.size); ids.map { blocks[it].text }          // a stubborn paragraph stays as it was instead of ending the job
                                }
                                synchronized(lock) {
                                    for ((j, i) in ids.withIndex()) { texts[i] = res[j]; try { out?.write("$i\t${esc(res[j])}\n") } catch (e: Throwable) {} }
                                }
                                var c = 0L; for (i in ids) c += blocks[i].text.length
                                doneChars.addAndGet(c); freshChars.addAndGet(c); doneBlocks.addAndGet(ids.size)
                            }
                        } catch (e: Tr.Fail) { if (e.kind != "cancelled") { synchronized(lock) { if (fatal == null) fatal = e }; stop.set(true) } }
                        catch (e: Throwable) { synchronized(lock) { if (fatal == null) fatal = Tr.Fail("other", e.message ?: "") }; stop.set(true) }
                        finally { if (w != 0) e2.close() }
                    }.also { it.start() }
                }
                var last = 0L
                while (threads.any { it.isAlive }) {
                    try { Thread.sleep(250) } catch (e: InterruptedException) {}
                    if (cancelled || destroyed) stop.set(true)
                    val now = SystemClock.uptimeMillis()
                    if (now - last > 600) {
                        last = now; try { synchronized(lock) { out?.flush() } } catch (e: Throwable) {}
                        val dc = doneChars.get(); val frac = dc.toFloat() / total
                        val rate = freshChars.get() * 1000f / Math.max(1L, now - t0)
                        val etaS = if (freshChars.get() > 1500 && rate > 20f) ((total - dc) / rate).toInt() else -1
                        val pct = (frac * 100).toInt(); val idx = doneBlocks.get()
                        a.post(Runnable { if (!destroyed) {
                            line.fraction = frac
                            detail.text = L("$pct %  ·  paragraph $idx of ${blocks.size}", "$pct %  ·  paragraphe $idx sur ${blocks.size}") + (if (etaS >= 0) "  ·  " + L("about ${etaText(etaS)} left", "environ ${etaText(etaS)} restantes") else "")
                        } })
                        KeepAlive.update(a, title, s.third + " · " + pct + " %", pct)
                    }
                }
                for (t in threads) try { t.join() } catch (e: InterruptedException) {}
                if (cancelled || destroyed) throw Tr.Fail("cancelled", "cancelled")
                fatal?.let { throw it }
                skipped = skippedN.get()
                val texts2 = ArrayList<String>(blocks.size)
                for ((i, b) in blocks.withIndex()) texts2.add(texts[i] ?: b.text)
                try { out?.close() } catch (e: Throwable) {}
                a.post(Runnable { if (!destroyed) { phase.text = L("Building the document…", "Construction du document…"); line.fraction = 1f; detail.text = "" } })
                html = DocText.toHtml(blocks, texts2)               // the whole document, for the PDF
                partHtmls = DocText.parts(blocks, texts2)           // and notes of a comfortable size
                noteTitle = (s.third.substringBeforeLast('.', s.third) + " (" + to.uppercase() + ")").take(100)
                try { ck.delete() } catch (e: Throwable) {}
            } catch (e: Tr.Fail) { err = failText(e) }
            catch (e: Ocr.Unavailable) { err = L("Text recognition is not ready for scanned pages (turn the internet on once).", "La reconnaissance du texte n’est pas prête pour les pages scannées (activez Internet une fois).") }
            catch (e: OutOfMemoryError) { err = L("This document is too large for the phone’s memory. Split it into parts and try again.", "Ce document est trop volumineux pour la mémoire du téléphone. Découpez-le en parties et réessayez.") }
            catch (e: IllegalStateException) { err = L("No text was found in this document (a scan with unreadable text?).", "Aucun texte trouvé dans ce document (scan illisible ?).") }
            catch (e: Throwable) { err = L("The document could not be translated. Try again: your progress is kept.", "Le document n’a pas pu être traduit. Réessayez : votre progression est conservée.") }
            finally { eng.close(); KeepAlive.stop(a) }
            val h = html; val parts = partHtmls; val w = words; val sk = skipped; val nt = noteTitle
            a.post(Runnable {
                busy = false; a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                // the notes are made here, on the main thread: the store is not safe to change from the worker.
                // A long document becomes several notes ("part 3/8") so that each one opens and exports easily.
                val made = ArrayList<Note>()
                if (h != null) try {
                    val cat = Store.cats.firstOrNull { it.name == "Translations" || it.name == "Traductions" } ?: Store.addCat(L("Translations", "Traductions"))
                    for ((i, ph) in parts.ifEmpty { listOf(h) }.withIndex()) {
                        val n = NoteMaker.create(if (parts.size > 1) "$nt · ${i + 1}/${parts.size}" else nt, ph)
                        n.cat = cat.id; Store.touch(n); made.add(n)
                    }
                    Store.flush(); Store.changed()
                    resultHtml = h; resultTitle = nt
                } catch (e: Throwable) { made.clear(); err = L("The translation is done but could not be saved. Try again: your progress is kept.", "La traduction est terminée mais n’a pas pu être enregistrée. Réessayez : votre progression est conservée.") }
                if (destroyed) return@Runnable
                indet.setBusy(false); panel.visibility = View.GONE
                if (made.isNotEmpty()) { resultNote = made[0]; showDone(made, w, sk) } else if (err != null) a.toast(err!!)
            })
        }.start()
    }

    private fun etaText(s: Int) = if (s >= 3600) (s / 3600).toString() + " h " + (s % 3600 / 60) + " min" else if (s >= 90) (s / 60).toString() + " min" else "$s s"

    private var resultHtml: String? = null
    private var resultTitle = ""

    private fun showDone(notes: List<Note>, words: Int, skipped: Int) {
        val n = notes[0]
        doneBox.removeAllViews(); doneBox.visibility = View.VISIBLE
        doneBox.put(a.vbox {
            background = a.rounded(Th.card, 20f, Th.line); setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16))
            put(a.hbox {
                put(a.icon(R.drawable.ic_check_circle, Th.accent, 26), a.dp(26), a.dp(26), 0f, 0, 0, 10, 0)
                put(a.text(L("Translation finished", "Traduction terminée"), 17f, Th.ink, true), 0, WRAP, 1f)
            }, MATCH, WRAP, 0f, 0, 0, 0, 6)
            val where = if (notes.size > 1) L("Saved as ${notes.size} notes in “Translations” (one per part, so each opens and exports quickly): ${resultTitle}. About $words words.", "Enregistré en ${notes.size} notes dans « Traductions » (une par partie, pour qu’elles s’ouvrent et s’exportent vite) : ${resultTitle}. Environ $words mots.")
                else L("Saved as a separate note in “Translations”: ${n.title}. About $words words.", "Enregistré comme note séparée dans « Traductions » : ${n.title}. Environ $words mots.")
            put(a.text(where + (if (skipped > 0) "\n" + L("$skipped paragraph(s) could not be translated and were kept as they were.", "$skipped paragraphe(s) n’ont pas pu être traduits et sont restés tels quels.") else ""), 13.5f, Th.sub).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
            put(a.pill(if (notes.size > 1) L("Open part 1", "Ouvrir la partie 1") else L("Open the note", "Ouvrir la note")) { a.push(EditorScreen(a, n.id)) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
            put(a.pill(L("Read as PDF in my library", "Lire en PDF dans ma bibliothèque"), false) { savePdf(2) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
            put(a.pill(L("Save as PDF", "Enregistrer en PDF"), false) { savePdf(0) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
            put(a.pill(L("Share as PDF", "Partager en PDF"), false) { savePdf(1) })
        }, MATCH, WRAP, 0f, 0, 0, 0, 12)
    }

    private var pdfBusy = false

    /**
     * [mode] 0 save in Documents/Notia, 1 share, 2 add to the library. The PDF is built from the whole translation in a helper process:
     * even a 400-page document cannot take Notia down, and if the helper ever fails you get a message and nothing else happens.
     */
    private fun savePdf(mode: Int) {
        val html = resultHtml ?: return
        if (pdfBusy) { a.toast(L("The PDF is already being built…", "Le PDF est déjà en cours de création…")); return }
        pdfBusy = true
        a.toast(L("Building the PDF… a long document can take a minute.", "Création du PDF… un long document peut prendre une minute."))
        a.requestStorage { ok ->
            PdfJob.make(a, resultTitle, html) { file, why ->
                if (file == null) { pdfBusy = false; a.toast(L("The PDF could not be created ($why). Try again after closing other apps.", "Le PDF n’a pas pu être créé ($why). Réessayez après avoir fermé d’autres applications.")); return@make }
                when (mode) {
                    1 -> { pdfBusy = false; Exporter.shareFile(a, file, Exporter.MIME_PDF) }
                    2 -> Thread {
                        var msg: String
                        try { val b = Library.import(a, android.net.Uri.fromFile(file)); msg = L("Added to your library as a PDF.", "Ajouté à votre bibliothèque en PDF.") } catch (e: Throwable) { msg = L("The PDF was built but could not be added to the library.", "Le PDF a été créé mais n’a pas pu être ajouté à la bibliothèque.") }
                        a.post(Runnable { pdfBusy = false; a.toast(msg) })
                    }.start()
                    else -> Thread {
                        val where = if (ok) try { ScanStore.save(a, file) } catch (e: Throwable) { null } else null
                        a.post(Runnable { pdfBusy = false; a.toast(if (where != null) L("PDF saved in Documents/Notia.", "PDF enregistré dans Documents/Notia.") else L("The PDF could not be saved to your storage. Use “Read as PDF in my library” or Share.", "Le PDF n’a pas pu être enregistré sur votre stockage. Utilisez « Lire en PDF dans ma bibliothèque » ou Partager.")) })
                    }.start()
                }
            }
        }
    }

    // ---------------------------------------------------------------- leaving
    private fun leave() { if (!onBack()) a.pop() }

    override fun onBack(): Boolean {
        if (!busy) return false
        a.confirm(L("Stop the translation?", "Arrêter la traduction ?"), L("Your progress is kept: starting again resumes where it stopped.", "Votre progression est conservée : relancer reprend là où elle s’est arrêtée."), L("Stop", "Arrêter")) { cancelled = true; a.pop() }
        return true
    }

    override fun view(): View = root
    override fun onDestroy() {
        destroyed = true; cancelled = true; try { speaker?.shutdown() } catch (e: Throwable) {}; textBar.setBusy(false); indet.setBusy(false); ui.removeCallbacksAndMessages(null)
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try { staged?.first?.delete() } catch (e: Throwable) {}
    }
}

/** The language models stored on the phone: see them, download one in advance, or free the space. */
object TranslateUi {
    fun modelsSheet(a: MainActivity) {
        val s = Sheet(a, L("Offline language models", "Modèles de langue hors ligne"))
        s.body.put(a.text(L("Each language is about 30 MB, downloaded once by Google Play services. After that, translation works without internet.", "Chaque langue pèse environ 30 Mo, téléchargée une fois par les services Google Play. Ensuite, la traduction fonctionne sans Internet."), 13.5f, Th.sub).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        val bar = BusyBar(a, Th.accent).also { it.setBusy(true) }
        s.body.put(bar, MATCH, WRAP, 0f, 0, 0, 0, 8)
        val list = a.vbox()
        s.body.put(list, MATCH, WRAP)
        s.setOnDismissListener { bar.setBusy(false) }
        lateinit var load: () -> Unit
        load = {
            bar.setBusy(true)
            Thread {
                val have = Tr.downloaded()
                a.post(Runnable {
                    bar.setBusy(false); list.removeAllViews()
                    for ((code, _, _) in Tr.LANGS) {
                        val on = code in have
                        list.put(a.hbox {
                            gravity = Gravity.CENTER_VERTICAL
                            background = a.rounded(Th.card, 14f, Th.line); setPadding(a.dp(16), a.dp(10), a.dp(8), a.dp(10))
                            put(a.text(Tr.name(code), 15.5f, Th.ink, true), 0, WRAP, 1f)
                            put(a.text(if (on) L("Delete", "Supprimer") else L("Download", "Télécharger"), 13.5f, if (on) Th.sub else Th.accent, true).apply {
                                setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10)); isClickable = true
                                setOnClickListener {
                                    text = L("Please wait…", "Patientez…"); isClickable = false; bar.setBusy(true)
                                    Thread {
                                        var failed = false
                                        try { if (on) Tr.delete(code) else Tr.download(code) } catch (e: Throwable) { failed = true }
                                        a.post(Runnable { if (failed) a.toast(L("Download failed. Check the internet connection.", "Échec du téléchargement. Vérifiez la connexion Internet.")); if (s.isShowing) load() })
                                    }.start()
                                }
                            })
                        }, MATCH, WRAP, 0f, 0, 0, 0, 6)
                    }
                })
            }.start()
        }
        load(); s.show()
    }
}
