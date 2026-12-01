package de.nielstron.texttocalendar

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.text.SpannableString
import android.text.Spanned
import android.text.style.URLSpan
import android.os.PersistableBundle
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RichTextInputTest {
    private val label = "Event details"
    private val url = "https://example.org/events/review?room=3&day=4"
    private val html = """<p><strong>Event</strong> <a href="https://example.org/events/review?room=3&amp;day=4">details</a></p>"""
    private val rendered = "**Event** details <$url>"

    @Test
    fun htmlKeepsHiddenLinkDestinationAndBoldText() {
        val input = requireNotNull(styledInput(label, html))
        assertEquals(rendered, input.toCalendarText().trimEnd('\n'))
    }

    @Test
    fun shareKeepsLinkFromClipDataWhenExtraTextIsPlain() {
        val share = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, label)
            .apply { clipData = ClipData.newPlainText("Share", linkedLabel()) }
        assertEquals("$label <$url>", share.sharedInput()?.toCalendarText())
    }

    @Test
    fun htmlWithoutLinksDoesNotReplaceAStyledLink() {
        val input = styledInput(linkedLabel(), "<strong>$label</strong>")
        assertEquals("$label <$url>", input?.toCalendarText())
    }

    private fun linkedLabel() = SpannableString(label).apply {
        setSpan(URLSpan(url), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    @Test
    fun plainTextKeepsWhitespaceAndPunctuation() {
        val input = "  Café [room 3] — 50% ready\n\nhttps://example.org/a_(b)\t "
        val text = requireNotNull(styledInput(input, null))
        assertEquals(input, text.toCalendarText())
    }

    @Test
    @SdkSuppress(minSdkVersion = 28)
    fun normalAndroidPasteRetainsFormattingAndLinkAcrossRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<android.view.View>(R.id.manualButton).performClick()
                val editor = activity.findViewById<EditText>(R.id.editTextText)
                val clipboard = activity.getSystemService(ClipboardManager::class.java)
                val originalClip = clipboard.primaryClip
                val testClip = ClipData.newHtmlText("Test event", label, html)
                testClip.description.extras = PersistableBundle().apply {
                    // Keep the emulator's clipboard overlay off the buttons underneath it.
                    putBoolean("com.android.systemui.SUPPRESS_CLIPBOARD_OVERLAY", true)
                }
                clipboard.setPrimaryClip(testClip)
                try {
                    editor.requestFocus()
                    assertTrue(editor.onTextContextMenuItem(android.R.id.paste))
                    assertEquals(rendered, editor.text.toCalendarText().trimEnd('\n'))
                } finally {
                    if (originalClip == null) clipboard.clearPrimaryClip() else clipboard.setPrimaryClip(originalClip)
                }
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                val editor = activity.findViewById<EditText>(R.id.editTextText)
                assertEquals(rendered, editor.text.toCalendarText().trimEnd('\n'))
            }
        }
    }
}
