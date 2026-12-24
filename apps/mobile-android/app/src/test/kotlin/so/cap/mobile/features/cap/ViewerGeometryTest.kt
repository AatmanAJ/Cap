package so.cap.mobile.features.cap

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerGeometryTest {
    private fun page(
        width: Float = 400f,
        height: Float = 860f,
        aspect: Float = 16f / 9f,
        timeline: Float = 56f,
        feedWidth: Float = 0f,
    ) =
        ViewerGeometry(
            width = width,
            height = height,
            top = 40f,
            bottom = 24f,
            aspect = aspect,
            bar = 52f,
            timeline = timeline,
            strip = 64f,
            stripInset = 52f,
            stripPictureWidth = 80f,
            stripPictureHeight = 46f,
            room = 208f,
            smallestStage = 132f,
            smallestVideo = 112f,
            feedWidth = feedWidth,
        )

    @Test
    fun aWideVideoFillsThePageFromEdgeToEdge() {
        val page = page()

        assertEquals(400f, page.openPicture().width, 0.01f)
        assertEquals(225f, page.stageHeight, 0.01f)
        assertEquals(92f, page.openPicture().top, 0.01f)
    }

    @Test
    fun aTallVideoLeavesRoomForTheConversation() {
        val page = page(aspect = 9f / 19.5f)

        assertEquals(208f, page.height - page.bottom - page.openHeight, 0.01f)
        assertEquals(page.width / 2f, page.openPicture().center.x, 0.01f)
    }

    @Test
    fun aVeryShortWindowStillShowsAUsableVideo() {
        assertEquals(132f, page(height = 380f).stageHeight, 0.01f)
    }

    @Test
    fun scrollingShrinksTheHeaderToTheStripAndNoFurther() {
        val page = page()

        assertEquals(page.openHeight, page.headerHeight(0f), 0.01f)
        assertEquals(104f, page.headerHeight(1f), 0.01f)
        assertEquals(page.openHeight - 104f, page.range, 0.01f)
    }

    @Test
    fun theStripPictureKeepsTheShapeAndSitsBesideTheBackButton() {
        val wide = page().stripPicture(rightToLeft = false)
        val tall = page(aspect = 0.5f).stripPicture(rightToLeft = false)
        val mirrored = page().stripPicture(rightToLeft = true)

        assertEquals(80f, wide.width, 0.01f)
        assertEquals(72f, wide.center.y, 0.01f)
        assertEquals(23f, tall.width, 0.01f)
        assertEquals(wide.center.x, tall.center.x, 0.01f)
        assertEquals(400f - wide.center.x, mirrored.center.x, 0.01f)
    }

    @Test
    fun aWindowWithRoomPutsTheConversationBesideTheVideo() {
        assertEquals(0f, ViewerGeometry.besideWidth(412f, 915f, 1f), 0.01f)
        assertEquals(0f, ViewerGeometry.besideWidth(600f, 960f, 1f), 0.01f)
        assertTrue(ViewerGeometry.besideWidth(860f, 400f, 1f) > 300f)
        assertEquals(440f, ViewerGeometry.besideWidth(2560f, 1600f, 2f) / 2f, 0.01f)
    }

    @Test
    fun besideTheConversationTheVideoIsCentredAndNeverShrinks() {
        val page = page(width = 1280f, height = 800f, feedWidth = 440f)

        assertTrue(page.isBeside)
        assertFalse(page().isBeside)
        assertEquals(0f, page.range, 0.01f)
        assertEquals(840f, page.openPicture().width, 0.01f)
        assertTrue(page.stageTop > 92f)
        assertTrue(page.stageTop + page.stageHeight + page.timeline <= 776f)
    }

    @Test
    fun theVideoGivesOnlyTheHeightTheConversationIsMissing() {
        val page = page()

        assertEquals(Yielding.Video(0f), page.yieldTo(-300f))
        assertEquals(Yielding.Video(40f), page.yieldTo(40f))
        assertEquals(Yielding.Video(225f - 112f), page.yieldTo(900f))
        assertEquals(Yielding.Strip, page.yieldTo(null))
    }

    @Test
    fun aVideoThatGaveHeightKeepsItsTimelineAndItsPlace() {
        val whole = page()
        val given = whole.copy(given = 60f)

        assertEquals(whole.openHeight - 60f, given.openHeight, 0.01f)
        assertEquals(whole.stageTop, given.stageTop, 0.01f)
        assertEquals(165f, given.openPicture().height, 0.01f)
        assertEquals(200f, given.openPicture().center.x, 0.01f)
        assertEquals(whole.canGive, given.canGive, 0.01f)
    }

    @Test
    fun aVideoThatFillsTheScreenStepsBetweenItsControls() {
        val screen = Rect(0f, 0f, 400f, 860f)
        val room = Rect(0f, 90f, 400f, 760f)
        val tall = 400f / 860f

        assertEquals(screen, ViewerGeometry.besideControls(tall, screen, room, 0f))
        val beside = ViewerGeometry.besideControls(tall, screen, room, 1f)
        assertEquals(90f, beside.top, 0.01f)
        assertEquals(760f, beside.bottom, 0.01f)
        assertEquals(200f, beside.center.x, 0.01f)
        assertEquals(tall, beside.width / beside.height, 0.001f)
    }

    @Test
    fun aVideoWithBarsOfItsOwnStaysWhereItIs() {
        val screen = Rect(0f, 0f, 400f, 860f)
        val room = Rect(0f, 90f, 400f, 760f)

        assertEquals(
            ViewerGeometry.besideControls(16f / 9f, screen, room, 0f),
            ViewerGeometry.besideControls(16f / 9f, screen, room, 1f),
        )
    }
}
