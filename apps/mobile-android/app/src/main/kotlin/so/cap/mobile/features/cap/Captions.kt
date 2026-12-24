package so.cap.mobile.features.cap

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import kotlin.math.max
import kotlin.math.roundToInt
import so.cap.kit.TranscriptCue
import so.cap.mobile.designsystem.CapMotion
import so.cap.mobile.designsystem.CapType

/**
 * The words keep their place on the picture when the controls come up, so the eye never has to find
 * them again. They lie on top of everything that shades it.
 */
@Composable
internal fun CaptionOverlay(
    player: CapPlayer,
    cues: List<TranscriptCue>,
    aspect: Float,
    viewer: ViewerState,
    presence: () -> Float,
    modifier: Modifier = Modifier,
) {
    if (!player.captionsEnabled) return
    val caption by
        remember(player, cues) {
            derivedStateOf {
                val time = player.currentTime
                // The time under the finger rides where the words would be.
                if (player.isScrubbing) null
                else TranscriptCue.active(cues, time)?.caption(time)?.ifEmpty { null }
            }
        }
    BoxWithConstraints(modifier.fillMaxSize().clearAndSetSemantics {}) {
        val raised = player.controls.visible
        val density = LocalDensity.current
        // A video that was made larger stays under the controls, and only its words move up.
        val overControls = viewer.isFull && viewer.zoom.isZoomed && raised
        val lift by
            animateDpAsState(
                if (overControls) maxHeight - with(density) { viewer.room.bottom.toDp() } else 0.dp,
                CapMotion.smooth(),
            )
        val screen = with(density) { Rect(0f, 0f, maxWidth.toPx(), maxHeight.toPx()) }
        val beside = pictureOn(screen, viewer, aspect, beside = 1f)
        val picture = with(density) { beside.height.toDp() }
        val widest = if (viewer.isFull) with(density) { beside.width.toDp() } else maxWidth
        val margin = max(10.dp, picture * 0.05f)
        val fontSize = (maxWidth * 0.038f).coerceIn(15.dp, 24.dp)
        val last = remember { arrayOf("") }
        caption?.let { last[0] = it }
        val fits = picture / 2 > PLAY_BUTTON / 2 + fontSize * TWO_LINES + margin
        AnimatedVisibility(
            visible = caption != null && (fits || !raised),
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .offset {
                        val on = pictureOn(screen, viewer, aspect, viewer.beside.value)
                        val below = max(screen.bottom - on.bottom, lift.toPx())
                        IntOffset(0, -(below + margin.toPx()).roundToInt())
                    }
                    .graphicsLayer { alpha = presence() },
            enter = fadeIn(CapMotion.fade()),
            exit = fadeOut(CapMotion.fade()),
        ) {
            Text(
                last[0],
                modifier =
                    Modifier.widthIn(max = min(widest * 0.9f, WIDEST_LINE))
                        .background(
                            Color.Black.copy(alpha = 0.72f),
                            RoundedCornerShape(fontSize * 0.45f),
                        )
                        .padding(horizontal = fontSize * 0.6f, vertical = fontSize * 0.28f),
                color = Color.White,
                fontFamily = CapType.bodyText.fontFamily,
                fontSize = with(density) { fontSize.toSp() },
                lineHeight = with(density) { (fontSize * 1.3f).toSp() },
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun pictureOn(screen: Rect, viewer: ViewerState, aspect: Float, beside: Float): Rect =
    if (viewer.isFull) ViewerGeometry.besideControls(aspect, screen, viewer.room, beside)
    else ViewerGeometry.fitted(aspect, screen.width, screen.height)

private const val TWO_LINES = 3.2f
private val WIDEST_LINE = 580.dp
