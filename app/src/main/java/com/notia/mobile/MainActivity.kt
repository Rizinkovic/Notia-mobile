package com.notia.mobile

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.notia.mobile.core.Store
import com.notia.mobile.sys.MainActivityLike
import com.notia.mobile.sys.Reminders
import com.notia.mobile.ui.L
import com.notia.mobile.ui.MATCH
import com.notia.mobile.ui.Sheet
import com.notia.mobile.ui.EditorScreen
import com.notia.mobile.ui.WRAP
import com.notia.mobile.ui.pill
import com.notia.mobile.ui.text
import com.notia.mobile.ui.Screen
import com.notia.mobile.ui.Tabs
import com.notia.mobile.sys.Library
import com.notia.mobile.ui.ReaderScreen
import com.notia.mobile.ui.Th
import com.notia.mobile.ui.importError
import com.notia.mobile.ui.toast
import com.notia.mobile.ui.dp
import com.notia.mobile.ui.put
import com.notia.mobile.ui.vbox

class NotiaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        com.notia.mobile.sys.CrashGuard.install(this)
        Reminders.channels(this)
        com.notia.mobile.doc.PdfAndroid.assets = assets
        if (!procName().contains(':')) installSafetyNet()
    }

    /**
     * A drawing, layout or listener bug in one screen must not close the whole app (and lose what the person is doing). Errors raised on the
     * main thread whose stack passes through Notia's own code are logged and skipped; anything else, or a burst of errors, still crashes
     * normally so real faults are never hidden.
     */
    private fun procName(): String = try {
        if (android.os.Build.VERSION.SDK_INT >= 28) Application.getProcessName() else java.io.File("/proc/self/cmdline").readText().trim { it <= ' ' }
    } catch (e: Throwable) { "" }

    private fun installSafetyNet() {
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        h.post {
            val recent = ArrayDeque<Long>()
            while (true) {
                try { android.os.Looper.loop(); return@post } catch (e: Throwable) {
                    val ours = e.stackTrace.any { it.className.startsWith("com.notia.mobile") } || e is OutOfMemoryError || e is StackOverflowError
                    val now = android.os.SystemClock.uptimeMillis()
                    recent.addLast(now); while (recent.isNotEmpty() && now - recent.first() > 10_000) recent.removeFirst()
                    if (!ours || recent.size > 4) throw e
                    try {
                        val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                        java.io.File(filesDir, "survived.log").writeText(sw.toString().take(6000))
                    } catch (x: Throwable) {}
                    try { com.notia.mobile.ui.Favicons.trim() } catch (x: Throwable) {}
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) try { com.notia.mobile.ui.Favicons.trim() } catch (e: Throwable) {}
    }
}

class MainActivity : Activity(), MainActivityLike {
    override val activity: Activity get() = this
    private val stack = ArrayList<Screen>()
    private lateinit var root: FrameLayout
    private val ui = Handler(Looper.getMainLooper())
    var resumed = false
        private set
    private var tabs: Tabs? = null
    private var pickCb: ((Uri?) -> Unit)? = null
    private var permCb: ((Boolean) -> Unit)? = null
    private var pendingBook: Uri? = null
    private var senderCb: ((Int, Intent?) -> Unit)? = null
    private var imagesCb: ((List<Uri>) -> Unit)? = null
    private var saveCb: ((Uri?) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        root = FrameLayout(this)
        setContentView(root)
        applyBars()
        pendingBook = bookUriOf(intent)
        val attempts = com.notia.mobile.sys.CrashGuard.starting(this)
        showLoading()
        val t0 = System.currentTimeMillis()
        Thread {
            Store.ensureLoaded(applicationContext)
            val wait = Math.max(0L, 1400 - (System.currentTimeMillis() - t0))
            ui.postDelayed({
                if (!isFinishing) {
                    // two starts in a row that never got going: set the very large notes aside so the app can open (nothing is deleted)
                    val moved = if (attempts >= 2) try { com.notia.mobile.sys.Recovery.quarantine(this) } catch (e: Throwable) { 0 } else 0
                    applyBars(); start(0); openPending(); offerNotifications()
                    ui.postDelayed({ com.notia.mobile.sys.CrashGuard.healthy(this) }, 4000)
                    showCrashReport(moved)
                }
            }, wait)
        }.start()
    }

    /** After a crash (or a recovery start) explains what happened once, and lets the report be copied or sent to the developer. */
    private fun showCrashReport(moved: Int) {
        val report = com.notia.mobile.sys.CrashGuard.lastCrash(this)
        if (report == null && moved == 0) return
        val s = Sheet(this, if (moved > 0) L("Notia is back", "Notia est de retour") else L("Notia closed unexpectedly", "Notia s’est fermé de façon inattendue"))
        if (moved > 0) s.body.put(text(L("Notia could not start several times in a row, so $moved very large note(s) were set aside to get it running again. Nothing was deleted: find them in Settings → Recovered notes, where you can export them as PDF.",
            "Notia n’a pas pu démarrer plusieurs fois de suite : $moved note(s) très volumineuse(s) ont été mises de côté pour le relancer. Rien n’a été supprimé : retrouvez-les dans Réglages → Notes récupérées, où vous pouvez les exporter en PDF."), 14.5f, Th.ink).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        else s.body.put(text(L("Sorry about that. Your notes are safe. If it keeps happening, send the report below to the developer so it can be fixed.", "Désolé. Vos notes sont en sécurité. Si cela se reproduit, envoyez le rapport ci-dessous au développeur pour que ce soit corrigé."), 14.5f, Th.ink).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        if (report != null) {
            s.body.put(text(report.lines().take(6).joinToString("\n"), 11f, Th.sub).apply { typeface = Typeface.MONOSPACE }, MATCH, WRAP, 0f, 0, 0, 0, 12)
            s.body.put(pill(L("Share the report", "Partager le rapport")) {
                try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Notia crash report").putExtra(Intent.EXTRA_TEXT, "Notia " + BuildConfig.VERSION_NAME + " (Android " + Build.VERSION.RELEASE + ", " + Build.MODEL + ")\n\n" + report), "Notia")) } catch (e: Exception) {}
            }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        }
        s.body.put(pill(L("OK", "OK"), false) { s.dismiss() })
        s.setOnDismissListener { com.notia.mobile.sys.CrashGuard.clear(this) }
        s.show()
    }

    private fun showLoading() {
        root.setBackgroundColor(0xFF14121C.toInt())
        val fr = Store.lang == "fr"
        val box = FrameLayout(this)
        // the logo eases in, with the name under it
        val logo = ImageView(this).apply { setImageResource(R.drawable.logo); alpha = 0f; scaleX = 0.85f; scaleY = 0.85f }
        val name = TextView(this).apply {
            text = "Notia"; setTextColor(0xFFFFFFFF.toInt()); textSize = 30f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.04f; gravity = Gravity.CENTER; alpha = 0f
        }
        val bar = ProgressBar(this).apply { isIndeterminate = true; alpha = 0f }
        box.addView(logo, FrameLayout.LayoutParams(dp(96), dp(96), Gravity.CENTER).also { it.bottomMargin = dp(56) })
        box.addView(name, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER).also { it.topMargin = dp(84) })
        box.addView(bar, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER).also { it.topMargin = dp(150) })
        // the credit, at the bottom: a thin accent line, "Made by", then the name
        val credit = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; alpha = 0f
            addView(View(this@MainActivity).apply { setBackgroundColor(0xFF8B6CF6.toInt()) }, LinearLayout.LayoutParams(dp(28), dp(2)).also { it.bottomMargin = dp(12) })
            addView(TextView(this@MainActivity).apply { text = if (fr) "Créé par" else "Made by"; setTextColor(0xFF8E89A6.toInt()); textSize = 12f; letterSpacing = 0.2f; gravity = Gravity.CENTER })
            addView(TextView(this@MainActivity).apply { text = "Song Richard"; setTextColor(0xFFFFFFFF.toInt()); textSize = 17f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); letterSpacing = 0.08f; gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(WRAP, WRAP).also { it.topMargin = dp(3) })
        }
        box.addView(credit, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).also { it.bottomMargin = dp(44) })
        root.addView(box, FrameLayout.LayoutParams(MATCH, MATCH))
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(520).start()
        name.animate().alpha(1f).setStartDelay(160).setDuration(480).start()
        bar.animate().alpha(1f).setStartDelay(420).setDuration(400).start()
        credit.animate().alpha(1f).setStartDelay(320).setDuration(600).start()
    }

    /** Status and navigation bar colours follow the in-app theme. */
    fun applyBars() {
        val bg = Th.bg
        window.statusBarColor = bg; window.navigationBarColor = bg
        var f = window.decorView.systemUiVisibility
        f = if (!Store.dark) f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        if (Build.VERSION.SDK_INT >= 26) f = if (!Store.dark) f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else f and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        window.decorView.systemUiVisibility = f
        root.setBackgroundColor(bg)
    }

    /** A book shared to Notia or opened with "Open in Notia" from a file manager, mail or chat app. */
    private fun bookUriOf(i: Intent?): Uri? {
        if (i == null || (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return null
        @Suppress("DEPRECATION")
        return when (i.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingBook = bookUriOf(intent)
        if (tabs != null) openPending()
    }

    /** One friendly explanation before the Android 13+ permission dialog, shown a single time. */
    private fun offerNotifications() {
        if (Store.notifAsked || Reminders.hasPermission(this)) return
        Store.notifAsked = true; Store.saveState()
        val s = Sheet(this, L("Stay on track", "Restez régulier"))
        s.body.put(text(L("Notia can ring an alarm for your tasks and remind you to get back to your books. You can change this any time in Settings.",
            "Notia peut faire sonner vos tâches comme une alarme et vous rappeler de reprendre vos livres. Vous pouvez changer cela à tout moment dans les réglages."), 15f, Th.sub).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 16)
        s.body.put(pill(L("Enable notifications", "Activer les notifications")) { s.dismiss(); requestNotifPermission { } })
        s.body.put(pill(L("Not now", "Plus tard"), false) { s.dismiss() }, MATCH, WRAP, 0f, 0, 8, 0, 0)
        s.show()
    }

    /** Adds the file to the library (once) and opens it in the reader. */
    private fun openPending() {
        val uri = pendingBook ?: return
        pendingBook = null
        intent = Intent()
        toast(if (Store.lang == "fr") "Ouverture du livre…" else "Opening book…")
        Thread {
            var book: com.notia.mobile.core.Book? = null; var added = false; var err: String? = null
            try { book = Library.existing(applicationContext, uri) ?: Library.import(applicationContext, uri).also { added = true } }
            catch (e: Library.Fail) { err = e.code } catch (e: Throwable) { err = "invalid" }
            ui.post {
                if (isFinishing) return@post
                val b = book
                if (b == null) toast(importError(err ?: "invalid"))
                else { if (added) { Store.books.add(0, b); Store.saveLib(); Store.changed() }; push(ReaderScreen(this, b.id)) }
            }
        }.start()
    }

    /** (Re)builds the whole UI, e.g. after a theme or language change. */
    fun start(tab: Int) {
        stack.forEach { it.onHide(); it.onDestroy() }
        stack.clear()
        val t = Tabs(this, tab)
        tabs = t
        stack.add(t)
        show()
    }

    private fun show() {
        val s = stack.last()
        root.removeAllViews()
        (s.view().parent as? ViewGroup)?.removeView(s.view())
        root.addView(s.view(), FrameLayout.LayoutParams(MATCH, MATCH))
        s.onShow()
    }

    fun push(s: Screen) { stack.last().onHide(); stack.add(s); show() }

    fun pop() {
        if (stack.size <= 1) return
        val s = stack.removeAt(stack.size - 1)
        s.onHide(); s.onDestroy()
        show()
    }

    fun setSecure(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun post(r: Runnable) { ui.post(r) }

    // Opens the system file picker with the given MIME types.
    fun pick(mimes: Array<String>, cb: (Uri?) -> Unit) {
        pickCb = cb
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (mimes.size == 1) mimes[0] else "*/*")
        if (mimes.size > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, mimes)
        try { startActivityForResult(i, 11) } catch (e: Exception) { pickCb = null; cb(null) }
    }

    /** Starts a Google Play services screen (the document scanner) and reports its result code and data. */
    fun startSender(sender: android.content.IntentSender, cb: (Int, Intent?) -> Unit) {
        senderCb = cb
        try { startIntentSenderForResult(sender, 12, null, 0, 0, 0) } catch (e: Exception) { senderCb = null; cb(RESULT_CANCELED, null) }
    }

    /** Pick one or more pictures from the gallery or a file manager. */
    fun pickImages(cb: (List<Uri>) -> Unit) {
        imagesCb = cb
        val i = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try { startActivityForResult(Intent.createChooser(i, null), 13) } catch (e: Exception) { imagesCb = null; cb(emptyList()) }
    }

    /** "Save as" dialog; the callback gets the chosen document, or null when cancelled. */
    fun createDocument(name: String, mime: String, cb: (Uri?) -> Unit) {
        saveCb = cb
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name)
        try { startActivityForResult(i, 14) } catch (e: Exception) { saveCb = null; cb(null) }
    }

    @Deprecated("framework callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            11 -> { val cb = pickCb; pickCb = null; cb?.invoke(if (resultCode == RESULT_OK) data?.data else null) }
            12 -> { val cb = senderCb; senderCb = null; cb?.invoke(resultCode, data) }
            13 -> {
                val cb = imagesCb; imagesCb = null
                val out = ArrayList<Uri>()
                if (resultCode == RESULT_OK && data != null) {
                    val c = data.clipData
                    if (c != null) for (k in 0 until c.itemCount) c.getItemAt(k).uri?.let { out.add(it) } else data.data?.let { out.add(it) }
                }
                cb?.invoke(out)
            }
            14 -> { val cb = saveCb; saveCb = null; cb?.invoke(if (resultCode == RESULT_OK) data?.data else null) }
        }
    }

    /** Saving into Documents/Notia needs a permission only on Android 9 and older. */
    fun requestStorage(cb: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT >= 29 || checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) { cb(true); return }
        permCb = cb
        requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 22)
    }

    /** Camera for Notia Lens. */
    fun requestCamera(cb: (Boolean) -> Unit) {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) { cb(true); return }
        permCb = cb; requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 23)
    }

    /** Microphone for dictation. */
    fun requestMic(cb: (Boolean) -> Unit) {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { cb(true); return }
        permCb = cb; requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 24)
    }

    override fun requestNotifPermission(cb: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) { cb(true); return }
        permCb = cb
        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 21)
    }

    @Deprecated("framework callback")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode in 21..24) { val cb = permCb; permCb = null; cb?.invoke(grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) }
    }

    override fun onResume() {
        super.onResume(); resumed = true
        stack.lastOrNull()?.onAppResume()
        if (Store.loaded) { Store.lastOpen = System.currentTimeMillis(); Reminders.scheduleAll(this) }
    }

    override fun onPause() {
        resumed = false
        stack.lastOrNull()?.onAppPause()
        if (Store.loaded) {
            // remember when the app was last used: the "come back" reminder counts days from here
            Store.lastOpen = System.currentTimeMillis(); Store.saveState(); Store.flush()
            Reminders.scheduleIdle(this)
        }
        super.onPause()
    }
    override fun onStop() { tabs?.lockVault(); super.onStop() }

    override fun onDestroy() { stack.forEach { it.onDestroy() }; super.onDestroy() }

    @Deprecated("framework callback")
    override fun onBackPressed() {
        if (stack.isEmpty()) { super.onBackPressed(); return }
        val s = stack.last()
        if (s.onBack()) return
        if (stack.size > 1) pop() else super.onBackPressed()
    }
}
