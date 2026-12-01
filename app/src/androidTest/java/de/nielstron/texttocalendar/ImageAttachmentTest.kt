package de.nielstron.texttocalendar

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.core.content.IntentCompat
import android.provider.MediaStore
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.FileNotFoundException

class ImageAttachmentTest {
    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun manuallyAttachedPictureWithNoLetteringIsAttachedAcrossRecreationAndCanBeRemoved() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "calendar-image-test.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            }))
        try {
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.BLUE)
            requireNotNull(resolver.openOutputStream(uri)).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val picker = object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                    if (intent.type != "image/*" && intent.action?.contains("PICK_IMAGES") != true) return null
                    return Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
                }
            }
            instrumentation.addMonitor(picker)
            try {
                ActivityScenario.launch(MainActivity::class.java).use { screen ->
                    onView(withId(R.id.manualButton)).perform(click())
                    screen.onActivity { it.findViewById<android.widget.EditText>(R.id.editTextText).setText("Friday") }
                    onView(withId(R.id.chooseImageButton)).perform(click())
                    onView(withContentDescription("Remove image")).check(matches(isDisplayed()))
                    screen.recreate()
                    onView(withContentDescription("Remove image")).perform(click())
                    onView(withId(R.id.editTextText)).check(matches(withText("Friday")))
                    onView(withId(R.id.chooseImageButton)).check(matches(isDisplayed()))
                }
            } finally {
                instrumentation.removeMonitor(picker)
            }
        } finally {
            resolver.delete(uri, null, null)
        }
    }

    @Test
    fun cameraAttachesFullImageAndCanceledRetakeKeepsIt() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val captures = mutableListOf<Uri>()
        val camera = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != MediaStore.ACTION_IMAGE_CAPTURE) return null
                val uri = requireNotNull(IntentCompat.getParcelableExtra(intent, MediaStore.EXTRA_OUTPUT, Uri::class.java))
                assertEquals("${context.packageName}.camera", uri.authority)
                captures.add(uri)
                if (captures.size == 2) return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                val bitmap = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.BLUE)
                requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)
                }
                return Instrumentation.ActivityResult(Activity.RESULT_OK, null)
            }
        }
        instrumentation.addMonitor(camera)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { screen ->
                onView(withId(R.id.manualButton)).perform(click())
                onView(withId(R.id.cameraImageButton)).perform(click())
                onView(withId(R.id.imagePreview)).check(matches(isDisplayed()))
                screen.recreate()

                onView(withId(R.id.cameraImageButton)).perform(click())
                onView(withId(R.id.imagePreview)).check(matches(isDisplayed()))
                assertEquals(2, captures.size)
                assertThrows(FileNotFoundException::class.java) {
                    context.contentResolver.openInputStream(captures[1])?.close()
                }
                context.contentResolver.openInputStream(captures[0])!!.close()

                onView(withId(R.id.removeImageButton)).perform(click())
                assertThrows(FileNotFoundException::class.java) {
                    context.contentResolver.openInputStream(captures[0])?.close()
                }
            }
        } finally {
            instrumentation.removeMonitor(camera)
        }
    }
}
