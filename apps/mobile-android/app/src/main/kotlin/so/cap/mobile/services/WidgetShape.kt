package so.cap.mobile.services

import kotlin.math.roundToInt
import so.cap.kit.OverlayBounds

internal enum class WidgetLayout {
    Button,
    Column,
    Row,
    Recents,
}

internal data class WidgetShape(
    val layout: WidgetLayout,
    val starts: Int = 1,
    val details: Boolean = false,
    val caps: Int = 0,
)

internal fun widgetShape(widthDp: Float, heightDp: Float): WidgetShape {
    val starts = if (widthDp >= THREE_ACROSS) 3 else 2
    return when {
        widthDp < COLUMN_WIDTH -> WidgetShape(WidgetLayout.Button)
        widthDp < ROW_WIDTH ->
            if (heightDp >= COLUMN_HEIGHT) WidgetShape(WidgetLayout.Column, starts = 3)
            else WidgetShape(WidgetLayout.Button)
        heightDp >= RECENTS_TOP + CAP_ROW ->
            WidgetShape(
                WidgetLayout.Recents,
                starts,
                details = true,
                caps = ((heightDp - RECENTS_TOP) / CAP_ROW).toInt().coerceAtMost(MOST_CAPS),
            )
        else -> WidgetShape(WidgetLayout.Row, starts, details = heightDp >= DETAIL_HEIGHT)
    }
}

/** Which of its widget's starts a button is, counted from the left or the top. */
internal data class StartPlace(
    val layout: WidgetLayout,
    val index: Int,
    val count: Int,
    val heightDp: Int,
) {
    /** The whole widget, from where on the screen this [button] of it is. */
    fun widget(button: OverlayBounds, density: Float): OverlayBounds {
        val inset = (INSET * density).roundToInt()
        val gap = (GAP * density).roundToInt()
        val across = button.right - button.left + gap
        val down = button.bottom - button.top + gap
        val after = count - 1 - index
        val row =
            OverlayBounds(
                button.left - inset - index * across,
                button.top - inset,
                button.right + inset + after * across,
                button.bottom + inset,
            )
        return when (layout) {
            WidgetLayout.Button -> button
            WidgetLayout.Column ->
                OverlayBounds(
                    button.left - inset,
                    button.top - inset - index * down,
                    button.right + inset,
                    button.bottom + inset + after * down,
                )
            WidgetLayout.Row -> row
            WidgetLayout.Recents -> row.copy(bottom = row.top + (heightDp * density).roundToInt())
        }
    }
}

// As in the layouts.
private const val INSET = 8f
private const val GAP = 8f

internal const val MOST_CAPS = 5
private const val COLUMN_WIDTH = 110f
private const val COLUMN_HEIGHT = 150f
private const val ROW_WIDTH = 210f
private const val THREE_ACROSS = 300f
private const val DETAIL_HEIGHT = 68f
private const val RECENTS_TOP = 88f
private const val CAP_ROW = 50f
