package so.cap.mobile.features.studio

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min

/**
 * How much of the bench below the picture a tray takes. The picture only gives way to [TALL], and
 * [TEXT] also gets the room a wide picture can't use, and what large text needs on a small screen.
 * [READ] comes before the picture, and before the timeline beside it.
 */
enum class StudioTraySize {
    ROW,
    COVER,
    TALL,
    TEXT,
    READ,
}

/**
 * Where everything in the Studio editor goes. The picture gets what is left and keeps at least half
 * of [screen], the full height of the window, except next to [StudioTraySize.READ] or large text. A
 * picture too wide to fill its room gives the rest to the text, and never gets smaller for it.
 */
internal class StudioPlan(
    width: Dp,
    height: Dp,
    screen: Dp,
    size: StudioTraySize,
    fontScale: Float,
    full: Boolean,
    /** Width over height of the picture. */
    aspect: Float = 0.5f,
) {
    private val tight = height < 640.dp
    private val needed = (width - 32.dp) / aspect + 8.dp
    val beside = beside(width, height, full)
    private val shownHeader = if (tight) 48.dp else 56.dp
    val transport = if (tight) 48.dp else 52.dp
    /** What a picture as high as the window is wide, on a tablet. */
    private val column = max((height - transport) * aspect + 48.dp, width * 0.3f)
    private val tablet = beside && height >= SHORT
    private val tallOnTablet = tablet && width - column >= NARROWEST_PANE
    val filmBesidePicture = beside && (!tablet || tallOnTablet)
    /** On a phone the same with the picture alone, so the player's buttons don't move. */
    val transportUnderPicture = width >= WIDE && (height < SHORT || tallOnTablet)
    private val reading = size == StudioTraySize.READ
    // With the keyboard up a small phone has room for the text or for the header.
    private val crowded = reading && !beside && height < 440.dp
    val header = if (full || crowded) 0.dp else shownHeader
    val row = (if (tight) 64.dp else 72.dp) * fontScale.coerceIn(1f, 1.4f)
    private val free = height - header - transport
    /**
     * What a wide picture on an upright phone leaves for the timeline and what is under its row.
     */
    private val spare = free - row - needed - AIR
    private val under =
        if (beside || full || spare < SHORTEST_TIMELINE + LEAST_UNDER) 0.dp
        else max(spare - FILM_AND_LANES, min(spare - SHORTEST_TIMELINE, UNDER))
    /** There is room under the tools for what they are about. */
    val roomy = tablet || under > 0.dp
    val timeline =
        when {
            tallOnTablet -> FILM_AND_LANES
            under > 0.dp -> min(spare - under, FILM_AND_LANES)
            tablet -> FILM_WITH_LANES
            filmBesidePicture ->
                when (size) {
                    StudioTraySize.READ -> 0.dp
                    StudioTraySize.ROW ->
                        (height - header - row - ABOVE_FILM).coerceIn(FILM_ALONE, FILM_AND_LANES)
                    else ->
                        (height - header - ABOVE_FILM - TABS_AND_SLIDERS).coerceIn(
                            LEAST_FILM,
                            FILM_ALONE,
                        )
                }
            else ->
                max(
                    (free - row - screen / 2).coerceIn(
                        // The three sliders of a tray need this much of a small phone.
                        if (free - THREE_SLIDERS >= free * 0.57f) THREE_SLIDERS - row else 64.dp,
                        if (tight) 132.dp else 144.dp,
                    ),
                    min(spare, FILM_AND_LANES),
                )
        }
    val pane =
        when {
            !beside -> 0.dp
            tallOnTablet -> width - column
            else -> pane(width, height)
        }
    /** What the pane beside the picture has under its film once nothing moves. */
    val underFilm = height - header - timeline - ABOVE_FILM
    private val bench = timeline + row + under
    /** A tray covers the timeline too, unless the room under it is enough for the tray. */
    val coversTimeline =
        under == 0.dp ||
            reading ||
            size == StudioTraySize.TEXT && row + under < TEXT_AT_LEAST * fontScale
    val bottom =
        when {
            full -> 0.dp
            beside -> if (filmBesidePicture) 0.dp else timeline
            !coversTimeline -> bench
            size == StudioTraySize.TALL -> max(bench, free - screen / 2)
            size == StudioTraySize.TEXT ->
                max(
                    max(bench, free - screen / 2),
                    max(
                        min(free - needed, height * 0.6f),
                        min(TEXT_AT_LEAST * fontScale, free * 0.55f),
                    ),
                )
            reading ->
                max(
                    max(bench.takeIf { under > 0.dp } ?: 0.dp, min(free - needed, height * 0.6f)),
                    free * if (crowded) 0.72f else if (tight) 0.61f else 0.56f,
                )
            else -> bench
        }
    /** How high a tray stands once nothing moves. */
    val tray =
        if (beside)
            height - header - if (filmBesidePicture) timeline + ABOVE_FILM else timeline + transport
        else bottom - if (coversTimeline) 0.dp else timeline
    val picture = height - bottom - transport - if (beside) 0.dp else header

    companion object {
        private fun beside(width: Dp, height: Dp, full: Boolean) =
            !full && width >= WIDE && (height < 500.dp || width >= 840.dp)

        /** On a tablet every tool stands in the row at once. */
        private fun pane(width: Dp, height: Dp) =
            (width * 0.455f).coerceIn(300.dp, if (height < SHORT) 440.dp else 480.dp)

        /** How wide the header and the tools are, whatever is open in them. */
        fun tools(width: Dp, height: Dp, full: Boolean): Dp =
            if (beside(width, height, full)) pane(width, height) else width

        private val WIDE = 560.dp
        private val SHORT = 600.dp
        private val NARROWEST_PANE = 440.dp

        /** The film and its ruler, without a lane. */
        val FILM_ALONE = 96.dp
        val LEAST_FILM = 80.dp
        private val TABS_AND_SLIDERS = 194.dp
        val ABOVE_FILM = 8.dp
        private val FILM_WITH_LANES = 168.dp
        private val FILM_AND_LANES = 188.dp
        private val SHORTEST_TIMELINE = 150.dp
        private val THREE_SLIDERS = 196.dp
        private val AIR = 8.dp
        private val UNDER = 208.dp
        private val LEAST_UNDER = 150.dp
        private val TEXT_AT_LEAST = 162.dp
    }
}
