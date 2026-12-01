package so.cap.kit

data class TranscriptCue(val id: Int, val start: Double, val end: Double, val text: String)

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
