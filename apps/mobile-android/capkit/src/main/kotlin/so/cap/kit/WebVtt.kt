package so.cap.kit

import java.text.BreakIterator
import java.util.Locale
import kotlin.math.ceil

data class TranscriptCue(val id: Int, val start: Double, val end: Double, val text: String) {
    fun caption(time: Double, maxCharacters: Int = 64): String {
        val phrases = phrases(text, maxCharacters)
        if (phrases.size <= 1 || end <= start) return phrases.firstOrNull() ?: text
        val lengths = phrases.map { it.characterCount() }
        val spoken = (time - start) / (end - start) * lengths.sum()
        var reached = 0.0
        for ((index, phrase) in phrases.withIndex()) {
            reached += lengths[index]
            if (spoken < reached) return phrase
        }
        return phrases.last()
    }

    companion object {
        fun active(cues: List<TranscriptCue>, time: Double): TranscriptCue? {
            var low = 0
            var high = cues.size - 1
            var match: TranscriptCue? = null
            while (low <= high) {
                val middle = (low + high) / 2
                if (cues[middle].start <= time) {
                    match = cues[middle]
                    low = middle + 1
                } else {
                    high = middle - 1
                }
            }
            return match?.takeIf { time < it.end }
        }

        internal fun phrases(text: String, maxCharacters: Int): List<String> {
            val words = mutableListOf<String>()
            var wordStart = 0
            for (index in 0..text.length) {
                if (index < text.length && !text[index].isUnicodeWhiteSpace()) continue
                if (index > wordStart) words += text.substring(wordStart, index)
                wordStart = index + 1
            }
            if (words.isEmpty()) return emptyList()
            val whole = words.joinToString(" ")
            val length = whole.characterCount()
            if (length <= maxCharacters) return listOf(whole)
            val count = ceil(length.toDouble() / maxCharacters).toInt()
            val target = length.toDouble() / count
            val phrases = mutableListOf<String>()
            var current = mutableListOf<String>()
            var currentLength = 0
            for (word in words) {
                val wordLength = word.characterCount()
                val added = if (currentLength == 0) wordLength else currentLength + 1 + wordLength
                val evenBreak =
                    added > target && phrases.size < count - 1 && currentLength >= target * 0.6
                if (currentLength > 0 && (added > maxCharacters || evenBreak)) {
                    phrases += current.joinToString(" ")
                    current = mutableListOf(word)
                    currentLength = wordLength
                } else {
                    current += word
                    currentLength = added
                }
            }
            phrases += current.joinToString(" ")
            return phrases
        }
    }
}

object WebVtt {
    private val markup = Regex("<[^>]+>")
    private val wholeNumber = Regex("[+-]?[0-9]+")
    private val decimalNumber = Regex("[+-]?([0-9]+\\.?[0-9]*|\\.[0-9]+)([eE][+-]?[0-9]+)?")

    fun parse(source: String): List<TranscriptCue> {
        val cues = mutableListOf<TranscriptCue>()
        for (block in source.replace("\r\n", "\n").replace('\r', '\n').split("\n\n")) {
            val lines = block.split('\n').filter { it.isNotEmpty() }
            val timingIndex = lines.indexOfFirst { "-->" in it }
            if (timingIndex < 0) continue
            val parts = lines[timingIndex].split("-->")
            if (parts.size != 2) continue
            val start = parseTime(parts[0]) ?: continue
            val end =
                parseTime(parts[1].split(' ', '\t').firstOrNull { it.isNotEmpty() } ?: "")
                    ?: continue
            val text =
                lines.drop(timingIndex + 1).joinToString(" ").replace(markup, "").trim {
                    it.isFoundationWhitespaceOrNewline()
                }
            if (text.isEmpty()) continue
            cues += TranscriptCue(cues.size, start, end, text)
        }
        return cues
    }

    internal fun parseTime(raw: String): Double? {
        val pieces = raw.trim { it.isFoundationWhitespace() }.split(':').filter { it.isNotEmpty() }
        if (pieces.size !in 2..3) return null
        var seconds = 0.0
        for (piece in pieces.dropLast(1)) {
            val number = piece.takeIf(wholeNumber::matches)?.toLongOrNull() ?: return null
            seconds = seconds * 60 + number
        }
        val last =
            pieces.last().replace(',', '.').takeIf(decimalNumber::matches)?.toDouble()?.takeIf {
                it.isFinite()
            } ?: return null
        return seconds * 60 + last
    }
}

private fun Char.isFoundationWhitespace(): Boolean =
    this == '\t' || this == '\u200B' || category == CharCategory.SPACE_SEPARATOR

internal fun Char.isFoundationWhitespaceOrNewline(): Boolean =
    isFoundationWhitespace() ||
        this in '\n'..'\r' ||
        this == '\u0085' ||
        this == '\u2028' ||
        this == '\u2029'

private fun Char.isUnicodeWhiteSpace(): Boolean =
    this in '\t'..'\r' || this == '\u0085' || Character.isSpaceChar(this)

private fun String.characterCount(): Int {
    val characters = BreakIterator.getCharacterInstance(Locale.ROOT)
    characters.setText(this)
    var count = 0
    while (characters.next() != BreakIterator.DONE) count += 1
    return count
}
