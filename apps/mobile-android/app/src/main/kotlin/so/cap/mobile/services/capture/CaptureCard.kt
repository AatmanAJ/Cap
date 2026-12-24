package so.cap.mobile.services.capture

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import so.cap.mobile.R
import so.cap.mobile.designsystem.CapIcons
import so.cap.mobile.designsystem.CapTheme
import so.cap.mobile.designsystem.CapType
import so.cap.mobile.designsystem.monospacedDigit

@Stable
internal class CardState(val picture: ImageBitmap?) {
    /** The picture is in the card rather than on its way there. */
    var landed by mutableStateOf(false)

    /** How far the card has opened around its picture. */
    val opened = Animatable(0f)

    /** What is left of the card's time, from 1 to 0. */
    val time = Animatable(1f)
    val leaving = Animatable(0f)
    var kept by mutableStateOf(false)
    var reaching by mutableStateOf(false)
    var done by mutableStateOf<CardAction?>(null)
    var failed by mutableStateOf(false)

    /** Where the picture sits on the screen. */
    var spot by mutableStateOf<Rect?>(null)

    /** Where the picture sits on the card. */
    var within by mutableStateOf(Rect.Zero)
}

internal class CardAction(
    @DrawableRes val icon: Int,
    val label: String,
    val done: String? = null,
    val failed: String? = null,
    val ready: Boolean = true,
    val run: () -> Unit,
)

@Composable
internal fun CaptureCard(
    state: CardState,
    title: String,
    openLabel: String,
    status: String?,
    actions: List<CardAction>,
    reached: CardAction?,
    onOpen: () -> Unit,
    onKeep: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = CapTheme.colors
    val keepLabel = stringResource(R.string.capture_card_keep)
    val dismissLabel = stringResource(R.string.capture_card_dismiss)
    val grown = grown()
    val picture = state.picture
    val wide = picture != null && picture.width > picture.height
    val size = pictureSize(picture, (if (wide) WIDE_ROOM else PICTURE_ROOM) * grown)
    val ground = if (CapTheme.isDark) colors.panel else colors.canvas
    val beside = Modifier.graphicsLayer {
        alpha = ((state.opened.value - 0.35f) / 0.65f).coerceAtLeast(0f)
    }
    val row: @Composable (CardAction, Modifier) -> Unit = { action, modifier ->
        CardRow(
            action,
            outcome =
                when {
                    state.done !== action -> null
                    state.failed -> action.failed
                    else -> action.done
                },
            failed = state.failed,
            dimmed =
                !action.ready ||
                    state.done?.let { it !== action } ?: (state.reaching && reached !== action),
            reached = state.reaching && reached === action,
            stacked = wide,
            modifier,
        )
    }
    Box(
        Modifier.padding(CARD_MARGIN)
            .graphicsLayer {
                val open = state.opened.value
                alpha = if (state.landed || open > 0f) 1f - state.leaving.value else 0f
                translationX = state.leaving.value * 24.dp.toPx()
                shadowElevation = 6.dp.toPx() * open.coerceIn(0f, 1f)
                shape = OpeningShape(open, state.within)
                clip = true
            }
            .background(ground)
            .then(
                if (CapTheme.isDark)
                    Modifier.border(
                        1.dp,
                        colors.onCanvas.copy(alpha = 0.12f),
                        RoundedCornerShape(CARD_RADIUS),
                    )
                else Modifier
            )
            .padding(INSET)
            .semantics {
                paneTitle = title
                liveRegion = LiveRegionMode.Polite
                customActions =
                    listOf(
                        CustomAccessibilityAction(keepLabel) {
                            onKeep()
                            true
                        },
                        CustomAccessibilityAction(dismissLabel) {
                            onDismiss()
                            true
                        },
                    )
            }
    ) {
        if (wide)
            Column(Modifier.width(size.width)) {
                CardPicture(state, size, openLabel, onOpen)
                Column(beside) {
                    if (status != null)
                        Status(status, Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp))
                    Row { actions.forEach { row(it, Modifier.weight(1f)) } }
                }
            }
        else
            Row(verticalAlignment = Alignment.CenterVertically) {
                CardPicture(state, size, openLabel, onOpen)
                Column(
                    beside.width(IntrinsicSize.Max).padding(start = 4.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    val rows = ROWS - actions.size
                    if (status != null)
                        Status(
                            status,
                            Modifier.heightIn(min = CapTheme.touchTarget * grown * rows)
                                .padding(start = 12.dp, end = 4.dp),
                        )
                    actions.forEach { row(it, Modifier.fillMaxWidth()) }
                }
            }
    }
}

/** How much larger what isn't text gets with the text around it. */
@Composable private fun grown(): Float = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)

/** It takes no part in how wide the card is, so that every card is as wide as the next. */
@Composable
private fun Status(words: String, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        Text(
            words,
            Modifier.layout { text, room ->
                val placed = text.measure(room)
                layout(if (room.hasBoundedWidth) placed.width else 0, placed.height) {
                    placed.place(0, 0)
                }
            },
            color = CapTheme.colors.onCanvasSecondary,
            style = CapType.secondary.monospacedDigit(),
        )
    }
}

@Composable
private fun CardPicture(state: CardState, room: DpSize, label: String, onOpen: () -> Unit) {
    val colors = CapTheme.colors
    val density = LocalDensity.current
    val picture = state.picture
    val shape = RoundedCornerShape(PICTURE_RADIUS)
    Box(
        Modifier.size(room)
            .onGloballyPositioned {
                state.spot = Rect(it.positionOnScreen(), it.size.toSize())
                val inset = with(density) { INSET.toPx() }
                state.within = Rect(it.positionInParent() + Offset(inset, inset), it.size.toSize())
            }
            .graphicsLayer { alpha = if (state.landed) 1f else 0f }
            .clip(shape)
            .then(if (picture == null) Modifier.background(colors.viewer) else Modifier)
            .border(1.dp, colors.onCanvas.copy(alpha = 0.10f), shape)
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = label }
            .drawWithContent {
                drawContent()
                val left = state.time.value
                if (!state.kept && state.done == null && left < 1f) {
                    val inset = 12.dp.toPx()
                    val y = size.height - TIME_LINE.toPx()
                    drawLine(
                        colors.playhead,
                        Offset(inset, y),
                        Offset(inset + (size.width - 2 * inset) * left, y),
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
    ) {
        if (picture != null) {
            Image(
                picture,
                null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
                filterQuality = FilterQuality.Medium,
            )
        }
    }
}

/** Its icon stands above its words where it is [stacked], under a wide picture. */
@Composable
private fun CardRow(
    action: CardAction,
    outcome: String?,
    failed: Boolean,
    dimmed: Boolean,
    reached: Boolean,
    stacked: Boolean,
    modifier: Modifier,
) {
    val colors = CapTheme.colors
    val color = if ((outcome != null && !failed) || reached) colors.link else colors.onCanvas
    val grown = grown()
    val tapped =
        modifier
            .clip(RoundedCornerShape(PICTURE_RADIUS))
            .clickable(enabled = action.ready, role = Role.Button, onClick = action.run)
            .heightIn(min = CapTheme.touchTarget * grown)
    val icon =
        @Composable {
            Icon(
                painterResource(
                    when {
                        outcome == null -> action.icon
                        failed -> CapIcons.Error
                        else -> CapIcons.Check
                    }
                ),
                null,
                Modifier.size(20.dp * grown),
                tint = color,
            )
        }
    if (stacked)
        Column(
            tapped.padding(vertical = 8.dp).alpha(if (dimmed) 0.35f else 1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            icon()
            Text(
                outcome ?: action.label,
                color = color,
                style = CapType.secondary,
                maxLines = 1,
            )
        }
    else
        Row(
            tapped.padding(start = 12.dp, end = 16.dp).alpha(if (dimmed) 0.35f else 1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            icon()
            Box {
                WORDS.forEach { Reserved(stringResource(it), CapType.control) }
                Text(outcome ?: action.label, color = color, style = CapType.control, maxLines = 1)
            }
        }
}

/** Everything an action can say. */
private val WORDS =
    listOf(
        R.string.capture_card_share,
        R.string.capture_card_copy,
        R.string.capture_card_copied,
        R.string.capture_card_save,
        R.string.capture_card_saved,
        R.string.capture_card_not_saved,
        R.string.capture_card_open,
    )

/** Holds the room [words] need, so the card keeps its width when it comes to say them. */
@Composable
private fun Reserved(words: String, style: TextStyle) =
    Text(words, Modifier.alpha(0f).clearAndSetSemantics {}, style = style, maxLines = 1)

/** From the [picture] alone, at 0, to the whole card, at 1. */
private class OpeningShape(private val open: Float, private val picture: Rect) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val at = open.coerceIn(0f, 1f)
        val corner = with(density) { lerp(PICTURE_RADIUS.toPx(), CARD_RADIUS.toPx(), at) }
        val now = lerp(picture, Rect(Offset.Zero, size), at)
        return Outline.Rounded(RoundRect(now, CornerRadius(corner)))
    }
}

/** The whole picture in its own shape, as large as [room] lets it be. */
private fun pictureSize(picture: ImageBitmap?, room: DpSize): DpSize {
    val shape = if (picture == null) 9f / 16 else picture.width.toFloat() / picture.height
    return if (shape > room.width / room.height) DpSize(room.width, room.width / shape)
    else DpSize(room.height * shape, room.height)
}

internal val CARD_MARGIN = 16.dp
private const val ROWS = 3
private val PICTURE_ROOM = DpSize(144.dp, 144.dp)
private val WIDE_ROOM = DpSize(232.dp, 116.dp)
internal val PICTURE_RADIUS = 14.dp
private val CARD_RADIUS = 22.dp
private val INSET = 8.dp
private val TIME_LINE = 7.dp
