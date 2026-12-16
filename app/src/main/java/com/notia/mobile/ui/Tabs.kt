package com.notia.mobile.ui

import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import com.notia.mobile.BuildConfig
import com.notia.mobile.MainActivity
import com.notia.mobile.R
import com.notia.mobile.core.Note
import com.notia.mobile.core.Store
import com.notia.mobile.net.Groq
import com.notia.mobile.core.fmtDate
import com.notia.mobile.sys.Reminders

/** Hosts the five main screens and the floating pill navigation. */
class Tabs(private val a: MainActivity, start: Int) : Screen() {
    private val vault = VaultScreen(a)
    private val withAi = Store.aiTab
    private val screens: List<Screen> = listOfNotNull(NotesScreen(a), LibraryScreen(a), if (withAi) AiFreeChatScreen(a) else null, TasksScreen(a), vault, SettingsScreen(a))
    private val icons = listOfNotNull(R.drawable.ic_doc, R.drawable.ic_book, if (withAi) R.drawable.ic_ai else null, R.drawable.ic_box_on, R.drawable.ic_lock, R.drawable.ic_settings)
    private val names get() = listOfNotNull(L("Notes", "Notes"), L("Library", "Bibliothèque"), if (withAi) "Notia AI" else null, L("Tasks", "Tâches"), L("Vault", "Coffre"), L("Settings", "Réglages"))
    private val vaultIndex = screens.indexOf(vault)

    companion object { /** Position of the Settings tab (it moves when the AI tab is shown). */ fun settingsIndex() = if (Store.aiTab) 5 else 4 }
    private val content = FrameLayout(a)
    private val bar = a.hbox()
    private val frame = FrameLayout(a)
    private var cur = -1
    private var shown = false
    private var initial = start
    private val kb = ViewTreeObserver.OnGlobalLayoutListener {
        val r = Rect(); frame.getWindowVisibleDisplayFrame(r)
        val full = frame.rootView.height
        // the keyboard is up when more than 100 dp of the screen is taken at the bottom (a percentage missed small keyboards on tall phones)
        bar.visibility = if (full - r.bottom > Math.max(a.dp(100), (full * 0.12f).toInt())) View.GONE else View.VISIBLE
    }

    init {
        frame.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))
        bar.background = a.rounded(Th.p.nav, 30f)
        bar.elevation = a.dpf(10f)
        bar.setPadding(a.dp(8), 0, a.dp(8), 0)
        for (i in screens.indices) {
            val b = FrameLayout(a)
            b.contentDescription = names[i]
            b.isClickable = true
            b.setOnClickListener { select(i) }
            b.addView(android.widget.ImageView(a).apply { setImageResource(icons[i]) }, FrameLayout.LayoutParams(a.dp(24), a.dp(24), Gravity.CENTER))
            bar.put(b, 0, a.dp(56), 1f)
        }
        frame.addView(bar, FrameLayout.LayoutParams(MATCH, a.dp(58), Gravity.BOTTOM).also { it.setMargins(a.dp(16), 0, a.dp(16), a.dp(12)) })
        select(initial)
    }

    fun select(i: Int) {
        if (i == cur) return
        if (cur >= 0 && shown) screens[cur].onHide()
        if (cur == vaultIndex) a.setSecure(false)
        cur = i
        content.removeAllViews()
        val v = screens[i].view()
        (v.parent as? ViewGroup)?.removeView(v)
        content.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        for (k in 0 until bar.childCount) ((bar.getChildAt(k) as FrameLayout).getChildAt(0) as android.widget.ImageView).setColorFilter(if (k == i) Th.p.accent else 0xFF8F8AA8.toInt())
        if (i == vaultIndex) a.setSecure(true)
        if (shown) screens[i].onShow()
    }

    fun lockVault() = vault.lock()

    override fun view(): View = frame
    override fun onShow() { shown = true; frame.viewTreeObserver.addOnGlobalLayoutListener(kb); screens[cur].onShow() }
    override fun onHide() { shown = false; if (frame.viewTreeObserver.isAlive) frame.viewTreeObserver.removeOnGlobalLayoutListener(kb); screens[cur].onHide() }
    override fun onDestroy() { screens.forEach { it.onDestroy() } }
    override fun onBack(): Boolean { if (cur != 0) { select(0); return true }; return false }
}

class NotesScreen(private val a: MainActivity) : Screen() {
    private val root = a.vbox()
    private val list = ListView(a)
    private val chips = a.hbox()
    private val empty = a.text("", 15f, Th.sub)
    private var query = ""
    private var cat: String? = null
    private var shown: List<Note> = emptyList()
    private val onData = { refresh() }

    /** Views of one note card, built once and re-filled while scrolling (the old adapter rebuilt every card on every scroll). */
    private class Holder(val root: FrameLayout, val card: LinearLayout, val strip: View, val title: TextView, val body: TextView, val date: TextView)

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(p: Int) = shown[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
            val h = (cv?.tag as? Holder) ?: build()
            val n = shown[p]
            h.strip.setBackgroundColor(Store.cats.firstOrNull { it.id == n.cat }?.color?.let { android.graphics.Color.parseColor(it) } ?: Th.line)
            h.title.text = n.title.ifBlank { L("Untitled", "Sans titre") }
            h.body.text = n.preview; h.body.visibility = if (n.preview.isEmpty()) View.GONE else View.VISIBLE
            h.date.text = fmtDate(n.modified, true)
            h.card.setOnClickListener { a.push(EditorScreen(a, n.id)) }
            h.card.setOnLongClickListener { a.confirm(L("Delete this note?", "Supprimer cette note ?"), null, L("Delete", "Supprimer")) { Store.removeNote(n.id); Store.changed() }; true }
            return h.root
        }

        private fun build(): Holder {
            val strip = View(a)
            val title = a.text("", 17f, Th.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            val body = a.text("", 14f, Th.sub).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.15f) }
            val date = a.text("", 11f, Th.sub)
            val card = a.hbox {
                background = a.pressable(Th.card, 20f, Th.line); clipRound(20f)
                put(strip, a.dp(5), MATCH)
                put(a.vbox {
                    setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
                    put(title); put(body, MATCH, WRAP, 0f, 0, 6, 0, 0); put(date, MATCH, WRAP, 0f, 0, 8, 0, 0)
                }, 0, WRAP, 1f)
                isClickable = true
            }
            val root = FrameLayout(a).apply { setPadding(0, a.dp(5), 0, a.dp(5)); addView(card, FrameLayout.LayoutParams(MATCH, WRAP)) }
            return Holder(root, card, strip, title, body, date).also { root.tag = it }
        }
    }

    init {
        root.setBackgroundColor(Th.bg)
        root.put(a.tabHeader(L("Notes", "Notes"),
            a.iconBtn(R.drawable.ic_lens, L("Notia Lens: read text with the camera", "Notia Lens : lire du texte avec la caméra"), Th.ink) { a.push(LensScreen(a)) },
            a.iconBtn(R.drawable.ic_translate, L("Translator", "Traducteur"), Th.ink) { a.push(TranslateScreen(a)) },
            a.iconBtn(R.drawable.ic_scan, L("Scan to PDF", "Scanner en PDF"), Th.ink) { ScanFlow.run(a) },
            a.iconBtn(R.drawable.ic_swap, L("Transfer", "Transfert"), Th.ink) { a.push(TransferScreen(a)) }))
        val search = a.field(L("Search", "Rechercher"))
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { query = s?.toString() ?: ""; refresh() }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        root.put(search, MATCH, WRAP, 0f, 20, 8, 20, 0)
        root.put(a.chipScroller(chips), MATCH, WRAP, 0f, 0, 12, 0, 6)
        list.divider = null; list.dividerHeight = 0; list.clipToPadding = false
        list.setPadding(a.dp(20), a.dp(4), a.dp(20), a.dp(170)); list.selector = android.graphics.drawable.ColorDrawable(0)
        list.adapter = adapter
        val body = FrameLayout(a)
        body.addView(list, FrameLayout.LayoutParams(MATCH, MATCH))
        body.addView(empty, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        val fab = FrameLayout(a).apply {
            background = a.rounded(Th.accent, 28f); elevation = a.dpf(8f); isClickable = true; contentDescription = L("New note", "Nouvelle note")
            addView(a.icon(R.drawable.ic_add, Th.accentInk, 26), FrameLayout.LayoutParams(a.dp(26), a.dp(26), Gravity.CENTER))
            setOnClickListener { a.push(EditorScreen(a, Store.addNote(cat).id)) }
        }
        body.addView(fab, FrameLayout.LayoutParams(a.dp(56), a.dp(56), Gravity.BOTTOM or Gravity.END).also { it.setMargins(0, 0, a.dp(24), a.dp(92)) })
        root.put(body, MATCH, 0, 1f)
    }

    private fun refresh() {
        val q = query.trim().lowercase()
        shown = Store.notes.filter { (cat == null || it.cat == cat) && (q.isEmpty() || it.title.lowercase().contains(q) || it.lower.contains(q)) }
        adapter.notifyDataSetChanged()
        empty.text = if (Store.notes.isEmpty()) L("No notes yet.\nTap + to write your first one.", "Aucune note.\nAppuyez sur + pour écrire la première.") else if (shown.isEmpty()) L("Nothing found.", "Aucun résultat.") else ""
        empty.gravity = Gravity.CENTER
        chips.removeAllViews()
        chips.put(a.chip(L("All", "Toutes"), cat == null, 0, { cat = null; refresh() }), WRAP, WRAP, 0f, 0, 0, 8, 0)
        for (c in Store.cats) chips.put(a.chip(c.name, cat == c.id, android.graphics.Color.parseColor(c.color), { cat = c.id; refresh() }, {
            catSheet(c)
        }), WRAP, WRAP, 0f, 0, 0, 8, 0)
        chips.put(a.chip("+", false, 0, { addCat() }), WRAP, WRAP)
    }

    /** Long press on a category: rename it (its notes stay in it) or delete it (its notes stay, without a category). */
    private fun catSheet(c: com.notia.mobile.core.Cat) {
        val s = Sheet(a, c.name)
        s.row(R.drawable.ic_edit, L("Rename", "Renommer")) {
            val r = Sheet(a, L("Rename category", "Renommer la catégorie"))
            val f = a.field(L("Name", "Nom")); f.filters = arrayOf(android.text.InputFilter.LengthFilter(24)); f.setText(c.name); f.setSelection(c.name.length)
            r.body.put(f, MATCH, WRAP, 0f, 0, 0, 0, 14)
            r.body.put(a.pill(L("Save", "Enregistrer")) {
                val n = f.text.toString().trim()
                if (n.isEmpty()) a.toast(L("The name cannot be empty.", "Le nom ne peut pas être vide."))
                else if (Store.cats.any { it.id != c.id && it.name.equals(n, true) }) a.toast(L("Another category already has this name.", "Une autre catégorie porte déjà ce nom."))
                else { Store.renameCat(c.id, n); r.dismiss(); refresh() }
            })
            r.show(); f.requestFocus()
        }
        s.row(R.drawable.ic_delete, L("Delete", "Supprimer")) {
            a.confirm(L("Delete category “${c.name}”?", "Supprimer la catégorie « ${c.name} » ?"), L("Notes stay, they just lose this category.", "Les notes sont conservées, sans catégorie."), L("Delete", "Supprimer")) { if (cat == c.id) cat = null; Store.removeCat(c.id); refresh() }
        }
        s.show()
    }

    private fun addCat() {
        val s = Sheet(a, L("New category", "Nouvelle catégorie"))
        val f = a.field(L("Name", "Nom")); f.filters = arrayOf(android.text.InputFilter.LengthFilter(24))
        s.body.put(f, MATCH, WRAP, 0f, 0, 0, 0, 14)
        s.body.put(a.pill(L("Create", "Créer")) { val n = f.text.toString().trim(); if (n.isNotEmpty() && Store.cats.none { it.name.equals(n, true) }) { Store.addCat(n); refresh() }; s.dismiss() })
        s.show(); f.requestFocus()
    }

    override fun view(): View = root
    override fun onShow() { Store.listen(onData); refresh() }
    override fun onHide() { Store.unlisten(onData) }
}

class SettingsScreen(private val a: MainActivity) : Screen() {
    private val root = a.vbox { setBackgroundColor(Th.bg) }
    private val notifBox = a.vbox()
    companion object {
        const val SITE = "notia.srichard.site"
        const val EMAIL = "rsongrichard@gmail.com"
    }

    init {
        root.put(a.tabHeader(L("Settings", "Réglages")))
        val sv = a.vscroll {
            setPadding(a.dp(20), a.dp(6), a.dp(20), a.dp(120))

            put(cap(L("Appearance", "Apparence")), MATCH, WRAP, 0f, 4, 6, 0, 8)
            put(group {
                put(row(R.drawable.ic_s_dark_mode, L("Dark mode", "Mode sombre"), null, sw(Store.dark) { c -> Store.dark = c; Store.saveState(); Store.flush(); a.start(Tabs.settingsIndex()) }, null))
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(a.vbox {
                    setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(14))
                    put(a.text(L("Language", "Langue"), 16f, Th.ink, true), MATCH, WRAP, 0f, 0, 0, 0, 10)
                    put(a.hbox {
                        put(a.chip("English", Store.lang == "en", 0, { setLang("en") }), WRAP, WRAP, 0f, 0, 0, 8, 0)
                        put(a.chip("Français", Store.lang == "fr", 0, { setLang("fr") }))
                    })
                })
            }, MATCH, WRAP, 0f, 0, 0, 0, 18)

            put(cap(L("Reminders", "Rappels")), MATCH, WRAP, 0f, 4, 0, 0, 8)
            put(notifBox, MATCH, WRAP, 0f, 0, 0, 0, 18)

            put(cap("Notia AI"), MATCH, WRAP, 0f, 4, 0, 0, 8)
            put(group {
                put(row(R.drawable.ic_s_smart_toy, L("Notia AI (Groq)", "Notia AI (Groq)"), L("Your free Groq key, the model, and a connection test", "Votre clé Groq gratuite, le modèle et un test de connexion"), chevron()) { AiUi.settingsSheet(a) })
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_auto_awesome, L("Notia AI button in books", "Bouton Notia AI dans les livres"), L("The “Notia AI” pill at the top of the reader. Turn off to remove it.", "La pastille « Notia AI » en haut du lecteur. Désactivez-la pour la retirer."),
                    sw(Store.aiButton) { c -> Store.aiButton = c; Store.saveState(); a.toast(if (c) L("AI button shown in books.", "Bouton IA affiché dans les livres.") else L("AI button removed from books.", "Bouton IA retiré des livres.")) }, null))
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_note_add, L("“Export to Notes” button", "Bouton « Exporter vers les notes »"), L("Shows the button under Notia AI answers. Turn off to hide it.", "Affiche le bouton sous les réponses de Notia AI. Désactivez-le pour le masquer."),
                    sw(Store.exportToNotes) { c -> Store.exportToNotes = c; Store.saveState(); a.toast(if (c) L("Export to Notes is on.", "Exporter vers les notes est activé.") else L("Export to Notes is off.", "Exporter vers les notes est désactivé.")) }, null))
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_travel_explore, L("Web search for Notia AI", "Recherche web pour Notia AI"), L("Notia AI first judges your question and only looks on the internet when it needs fresh facts (news, prices, weather, current roles). It searches DuckDuckGo, Bing, Mojeek, Google News, Bing News and Wikipedia at once and reads the best pages. Only the search words and the addresses of the pages are sent, never your notes, chats or files.", "Notia AI juge d’abord votre question et ne cherche sur Internet que s’il lui faut des faits récents (actualité, prix, météo, fonctions actuelles). Elle interroge DuckDuckGo, Bing, Mojeek, Google News, Bing News et Wikipédia en même temps et lit les meilleures pages. Seuls les mots recherchés et les adresses des pages sont envoyés, jamais vos notes, discussions ou fichiers."),
                    sw(Store.webSearch) { c -> Store.webSearch = c; Store.saveState() }, null))
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_draw, L("Handwriting boost (AI)", "Écriture manuscrite (IA)"), L("Doubtful pages and handwriting are re-read by an AI vision model. The picture is sent to Groq. Off by default.", "Les pages douteuses et l’écriture manuscrite sont relues par une IA. L’image est envoyée à Groq. Désactivé par défaut."),
                    sw(Store.ocrAi) { c -> Store.ocrAi = c; Store.saveState(); if (c && !Groq.hasKey(a)) AiUi.keySheet(a) {} }, null))
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_forum, L("Notia AI tab", "Onglet Notia AI"), L("Ask anything, send pictures, keep your chat history", "Posez n’importe quelle question, envoyez des images, gardez l’historique"),
                    sw(Store.aiTab) { c -> Store.aiTab = c; Store.saveState(); Store.flush(); a.start(Tabs.settingsIndex()) }, null))
            }, MATCH, WRAP, 0f, 0, 0, 0, 18)

            put(cap(L("Your data", "Vos données")), MATCH, WRAP, 0f, 4, 0, 0, 8)
            put(group {
                put(row(R.drawable.ic_s_ios_share, L("Export my data", "Exporter mes données"), L("Notes and passwords in one encrypted file, to keep or move to another phone", "Notes et mots de passe dans un fichier chiffré, à garder ou à transférer sur un autre téléphone"), chevron()) { BackupUi.export(a) })
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_file_download, L("Import my data", "Importer mes données"), L("Restore an encrypted Notia file after reinstalling or on a new phone", "Restaurer un fichier Notia chiffré après une réinstallation ou sur un nouveau téléphone"), chevron()) { BackupUi.import(a) })
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_quiz, L("Quiz & flashcards", "Quiz et fiches"), L("Make multiple-choice questions, course questions or flashcards from a note, a scan or a document", "Créez des QCM, des questions de cours ou des fiches à partir d’une note, d’un scan ou d’un document"), chevron()) { StudyUi.start(a) })
            }, MATCH, WRAP, 0f, 0, 0, 0, 18)

            put(cap(L("Voice and translation", "Voix et traduction")), MATCH, WRAP, 0f, 4, 0, 0, 8)
            put(group {
                put(a.vbox {
                    setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(14))
                    put(a.text(L("Dictation language", "Langue de la dictée"), 16f, Th.ink, true), MATCH, WRAP, 0f, 0, 0, 0, 4)
                    put(a.text(L("Speech to text understands French and English. “Same as the app” follows the language above.", "La dictée comprend le français et l’anglais. « Comme l’app » suit la langue choisie plus haut."), 12.5f, Th.sub).apply { setLineSpacing(0f, 1.1f) }, MATCH, WRAP, 0f, 0, 0, 0, 10)
                    val chipRow = a.hbox()
                    fun draw() {
                        chipRow.removeAllViews()
                        for ((id, label) in listOf("auto" to L("Same as the app", "Comme l’app"), "en" to "English", "fr" to "Français"))
                            chipRow.put(a.chip(label, Store.speechLang == id, 0, { Store.speechLang = id; Store.saveState(); draw() }), WRAP, WRAP, 0f, 0, 0, 8, 0)
                    }
                    draw(); put(chipRow)
                })
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_download_for_offline, L("Offline translation models", "Modèles de traduction hors ligne"), L("See, download or delete the language models used by the translator", "Voir, télécharger ou supprimer les modèles de langue du traducteur"), chevron()) { TranslateUi.modelsSheet(a) })
                if (com.notia.mobile.sys.Recovery.files(a).isNotEmpty()) {
                    put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                    put(row(R.drawable.ic_s_restore_page, L("Recovered notes", "Notes récupérées"), L("Very large notes that were set aside so the app could start", "Notes très volumineuses mises de côté pour que l’app puisse démarrer"), chevron()) { recoveredSheet() })
                }
            }, MATCH, WRAP, 0f, 0, 0, 0, 18)

            put(cap(L("About", "À propos")), MATCH, WRAP, 0f, 4, 0, 0, 8)
            put(aboutCard(), MATCH, WRAP, 0f, 0, 0, 0, 10)
            put(group {
                put(row(R.drawable.ic_s_info, L("About Notia", "À propos de Notia"), L("What Notia does", "Ce que fait Notia"), chevron()) { aboutSheet() })
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_privacy_tip, L("Privacy policy", "Politique de confidentialité"), L("Your data stays on this phone", "Vos données restent sur ce téléphone"), chevron()) { privacySheet() })
            }, MATCH, WRAP, 0f, 0, 0, 0, 18)

            // every way to reach the developer, in one place
            put(cap(L("Contact", "Contact")), MATCH, WRAP, 0f, 4, 0, 0, 8)
            put(group {
                put(row(R.drawable.ic_s_favorite, L("Support Developer", "Soutenir le développeur"), L("Help keep Notia free and improving", "Aidez Notia à rester gratuit et à s’améliorer"), chevron()) { openUrl("https://srichard.site/donate") })
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_person, L("Developer", "Développeur"), "Song Richard  •  srichard.site", chevron()) { openUrl("https://srichard.site") })
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_public, L("Website", "Site web"), SITE, chevron()) { openUrl("https://$SITE") })
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                put(row(R.drawable.ic_s_mail, L("Email", "E-mail"), EMAIL, chevron()) { mail() })
                put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
                // the Telegram logo keeps its own blue, so its tint is removed
                put(row(R.drawable.ic_telegram, L("Join Us on Telegram", "Rejoignez-nous sur Telegram"), "t.me/songtechnologies", chevron()) { openUrl("https://t.me/songtechnologies") }
                    .also { ((it as android.view.ViewGroup).getChildAt(0) as android.widget.ImageView).clearColorFilter() })
            }, MATCH, WRAP, 0f, 0, 0, 0, 16)
            put(a.text(L("© 2026 Notia. All rights reserved.", "© 2026 Notia. Tous droits réservés."), 12f, Th.sub).apply { gravity = Gravity.CENTER }, MATCH, WRAP, 0f, 0, 4, 0, 0)
        }
        root.put(sv, MATCH, 0, 1f)
        drawNotifs()
    }

    // ---------- building blocks ----------
    private fun cap(t: String): View = a.text(t.uppercase(), 12f, Th.sub, true).apply { letterSpacing = 0.08f }

    private fun group(build: LinearLayout.() -> Unit): LinearLayout = a.vbox { background = a.rounded(Th.card, 20f, Th.line); clipRound(20f); build() }

    private fun divider(): View = View(a).apply { setBackgroundColor(Th.line) }

    private fun chevron(): View = a.text("›", 24f, Th.sub)

    private fun sw(on: Boolean, change: (Boolean) -> Unit): Switch = Switch(a).apply {
        isChecked = on
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(0xFFFFFFFF.toInt(), 0xFFB8B4CC.toInt()))
        trackTintList = ColorStateList(states, intArrayOf(Th.accent, Th.line))
        setOnCheckedChangeListener { _, c -> change(c) }
    }

    /** One settings row: accent icon, title + optional sub-line, optional trailing control, optional tap action. */
    private fun row(res: Int, title: String, sub: String?, trailing: View?, onClick: (() -> Unit)?): View = a.hbox {
        minimumHeight = a.dp(60); setPadding(a.dp(16), a.dp(10), a.dp(14), a.dp(10))
        if (onClick != null) { background = a.pressable(android.graphics.Color.TRANSPARENT, 0f); isClickable = true; setOnClickListener { onClick() } }
        put(a.icon(res, Th.accent, 22), a.dp(22), a.dp(22), 0f, 0, 0, 14, 0)
        put(a.vbox {
            put(a.text(title, 16f, Th.ink, true))
            if (sub != null) put(a.text(sub, 12.5f, Th.sub).apply { setLineSpacing(0f, 1.1f) }, MATCH, WRAP, 0f, 0, 3, 0, 0)
        }, 0, WRAP, 1f)
        if (trailing != null) put(trailing, WRAP, WRAP, 0f, 10, 0, 0, 0)
    }

    // ---------- reminders ----------
    private fun drawNotifs() {
        notifBox.removeAllViews()
        if (!Reminders.enabled(a)) {
            notifBox.put(a.vbox {
                background = a.rounded(Th.field, 16f); setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
                put(a.text(L("Notifications are turned off for Notia, so no reminder can reach you.", "Les notifications sont désactivées pour Notia : aucun rappel ne pourra vous parvenir."), 13f, Th.ink).apply { setLineSpacing(0f, 1.15f) })
                put(a.text(L("Open settings", "Ouvrir les réglages"), 14f, Th.accent, true).apply {
                    setPadding(0, a.dp(8), 0, a.dp(4)); isClickable = true
                    setOnClickListener { if (Build.VERSION.SDK_INT >= 33 && !Reminders.hasPermission(a)) Reminders.ask(a) { drawNotifs() } else Reminders.openNotificationSettings(a) }
                }, WRAP, WRAP)
            }, MATCH, WRAP, 0f, 0, 0, 0, 10)
        }
        notifBox.put(group {
            put(row(R.drawable.ic_s_notifications_active, L("Come-back reminder", "Rappel de retour"), L("A gentle nudge after 3, 7, 14 and 30 days without opening Notia", "Un petit rappel après 3, 7, 14 et 30 jours sans ouvrir Notia"),
                sw(Store.remInactive) { c -> Store.remInactive = c; Store.saveState(); Reminders.scheduleIdle(a); if (c) Reminders.ask(a) { drawNotifs() } else drawNotifs() }, null))
            put(divider(), MATCH, 1, 0f, 52, 0, 0, 0)
            put(row(R.drawable.ic_s_bookmark_added, L("Finish your book", "Terminez votre livre"), L("Evening reminder (19:00) for the book you are reading", "Rappel le soir (19:00) pour le livre en cours"),
                sw(Store.remBooks) { c -> Store.remBooks = c; Store.saveState(); Reminders.scheduleReading(a); if (c) Reminders.ask(a) { drawNotifs() } else drawNotifs() }, null))
        })
    }

    // ---------- about ----------
    private fun aboutCard(): View = a.hbox {
        background = a.rounded(Th.card, 20f, Th.line); setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(16))
        put(android.widget.ImageView(a).apply { setImageResource(R.drawable.logo); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; clipRound(14f) }, a.dp(56), a.dp(56), 0f, 0, 0, 14, 0)
        put(a.vbox {
            put(a.text("Notia", 20f, Th.ink, true))
            put(a.text(L("Version ", "Version ") + BuildConfig.VERSION_NAME + "  (build " + BuildConfig.VERSION_CODE + ")", 13f, Th.sub), MATCH, WRAP, 0f, 0, 4, 0, 0)
            put(a.text(L("Notes, tasks, books and a vault. Private and offline.", "Notes, tâches, livres et coffre. Privé et hors ligne."), 12.5f, Th.sub).apply { setLineSpacing(0f, 1.15f) }, MATCH, WRAP, 0f, 0, 6, 0, 0)
        }, 0, WRAP, 1f)
    }

    private fun docSheet(title: String, parts: List<Pair<String?, String>>) {
        val s = Sheet(a, title)
        for ((h, body) in parts) {
            if (h != null) s.body.put(a.text(h, 15f, Th.accent, true), MATCH, WRAP, 0f, 0, 10, 0, 4)
            s.body.put(a.text(body, 14f, Th.ink).apply { setLineSpacing(0f, 1.25f) }, MATCH, WRAP, 0f, 0, 0, 0, 4)
        }
        s.body.put(a.pill(L("Close", "Fermer"), false) { s.dismiss() }, MATCH, WRAP, 0f, 0, 16, 0, 0)
        s.show()
    }

    private fun aboutSheet() = docSheet(L("About Notia", "À propos de Notia"), listOf(
        null to L("Notia is a calm, private place for everything you want to remember and learn: notes, books, an AI study assistant, a camera text reader, an offline translator, dictation, tasks and passwords. It works offline and stays on your phone. Version ${BuildConfig.VERSION_NAME}.",
            "Notia est un endroit calme et privé pour tout ce que vous voulez retenir et apprendre : notes, livres, assistant d’étude IA, lecteur de texte par caméra, traducteur hors ligne, dictée, tâches et mots de passe. Il fonctionne hors ligne et reste sur votre téléphone. Version ${BuildConfig.VERSION_NAME}."),
        L("Notes", "Notes") to L("A rich editor with headings, lists, colours, highlights, images, links, tables, formulas, charts and stylus handwriting. Dictate, read text with the camera or translate from inside a note. Categories, search, and export or share as PDF, Word or text.",
            "Un éditeur riche : titres, listes, couleurs, surlignages, images, liens, tableaux, formules, graphiques et écriture au stylet. Dictez, lisez du texte avec la caméra ou traduisez depuis une note. Catégories, recherche, export et partage en PDF, Word ou texte."),
        L("Notia Lens", "Notia Lens") to L("Point the camera at printed or written text, tap the shutter, select the lines you want and copy them, translate them or save them as a note. A photo from the gallery works too.",
            "Pointez la caméra vers du texte imprimé ou écrit, touchez l’obturateur, sélectionnez les lignes voulues puis copiez-les, traduisez-les ou enregistrez-les en note. Une photo de la galerie fonctionne aussi."),
        L("Translator", "Traducteur") to L("Translate text, or whole documents (PDF, EPUB, MOBI, DOCX, TXT, up to hundreds of pages) between French, English and 19 other languages, on your phone with Google ML Kit. Headings, paragraphs and lists keep their order, and the result is saved as a separate note you can export as PDF.",
            "Traduisez du texte, ou des documents entiers (PDF, EPUB, MOBI, DOCX, TXT, jusqu’à plusieurs centaines de pages) entre le français, l’anglais et 19 autres langues, sur votre téléphone avec Google ML Kit. Titres, paragraphes et listes gardent leur ordre, et le résultat est enregistré comme note séparée exportable en PDF."),
        L("Dictation", "Dictée") to L("Speech to text in French and English with start, pause, stop and cancel. Edit the text before you insert it. Also available as voice messages to the AI.",
            "Dictée en français et en anglais avec démarrer, pause, arrêter et annuler. Modifiez le texte avant de l’insérer. Aussi disponible pour envoyer des messages vocaux à l’IA."),
        "Notia AI" to L("Ask anything in the AI tab, send a picture of an exercise or a course page, and keep your chat history on the phone. In a book, the AI answers from the document and, when it is not there, from general knowledge, and says which. Answers can be short or detailed (up to 2000 words); maths is shown as proper formulas. It is a free, limited model: it can be wrong, so verify important answers.",
            "Posez toutes vos questions dans l’onglet IA, envoyez la photo d’un exercice ou d’une page de cours, et gardez l’historique sur le téléphone. Dans un livre, l’IA répond d’après le document et, s’il n’y est pas, d’après ses connaissances générales, en le précisant. Les réponses peuvent être courtes ou détaillées (jusqu’à 2000 mots) ; les maths s’affichent en vraies formules. C’est un modèle gratuit et limité : il peut se tromper, vérifiez les réponses importantes."),
        L("Library", "Bibliothèque") to L("Read PDF, EPUB, MOBI, DOCX, TXT, HTML and comics with progress, reading time, bookmarks, highlights and a table of contents. Notia reopens every book exactly where you stopped.",
            "Lisez vos livres PDF, EPUB, MOBI, DOCX, TXT, HTML et BD avec progression, temps de lecture, marque-pages, surlignages et sommaire. Notia rouvre chaque livre exactement là où vous vous êtes arrêté."),
        L("Tasks", "Tâches") to L("Add a task with a date and time and Notia rings like an alarm, with Done and Snooze buttons.",
            "Ajoutez une tâche avec date et heure : Notia sonne comme une alarme, avec les boutons Terminé et Reporter."),
        L("Vault", "Coffre") to L("Store passwords encrypted with a PIN or password that only you know.",
            "Gardez vos mots de passe chiffrés par un code ou un mot de passe que vous seul connaissez."),
        L("Wi-Fi transfer", "Transfert Wi-Fi") to L("Send notes between your devices on the same Wi-Fi, or sync from Notia Desktop with a QR code.",
            "Envoyez des notes entre vos appareils sur le même Wi-Fi, ou synchronisez depuis Notia Desktop avec un QR code."),
        L("Community", "Communauté") to L("Join us on Telegram: t.me/songtechnologies. Made by Song Richard, srichard.site.",
            "Rejoignez-nous sur Telegram : t.me/songtechnologies. Créé par Song Richard, srichard.site."),
    ))

    private fun privacySheet() = docSheet(L("Privacy policy", "Politique de confidentialité"), listOf(
        null to L("Last updated: December 2026", "Dernière mise à jour : décembre 2026"),
        L("In short", "En bref") to L("Notia has no account, no analytics, no tracking and no ads. We do not collect your data and we cannot see it. Your notes, tasks, books and passwords stay on your phone.",
            "Notia n’a ni compte, ni statistiques, ni suivi, ni publicité. Nous ne collectons pas vos données et ne pouvons pas les voir. Vos notes, tâches, livres et mots de passe restent sur votre téléphone."),
        L("What is stored on your phone", "Ce qui est stocké sur votre téléphone") to L("Notes (text, images, tables), categories, tasks and their reminder times, the books you add with covers, reading progress, bookmarks and highlights, your settings, and your vault entries. All of it lives in Notia's private storage, which other apps cannot read. Notia disables Android cloud backup, so uninstalling the app permanently deletes this data.",
            "Notes (texte, images, tableaux), catégories, tâches et heures de rappel, livres ajoutés avec couvertures, progression de lecture, marque-pages et surlignages, réglages et entrées du coffre. Tout se trouve dans le stockage privé de Notia, inaccessible aux autres applications. Notia désactive la sauvegarde cloud d’Android : désinstaller l’application supprime définitivement ces données."),
        L("Vault", "Coffre") to L("Vault entries are encrypted with AES-256-GCM using a key held in the Android Keystore and protected by your PIN or password. If you forget it, the vault cannot be recovered. It can only be reset, which deletes its content.",
            "Les entrées du coffre sont chiffrées en AES-256-GCM avec une clé conservée dans l’Android Keystore et protégée par votre code ou mot de passe. En cas d’oubli, le coffre est irrécupérable : on ne peut que le réinitialiser, ce qui supprime son contenu."),
        L("Network use", "Utilisation du réseau") to L("Notia connects to a network when you start a Wi-Fi transfer or a desktop sync (only to devices on your local network), when you use the AI, and to let Google Play services download the text-recognition model and the translation language models (about 30 MB each, once). After that, translation, text reading and dictation (with an offline voice pack) work without internet. The AI is optional: only if you add your own free Groq API key, your question and the few passages of the book needed (or the text read from a picture you send, or the picture itself when it has no text) are sent to Groq; your chats, history and pictures stay on this phone, and your key stays encrypted here. Dictation uses your phone's speech service, which may send audio to its provider when no offline pack is installed. Check Groq's and Google's privacy policies before using these on private documents. Transfers use a secret address or short code and are not encrypted, so use trusted Wi-Fi. Links you tap open in your browser. Scanning a QR code uses Google Play services' code scanner.",
            "Notia se connecte à un réseau lorsque vous lancez un transfert Wi-Fi ou une synchronisation avec le bureau (uniquement vers des appareils de votre réseau local), lorsque vous utilisez l’IA, et pour que les services Google Play téléchargent le modèle de reconnaissance de texte et les modèles de langue de traduction (environ 30 Mo chacun, une seule fois). Ensuite, traduction, lecture de texte et dictée (avec un pack vocal hors ligne) fonctionnent sans Internet. L’IA est facultative : uniquement si vous ajoutez votre propre clé Groq gratuite, votre question et les quelques passages du livre nécessaires (ou le texte lu dans une image que vous envoyez, ou l’image elle-même si elle n’a pas de texte) sont envoyés à Groq ; vos discussions, votre historique et vos images restent sur ce téléphone, et votre clé reste chiffrée ici. La dictée utilise le service vocal de votre téléphone, qui peut envoyer l’audio à son fournisseur si aucun pack hors ligne n’est installé. Consultez les politiques de confidentialité de Groq et de Google avant de les utiliser sur des documents privés. Les transferts utilisent une adresse secrète ou un code court et ne sont pas chiffrés : utilisez un Wi-Fi de confiance. Les liens touchés s’ouvrent dans votre navigateur. Le scan de QR code utilise le scanner de code des services Google Play."),
        L("Permissions", "Autorisations") to L("Camera: only inside Notia Lens, to read text live; nothing is recorded or sent. Microphone: only while you dictate or send a voice message. Notifications and alarms: to ring your task reminders, the reminders you enable and the progress of a long translation. Foreground service and wake lock: to keep a long translation running. Start at boot: to restore reminders after a restart. Internet: Wi-Fi transfer, model downloads and the AI (optional). Storage (Android 9 and older only): to save scans and PDFs in Documents/Notia.",
            "Appareil photo : uniquement dans Notia Lens, pour lire le texte en direct ; rien n’est enregistré ni envoyé. Micro : uniquement pendant la dictée ou l’envoi d’un message vocal. Notifications et alarmes : rappels de tâches, rappels activés et progression d’une longue traduction. Service au premier plan et verrou d’éveil : pour garder une longue traduction en marche. Démarrage : restaurer les rappels après un redémarrage. Internet : transfert Wi-Fi, téléchargement des modèles et IA (facultatif). Stockage (Android 9 et antérieur uniquement) : enregistrer scans et PDF dans Documents/Notia."),
        L("Backups", "Sauvegardes") to L("Export my data writes your notes (and, if you choose, your saved passwords) into one file locked with AES-256-GCM and a password you choose. The file stays where you save it; Notia never uploads it. If you forget the password, the file cannot be opened.",
            "Exporter mes données écrit vos notes (et, si vous le souhaitez, vos mots de passe enregistrés) dans un seul fichier verrouillé en AES-256-GCM avec un mot de passe de votre choix. Le fichier reste là où vous l’enregistrez ; Notia ne l’envoie jamais. En cas d’oubli du mot de passe, le fichier est impossible à ouvrir."),
        L("Sharing and export", "Partage et export") to L("When you share or export a note, the file goes to the app you choose. What that app does with it is covered by its own policy.",
            "Lorsque vous partagez ou exportez une note, le fichier est transmis à l’application que vous choisissez. Son traitement dépend de la politique de cette application."),
        L("Your control", "Votre contrôle") to L("You can delete any note, task, book or password inside the app, reset the vault, and turn every reminder off in Settings.",
            "Vous pouvez supprimer toute note, tâche, livre ou mot de passe dans l’application, réinitialiser le coffre et désactiver chaque rappel dans les réglages."),
        L("Changes and contact", "Modifications et contact") to L("If this policy changes, the new version will appear here. Questions: $EMAIL or $SITE.",
            "Si cette politique change, la nouvelle version apparaîtra ici. Questions : $EMAIL ou $SITE."),
    ))

    private fun recoveredSheet() {
        val s = Sheet(a, L("Recovered notes", "Notes récupérées"))
        val files = com.notia.mobile.sys.Recovery.files(a)
        if (files.isEmpty()) { s.body.put(a.text(L("Nothing here.", "Rien ici."), 14f, Th.sub)); s.show(); return }
        s.body.put(a.text(L("Nothing was deleted. Export a note as PDF to read it in the library, or remove it when you no longer need it.", "Rien n’a été supprimé. Exportez une note en PDF pour la lire dans la bibliothèque, ou retirez-la quand vous n’en avez plus besoin."), 13.5f, Th.sub).apply { setLineSpacing(0f, 1.2f) }, MATCH, WRAP, 0f, 0, 0, 0, 12)
        for (f in files) s.body.put(a.vbox {
            background = a.rounded(Th.card, 16f, Th.line); setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(8))
            put(a.text(com.notia.mobile.sys.Recovery.titleOf(f), 15f, Th.ink, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            put(a.text((f.length() / 1024).toString() + " KB", 12f, Th.sub), MATCH, WRAP, 0f, 0, 2, 0, 6)
            put(a.hbox {
                put(a.text(L("Export as PDF", "Exporter en PDF"), 13.5f, Th.accent, true).apply { setPadding(0, a.dp(8), a.dp(16), a.dp(8)); isClickable = true; setOnClickListener {
                    a.toast(L("Building the PDF…", "Création du PDF…"))
                    Thread {
                        val html = try { f.readText() } catch (e: Throwable) { "" }
                        a.post(Runnable { com.notia.mobile.sys.PdfJob.make(a, com.notia.mobile.sys.Recovery.titleOf(f), html) { pdf, why -> if (pdf != null) com.notia.mobile.sys.Exporter.shareFile(a, pdf, com.notia.mobile.sys.Exporter.MIME_PDF) else a.toast(L("The PDF could not be created ($why).", "Le PDF n’a pas pu être créé ($why).")) } })
                    }.start()
                } })
                put(a.text(L("Remove", "Retirer"), 13.5f, Th.sub, true).apply { setPadding(0, a.dp(8), a.dp(8), a.dp(8)); isClickable = true; setOnClickListener {
                    a.confirm(L("Remove this note?", "Retirer cette note ?"), L("It is deleted from this phone.", "Elle est supprimée de ce téléphone."), L("Remove", "Retirer")) { f.delete(); s.dismiss(); a.start(Tabs.settingsIndex()) }
                } })
            })
        }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        s.show()
    }

    private fun openUrl(u: String) { try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (e: Exception) { a.toast(L("No app can open this link.", "Aucune application ne peut ouvrir ce lien.")) } }

    private fun mail() {
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_EMAIL, arrayOf(EMAIL))
            .putExtra(Intent.EXTRA_SUBJECT, "Notia ${BuildConfig.VERSION_NAME}")
            .putExtra(Intent.EXTRA_TEXT, "\n\n—\nNotia ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}")
        try { a.startActivity(i) } catch (e: Exception) { a.toast(L("No email app found. Write to $EMAIL", "Aucune application e-mail. Écrivez à $EMAIL")) }
    }

    private fun setLang(l: String) { if (Store.lang == l) return; Store.lang = l; Store.saveState(); Store.flush(); Reminders.channels(a); a.start(Tabs.settingsIndex()) }

    override fun view(): View = root
    override fun onShow() { drawNotifs() }
}
