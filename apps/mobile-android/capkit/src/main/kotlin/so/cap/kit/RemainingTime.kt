package so.cap.kit

import kotlin.math.max
import kotlin.math.min

/**
 * How long a piece of work still takes. The answer counts down with the clock, and only moves
 * otherwise when the work has clearly become faster or slower. Work is slow to get going and phones
 * stall for a moment, so more time is added little by little and time is taken off at once.
 */
class RemainingTime {
    private class Moment(val elapsed: Double, val fraction: Double)

    private var first: Moment? = null
    private val recent = ArrayDeque<Moment>()
    private var end: Double? = null

    /** Seconds left at [elapsed] seconds with [fraction] done, or null while it is too early. */
    fun at(elapsed: Double, fraction: Double): Double? {
        if (fraction <= 0) return null
        val now = Moment(elapsed, fraction)
        val began = first ?: now.also { first = it }
        val before = recent.lastOrNull()?.elapsed ?: elapsed
        recent += now
        // Looks back further the longer the work runs, so a short stall late on hardly counts.
        val window = max(SHORTEST, (elapsed - began.elapsed) * SHARE)
        while (recent.first().elapsed < elapsed - window) recent.removeFirst()
        if (elapsed - began.elapsed < SETTLED || fraction - began.fraction < LEARNT) return null
        val from = recent.first()
        val done = fraction - from.fraction
        if (done > 0) {
            val expected = elapsed + (1 - fraction) * (elapsed - from.elapsed) / done
            val shown = end
            val away = max(SLACK, (expected - elapsed) * DRIFT)
            end =
                when {
                    shown == null || shown <= elapsed || shown - expected > away -> expected
                    expected - shown > away ->
                        shown + (expected - shown) * min(1.0, (elapsed - before) * CAUTION)
                    else -> shown
                }
        }
        return end?.let { max(0.0, it - elapsed) }
    }

    private companion object {
        const val SHORTEST = 4.0
        const val SHARE = 0.4
        const val SETTLED = 1.5
        const val LEARNT = 0.01
        const val SLACK = 3.0
        const val DRIFT = 0.2

        /** How much of the time to add is added each second. */
        const val CAUTION = 0.1
    }
}
