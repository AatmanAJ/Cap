package so.cap.kit

import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Encoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FormattingTest {
    @Test
    fun formatsTimestamps() {
        assertEquals("0:00", CapFormat.timestamp(0.0))
        assertEquals("1:05", CapFormat.timestamp(65.9))
        assertEquals("1:02:03", CapFormat.timestamp(3723.0))
        assertEquals("0:00", CapFormat.timestamp(Double.NEGATIVE_INFINITY))
        assertNull(CapFormat.duration(null))
        assertNull(CapFormat.duration(Double.NaN))
    }

    @Test
    fun buildsFlags() {
        assertEquals("🇬🇧", CapFormat.flag("gb"))
        assertNull(CapFormat.flag("USA"))
        assertNull(CapFormat.flag("1A"))
    }

    @Test
    fun formatsPercentages() {
        assertEquals(CapFormat.percentage(0.5), CapFormat.percentage(50.0))
    }

    @Test
    fun durationsRejectWhatCannotBeShown() {
        assertEquals("2:05", CapFormat.duration(125.4))
        assertEquals("0:00", CapFormat.duration(0.0))
        assertNull(CapFormat.duration(-1.0))
        assertNull(CapFormat.duration(Double.POSITIVE_INFINITY))
        assertEquals("0:00", CapFormat.timestamp(Double.NaN))
        assertEquals("0:59", CapFormat.timestamp(59.999))
        assertEquals("59:59", CapFormat.timestamp(3599.0))
        assertEquals("100:00:00", CapFormat.timestamp(360000.0))
    }

    @Test
    fun percentagesRoundLikeIOS() {
        val expected =
            mapOf(
                0.0 to "0%",
                0.5 to "50%",
                58.3 to "58.3%",
                41.6 to "41.6%",
                1.0 to "100%",
                1.5 to "1.5%",
                0.005 to "0.5%",
                0.0005 to "0%",
                0.125 to "12.5%",
                0.0025 to "0.2%",
                100.0 to "100%",
                0.999 to "99.9%",
                0.9995 to "100%",
                33.333 to "33.3%",
                0.0835 to "8.4%",
                0.0845 to "8.4%",
                250.0 to "250%",
                99.95 to "100%",
                99.949 to "99.9%",
                -0.5 to "-50%",
                -50.0 to "-5,000%",
                0.2225 to "22.2%",
                0.2235 to "22.4%",
                2.675 to "2.7%",
                12345.678 to "12,345.7%",
                Double.NaN to "NaN%",
                Double.POSITIVE_INFINITY to "∞%",
                Double.NEGATIVE_INFINITY to "-∞%",
            )
        for ((value, text) in expected) {
            assertEquals(value.toString(), text, CapFormat.percentage(value))
        }
    }

    @Test
    fun countsUseCompactNames() {
        val expected =
            mapOf(
                0 to "0",
                7 to "7",
                999 to "999",
                1000 to "1K",
                1049 to "1K",
                1050 to "1K",
                1051 to "1.1K",
                1200 to "1.2K",
                1250 to "1.2K",
                1350 to "1.4K",
                1450 to "1.4K",
                1550 to "1.6K",
                1950 to "2K",
                1999 to "2K",
                9949 to "9.9K",
                9950 to "10K",
                9999 to "10K",
                10000 to "10K",
                12345 to "12.3K",
                99949 to "99.9K",
                99950 to "100K",
                150000 to "150K",
                999499 to "999.5K",
                999949 to "999.9K",
                999950 to "1M",
                999999 to "1M",
                1000000 to "1M",
                1050000 to "1M",
                1150000 to "1.2M",
                1250000 to "1.2M",
                1500000000 to "1.5B",
                Int.MAX_VALUE to "2.1B",
                -999 to "-999",
                -1200 to "-1.2K",
                -999950 to "-1M",
                Int.MIN_VALUE to "-2.1B",
            )
        for ((value, text) in expected) {
            assertEquals(value.toString(), text, CapFormat.count(value))
        }
    }

    @Test
    fun relativeDatesMatchIOS() {
        val lines = javaClass.getResource("/relative-dates.txt")!!.readText().lines()
        var zone = ZoneId.of("UTC")
        var firstDay = DayOfWeek.MONDAY
        var now = Instant.EPOCH
        var checked = 0
        for (line in lines.filter { it.isNotEmpty() }) {
            if (line.startsWith("zone ")) {
                val fields = line.split(' ')
                zone = ZoneId.of(fields[1])
                firstDay = DayOfWeek.valueOf(fields[2])
                now = Instant.ofEpochSecond(fields[3].toLong())
                continue
            }
            val (offset, expected) = line.split('|')
            val date = now.minusSeconds(offset.toLong())
            assertEquals("$zone $offset", expected, CapFormat.relative(date, now, zone, firstDay))
            checked += 1
        }
        assertEquals(192, checked)
    }

    @Test
    fun relativeDatesWithinAMinuteAreJustNow() {
        val now = Instant.parse("2026-11-30T12:00:00Z")
        val utc = ZoneId.of("UTC")
        for (seconds in listOf(0L, 1, 59, -1, -59)) {
            val text = CapFormat.relative(now.minusSeconds(seconds), now, utc, DayOfWeek.MONDAY)
            assertEquals(seconds.toString(), "Just now", text)
        }
        assertEquals(
            "Just now",
            CapFormat.relative(now.minusMillis(59_999), now, utc, DayOfWeek.MONDAY),
        )
        assertEquals(
            "1 min. ago",
            CapFormat.relative(now.minusSeconds(60), now, utc, DayOfWeek.MONDAY),
        )
        assertEquals(
            "in 1 min.",
            CapFormat.relative(now.plusSeconds(60), now, utc, DayOfWeek.MONDAY),
        )
        assertEquals(
            "1 min. ago",
            CapFormat.relative(now.minusMillis(89_400), now, utc, DayOfWeek.MONDAY),
        )
        assertEquals(
            "2 min. ago",
            CapFormat.relative(now.minusMillis(89_500), now, utc, DayOfWeek.MONDAY),
        )
    }

    @Test
    fun byteCountsMatchIOS() {
        val expected =
            mapOf(
                0L to "Zero KB",
                1L to "1 byte",
                2L to "2 bytes",
                999L to "999 bytes",
                1000L to "1 KB",
                1024L to "1 KB",
                1499L to "1 KB",
                1500L to "2 KB",
                2500L to "3 KB",
                999_499L to "999 KB",
                999_500L to "1 MB",
                1_049_999L to "1 MB",
                1_050_000L to "1.1 MB",
                1_250_000L to "1.3 MB",
                25_000_000L to "25 MB",
                999_949_999L to "999.9 MB",
                999_950_000L to "1 GB",
                1_005_000_000L to "1.01 GB",
                1_025_000_000L to "1.03 GB",
                5_000_000_000L to "5 GB",
                999_999_999_999L to "1 TB",
                1_234_567_890_123L to "1.23 TB",
                1_000_000_000_000_000L to "1 PB",
                Long.MAX_VALUE to "9.22 EB",
                -1L to "-1 byte",
                -1500L to "-2 KB",
                -1_500_000L to "-1.5 MB",
            )
        for ((value, text) in expected) {
            assertEquals(value.toString(), text, CapFormat.byteCount(value))
        }
    }

    @Test
    fun namesRegionsAndKeepsUnknownCodes() {
        assertEquals("United Kingdom", CapFormat.regionName("gb", Locale.ENGLISH))
        assertEquals("Deutschland", CapFormat.regionName("DE", Locale.GERMAN))
        assertEquals("xx", CapFormat.regionName("xx", Locale.ENGLISH))
        assertEquals("", CapFormat.regionName("", Locale.ENGLISH))
        assertEquals("not a code", CapFormat.regionName("not a code", Locale.ENGLISH))
    }
}

class WebVttTest {
    private fun cue(id: Int, start: Double, end: Double, text: String) =
        TranscriptCue(id, start, end, text)

    @Test
    fun parsesCuesAndStripsMarkup() {
        val source =
            "WEBVTT\r\n\r\n1\r\n00:00:01.000 --> 00:00:04.500 align:start\r\n<v Richie>Hello there</v>\r\n\r\n00:01:02,250 --> 00:01:05.000\nSecond line\ncontinues\n\nbroken --> cue\nIgnored\n"
        val cues = WebVtt.parse(source)
        assertEquals(2, cues.size)
        assertEquals(1.0, cues[0].start, 0.0)
        assertEquals(4.5, cues[0].end, 0.0)
        assertEquals("Hello there", cues[0].text)
        assertEquals(62.25, cues[1].start, 0.0)
        assertEquals("Second line continues", cues[1].text)
    }

    @Test
    fun readsTimingsTheWayIOSDoes() {
        val expected =
            mapOf(
                "WEBVTT\n\n00:01.000 --> 00:02.000\nshort form" to
                    listOf(cue(0, 1.0, 2.0, "short form")),
                "WEBVTT\n\n1:02:03.5 --> 1:02:04\nhours" to listOf(cue(0, 3723.5, 3724.0, "hours")),
                "WEBVTT\n\n00:00:01.000-->00:00:02.000\nno spaces" to
                    listOf(cue(0, 1.0, 2.0, "no spaces")),
                "WEBVTT\n\n00:00:01.000 -->\t00:00:02.000\ntab after arrow" to
                    listOf(cue(0, 1.0, 2.0, "tab after arrow")),
                "WEBVTT\n\n00:00:01.000 --> 00:00:02.000 --> 00:00:03.000\ntwo arrows" to
                    emptyList(),
                "WEBVTT\n\n-1:30 --> +2:00.5\nsigned" to listOf(cue(0, -30.0, 120.5, "signed")),
                "WEBVTT\n\n00::05 --> 00:::07\nempty pieces\n\n:05 --> 00:07\nleading colon\n\n1:2:3:4 --> 00:07\nfour pieces\n\n05 --> 00:07\none piece" to
                    listOf(cue(0, 5.0, 7.0, "empty pieces")),
                "WEBVTT\n\n\uFEFF00:00:01.000 --> 00:00:02.000\nbom in timing\n\n00:00:03.000 --> 00:00:04.000\u00A0\nnbsp after end\n\n00:00:05.000 --> \u00A000:00:06.000\nnbsp before end\n\n\u00A000:00:07.000 --> 00:00:08.000\nnbsp before start\n\n00:00:09.000\u000C --> 00:00:10.000\nform feed after start" to
                    listOf(
                        cue(0, 3.0, 4.0, "nbsp after end"),
                        cue(1, 5.0, 6.0, "nbsp before end"),
                        cue(2, 7.0, 8.0, "nbsp before start"),
                    ),
                "WEBVTT\n\n\u0660\u0660:\u0660\u0661 --> 00:02\narabic digits\n\n00:01 --> 00:\u0660\u0662\narabic end" to
                    emptyList(),
                "WEBVTT\n\n00:00:02.000 --> 00:00:01.000\nend before start\n\n00:00:00.000 --> 00:00:00.000\nzero length" to
                    listOf(cue(0, 2.0, 1.0, "end before start"), cue(1, 0.0, 0.0, "zero length")),
                "" to emptyList(),
                "WEBVTT" to emptyList(),
            )
        for ((source, cues) in expected) {
            assertEquals(source, cues, WebVtt.parse(source))
        }
    }

    @Test
    fun readsCueTextTheWayIOSDoes() {
        val expected =
            mapOf(
                "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\n\n\n00:00:03.000 --> 00:00:04.000\nafter empty cue" to
                    listOf(cue(0, 3.0, 4.0, "after empty cue")),
                "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\n<i></i>   \n\n00:00:03.000 --> 00:00:04.000\n <b>bold</b> and <u>under</u> \n" to
                    listOf(cue(0, 3.0, 4.0, "bold and under")),
                "00:00:01.000 --> 00:00:02.000\nline one\r\rline two after two CRs\n\n00:00:03.000 --> 00:00:04.000\n\u00A0\u0085padded\u2028\u001F\n" to
                    listOf(cue(0, 1.0, 2.0, "line one"), cue(1, 3.0, 4.0, "padded\u2028\u001F")),
                "\uFEFFWEBVTT\n\n00:00:01.000 --> 00:00:02.000\ntext --> with arrow\nsecond" to
                    listOf(cue(0, 1.0, 2.0, "text --> with arrow second")),
            )
        for ((source, cues) in expected) {
            assertEquals(source, cues, WebVtt.parse(source))
        }
    }

    @Test
    fun settingsMayFollowTheEndTimeAfterATab() {
        val sources =
            listOf(
                "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\tline:0\nkept",
                "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\t\talign:start position:10%\nkept",
                "WEBVTT\n\n00:00:01.000 -->\t00:00:02.000\tline:0 align:start\nkept",
                "WEBVTT\n\n00:00:01.000 --> \t 00:00:02.000 \tline:0\nkept",
            )
        for (source in sources) {
            assertEquals(source, listOf(cue(0, 1.0, 2.0, "kept")), WebVtt.parse(source))
        }
    }

    @Test
    fun timingsMustBePlainFiniteNumbers() {
        for (seconds in
            listOf("inf", "-inf", "infinity", "nan", "NaN", "0x10", "0x1p4", "1e999", "1f", "1d")) {
            assertNull(seconds, WebVtt.parseTime("00:00:$seconds"))
            assertEquals(
                seconds,
                emptyList<TranscriptCue>(),
                WebVtt.parse("WEBVTT\n\n00:00:$seconds --> 00:00:02\ntext"),
            )
        }
        val accepted =
            mapOf(
                "00:00:1e1" to 10.0,
                "00:00:+.5e1" to 5.0,
                "00:00:5." to 5.0,
                "0:04.500" to 4.5,
                "01:1e-999" to 60.0,
                "9223372036854775807:00" to 9223372036854775807.0 * 60,
            )
        for ((time, seconds) in accepted) {
            assertEquals(time, seconds, WebVtt.parseTime(time)!!, 0.0)
        }
        for (time in listOf("9223372036854775808:00", "1.0:00", " 1:00:00 :00", "1_0:00", "")) {
            assertNull(time, WebVtt.parseTime(time))
        }
    }
}

class DiskCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private val counts = MapSerializer(String.serializer(), Int.serializer())

    @Test
    fun namespacesAndRejectsUnsafeNamespaces() = runTest {
        val base = folder.newFolder()
        val cache = SnapshotCache(File(base, "snap"))
        cache.write(counts, mapOf("a" to 1), "user_1", "caps/org_1")
        assertEquals(mapOf("a" to 1), cache.read(counts, "user_1", "caps/org_1"))
        assertNull(cache.read(counts, "user_2", "caps/org_1"))
        cache.write(counts, mapOf("a" to 1), "../evil", "x")
        assertFalse(File(base, "evil").exists())
        cache.removeAll()
        assertNull(cache.read(counts, "user_1", "caps/org_1"))
    }

    @Test
    fun keysBecomeFileNamesThatCannotLeaveTheNamespace() = runTest {
        val root = folder.newFolder()
        val cache = SnapshotCache(root)
        val names =
            mapOf(
                "caps/org_1" to "caps_org_1",
                "caps-org_1-personal-root" to "caps-org_1-personal-root",
                "a.b" to "a_b",
                ".." to "__",
                "../../x" to "______x",
                "a b" to "a_b",
                "a\u0000b" to "a_b",
                "\uD83D\uDE00" to "_",
                "\u00E9" to "\u00E9",
                "\u4E2D\u6587" to "\u4E2D\u6587",
                "\u00BD\u00B2\u2167\u0663" to "\u00BD\u00B2\u2167\u0663",
                "k".repeat(200) to "k".repeat(200),
            )
        for ((key, name) in names) {
            cache.write(counts, mapOf(key to 1), "user_1", key)
            assertTrue(key, File(root, "user_1/$name.json").isFile)
            assertEquals(key, mapOf(key to 1), cache.read(counts, "user_1", key))
        }
        val before = File(root, "user_1").list()!!.toSet()
        for (key in listOf("", "k".repeat(201))) {
            cache.write(counts, mapOf("a" to 1), "user_1", key)
            assertNull(cache.read(counts, "user_1", key))
        }
        assertEquals(before, File(root, "user_1").list()!!.toSet())
        assertEquals(listOf("user_1"), root.list()!!.toList())
    }

    @Test
    fun namespacesMustBeIds() = runTest {
        val root = folder.newFolder()
        val cache = SnapshotCache(root)
        for (namespace in listOf("", "..", ".", "a/b", "a\\b", "user 1", "u".repeat(129))) {
            cache.write(counts, mapOf("a" to 1), namespace, "caps")
            assertNull(namespace, cache.read(counts, namespace, "caps"))
        }
        assertEquals(emptyList<String>(), root.list()!!.toList())
        cache.write(counts, mapOf("a" to 1), "u".repeat(128), "caps")
        assertEquals(listOf("u".repeat(128)), root.list()!!.toList())
    }

    @Test
    fun aNewSnapshotReplacesTheOldOneAndLeavesNothingElseBehind() = runTest {
        val root = folder.newFolder()
        val cache = SnapshotCache(root)
        cache.write(counts, mapOf("a" to 1), "user_1", "caps")
        cache.write(counts, mapOf("b" to 2), "user_1", "caps")
        assertEquals(mapOf("b" to 2), cache.read(counts, "user_1", "caps"))
        assertEquals(listOf("caps.json"), File(root, "user_1").list()!!.toList())
    }

    @Test
    fun writesToOneKeyDoNotInterleave() = runTest {
        val root = folder.newFolder()
        val cache = SnapshotCache(root)
        val snapshots = (0 until 64).map { index -> (0..index).associate { "key$it" to index } }
        snapshots
            .map { launch(Dispatchers.Default) { cache.write(counts, it, "user_1", "caps") } }
            .joinAll()
        assertTrue(cache.read(counts, "user_1", "caps") in snapshots)
        assertEquals(listOf("caps.json"), File(root, "user_1").list()!!.toList())
    }

    @Test
    fun removesOneSnapshotOrAllOfThem() = runTest {
        val root = folder.newFolder()
        val cache = SnapshotCache(root)
        cache.write(counts, mapOf("a" to 1), "user_1", "bootstrap")
        cache.write(counts, mapOf("b" to 2), "user_1", "caps")
        cache.write(counts, mapOf("c" to 3), "user_2", "caps")
        cache.remove("user_1", "caps")
        cache.remove("user_1", "never-written")
        cache.remove("../evil", "caps")
        assertNull(cache.read(counts, "user_1", "caps"))
        assertEquals(mapOf("a" to 1), cache.read(counts, "user_1", "bootstrap"))
        assertEquals(mapOf("c" to 3), cache.read(counts, "user_2", "caps"))
        cache.removeAll()
        assertFalse(root.exists())
        cache.removeAll()
        assertNull(cache.read(counts, "user_1", "bootstrap"))
        cache.write(counts, mapOf("d" to 4), "user_1", "bootstrap")
        assertEquals(mapOf("d" to 4), cache.read(counts, "user_1", "bootstrap"))
    }

    @Test
    fun unreadableSnapshotsReadAsMissing() = runTest {
        val root = folder.newFolder()
        val cache = SnapshotCache(root)
        cache.write(counts, mapOf("a" to 1), "user_1", "caps")
        assertNull(cache.read(CapsPage.serializer(), "user_1", "caps"))
        File(root, "user_1/caps.json").writeText("{\"a\":")
        assertNull(cache.read(counts, "user_1", "caps"))
        File(root, "user_1/caps.json").writeText("")
        assertNull(cache.read(counts, "user_1", "caps"))
        File(root, "user_1/caps.json").delete()
        File(root, "user_1/caps.json").mkdir()
        assertNull(cache.read(counts, "user_1", "caps"))
    }

    @Test
    fun aCacheThatCannotBeWrittenStaysQuiet() = runTest {
        val blocked = folder.newFile()
        val cache = SnapshotCache(blocked)
        cache.write(counts, mapOf("a" to 1), "user_1", "caps")
        assertNull(cache.read(counts, "user_1", "caps"))
        cache.remove("user_1", "caps")
        assertTrue(blocked.isFile)
    }

    @Test
    fun aFailedWriteRemovesWhatItCouldNotReplace() = runTest {
        val root = folder.newFolder()
        val cache = SnapshotCache(root)
        cache.write(counts, mapOf("a" to 1), "user_1", "caps")
        cache.write(Unencodable, 1, "user_1", "caps")
        assertEquals(mapOf("a" to 1), cache.read(counts, "user_1", "caps"))
        File(root, "user_1/bootstrap.json").mkdirs()
        File(root, "user_1/bootstrap.json/stale").writeText("x")
        cache.write(counts, mapOf("b" to 2), "user_1", "bootstrap")
        assertEquals(listOf("caps.json"), File(root, "user_1").list()!!.toList())
        cache.write(counts, mapOf("b" to 2), "user_1", "bootstrap")
        assertEquals(mapOf("b" to 2), cache.read(counts, "user_1", "bootstrap"))
    }

    @Test
    fun libraryAndSessionSnapshotsSurviveTheDisk() = runTest {
        val cache = SnapshotCache(folder.newFolder())
        val page = CapJson.json.decodeFromString<CapsPage>(fixture("caps"))
        val bootstrap = CapJson.json.decodeFromString<Bootstrap>(fixture("bootstrap"))
        val analytics = CapJson.json.decodeFromString<AnalyticsResponse>(fixture("analytics"))
        cache.write(CapsPage.serializer(), page, "user_123", "caps-org_123-personal-root")
        cache.write(Bootstrap.serializer(), bootstrap, "user_123", "bootstrap")
        cache.write(AnalyticsResponse.serializer(), analytics, "user_123", "analytics-org_123")
        assertEquals(
            page,
            cache.read(CapsPage.serializer(), "user_123", "caps-org_123-personal-root"),
        )
        assertEquals(bootstrap, cache.read(Bootstrap.serializer(), "user_123", "bootstrap"))
        assertEquals(
            analytics,
            cache.read(AnalyticsResponse.serializer(), "user_123", "analytics-org_123"),
        )
        assertNull(cache.read(Bootstrap.serializer(), "user_123", "caps-org_123-personal-root"))
    }
}

class CaptionPhraseTest {
    private val long =
        TranscriptCue(
            0,
            10.0,
            20.0,
            "So the first thing you will notice is that the timeline now snaps clips to each other and to the playhead, which makes trimming much faster",
        )

    @Test
    fun shortCuesShowWhole() {
        val cue = TranscriptCue(0, 0.0, 2.0, "Short and sweet.")
        assertEquals("Short and sweet.", cue.caption(1.0))
    }

    @Test
    fun longCuesSplitIntoEvenPhrasesOfWholeWords() {
        val phrases = TranscriptCue.phrases(long.text, 64)
        assertEquals(3, phrases.size)
        assertTrue(phrases.all { it.length <= 64 })
        assertEquals(long.text, phrases.joinToString(" "))
        val lengths = phrases.map { it.length }
        assertTrue(lengths.max() - lengths.min() < 25)
    }

    @Test
    fun phrasesFollowTheSpeech() {
        val phrases = TranscriptCue.phrases(long.text, 64)
        assertEquals(phrases[0], long.caption(10.2))
        assertEquals(phrases[1], long.caption(15.0))
        assertEquals(phrases[2], long.caption(19.9))
        assertEquals(phrases[2], long.caption(25.0))
    }

    @Test
    fun aSingleLongWordStillShows() {
        val word = "w".repeat(90)
        assertEquals(listOf(word), TranscriptCue.phrases(word, 64))
    }

    @Test
    fun phrasesBreakWhereIOSBreaksThem() {
        val word = "w".repeat(90)
        val expected =
            mapOf(
                (long.text to 64) to
                    listOf(
                        "So the first thing you will notice is that the",
                        "timeline now snaps clips to each other and to",
                        "the playhead, which makes trimming much faster",
                    ),
                (long.text to 20) to
                    listOf(
                        "So the first thing",
                        "you will notice is",
                        "that the timeline",
                        "now snaps clips to",
                        "each other and to",
                        "the playhead, which",
                        "makes trimming much",
                        "faster",
                    ),
                ("" to 64) to emptyList(),
                ("   " to 64) to emptyList(),
                ("  padded   words\there\nand there  " to 64) to
                    listOf("padded words here and there"),
                ("  padded   words\there\nand there  " to 20) to
                    listOf("padded words", "here and there"),
                ("$word tail" to 64) to listOf(word, "tail"),
                ("head $word" to 20) to listOf("head", word),
                ("ab ".repeat(60) to 64) to List(3) { List(20) { "ab" }.joinToString(" ") },
                ("ab ".repeat(60) to 20) to
                    List(8) { List(6) { "ab" }.joinToString(" ") } +
                        List(7) { "ab" }.joinToString(" ") +
                        List(5) { "ab" }.joinToString(" "),
                ("word ".repeat(13) + "x" to 64) to
                    listOf(
                        "word word word word word word",
                        "word word word word word word word x",
                    ),
                ("word ".repeat(13) + "x" to 20) to
                    listOf(
                        "word word word",
                        "word word word",
                        "word word word",
                        "word word word word",
                        "x",
                    ),
                ("one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen" to
                    20) to
                    listOf(
                        "one two three",
                        "four five six",
                        "seven eight nine",
                        "ten eleven twelve",
                        "thirteen fourteen",
                        "fifteen sixteen",
                        "seventeen",
                    ),
                ("a".repeat(62) + " b" to 64) to listOf("a".repeat(62) + " b"),
                ("a".repeat(63) + " b" to 64) to listOf("a".repeat(63), "b"),
                ("a".repeat(64) + " b" to 64) to listOf("a".repeat(64), "b"),
                ("non\u00A0breaking\u00A0spaces\u00A0split\u00A0too\u00A0when\u00A0the\u00A0text\u00A0is\u00A0long\u00A0enough\u00A0to\u00A0need\u00A0more\u00A0than\u00A0one\u00A0phrase" to
                    64) to
                    listOf(
                        "non breaking spaces split too when the text",
                        "is long enough to need more than one phrase",
                    ),
                ("zero\u200Bwidth\u200Bspace does not split words even when the caption is long enough to be split into several" to
                    64) to
                    listOf(
                        "zero\u200Bwidth\u200Bspace does not split words even when",
                        "the caption is long enough to be split into several",
                    ),
            )
        for ((input, phrases) in expected) {
            assertEquals("$input", phrases, TranscriptCue.phrases(input.first, input.second))
        }
    }

    @Test
    fun phraseLengthsCountCharactersNotCodeUnits() {
        for (character in listOf("\uD83D\uDE00", "e\u0301")) {
            val group = character.repeat(10)
            val text = List(7) { group }.joinToString(" ")
            assertEquals(
                character,
                listOf(List(3) { group }.joinToString(" "), List(4) { group }.joinToString(" ")),
                TranscriptCue.phrases(text, 64),
            )
            assertEquals(character, List(7) { group }, TranscriptCue.phrases(text, 20))
        }
    }

    @Test
    fun captionsChangeWhenIOSChangesThem() {
        val phrases = TranscriptCue.phrases(long.text, 64)
        val expected =
            mapOf(
                -5.0 to 0,
                9.99 to 0,
                10.0 to 0,
                13.3 to 0,
                13.4 to 1,
                16.6 to 1,
                16.7 to 2,
                20.0 to 2,
                Double.NaN to 2,
                Double.POSITIVE_INFINITY to 2,
                Double.NEGATIVE_INFINITY to 0,
            )
        for ((time, index) in expected) {
            assertEquals(time.toString(), phrases[index], long.caption(time))
        }
        assertEquals(phrases[0], long.copy(end = 10.0).caption(10.0))
        assertEquals(phrases[0], long.copy(start = 20.0, end = 10.0).caption(15.0))
        assertEquals("   ", TranscriptCue(0, 0.0, 1.0, "   ").caption(0.5))
        val narrow = TranscriptCue(0, 0.0, 10.0, "one two three four five six")
        assertEquals("one two", narrow.caption(0.0, 10))
        assertEquals("three four", narrow.caption(3.0, 10))
        assertEquals("three four", narrow.caption(5.0, 10))
        assertEquals("five six", narrow.caption(9.0, 10))
    }
}

private object Unencodable : SerializationStrategy<Int> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("so.cap.kit.Unencodable", PrimitiveKind.INT)

    override fun serialize(encoder: Encoder, value: Int) =
        throw SerializationException("Cannot be encoded")
}
