package so.cap.mobile.features.studio

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import so.cap.kit.CapFormat
import so.cap.kit.HiddenArea
import so.cap.kit.HideStyle
import so.cap.kit.Rgb
import so.cap.kit.played
import so.cap.mobile.R
import so.cap.mobile.designsystem.CapButton
import so.cap.mobile.designsystem.CapButtonSize
import so.cap.mobile.designsystem.CapButtonStyle
import so.cap.mobile.designsystem.CapIconButton
import so.cap.mobile.designsystem.CapIcons
import so.cap.mobile.designsystem.CapMenu
import so.cap.mobile.designsystem.CapMenuItem
import so.cap.mobile.designsystem.CapMotion
import so.cap.mobile.designsystem.CapSegmented
import so.cap.mobile.designsystem.CapTheme
import so.cap.mobile.designsystem.CapType
import so.cap.mobile.designsystem.monospacedDigit

@Composable
internal fun hideStyleLabel(style: HideStyle): String =
    stringResource(
        when (style) {
            HideStyle.BLUR -> R.string.hide_blur
            HideStyle.PIXELATE -> R.string.hide_pixelate
            HideStyle.SOLID -> R.string.hide_solid
        }
    )

private sealed interface HideRowState {
    data class Hint(val first: Boolean) : HideRowState

    data class Tools(val area: HiddenArea) : HideRowState

    data class Lost(val doubt: HideDoubt, val area: HiddenArea?) : HideRowState
}

/**
 * One row under the video: what to do first, then what can be done to the picked area, or the one
 * place where its cover may have come off.
 */
@Composable
internal fun HideRow(editor: StudioEditorModel, hide: HideModel, modifier: Modifier = Modifier) {
    val area = hide.current
    val doubt = hide.doubt.takeUnless { editor.isPlaying && it is HideDoubt.Here }
    val here = (doubt as? HideDoubt.Here)?.area
    LaunchedEffect(here) { if (here != null) hide.looked(here) }
    Row(
        modifier.padding(end = 8.dp).testTag("studio-hide-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(editor::closePanel)
        AnimatedContent(
            when {
                doubt != null -> HideRowState.Lost(doubt, area)
                area != null -> HideRowState.Tools(area)
                else -> HideRowState.Hint(hide.areas.none { hide.shown(it) != null })
            },
            Modifier.weight(1f).fillMaxHeight(),
            // What leaves is gone before the next comes, so no words are read through others.
            transitionSpec = {
                fadeIn(tween(COMES, LEAVES)) togetherWith fadeOut(tween(LEAVES)) using null
            },
            contentAlignment = Alignment.CenterStart,
            contentKey = {
                when (it) {
                    is HideRowState.Hint -> 0
                    is HideRowState.Tools -> 1
                    is HideRowState.Lost -> if (it.doubt is HideDoubt.Here) 2 else 3
                }
            },
            label = "hide row",
        ) { state ->
            when (state) {
                is HideRowState.Hint -> HideHint(state.first)
                is HideRowState.Tools -> HideTools(editor, hide, state.area)
                is HideRowState.Lost -> HideLost(editor, hide, state.doubt, state.area)
            }
        }
    }
}

/** The buttons after what can be said or picked. Without room for their names they are icons. */
private class HideButtons(room: Dp, count: Int, scale: Float, least: Dp = SAID_AT_LEAST * scale) {
    private val named = ActionWidth * scale.coerceIn(1f, 1.4f)
    val width: Dp? = named.takeIf { room - it * count >= least }
    val rest = room - (width ?: ICON) * count
}

@Composable
private fun HideTools(editor: StudioEditorModel, hide: HideModel, area: HiddenArea) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val buttons = HideButtons(maxWidth, 3, LocalDensity.current.fontScale)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
            ) {
                HideCaption(editor, area)
                StylePicker(
                    area.style,
                    { hide.restyle(area.id, it) },
                    buttons.rest,
                    Modifier.weight(1f, fill = false).heightIn(max = 48.dp),
                )
            }
            if (area.style == HideStyle.SOLID)
                ColourButton(
                    area,
                    { hide.colourAround(area.boxAt(hide.time)) ?: area.color },
                    buttons.width,
                ) {
                    hide.recolour(area.id, it)
                }
            WhenButton(hide, area, buttons.width)
            DeleteButton(hide, area, buttons.width)
        }
    }
}

/** Says from when to when it is hidden, as soon as that is known. */
@Composable
private fun HideCaption(editor: StudioEditorModel, area: HiddenArea) {
    val played = editor.timeline.played(area.start, area.end)
    val start = played.firstOrNull()?.start ?: 0.0
    val end = played.lastOrNull()?.end ?: 0.0
    val from = CapFormat.timestamp(start)
    val to = CapFormat.timestamp(end)
    // What only shows after a moment is hidden from the start as far as anybody can tell.
    val starts = start < if (area.startChosen) SOON else 1.0
    val stops = end > editor.timeline.outputDuration - SOON
    val said =
        when {
            editor.hideHints.following?.area == area.id || played.isEmpty() -> null
            starts && stops ->
                listOf(stringResource(R.string.hide_all), stringResource(R.string.hide_all_short))
            starts ->
                listOf(
                    stringResource(R.string.hide_until, to),
                    stringResource(R.string.hide_until_short, to),
                )
            stops ->
                listOf(
                    stringResource(R.string.hide_from, from),
                    stringResource(R.string.hide_from_short, from),
                )
            else ->
                listOf(
                    stringResource(R.string.hide_range, from, to),
                    stringResource(R.string.hide_range_short, from, to),
                    stringResource(R.string.hide_range_shortest, from, to),
                )
        }
    val style = CapType.caption.monospacedDigit()
    val measurer = rememberTextMeasurer()
    AnimatedContent(
        said,
        Modifier.fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("hide-caption"),
        transitionSpec = {
            fadeIn(CapMotion.fade()) togetherWith fadeOut(CapMotion.fade()) using null
        },
        label = "hidden from",
    ) { words ->
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wordings = words ?: listOf(" ")
            Text(
                wordings.firstOrNull {
                    measurer.measure(it, style, maxLines = 1).size.width <= constraints.maxWidth
                } ?: wordings.last(),
                style = style,
                color = CapTheme.colors.onCanvasSecondary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** The one thing worth saying before anything else: a place where the cover may have come off. */
@Composable
private fun HideLost(
    editor: StudioEditorModel,
    hide: HideModel,
    doubt: HideDoubt,
    area: HiddenArea?,
) {
    val title =
        when (doubt) {
            is HideDoubt.At -> stringResource(R.string.hide_lost, CapFormat.timestamp(doubt.time))
            is HideDoubt.Here -> stringResource(R.string.hide_lost_here)
            is HideDoubt.Everywhere -> stringResource(R.string.hide_not_followed)
        }
    val action =
        when (doubt) {
            is HideDoubt.At -> stringResource(R.string.hide_check)
            is HideDoubt.Here ->
                stringResource(
                    if (doubt.before) R.string.hide_start_later else R.string.hide_until_here
                )
            is HideDoubt.Everywhere -> null
        }
    val measurer = rememberTextMeasurer()
    val style = CapType.control.monospacedDigit()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val scale = density.fontScale
        val (least, taken) =
            with(density) {
                val button = action?.let { measurer.measure(it, CapType.control).size.width.toDp() }
                measurer.measure(title, style).size.width.toDp() to
                    8.dp + (button?.plus(BUTTON_SIDES) ?: 0.dp)
            }
        val both = HideButtons(maxWidth - taken, 2, scale, least)
        val timed = doubt !is HideDoubt.Here && both.width != null
        val buttons = if (timed) both else HideButtons(maxWidth - taken, 1, scale, least)
        Row(verticalAlignment = Alignment.CenterVertically) {
            HideSaid(
                listOf(title),
                Modifier.weight(1f)
                    .padding(end = 8.dp)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                    .testTag("hide-status"),
                when (doubt) {
                    is HideDoubt.At -> null
                    is HideDoubt.Here -> stringResource(R.string.hide_lost_here_move)
                    is HideDoubt.Everywhere -> stringResource(R.string.hide_not_followed_check)
                },
            ) {
                if (doubt is HideDoubt.At && area != null) HideCaption(editor, area)
            }
            if (action != null)
                CapButton(
                    action,
                    {
                        when (doubt) {
                            is HideDoubt.At -> editor.check(doubt)
                            is HideDoubt.Here -> hide.leaveOutLoss(doubt.area)
                            is HideDoubt.Everywhere -> Unit
                        }
                    },
                    Modifier.testTag(if (doubt is HideDoubt.At) "hide-check" else "hide-leave-out"),
                    if (doubt is HideDoubt.At) CapButtonStyle.Primary else CapButtonStyle.Quiet,
                    CapButtonSize.Medium,
                )
            if (area == null) return@Row
            if (timed) WhenButton(hide, area, buttons.width)
            DeleteButton(hide, area, buttons.width)
        }
    }
}

/**
 * The first of [titles] that fits on one line, above [more]. Both get smaller before anything they
 * say is cut off.
 */
@Composable
private fun HideSaid(
    titles: List<String>,
    modifier: Modifier = Modifier,
    more: String? = null,
    below: @Composable () -> Unit = {},
) {
    val large = CapType.control.monospacedDigit()
    val small = CapType.secondary.copy(fontWeight = large.fontWeight).monospacedDigit()
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
        val room = Constraints(maxWidth = constraints.maxWidth)
        fun height(text: String, style: TextStyle) =
            measurer.measure(text, style, constraints = room).size.height
        val (title, style) =
            (titles.map { it to large } + (titles.last() to small)).firstOrNull { (text, style) ->
                measurer.measure(text, style, maxLines = 1).size.width <= room.maxWidth
            } ?: (titles.last() to small)
        val left = constraints.maxHeight - height(title, style)
        Column {
            Text(title, style = style, color = CapTheme.colors.onCanvas)
            if (more != null)
                Text(
                    more,
                    style =
                        if (style == large && height(more, CapType.secondary) <= left)
                            CapType.secondary
                        else CapType.caption,
                    color = CapTheme.colors.onCanvasSecondary,
                )
            below()
        }
    }
}

/** The styles side by side, or behind the picked one where their names don't fit in a row. */
@Composable
private fun StylePicker(
    style: HideStyle,
    onPick: (HideStyle) -> Unit,
    room: Dp,
    modifier: Modifier = Modifier,
) {
    val labels = HideStyle.entries.map { hideStyleLabel(it) }
    val measurer = rememberTextMeasurer()
    val text = CapType.secondary.copy(fontWeight = CapType.control.fontWeight)
    Box(modifier) {
        val density = LocalDensity.current
        val fits =
            remember(labels, text, density, room) {
                val widest = labels.maxOf { measurer.measure(it, text).size.width }
                with(density) { widest.toDp() + 24.dp } * labels.size <= room
            }
        if (fits) {
            CapSegmented(
                HideStyle.entries,
                style,
                onPick,
                Modifier.testTag("hide-style"),
                role = Role.RadioButton,
            ) {
                labels[it.ordinal]
            }
            return@Box
        }
        var open by remember { mutableStateOf(false) }
        Row(
            Modifier.clip(RoundedCornerShape(14.dp))
                .background(CapTheme.colors.panel)
                .clickable(role = Role.DropdownList) { open = true }
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp)
                .testTag("hide-style"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(labels[style.ordinal], style = text, color = CapTheme.colors.onCanvas)
            Icon(
                painterResource(CapIcons.ChevronDown),
                null,
                Modifier.size(20.dp),
                CapTheme.colors.onCanvasSecondary,
            )
        }
        CapMenu(open, { open = false }) {
            for (choice in HideStyle.entries) CapMenuItem(
                labels[choice.ordinal],
                {
                    open = false
                    onPick(choice)
                },
                selected = choice == style,
            )
        }
    }
}

@Composable
private fun HideHint(first: Boolean) =
    HideSaid(
        listOf(
            stringResource(if (first) R.string.hide_hint else R.string.hide_hint_more),
            stringResource(if (first) R.string.hide_hint_short else R.string.hide_hint_more_short),
        ),
        Modifier.fillMaxWidth(),
        stringResource(R.string.hide_for_good),
    )

/** An action with its name under it, or without where there is no [width] for one. */
@Composable
private fun HideAction(
    label: String,
    @DrawableRes icon: Int,
    tag: String,
    width: Dp?,
    onClick: () -> Unit,
) {
    if (width == null) CapIconButton(icon, label, onClick, Modifier.testTag(tag))
    else ActionButton(StudioAction(label, icon, tag, onClick = onClick), width = width)
}

@Composable
private fun DeleteButton(hide: HideModel, area: HiddenArea, width: Dp?) =
    HideAction(stringResource(R.string.studio_delete), CapIcons.Delete, "hide-remove", width) {
        hide.remove(area.id)
    }

/** Over the middle of the button it belongs to, as far as the screen allows. */
private fun menuOver(button: Dp?) = DpOffset(((button ?: ICON) - MENU) / 2, 4.dp)

@Composable
private fun ColourButton(
    area: HiddenArea,
    around: () -> Rgb,
    width: Dp?,
    onPick: (Rgb?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.hide_colour)
    Box {
        Column(
            Modifier.width(width ?: ICON)
                .then(if (width == null) Modifier.height(ICON) else Modifier.fillMaxHeight())
                .testTag("hide-colour")
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) { open = true }
                .semantics { contentDescription = label },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
        ) {
            Swatch(area.color, 22.dp)
            if (width != null)
                Text(label, style = CapType.caption, color = Color.White, maxLines = 1)
        }
        CapMenu(open, { open = false }, offset = menuOver(width)) {
            val match = remember { around() }
            fun pick(colour: Rgb?) {
                open = false
                onPick(colour)
            }
            ColourItem(R.string.hide_colour_around, match, !area.colorChosen) { pick(null) }
            ColourItem(R.string.hide_colour_black, BLACK, area.isColoured(BLACK)) { pick(BLACK) }
            ColourItem(R.string.hide_colour_white, WHITE, area.isColoured(WHITE)) { pick(WHITE) }
        }
    }
}

@Composable
private fun ColourItem(@StringRes text: Int, colour: Rgb, chosen: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = CapTheme.touchTarget)
            .selectable(chosen, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Swatch(colour, 20.dp)
        Text(
            stringResource(text),
            Modifier.weight(1f),
            style = CapType.control,
            color = CapTheme.colors.onCanvas,
        )
        if (chosen)
            Icon(painterResource(CapIcons.Check), null, Modifier.size(20.dp), CapTheme.colors.link)
    }
}

private fun HiddenArea.isColoured(colour: Rgb) = colorChosen && color == colour

/** A sample of the colour. Square, because a round one beside a tick looks like a second choice. */
@Composable
private fun Swatch(colour: Rgb, size: Dp) {
    Box(
        Modifier.size(size)
            .background(Color(colour.argb), SAMPLE)
            .border(1.dp, CapTheme.colors.onCanvasSecondary, SAMPLE)
    )
}

@Composable
private fun WhenButton(hide: HideModel, area: HiddenArea, width: Dp?) {
    var open by remember { mutableStateOf(false) }
    Box {
        HideAction(stringResource(R.string.hide_when), CapIcons.Clock, "hide-when", width) {
            open = true
        }
        CapMenu(open, { open = false }, offset = menuOver(width)) {
            for ((text, act) in
                listOf(
                    R.string.hide_from_here to hide::startHere,
                    R.string.hide_until_here to hide::endHere,
                    R.string.hide_throughout to hide::hideThroughout,
                )) {
                CapMenuItem(
                    stringResource(text),
                    {
                        open = false
                        act(area.id)
                    },
                )
            }
        }
    }
}

private val SAMPLE = RoundedCornerShape(6.dp)
private val ICON = 48.dp
private val MENU = 216.dp
private val BUTTON_SIDES = 32.dp
private val SAID_AT_LEAST = 104.dp
private const val SOON = 0.05
private val BLACK = Rgb(0, 0, 0)
private val WHITE = Rgb(255, 255, 255)
