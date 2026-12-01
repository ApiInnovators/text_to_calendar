package de.nielstron.texttocalendar

import androidx.appcompat.R.id.action_bar
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import org.hamcrest.CoreMatchers.not
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyBelow
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyRightOf
import androidx.test.espresso.matcher.ViewMatchers.withId
import org.junit.Test

class ScreenLayoutTest {
    @Test
    fun eventInputStartsBelowTitleBar() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.fromClipboardButton)).check(isCompletelyBelow(withId(action_bar)))
            onView(withId(R.id.fromImageButton)).check(matches(isDisplayed()))
            onView(withId(R.id.fromCameraButton)).check(isCompletelyRightOf(withId(R.id.fromImageButton)))
            onView(withId(R.id.editTextText)).check(matches(not(isDisplayed())))
            onView(withId(R.id.manualButton)).perform(click())
            onView(withId(R.id.editTextText)).check(isCompletelyBelow(withId(action_bar)))
        }
    }

    @Test
    fun firstSettingStartsBelowTitleBar() {
        ActivityScenario.launch(SettingsActivitiy::class.java).use {
            onView(withId(R.id.keepLanguageFor)).check(isCompletelyBelow(withId(action_bar)))
        }
    }
}
