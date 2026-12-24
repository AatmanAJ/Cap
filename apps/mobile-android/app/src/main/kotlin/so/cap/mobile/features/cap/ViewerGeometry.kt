package so.cap.mobile.features.cap

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp

/**
 * Where everything on the Cap page sits, in pixels. The page has one header, which is open with the
 * whole video, has [given] some of its height to the conversation, or is shrunk to a strip. The
 * conversation starts where the header ends.
 */
internal data class ViewerGeometry(
    val width: Float,
    val height: Float,
    val top: Float,
    val bottom: Float,
    val aspect: Float,
    val bar: Float,
    val timeline: Float,
    val strip: Float,
    val stripInset: Float,
    val stripPictureWidth: Float,
    val stripPictureHeight: Float,
    val room: Float,
    val smallestStage: Float,
    val smallestVideo: Float,
    val feedWidth: Float = 0f,
    val given: Float = 0f,
) {
    val isBeside: Boolean
        get() = feedWidth > 0f

    val stageWidth: Float
        get() = width - feedWidth

    private val wholeStage: Float
        get() {
            val space = height - top - bottom - bar - timeline - if (isBeside) 0f else room
            return (stageWidth / aspect).coerceAtMost(space.coerceAtLeast(smallestStage))
        }

    val stageHeight: Float
        get() = wholeStage - given

    /** What the video can give away and still be a video with a timeline under it. */
    val canGive: Float
        get() = if (isBeside) 0f else (wholeStage - smallestVideo).coerceAtLeast(0f)

    val stageTop: Float
        get() {
            val start = top + bar
            if (!isBeside) return start
            val spare = height - bottom - start - stageHeight - timeline
            return start + (spare / 2f - bar / 2f).coerceAtLeast(0f)
        }

    val openHeight: Float
        get() = if (isBeside) height else stageTop + stageHeight + timeline

    val shrunkHeight: Float
        get() = if (isBeside) height else top + strip

    val range: Float
        get() = (openHeight - shrunkHeight).coerceAtLeast(0f)

    fun headerHeight(shrunk: Float): Float = openHeight - range * shrunk

    fun openPicture(): Rect = fitted(aspect, stageWidth, stageHeight).translate(0f, stageTop)

    fun stripPicture(rightToLeft: Boolean): Rect {
        val box = fitted(aspect, stripPictureWidth, stripPictureHeight)
        val left = if (rightToLeft) width - stripInset - stripPictureWidth else stripInset
        return box.translate(left, top + (strip - stripPictureHeight) / 2f)
    }

    /**
     * How the header makes way for a conversation that needs [missing] more height, or that fills
     * the page even under the strip when that is null. Under the strip a shorter one would only
     * leave the page empty.
     */
    fun yieldTo(missing: Float?): Yielding =
        if (missing == null) Yielding.Strip else Yielding.Video(missing.coerceIn(0f, canGive))

    companion object {
        fun fitted(aspect: Float, width: Float, height: Float): Rect {
            val fittedWidth = minOf(width, height * aspect)
            val fittedHeight = fittedWidth / aspect
            val left = (width - fittedWidth) / 2f
            val top = (height - fittedHeight) / 2f
            return Rect(left, top, left + fittedWidth, top + fittedHeight)
        }

        /**
         * Where a video that fills [screen] goes while its controls are up: into the [room] between
         * them, so that nothing lies on top of what was recorded. One with bars of its own already
         * leaves them that room.
         */
        fun besideControls(aspect: Float, screen: Rect, room: Rect, shown: Float): Rect {
            val whole = fitted(aspect, screen.width, screen.height).translate(screen.topLeft)
            if (whole.top >= room.top && whole.bottom <= room.bottom) return whole
            val moved = fitted(aspect, room.width, room.height).translate(room.topLeft)
            return lerp(whole, moved, shown)
        }

        fun besideWidth(width: Float, height: Float, density: Float): Float {
            val wide = width >= 720f * density || (width > height && width >= 560f * density)
            if (!wide) return 0f
            return (width * 0.38f).coerceIn(300f * density, 440f * density)
        }
    }
}

internal sealed interface Yielding {
    /** The video stays where it is and gets this much smaller. */
    data class Video(val by: Float) : Yielding

    data object Strip : Yielding
}
