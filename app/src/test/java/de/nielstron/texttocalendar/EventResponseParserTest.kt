package de.nielstron.texttocalendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZonedDateTime

class EventResponseParserTest {

    @Test
    fun isolatedVenueSurvivesOtherMissingFields() {
        val event = parseEventResponse(
            """{"location":"City Library","title":null,"summary":null,"notes":null}""",
            "Venue: City Library", { _, original -> original },
        )
        val draft = buildCalendarLaunchData(event)
        assertEquals("City Library", draft.location)
        assertEquals("", draft.title)
        assertEquals("Venue: City Library", draft.description)
        assertNull(draft.startTimeEpochMillis)
        assertNull(draft.endTimeEpochMillis)
    }

    @Test
    fun dateAloneKeepsTheDayAndVerbatimSourceText() {
        val original = "  Friday 10/10/2025\n\n50% ready — bring café notes\t  "
        val event = parseEventResponse(
            """{"startTime":"2025-10-10"}""", original,
            { _, source -> source },
        )
        val draft = buildCalendarLaunchData(event)
        assertEquals(ZonedDateTime.parse("2025-10-10T00:00:00Z").toInstant().toEpochMilli(), draft.startTimeEpochMillis)
        assertEquals(true, draft.allDay)
        assertEquals("", draft.title)
        assertEquals(original, draft.description)
        assertNull(draft.location)
        assertNull(draft.endTimeEpochMillis)
    }

    @Test
    fun missingStartTimeLeavesCalendarDefault() {
        val response = """
            {
                "title": "Lunch",
                "summary": "Casual meetup",
                "location": "Downtown Cafe"
            }
        """.trimIndent()

        val event = parseEventResponse(
            response = response,
            originalText = "Lunch at 9:30 on Nov 12",
            descriptionFormatter = { summary, original -> "$summary :: $original" },
        )

        assertEquals("Lunch", event.title)
        assertNull(event.startTime)
        assertEquals("Casual meetup :: Lunch at 9:30 on Nov 12", event.description)
        assertNull(event.endTime)
    }

    @Test
    fun invalidEndTimeIsIgnored() {
        val response = """
            {
                "title": "Planning Session",
                "summary": "Discuss roadmap",
                "startTime": "2025-01-05T10:00:00Z",
                "endTime": "not-a-date"
            }
        """.trimIndent()

        val event = parseEventResponse(
            response = response,
            originalText = "Planning Session at 10",
            descriptionFormatter = { summary, original -> "$summary -> $original" },
        )

        assertEquals(ZonedDateTime.parse("2025-01-05T10:00:00Z"), event.startTime)
        assertNull(event.endTime)
    }
}
