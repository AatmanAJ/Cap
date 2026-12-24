package so.cap.kit

import kotlin.math.abs

/** One thing on a line of the page: a word, a pause, unread speech, or the mark a cut leaves. */
data class FlowBox(
    val tokens: IntRange,
    val line: Int,
    val left: Float,
    val width: Float,
    val cut: Boolean = false,
) {
    val right: Float
        get() = left + width

    val middle: Float
        get() = left + width / 2
}

data class FlowBand(val line: Int, val left: Float, val right: Float)

/** How wide the page, a space and a cut's mark are, and how far words stay from that mark. */
data class FlowMetrics(
    val width: Float,
    val space: Float,
    val mark: Float,
    val beside: Float = 0f,
)

/**
 * A paragraph set as text: lines filled word by word, cut words folded into one mark, right-to-left
 * words in their own order. A pause is never parted from the word before it. Boxes are kept in the
 * order they are spoken.
 */
class WordFlow(val boxes: List<FlowBox>, val lines: Int, val rightToLeft: Boolean) {
    fun box(token: Int): FlowBox? {
        val index = boxes.binarySearch {
            if (it.tokens.last < token) -1 else if (it.tokens.first > token) 1 else 0
        }
        return boxes.getOrNull(index)
    }

    fun on(line: Int): List<FlowBox> = boxes.filter { it.line == line }

    fun nearest(line: Int, x: Float): FlowBox? {
        val on = line.coerceIn(0, (lines - 1).coerceAtLeast(0))
        return boxes
            .filter { it.line == on }
            .minByOrNull { box ->
                if (x < box.left) box.left - x else if (x > box.right) x - box.right else 0f
            }
    }

    fun mark(line: Int, x: Float, reach: Float): FlowBox? =
        boxes
            .filter { it.cut && it.line == line && abs(it.middle - x) <= reach }
            .minByOrNull { abs(it.middle - x) }

    fun bands(selection: IntRange): List<FlowBand> {
        val bands = mutableListOf<FlowBand>()
        val picked = boxes.filter {
            it.tokens.first <= selection.last && it.tokens.last >= selection.first
        }
        for (line in picked.groupBy { it.line }.values) {
            val visual = boxes.filter { it.line == line.first().line }.sortedBy { it.left }
            var open: FlowBand? = null
            for (box in visual) {
                val before = open
                open =
                    when {
                        box !in line -> {
                            before?.let(bands::add)
                            null
                        }
                        before == null -> FlowBand(box.line, box.left, box.right)
                        else -> before.copy(right = box.right)
                    }
            }
            open?.let(bands::add)
        }
        return bands
    }

    companion object {
        fun lay(
            tokens: List<PageToken>,
            paragraph: IntRange,
            gone: BooleanArray,
            widths: FloatArray,
            metrics: FlowMetrics,
        ): WordFlow {
            val base =
                paragraph.firstNotNullOfOrNull { index ->
                    Script.direction(tokens[index].text).takeIf { it != Script.Direction.NEUTRAL }
                } ?: Script.Direction.LEFT_TO_RIGHT
            val lines = mutableListOf(mutableListOf<Piece>())
            var used = 0f
            var index = paragraph.first
            while (index <= paragraph.last) {
                val cut = gone[index]
                var last = index
                while (cut && last < paragraph.last && gone[last + 1]) last++
                val width = if (cut) metrics.mark else minOf(widths[index], metrics.width)
                val piece = Piece(index..last, width, cut)
                val line = lines.last()
                piece.gap = line.lastOrNull()?.let { tokens.gap(it, piece, metrics) } ?: 0f
                if (line.isEmpty() || used + piece.gap + width <= metrics.width) {
                    line += piece
                    used += piece.gap + width
                } else {
                    val next = mutableListOf(piece)
                    used = width
                    val word = line.last()
                    val gap = tokens.gap(word, piece, metrics)
                    val isRest = !cut && tokens[index].kind == PageToken.Kind.PAUSE
                    if (isRest && line.size > 1 && word.width + gap + width <= metrics.width) {
                        line.removeAt(line.lastIndex)
                        next.add(0, word)
                        word.gap = 0f
                        piece.gap = gap
                        used += word.width + gap
                    } else {
                        piece.gap = 0f
                    }
                    lines += next
                }
                index = last + 1
            }
            val boxes = mutableListOf<FlowBox>()
            lines.forEachIndexed { line, pieces ->
                boxes += place(tokens, pieces, line, base, metrics.width)
            }
            return WordFlow(boxes, lines.size, base == Script.Direction.RIGHT_TO_LEFT)
        }

        private fun List<PageToken>.gap(
            before: Piece,
            after: Piece,
            metrics: FlowMetrics,
        ): Float =
            when {
                before.cut || after.cut -> metrics.beside
                joins(this[before.tokens.last], this[after.tokens.first]) -> 0f
                else -> metrics.space
            }

        private fun joins(before: PageToken, after: PageToken): Boolean =
            before.kind == PageToken.Kind.WORD &&
                after.kind == PageToken.Kind.WORD &&
                Script.joins(before.text, after.text)

        private class Piece(
            val tokens: IntRange,
            val width: Float,
            val cut: Boolean,
            var gap: Float = 0f,
        )

        private fun place(
            tokens: List<PageToken>,
            pieces: List<Piece>,
            line: Int,
            base: Script.Direction,
            width: Float,
        ): List<FlowBox> {
            val levels = levels(pieces.map { Script.direction(tokens[it.tokens.first].text) }, base)
            val order = visual(levels)
            var x = 0f
            val lefts = FloatArray(pieces.size)
            order.forEachIndexed { position, index ->
                val before = order.getOrNull(position - 1)
                if (before != null) x += pieces[maxOf(before, index)].gap
                lefts[index] = x
                x += pieces[index].width
            }
            val from = if (base == Script.Direction.RIGHT_TO_LEFT) width - x else 0f
            return pieces.mapIndexed { index, piece ->
                FlowBox(piece.tokens, line, from + lefts[index], piece.width, piece.cut)
            }
        }

        private fun levels(
            directions: List<Script.Direction>,
            base: Script.Direction,
        ): IntArray {
            val resolved = directions.mapIndexed { index, direction ->
                if (direction != Script.Direction.NEUTRAL) return@mapIndexed direction
                val before =
                    directions.subList(0, index).lastOrNull { it != Script.Direction.NEUTRAL }
                val after =
                    directions.subList(index, directions.size).firstOrNull {
                        it != Script.Direction.NEUTRAL
                    }
                if ((before ?: base) == (after ?: base)) before ?: base else base
            }
            val right = if (base == Script.Direction.RIGHT_TO_LEFT) 2 else 0
            return IntArray(directions.size) {
                if (resolved[it] == Script.Direction.RIGHT_TO_LEFT) 1 else right
            }
        }

        /** The order to draw in, left to right: rule L2 of the Unicode bidirectional algorithm. */
        private fun visual(levels: IntArray): List<Int> {
            val order = levels.indices.toMutableList()
            for (level in (levels.maxOrNull() ?: 0) downTo 1) {
                var start = 0
                while (start < order.size) {
                    if (levels[order[start]] < level) {
                        start++
                        continue
                    }
                    var end = start
                    while (end < order.size && levels[order[end]] >= level) end++
                    order.subList(start, end).reverse()
                    start = end
                }
            }
            return order
        }
    }
}
