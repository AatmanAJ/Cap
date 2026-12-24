package so.cap.kit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubtTest {
    private fun words(text: String, confidence: Double) =
        text.split(" ").mapIndexed { index, word ->
            SpokenWord(word, index.toDouble(), index + 0.5, confidence)
        }

    private val said =
        "So today I want to show you the new share page and how it loads before the video " +
            "has even finished going up to the library"

    @Test
    fun plainSpeechIsBelieved() {
        assertFalse(Doubt.about(words(said, 0.9)))
    }

    @Test
    fun wordsTheModelIsUnsureOfAreDoubted() {
        assertTrue(Doubt.about(words(said, 0.7)))
    }

    @Test
    fun theSamePhraseOverAndOverIsDoubted() {
        assertTrue(Doubt.about(words(List(8) { "I am going to" }.joinToString(" "), 0.95)))
    }

    @Test
    fun aFewWordsSayTooLittleToDoubtThem() {
        assertFalse(Doubt.about(words("Hola a todos y bienvenidos", 0.4)))
    }
}
