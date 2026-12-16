package com.notia.mobile.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.notia.mobile.MainActivity
import com.notia.mobile.net.WebSearch

/**
 * The web sources of an answer, shown the way chat apps do: a small row of overlapping website icons and "N sources".
 * Tap it to open the full list (title, site, date, extract) and tap a line to open the page.
 */
object AiSources {
    fun row(a: MainActivity, json: String): View? {
        val list = WebSearch.fromJson(json)
        if (list.isEmpty()) return null
        val hosts = list.map { it.iconHost }.distinct().take(4)
        return a.hbox {
            gravity = Gravity.CENTER_VERTICAL
            background = a.pressable(Th.field, 18f)
            setPadding(a.dp(10), a.dp(6), a.dp(14), a.dp(6)); isClickable = true
            contentDescription = L("Sources", "Sources")
            setOnClickListener { sheet(a, list) }
            val strip = FrameLayout(a)
            val step = 15
            for ((i, h) in hosts.withIndex()) {
                val icon = ImageView(a).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP; clipRound(11f)
                }
                Favicons.load(a, icon, h, a.dp(44))
                val ring = FrameLayout(a).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Th.field); setStroke(a.dp(2), Th.field) }
                    setPadding(a.dp(2), a.dp(2), a.dp(2), a.dp(2))
                    addView(icon, FrameLayout.LayoutParams(a.dp(22), a.dp(22)))
                }
                strip.addView(ring, FrameLayout.LayoutParams(a.dp(26), a.dp(26)).also { it.leftMargin = a.dp(step * i) })
            }
            put(strip, a.dp(26 + step * (hosts.size - 1)), a.dp(26), 0f, 0, 0, 8, 0)
            put(a.text(if (list.size == 1) L("1 source", "1 source") else L("${list.size} sources", "${list.size} sources"), 13f, Th.ink, true), WRAP, WRAP)
        }
    }

    fun sheet(a: MainActivity, list: List<WebSearch.Src>) {
        val s = Sheet(a, L("Sources", "Sources"))
        for (src in list) {
            val icon = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipRound(10f) }
            Favicons.load(a, icon, src.iconHost, a.dp(56))
            s.body.put(a.hbox {
                gravity = Gravity.TOP
                background = a.pressable(Th.card, 16f, Th.line); setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12)); isClickable = true
                setOnClickListener {
                    if (src.url.startsWith("http")) try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(src.url))) } catch (e: Throwable) { a.toast(L("No app can open this link.", "Aucune application ne peut ouvrir ce lien.")) }
                }
                put(icon, a.dp(28), a.dp(28), 0f, 0, 2, 12, 0)
                put(a.vbox {
                    put(a.text(src.host + if (src.date.isNotBlank()) "  ·  " + shortDate(src.date) else "", 12f, Th.sub))
                    put(a.text(src.title, 15f, Th.ink, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, MATCH, WRAP, 0f, 0, 2, 0, 0)
                    if (src.snippet.isNotBlank()) put(a.text(src.snippet, 12.5f, Th.sub).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.1f) }, MATCH, WRAP, 0f, 0, 3, 0, 0)
                }, 0, WRAP, 1f)
            }, MATCH, WRAP, 0f, 0, 0, 0, 8)
        }
        s.show()
    }

    /** "Mon, 14 Dec 2026 08:00:00 GMT" -> "14 Dec 2026". */
    private fun shortDate(d: String): String = Regex("(\\d{1,2} [A-Za-z]{3} \\d{4})").find(d)?.value ?: d.take(16)
}
