package com.notia.mobile.ui

import android.text.InputType
import android.widget.EditText
import com.notia.mobile.MainActivity
import com.notia.mobile.core.Store
import com.notia.mobile.sys.Backup
import com.notia.mobile.sys.Vault

/** Settings > Your data: export the notes (and saved passwords) to one encrypted file, and restore it after a reinstall or on a new phone. */
object BackupUi {
    private fun pwField(a: MainActivity, hint: String): EditText = a.field(hint).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    fun export(a: MainActivity) {
        val vaultCount = Vault.load(a).size
        var withPass = vaultCount > 0
        val s = Sheet(a, L("Export my data", "Exporter mes données"))
        s.body.put(a.text(L("Your notes${if (vaultCount > 0) " and saved passwords" else ""} are put in one file and locked with a password you choose. Nobody can read it without that password, not even us. Keep the password safe: if you forget it, the file cannot be opened.",
            "Vos notes${if (vaultCount > 0) " et mots de passe enregistrés" else ""} sont réunies dans un seul fichier verrouillé par un mot de passe de votre choix. Personne ne peut le lire sans ce mot de passe, pas même nous. Gardez-le précieusement : si vous l’oubliez, le fichier ne pourra pas être ouvert."), 13.5f, Th.sub).apply { setLineSpacing(0f, 1.15f) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        val p1 = pwField(a, L("Backup password (6 characters or more)", "Mot de passe de la sauvegarde (6 caractères ou plus)"))
        val p2 = pwField(a, L("Repeat the password", "Répétez le mot de passe"))
        val pin = pwField(a, L("Your Notia vault PIN or password", "Votre code ou mot de passe du coffre Notia"))
        s.body.put(p1, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.body.put(p2, MATCH, WRAP, 0f, 0, 0, 0, 12)
        if (vaultCount > 0) {
            val chips = a.hbox()
            fun draw() {
                chips.removeAllViews()
                chips.put(a.chip(L("Notes + passwords", "Notes + mots de passe"), withPass, 0, { withPass = true; draw(); pin.visibility = if (Vault.isSet(a)) android.view.View.VISIBLE else android.view.View.GONE }), WRAP, WRAP, 0f, 0, 0, 8, 0)
                chips.put(a.chip(L("Notes only", "Notes seulement"), !withPass, 0, { withPass = false; draw(); pin.visibility = android.view.View.GONE }))
            }
            draw()
            s.body.put(chips, MATCH, WRAP, 0f, 0, 0, 0, 10)
            s.body.put(pin, MATCH, WRAP, 0f, 0, 0, 0, 12)
            pin.visibility = if (Vault.isSet(a)) android.view.View.VISIBLE else android.view.View.GONE
        }
        s.body.put(a.pill(L("Choose where to save", "Choisir où enregistrer")) {
            val pw = p1.text.toString()
            when {
                pw.length < 6 -> a.toast(L("The password needs at least 6 characters.", "Le mot de passe doit avoir au moins 6 caractères."))
                pw != p2.text.toString() -> a.toast(L("The two passwords are different.", "Les deux mots de passe sont différents."))
                withPass && vaultCount > 0 && Vault.isSet(a) && !Vault.verify(a, pin.text.toString()) -> a.toast(L("Wrong vault PIN or password.", "Code ou mot de passe du coffre incorrect."))
                else -> { s.dismiss(); save(a, pw.toCharArray(), withPass && vaultCount > 0) }
            }
        }, MATCH, WRAP)
        s.show()
    }

    private fun save(a: MainActivity, pw: CharArray, withVault: Boolean) {
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        a.createDocument("Notia backup $stamp.notia", "application/octet-stream") { uri ->
            if (uri == null) return@createDocument
            a.toast(L("Encrypting…", "Chiffrement…"))
            val notes = Store.notes.toList(); val names = Store.cats.associate { it.id to it.name }
            val vault = if (withVault) Vault.load(a) else null
            Thread {
                var err: Throwable? = null
                try {
                    val out = a.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("open")
                    out.buffered().use { Backup.write(it, pw, notes, { c -> if (c == null) "" else names[c] ?: "" }, vault) }
                } catch (e: Throwable) { err = e }
                a.post(Runnable {
                    if (err == null) a.toast(L("Saved: ${notes.size} notes${if (vault != null) " and ${vault.size} passwords" else ""}.", "Enregistré : ${notes.size} notes${if (vault != null) " et ${vault.size} mots de passe" else ""}."))
                    else a.toast(if (err is OutOfMemoryError) L("Not enough memory to export. Close other apps and try again.", "Pas assez de mémoire. Fermez d’autres applications et réessayez.") else L("Could not save the file.", "Impossible d’enregistrer le fichier."))
                })
            }.start()
        }
    }

    fun import(a: MainActivity) {
        a.pick(arrayOf("*/*")) { uri ->
            if (uri == null) return@pick
            val s = Sheet(a, L("Import my data", "Importer mes données"))
            s.body.put(a.text(L("Enter the password you chose when you exported this file. Notes that already exist here are kept (the newest version wins) and nothing is deleted.", "Saisissez le mot de passe choisi lors de l’export. Les notes déjà présentes ici sont conservées (la version la plus récente l’emporte) et rien n’est supprimé."), 13.5f, Th.sub).apply { setLineSpacing(0f, 1.15f) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
            val p = pwField(a, L("Backup password", "Mot de passe de la sauvegarde"))
            s.body.put(p, MATCH, WRAP, 0f, 0, 0, 0, 12)
            s.body.put(a.pill(L("Restore", "Restaurer")) {
                val pw = p.text.toString().toCharArray()
                if (pw.isEmpty()) return@pill
                s.dismiss(); a.toast(L("Decrypting…", "Déchiffrement…"))
                Thread {
                    var res: Backup.Restored? = null; var err: Throwable? = null
                    try { a.contentResolver.openInputStream(uri)?.buffered()?.use { res = Backup.read(it, pw) } ?: throw java.io.IOException("open") } catch (e: Throwable) { err = e }
                    a.post(Runnable {
                        val r = res
                        if (r != null) {
                            val n = Store.importNotes(r.notes); Store.flush()
                            val v = try { Backup.mergeVault(a, r.vault) } catch (e: Throwable) { 0 }
                            a.toast(L("Restored $n notes${if (v > 0) " and $v passwords" else ""}.", "Restauré : $n notes${if (v > 0) " et $v mots de passe" else ""}."))
                            a.start(com.notia.mobile.ui.Tabs.settingsIndex())
                        } else a.toast(when (err) {
                            is Backup.BadPassword -> L("Wrong password.", "Mot de passe incorrect.")
                            is Backup.Corrupt -> L("This is not a valid Notia backup, or the file is damaged.", "Ce n’est pas une sauvegarde Notia valide, ou le fichier est endommagé.")
                            is OutOfMemoryError -> L("Not enough memory to read this file.", "Pas assez de mémoire pour lire ce fichier.")
                            else -> L("Could not read the file.", "Impossible de lire le fichier.")
                        })
                    })
                }.start()
            }, MATCH, WRAP)
            s.show()
        }
    }
}
