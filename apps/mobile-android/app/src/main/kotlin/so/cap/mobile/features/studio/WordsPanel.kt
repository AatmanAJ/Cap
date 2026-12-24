package so.cap.mobile.features.studio

import android.content.res.Resources
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.reflect.KClass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import so.cap.kit.Doubt
import so.cap.kit.ModelFailure
import so.cap.kit.SpeechAnalysis
import so.cap.kit.SpokenPage
import so.cap.mobile.R
import so.cap.mobile.app.SpeechModelStatus
import so.cap.mobile.designsystem.CapIcons
import so.cap.mobile.designsystem.CapMotion
import so.cap.mobile.designsystem.CapTheme
import so.cap.mobile.designsystem.CapType
import so.cap.mobile.designsystem.clearOfCursor
import so.cap.mobile.designsystem.monospacedDigit
import so.cap.mobile.designsystem.rememberCapHaptics

/** What the phone has now, and what a download that has not started is waiting for. */
enum class Connection(@StringRes val wait: Int) {
    NONE(R.string.words_waiting_connection),
    METERED(R.string.words_waiting_wifi),
    FREE(R.string.words_waiting_start),
}

@Composable
internal fun rememberConnection(): Connection {
    val manager = LocalContext.current.getSystemService(ConnectivityManager::class.java)
    var connection by
        remember(manager) {
            mutableStateOf(connection(manager.activeNetwork?.let(manager::getNetworkCapabilities)))
        }
    DisposableEffect(manager) {
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, now: NetworkCapabilities) {
                    connection = connection(now)
                }

                override fun onLost(network: Network) {
                    connection = Connection.NONE
                }
            }
        manager.registerDefaultNetworkCallback(callback)
        onDispose { manager.unregisterNetworkCallback(callback) }
    }
    return connection
}

private fun connection(network: NetworkCapabilities?): Connection =
    when {
        network?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true ->
            Connection.NONE
        network.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> Connection.FREE
        else -> Connection.METERED
    }

/** The recording as text: play it, cut it and fix it by its words. */
@Composable
internal fun WordsPanel(
    words: WordsModel,
    editor: StudioEditorModel,
    analysis: SpeechAnalysis?,
    state: StudioSpeech.State,
    modelStatus: SpeechModelStatus,
    modelBytes: Long,
    connection: Connection,
    onShowWords: () -> Unit,
    onUseMobileData: () -> Unit,
    onTryAgain: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    /** Nobody has cut words on this phone yet, so the page says how. */
    isNew: Boolean = false,
    onCut: () -> Unit = {},
    onPage: (WordsPageState) -> Unit = {},
) {
    DisposableEffect(words) { onDispose { words.clear() } }
    BackHandler(words.fixing != null || words.picked.isNotEmpty() || words.query != null) {
        when {
            words.fixing != null -> words.cancelFix()
            words.picked.isNotEmpty() -> words.clear()
            else -> words.search(null)
        }
    }
    val notice = notice(analysis, state, modelStatus)
    val foot = foot(words, analysis, state, modelStatus, modelBytes, connection)
    val doubted =
        remember(analysis) {
            analysis?.finished == true && Doubt.about(analysis.transcript?.words.orEmpty())
        }
    var tip by remember { mutableStateOf(Tip.CUT.takeIf { isNew }) }
    Column(modifier.testTag("studio-words")) {
        WordsHeader(
            words,
            status(state, modelStatus)
                ?: stringResource(R.string.words_doubt).takeIf { doubted }
                ?: tip?.takeIf {
                        words.page.hasWords && words.picked.isEmpty() && !words.hasRestored
                    }
                    ?.let { stringResource(it.text) },
            progress(state, modelStatus),
            onDone,
            Modifier.makingRoom(words.fixing != null),
        )
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val density = LocalDensity.current
            val margin = with(density) { SIDE.toPx() }
            val page = page(words, editor, analysis, constraints.maxWidth - margin * 2, onPage)
            val room = remember { FootRoom() }
            room.target = foot::class
            val covered by
                animateIntAsState(
                    room.height,
                    tween(ROOM_MILLIS),
                    label = "words foot",
                )
            LaunchedEffect(page) {
                if (page != null) {
                    repeat(SETTLING_FRAMES) { withFrameNanos {} }
                    room.isSettled = true
                }
            }
            Column(Modifier.fillMaxSize()) {
                if (notice != null)
                    Text(
                        stringResource(notice),
                        Modifier.padding(horizontal = SIDE, vertical = 12.dp).semantics {
                            liveRegion = LiveRegionMode.Polite
                        },
                        color = CapTheme.colors.onCanvasSecondary,
                        style = CapType.bodyText,
                    )
                if (page != null && (notice == null || !words.page.isSilent)) {
                    page.margin = margin
                    val offer =
                        animateFloatAsState(
                            if (foot is Foot.Show) 1f else 0f,
                            CapMotion.smooth(),
                            label = "words offered",
                        )
                    WordsPage(
                        page,
                        editor,
                        PaddingValues(
                            top = 8.dp,
                            bottom = with(density) { room.most.toDp() } + 28.dp,
                        ),
                        { if (room.isSettled) covered else room.height },
                        Modifier.fillMaxWidth().weight(1f),
                        { offer.value },
                    )
                }
            }
            WordsFoot(
                words,
                editor,
                foot,
                FootActions(
                    onShowWords,
                    onUseMobileData,
                    onTryAgain,
                    onCut = {
                        if (tip == Tip.CUT) tip = Tip.RESTORE
                        onCut()
                    },
                ),
                room,
                Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** What somebody who is here for the first time can do next. */
private enum class Tip(@StringRes val text: Int) {
    CUT(R.string.words_hint),
    RESTORE(R.string.words_hint_restore),
}

/** The page for what is known so far, laid out off the screen before it is shown. */
@Composable
private fun page(
    words: WordsModel,
    editor: StudioEditorModel,
    analysis: SpeechAnalysis?,
    width: Float,
    onPage: (WordsPageState) -> Unit,
): WordsPageState? {
    val context = LocalContext.current
    val density = LocalDensity.current
    val list = rememberLazyListState()
    val style = remember(context, density, width) { WordsStyle(context, density, width) }
    val fixes = editor.history.current.wordFixes
    val duration = editor.timeline.sourceDuration
    val wasKnown = remember { analysis != null }
    var page by remember { mutableStateOf<WordsPageState?>(null) }
    LaunchedEffect(analysis, fixes, duration, style) {
        if (analysis == null) return@LaunchedEffect
        val timeline = editor.history.current.timeline
        val next =
            withContext(Dispatchers.Default) {
                val spoken =
                    SpokenPage.build(
                        analysis.transcript?.words.orEmpty(),
                        analysis.silences,
                        duration,
                        analysis.speech,
                        analysis.heardUntil ?: duration,
                        fixes,
                    )
                WordsView.of(spoken, spoken.gone(timeline), style)
            }
        val before = page
        if (before != null) {
            before.arrive(next)
            return@LaunchedEffect
        }
        Snapshot.withMutableSnapshot {
            words.show(next.page)
            if (next.page.paragraphs.isNotEmpty())
                page = WordsPageState(list, words, next, appears = !wasKnown).also(onPage)
        }
        page?.settle()
    }
    return page?.takeIf { it.view.page.paragraphs.isNotEmpty() }
}

/**
 * The bar above the words. It hands its room to the keyboard while a word is typed, in step with
 * it, and takes it back the same way.
 */
@Composable
private fun Modifier.makingRoom(isTyping: Boolean): Modifier {
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    var isAway by remember { mutableStateOf(false) }
    if (isTyping) SideEffect { isAway = true }
    LaunchedEffect(isTyping) {
        if (isTyping) return@LaunchedEffect
        snapshotFlow { keyboard.getBottom(density) }.first { it == 0 }
        isAway = false
    }
    fun shown(density: Density) =
        if (!isAway) 1f
        else
            1 -
                (keyboard.getBottom(density) / with(density) { KEYBOARD_NEAR.toPx() }).coerceIn(
                    0f,
                    1f,
                )
    return graphicsLayer {
        alpha = shown(this)
        clip = isAway
    }
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val height = (placeable.height * shown(this)).roundToInt()
            layout(placeable.width, height) { placeable.place(0, height - placeable.height) }
        }
}

/** What the page has under it. It keeps what it says while it leaves. */
@Immutable
private sealed interface Foot {
    data object None : Foot

    data class Fix(val token: Int, val heard: String, val same: Int) : Foot

    data class Picked(
        val runs: Int,
        val words: Int,
        val isFillers: Boolean,
        val isGone: Boolean,
        val hasTime: Boolean,
        val seconds: Double,
        val canFix: Boolean,
        val first: Int,
    ) : Foot {
        val possible: Boolean
            get() = hasTime && seconds > 0
    }

    data class Show(val bytes: Long, val connection: Connection) : Foot

    data class Waiting(val connection: Connection) : Foot

    data class Ask(@StringRes val text: Int, val downloads: Boolean) : Foot

    data class Ready(
        val fillers: Int,
        val cutFillers: Int,
        val pauses: Int,
        val cutPauses: Int,
    ) : Foot
}

private fun foot(
    words: WordsModel,
    analysis: SpeechAnalysis?,
    state: StudioSpeech.State,
    modelStatus: SpeechModelStatus,
    bytes: Long,
    connection: Connection,
): Foot {
    val failure = (state as? StudioSpeech.State.Failed)?.message
    val isDamaged = failure == R.string.captions_model_damaged
    val unread = analysis != null && !analysis.finished && analysis.speech.isNotEmpty()
    val fixing = words.fixing
    return when {
        fixing != null ->
            Foot.Fix(
                fixing,
                SpokenPage.bare(words.page.tokens[fixing].text),
                words.sameWords(fixing).size,
            )
        words.picked.isNotEmpty() -> picked(words)
        isDamaged && modelStatus == SpeechModelStatus.Absent ->
            Foot.Ask(R.string.words_model_damaged, downloads = true)
        failure != null &&
            !isDamaged &&
            failure != R.string.captions_no_audio &&
            failure != R.string.captions_unsupported -> Foot.Ask(failure, downloads = false)
        unread && modelStatus == SpeechModelStatus.Absent -> Foot.Show(bytes, connection)
        (unread || isDamaged) && modelStatus == SpeechModelStatus.Waiting ->
            Foot.Waiting(connection)
        (unread || isDamaged) && modelStatus is SpeechModelStatus.Failed ->
            Foot.Ask(downloadFailed(modelStatus), downloads = true)
        words.query != null || state != StudioSpeech.State.Idle -> Foot.None
        analysis == null || (unread && modelStatus != SpeechModelStatus.Unsupported) -> Foot.None
        else ->
            Foot.Ready(
                    words.fillers.size,
                    words.cutFillers.size,
                    words.pauses.size,
                    words.cutPauses.size,
                )
                .takeIf { it.fillers + it.cutFillers + it.pauses + it.cutPauses > 0 } ?: Foot.None
    }
}

private fun picked(words: WordsModel): Foot.Picked {
    val picked = words.picked
    return Foot.Picked(
        picked.size,
        words.pickedWords,
        words.suggestion == WordsModel.Suggestion.FILLERS,
        picked.all { run -> run.all { words.gone[it] } },
        words.cuts.isNotEmpty(),
        words.seconds,
        words.suggestion == null && words.single != null,
        picked.first().first,
    )
}

/** How high the foot is. What is coming counts at once, so no words are ever seen through it. */
@Stable
private class FootRoom {
    private val heights = mutableStateMapOf<KClass<out Foot>, Int>()

    var target: KClass<out Foot> by mutableStateOf(Foot.None::class)
    var isSettled by mutableStateOf(false)

    private var latest = 0

    /**
     * The most the page has had to make room for. It keeps that much to scroll, so a foot that
     * leaves never pulls the last lines down.
     */
    var most by mutableIntStateOf(0)
        private set

    val height: Int
        get() = if (target == Foot.None::class) 0 else heights[target] ?: latest

    fun measured(foot: Foot, height: Int) {
        heights[foot::class] = height
        if (foot !is Foot.Show) most = maxOf(most, height)
        latest = height
    }
}

private class FootActions(
    val onShowWords: () -> Unit,
    val onUseMobileData: () -> Unit,
    val onTryAgain: () -> Unit,
    val onCut: () -> Unit,
)

@StringRes
internal fun downloadFailed(status: SpeechModelStatus): Int =
    if ((status as? SpeechModelStatus.Failed)?.failure == ModelFailure.STORAGE)
        R.string.words_download_not_kept
    else R.string.words_download_failed

private fun notice(
    analysis: SpeechAnalysis?,
    state: StudioSpeech.State,
    modelStatus: SpeechModelStatus,
): Int? =
    when {
        state is StudioSpeech.State.Failed && state.message == R.string.captions_no_audio ->
            R.string.words_no_sound
        modelStatus == SpeechModelStatus.Unsupported -> R.string.words_unsupported
        analysis == null || state != StudioSpeech.State.Idle -> null
        analysis.transcript?.words.orEmpty().isNotEmpty() -> null
        analysis.speech.isEmpty() || analysis.finished -> R.string.words_none
        else -> null
    }

@Composable
private fun status(state: StudioSpeech.State, modelStatus: SpeechModelStatus): String? =
    when {
        state is StudioSpeech.State.Transcribing && (state.remaining ?: 0) >= WORTH_SAYING ->
            timeLeft(LocalResources.current, state.remaining)
        modelStatus is SpeechModelStatus.Downloading ->
            stringResource(
                R.string.words_getting_ready,
                (modelStatus.received * 100 / modelStatus.total.coerceAtLeast(1)).toInt(),
            )
        modelStatus == SpeechModelStatus.Ready &&
            (state == StudioSpeech.State.Listening || state is StudioSpeech.State.Transcribing) ->
            stringResource(R.string.words_reading)
        else -> null
    }

private fun progress(state: StudioSpeech.State, modelStatus: SpeechModelStatus): Float? =
    when {
        state is StudioSpeech.State.Transcribing -> state.percent / 100f
        modelStatus is SpeechModelStatus.Downloading ->
            modelStatus.received.toFloat() / modelStatus.total.coerceAtLeast(1)
        else -> null
    }

@Composable
private fun WordsHeader(
    words: WordsModel,
    status: String?,
    progress: Float?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fill = CapTheme.colors.link
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .drawBehind {
                if (progress != null) {
                    drawRect(
                        fill,
                        Offset(0f, size.height - 2.dp.toPx()),
                        Size(size.width * progress, 2.dp.toPx()),
                    )
                }
            }
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (words.query != null) {
            BackButton { words.search(null) }
            SearchField(words)
            return@Row
        }
        BackButton { if (words.fixing != null) words.cancelFix() else onDone() }
        Text(
            stringResource(R.string.studio_tool_words),
            Modifier.semantics { heading() },
            color = Color.White,
            style = CapType.control,
        )
        AnimatedContent(
            status.orEmpty(),
            Modifier.weight(1f).padding(horizontal = 12.dp),
            transitionSpec = {
                fadeIn(tween(FOOT_IN, FOOT_IN_AFTER)) togetherWith
                    fadeOut(tween(FOOT_OUT)) using
                    null
            },
            contentAlignment = Alignment.CenterStart,
            contentKey = { it.filterNot(Char::isDigit) },
            label = "words status",
        ) {
            Text(
                it,
                color = CapTheme.colors.onCanvasSecondary,
                style = CapType.bodyText.monospacedDigit(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (words.page.hasWords) {
            EditorIcon(
                CapIcons.Search,
                stringResource(R.string.words_search),
                true,
            ) {
                words.search("")
            }
        }
    }
}

@Composable
private fun RowScope.SearchField(words: WordsModel) {
    val query = words.query.orEmpty()
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val label = stringResource(R.string.words_search)
    val typed = rememberTextFieldState(query)
    LaunchedEffect(typed) { snapshotFlow { typed.text.toString() }.collect(words::search) }
    BasicTextField(
        state = typed,
        modifier =
            Modifier.weight(1f)
                .focusRequester(focus)
                .semantics { contentDescription = label }
                .testTag("words-search"),
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = CapType.reading.copy(color = Color.White),
        cursorBrush = SolidColor(CapTheme.colors.link),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { words.nextMatch(1) },
        decorator = { field ->
            if (query.isEmpty()) {
                Text(
                    label,
                    Modifier.clearOfCursor(),
                    color = CapTheme.colors.onCanvasSecondary,
                    style = CapType.reading,
                )
            }
            field()
        },
    )
    if (query.isNotBlank()) {
        Text(
            if (words.matches.isEmpty()) stringResource(R.string.words_search_none)
            else stringResource(R.string.words_search_count, words.match + 1, words.matches.size),
            Modifier.padding(start = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            color = CapTheme.colors.onCanvasSecondary,
            style = CapType.secondary.monospacedDigit(),
        )
        if (words.matches.size > 1) {
            EditorIcon(
                CapIcons.ChevronUp,
                stringResource(R.string.words_search_previous),
                true,
            ) {
                words.nextMatch(-1)
            }
            EditorIcon(
                CapIcons.ChevronDown,
                stringResource(R.string.words_search_next),
                true,
            ) {
                words.nextMatch(1)
            }
        } else {
            EditorIcon(CapIcons.Close, stringResource(R.string.words_search_clear), true) {
                typed.clearText()
            }
        }
    }
}

@Composable
private fun WordsFoot(
    words: WordsModel,
    editor: StudioEditorModel,
    foot: Foot,
    actions: FootActions,
    room: FootRoom,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        foot,
        modifier.fillMaxWidth(),
        transitionSpec = {
            fadeIn(tween(FOOT_IN, FOOT_IN_AFTER)) togetherWith fadeOut(tween(FOOT_OUT)) using null
        },
        contentAlignment = Alignment.BottomCenter,
        contentKey = { it::class },
        label = "words foot",
    ) { shown ->
        if (shown is Foot.None) {
            Spacer(Modifier.fillMaxWidth())
            return@AnimatedContent
        }
        Column(
            Modifier.fillMaxWidth()
                .onSizeChanged { room.measured(shown, it.height) }
                .pointerInput(Unit) {}
                .padding(
                    start = SIDE,
                    end = SIDE,
                    top = if (shown is Foot.Fix) 12.dp else 4.dp,
                    bottom = 12.dp,
                )
        ) {
            when (shown) {
                is Foot.Fix -> FixBar(shown, words)
                is Foot.Picked -> PickedBar(shown, words, editor, actions.onCut)
                is Foot.Show -> ShowBar(shown, actions.onShowWords)
                is Foot.Waiting ->
                    AskBar(
                        stringResource(shown.connection.wait),
                        stringResource(R.string.words_use_mobile_data).takeIf {
                            shown.connection == Connection.METERED
                        },
                        actions.onUseMobileData,
                    )
                is Foot.Ask ->
                    AskBar(
                        stringResource(shown.text),
                        stringResource(
                            if (shown.text == R.string.words_model_damaged) R.string.words_download
                            else R.string.words_try_again
                        ),
                        if (shown.downloads) actions.onShowWords else actions.onTryAgain,
                    )
                is Foot.Ready -> ReadyBar(shown, words)
                is Foot.None -> Unit
            }
        }
    }
}

/** An offer: what it gives, what it takes, and one button. */
@Composable
private fun ShowBar(offer: Foot.Show, onShowWords: () -> Unit) {
    val size = Formatter.formatShortFileSize(LocalContext.current, offer.bytes)
    Text(
        stringResource(R.string.words_offer),
        Modifier.padding(bottom = 16.dp),
        color = Color.White,
        style = CapType.reading,
    )
    EditorAction(
        stringResource(R.string.words_show, size),
        onShowWords,
        Modifier.fillMaxWidth().testTag("words-show"),
        background = CapTheme.colors.action,
    )
    Text(
        listOfNotNull(
                stringResource(R.string.captions_first_time, size),
                when (offer.connection) {
                    Connection.FREE -> null
                    Connection.METERED -> stringResource(R.string.words_show_cost_mobile)
                    Connection.NONE -> stringResource(R.string.words_show_cost_offline)
                },
                stringResource(R.string.words_english_only),
            )
            .joinToString(" "),
        Modifier.padding(top = 8.dp),
        color = CapTheme.colors.onCanvasSecondary,
        style = CapType.secondary,
    )
}

@Composable
private fun AskBar(text: String, action: String? = null, onAction: () -> Unit = {}) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            Modifier.padding(vertical = 12.dp),
            color = Color.White,
            style = CapType.bodyText,
        )
        if (action != null)
            EditorAction(
                action,
                onAction,
                Modifier.testTag("words-ask"),
                foreground = CapTheme.colors.link,
            )
    }
}

/** Each suggestion has a side of its own, so taking it and undoing it are in the same place. */
@Composable
private fun ReadyBar(ready: Foot.Ready, words: WordsModel) {
    FlowRow(
        Modifier.fillMaxWidth().offset(x = (-4).dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Suggestion(
            ready.fillers,
            ready.cutFillers,
            R.plurals.words_remove_fillers,
            R.plurals.words_restore_fillers,
            "words-fillers",
            Alignment.CenterStart,
            { words.pick(WordsModel.Suggestion.FILLERS) },
            { words.restore(WordsModel.Suggestion.FILLERS) },
        )
        Suggestion(
            ready.pauses,
            ready.cutPauses,
            R.plurals.words_shorten_pauses,
            R.plurals.words_restore_pauses,
            "words-pauses",
            Alignment.CenterEnd,
            { words.pick(WordsModel.Suggestion.PAUSES) },
            { words.restore(WordsModel.Suggestion.PAUSES) },
        )
    }
}

@Composable
private fun Suggestion(
    left: Int,
    cut: Int,
    @PluralsRes offer: Int,
    @PluralsRes undo: Int,
    tag: String,
    side: Alignment,
    onPick: () -> Unit,
    onRestore: () -> Unit,
) {
    val count = if (left > 0) left else cut
    if (count == 0) return
    AnimatedContent(
        (left > 0) to count,
        Modifier.testTag(tag).editorPress(true, if (left > 0) onPick else onRestore),
        transitionSpec = {
            fadeIn(tween(FOOT_IN, FOOT_IN_AFTER)) togetherWith fadeOut(tween(FOOT_OUT)) using null
        },
        contentAlignment = side,
        label = tag,
    ) { (offers, number) ->
        Box(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                pluralStringResource(if (offers) offer else undo, number, number),
                color = CapTheme.colors.link,
                style = CapType.control,
            )
        }
    }
}

@Composable
private fun PickedBar(
    picked: Foot.Picked,
    words: WordsModel,
    editor: StudioEditorModel,
    onCut: () -> Unit,
) {
    val haptics = rememberCapHaptics()
    val resources = LocalResources.current
    val title =
        when {
            picked.isGone -> stringResource(R.string.words_already_cut)
            picked.isFillers ->
                pluralStringResource(R.plurals.words_fillers, picked.runs, picked.runs)
            picked.words == 0 ->
                pluralStringResource(R.plurals.words_pauses, picked.runs, picked.runs)
            else -> pluralStringResource(R.plurals.words_picked, picked.words, picked.words)
        }
    val detail =
        when {
            picked.isGone -> null
            !picked.hasTime -> stringResource(R.string.words_no_time)
            !picked.possible -> stringResource(R.string.words_all)
            else -> seconds(resources, picked.seconds)
        }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.padding(end = 12.dp)) {
            Text(title, color = Color.White, style = CapType.control)
            if (detail != null) {
                Text(
                    detail,
                    color = CapTheme.colors.onCanvasSecondary,
                    style = CapType.secondary.monospacedDigit(),
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (picked.isGone) {
                EditorAction(
                    stringResource(R.string.words_restore),
                    { words.restore(picked.first) },
                    Modifier.testTag("words-restore"),
                    background = CapTheme.colors.action,
                )
                return@Row
            }
            if (picked.possible) {
                val hearing = editor.isTrying
                EditorIcon(
                    if (hearing) CapIcons.Pause else CapIcons.Play,
                    stringResource(if (hearing) R.string.words_hear_stop else R.string.words_hear),
                    !editor.previewUnavailable,
                    words::hear,
                )
            }
            if (picked.canFix) {
                EditorAction(
                    stringResource(R.string.words_fix),
                    words::beginFix,
                    Modifier.testTag("words-fix"),
                    background = CapTheme.colors.selectedTray,
                )
            }
            EditorAction(
                stringResource(
                    if (picked.words == 0) R.string.words_shorten else R.string.words_cut
                ),
                {
                    haptics.confirm()
                    words.cut()
                    onCut()
                },
                Modifier.testTag("words-cut"),
                enabled = picked.possible,
                background = CapTheme.colors.action,
            )
        }
    }
}

@Composable
private fun ColumnScope.FixBar(fix: Foot.Fix, words: WordsModel) {
    val heard = fix.heard
    val same = fix.same
    val typed = remember(fix.token) { TextFieldState(heard, TextRange(0, heard.length)) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val label = stringResource(R.string.words_fix_label)
    val text = typed.text.toString().trim()
    val changed = text.isNotEmpty() && text != heard
    // The word comes selected, ready to be typed over. Handles on it would hang over the keyboard.
    val untouched = typed.text.contentEquals(heard) && !typed.selection.collapsed
    val selecting = LocalTextSelectionColors.current
    val colors =
        if (untouched) TextSelectionColors(Color.Transparent, selecting.backgroundColor)
        else selecting
    Row(verticalAlignment = Alignment.CenterVertically) {
        EditorIcon(CapIcons.Close, stringResource(R.string.words_cancel), true, words::cancelFix)
        CompositionLocalProvider(LocalTextSelectionColors provides colors) {
            BasicTextField(
                state = typed,
                modifier =
                    Modifier.weight(1f)
                        .padding(horizontal = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CapTheme.colors.selectedTray)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .focusRequester(focus)
                        .semantics { contentDescription = label }
                        .testTag("words-fix-field"),
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = CapType.reading.copy(color = Color.White),
                cursorBrush = SolidColor(CapTheme.colors.link),
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Done,
                    ),
                onKeyboardAction = { if (changed) words.fix(text, false) else words.cancelFix() },
            )
        }
        EditorAction(
            stringResource(R.string.words_fix),
            { words.fix(text, false) },
            Modifier.testTag("words-fix-one"),
            enabled = changed,
            background = CapTheme.colors.action,
        )
    }
    if (same > 1) {
        EditorAction(
            pluralStringResource(R.plurals.words_fix_all, same, same),
            { words.fix(text, true) },
            Modifier.align(Alignment.End).testTag("words-fix-all"),
            enabled = changed,
            foreground = CapTheme.colors.link,
        )
    }
}

private fun seconds(resources: Resources, value: Double): String {
    val rounded = (value * 10).roundToInt() / 10.0
    return resources.getQuantityString(
        R.plurals.words_seconds,
        if (rounded == 1.0) 1 else 2,
        String.format(Locale.getDefault(), "%.1f", rounded),
    )
}

private const val WORTH_SAYING = 60L
private const val FOOT_OUT = 100
private const val FOOT_IN = 140
private const val FOOT_IN_AFTER = 50
private const val ROOM_MILLIS = 80
private const val SETTLING_FRAMES = 2
private val KEYBOARD_NEAR = 160.dp
private val SIDE = 20.dp
