package com.notia.mobile.ui

import android.net.Uri
import com.notia.mobile.MainActivity
import com.notia.mobile.R
import com.notia.mobile.core.Book
import com.notia.mobile.core.Store
import com.notia.mobile.doc.ScanPdf
import com.notia.mobile.sys.Exporter
import com.notia.mobile.sys.Library
import com.notia.mobile.sys.Ocr
import com.notia.mobile.sys.ScanStore
import com.notia.mobile.sys.Scanner
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Notes → Scan: scan pages with the document scanner and export them as one small PDF, like Notes on iPhone. */
object ScanFlow {
    /** Opens the scanner; when Google Play services cannot provide it, offers to pick photos of the pages instead. */
    fun pick(a: MainActivity, onPages: (List<Uri>) -> Unit) {
        Scanner.scan(a, { pages -> a.post(Runnable { if (pages.isNotEmpty()) onPages(pages) }) }, { m ->
            a.post(Runnable {
                a.confirm(L("Scanner unavailable", "Scanner indisponible"),
                    L("The document scanner needs Google Play services (", "Le scanner de documents nécessite les services Google Play (") + m +
                        L("). Choose photos of your pages from the gallery instead?", "). Choisir plutôt des photos de vos pages dans la galerie ?"),
                    L("Choose photos", "Choisir des photos"), false) {
                    a.pickImages { list -> if (list.isNotEmpty()) onPages(list.take(Scanner.MAX_PAGES)) }
                }
            })
        })
    }

    /** Scan, build the PDF, then offer to share, save or keep it as a note. */
    fun run(a: MainActivity) = pick(a) { pages -> make(a, pages) }

    private fun fileSize(n: Long): String = if (n >= 1024 * 1024) String.format(Locale.US, "%.1f MB", n / 1048576.0) else Math.max(1L, n / 1024).toString() + " KB"

    private fun make(a: MainActivity, pages: List<Uri>) {
        a.toast(L("Creating PDF…", "Création du PDF…"))
        val stamp = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date())
        val name = "Scan $stamp"
        Thread {
            try {
                val bytes = ScanPdf.build(a.applicationContext, pages, name)
                val f = Exporter.write(a, "$name.pdf", bytes)
                // saved straight away in Documents/Notia (Android 9 and older ask for the storage permission first)
                var saved: String? = null
                val latch = java.util.concurrent.CountDownLatch(1)
                a.post(Runnable { a.requestStorage { ok -> if (ok) Thread { saved = ScanStore.save(a, f); latch.countDown() }.start() else latch.countDown() } })
                latch.await()
                a.post(Runnable { done(a, pages, f, saved) })
            } catch (e: Throwable) {
                a.post(Runnable { a.toast(L("Could not create the PDF.", "Impossible de créer le PDF.")) })
            }
        }.start()
    }

    private fun done(a: MainActivity, pages: List<Uri>, f: File, saved: String?) {
        val s = Sheet(a, L("Scan ready", "Scan prêt"))
        s.body.put(a.text(pages.size.toString() + L(" page(s)  •  PDF  •  ", " page(s)  •  PDF  •  ") + fileSize(f.length()), 14f, Th.sub), MATCH, WRAP, 0f, 0, 0, 0, 4)
        s.body.put(a.text(if (saved != null) L("Saved in $saved/${f.name}", "Enregistré dans $saved/${f.name}") else L("Could not save it to the Notia folder. Use “Save a copy” below.", "Impossible de l’enregistrer dans le dossier Notia. Utilisez « Enregistrer une copie » ci-dessous."),
            12.5f, if (saved != null) Th.accent else Th.danger).apply { setLineSpacing(0f, 1.15f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
        s.row(R.drawable.ic_book, L("Open to read, write on it and ask the AI", "Ouvrir pour lire, annoter et interroger l’IA")) { openInLibrary(a, f) }
        s.row(R.drawable.ic_doc, L("Extract the text (OCR)", "Extraire le texte (OCR)")) { ocr(a, pages, f.nameWithoutExtension) }
        s.row(R.drawable.ic_share, L("Share PDF", "Partager le PDF")) { Exporter.shareFile(a, f, Exporter.MIME_PDF) }
        s.row(R.drawable.ic_scan, L("Save a copy elsewhere", "Enregistrer une copie ailleurs")) { save(a, f) }
        s.row(R.drawable.ic_pen, L("Also keep as a note", "Garder aussi comme note")) { asNote(a, pages, f.nameWithoutExtension) }
        s.show()
    }

    private fun save(a: MainActivity, f: File) {
        a.createDocument(f.name, Exporter.MIME_PDF) { uri ->
            if (uri == null) return@createDocument
            Thread {
                val ok = try { a.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; true } catch (e: Throwable) { false }
                a.post(Runnable { a.toast(if (ok) L("PDF saved.", "PDF enregistré.") else L("Could not save the PDF.", "Impossible d’enregistrer le PDF.")) })
            }.start()
        }
    }

    /** Adds the scan to the library and opens it, so it can be read, annotated with a stylus, highlighted and put to the AI. */
    private fun openInLibrary(a: MainActivity, f: File) {
        if (Store.books.size >= Library.MAX_BOOKS) { a.toast(L("Library is full (10 books max). Remove one first.", "Bibliothèque pleine (10 livres max). Retirez-en un d’abord.")); return }
        Thread {
            val res = try { Library.import(a, Uri.fromFile(f)) } catch (e: Library.Fail) { e.code } catch (e: Throwable) { "invalid" }
            a.post(Runnable {
                if (res is Book) { Store.books.add(0, res); Store.saveLib(); Store.changed(); a.push(ReaderScreen(a, res.id)) }
                else a.toast(importError(res as String))
            })
        }.start()
    }

    /** Reads the text of the scanned pages (ML Kit OCR through Google Play services: no account, no key) and offers to copy it or keep it as a note. */
    private fun ocr(a: MainActivity, pages: List<Uri>, title: String) {
        val s = Sheet(a, L("Text from your scan", "Texte de votre scan"))
        val status = a.text(L("Reading page 1 of ${pages.size}…", "Lecture de la page 1 sur ${pages.size}…"), 14f, Th.sub)
        s.body.put(status, MATCH, WRAP, 0f, 0, 0, 0, 10)
        s.show()
        Thread {
            val sb = StringBuilder(); var failed = false
            try {
                for ((i, u) in pages.withIndex()) {
                    a.post(Runnable { if (s.isShowing) status.text = L("Reading page ${i + 1} of ${pages.size}…", "Lecture de la page ${i + 1} sur ${pages.size}…") })
                    val bmp = com.notia.mobile.doc.Images.load(a, u, 2000)
                    try { val t = Ocr.best(a, bmp); if (t.isNotBlank()) { if (sb.isNotEmpty()) sb.append("\n\n"); sb.append(t) } } finally { bmp.recycle() }
                }
            } catch (e: Ocr.Unavailable) { failed = true } catch (e: Throwable) { failed = true }
            val text = sb.toString()
            a.post(Runnable {
                if (!s.isShowing) return@Runnable
                if (failed && text.isBlank()) { status.text = L("Text recognition is not ready yet. Turn the internet on for a moment so Google Play services can download it, then try again.", "La reconnaissance de texte n’est pas prête. Activez Internet un instant pour que les services Google Play la téléchargent, puis réessayez."); return@Runnable }
                if (text.isBlank()) { status.text = L("No text was found on these pages.", "Aucun texte trouvé sur ces pages."); return@Runnable }
                s.body.removeView(status)
                s.body.put(a.text(text, 14f, Th.ink).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 14)
                s.body.put(a.pill(L("Copy", "Copier"), false) {
                    (a.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Notia", text)); a.toast(L("Copied.", "Copié."))
                }, MATCH, WRAP, 0f, 0, 0, 0, 8)
                s.body.put(a.pill(L("Save as a note", "Enregistrer dans une note")) { val n = NoteMaker.create(title, NoteMaker.htmlOfText(text)); s.dismiss(); a.push(EditorScreen(a, n.id)) })
            })
        }.start()
    }

    /** A new note holding the scanned pages as pictures; exporting that note to PDF stays small too. */
    private fun asNote(a: MainActivity, pages: List<Uri>, title: String) {
        a.toast(L("Adding pages to a note…", "Ajout des pages à une note…"))
        Thread {
            val sb = StringBuilder()
            for (u in pages) try { sb.append("<img src=\"").append(imageDataUri(a, u, true)).append("\" style=\"width:100%;height:auto;border-radius:8px\"/><div><br></div>") } catch (e: Throwable) {}
            a.post(Runnable {
                if (sb.isEmpty()) { a.toast(L("Could not read the scanned pages.", "Impossible de lire les pages scannées.")); return@Runnable }
                val n = Store.addNote(null)
                n.title = title; n.html = sb.toString(); Store.touch(n); Store.changed()
                a.push(EditorScreen(a, n.id))
            })
        }.start()
    }
}
