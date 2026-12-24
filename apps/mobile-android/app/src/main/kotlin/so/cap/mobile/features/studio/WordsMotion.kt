package so.cap.mobile.features.studio

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import kotlin.math.abs
import so.cap.kit.FlowBand
import so.cap.kit.FlowBox
import so.cap.kit.FoldedBox
import so.cap.kit.PageToken
import so.cap.kit.WordFlow
import so.cap.kit.WordFold

/** Where every word of a paragraph is, at rest and while it closes over a cut or opens again. */
@Stable
internal class ParagraphMotion(view: WordsView, flow: WordFlow) {
    private class Fold(val from: WordFlow, val steps: WordFold, val hand: Offset?)

    private var time by mutableFloatStateOf(1f)
    private var fold: Fold? by mutableStateOf(null)

    /** Where the hand was last drawn, which is where it sets out from. */
    var hand: Offset? = null

    var view by mutableStateOf(view)
        private set

    var flow by mutableStateOf(flow)
        private set

    val isMoving: Boolean
        get() = fold != null

    val lines: Float
        get() = fold?.steps?.lines(time) ?: flow.lines.toFloat()

    /** The marking goes with the words that are being cut. */
    fun marking(picked: List<FlowBand>): List<FlowBand> = fold?.steps?.cutting(time) ?: picked

    fun boxes(): List<FoldedBox> = fold?.steps?.at(time) ?: flow.boxes.map { FoldedBox(it, 1f) }

    /**
     * Where the hand is on [token]. It keeps its moment while the words close or open around it,
     * and slides if that moment has another place on the page.
     */
    fun hand(token: Int, through: Float): Offset? {
        val to = flow.box(token)?.let { place(it, through) } ?: return null
        val fold = fold ?: return to
        val from = fold.hand ?: fold.from.box(token)?.let { place(it, through) } ?: return to
        return lerp(from, to, fold.steps.slide(time))
    }

    /** From halfway the space before a word to halfway the one after, so it rests on no letter. */
    private fun place(box: FlowBox, through: Float): Offset {
        val metrics = view.style.metrics
        val around = metrics.space / 2
        val along =
            if (box.cut) box.width + metrics.beside / 2
            else (box.width + around * 2) * (through * THROUGH).coerceAtMost(1f) - around
        val x = if (flow.rightToLeft) box.right - along else box.left + along
        return Offset(x, box.line.toFloat())
    }

    /** Sets out with the frame the words change in, so nothing on the screen is ahead of them. */
    fun begin(view: WordsView, flow: WordFlow) {
        if (fold != null) return
        if (this.flow !== flow) {
            time = 0f
            fold = Fold(this.flow, WordFold(this.flow, flow), hand)
            this.flow = flow
        }
        this.view = view
    }

    suspend fun move(view: WordsView, flow: WordFlow) {
        if (fold != null && this.flow !== flow) {
            run(HURRY_MILLIS)
            begin(view, flow)
        }
        this.view = view
        if (fold != null) run(WordFold.MILLIS)
    }

    private suspend fun run(millis: Int) {
        animate(time, 1f, animationSpec = tween(millis, easing = LinearEasing)) { value, _ ->
            time = value
        }
        fold = null
    }
}

/**
 * A new page taking the place of the one before it. What is on both slides to where it goes, what
 * is new fades in and what it replaces fades out.
 */
@Stable
internal class Arrival(private val was: List<Spot>, val from: WordsView?) {
    data class Key(
        val kind: PageToken.Kind,
        val start: Double,
        val text: String,
        val isCut: Boolean,
    )

    class Spot(val key: Key, val place: FoldedBox, val at: Offset)

    private class Steps(val moved: Map<Key, Offset>, val left: List<Spot>)

    private var steps: Steps? = null

    val ink by lazy { WordsInk(checkNotNull(from).style) }

    var time by mutableFloatStateOf(0f)

    /** Compares both pages once the new one is laid out, which it is when it is first drawn. */
    fun compare(now: () -> List<Spot>) {
        if (steps != null) return
        val old = was.associateBy { it.key }
        val moved = buildMap {
            for (spot in now()) {
                val by = (old[spot.key] ?: continue).at - spot.at
                if (abs(by.x) < 1f || abs(by.y) < 1f) put(spot.key, by)
            }
        }
        steps = Steps(moved, was.filter { it.key !in moved })
    }

    fun shift(key: Key): Offset {
        val by = steps?.moved?.get(key) ?: return Offset.Zero
        return by * (1 - eased(time))
    }

    fun alpha(key: Key): Float =
        if (steps?.moved?.containsKey(key) != false) 1f
        else ((time - IN_FROM) / (IN_TO - IN_FROM)).coerceIn(0f, 1f)

    val leaving: List<Spot>
        get() = steps?.left.orEmpty()

    val leavingAlpha: Float
        get() = (1 - time / OUT_TO).coerceIn(0f, 1f)

    private fun eased(time: Float) = time * time * (3 - 2 * time)

    companion object {
        const val MILLIS = 240
        private const val IN_FROM = 0.12f
        private const val IN_TO = 0.75f
        private const val OUT_TO = 0.6f
    }
}

private const val HURRY_MILLIS = 90

/** The hand is past a word a little before the sound is, so it seldom rests on the full stop. */
private const val THROUGH = 1.08f
