package com.notia.mobile.core

/**
 * Fonts offered in the note editor. A note stores the familiar name (font-family: "Times New Roman"), so Word files get the real font.
 * On the phone and in PDFs the matching open-licensed look-alike (same metrics, same feel) is drawn, because the proprietary fonts
 * cannot be shipped with an app. Plain Kotlin, no Android classes.
 */
object NoteFonts {
    class F(val name: String, val file: String, val kind: Int)   // kind: 0 sans, 1 serif, 2 mono, 3 casual

    val ALL = listOf(
        F("Times New Roman", "tinos", 1), F("Arial", "arimo", 0), F("Calibri", "carlito", 0), F("Cambria", "caladea", 1),
        F("Georgia", "gelasio", 1), F("Garamond", "eb-garamond", 1), F("Angsana New", "sarabun", 0), F("Lucida Sans", "open-sans", 0),
        F("Courier New", "cousine", 2), F("Comic Sans MS", "comic-neue", 3), F("Roboto", "roboto", 0), F("Open Sans", "open-sans", 0),
        F("Lato", "lato", 0), F("Merriweather", "merriweather", 1), F("Lora", "lora", 1), F("Courier Prime", "courier-prime", 2),
    ).distinctBy { it.name }

    /** Files are shared by two names (Open Sans / Lucida Sans): CSS needs one @font-face per family name. */
    fun find(family: String?): F? {
        if (family.isNullOrBlank()) return null
        val n = family.substringBefore(',').trim().trim('"', '\'').lowercase()
        return ALL.firstOrNull { it.name.lowercase() == n } ?: when (n) {
            "helvetica", "helvetica neue", "liberation sans", "arial narrow" -> ALL.first { it.name == "Arial" }
            "times", "liberation serif" -> ALL.first { it.name == "Times New Roman" }
            "angsana", "angsanaupc", "cordia new", "browallia new" -> ALL.first { it.name == "Angsana New" }
            "lucida", "lucida sans unicode", "lucida grande" -> ALL.first { it.name == "Lucida Sans" }
            "courier", "consolas", "lucida console", "monospace" -> ALL.first { it.name == "Courier New" }
            "comic sans" -> ALL.first { it.name == "Comic Sans MS" }
            else -> null
        }
    }

    /** The name written to Word files, or null when the family is not one of ours. */
    fun docName(family: String?): String? = find(family)?.name

    /** CSS @font-face rules for the editor: every name points at the bundled files, served from https://notia.local/fonts/. */
    fun fontFaceCss(): String = ALL.joinToString("") { f ->
        "@font-face{font-family:\"${f.name}\";font-weight:400;src:url(\"https://notia.local/fonts/${f.file}-r.ttf\")}" +
            "@font-face{font-family:\"${f.name}\";font-weight:700;src:url(\"https://notia.local/fonts/${f.file}-b.ttf\")}"
    }

    /** What the font-family CSS value of a style attribute holds, cleaned of quotes (first family only). */
    fun cleanFamily(css: String): String = css.substringBefore(',').trim().trim('"', '\'').replace("&quot;", "").trim()
}
