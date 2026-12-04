package com.notia.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.notia.mobile.MainActivity
import com.notia.mobile.R
import com.notia.mobile.core.DocText
import com.notia.mobile.doc.Images
import com.notia.mobile.sys.Ocr
import java.util.concurrent.Executors

/** Draws the frozen picture and the text lines Notia Lens found; tap or drag over lines to select them. */
class LensOverlay(private val a: MainActivity) : View(a) {
    var lines: List<Ocr.Line> = emptyList()
    var selected = HashSet<Int>()
    var frozen: Bitmap? = null
    var selectable = false
    var onSelection: (() -> Unit)? = null
    private val dest = RectF()
    private val fillSel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (Th.accent and 0x00FFFFFF) or 0x66000000 }
    private val strokeSel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Th.accent; style = Paint.Style.STROKE; strokeWidth = a.dpf(2f) }
    private val strokeLive = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = a.dpf(1.4f) }
    private val fillLive = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22FFFFFF }
    private val fillOff = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
    private var mode = true            // true = the drag selects, false = it deselects

    /** Where the picture is drawn: the whole view for the camera, a fitted rectangle for a photo. */
    private fun place() {
        val f = frozen
        if (f == null || f.width == 0) { dest.set(0f, 0f, width.toFloat(), height.toFloat()); return }
        val k = Math.min(width.toFloat() / f.width, height.toFloat() / f.height)
        val w = f.width * k; val h = f.height * k
        dest.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
    }

    private fun box(l: Ocr.Line) = RectF(dest.left + l.l * dest.width(), dest.top + l.t * dest.height(), dest.left + l.r * dest.width(), dest.top + l.b * dest.height()).also { it.inset(-a.dpf(3f), -a.dpf(2f)) }

    override fun onDraw(c: Canvas) {
        place()
        frozen?.let { c.drawBitmap(it, null, dest, null) }
        val rad = a.dpf(6f)
        for ((i, l) in lines.withIndex()) {
            val r = box(l)
            if (selectable) {
                if (i in selected) { c.drawRoundRect(r, rad, rad, fillSel); c.drawRoundRect(r, rad, rad, strokeSel) } else { c.drawRoundRect(r, rad, rad, fillOff); c.drawRoundRect(r, rad, rad, strokeLive) }
            } else { c.drawRoundRect(r, rad, rad, fillLive); c.drawRoundRect(r, rad, rad, strokeLive) }
        }
    }

    private fun hit(x: Float, y: Float): Int {
        var best = -1; var bestD = Float.MAX_VALUE
        for ((i, l) in lines.withIndex()) {
            val r = box(l); r.inset(-a.dpf(6f), -a.dpf(5f))
            if (r.contains(x, y)) { val d = Math.abs(r.centerY() - y); if (d < bestD) { bestD = d; best = i } }
        }
        return best
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!selectable) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); val i = hit(e.x, e.y); if (i >= 0) { mode = i !in selected; apply(i) }; return true }
            MotionEvent.ACTION_MOVE -> { val i = hit(e.x, e.y); if (i >= 0) apply(i); return true }
            MotionEvent.ACTION_UP -> { performClick(); return true }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private fun apply(i: Int) { if (if (mode) selected.add(i) else selected.remove(i)) { invalidate(); onSelection?.invoke() } }
}

/**
 * Notia Lens: point the camera at printed or written text, tap the shutter, then select the text you want and copy it, translate it
 * or save it as a note, like Google Lens. Everything is read on the phone. A photo from the gallery works the same way.
 */
class LensScreen(private val a: MainActivity, private val fromGallery: Boolean = false, private val onInsert: ((String) -> Unit)? = null) : Screen() {
    private val root = FrameLayout(a).apply { setBackgroundColor(Color.BLACK) }
    private val stage = FrameLayout(a)
    private val tv = TextureView(a)
    private val overlay = LensOverlay(a)
    private val hint = a.text("", 13.5f, Color.WHITE, true).apply { gravity = Gravity.CENTER; background = a.rounded(0x99000000.toInt(), 16f); setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8)) }
    private val bar = a.hbox { gravity = Gravity.CENTER }
    private val shutter = FrameLayout(a)
    private val permCard = a.vbox { visibility = View.GONE }
    private val ui = Handler(Looper.getMainLooper())
    private val ocrIo = Executors.newSingleThreadExecutor()
    private var camThread: HandlerThread? = null
    private var camHandler: Handler? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewW = 4; private var previewH = 3
    private var torch = false
    private var frozen = false
    private var ocrBusy = false
    private var closed = false
    private var notified = false
    private var camStarted = false
    private val flashBtn = a.iconBtn(R.drawable.ic_flash, L("Flash", "Lampe"), Color.WHITE) { toggleTorch() }

    private val liveLoop = object : Runnable {
        override fun run() {
            if (closed) return
            if (!frozen && camera != null && !ocrBusy && tv.isAvailable) grabLive()
            ui.postDelayed(this, 800)
        }
    }

    init {
        stage.addView(tv, FrameLayout.LayoutParams(MATCH, MATCH))
        stage.addView(overlay, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(stage, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
        overlay.onSelection = { refreshBar() }

        val top = a.hbox {
            gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(8), a.dp(10), a.dp(8), a.dp(8))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xAA000000.toInt(), 0))
            put(a.iconBtn(R.drawable.ic_back, L("Back", "Retour"), Color.WHITE) { a.pop() })
            put(a.text("Notia Lens", 17f, Color.WHITE, true), 0, WRAP, 1f, 4, 0, 0, 0)
            put(flashBtn, a.dp(44), a.dp(44))
            put(a.iconBtn(R.drawable.ic_image, L("Photo from the gallery", "Photo de la galerie"), Color.WHITE) { gallery() }, a.dp(44), a.dp(44))
        }
        root.addView(top, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        shutter.apply {
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Color.WHITE); setStroke(a.dp(4), 0x66FFFFFF) }
            isClickable = true; contentDescription = L("Capture text", "Capturer le texte"); setOnClickListener { capture() }
        }
        val bottom = a.vbox {
            gravity = Gravity.CENTER_HORIZONTAL; setPadding(a.dp(14), a.dp(30), a.dp(14), a.dp(22))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xCC000000.toInt(), 0))
            put(hint, WRAP, WRAP, 0f, 0, 0, 0, 14)
            put(bar, MATCH, WRAP)
        }
        root.addView(bottom, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))

        permCard.apply {
            gravity = Gravity.CENTER; setPadding(a.dp(32), 0, a.dp(32), 0)
            put(a.icon(R.drawable.ic_lens, Color.WHITE, 44), a.dp(44), a.dp(44), 0f, 0, 0, 0, 14)
            put(a.text(L("Camera access is needed to read text live.", "L’accès à l’appareil photo est nécessaire pour lire le texte en direct."), 15f, Color.WHITE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 16)
            put(a.pill(L("Allow the camera", "Autoriser l’appareil photo")) { askCamera() }, MATCH, WRAP, 0f, 0, 0, 0, 10)
            put(a.pill(L("Choose a photo instead", "Choisir une photo"), false) { gallery() }, MATCH, WRAP)
        }
        root.addView(permCard, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
        liveState()
        if (fromGallery) a.post(Runnable { gallery() })
    }

    // ---------------------------------------------------------------- camera
    private fun askCamera() {
        a.requestCamera { ok ->
            if (ok) { permCard.visibility = View.GONE; startCamera() }
            else { permCard.visibility = View.VISIBLE; a.toast(L("Allow the camera in the app settings, or choose a photo.", "Autorisez l’appareil photo dans les réglages de l’app, ou choisissez une photo.")); try { a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.packageName))) } catch (e: Exception) {} }
        }
    }

    private fun startCamera() {
        if (closed || frozen || camera != null || camStarted) return
        if (a.checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) { permCard.visibility = View.VISIBLE; return }
        camStarted = true
        if (camThread == null) { camThread = HandlerThread("lens").also { it.start() }; camHandler = Handler(camThread!!.looper) }
        try {
            val mgr = a.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = mgr.cameraIdList.firstOrNull { mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: mgr.cameraIdList.firstOrNull() ?: throw IllegalStateException("none")
            val ch = mgr.getCameraCharacteristics(id)
            val sizes = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java) ?: throw IllegalStateException("sizes")
            // about 4:3 and at most 2.2 megapixels: sharp enough for small print, light enough to stay smooth
            val pick = sizes.filter { it.width * it.height <= 2_300_000 && Math.abs(it.width.toFloat() / it.height - 4f / 3f) < 0.06f }.maxByOrNull { it.width * it.height }
                ?: sizes.filter { it.width * it.height <= 2_300_000 }.maxByOrNull { it.width * it.height } ?: sizes.first()
            val turned = (ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90) % 180 == 90
            previewW = if (turned) pick.height else pick.width; previewH = if (turned) pick.width else pick.height
            fitStage()
            val open = {
                try {
                    mgr.openCamera(id, object : CameraDevice.StateCallback() {
                        override fun onOpened(c: CameraDevice) { if (closed || frozen) { c.close(); camStarted = false; return }; camera = c; ui.post { preview(c, pick.width, pick.height) } }
                        override fun onDisconnected(c: CameraDevice) { c.close(); camera = null; session = null; camStarted = false }
                        override fun onError(c: CameraDevice, e: Int) { c.close(); camera = null; session = null; camStarted = false; ui.post { cameraProblem() } }
                    }, camHandler)
                } catch (e: SecurityException) { camStarted = false; permCard.visibility = View.VISIBLE } catch (e: Exception) { camStarted = false; cameraProblem() }
            }
            if (tv.isAvailable) open() else tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { open() }
                override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(s: SurfaceTexture) = true
                override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
            }
        } catch (e: Exception) { camStarted = false; cameraProblem() }
    }

    private fun cameraProblem() { hint.text = L("The camera could not be opened. Choose a photo instead.", "L’appareil photo n’a pas pu s’ouvrir. Choisissez plutôt une photo."); permCard.visibility = View.GONE }

    /** Sizes the picture area to the camera's shape, so what is drawn on top lines up with what the camera sees. */
    private fun fitStage() {
        root.post {
            val w = root.width; val h = root.height; if (w == 0 || h == 0) return@post
            var tw = w; var th = (w * previewH.toFloat() / previewW).toInt()
            if (th > h) { th = h; tw = (h * previewW.toFloat() / previewH).toInt() }
            stage.layoutParams = FrameLayout.LayoutParams(tw, th, Gravity.CENTER)
        }
    }

    @Suppress("DEPRECATION")
    private fun preview(c: CameraDevice, w: Int, h: Int) {
        try {
            val tex = tv.surfaceTexture ?: return
            tex.setDefaultBufferSize(w, h)
            val surface = Surface(tex)
            val req = c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.FLASH_MODE, if (torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
            }
            c.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) { if (closed || camera !== c) return; session = s; try { s.setRepeatingRequest(req.build(), null, camHandler) } catch (e: Exception) {} }
                override fun onConfigureFailed(s: CameraCaptureSession) { ui.post { cameraProblem() } }
            }, camHandler)
        } catch (e: Exception) { cameraProblem() }
    }

    private fun toggleTorch() {
        torch = !torch
        flashBtn.alpha = if (torch) 1f else 0.7f
        val c = camera ?: return; val s = session ?: return; val tex = tv.surfaceTexture ?: return
        try {
            val req = c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(Surface(tex)); set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.FLASH_MODE, if (torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
            }
            s.setRepeatingRequest(req.build(), null, camHandler)
        } catch (e: Exception) { a.toast(L("This phone has no flash.", "Ce téléphone n’a pas de lampe.")) }
    }

    private fun closeCamera() {
        camStarted = false
        try { session?.close() } catch (e: Exception) {}; session = null
        try { camera?.close() } catch (e: Exception) {}; camera = null
    }

    // ---------------------------------------------------------------- reading
    private fun grabLive() {
        val w = tv.width; val h = tv.height; if (w < 10 || h < 10) return
        val k = 1100f / Math.max(w, h)
        val bmp = try { tv.getBitmap(Math.max(1, (w * k).toInt()), Math.max(1, (h * k).toInt())) } catch (e: Throwable) { null } ?: return
        ocrBusy = true
        ocrIo.execute {
            var res: List<Ocr.Line>? = null; var unavailable = false
            try { res = Ocr.lines(bmp) } catch (e: Ocr.Unavailable) { unavailable = true } catch (e: Throwable) {}
            bmp.recycle()
            ui.post {
                ocrBusy = false
                if (closed || frozen) return@post
                if (unavailable) { if (!notified) { notified = true; hint.text = L("Text recognition is downloading… keep the internet on for a moment.", "La reconnaissance du texte se télécharge… gardez Internet un instant.") } }
                else if (res != null) { overlay.lines = res; overlay.selected = HashSet(); overlay.invalidate(); hint.text = if (res.isEmpty()) L("Point the camera at some text", "Pointez l’appareil vers du texte") else L("Text found. Tap the button to select it.", "Texte détecté. Touchez le bouton pour le sélectionner.") }
            }
        }
    }

    private fun capture() {
        if (frozen) return
        val w = tv.width; val h = tv.height
        val bmp = try { tv.getBitmap(w, h) } catch (e: Throwable) { null }
        if (bmp == null) { a.toast(L("Nothing to capture yet.", "Rien à capturer pour l’instant.")); return }
        freeze(bmp)
    }

    private fun gallery() { a.pickImages { l -> val u = l.firstOrNull() ?: return@pickImages; load(u) } }

    private fun load(u: Uri) {
        hint.text = L("Reading the photo…", "Lecture de la photo…")
        Thread {
            try { val b = Images.load(a, u, 2200); a.post(Runnable { if (!closed) freeze(b) }) }
            catch (e: Throwable) { a.post(Runnable { a.toast(L("Could not open this photo.", "Impossible d’ouvrir cette photo.")) }) }
        }.start()
    }

    /** Freezes [bmp] on screen and reads it: from then on the text is selectable. */
    private fun freeze(bmp: Bitmap) {
        frozen = true; closeCamera(); tv.visibility = View.INVISIBLE
        stage.layoutParams = FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER)
        overlay.frozen = bmp; overlay.lines = emptyList(); overlay.selected = HashSet(); overlay.selectable = false; overlay.invalidate()
        hint.text = L("Reading the text…", "Lecture du texte…")
        refreshBar()
        ocrIo.execute {
            var res: List<Ocr.Line> = emptyList(); var unavailable = false
            try { res = Ocr.lines(bmp) } catch (e: Ocr.Unavailable) { unavailable = true } catch (e: Throwable) {}
            ui.post {
                if (closed) return@post
                overlay.lines = res; overlay.selectable = true; overlay.invalidate()
                hint.text = when { unavailable -> L("Text recognition is not ready (turn the internet on once).", "La reconnaissance du texte n’est pas prête (activez Internet une fois).")
                    res.isEmpty() -> L("No text found. Try again closer, with more light.", "Aucun texte trouvé. Réessayez de plus près, avec plus de lumière.")
                    else -> L("Tap or drag over the text to select it", "Touchez ou glissez sur le texte pour le sélectionner") }
                refreshBar()
            }
        }
    }

    private fun retake() {
        frozen = false; overlay.frozen = null; overlay.lines = emptyList(); overlay.selected = HashSet(); overlay.selectable = false; overlay.invalidate()
        tv.visibility = View.VISIBLE; fitStage(); liveState(); startCamera()
    }

    // ---------------------------------------------------------------- actions
    private fun chosen(): List<Ocr.Line> = if (overlay.selected.isEmpty()) overlay.lines else overlay.lines.filterIndexed { i, _ -> i in overlay.selected }
    private fun chosenText() = Ocr.join(chosen())

    private fun liveState() {
        bar.removeAllViews()
        bar.put(shutter, a.dp(72), a.dp(72))
        hint.text = L("Point the camera at some text", "Pointez l’appareil vers du texte")
    }

    private fun refreshBar() {
        if (!frozen) return
        bar.removeAllViews()
        val has = overlay.lines.isNotEmpty()
        fun btn(res: Int, label: String, f: () -> Unit) = a.vbox {
            gravity = Gravity.CENTER; setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8)); isClickable = true; setOnClickListener { f() }
            background = a.rounded(0x33FFFFFF, 16f)
            put(a.icon(res, Color.WHITE, 22), a.dp(22), a.dp(22), 0f, 0, 0, 0, 3)
            put(a.text(label, 11.5f, Color.WHITE, true).apply { gravity = Gravity.CENTER; maxLines = 1 })
        }
        bar.put(btn(R.drawable.ic_close, L("Retake", "Refaire")) { retake() }, 0, WRAP, 1f, 0, 0, 6, 0)
        if (has) {
            val all = overlay.selected.size == overlay.lines.size
            bar.put(btn(R.drawable.ic_check, if (all) L("Clear", "Aucun") else L("Select all", "Tout")) { overlay.selected = if (all) HashSet() else HashSet<Int>().apply { addAll(overlay.lines.indices) }; overlay.invalidate(); refreshBar() }, 0, WRAP, 1f, 0, 0, 6, 0)
            bar.put(btn(R.drawable.ic_copy, L("Copy", "Copier")) { copy() }, 0, WRAP, 1f, 0, 0, 6, 0)
            bar.put(btn(R.drawable.ic_translate, L("Translate", "Traduire")) { translate() }, 0, WRAP, 1f, 0, 0, 6, 0)
            bar.put(btn(R.drawable.ic_doc, if (onInsert != null) L("Insert", "Insérer") else L("Note", "Note")) { note() }, 0, WRAP, 1f)
        }
    }

    private fun copy() {
        val t = chosenText(); if (t.isBlank()) return
        (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notia", t))
        a.toast(L("Text copied.", "Texte copié."))
    }

    private fun translate() {
        val t = chosenText(); if (t.isBlank()) return
        a.push(TranslateScreen(a, DocText.unwrap(t)))
    }

    private fun note() {
        val t = chosenText(); if (t.isBlank()) return
        if (onInsert != null) { a.pop(); onInsert.invoke(t); return }
        val n = NoteMaker.create(L("Scanned text", "Texte scanné") + " " + com.notia.mobile.core.fmtDate(System.currentTimeMillis()), NoteMaker.htmlOfText(t))
        a.toast(L("Saved as a note.", "Enregistré comme note."))
        a.push(EditorScreen(a, n.id))
    }

    // ---------------------------------------------------------------- lifecycle
    override fun view(): View = root
    override fun onShow() { if (!frozen) { liveState(); askCameraQuiet() } }
    override fun onHide() { closeCamera() }
    override fun onAppPause() { closeCamera() }
    override fun onAppResume() { if (!frozen && !closed) askCameraQuiet() }

    private fun askCameraQuiet() {
        if (frozen) return
        if (a.checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) { permCard.visibility = View.GONE; startCamera(); ui.removeCallbacks(liveLoop); ui.postDelayed(liveLoop, 900) }
        else if (!fromGallery) askCamera()
    }

    override fun onDestroy() {
        closed = true; ui.removeCallbacksAndMessages(null); closeCamera()
        try { camThread?.quitSafely() } catch (e: Exception) {}
        ocrIo.shutdown()
    }
}
