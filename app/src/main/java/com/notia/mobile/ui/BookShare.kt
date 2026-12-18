package com.notia.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.notia.mobile.MainActivity
import com.notia.mobile.core.Book
import com.notia.mobile.core.Store
import com.notia.mobile.net.BookNet
import com.notia.mobile.net.Net
import com.notia.mobile.sys.Library
import com.notia.mobile.sys.Qr
import com.notia.mobile.sys.QrCode
import com.notia.mobile.sys.Reminders
import java.io.File
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

/**
 * Sharing books between Notia apps over Wi-Fi (QR code), straight into the Library.
 *  - Send: a book's Details -> "Send over Wi-Fi". This phone serves the book; the other phone scans the QR code, a computer pastes the link,
 *    or this phone scans the QR code of Notia Desktop's "Receive a book" and pushes the book to it.
 *  - Receive: the scan button in the Library. A received book goes directly to the Library; when the Library already holds 10 books
 *    the person must remove one (their choice, confirmed) before the new book is added.
 * Protocol: net/BookNet.kt.
 */
object BookShare {
    private var busy = false
    /** What Notia Desktop's reader opens. (A phone "mobi" book covers MOBI, AZW, AZW3 and PRC and is sent as .mobi.) */
    private val DESKTOP_KINDS = setOf("pdf", "epub", "mobi")

    fun explain(e: Throwable): String = when (e) {
        is Net.HttpError ->
            if (e.code == 404) L("The other device no longer shares this book. Show its QR code again.", "L’autre appareil ne partage plus ce livre. Affichez de nouveau son QR code.")
            else L("The other device answered with an error (HTTP ${e.code}).", "L’autre appareil a répondu par une erreur (HTTP ${e.code}).")
        is BookNet.TooBig -> L("This file is too large (60 MB max).", "Ce fichier est trop volumineux (60 Mo max).")
        is java.net.SocketTimeoutException -> L("The other device did not answer in time. Check that both are on the same Wi-Fi or hotspot (a firewall may also block it).", "L’autre appareil n’a pas répondu à temps. Vérifiez que les deux sont sur le même Wi-Fi ou point d’accès (un pare-feu peut aussi bloquer).")
        is java.net.ConnectException -> L("Connection refused. Is the QR code still showing on the other device, and are both on the same Wi-Fi or hotspot?", "Connexion refusée. Le QR code est-il toujours affiché sur l’autre appareil, et les deux sont-ils sur le même Wi-Fi ou point d’accès ?")
        is java.net.UnknownHostException, is java.net.NoRouteToHostException -> L("The other device's address cannot be found. Check that both are on the same Wi-Fi or hotspot.", "L’adresse de l’autre appareil est introuvable. Vérifiez que les deux sont sur le même Wi-Fi ou point d’accès.")
        else -> L("Could not reach the other device (${e.message ?: e.javaClass.simpleName}).", "Impossible de joindre l’autre appareil (${e.message ?: e.javaClass.simpleName}).")
    }

    // ------------------------------------------------------------------ scanning

    /** Opens the QR scanner. [sending] is the book chosen in the Send window (when scanning from there). */
    fun scan(a: MainActivity, sending: Book? = null) {
        Qr.scan(a, { v -> a.post(Runnable { handle(a, v, sending) }) }, { m -> a.post(Runnable {
            a.info(L("Scanner unavailable", "Scanner indisponible"),
                L("The scanner needs Google Play services (", "Le scanner nécessite les services Google Play (") + m +
                    L("). Paste the link shown under the QR code in Notes → Transfer instead.", "). Collez plutôt le lien affiché sous le QR code dans Notes → Transfert."))
        }) })
    }

    /** One entry point for a scanned or pasted Notia link. */
    fun handle(a: MainActivity, v: String, sending: Book? = null) {
        val l = Net.parseLink(v)
        when (l?.kind) {
            "book" ->
                if (sending != null) a.info(L("This code is for receiving", "Ce code sert à recevoir"), L("This phone is sending “${sending.title}”. To receive a book, close this window and use the scan button in the Library.", "Ce téléphone envoie « ${sending.title} ». Pour recevoir un livre, fermez cette fenêtre et utilisez le bouton de scan de la Bibliothèque."))
                else receive(a, l.url)
            "bookinbox" ->
                if (sending != null) sendToDesktop(a, sending, l.url)
                else chooseBookToSend(a) { b -> sendToDesktop(a, b, l.url) }
            "sync", "inbox", "files" ->
                a.info(L("This is a notes code", "C’est un code de notes"), L("Scan codes for notes from Notes → Transfer.", "Scannez les codes de notes depuis Notes → Transfert."))
            else ->
                a.info(L("Not a Notia book code", "Ce n’est pas un code de livre Notia"),
                    L("Scan the code shown by another Notia (Library → ⋮ on a book → Send over Wi-Fi) or by Notia Desktop (Library → Share / receive). Both devices must be on the same Wi-Fi or hotspot.",
                        "Scannez le code affiché par un autre Notia (Bibliothèque → ⋮ sur un livre → Envoyer par Wi-Fi) ou par Notia Desktop (Bibliothèque → Partager / recevoir). Les deux appareils doivent être sur le même Wi-Fi ou point d’accès."))
        }
    }

    // ------------------------------------------------------------------ receiving

    /** Asks the sender what it offers, checks the Library, then downloads. The book is added only when it has arrived complete. */
    fun receive(a: MainActivity, u: URL) {
        if (busy) return
        busy = true
        a.toast(L("Connecting…", "Connexion…"))
        Thread {
            val got = AtomicReference<Any>()
            try { got.set(BookNet.info(a, u)) } catch (e: Throwable) { got.set(e) }
            a.post(Runnable {
                val r = got.get()
                if (r is Throwable) { busy = false; a.info(L("Could not get the book", "Impossible d’obtenir le livre"), explain(r)); return@Runnable }
                val info = r as BookNet.Info
                val title = Library.titleOf(info.name)
                when {
                    info.size > Library.MAX_BYTES -> { busy = false; a.info(L("File too large", "Fichier trop volumineux"), explain(BookNet.TooBig())) }
                    Library.findDuplicate(title, info.size) != null -> { busy = false; a.info(L("Already in your library", "Déjà dans votre bibliothèque"), L("“$title” is already in your library.", "« $title » est déjà dans votre bibliothèque.")) }
                    // full: the person chooses which book makes room, now; it is only removed once the new book has arrived
                    Store.books.size >= Library.MAX_BOOKS -> BookIntake.chooseVictim(a, title, { busy = false }) { victim -> download(a, u, info, title, victim) }
                    else -> download(a, u, info, title, null)
                }
            })
        }.start()
    }

    private fun download(a: MainActivity, u: URL, info: BookNet.Info, title: String, victim: Book?) {
        val ext = info.name.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }.take(8).ifEmpty { "bin" }
        val tmp = File(a.cacheDir, "rx-" + System.nanoTime() + "." + ext)
        val p = Progress(a, L("Receiving a book", "Réception d’un livre"), true)
        p.update("“$title”  0%")
        Thread {
            val fail = AtomicReference<Throwable?>()
            try {
                var lastPct = -1
                BookNet.download(a, u, tmp, Library.MAX_BYTES, { done, total ->
                    val pc = if (total > 0) (done * 100 / total).toInt() else 0
                    if (pc != lastPct) { lastPct = pc; a.post(Runnable { p.update("“$title”  $pc%  (${fmtSize(done)} / ${fmtSize(total)})") }) }
                }, { p.cancelled })
            } catch (e: Throwable) { fail.set(e) }
            a.post(Runnable {
                p.finish(); busy = false
                val e = fail.get()
                if (p.cancelled) { tmp.delete(); return@Runnable }
                if (e != null) { tmp.delete(); a.info(L("Could not get the book", "Impossible d’obtenir le livre"), explain(e)); return@Runnable }
                BookIntake.commit(a, tmp, title, victim) { b ->
                    if (b != null) a.toast(L("“${b.title}” added to your library ✓", "« ${b.title} » ajouté à votre bibliothèque ✓"))
                }
            })
        }.start()
    }

    // ------------------------------------------------------------------ sending

    private fun copyLink(a: MainActivity, url: String) {
        try {
            (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notia", url))
            a.toast(L("Link copied.", "Lien copié."))
        } catch (e: Exception) { a.toast(url) }
    }

    /** Shows the QR code of this book. The other phone scans it; a computer can paste the link. */
    fun send(a: MainActivity, b: Book) {
        val f = Store.bookFile(b)
        if (!f.isFile || f.length() == 0L) { a.toast(L("The file of this book is missing.", "Le fichier de ce livre est introuvable.")); return }
        val ip = Net.myIp()
        if (ip == null) { a.info(L("No Wi-Fi found", "Aucun Wi-Fi trouvé"), L("Connect both devices to the same Wi-Fi, or turn on this phone's hotspot and join it with the other device. Then try again.", "Connectez les deux appareils au même Wi-Fi, ou activez le point d’accès de ce téléphone et connectez-y l’autre appareil. Puis réessayez.")); return }
        val token = BookNet.newToken()
        val status = a.text(L("Waiting for the other device…", "En attente de l’autre appareil…"), 14f, Th.sub).apply { gravity = Gravity.CENTER }
        var served = 0
        val o = BookNet.Offer(token, f, BookNet.fileName(b.title, b.kind)) {
            a.post(Runnable { served++; status.text = L("Sent ✓  ($served time(s))", "Envoyé ✓  ($served fois)"); status.setTextColor(Th.accent) })
        }
        if (!o.start()) { a.toast(L("Could not start the transfer.", "Impossible de lancer le transfert.")); return }
        val url = "http://$ip:${o.port}/$token/book"
        val qr = try { QrCode.bitmap(url, 720) } catch (e: Throwable) { null }
        if (qr == null) { o.stop(); a.toast(L("Could not draw the QR code.", "Impossible de dessiner le QR code.")); return }
        val s = Sheet(a, L("Send “${b.title}”", "Envoyer « ${b.title} »"))
        s.body.put(ImageView(a).apply { setImageBitmap(qr); background = a.rounded(0xFFFFFFFF.toInt(), 14f); setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10)) }, a.dp(280), a.dp(280))
            .also { (it.layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL }
        s.body.put(a.text(L("On the other phone: Notia → Library → scan button. On a computer: Notia Desktop → Library → Share / receive → Receive a book, then paste this link. Keep this window open until the book arrives.",
            "Sur l’autre téléphone : Notia → Bibliothèque → bouton de scan. Sur un ordinateur : Notia Desktop → Bibliothèque → Partager / recevoir → Recevoir un livre, puis collez ce lien. Gardez cette fenêtre ouverte jusqu’à l’arrivée du livre."), 13f, Th.sub)
            .apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }, MATCH, WRAP, 0f, 0, 12, 0, 6)
        s.body.put(a.text(url, 12f, Th.sub).apply { gravity = Gravity.CENTER; setTextIsSelectable(true) }, MATCH, WRAP, 0f, 0, 0, 0, 10)
        s.body.put(status, MATCH, WRAP, 0f, 0, 0, 0, 14)
        s.body.put(a.pill(L("Copy link", "Copier le lien"), false) { copyLink(a, url) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        if (b.kind in DESKTOP_KINDS) s.body.put(a.pill(L("Send to Notia Desktop (scan its code)", "Envoyer à Notia Desktop (scanner son code)"), false) { scan(a, b) }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(a.pill(L("Done", "Terminé"), false) { s.dismiss() })
        s.setOnDismissListener { o.stop() }
        s.show()
    }

    /** The scanned code belongs to Notia Desktop's "Receive a book" window: push this book to it. */
    fun sendToDesktop(a: MainActivity, b: Book, u: URL) {
        if (b.kind !in DESKTOP_KINDS) { a.info(L("Not supported on the desktop", "Non pris en charge sur le bureau"), L("Notia Desktop opens PDF, EPUB and MOBI books. Send this file to another phone instead.", "Notia Desktop ouvre les livres PDF, EPUB et MOBI. Envoyez plutôt ce fichier à un autre téléphone.")); return }
        val f = Store.bookFile(b)
        if (!f.isFile || f.length() == 0L) { a.toast(L("The file of this book is missing.", "Le fichier de ce livre est introuvable.")); return }
        if (busy) return
        busy = true
        val p = Progress(a, L("Sending to Notia Desktop", "Envoi vers Notia Desktop"), false)
        p.update("“${b.title}”  0%")
        Thread {
            var lastPct = -1
            val code = BookNet.upload(a, u, f, BookNet.fileName(b.title, b.kind)) { done, total ->
                val pc = if (total > 0) (done * 100 / total).toInt() else 0
                if (pc != lastPct) { lastPct = pc; a.post(Runnable { p.update("“${b.title}”  $pc%") }) }
            }
            a.post(Runnable {
                p.finish(); busy = false
                a.info(if (code == 200) L("Sent ✓", "Envoyé ✓") else L("Not sent", "Non envoyé"), when (code) {
                    200 -> L("“${b.title}” was sent to Notia Desktop and goes directly to its library. If the library is full, the desktop asks which book to remove.", "« ${b.title} » a été envoyé à Notia Desktop et va directement dans sa bibliothèque. Si elle est pleine, le bureau demande quel livre retirer.")
                    404 -> L("The desktop is no longer waiting. Open Library → Share / receive → Receive a book and scan the new code.", "Le bureau n’attend plus. Ouvrez Bibliothèque → Partager / recevoir → Recevoir un livre et scannez le nouveau code.")
                    415 -> L("Notia Desktop cannot open this type of file.", "Notia Desktop ne peut pas ouvrir ce type de fichier.")
                    413 -> L("This file is too large for the desktop.", "Ce fichier est trop volumineux pour le bureau.")
                    400 -> L("The desktop found the file damaged.", "Le bureau a trouvé le fichier endommagé.")
                    0 -> L("Desktop unreachable (same Wi-Fi? is the “Receive a book” window still open?)", "Bureau injoignable (même Wi-Fi ? la fenêtre « Recevoir un livre » est-elle toujours ouverte ?)")
                    else -> "HTTP $code"
                })
            })
        }.start()
    }

    /** The desktop's receive code was scanned from the Library: ask which book to send. */
    private fun chooseBookToSend(a: MainActivity, onPick: (Book) -> Unit) {
        if (Store.books.isEmpty()) { a.info(L("Your library is empty", "Votre bibliothèque est vide"), L("Add a book first, then scan the desktop code again.", "Ajoutez d’abord un livre, puis scannez de nouveau le code du bureau.")); return }
        val s = Sheet(a, L("Which book do you want to send?", "Quel livre voulez-vous envoyer ?"))
        for (b in Store.books.toList()) {
            val supported = b.kind in DESKTOP_KINDS
            s.body.put(a.hbox {
                background = a.pressable(Th.card, 16f, Th.line); setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10)); minimumHeight = a.dp(54)
                put(a.vbox {
                    put(a.text(b.title, 15f, if (supported) Th.ink else Th.sub, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    put(a.text(if (supported) b.kind.uppercase() else L("${b.kind.uppercase()} – the desktop cannot open it", "${b.kind.uppercase()} – le bureau ne peut pas l’ouvrir"), 12f, Th.sub))
                }, 0, WRAP, 1f)
                isClickable = true
                setOnClickListener { s.dismiss(); onPick(b) }
            }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        }
        s.body.put(a.pill(L("Cancel", "Annuler"), false) { s.dismiss() })
        s.show()
    }

    /** A small progress window. Cancel (or dismissing it) sets [cancelled]; the worker thread checks it. */
    private class Progress(a: MainActivity, title: String, cancellable: Boolean) {
        val sheet = Sheet(a, title)
        private val status: TextView = a.text("", 15f, Th.ink)
        @Volatile var cancelled = false
        private var finished = false

        init {
            sheet.body.put(status, MATCH, WRAP, 0f, 0, 0, 0, 14)
            if (cancellable) {
                sheet.body.put(a.pill(L("Cancel", "Annuler"), false) { sheet.dismiss() })
                sheet.setOnDismissListener { if (!finished) cancelled = true }
            } else sheet.setCancelable(false)
            sheet.show()
        }

        fun update(text: String) { if (sheet.isShowing) status.text = text }
        fun finish() { finished = true; if (sheet.isShowing) sheet.dismiss() }
    }
}

/** Puts books that arrive from another device into the Library, asking which book to remove when it already holds 10. */
object BookIntake {
    /**
     * The Library is full: the person chooses the book to remove. Nothing is deleted here. [onPick] gets the chosen book (the person
     * confirmed removing it); the caller removes it only after the new book is safely in. [onCancel] runs when the person gives up.
     */
    fun chooseVictim(a: MainActivity, newTitle: String, onCancel: () -> Unit, onPick: (Book) -> Unit) {
        val s = Sheet(a, L("Your library is full (${Library.MAX_BOOKS}/${Library.MAX_BOOKS})", "Votre bibliothèque est pleine (${Library.MAX_BOOKS}/${Library.MAX_BOOKS})"))
        var picked = false
        s.body.put(a.text(L("To add “$newTitle”, remove one of your books.", "Pour ajouter « $newTitle », retirez un de vos livres."), 14f, Th.sub)
            .apply { setLineSpacing(0f, 1.15f) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        for (b in Store.books.toList()) {
            s.body.put(a.hbox {
                background = a.pressable(Th.card, 16f, Th.line); setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10)); minimumHeight = a.dp(58)
                put(a.vbox {
                    put(a.text(b.title, 15f, Th.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    put(a.text("${b.kind.uppercase()}  •  ${Math.round(b.pct * 100)}%  •  ${fmtSize(Store.bookFile(b).length())}", 12f, Th.sub), MATCH, WRAP, 0f, 0, 3, 0, 0)
                }, 0, WRAP, 1f)
                put(a.text(L("Remove", "Retirer"), 14f, Th.danger, true), WRAP, WRAP, 0f, 10, 0, 0, 0)
                isClickable = true
                setOnClickListener {
                    a.confirm(L("Remove “${b.title}”?", "Retirer « ${b.title} » ?"),
                        L("Its file, reading progress, bookmarks and highlights are deleted from Notia. “$newTitle” takes its place.", "Son fichier, sa progression, ses signets et ses surlignages sont supprimés de Notia. « $newTitle » prend sa place."),
                        L("Remove and add", "Retirer et ajouter")) { picked = true; s.dismiss(); onPick(b) }
                }
            }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        }
        s.body.put(a.pill(L("Cancel", "Annuler"), false) { s.dismiss() })
        s.setOnDismissListener { if (!picked) onCancel() }
        s.show()
    }

    /**
     * Imports [tmp] (a complete, downloaded file) as [title]. [victim], when not null, is removed only after the import succeeded,
     * so a damaged file never costs the person a book. [tmp] is always deleted. [onDone] gets the new book, or null when it failed.
     */
    fun commit(a: MainActivity, tmp: File, title: String, victim: Book?, onDone: (Book?) -> Unit) {
        Thread {
            val res: Any = try { Library.import(a, Uri.fromFile(tmp), allowFull = victim != null) } catch (e: Library.Fail) { e.code } catch (e: Throwable) { "invalid" }
            a.post(Runnable {
                tmp.delete()
                if (res is Book) {
                    res.title = title.take(120)
                    if (victim != null && Store.books.contains(victim)) { Library.delete(victim); Store.books.remove(victim) }
                    Store.books.add(0, res); Store.saveLib(); Store.changed(); Reminders.scheduleReading(a)
                    onDone(res)
                } else { a.toast(importError(res as String)); onDone(null) }
            })
        }.start()
    }

    /**
     * Files that arrive without the person picking them (the files of a desktop "Wi-Fi share"): each one goes to the Library;
     * when it is full the person chooses which book to remove, one file at a time. Books already in the Library are skipped.
     * [onDone] gets (added, skipped).
     */
    fun addAll(a: MainActivity, files: List<Pair<File, String>>, onDone: (Int, Int) -> Unit) {
        var added = 0; var skipped = 0
        fun next(i: Int) {
            if (i >= files.size) { onDone(added, skipped); return }
            val (f, title) = files[i]
            if (Library.findDuplicate(title, f.length()) != null) { f.delete(); skipped++; next(i + 1); return }
            val go = { victim: Book? -> commit(a, f, title, victim) { b -> if (b != null) added++ else skipped++; next(i + 1) } }
            if (Store.books.size >= Library.MAX_BOOKS) chooseVictim(a, title, { f.delete(); skipped++; next(i + 1) }) { v -> go(v) } else go(null)
        }
        next(0)
    }
}
