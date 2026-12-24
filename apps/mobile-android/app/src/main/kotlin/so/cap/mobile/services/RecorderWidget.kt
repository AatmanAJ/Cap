package so.cap.mobile.services

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.text.format.DateUtils
import android.view.View
import android.widget.RemoteViews
import androidx.core.net.toUri
import so.cap.kit.CapFormat
import so.cap.kit.CapId
import so.cap.kit.DeepLink
import so.cap.kit.RecorderLaunchMode
import so.cap.kit.SafeUrl
import so.cap.mobile.MainActivity
import so.cap.mobile.R
import so.cap.mobile.app.LatestCap
import so.cap.mobile.app.capLink
import so.cap.mobile.app.shortTitle
import so.cap.mobile.designsystem.CapIcons
import so.cap.mobile.features.record.RecorderSurfaceState
import so.cap.mobile.features.record.RecorderSurfaceStatus

internal class RecorderWidget(
    private val context: Context,
    private val state: RecorderSurfaceState,
    private val caps: List<LatestCap>,
    private val signedIn: Boolean,
) {
    private val idle = state.status == RecorderSurfaceStatus.Idle
    private val chosen = RecorderSurfaceAvailability.supported(state.mode)

    fun views(shape: WidgetShape, heightDp: Int = 0): RemoteViews =
        when (shape.layout) {
            WidgetLayout.Button -> button()
            WidgetLayout.Column ->
                layout(R.layout.widget_column).also { recorder(it, shape, heightDp) }
            WidgetLayout.Row -> layout(R.layout.widget_row).also { recorder(it, shape, heightDp) }
            WidgetLayout.Recents ->
                layout(R.layout.widget_list).also {
                    recorder(it, shape, heightDp)
                    recents(it, shape.caps)
                }
        }

    private fun button(): RemoteViews {
        if (idle) {
            return layout(R.layout.widget_button).apply {
                setImageViewResource(R.id.widget_glyph, icon(chosen))
                setTextViewText(R.id.widget_button_label, context.getString(chosen.title))
                setContentDescription(android.R.id.background, startDescription(chosen))
                setOnClickPendingIntent(
                    android.R.id.background,
                    startIntent(chosen, StartPlace(WidgetLayout.Button, 0, 1, 0)),
                )
            }
        }
        secondsLeft()?.let {
            return countingButton(it)
        }
        val stop = stop()
        return layout(R.layout.widget_button_live).apply {
            clock(this)
            if (state.status == RecorderSurfaceStatus.Paused) {
                setTextViewText(R.id.widget_clock, context.getString(R.string.widget_paused))
            }
            setContentDescription(
                android.R.id.background,
                context.getString(
                    if (stop == null) R.string.widget_recording else R.string.widget_stop_recording
                ),
            )
            setOnClickPendingIntent(android.R.id.background, stop ?: openRecorder())
        }
    }

    // There is room for a word or for a number, not for both.
    private fun countingButton(seconds: Int): RemoteViews =
        layout(R.layout.widget_button_counting).apply {
            shown(R.id.widget_starting, floats)
            shown(R.id.widget_seconds, !floats)
            setTextViewText(R.id.widget_seconds, seconds.toString())
            setContentDescription(
                android.R.id.background,
                if (floats) context.getString(R.string.widget_starting)
                else context.getString(R.string.widget_cancel_start, seconds),
            )
            setOnClickPendingIntent(android.R.id.background, stop() ?: openRecorder())
        }

    private fun secondsLeft(): Int? = state.start?.secondsLeft(System.currentTimeMillis())

    /** The countdown that stands over other apps has the number and the Cancel. */
    private val floats
        get() = state.start?.floats == true && secondsLeft() != null

    private fun stop(): PendingIntent? = if (floats) null else stopFromSurface(context, state.mode)

    private fun RemoteViews.shown(view: Int, shown: Boolean) =
        setViewVisibility(view, if (shown) View.VISIBLE else View.GONE)

    private fun recorder(views: RemoteViews, shape: WidgetShape, heightDp: Int) {
        views.shown(R.id.widget_starts, idle)
        views.shown(R.id.widget_progress, !idle)
        if (idle) starts(views, shape, heightDp) else live(views)
    }

    private fun starts(views: RemoteViews, shape: WidgetShape, heightDp: Int) {
        val offered = offered(shape.starts)
        for (mode in RecorderLaunchMode.entries) {
            val ids = StartIds.of(mode)
            views.shown(ids.start, mode in offered)
            if (mode !in offered) continue
            val filled = mode == chosen
            views.setInt(
                ids.start,
                "setBackgroundResource",
                if (filled) R.drawable.widget_filled else R.drawable.widget_quiet,
            )
            views.textColor(
                ids.label,
                if (filled) R.color.widget_on_primary else R.color.widget_text,
            )
            views.textColor(
                ids.detail,
                if (filled) R.color.widget_on_primary_secondary else R.color.widget_text_secondary,
            )
            views.shown(ids.detail, shape.details)
            views.setContentDescription(ids.start, startDescription(mode))
            val place = StartPlace(shape.layout, offered.indexOf(mode), offered.size, heightDp)
            views.setOnClickPendingIntent(ids.start, startIntent(mode, place))
        }
    }

    private fun offered(count: Int): List<RecorderLaunchMode> {
        val available = RecorderSurfaceAvailability.modes()
        if (available.size <= count) return available
        val beside = available.last { it != chosen }
        return available.filter { it == chosen || it == beside }
    }

    private fun live(views: RemoteViews) {
        val seconds = secondsLeft()
        val paused = state.status == RecorderSurfaceStatus.Paused
        clock(views)
        views.setTextViewText(
            R.id.widget_state,
            context.getString(if (paused) R.string.widget_paused else R.string.widget_recording),
        )
        views.shown(R.id.widget_clocks, seconds == null)
        views.shown(R.id.widget_counting, seconds != null)
        if (seconds != null) {
            views.setTextViewText(
                R.id.widget_counting,
                if (floats) context.getString(R.string.widget_starting)
                else context.getString(R.string.widget_starting_in, seconds),
            )
        }
        val stop = stop()
        val pause = if (seconds != null) null else pauseFromSurface(context, state.mode)
        views.shown(R.id.widget_cancel, seconds != null && stop != null)
        views.shown(R.id.widget_stop, seconds == null && stop != null)
        views.shown(R.id.widget_pause, pause != null)
        views.setTextViewText(
            R.id.widget_pause,
            context.getString(if (paused) R.string.notice_resume else R.string.notice_pause),
        )
        if (stop != null) {
            views.setOnClickPendingIntent(R.id.widget_stop, stop)
            views.setOnClickPendingIntent(R.id.widget_cancel, stop)
        }
        if (pause != null) views.setOnClickPendingIntent(R.id.widget_pause, pause)
        views.setOnClickPendingIntent(R.id.widget_progress, openRecorder())
    }

    private fun clock(views: RemoteViews) {
        // The same clock as the dial's. Only the camera inside Cap has none.
        val elapsed =
            LiveRecordings.current.value?.elapsedMillis()
                ?: state.elapsedMillis(System.currentTimeMillis())
        val running = state.status == RecorderSurfaceStatus.Live
        views.shown(R.id.widget_chronometer, running)
        views.shown(R.id.widget_clock, !running && secondsLeft() == null)
        views.setChronometer(
            R.id.widget_chronometer,
            SystemClock.elapsedRealtime() - elapsed,
            null,
            running,
        )
        val time = DateUtils.formatElapsedTime(elapsed / 1000)
        // Android rounds the first time it shows, so from half a second on it is a second ahead
        // until its next tick. Close to that tick it may as well be.
        if (running && elapsed % 1000 in ROUNDED_UP) {
            views.setTextViewText(R.id.widget_chronometer, time)
        }
        views.setTextViewText(R.id.widget_clock, time)
    }

    private fun recents(views: RemoteViews, count: Int) {
        views.removeAllViews(R.id.widget_caps)
        val empty = caps.isEmpty()
        views.shown(R.id.widget_caps, !empty)
        views.shown(R.id.widget_no_caps, empty)
        if (empty) {
            views.setTextViewText(
                R.id.widget_no_caps,
                context.getString(
                    if (signedIn) R.string.widget_no_caps else R.string.widget_signed_out
                ),
            )
            views.setOnClickPendingIntent(R.id.widget_no_caps, openCap())
            return
        }
        caps.take(count).mapNotNull(::row).forEachIndexed { place, row ->
            // Launchers build new rows after they have thrown the old ones away, and the list is
            // blank in between. A row that keeps its place is only filled in again.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                views.addStableView(R.id.widget_caps, row, place)
            } else {
                views.addView(R.id.widget_caps, row)
            }
        }
    }

    private fun row(latest: LatestCap): RemoteViews? {
        val cap = latest.cap
        val id = CapId.parse(cap.id) ?: return null
        val row = layout(R.layout.widget_cap)
        if (latest.picture != null) {
            row.setImageViewBitmap(R.id.widget_cap_picture, latest.picture)
        } else {
            row.setImageViewResource(R.id.widget_cap_picture, 0)
        }
        val title = context.shortTitle(cap.title)
        row.setTextViewText(R.id.widget_cap_title, title)
        row.setTextViewText(R.id.widget_cap_meta, meta(latest))
        row.setOnClickPendingIntent(
            R.id.widget_cap,
            activity(
                Intent(Intent.ACTION_VIEW, capLink(id).toUri(), context, MainActivity::class.java)
            ),
        )
        val link = SafeUrl.web(cap.shareUrl)
        row.shown(R.id.widget_cap_copy, link != null)
        if (link != null) {
            row.setContentDescription(
                R.id.widget_cap_copy,
                context.getString(R.string.widget_copy_link, title),
            )
            row.setOnClickPendingIntent(
                R.id.widget_cap_copy,
                UploadActions.copyLink(context, cap.id, cap.title, link, kind = null),
            )
        }
        return row
    }

    private fun meta(latest: LatestCap): String {
        val day =
            DateUtils.formatDateTime(
                context,
                latest.cap.createdAt.toEpochMilli(),
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH,
            )
        val length = CapFormat.duration(latest.cap.durationSeconds) ?: return day
        return context.getString(R.string.widget_meta, length, day)
    }

    private fun startDescription(mode: RecorderLaunchMode): String =
        if (mode == RecorderLaunchMode.SCREENSHOT) {
            context.getString(R.string.widget_take_screenshot)
        } else {
            context.getString(R.string.widget_start_mode, context.getString(mode.title))
        }

    private fun icon(mode: RecorderLaunchMode): Int =
        when (mode) {
            RecorderLaunchMode.INSTANT -> CapIcons.Link
            RecorderLaunchMode.STUDIO -> CapIcons.Studio
            RecorderLaunchMode.SCREENSHOT -> CapIcons.Screenshot
        }

    private fun startIntent(mode: RecorderLaunchMode, place: StartPlace): PendingIntent =
        activity(
            RecorderStartActivity.fromWidget(context, mode, place),
            // The launcher adds where the button is, which it can't to one that never changes.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0,
        )

    private fun openRecorder(): PendingIntent =
        activity(
            Intent(
                    Intent.ACTION_VIEW,
                    DeepLink.recorderUrl(null, false).toUri(),
                    context,
                    MainActivity::class.java,
                )
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )

    private fun openCap(): PendingIntent =
        activity(
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
        )

    private fun activity(
        intent: Intent,
        mutability: Int = PendingIntent.FLAG_IMMUTABLE,
    ): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or mutability,
        )

    private fun RemoteViews.textColor(view: Int, color: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setColor(view, "setTextColor", color)
        } else {
            setTextColor(view, context.getColor(color))
        }
    }

    private fun layout(id: Int) = RemoteViews(context.packageName, id)

    private companion object {
        val ROUNDED_UP = 500L..850L
    }

    private class StartIds(val start: Int, val label: Int, val detail: Int) {
        companion object {
            fun of(mode: RecorderLaunchMode) =
                when (mode) {
                    RecorderLaunchMode.INSTANT ->
                        StartIds(
                            R.id.widget_instant,
                            R.id.widget_instant_label,
                            R.id.widget_instant_detail,
                        )
                    RecorderLaunchMode.STUDIO ->
                        StartIds(
                            R.id.widget_studio,
                            R.id.widget_studio_label,
                            R.id.widget_studio_detail,
                        )
                    RecorderLaunchMode.SCREENSHOT ->
                        StartIds(
                            R.id.widget_screenshot,
                            R.id.widget_screenshot_label,
                            R.id.widget_screenshot_detail,
                        )
                }
        }
    }
}
