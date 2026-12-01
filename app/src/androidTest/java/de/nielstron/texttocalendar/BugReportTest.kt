package de.nielstron.texttocalendar

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.MailTo
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.openActionBarOverflowOrOptionsMenu
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.allOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BugReportTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun assertOpensMailDraft(clickReport: () -> Unit) {
        var draft: Intent? = null
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_SENDTO) return null
                draft = intent
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            clickReport()
            val intent = requireNotNull(draft)
            val mail = MailTo.parse(intent.dataString)
            assertEquals("texttocalendar@nielstron.de", mail.to)
            assertEquals("AI Text To Calendar ${BuildConfig.VERSION_NAME} bug report", mail.subject)
            assertNull(mail.body)
            assertNull(intent.clipData)
            assertNull(intent.extras)
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test fun menuOpensAnEmailDraft() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openActionBarOverflowOrOptionsMenu(instrumentation.targetContext)
            assertOpensMailDraft { onView(allOf(withText(R.string.report_bug), isDisplayed())).perform(click()) }
        }
    }

    @Test fun failedImageShareCanReportWithoutDisclosingSharedText() {
        val share = Intent(instrumentation.targetContext, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("image/webp")
            .putExtra(Intent.EXTRA_TEXT, "Private appointment")
        ActivityScenario.launch<MainActivity>(share).use { activity ->
            activity.recreate()
            assertOpensMailDraft { onView(withId(R.id.reportBugButton)).perform(click()) }
        }
    }
}
