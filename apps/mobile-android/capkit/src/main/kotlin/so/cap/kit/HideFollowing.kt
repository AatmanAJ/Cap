package so.cap.kit

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import so.cap.kit.HideTracker.State

/**
 * Reads the recording's frames between two times, stopping early when [read]'s callback says so.
 */
fun interface HideFrames {
    /**
     * Starts with the frame nearest to [from], or to [to] when [backwards], and hands them over in
     * playing order or its reverse.
     */
    suspend fun read(
        from: Double,
        to: Double,
        backwards: Boolean,
        each: (LumaFrame) -> Boolean,
    )

    /** Says that frames from [from] on are likely to be read next. */
    fun prepare(from: Double) = Unit

    /** Says that nothing is likely to be read soon. */
    fun release() = Unit
}

object HideFollowing {
    private class Sample(
        val time: Double,
        val box: HideBox,
        val state: State,
        val limits: HideLimits = HideLimits.NONE,
        val faint: Boolean = false,
        /** Certainly not on screen, so there is nothing to cover. */
        val gone: Boolean = false,
    ) {
        val lost: Boolean
            get() = state == State.LOST && !gone

        val key: HideKey
            get() = HideKey(time, box, above = limits.above, below = limits.below)

        fun with(state: State = this.state, gone: Boolean = this.gone, box: HideBox = this.box) =
            Sample(time, box, state, if (gone) HideLimits.ALL else HideLimits.NONE, faint, gone)
    }

    private class Clearest(val frame: LumaFrame, val box: HideBox, val most: Double)

    /**
     * Follows the box through frames as they come, and where it can be seen in each of them. Once
     * it is lost it only counts as gone when the whole page is, or [anyway] when nothing looks like
     * it.
     */
    private class Walk(private val start: HideBox, private val anyway: Boolean) {
        private val found = mutableListOf<Sample>()
        private var tracker: HideTracker? = null
        private var edges: HideEdges? = null
        private var clear: LumaFrame? = null
        private var clearest: Clearest? = null
        private var place = start
        private var page: LumaFrame? = null
        private var moved = 0.0
        private var fading: HideFading? = null
        private var absence: HideAbsence? = null

        val isGone: Boolean
            get() = found.last().gone

        /** For how long it has been gone. */
        val goneFor: Double
            get() {
                val last = found.last().time
                val since = found.asReversed().takeWhile { it.gone }.lastOrNull() ?: return 0.0
                return abs(last - since.time)
            }

        fun add(frame: LumaFrame) {
            val following = tracker ?: HideTracker(frame, start).also { tracker = it }
            val seen = if (found.isEmpty()) State.FOLLOWING else following.add(frame)
            val box = following.box
            // Under the shade of a dialog it can still be read where it was.
            val shaded = seen == State.LOST && box == place && looked()?.isInPlace(frame) == true
            val state = if (shaded) State.CARRIED else seen
            (edges ?: HideEdges(frame, start).also { edges = it }).add(frame, box, state)
            if (state == State.FOLLOWING) {
                clear = frame
                clearest = clearest.or(frame, box)
                place = box
                page = frame
                moved = 0.0
                fading = null
                absence = null
                found += Sample(frame.time, box, state)
                return
            }
            if (shaded) {
                found += Sample(frame.time, box, state)
                return
            }
            val faint = fading ?: clear?.let { HideFading(it, place) }.also { fading = it }
            val cover = faint?.cover(frame, box, sure = state == State.CARRIED)
            val gone =
                (cover == null || faint.isGuess) && !isLeaving(frame) && isGone(frame, state, box)
            found += Sample(frame.time, cover ?: box, state, faint = cover != null, gone = gone)
            // It is still the same page for as long as it only scrolls.
            val rows = moved + (following.scrolled ?: 0.0)
            moved = rows
            if (gone || abs(rows) < 1 || looked()?.isMoved(frame, rows.roundToInt()) != true) return
            page = frame
            absence = null
            moved = 0.0
        }

        /** While the page is swept away, what is left of it at the side can still be read. */
        private fun isLeaving(frame: LumaFrame): Boolean {
            val since = clear?.time ?: return false
            if (found.last().gone || abs(frame.time - since) > SWEEP) return false
            return looked()?.isAtTheSide(frame) == true
        }

        private fun isGone(frame: LumaFrame, state: State, box: HideBox): Boolean {
            // Carried along by a scroll it may only be under a header.
            val missed = state == State.LOST || box == place
            return looked()?.isCertain(frame, anyway && missed) ?: false
        }

        private fun looked(): HideAbsence? {
            val seen = clearest ?: return null
            val page = page ?: return null
            val size = place.width / start.width
            return absence
                ?: HideAbsence(seen.frame, seen.box, place, page, size).also { absence = it }
        }

        /** What faded is no longer there to be compared with. */
        private fun Clearest?.or(frame: LumaFrame, box: HideBox): Clearest {
            val contrast = frame.contrast(box)
            if (this != null && contrast < most / 2) return this
            return Clearest(frame, box, max(contrast, this?.most ?: 0.0))
        }

        fun samples(): List<Sample> {
            val limits = edges?.limits() ?: return emptyList()
            return found
                .zip(limits) { sample, seen ->
                    if (sample.faint || sample.gone) sample
                    else Sample(sample.time, sample.box, sample.state, seen)
                }
                .withoutFlashes()
        }

        /**
         * It is only gone once it stays away for a while or for good, and from then on until it is
         * found again.
         */
        private fun List<Sample>.withoutFlashes(): List<Sample> {
            val result = toMutableList()
            var index = 0
            while (index < size) {
                if (!this[index].lost && !this[index].gone) {
                    index++
                    continue
                }
                val from = index
                while (index < size && (this[index].lost || this[index].gone)) index++
                val run = subList(from, index)
                val since =
                    run.indices.firstOrNull { at ->
                        val away = run.drop(at).takeWhile { it.gone }
                        val good = index == size && at + away.size == run.size
                        away.isNotEmpty() &&
                            (good || abs(away.last().time - away.first().time) >= FLASH)
                    }
                for (at in run.indices) result[from + at] =
                    run[at].with(gone = since != null && at >= since)
            }
            return result
        }
    }

    /**
     * Follows [area] through all of a recording that is [length] seconds long, or only as far as
     * was asked for by hand. [report] gets the stretch in which it has been found so far.
     */
    suspend fun follow(
        area: HiddenArea,
        length: Double,
        frames: HideFrames,
        report: (EditRange) -> Unit = {},
    ): HidePath {
        val placed = area.placedKeys
        val first = placed.first()
        val last = placed.last()
        val asked =
            EditRange(
                if (area.startChosen) min(area.start, first.time) else 0.0,
                max(if (area.endChosen) area.end else length, last.time),
            )
        var from = first.time
        var to = first.time
        suspend fun run(start: HideKey, end: Double): List<Sample> =
            samples(start, end, frames) { reached ->
                from = min(from, reached)
                to = max(to, reached)
                report(EditRange(from, to))
            }
        val found = mutableListOf<Sample>()
        for ((key, next) in placed.zipWithNext()) found += between(key, next, ::run)
        if (last.time < asked.end) found += run(last, asked.end)
        if (first.time > asked.start) found += run(first, asked.start)
        return path(found, asked, area)
    }

    private suspend fun samples(
        from: HideKey,
        to: Double,
        frames: HideFrames,
        report: (Double) -> Unit,
    ): List<Sample> {
        val back = to < from.time
        val walk = Walk(from.box, anyway = back)
        frames.read(min(from.time, to), max(from.time, to), back) { frame ->
            walk.add(frame)
            if (!walk.isGone) report(frame.time)
            true
        }
        val found = walk.samples()
        val result = settled(found, quiet = back).toMutableList()
        for (index in 1 until found.size) {
            if (!found[index - 1].gone || found[index].state != State.FOLLOWING) continue
            val since = index - found.subList(0, index).takeLastWhile { it.gone }.size
            val coming = coming(found[index], found[since].time, frames)
            for (at in since until index) coming[found[at].time]?.let { result[at] = it }
        }
        return result
    }

    /** What was already to be seen of something on the way from [to] to where it was [found]. */
    private suspend fun coming(
        found: Sample,
        to: Double,
        frames: HideFrames,
    ): Map<Double, Sample> {
        val walk = Walk(found.box, anyway = true)
        frames.read(min(found.time, to), max(found.time, to), to < found.time) {
            walk.add(it)
            walk.goneFor < FLASH
        }
        val seen = walk.samples().takeWhile { !it.gone }
        return settled(seen, quiet = true).associateBy { it.time }
    }

    /**
     * Two hand-placed keys are both right, so the way from the first must end at the second. When
     * it doesn't, something went wrong in between, and the way back from the second is walked too.
     * Where the two disagree, both places stay covered.
     */
    private suspend fun between(
        from: HideKey,
        to: HideKey,
        run: suspend (HideKey, Double) -> List<Sample>,
    ): List<Sample> {
        val there = run(from, to.time)
        val arrived = there.lastOrNull() ?: return emptyList()
        if (there.none { it.lost || it.gone } && near(arrived.box, to.box)) return there
        val back = run(to, from.time)
        if (back.isEmpty()) return there
        val other = back.sortedBy { it.time }
        var index = 0
        return there.map { sample ->
            while (
                index < other.lastIndex &&
                    abs(other[index + 1].time - sample.time) <= abs(other[index].time - sample.time)
            ) index++
            val opposite = other[index]
            when {
                sample.gone && opposite.gone -> sample
                sample.gone -> opposite.with()
                opposite.gone -> sample
                near(sample.box, opposite.box) ->
                    if (sample.lost && !opposite.lost) opposite else sample
                sample.lost && !opposite.lost -> Sample(sample.time, opposite.box, opposite.state)
                opposite.lost && !sample.lost -> sample
                else -> Sample(sample.time, sample.box.union(opposite.box), sample.state)
            }
        }
    }

    /**
     * While lost, the last place stays covered, and just before it is found again both are. A loss
     * that only led up to it being gone needn't be looked at, and with [quiet] neither does one
     * that went before it was there, or is over in a blink at the very start.
     */
    private fun settled(samples: List<Sample>, quiet: Boolean): List<Sample> {
        val result = samples.toMutableList()
        var index = 0
        while (index < samples.size) {
            if (!samples[index].lost) {
                index++
                continue
            }
            val start = index
            while (index < samples.size && samples[index].lost) index++
            val again = samples.getOrNull(index)
            if (again == null) {
                if (quiet && abs(samples.last().time - samples[start].time) < BLINK)
                    for (i in start until index) result[i] = samples[i].with(State.CARRIED)
                break
            }
            if (again.gone) {
                if (quiet || abs(again.time - samples[start].time) < BLINK)
                    for (i in start until index) result[i] = samples[i].with(State.CARRIED)
                continue
            }
            val held = (samples.getOrNull(start - 1) ?: samples[start]).box
            val gone = abs(again.time - samples[start].time)
            if (gone < BLINK && near(held, again.box)) {
                for (i in start until index) result[i] =
                    Sample(samples[i].time, held.union(samples[i].box), State.CARRIED)
                continue
            }
            for (i in start until index) {
                if (gone < BLINK || abs(again.time - samples[i].time) <= LEAD) {
                    result[i] =
                        Sample(
                            samples[i].time,
                            held.union(again.box).union(samples[i].box),
                            if (gone < BLINK) State.CARRIED else samples[i].state,
                        )
                }
            }
        }
        return result
    }

    private fun path(samples: List<Sample>, asked: EditRange, area: HiddenArea): HidePath {
        val all = samples.sortedBy { it.time }.distinctBy { it.time }
        // How far to cover is the person's to say, also where there is nothing to be seen.
        val first = if (area.startChosen) 0 else all.indexOfFirst { !it.gone }
        val last = if (area.endChosen) all.lastIndex else all.indexOfLast { !it.gone }
        val inner = all.indexOfFirst { !it.gone }..all.indexOfLast { !it.gone }
        val ordered =
            all.subList(first, last + 1).mapIndexed { index, sample ->
                if (sample.gone && first + index !in inner) sample.with(State.CARRIED, gone = false)
                else sample
            }
        val keys = mutableListOf<HideKey>()
        ordered.forEachIndexed { index, sample ->
            val before = ordered.getOrNull(index - 1)
            if (before != null && (sample.time - before.time > HOLD || sample.gone != before.gone))
                keys += before.key.copy(time = sample.time - HOLD_EDGE)
            keys += sample.key
        }
        return HidePath(
            simplified(keys, area.placedKeys.map { it.time }),
            lost =
                ordered
                    .stretches { it.lost }
                    .fold(mutableListOf<EditRange>()) { all, next ->
                        val last = all.lastOrNull()
                        if (last != null && next.start - last.end < MERGE)
                            all[all.lastIndex] = EditRange(last.start, next.end)
                        else all += next
                        all
                    }
                    .map { HideLoss(it.start, it.end) },
            away = ordered.stretches { it.gone },
            asked = asked,
            shown =
                EditRange(
                    if (first == 0) asked.start else all[first].time,
                    if (last == all.lastIndex) asked.end else all[last + 1].time - HOLD_EDGE,
                ),
        )
    }

    private fun List<Sample>.stretches(which: (Sample) -> Boolean): List<EditRange> = buildList {
        var since: Double? = null
        for (sample in this@stretches) {
            val from = since
            if (which(sample)) {
                if (from == null) since = sample.time
            } else if (from != null) {
                add(EditRange(from, sample.time))
                since = null
            }
        }
        since?.let { add(EditRange(it, this@stretches.last().time)) }
    }

    private fun simplified(keys: List<HideKey>, corners: List<Double>): List<HideKey> {
        if (keys.size < 3) return keys
        val keep = BooleanArray(keys.size)
        keep[0] = true
        keep[keys.lastIndex] = true
        for (corner in corners) {
            keys.indexOfFirst { it.time >= corner }.takeIf { it >= 0 }?.let { keep[it] = true }
        }
        val pending = ArrayDeque<IntRange>()
        var from = 0
        for (index in 1..keys.lastIndex) {
            if (keep[index]) {
                pending += from..index
                from = index
            }
        }
        while (pending.isNotEmpty()) {
            val range = pending.removeLast()
            val start = keys[range.first]
            val end = keys[range.last]
            var worst = 0.0
            var at = -1
            for (index in range.first + 1 until range.last) {
                val key = keys[index]
                val off = start.towards(end, key.time).distance(key)
                if (off > worst) {
                    worst = off
                    at = index
                }
            }
            if (at < 0 || worst <= TOLERANCE) continue
            keep[at] = true
            pending += range.first..at
            pending += at..range.last
        }
        return keys.filterIndexed { index, _ -> keep[index] }
    }

    private fun LumaFrame.contrast(box: HideBox): Double {
        var count = 0
        var sum = 0.0
        var squares = 0.0
        val left = (box.x * width).toInt().coerceIn(0, width - 1)
        val right = (box.right * width).toInt().coerceIn(left + 1, width)
        val top = (box.y * height).toInt().coerceIn(0, height - 1)
        val bottom = (box.bottom * height).toInt().coerceIn(top + 1, height)
        for (y in top until bottom step 2) for (x in left until right step 2) {
            val value = luma[y * width + x].toInt() and 0xFF
            count++
            sum += value
            squares += value.toDouble() * value
        }
        return sqrt(max(0.0, squares / count - (sum / count) * (sum / count)))
    }

    private fun HideKey.distance(other: HideKey): Double =
        maxOf(
            abs(box.x - other.box.x),
            abs(box.right - other.box.right),
            TALL *
                maxOf(
                    abs(box.y - other.box.y),
                    abs(box.bottom - other.box.bottom),
                    abs(above - other.above),
                    abs(below - other.below),
                ),
        )

    private fun near(a: HideBox, b: HideBox): Boolean =
        maxOf(
            abs(a.x - b.x),
            abs(a.y - b.y),
            abs(a.right - b.right),
            abs(a.bottom - b.bottom),
        ) <= NEAR

    private const val FLASH = 0.3
    private const val SWEEP = 1.5
    private const val BLINK = 0.5
    private const val LEAD = 0.25
    private const val MERGE = 0.5
    private const val NEAR = 0.008
    private const val HOLD = 0.1
    private const val HOLD_EDGE = 0.001
    private const val TOLERANCE = 0.001
    private const val TALL = 2.0
}
