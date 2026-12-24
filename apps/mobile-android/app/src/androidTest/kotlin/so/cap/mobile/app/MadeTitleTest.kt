package so.cap.mobile.app

import android.content.Context
import android.content.res.Configuration
import android.text.format.DateFormat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.time.LocalDateTime
import java.time.MonthDay
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MadeTitleTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val at: Instant =
        LocalDateTime.of(2026, 12, 24, 2, 28).atZone(ZoneId.systemDefault()).toInstant()

    private fun phone(locale: Locale): Context =
        context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(locale) }
        )

    private fun Context.titles() = MadeKind.entries.map { madeTitle(it, at).replace('\u202f', ' ') }

    private fun Context.time(ofDay: String, ofHalfDay: String) =
        if (DateFormat.is24HourFormat(this)) ofDay else ofHalfDay

    @Test
    fun titlesNameTheKindTheDayAndTheTimeTheWayThePhoneWritesThem() {
        val british = phone(Locale.UK)
        val american = phone(Locale.US)

        assertEquals(
            listOf("Screen recording", "Studio recording", "Camera recording", "Screenshot").map {
                "$it 24 Dec, ${british.time("02:28", "2:28 am")}"
            },
            british.titles(),
        )
        assertEquals(
            "Screenshot Dec 24, ${american.time("02:28", "2:28 AM")}",
            american.titles().last(),
        )
    }

    @Test
    fun outsideCapAMadeTitleIsShortAndOnlyAnOlderOneSaysItsDay() {
        for (locale in listOf(Locale.US, Locale.UK, Locale.GERMANY)) {
            val phone = phone(locale)
            val today = MonthDay.of(12, 24)
            fun short(kind: MadeKind, on: MonthDay) =
                phone.shortTitle(phone.madeTitle(kind, at), on).replace('\u202f', ' ')
            val time =
                when (locale) {
                    Locale.US -> phone.time("02:28", "2:28 AM")
                    Locale.UK -> phone.time("02:28", "2:28 am")
                    else -> phone.time("02:28", "2:28 AM")
                }
            assertEquals(
                listOf("Screen, $time", "Studio, $time", "Camera, $time", "Screenshot, $time"),
                MadeKind.entries.map { short(it, today) },
            )
            assertEquals(
                phone.madeTitle(MadeKind.Studio, at).replace("Studio recording ", "Studio, "),
                phone.shortTitle(phone.madeTitle(MadeKind.Studio, at), today.withDayOfMonth(25)),
            )
        }
    }

    @Test
    fun aNameSomebodyGaveStaysWhole() {
        for (name in listOf("Kyoto, day two", "Studio recording", "Screenshot of the bug", "")) {
            assertEquals(name, context.shortTitle(name))
        }
        val short = context.shortTitle(context.madeTitle(MadeKind.Studio))
        assertEquals(short, context.shortTitle(short))
    }
}
