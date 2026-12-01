package so.cap.kit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SocialTest {
    @Test
    fun activeCueUsesHalfOpenRanges() {
        val cues =
            listOf(
                TranscriptCue(0, 0.0, 2.0, "a"),
                TranscriptCue(1, 2.0, 4.0, "b"),
                TranscriptCue(2, 6.0, 8.0, "c"),
            )
        assertEquals(0, TranscriptCue.active(cues, 0.0)?.id)
        assertEquals(1, TranscriptCue.active(cues, 2.0)?.id)
        assertNull(TranscriptCue.active(cues, 5.0))
        assertNull(TranscriptCue.active(cues, 9.0))
        assertNull(TranscriptCue.active(emptyList(), 1.0))
    }

    @Test
    fun noCueIsActiveOutsideEveryRange() {
        val cues =
            listOf(
                TranscriptCue(0, 1.0, 2.0, "a"),
                TranscriptCue(1, 3.0, 3.0, "b"),
                TranscriptCue(2, 6.0, 8.0, "c"),
            )
        assertNull(TranscriptCue.active(cues, 0.5))
        assertNull(TranscriptCue.active(cues, -1.0))
        assertNull(TranscriptCue.active(cues, 3.0))
        assertNull(TranscriptCue.active(cues, 8.0))
        assertNull(TranscriptCue.active(cues, Double.NaN))
        assertNull(TranscriptCue.active(cues, Double.POSITIVE_INFINITY))
        assertEquals(0, TranscriptCue.active(cues, 1.999)?.id)
        assertEquals(2, TranscriptCue.active(cues, 7.999)?.id)
    }
}
