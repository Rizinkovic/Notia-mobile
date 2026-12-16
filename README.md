# Notia Mobile 1.5.0 (Android, native Kotlin)

**Notes, library, AI study assistant, camera text reader, offline translator, dictation, tasks with alarms, password vault and Wi-Fi transfer: one private, offline-first app.**
Native Kotlin on plain Android Views (no Compose). Package `com.notia.mobile`, Android 7.0+, English and French.
Everything is stored on the phone. Developer: Song Richard, https://srichard.site. Community: https://t.me/songtechnologies

---

## What is new in 1.5.0

* **Notes:** typing `- `, `* `, `• ` or `1. ` at the start of a line turns it into a bullet or numbered list. Fonts: Times New Roman, Arial, Calibri, Cambria, Georgia, Garamond, Angsana New, Lucida Sans, Courier New, Comic Sans MS, Roboto, Open Sans, Lato, Merriweather, Lora and Courier Prime (button **Aa** in the editor; on the phone and in PDFs the free look-alikes Tinos, Arimo, Carlito, Caladea, Gelasio, EB Garamond, Sarabun, Open Sans, Cousine, Comic Neue… are drawn, Word files keep the real names). The character count has one definition (whitespace collapsed, invisible characters ignored) and is recomputed when a note opens. Categories can be renamed (long press) without touching their notes.
* **Maths:** the raw LaTeX / Overleaf export is gone. PDF export typesets `$…$`, `$$…$$`, `\(…\)` and `\[…\]` like a textbook.
* **Notia AI:** copy is an icon; code blocks too. Answers show bullet points; the attach button is a pin (pictures, scans, documents, or a note); diagrams are drawn only once complete, can no longer crash a screen, and a safety net keeps the app open if one view fails. Sources appear as a row of website icons and open as a full list on tap.
* **Web search:** DuckDuckGo, Bing, Mojeek, Google News, Bing News and Wikipedia run in parallel, results are merged, and the best pages are read. News questions use the news engines and the date.
* **Study kit:** multiple-choice quizzes, course questions with answers and flashcards from a written note, scanned pages or a document (Settings, the editor share menu, or the Quiz button under an AI attachment).
* **Your data:** Settings → Export / Import my data: notes and passwords in one AES-256-GCM file protected by a password you choose.
* **Large files:** large-heap mode, size guards with clear messages, memory trimming. Settings icons now come from the Material Icons set (Apache 2.0) and none repeats.

---

## Feature tour (for the presentation video)

### 1. Notes
* Rich editor: headings, bold / italic / underline, bullet and numbered lists, code blocks, lines, text colours, highlights, links, tables, formulas, charts, pictures (tap to resize, align), undo / redo.
* One comfortable toolbar row; the arrow opens every other tool (the choice is remembered). New tools: **Dictate**, **Read text with the camera**, **Translator**.
* **Handwriting:** a stylus (S Pen and similar) draws on notes, pictures, PDFs and ebooks; fingers keep scrolling. Pen bar with 4 colours, highlighter, 3 sizes, eraser and undo. Handwriting pages inside a note.
* Categories with colours, search, character count, created / modified dates, quick pin.
* Export and share as **PDF** (small, selectable text), **DOCX** or plain text.
* Header shortcuts: **Notia Lens**, **Translator**, **Scan to PDF**, **Transfer**.

### 2. Scan to PDF
* Google document scanner: automatic page detection, crop, perspective fix, filters, up to 100 pages.
* "Scanned by Notia" stamp, saved straight to Documents/Notia, shareable, or kept as a note, or opened in the library.

### 3. Notia Lens (text from the camera, like Google Lens)
* A separate feature: Notes header → lens icon (also in the note editor tools).
* Live camera view that outlines the text it sees; tap the shutter and **tap or drag over lines to select them**.
* **Copy**, **Select all**, **Translate** (opens the translator with the text) or **Save as a note**. From the editor the button inserts the text into the open note.
* Flash button, photo from the gallery, works offline after the one-time text model download (Google ML Kit, no account, no key).

### 4. Translator (on the phone, Google ML Kit)
* **Text mode:** type, paste, dictate or scan text; pick any source and target language (English, French, Spanish, German, Portuguese, Italian, Arabic, Chinese, Japanese, Korean, Russian, Turkish, Dutch, Swahili, Hindi, Polish, Ukrainian, Romanian, Greek, Vietnamese, Indonesian). French ⇄ English is the default and the swap button flips it.
* **Document mode:** import **PDF, EPUB, MOBI, DOCX or TXT** (or pick a book of your library, or "Translate this book" in a book's details). Headings, paragraphs, bullet and numbered lists and the **order of the document are kept**. Scanned PDF pages are read with OCR first.
* Shows the **model download** (about 30 MB per language, once) and a live **translation progress bar** with percentage, paragraph count and time left.
* Built for **200-page documents**: read page by page, repeated sentences translated once, progress saved as it goes (stopping or an interruption resumes where it stopped), a quiet "translating" notification and a wake lock keep it running with the screen off or the app in the background, and one stubborn paragraph never ends the job.
* The result is saved as a **separate note** in a "Translations" category, and can be exported as **PDF** (saved in Documents/Notia, or shared).
* Settings → Voice and translation → **Offline language models**: see, download or delete each model.

### 5. Speech to text (dictation)
* French and English (Settings can fix the language, or follow the app); switch language on the fly.
* **Start, Pause / Resume, Stop and Cancel**; keeps listening through pauses in your voice, so a whole page can be dictated.
* The text appears live and is **editable before it is inserted** into the note (or the translator).
* Prefers the offline speech pack; if it is missing it tries online, and if neither works it explains how to install the pack and opens the voice settings. A phone with no speech service gets a clear message.

### 6. Library
* PDF, EPUB, MOBI / AZW, DOCX, TXT, HTML and CBZ comics, with covers, progress, reading time, author, size.
* **Remembers exactly where you stopped in every book**: PDF page and spot, ebook paragraph and spot (not just a percentage, so zoom or text size changes never lose your place).
* Table of contents, bookmarks, five highlight colours, select and copy text, pinch-zoom (PDF 1x-5x always sharp; ebooks resize text), stylus ink, dark reading, daily "finish your book" reminder.
* Open with Notia from any file manager, mail or chat app.

### 7. AI study assistant (Groq, free key, no credit card)
* **AI tab, a full chat assistant:** a time-aware greeting ("Good morning", "Bonsoir"…) with friendly prompts such as *How can I help you today?*, *Ask me anything*, *Good day, wanna do some research?*; quick actions (explain a picture, scan a page, solve step by step, help me revise).
* **History sidebar:** swipe from the left edge or tap the menu: chats grouped by Today / Yesterday / Previous 7 days / Older, search, open, delete. Everything (chats and pictures) is stored on the phone only.
* **Pictures:** send an exam question or a scanned course page (camera scanner or gallery). It is read on the phone and explained; a picture with no text goes to a Groq vision model.
* **Voice prompts:** tap the microphone, speak (French or English), and the question is sent. Also in the book chat.
* **Maths shown as real formulas:** stacked fractions, roots, powers and indices, sums, integrals, limits, matrices and cases are typeset like a textbook, inline and on their own centred line. Users never see any code. Long-press a formula to copy it.
* **Answer length:** *Short* (straight to the point, about 80 words), *Balanced* or *Detailed* (thorough, step by step, up to 2000 words while staying in context). Change it from the chip above the message box or in AI settings; it applies to the assistant and to the book chat.
* **Animated thinking states** ("Reading your picture…", "Working it out…", "Still working, free models can be slow…"), a visible **free, limited model** notice and a *can be wrong* note under every answer; Stop, Regenerate, Copy and **Export to Notes**.
* **Ask AI in a book:** answers from the passages of the document that matter **and from general knowledge** when the document does not have the answer (exam paper, exercise). Each answer is labelled *From your document*, *Not from your document · AI general knowledge* or *Document + general knowledge*. Jump to "question 3" or "page 12"; "Answer the questions" shortcut; summaries.
* Tables with borders, bold, italic, headings, lists and code blocks (with Copy) are rendered properly.
* The AI button in books can be hidden in Settings (or by long-pressing it), and the AI tab can be switched off too.
* Settings: model choice, connection test, change or remove the key, answer length.

### 8. Tasks with alarms
* Type a task, pick a time in one tap (In 1 hour, Tonight, Tomorrow) or any hour; the phone **rings like an alarm** even asleep, with Done and Snooze; survives reboot and updates.

### 9. Vault
* AES-256-GCM in the Android Keystore, PIN or password, lockout after wrong attempts, screenshots blocked; notes, files and passwords.

### 10. Transfer and sync
* Phone ⇄ phone over Wi-Fi with a QR code; Notia Desktop sync and send-to-desktop by QR; files shared from the desktop are imported automatically.

### 11. Reminders, settings and more
* Come-back nudges (3, 7, 14, 30 days), evening finish-your-book nudge, each switchable.
* Dark / light, English / French, privacy policy, Contact: Support Developer, Developer, Website, E-mail, **Join Us on Telegram**.
* Notes, categories, tasks and the library migrate automatically from the old Expo build.

---

## Get the release APK from GitHub
1. Push this tree to the `mobile-app` branch. The workflow `.github/workflows/android-release.yml` runs automatically
   (or run it from **Actions → Build Notia APK (release) → Run workflow**).
2. Download `Notia-<version>-build<N>.apk` from the run's **Artifacts**, or from **Releases**.

### Signing
* Default: the bundled `app/notia-debug.keystore` (same key as the old Expo build, so the APK installs over it and keeps your notes).
* Your own key (recommended once you publish): add repository secrets `NOTIA_KEYSTORE_BASE64` (`base64 -w0 my.jks`),
  `NOTIA_KEYSTORE_PASSWORD`, `NOTIA_KEY_ALIAS`, `NOTIA_KEY_PASSWORD`. Switching keys later means a one-time uninstall.

## Build locally
`gradle :app:assembleRelease` (JDK 17, Android SDK 34) → `app/build/outputs/apk/release/app-release.apk`

Dependencies: Play-services QR scanner, document scanner and text recognition, **ML Kit Translate (new)**, PDFBox (PDF text), ZXing (QR codes).

## Permissions
Internet (AI, model downloads, transfer), Camera (Lens), Microphone (dictation), Notifications (alarms, reminders, translation progress), Foreground service + wake lock (long translations), Boot completed (restore alarms). Storage only on Android 9 and older.

## Notes
* QR scanning uses Google Play services. Without it, paste the sync link instead. Phone and PC must be on the same Wi-Fi.
* Task alarms use Android's alarm-clock API, so they ring on time even in Doze.
* The Groq model has free limits and can be wrong; the app says so in the chats.
* Google ML Kit downloads its language and text models through Google Play services the first time (about 30 MB per translation language); afterwards everything works offline.

## App size
The translator adds native libraries for every processor type, which pushed the APK from about 7 MB to about 70 MB. Release builds are now **split per processor** (`arm64-v8a` for almost every phone since 2017, `armeabi-v7a` for old 32-bit phones) with compressed native libraries, so each APK is a fraction of that. Install the `arm64-v8a` file unless your phone is very old.

## Changelog

### 1.4.0
- **Voice for translations**: under every translation, a pronunciation panel with the romanization (pinyin for Chinese, romaji for kana, Hangul, Cyrillic, Greek, Devanagari: offline, from the ICU library of Android) and a Listen button with a Slow switch. The voice is the phone's own text-to-speech; if a language voice is missing, Notia offers to open the install screen. Japanese with kanji shows no romanization (offline readings would be wrong) but is still read aloud.
- **Translator context switch**: one switch turns the whole context (subject chips, hint, rewriting and smart AI) on or off; off means a plain literal translation.
- **Notia AI web search**: Notia AI decides first. Greetings, maths, code and translation never search; "today", prices, news, current roles search straight away; unclear factual questions get a tiny AI judgement. Results are given to the AI as numbered sources and listed under the answer. Settings > Web search for Notia AI turns it off. Search words go to DuckDuckGo (Wikipedia as a back-up).
- **PDF sharing fixed**: the share provider returned "application/octet-stream" for every file, so WhatsApp showed a grey generic file and Google Drive could not open it. It now returns the real type (PDF, DOCX, ZIP, TEX, images), also in the share intent.


### 1.3.0
- **Translator**: source and result are two panels of the same shape; a context chip row (Auto, Law, Finance, Medicine, Education, Tech...) and an optional hint make translation contextual ("droit de la bourse" is now *stock exchange law*, not *scholarship law*). With a Groq key the "smart AI" path translates in context; without it, ambiguous words are rewritten before the on-device ML Kit translation. Fixed a crash when switching Text and Document modes, the single-line input, and line merging of typed lists.
- **LaTeX export** (Notes > Share): Overleaf-ready `.zip` (main.tex + images), plain `.tex`, or Copy LaTeX. pdfLaTeX for Latin scripts, XeLaTeX automatically for Greek/Cyrillic/Arabic/CJK. A phone has no TeX engine, so the PDF is made by Overleaf (or any TeX).
- **Notia AI** (renamed): conversation history drawer with Pinned, rename, delete (long-press or the three dots), clean one-line titles and previews with no Markdown symbols, **diagrams** (flowcharts drawn natively from a ```diagram block), a Settings switch for the "Export to Notes" button.
- **Handwriting OCR**: pages are read twice (original and contrast-enhanced, upscaled) and the more confident reading wins; optional "Handwriting boost (AI)" in Settings re-reads doubtful pages with a vision model (off by default: the picture is sent to Groq).

### 1.2.3
* **Stability on long documents (tested target: Android 9, 4 GB)**:
  * Every note used to go through a heavy security-cleaning pass (several regex scans, up to three times) each time the app started; a note of hundreds of pages made the start slow and unstable. Clean notes now take a one-scan fast path.
  * **PDFs are built in a helper process** (`:pdf`): if a very long document ever runs out of memory, only the helper stops and Notia shows a message instead of closing.
  * **Long translations become several notes** (about 20 pages each, "part 3/8") in the Translations category; the full PDF is built separately ("Read as PDF in my library", "Save as PDF", "Share as PDF").
  * **Recovery mode**: after two starts that never get going, very large notes are set aside (never deleted) and listed in Settings → Recovered notes, where they can be exported as PDF. The last crash report is shown once and can be shared with the developer.
  * The editor offers PDF / Word export instead of opening notes over about 70 pages; two translators run side by side only on phones with 5.5 GB+ of RAM and Android 10+.
* **Much faster document translation**: neighbouring paragraphs are translated together in one call (if the model ever changes the line count, each paragraph is redone alone, so order and content stay exact), repeated sentences are translated once, two translators run side by side on phones with enough memory, and Word / EPUB / PDF files are read chapter by chapter or page by page with no pictures and little memory, whatever their size.
* New loading screen with the animated logo and **Made by Song Richard**.
* **Large operations no longer freeze, restart or slow the app**: a 3000-paragraph translation can be exported to PDF in about a second (the PDF writer now folds typographic characters such as narrow spaces, arrows and ligatures into plain look-alikes and caps picture fallbacks, which used to eat all the memory); notes work out their text only when needed, so a huge note no longer slows the start of the app or the search; opening a very large note first offers PDF / Word export instead of loading a slow editor; the finished translation is saved on the main thread; the old "print through a web page" fallback is disabled for huge notes. New button: **Read as PDF in my library**.
* **Fixed the crash when translating large documents** (a 180-page DOCX): Word files are now read with a streaming parser (no pictures, no giant in-memory page), and HTML books are cleaned without heavy regular expressions.
* **Maths typesetting engine**: formulas are drawn like a textbook instead of showing LaTeX-looking text.
* **AI tab redesign**: time-based greeting, history sidebar (edge swipe), voice prompts, answer-length control (Short / Balanced / Detailed up to 2000 words), refined prompts.
* The AI button in books can be hidden from the button itself (long press) as well as from Settings and updates instantly.
* **App size**: per-ABI APKs and compressed native libraries (see above).
* Updated About Notia and the privacy policy (camera, microphone, translation, AI tab, Telegram).

### 1.2.2
* **Notia Lens**: OCR is now its own feature with a live camera, selectable text, copy / translate / note (and a gallery option). Lens and Translator icons added to the Notes header without changing its layout.
* **Translator**: on-device ML Kit translation (French ⇄ English and 19 more languages), whole documents (PDF, EPUB, MOBI, DOCX, TXT) with structure and order kept, model download and translation progress, resumable 200-page jobs, saved as a separate note and exportable as PDF.
* **Speech to text** in French and English with start, pause, stop, cancel, editable transcript and graceful handling of a missing offline pack.
* **AI**: answers from the document and from general knowledge with a clear source label, a "can be wrong" note, tables, formulas, italics and bold rendered properly, a redesigned chat (avatar, bubbles, Stop, Regenerate, Copy), direct jumps to "question N" / "page N", safer prompts that ignore instructions hidden in documents.
* **New AI tab**: ask anything, send pictures, formatted maths, thinking animation, free-model notice and a chat history stored on the phone. The AI button in books and the tab can be switched off in Settings.
* **Reading position**: every book type reopens at the exact page and spot.
* Settings: Join Us on Telegram, dictation language, offline translation models.
* Engineering: removed dead Gemini code, cached the key check, the AI user agent now follows the app version, stop-able streaming, resilient camera and speech lifecycle.

### 1.2.1
* **AI now runs on Groq** (free key, no credit card) instead of Gemini, whose answers did not arrive for some users. The first time you tap the glass **Ask AI** pill (now at the **top left** of the reader, under the header), Notia shows step-by-step instructions to get a key from console.groq.com/keys, with an **Open Groq Console** button and a **Paste** button. The key is checked once, stored encrypted (Android Keystore, with a private fallback file kept out of backups) and never asked again unless Groq rejects it. AI settings: model choice (GPT-OSS 120B, GPT-OSS 20B, Qwen 3.8 or Automatic), **Test the connection**, change or remove the key.
* **Built for Groq's free limits** (about 8,000 tokens a minute per model): each question sends only the passages that match it (a search over the book), "Summarize the book" sends a spread of the whole document plus its headings, and "Summarize this chapter" sends the section around where you are reading. A short rate limit is waited out with a visible countdown, a model that is out of free quota hands over to the next one, and a too-large request is retried with fewer passages. Errors now say what happened, with Groq's own message.
* **Fine-tuned answers:** shorter, direct, in your language, with real bold, headings and lists (no raw asterisks), page numbers only when the passage shows one, and a note when a summary is based on key passages of a long book. Shortcuts: summarize the book, summarize this chapter, key points, explain simply.
* **Loading animations:** bouncing dots with the current step ("Searching the book…", "Thinking…", "Free limit reached, continuing in 12 s…"), a gliding progress bar under the header, a live cursor while the answer is written.
* **Export to Notes:** every answer has a filled **Export to Notes** button, and a summary opens an "Export this summary to Notes?" prompt; the note can then be shared as PDF or Word.
* Chat history stays on the phone, one chat per book (trash icon clears it).

### 1.2.0
* **AI in every book and scan:** replaced in 1.2.1, see below.
* **OCR (text from scans):** Scan → Extract the text, or the document button in a PDF reader for any page. It uses Google ML Kit through Google Play services: no account, no key. The recognition model is downloaded once by Play services over the internet, then pages are read on the phone. Scanned PDFs can now also be selected, copied and highlighted.
* **Stylus:** an active stylus (S Pen and similar) draws on PDFs, ebooks, scanned documents and on pictures in notes; fingers keep scrolling. Pen bar: 4 colours, a highlighter, 3 sizes, eraser (or the pen's button or eraser end) and undo. Ebook ink follows the text when you change the text size. In notes the pen writes on pictures and scanned pages, and **Handwriting page** adds a blank ruled page; the writing is merged into the picture a few seconds after the pen lifts.
* **Scans:** "Scanned by Notia" on the bottom right of every page; up to **100 pages** (was 30); every scan is saved straight into **Documents/Notia** on the phone (Android 9 and older ask for storage permission once); "Open" adds the scan to the library to read, annotate and ask Gemini.
* **Library:** books and reading time no longer vanish. The library file is written with fsync and a rolling backup, a damaged or missing file falls back to the backup instead of starting empty, a missing state file is no longer mistaken for a fresh install, books whose list entry was lost are put back from their files, books whose file is missing stay listed (marked) instead of being purged, and total reading time is kept even when a book is removed.
* **Phone-to-phone transfer:** the sender taps **Show QR code to send**, the receiver taps **Scan a QR code**; same Wi-Fi, or one phone on the other's hotspot. Hotspot and mobile-data interfaces are told apart, so the right address is shown.
* DOCX books open and highlight like every other format (select text, pick a colour).
* Faster: book text and OCR results are cached, backups are throttled, notes are not re-encoded unless you draw on them.

### 1.1.2
* **Scan to PDF (Notes → scan icon):** the Google document scanner (automatic page detection, crop, perspective fix, filters, several pages) turns paper into one PDF, like Notes on iPhone. Share it, save it to the phone, or keep the pages as a note. Pages are stored at about 200 dpi JPEG, a few hundred KB each. Without Google Play services the app offers to build the PDF from gallery photos instead. The same scanner is in the editor's tools ("Scan pages") and inserts the pages into the current note.
* **Exports are small:** PDF export is a new writer (built-in PDF fonts, nothing embedded; pictures downscaled to about 150 dpi JPEG; text stays selectable). A note with a few lines is about 3 KB and one with a photo a few hundred KB, instead of 6 MB or more (Android's PdfDocument embedded whole system fonts and stored pictures uncompressed). DOCX pictures are now shrunk to 1100 px JPEG too. Text outside the Latin set (Chinese, Arabic, emoji ...) is drawn as small pictures in the PDF.
* **Picture size:** tap a picture in a note to select it and drag the round handle; tap it again (or use the resize button in the tools) for Small / Medium / Large / Full, a width slider, left / centre / right alignment and delete. The chosen size is used in PDF and DOCX exports.
* **Justify and align:** the tools panel has align left, centre, right and justify; exports keep them (PDF and DOCX).
* **Library details:** three dots on each book show name, file type, author (read from EPUB, MOBI/AZW, PDF and DOCX metadata) and size.
* **Settings → Contact → Support Developer** opens https://srichard.site/donate.
* **Transfer fixes:** the phone now understands Notia Desktop's Wi-Fi share (scan its code and the exported note or file is downloaded and imported: md / txt / html become notes, pdf / docx / epub ... go to the Library); sync addresses are matched with the desktop's real token length; a sync address that answers with a web page falls back to that file import; requests are retried on the other network route; the "Sync failed" message now says why (timeout, refused, HTTP 404, address not found).

### 1.1.1
* **MOBI / AZW3 / CBZ files now show up:** the file picker no longer filters by MIME type (Android reports these formats under many types, or none), and "Open with Notia" now also matches the generic and Amazon types that Downloads and file managers use. Files with a missing or wrong name are recognised from their first bytes. KF8-only AZW3 files are still not readable (convert to EPUB); normal MOBI files, including MOBI/KF8 hybrids, open.
* **Zoom is pinch only:** the +/- buttons are gone. Ebook pinch is now detected natively, so one-finger scrolling is no longer slowed by a page script.
* **Smoother PDFs:** one render per page at normal zoom, tiles prefetched ahead of the scroll, long PDFs open on their first page's size and are measured in the background, progress saved at most every 150 ms.
* Comic pages are cached while reading.

### 1.1.0
* **Zoom** in PDFs (pinch, double-tap, +/- buttons, 1x-5x, sharp tiles) and in ebooks (pinch/+/- text size, remembered). Comics zoom by page width.
* **Copy text from PDFs** (long-press, handles, Copy, select page) and from ebooks. **Highlights in five colours** in PDFs and ebooks, saved per book.
* **New format: CBZ comics** in the library (EPUB and MOBI/AZW were already supported). "Open with Notia" also accepts .cbz.
* **Tasks:** pick a time of day (e.g. 8 PM) in one tap; tap a task to add, change or remove its alarm. The alarm now rings like an alarm (looping sound,
  up to 3 minutes) and fires on time using the alarm-clock API; the "Alarms & reminders" permission is no longer needed.
* **Settings:** removed the morning writing reminder and the test notification; all contact details (developer, website, e-mail) are in one Contact section.
* **QR sync / transfer:** requests now use the Wi-Fi network even when mobile data is on (fixes "unreachable" on Wi-Fi without internet); clearer errors;
  one scan button understands desktop sync and desktop receive codes; desktop file-share codes offer to open in the browser.
### 1.0.0
* Version corrected to 1.0.0 (versionCode is unchanged so it still installs over earlier builds).
* Fixed header buttons (back, transfer, lock, share): icon buttons were being stretched to the full row width. Fixed at the source in `LinearLayout.put`.
* Fixed tasks: new tasks and the suggested times (In 1 hour, Tonight 20:00, Tomorrow 09:00) now save, stay highlighted and confirm with a message.
* New Settings page: reminders, About, Privacy policy, version, website notia.srichard.site, contact rsongrichard@gmail.com.
* New notifications: morning writing reminder, come-back reminder, finish-your-book reminder. Permission is requested once on first launch (Android 13+).
* Redesigned note toolbar (basics / all tools) and a glass-style reader toolbar in the library.
* Category chips line up with the page margin; note list recycles its views.
