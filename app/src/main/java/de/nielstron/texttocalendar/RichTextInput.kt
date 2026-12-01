package de.nielstron.texttocalendar

import android.content.Intent
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.BulletSpan
import android.text.style.CharacterStyle
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.URLSpan
import android.text.style.UnderlineSpan
import androidx.core.text.HtmlCompat

internal fun Intent.sharedInput(): CharSequence? {
    val item = clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)
    val extraText = getCharSequenceExtra(Intent.EXTRA_TEXT)
    val clipText = item?.text
    val text = if (extraText == null ||
        (clipText?.toString() == extraText.toString() && clipText.linkCount() > extraText.linkCount())
    ) clipText else extraText
    val html = getStringExtra(Intent.EXTRA_HTML_TEXT) ?: item?.htmlText
    return if (type == "text/html" && html == null && text is String) styledInput(null, text) else
        styledInput(text, html)
}


internal fun styledInput(text: CharSequence?, html: String?): CharSequence? {
    if (html.isNullOrBlank()) return text
    val styled = HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT)
    if (text == null) return styled
    if (text.linkCount() > styled.linkCount()) return text
    return if (styled.hasMarkdownSpans()) styled else text
}

private fun CharSequence?.linkCount(): Int =
    if (this is Spanned) getSpans(0, length, URLSpan::class.java).size else 0

private fun Spanned.hasMarkdownSpans(): Boolean =
    getSpans(0, length, Any::class.java).any {
        it is URLSpan || it is StyleSpan || it is UnderlineSpan || it is StrikethroughSpan || it is BulletSpan
    }

private data class Markup(val open: String, val close: String = open)

/** Preserve visible text, and make link destinations readable in plain-text calendars. */
internal fun CharSequence.toCalendarText(): String {
    if (this !is Spanned || !hasMarkdownSpans()) return toString()
    val text = this
    val bullets = text.getSpans(0, length, BulletSpan::class.java).map(text::getSpanStart).toSet()
    return buildString {
        var active = emptyList<Markup>()
        var start = 0
        while (start < text.length) {
            val end = minOf(
                text.nextSpanTransition(start, text.length, CharacterStyle::class.java),
                text.nextSpanTransition(start, text.length, BulletSpan::class.java),
            )
            val marks = text.inlineMarkup(start, end)
            val common = if (start in bullets) 0 else active.zip(marks).takeWhile { (old, new) -> old == new }.size
            for (index in active.lastIndex downTo common) append(active[index].close)
            if (start in bullets) append("- ")
            for (index in common until marks.size) append(marks[index].open)
            append(text, start, end)
            active = marks
            start = end
        }
        for (mark in active.asReversed()) append(mark.close)
    }
}

private fun Spanned.inlineMarkup(start: Int, end: Int): List<Markup> = buildList {
    val spans = getSpans(start, end, CharacterStyle::class.java)
    val link = spans.filterIsInstance<URLSpan>().firstOrNull()
    if (link != null && link.url.isNotEmpty() && subSequence(getSpanStart(link), getSpanEnd(link)).toString() != link.url) {
        add(Markup("", " <${link.url}>"))
    }
    val fontStyle = spans.filterIsInstance<StyleSpan>().fold(0) { combined, span -> combined or span.style }
    if (fontStyle and Typeface.BOLD != 0) add(Markup("**"))
    if (fontStyle and Typeface.ITALIC != 0) add(Markup("_"))
    if (spans.any { it is UnderlineSpan }) add(Markup("<u>", "</u>"))
    if (spans.any { it is StrikethroughSpan }) add(Markup("~~"))
}
