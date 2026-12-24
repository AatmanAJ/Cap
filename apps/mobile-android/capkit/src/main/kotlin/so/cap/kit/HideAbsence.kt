package so.cap.kit

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Says when something that can't be followed any more is certainly gone, so that its cover needn't
 * stay. It was seen clearly at [clearly] in [seen], [page] is the last picture of the page it was
 * on, and [place] where it was by then. It had grown or shrunk to [size] times what it was.
 * Whatever may still be it leaves a doubt.
 */
internal class HideAbsence(
    seen: LumaFrame,
    clearly: HideBox,
    place: HideBox,
    private val page: LumaFrame,
    private val size: Double,
) {
    /** A few points of what was hidden, from its middle, to be looked for in other pictures. */
    private class Pattern(val across: IntArray, val down: IntArray, val luma: IntArray) {
        val size = luma.size
        val left = across.min()
        val right = across.max()
        val top = down.min()
        val bottom = down.max()
    }

    private class Small(val width: Int, val height: Int, val luma: IntArray)

    private class Verdict(
        val frame: LumaFrame,
        val since: Double,
        val another: Boolean,
        val gone: Boolean,
    )

    // While it shrinks it may be anywhere, at any size down to what can't be read.
    private val patterns: List<Pattern?> =
        seen.smaller().let { small ->
            val sizes = generateSequence(1.0) { it / STEP }.takeWhile { it >= SMALLEST }
            (if (size < 1 - STEADY) sizes.toList() else listOf(1.0)).map {
                small.pattern(clearly, it)
            }
        }
    private val before = page.smaller()
    private val placeX = (place.x + place.width / 2) * before.width
    private val placeY = (place.y + place.height / 2) * before.height
    private var last: Verdict? = null

    /**
     * Whether it is gone from [frame]. It has to be another page altogether, unless [anyway]: then
     * it is enough that nothing on it looks like what was hidden.
     */
    fun isCertain(frame: LumaFrame, anyway: Boolean): Boolean {
        if (frame.width != page.width || frame.height != page.height) return false
        // Zoomed in, it can be larger than anything there is to compare with.
        if (size > 1 + STEADY) return false
        val before = last
        if (before != null && before.frame.looksLike(frame)) return before.gone
        val another = isAnother(frame)
        // Looking for it takes long, so while nothing changes for a while it is done rarely.
        if (before != null && before.another == another) {
            val settled = abs(before.frame.time - before.since) > SETTLED
            if (settled && abs(frame.time - before.frame.time) < RARELY) return before.gone
        }
        // What had no shape can't be looked for, but it is gone with its page.
        val shapeless = patterns.first() == null
        val gone = (another || anyway && !shapeless) && !shows(frame)
        val same = before?.takeIf { it.gone == gone && it.another == another }
        last = Verdict(frame, same?.since ?: frame.time, another, gone)
        return gone
    }

    private fun isAnother(frame: LumaFrame): Boolean {
        val (kept, counted) = kept(frame, 0)
        return counted >= LEAST_BLOCKS && kept < counted * LEFT_OVER
    }

    /** Whether [frame] is the same page, moved down by [rows]. */
    fun isMoved(frame: LumaFrame, rows: Int): Boolean {
        val (kept, counted) = kept(frame, rows)
        return counted >= LEAST_BLOCKS && kept >= counted * MOVED
    }

    /** How many blocks of the page are still there [rows] further down, and how many there were. */
    private fun kept(frame: LumaFrame, rows: Int): Pair<Int, Int> {
        var kept = 0
        var counted = 0
        for (row in 0 until ROWS) for (column in 0 until COLUMNS) {
            val alike = alike(frame, column, row, rows) ?: continue
            counted++
            if (alike >= KEPT) kept++
        }
        return kept to counted
    }

    /** How alike a block of the page is in both pictures, or null when it is plain in both. */
    private fun alike(frame: LumaFrame, column: Int, row: Int, down: Int): Double? {
        val sums = Sums()
        val top = max(row * page.height / ROWS, -down)
        val bottom = min((row + 1) * page.height / ROWS, page.height - down)
        for (y in top until bottom step 2) {
            for (x in
                column * page.width / COLUMNS until (column + 1) * page.width / COLUMNS step 2) {
                val at = y * page.width + x
                val there = at + down * page.width
                sums.add(page.luma[at].toInt() and 0xFF, frame.luma[there].toInt() and 0xFF)
            }
        }
        if (sums.count == 0) return null
        if (max(sums.varianceA, sums.varianceB) < PLAIN * PLAIN) return null
        return sums.likeness()
    }

    private fun shows(frame: LumaFrame): Boolean {
        val small = frame.smaller()
        return patterns.any { it != null && small.has(it) }
    }

    private fun Small.pattern(place: HideBox, size: Double): Pattern? {
        val left = (place.x * width).roundToInt().coerceIn(0, width - 1)
        val top = (place.y * height).roundToInt().coerceIn(0, height - 1)
        val right = (place.right * width).roundToInt().coerceIn(left + 1, width)
        val bottom = (place.bottom * height).roundToInt().coerceIn(top + 1, height)
        val across = max(1, ((right - left) * size).roundToInt())
        val down = max(1, ((bottom - top) * size).roundToInt())
        val step = max(1.0, sqrt(across * down / POINTS))
        val xs = mutableListOf<Int>()
        val ys = mutableListOf<Int>()
        val values = mutableListOf<Int>()
        for (row in 0 until (down / step).toInt()) for (column in 0 until (across / step).toInt()) {
            val x = ((column + 0.5) * step).toInt()
            val y = ((row + 0.5) * step).toInt()
            xs += x - across / 2
            ys += y - down / 2
            values +=
                luma[(top + y * (bottom - top) / down) * width + left + x * (right - left) / across]
        }
        val mean = values.average()
        val variance = values.sumOf { (it - mean).pow(2) } / max(1, values.size)
        if (values.size < LEAST_POINTS || variance < SHAPELESS * SHAPELESS) return null
        return Pattern(xs.toIntArray(), ys.toIntArray(), values.toIntArray())
    }

    /**
     * Whether [pattern] can be found anywhere, also with up to half of it cut off. What looked like
     * it all along, such as the next number in a list, doesn't count.
     */
    private fun Small.has(pattern: Pattern): Boolean {
        for (y in 0 until height) for (x in 0 until width) {
            if (likeness(pattern, x, y, ROUGHLY) < MAYBE) continue
            if (closest(pattern, x, y) < ALIKE) continue
            val aside = abs(x - placeX) > NEAR || abs(y - placeY) > NEAR
            if (!aside || before.closest(pattern, x, y) < ALREADY) return true
        }
        return false
    }

    /** Whether it is where it was last, whatever its light and shade. */
    fun isInPlace(frame: LumaFrame): Boolean {
        val pattern = patterns.first() ?: return false
        if (frame.width != page.width || frame.height != page.height) return false
        val small = frame.smaller()
        val x = placeX.roundToInt()
        val y = placeY.roundToInt()
        return (-1..1).any { down ->
            (-1..1).any { across -> small.closest(pattern, x + across, y + down) >= ALIKE }
        }
    }

    /** Whether the last of it can still be seen at the left or right side of [frame]. */
    fun isAtTheSide(frame: LumaFrame): Boolean {
        val pattern = patterns.first() ?: return false
        val small = frame.smaller()
        val middle = placeY.roundToInt()
        for (y in middle - NEAR..middle + NEAR) {
            for (x in -pattern.right..-pattern.left) {
                if (small.closest(pattern, x, y, REST) >= ALIKE) return true
            }
            for (x in small.width - pattern.right until small.width - pattern.left) {
                if (small.closest(pattern, x, y, REST) >= ALIKE) return true
            }
        }
        return false
    }

    /** How alike they are at best, as it may lie halfway between two points. */
    private fun Small.closest(
        pattern: Pattern,
        x: Int,
        y: Int,
        least: Int = pattern.size / 2,
    ): Double =
        maxOf(
            likeness(pattern, x, y, 1, least),
            likeness(pattern, x, y, 1, least, right = 1),
            likeness(pattern, x, y, 1, least, down = 1),
        )

    private fun Small.likeness(
        pattern: Pattern,
        x: Int,
        y: Int,
        step: Int,
        least: Int = pattern.size / step / 2,
        right: Int = 0,
        down: Int = 0,
    ): Double {
        val whole =
            x + pattern.left >= 0 &&
                x + pattern.right + right < width &&
                y + pattern.top >= 0 &&
                y + pattern.bottom + down < height
        val sums = Sums()
        for (point in 0 until pattern.size step step) {
            val u = x + pattern.across[point]
            val v = y + pattern.down[point]
            if (!whole && (u < 0 || u + right >= width || v < 0 || v + down >= height)) continue
            val there = v * width + u
            sums.add(pattern.luma[point], (luma[there] + luma[there + down * width + right]) / 2)
        }
        return if (sums.count < least) 0.0 else sums.likeness()
    }

    private fun LumaFrame.smaller(): Small {
        val across = width / SMALLER
        val down = height / SMALLER
        val sums = IntArray(across * down)
        for (y in 0 until down * SMALLER) for (x in 0 until across * SMALLER) {
            sums[y / SMALLER * across + x / SMALLER] += luma[y * width + x].toInt() and 0xFF
        }
        return Small(across, down, sums)
    }

    private fun LumaFrame.looksLike(other: LumaFrame): Boolean {
        for (row in 0 until ROWS) for (column in 0 until COLUMNS) {
            var sum = 0
            var count = 0
            for (y in row * height / ROWS until (row + 1) * height / ROWS step 3) {
                for (x in column * width / COLUMNS until (column + 1) * width / COLUMNS step 3) {
                    val at = y * width + x
                    sum += abs((luma[at].toInt() and 0xFF) - (other.luma[at].toInt() and 0xFF))
                    count++
                }
            }
            if (sum > count * UNCHANGED) return false
        }
        return true
    }

    /** What it takes to compare the shape of two sets of points, whatever their light and shade. */
    private class Sums {
        var count = 0
        private var a = 0L
        private var b = 0L
        private var aa = 0L
        private var bb = 0L
        private var ab = 0L

        fun add(x: Int, y: Int) {
            count++
            a += x
            b += y
            aa += x.toLong() * x
            bb += y.toLong() * y
            ab += x.toLong() * y
        }

        val varianceA: Double
            get() = aa / count.toDouble() - (a / count.toDouble()).pow(2)

        val varianceB: Double
            get() = bb / count.toDouble() - (b / count.toDouble()).pow(2)

        fun likeness(): Double {
            val spread = sqrt(max(0.0, varianceA) * max(0.0, varianceB))
            if (spread < 1) return 0.0
            return (ab / count.toDouble() - a / count.toDouble() * (b / count.toDouble())) / spread
        }
    }

    private companion object {
        const val SMALLER = 2
        const val COLUMNS = 10
        const val ROWS = 22

        // Nothing that is only a little brighter in places tells one page from another.
        const val PLAIN = 3.0
        const val KEPT = 0.5
        const val LEFT_OVER = 0.2
        const val MOVED = 0.4
        const val LEAST_BLOCKS = 12
        const val STEADY = 0.03
        const val STEP = 1.05
        const val SMALLEST = 0.4
        const val POINTS = 200.0
        const val LEAST_POINTS = 24
        const val SHAPELESS = 3.0
        const val ROUGHLY = 5
        const val MAYBE = 0.35
        const val ALIKE = 0.87
        const val ALREADY = 0.75
        const val NEAR = 3
        const val UNCHANGED = 2.0
        const val REST = 12
        const val SETTLED = 1.0
        const val RARELY = 0.5
    }
}
