package so.cap.mobile.designsystem

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import so.cap.mobile.R
import so.cap.mobile.app.ContentMark

enum class CapSheetDetents {
    Fit,
    HalfAndFull,
}

@OptIn(ExperimentalMaterial3Api::class)
class CapSheetScope
internal constructor(
    column: ColumnScope,
    private val state: SheetState,
    private val scope: CoroutineScope,
    private val onDismiss: () -> Unit,
) : ColumnScope by column {
    // Removing the sheet from the composition skips its exit, so a row that closes it goes
    // through here and acts once the sheet has left the screen.
    fun close(then: () -> Unit = {}) {
        scope.launch {
            state.hide()
            onDismiss()
            then()
        }
    }
}

/**
 * Every sheet and every question. [buttons] stay at the bottom while a long [content] scrolls away
 * above them. A toast that comes while it is open is said in it, on a line of its own above the
 * buttons. What goes wrong with what the sheet is for is said in [content] instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CapSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    detents: CapSheetDetents = CapSheetDetents.Fit,
    dismissible: Boolean = true,
    scrollable: Boolean = true,
    // Off for a sheet with nothing to type in, so a keyboard opened over it leaves it in place.
    typing: Boolean = true,
    closeLabel: String? = stringResource(R.string.action_done),
    contentPadding: PaddingValues = PaddingValues(horizontal = CapTheme.compactMargin),
    action: (@Composable CapSheetScope.() -> Unit)? = null,
    buttons: (@Composable CapSheetScope.() -> Unit)? = null,
    content: @Composable CapSheetScope.() -> Unit,
) {
    val canDismiss by rememberUpdatedState(dismissible)
    val state =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues =
                if (detents == CapSheetDetents.Fit) setOf(SheetValue.Hidden, SheetValue.Expanded)
                else setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded),
            confirmValueChange = { it != SheetValue.Hidden || canDismiss },
        )
    val scope = rememberCoroutineScope()
    val ground = LocalStatusBarGround.current
    val place = remember { StatusBarGround.Sheet() }
    DisposableEffect(ground, place) {
        ground?.open(place)
        onDispose { ground?.close(place) }
    }
    val lightBehind = ground?.isLightUnder(place) ?: windowSetsLightStatusBar()
    val statusBar = WindowInsets.statusBars.getTop(LocalDensity.current)
    val underStatusBar by
        remember(state, statusBar) {
            derivedStateOf { state.top()?.let { it < statusBar / 2f } == true }
        }
    CapRaisedTheme {
        val colors = CapTheme.colors
        val lightAtTop = if (underStatusBar) !colors.isDark else null
        SideEffect { place.isLight = lightAtTop }
        ModalBottomSheet(
            onDismissRequest = { if (canDismiss) onDismiss() },
            modifier = modifier,
            sheetState = state,
            shape =
                RoundedCornerShape(
                    topStart = CapTheme.sheetRadius,
                    topEnd = CapTheme.sheetRadius,
                ),
            containerColor = colors.canvas,
            contentColor = colors.onCanvas,
            scrimColor = colors.scrim,
            dragHandle = null,
            contentWindowInsets = {
                if (typing) BottomSheetDefaults.modalWindowInsets
                else
                    WindowInsets.systemBars
                        .union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Vertical)
            },
            properties =
                ModalBottomSheetProperties(
                    isAppearanceLightStatusBars = lightAtTop ?: lightBehind,
                    isAppearanceLightNavigationBars = !colors.isDark,
                    shouldDismissOnBackPress = dismissible,
                ),
        ) {
            val sheet = remember(this, state) { CapSheetScope(this, state, scope, onDismiss) }
            ContentMark("sheet")
            Grabber()
            if (title != null || action != null) {
                Row(Modifier.fillMaxWidth().padding(start = CapTheme.compactMargin, end = 8.dp)) {
                    Text(
                        text = title.orEmpty(),
                        modifier =
                            Modifier.weight(1f)
                                .alignByBaseline()
                                .padding(vertical = 10.dp)
                                .semantics {
                                    heading()
                                },
                        style = CapType.heading,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (action != null) {
                        Box(Modifier.alignByBaseline()) { sheet.action() }
                    } else if (closeLabel != null) {
                        CapButton(
                            text = closeLabel,
                            onClick = { sheet.close() },
                            modifier = Modifier.alignByBaseline(),
                            style = CapButtonStyle.Plain,
                            size = CapButtonSize.Medium,
                            enabled = dismissible,
                        )
                    }
                }
            }
            val scroll = rememberScrollState()
            SheetBody(
                scroll.takeIf { scrollable },
                Modifier.weight(1f, fill = false),
                buttons = {
                    if (buttons != null)
                        Column(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = CapTheme.compactMargin)
                                .padding(bottom = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val row =
                                remember(this, state) {
                                    CapSheetScope(this, state, scope, onDismiss)
                                }
                            row.buttons()
                        }
                },
            ) { room ->
                Column(
                    modifier =
                        Modifier.fillMaxWidth()
                            .then(
                                if (scrollable) Modifier.fadingEnds(scroll).verticalScroll(scroll)
                                else Modifier
                            )
                            .then(room)
                            .padding(contentPadding)
                            .padding(top = 8.dp, bottom = if (buttons == null) 20.dp else 24.dp)
                ) {
                    val body =
                        remember(this, state) { CapSheetScope(this, state, scope, onDismiss) }
                    body.content()
                }
            }
        }
    }
}

/**
 * [content] scrolls above [buttons] that stay where they are. Where so little would be left that a
 * field wouldn't fit, sideways with the keyboard up, they scroll along at its end instead.
 */
@Composable
private fun SheetBody(
    scroll: ScrollState?,
    modifier: Modifier,
    buttons: @Composable () -> Unit,
    content: @Composable (room: Modifier) -> Unit,
) {
    val along = remember { mutableIntStateOf(0) }
    val room = remember {
        Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height + along.intValue) { placeable.place(0, 0) }
        }
    }
    Layout(
        contents =
            listOf(
                { content(room) },
                {
                    Box(
                        if (scroll == null) Modifier
                        else
                            Modifier.scrollable(
                                scroll,
                                Orientation.Vertical,
                                enabled = along.intValue > 0,
                                reverseDirection = true,
                            )
                    ) {
                        buttons()
                    }
                },
                { SheetToast() },
            ),
        modifier.clipToBounds(),
    ) { (contents, rows, toasts), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val row = rows.first().measure(loose)
        val toast = toasts.firstOrNull()?.measure(loose)
        val least = LEAST_CONTENT.roundToPx()
        val stays = scroll == null || constraints.maxHeight - row.height >= least
        val below = if (stays) row.height else 0
        val said = toast?.height ?: 0
        val makesWay = constraints.maxHeight - below - said >= least
        along.intValue = row.height - below
        val body =
            contents
                .first()
                .measure(
                    loose.copy(
                        maxHeight = constraints.maxHeight - below - if (makesWay) said else 0
                    )
                )
        val height = body.height + below + if (makesWay) said else 0
        layout(constraints.maxWidth, height) {
            body.place(0, 0)
            row.place(
                0,
                if (stays) height - row.height
                else body.height + scroll.maxValue - scroll.value - row.height,
            )
            toast?.place(0, height - below - toast.height)
        }
    }
}

private val LEAST_CONTENT = 96.dp

// A restored sheet is open before it has been laid out, and has no place until then.
@OptIn(ExperimentalMaterial3Api::class)
private fun SheetState.top(): Float? =
    try {
        requireOffset()
    } catch (_: IllegalStateException) {
        null
    }

@Composable
private fun windowSetsLightStatusBar(): Boolean {
    val window = LocalActivity.current?.window ?: return !CapTheme.isDark
    return WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars
}

@Composable
private fun ColumnScope.Grabber() {
    Box(
        Modifier.align(Alignment.CenterHorizontally)
            .padding(top = 8.dp, bottom = 8.dp)
            .size(width = 36.dp, height = 4.dp)
            .background(CapTheme.colors.mutedControl, CircleShape)
            .testTag("sheet-handle")
    )
}
