package de.nielstron.texttocalendar

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.time.ZonedDateTime

data class PromptSettings(
    val endpoint: String,
    val apiKey: String,
    val model: String,
    val reasoningEffort: String,
    val forceJson: Boolean,
    val keepLanguageFor: String,
    val autoTranslateTo: String,
)

data class CalendarLaunchData(
    val title: String,
    val description: String,
    val location: String?,
    val startTimeEpochMillis: Long?,
    val endTimeEpochMillis: Long?,
    val startTimeZoneId: String?,
    val endTimeZoneId: String?,
    val allDay: Boolean,
)

typealias OpenAiServiceFactory = (String, String) -> OpenAiService

suspend fun sendPromptToModel(
    text: String,
    settings: PromptSettings,
    serviceFactory: OpenAiServiceFactory = { endpoint, apiKey -> OpenAiService(endpoint, apiKey) },
    nowProvider: () -> LocalDateTime = { LocalDateTime.now() },
    imageDataUrl: String? = null,
    isDetailCrop: Boolean = false,
): String {
    val now = nowProvider()
    val tomorrow = now.toLocalDate().plusDays(1)
    val service = serviceFactory(settings.endpoint, settings.apiKey)
    val prompt = """
            You are an expert at extracting calendar event details from a text.
            Return a JSON object with any supported fields: title, summary, location, startTime, endTime.
            Extract each detail independently, even from a fragment, a past date, or a single recognizable detail.
            Omit missing fields. Use a title only for a stated activity or event name, and a short summary only for additional details.
            For a day without a clock time, use YYYY-MM-DD. Preserve explicit years, including past years.
            Use an ISO 8601 date-time for a known clock time. If only a clock time is given, use today's date.
            Include endTime only when supplied or derivable from an explicit duration. For day-only ranges, give the last included date.
            Return {} only when there are no usable calendar details.
            Keep descriptions in these languages: ${settings.keepLanguageFor}. Otherwise translate to ${settings.autoTranslateTo}.
            Today is $now
            Here are some examples:

            Text:
            ```
            Friday 10/10/2025
            ```
            Extracted JSON:
            {"startTime":"2025-10-10"}

            Text:
            ```
            Location: Zurich City Library
            ```
            Extracted JSON:
            {"location":"Zurich City Library"}

            Text:
            ```
            Kosten

            Nettomiete:
            CHF 2’369.– 
            Nebenkosten:
            CHF 160.– 
            Miete:
            CHF 2’529.– 

            Beschreibung:

            An bester Lage im Kreis 3 - Wunderschöne 3.5-Zimmer-Wohnung bietet Wohnkomfort und Eigentumswohnungsstandard in einem:
            Weitere 2.5 - Zimmer-Wohnungen ab 42 m2 im gleichen Haus, Miete ab: 1'890.00 pro Monat
            Wo? - Idastrasse 23, 8003 Zürich
            Ab Wann? - 01.10.2024
            Interessiert an einer Besichtigung?
            Besichtigung: Donnerstag, 15.08.2024 um 16:00 Uhr
            Merkmale:
            Top Lage, nahe pulsierendem Idaplatz
            Beschtigung: Donnerstag, 15.08.2024 um 16:00 Uhr. Wir bitten Sie um eine Voranmeldung per Mail an: malag.ag@bluewin.ch.
            Haustiere wie Hund und Katze sind leider nicht erlaubt.
            Für eine sichere Bewerbung, bitten wir Sie um Auszug aus dem Betreibungsregister nicht älter als 3 Monate.
            ```
            Extracted JSON:
            {
            "title": "Besichtigung Idastrasse",
            "summary": "3.5 Wohnung in Kreis 3. Miete: CHF 2529.",
            "startTime": "2024-08-15T16:00:00",
            "location": "Idastrasse 23, 8003 Zürich"
            }

            Text:
            ```
            Hey everyone, I would like to invite you for a chill BBQ tomorrow, around 7 at my place? Until 10?
            Best Max
            ```
            Extracted JSON:
            {
            "title": "BBQ with Max",
            "location": "Max place",
            "startTime": "${tomorrow}T19:00:00",
            "endTime": "${tomorrow}T22:00:00"
            }
            
            Text:
            ```
            Hey dawg whats up
            ```
            Extracted JSON:
            {}
            
            Text:
            ```
            ♥️🔥❤️‍🔥We are international friends❤️‍🔥🔥♥️
            Photo of ♥️🔥❤️‍🔥We are international friends❤️‍🔥🔥♥️ group
            4.7
            32 ratings
            Friday, September 12, 2025
            7:30 PM to 11:30 PM KST

            Every week on Friday until September 18, 2025
            Mike's cabin
            mapo sogyo-dong, 358-110 · seoul
            ```
            Extracted JSON:
            {
              "title": "We are international friends",
              "summary": "Friday meetup with international friends",
              "location": "Mike's cabin, mapo sogyo-dong, 358-110, seoul",
              "startTime": "2025-09-12T19:30:00+09:00",
              "endTime": "2025-09-12T23:30:00+09:00"
            }

            Text:
            ```
            $text
            ```
        """.trimIndent()

    val imageInstructions = if (imageDataUrl == null) "" else {
        val instructions = """
            Extract the event from the attached image and any accompanying note above.
            Use only this input for the result. The examples are not events to return.
        """.trimIndent()
        val detail = if (isDetailCrop) {
            "This is a close-up of the most promising part of the image. Return any details you can read, or {}."
        } else {
            """
            If you found zero usable event details but a specific, unreadable region likely contains them,
            return only {"moreDetail":{"left":120,"top":350,"right":800,"bottom":620}} with your own coordinates.
            The coordinates are integers from 0 to $IMAGE_COORDINATE_MAX, relative to the image, with (0, 0) at the top left.
            Include only the region that would benefit from a close-up. Return {} if no such region is visible.
            If you found even one usable detail, return it and omit moreDetail.
            """.trimIndent()
        }
        "\n$instructions\n$detail"
    }

    currentCoroutineContext().ensureActive()
    return service.chatCompletion(
        model = settings.model,
        prompt = prompt + imageInstructions,
        reasoning_effort = settings.reasoningEffort,
        forceJson = settings.forceJson,
        imageDataUrl = imageDataUrl,
        imageDetail = if (isDetailCrop) "high" else null,
    )
}

internal const val IMAGE_COORDINATE_MAX = 1000

data class ImageRegion(val left: Int, val top: Int, val right: Int, val bottom: Int)

private val eventJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

class NoEventDetailsException(val region: ImageRegion? = null) :
    IllegalStateException("Model did not find any event details.")

private fun requestedRegion(response: String): ImageRegion? {
    val result = eventJson.parseToJsonElement(response) as? JsonObject ?: return null
    val region = result["moreDetail"] as? JsonObject ?: return null
    fun coordinate(key: String) = (region[key] as? JsonPrimitive)?.intOrNull
    val left = coordinate("left") ?: return null
    val top = coordinate("top") ?: return null
    val right = coordinate("right") ?: return null
    val bottom = coordinate("bottom") ?: return null
    if (left < 0 || top < 0 || right > IMAGE_COORDINATE_MAX || bottom > IMAGE_COORDINATE_MAX ||
        left >= right || top >= bottom) return null
    if (left == 0 && top == 0 && right == IMAGE_COORDINATE_MAX && bottom == IMAGE_COORDINATE_MAX) return null
    return ImageRegion(left, top, right, bottom)
}

internal suspend fun extractEventFromInput(
    text: String,
    settings: PromptSettings,
    descriptionFormatter: (String, String) -> String,
    imageDataUrl: String? = null,
    encodeDetail: suspend (ImageRegion) -> String? = { null },
): ProperEvent {
    val service = OpenAiService(settings.endpoint, settings.apiKey)
    val now = LocalDateTime.now()
    suspend fun extract(dataUrl: String?, isDetailCrop: Boolean = false): ProperEvent {
        val response = sendPromptToModel(
            text, settings, serviceFactory = { _, _ -> service },
            nowProvider = { now }, imageDataUrl = dataUrl, isDetailCrop = isDetailCrop,
        )
        return parseEventResponse(response, text, descriptionFormatter)
    }

    return try {
        extract(imageDataUrl)
    } catch (e: NoEventDetailsException) {
        val region = e.region
        if (imageDataUrl == null || region == null) throw e
        currentCoroutineContext().ensureActive()
        val crop = encodeDetail(region) ?: throw e
        extract(crop, isDetailCrop = true)
    }
}

fun parseEventResponse(
    response: String,
    originalText: String,
    descriptionFormatter: (String, String) -> String,
): ProperEvent {
    val trimmed = response.trim()
    if (trimmed.isEmpty()) {
        throw IllegalStateException("Model response is empty.")
    }

    val rawEvent = try {
        eventJson.decodeFromString<RawEvent>(response)
    } catch (e: Exception) {
        throw IllegalArgumentException("Failed to parse API response: ${e.message}", e)
    }

    val day = rawEvent.startTime?.let(::parseDay)
    val startTime = day?.atStartOfDay(ZoneOffset.UTC) ?: rawEvent.startTime?.let(::parseTimestamp)
    // The model supplies the last included day. Android uses an exclusive end for all-day events.
    val endTime = if (day != null) {
        rawEvent.endTime?.let(::parseDay)?.plusDays(1)?.atStartOfDay(ZoneOffset.UTC)
    } else rawEvent.endTime?.let(::parseTimestamp)
    if (rawEvent.title.isBlank() && rawEvent.summary.isBlank() && rawEvent.location.isNullOrBlank()
        && startTime == null && endTime == null) {
        throw NoEventDetailsException(requestedRegion(response))
    }

    return ProperEvent(
        title = rawEvent.title,
        description = if (originalText.isEmpty()) rawEvent.summary else
            descriptionFormatter(rawEvent.summary, originalText),
        location = rawEvent.location,
        startTime = startTime,
        allDay = day != null,
        endTime = endTime,
    )
}

private fun parseDay(value: String): LocalDate? = try {
    LocalDate.parse(value)
} catch (_: DateTimeParseException) {
    null
}

private fun parseTimestamp(value: String): ZonedDateTime? = try {
    DateTimeParser.toZonedDateTime(value)
} catch (_: DateTimeParseException) {
    null
}

fun buildCalendarLaunchData(event: ProperEvent): CalendarLaunchData {
    val startMillis = event.startTime?.toInstant()?.toEpochMilli()
    val endMillis = event.endTime?.toInstant()?.toEpochMilli()

    return CalendarLaunchData(
        title = event.title,
        description = event.description,
        location = event.location,
        startTimeEpochMillis = startMillis,
        endTimeEpochMillis = endMillis,
        startTimeZoneId = event.startTime?.zone?.id,
        endTimeZoneId = event.endTime?.zone?.id,
        allDay = event.allDay,
    )
}
