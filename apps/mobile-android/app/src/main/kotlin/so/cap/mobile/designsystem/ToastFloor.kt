package so.cap.mobile.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import so.cap.mobile.app.ToastCenter

/**
 * Where a toast is shown: in the sheet that was opened last, or else in the page, on the highest of
 * the bars that are on screen. With none it stands on the keyboard or the gesture bar.
 */
@Stable
class ToastFloor {
    /**
     * For a screen whose free strip holds something, which can step aside while a toast is there.
     */
    var isTaken by mutableStateOf(false)
        internal set

    internal var center by mutableStateOf<ToastCenter?>(null)

    private val edges = mutableStateListOf<Edge>()
    private val sheets = mutableStateListOf<Any>()

    internal val hasSheet
        get() = sheets.isNotEmpty()

    /** A sheet that hasn't been told of yet is the one being opened. */
    internal fun isTop(sheet: Any) = sheet !in sheets || sheets.last() === sheet

    internal fun open(sheet: Any) {
        sheets += sheet
    }

    internal fun close(sheet: Any) {
        sheets -= sheet
    }

    internal fun add(edge: Edge) {
        edges += edge
    }

    internal fun remove(edge: Edge) {
        edges -= edge
    }

    /** A bar above [limit] is a page that fills the window. */
    internal fun highest(limit: Float): Edge? =
        edges
            .filter { edge -> edge.place?.let { it.top > limit } == true }
            .minByOrNull { it.place?.top ?: Float.MAX_VALUE }

    internal class Edge(gap: Dp) {
        var place by mutableStateOf<Rect?>(null)
        var gap by mutableStateOf(gap)
    }
}

val LocalToastFloor = staticCompositionLocalOf<ToastFloor?> { null }

/**
 * Toasts stand on this, within its width. For the bar at the bottom of a screen, or with [inside]
 * for a picture whose controls are beside it: they stand on its lower edge. [gap] is what stays
 * free between the two.
 */
@Composable
fun Modifier.toastsStandHere(inside: Boolean = false, gap: Dp = ToastGap): Modifier {
    val edge = remember { ToastFloor.Edge(gap) }
    SideEffect { edge.gap = gap }
    val floor = LocalToastFloor.current
    DisposableEffect(floor) {
        floor?.add(edge)
        onDispose { floor?.remove(edge) }
    }
    return onGloballyPositioned {
        val all = Rect(it.positionInWindow(), it.size.toSize())
        edge.place = if (inside) all.copy(top = all.bottom) else all
    }
}

internal val ToastGap = 12.dp
