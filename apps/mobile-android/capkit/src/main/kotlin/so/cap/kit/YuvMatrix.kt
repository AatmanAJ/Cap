package so.cap.kit

/** One way of turning a video's own numbers into colours. */
class YuvMatrix
private constructor(
    private val name: String,
    private val offset: Int,
    private val gain: Int,
    private val redV: Int,
    private val greenU: Int,
    private val greenV: Int,
    private val blueU: Int,
) {
    fun argb(y: Int, u: Int, v: Int): Int {
        val light = (y - offset) * gain
        val blue = u - 128
        val red = v - 128
        val r = clamp(light + redV * red)
        val g = clamp(light - greenU * blue - greenV * red)
        val b = clamp(light + blueU * blue)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun clamp(value: Int): Int = ((value + HALF) shr BITS).coerceIn(0, 255)

    /** The same for a shader: a column each for Y, U and V, to use after [zero] is taken off. */
    val columns: FloatArray
        get() =
            intArrayOf(gain, gain, gain, 0, -greenU, blueU, redV, -greenV, 0)
                .map { it.toFloat() / (1 shl BITS) }
                .toFloatArray()

    val zero: FloatArray
        get() = floatArrayOf(offset / 255f, 128 / 255f, 128 / 255f)

    /**
     * Puts right colours that were read with this matrix although they needed [right]. What this
     * one cut short stays short.
     */
    fun toward(right: YuvMatrix): ColourFix {
        val back = inverse(columns)
        val fixed = right.columns
        val change =
            FloatArray(9) { at ->
                (0..2)
                    .sumOf { (fixed[it * 3 + at % 3] * back[at / 3 * 3 + it]).toDouble() }
                    .toFloat()
            }
        val shift =
            FloatArray(3) { row ->
                (0..2)
                    .sumOf { (fixed[it * 3 + row] * (zero[it] - right.zero[it])).toDouble() }
                    .toFloat()
            }
        return ColourFix(change, shift)
    }

    override fun toString(): String = name

    companion object {
        private const val BITS = 10
        private const val HALF = 1 shl (BITS - 1)
        private val LIMITED_709 = YuvMatrix("BT.709", 16, 1192, 1836, 218, 546, 2163)
        private val LIMITED_601 = YuvMatrix("BT.601", 16, 1192, 1634, 401, 833, 2066)
        private val FULL_709 = YuvMatrix("BT.709 full", 0, 1024, 1613, 192, 479, 1900)
        private val FULL_601 = YuvMatrix("BT.601 full", 0, 1024, 1436, 352, 731, 1815)

        val ALL = listOf(LIMITED_709, LIMITED_601, FULL_709, FULL_601)

        fun of(bt601: Boolean, full: Boolean): YuvMatrix =
            if (bt601) if (full) FULL_601 else LIMITED_601 else if (full) FULL_709 else LIMITED_709

        private fun inverse(m: FloatArray): FloatArray {
            fun minor(a: Int, b: Int, c: Int, d: Int) = m[a] * m[d] - m[b] * m[c]
            val whole =
                m[0] * minor(4, 5, 7, 8) - m[3] * minor(1, 2, 7, 8) + m[6] * minor(1, 2, 4, 5)
            return floatArrayOf(
                    minor(4, 5, 7, 8),
                    -minor(1, 2, 7, 8),
                    minor(1, 2, 4, 5),
                    -minor(3, 5, 6, 8),
                    minor(0, 2, 6, 8),
                    -minor(0, 2, 3, 5),
                    minor(3, 4, 6, 7),
                    -minor(0, 1, 6, 7),
                    minor(0, 1, 3, 4),
                )
                .map { it / whole }
                .toFloatArray()
        }
    }
}

/**
 * What to do to a colour: multiply by [columns], one each for red, green and blue, and add [shift].
 */
class ColourFix(val columns: FloatArray, val shift: FloatArray)
