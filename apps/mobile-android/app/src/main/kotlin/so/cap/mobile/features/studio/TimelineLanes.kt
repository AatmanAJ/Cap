package so.cap.mobile.features.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import so.cap.kit.BlockDrag
import so.cap.kit.CaptionTrack
import so.cap.kit.EditRange
import so.cap.kit.HiddenArea
import so.cap.kit.HideStyle
import so.cap.kit.Studio
import so.cap.kit.ZoomSegment
import so.cap.kit.played
import so.cap.kit.playedInPart
import so.cap.kit.trimmingHidden
import so.cap.mobile.R

/** Something placed on the finished video's time axis, below the film. */
@Immutable
class TimelineBlock(
    val start: Double,
    val end: Double,
    val label: String?,
    val description: String,
    val look: Look = Look.SOLID,
    /** What a finger can take hold of, in a lane that can be edited. */
    val parts: Set<BlockDrag.Part> = BlockDrag.Part.entries.toSet(),
    /** Stretches of it that need another look. */
    val doubts: List<EditRange> = emptyList(),
    /** Read while drawing. The part that is ready while work on it goes on, or null at rest. */
    val ready: () -> List<EditRange>? = { null },
    /** For when [label] doesn't fit. */
    val short: String? = null,
) {
    enum class Look {
        SOLID,
        OUTLINE,
        QUIET,
    }
}

/** What a finger may do to the blocks of a lane. */
interface LaneEditing {
    val minimum: Double

    fun earliest(index: Int): Double

    fun latest(index: Int): Double

    /** Called for every move of the finger, with times in the finished video. */
    fun drag(index: Int, start: Double, end: Double)

    /** Called once when the finger lifts, to make the drag one step to undo. */
    fun finish()
}

/** One row under the film. A lane without blocks is only shown when it is [wanted]. */
@Immutable
class TimelineLane(
    val name: String,
    val height: Dp,
    val blocks: List<TimelineBlock>,
    val editing: LaneEditing? = null,
    /** Whether it still says something as a thin line. */
    val slims: Boolean = true,
    /** Whether it is what the person is working on, and gets room before the others. */
    val wanted: Boolean = false,
    val selection: (Int) -> TimelineSelection,
) {
    val ranges: List<EditRange> = blocks.map { EditRange(it.start, it.end) }
}

/**
 * The lanes this project has something to show in, most useful first. A camera that is there from
 * start to finish has nothing to say, so it only gets a lane when it comes or goes.
 */
@Composable
internal fun timelineLanes(
    model: StudioEditorModel,
    captions: CaptionTrack?,
): List<TimelineLane> {
    val project = model.project
    val timeline = model.timeline
    val zoomName = stringResource(R.string.timeline_zooms)
    val zoomLabel = stringResource(R.string.timeline_zoom_label)
    val suggestedLabel = stringResource(R.string.timeline_suggested_zoom_label)
    val zoomWords = stringResource(R.string.timeline_zoom_words)
    val zooms =
        remember(model, project.zoomSegments, zoomName, zoomLabel, suggestedLabel, zoomWords) {
            TimelineLane(
                zoomName,
                26.dp,
                project.zoomSegments.map { zoom ->
                    val amount = times(zoom.amount)
                    TimelineBlock(
                        zoom.start,
                        zoom.end,
                        String.format(zoomWords, amount),
                        String.format(if (zoom.suggested) suggestedLabel else zoomLabel, amount),
                        if (zoom.suggested) TimelineBlock.Look.OUTLINE
                        else TimelineBlock.Look.SOLID,
                        short = amount,
                    )
                },
                ZoomEditing(model),
                selection = TimelineSelection::Zoom,
            )
        }
    val captionsName = stringResource(R.string.studio_tool_captions)
    val captionLane =
        remember(captions, project.captions.enabled, captionsName) {
            captions
                ?.takeIf { project.captions.enabled }
                ?.let { track ->
                    TimelineLane(
                        captionsName,
                        20.dp,
                        track.pages.map { page ->
                            val text =
                                page.lines.joinToString(" ") { line ->
                                    line.joinToString(" ") { it.text }
                                }
                            TimelineBlock(
                                page.start,
                                page.end,
                                text,
                                text,
                                TimelineBlock.Look.QUIET,
                            )
                        },
                        selection = TimelineSelection::Caption,
                    )
                }
        }
    val cameraName = stringResource(R.string.studio_tool_camera)
    val cameraLane =
        remember(timeline.clips, project.recording, project.showsCamera, cameraName) {
            if (!project.showsCamera) null
            else
                TimelineLane(
                    cameraName,
                    20.dp,
                    timeline
                        .playedInPart(
                            project.recording.cameraOffset,
                            project.recording.cameraDuration?.let {
                                project.recording.cameraOffset + it
                            } ?: Double.MAX_VALUE,
                        )
                        .map {
                            TimelineBlock(
                                it.start,
                                it.end,
                                cameraName,
                                cameraName,
                                TimelineBlock.Look.QUIET,
                            )
                        },
                    slims = false,
                    selection = { TimelineSelection.Camera },
                )
        }
    val hiddenLane = hiddenLane(model)
    return remember(zooms, hiddenLane, captionLane, cameraLane) {
        listOfNotNull(zooms, hiddenLane, captionLane, cameraLane).filter {
            it.blocks.isNotEmpty() || it.wanted
        }
    }
}

@Composable
private fun hiddenLane(model: StudioEditorModel): TimelineLane {
    val project = model.project
    val timeline = model.timeline
    val name = stringResource(R.string.timeline_hidden)
    val label = stringResource(R.string.timeline_hidden_label)
    val styles = HideStyle.entries.associateWith { hideStyleLabel(it) }
    val open = model.tool == StudioEditorModel.Tool.HIDE
    val progress = model.hideHints.following
    return remember(model, project.hidden, timeline.clips, open, progress, name, label) {
        val pieces =
            project.hidden.flatMapIndexed { index, area ->
                // Where it will be found isn't known yet, so all of where it may be is waiting.
                val covered =
                    if (progress?.area != area.id) area.covered
                    else
                        listOf(
                            EditRange(
                                if (area.startChosen) area.start else 0.0,
                                if (area.endChosen) area.end else project.recording.duration,
                            )
                        )
                val all = covered.flatMap { timeline.played(it.start, it.end) }
                all.mapIndexed { at, range ->
                    HiddenPiece(index, area, range, at == 0, at == all.lastIndex)
                }
            }
        val blocks = pieces.map { piece ->
            val style = styles.getValue(piece.area.style)
            val followed = progress?.takeIf { it.area == piece.area.id }
            TimelineBlock(
                piece.range.start,
                piece.range.end,
                style,
                String.format(label, style),
                parts =
                    buildSet {
                        if (piece.first && followed == null) add(BlockDrag.Part.START)
                        if (piece.last && followed == null) add(BlockDrag.Part.END)
                    },
                doubts =
                    piece.area.lost
                        .filterNot { it.checked }
                        .flatMap { timeline.played(it.start, it.end) }
                        .filter { it.start < piece.range.end && it.end > piece.range.start },
                ready = {
                    followed?.range?.let { timeline.played(it.start, it.end) }
                },
            )
        }
        TimelineLane(name, 22.dp, blocks, HiddenEditing(model, pieces), wanted = open) {
            TimelineSelection.Hidden(pieces[it].index)
        }
    }
}

private class HiddenPiece(
    val index: Int,
    val area: HiddenArea,
    val range: EditRange,
    val first: Boolean,
    val last: Boolean,
)

internal fun times(amount: Double): String =
    if (amount % 1.0 < 0.05) String.format(Locale.ROOT, "%.0f×", amount)
    else String.format(Locale.ROOT, "%.1f×", amount)

private class ZoomEditing(private val model: StudioEditorModel) : LaneEditing {
    override val minimum = Studio.MIN_ZOOM

    private val zooms: List<ZoomSegment>
        get() = model.project.zoomSegments

    override fun earliest(index: Int): Double = zooms.getOrNull(index - 1)?.end ?: 0.0

    override fun latest(index: Int): Double =
        zooms.getOrNull(index + 1)?.start ?: model.timeline.outputDuration

    override fun drag(index: Int, start: Double, end: Double) = model.dragZoom(index, start, end)

    override fun finish() = model.finishAdjusting()
}

/** Only the two ends move: what is covered in between belongs to the recording. */
private class HiddenEditing(
    private val model: StudioEditorModel,
    private val pieces: List<HiddenPiece>,
) : LaneEditing {
    override val minimum = Studio.MIN_ZOOM

    override fun earliest(index: Int): Double = 0.0

    override fun latest(index: Int): Double = model.timeline.outputDuration

    override fun drag(index: Int, start: Double, end: Double) {
        val piece = pieces[index]
        val area = piece.area
        val timeline = model.timeline
        val from = if (start == piece.range.start) area.start else timeline.sourceTime(start)
        val to = if (end == piece.range.end) area.end else timeline.sourceTime(end)
        if (from < to) model.adjust(model.project.trimmingHidden(area.id, from, to))
    }

    override fun finish() = model.finishAdjusting()
}
