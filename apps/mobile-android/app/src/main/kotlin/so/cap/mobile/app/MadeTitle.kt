package so.cap.mobile.app

import android.content.Context
import android.text.format.DateFormat
import androidx.annotation.StringRes
import java.time.Instant
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import so.cap.mobile.R

enum class MadeKind(@StringRes internal val title: Int, @StringRes internal val short: Int) {
    Screen(R.string.made_screen, R.string.made_screen_short),
    Studio(R.string.made_studio, R.string.made_studio_short),
    Camera(R.string.made_camera, R.string.made_camera_short),
    Screenshot(R.string.made_screenshot, R.string.made_screenshot_short),
}

/** What something made here is called until someone names it. The day and time are the phone's. */
fun Context.madeTitle(kind: MadeKind, at: Instant = Instant.now()): String =
    getString(
        kind.title,
        moment(withDay = true, DateFormat.is24HourFormat(this))
            .withZone(ZoneId.systemDefault())
            .format(at),
    )

/**
 * [title] for the narrow places outside Cap, where the end of a [madeTitle] would be cut off and
 * the end is what tells two of them apart. A name somebody gave stays as it is.
 */
fun Context.shortTitle(title: String, today: MonthDay = MonthDay.now()): String {
    val kind = MadeKind.entries.firstOrNull { title.startsWith(before(it)) } ?: return title
    val made = title.removePrefix(before(kind))
    val (day, time) = listOf(true, false).firstNotNullOfOrNull { parsed(made, it) } ?: return title
    val moment =
        moment(withDay = day != today, DateFormat.is24HourFormat(this))
            .format(time.atDate(day.atYear(LEAP_YEAR)))
    return getString(kind.short, moment)
}

private fun Context.before(kind: MadeKind) = getString(kind.title, "")

private fun Context.parsed(made: String, hours24: Boolean): Pair<MonthDay, LocalTime>? =
    try {
        moment(withDay = true, hours24).parse(made).let { MonthDay.from(it) to LocalTime.from(it) }
    } catch (_: DateTimeParseException) {
        null
    }

private fun Context.moment(withDay: Boolean, hours24: Boolean): DateTimeFormatter {
    val locale = resources.configuration.locales[0]
    val skeleton = (if (withDay) "dMMM" else "") + if (hours24) "Hm" else "hm"
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
}

private const val LEAP_YEAR = 2024
