package so.cap.kit

/**
 * Whether what was read is probably not what was said. A model that knows one language writes that
 * language whatever it hears: it is unsure of most words, or sure of the same few over and over.
 */
object Doubt {
    private const val ENOUGH = 20
    private const val SURE = 0.8
    private const val VARIED = 0.6
    private const val PHRASE = 3

    fun about(words: List<SpokenWord>): Boolean {
        if (words.size < ENOUGH) return false
        if (words.sumOf { it.confidence } / words.size < SURE) return true
        val phrases = words.map { it.text.lowercase() }.windowed(PHRASE)
        return phrases.toSet().size < phrases.size * VARIED
    }
}
