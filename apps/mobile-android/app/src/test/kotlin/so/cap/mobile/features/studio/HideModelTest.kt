package so.cap.mobile.features.studio

import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import so.cap.kit.HideBox
import so.cap.kit.HideFrames
import so.cap.kit.HideLoss
import so.cap.kit.HideStyle
import so.cap.kit.LumaFrame
import so.cap.kit.Rgb
import so.cap.kit.StudioProject
import so.cap.kit.StudioRecording
import so.cap.kit.StudioTrack
import so.cap.kit.changingHidden

class HideModelTest {
    private val box = HideBox(0.25, 0.5, 0.5, 0.1)
    private var unreadable = false
    private var speed = 1
    private var change: (Int, ByteArray) -> ByteArray = { _, luma -> luma }
    private lateinit var editor: StudioEditorModel

    /** Two seconds of a page that moves up by [speed] pixels in every frame. */
    private val scrolling = HideFrames { from, to, backwards, each ->
        if (unreadable) throw IOException("gone")
        val page = Random(4).nextBytes(WIDTH * (HEIGHT + FRAMES))
        val frames =
            List(FRAMES) { index ->
                val top = index * speed
                LumaFrame(
                    index / 30.0,
                    WIDTH,
                    HEIGHT,
                    change(index, page.copyOfRange(top * WIDTH, (top + HEIGHT) * WIDTH)),
                )
            }
        val wanted = frames.filter { it.time > from - 0.02 && it.time < to + 0.02 }
        for (frame in if (backwards) wanted.reversed() else wanted) if (!each(frame)) break
    }

    private fun hiding(test: suspend CoroutineScope.(HideModel) -> Unit) = runBlocking {
        val project =
            StudioProject(
                id = "p",
                title = "Studio Recording",
                createdAt = 0,
                recording = StudioRecording(DURATION, StudioTrack(1080, 2340)),
            )
        editor = StudioEditorModel(project, this) {}
        editor.choose(StudioEditorModel.Tool.HIDE)
        test(HideModel(editor, scrolling, this))
    }

    @Test
    fun aDrawnBoxIsPickedFollowedAndUndoneInOneStep() = hiding { hide ->
        hide.draw(HideBox(0.25, 0.5, 0.1, 0.02))
        hide.draw(box)
        hide.finish()
        hide.followed()
        val area = hide.areas.single()
        assertEquals(area, hide.current)
        assertFalse(area.needsFollowing)
        assertEquals(box.y - 1.0 * (FRAMES - 1) / HEIGHT, area.boxAt(DURATION).y, 0.02)
        assertNull(editor.hideHints.following)
        editor.undo()
        assertTrue(hide.areas.isEmpty())
        assertNull(hide.current)
        assertFalse(editor.canUndo)
    }

    @Test
    fun whatShowedBeforeTheBoxWasDrawnIsHiddenTooInTheSameStep() = hiding { hide ->
        editor.seek(1.5)
        hide.hide(box)
        hide.followed()
        val area = hide.areas.single()
        assertEquals(0.0, area.start, 0.0)
        assertEquals(box.y + 1.5 * 30 / HEIGHT, area.boxAt(0.0).y, 0.02)
        editor.undo()
        assertFalse(editor.canUndo)
    }

    @Test
    fun aCoverEndsWhereAnotherPageBegins() = hiding { hide ->
        change = { frame, luma -> if (frame >= 40) Random(9).nextBytes(luma.size) else luma }
        hide.hide(box)
        hide.followed()
        val area = hide.areas.single()
        assertEquals(40 / 30.0, area.end, 0.01)
        assertNull(hide.doubt)
        assertNull(area.coverOver(1.5, 1.5))
    }

    @Test
    fun aPlaceWhereItGotLostIsBroughtUpUntilSomebodyLooked() = hiding { hide ->
        speed = 0
        change = ::covered
        hide.hide(box)
        hide.followed()
        val area = hide.areas.single()
        val lost = hide.doubt as HideDoubt.At
        assertEquals(20 / 30.0, lost.time, 0.1)
        assertEquals(lost, editor.firstUnchecked)

        editor.closePanel()
        editor.check(lost)
        assertEquals(area, hide.current)
        assertEquals(HideDoubt.Here(area.id, before = false), hide.doubt)
        hide.looked(area.id)
        assertNull(editor.firstUnchecked)
        assertEquals(HideDoubt.Here(area.id, before = false), hide.doubt)
        editor.seek(0.0)
        assertNull(hide.doubt)
        assertTrue(hide.areas.single().matches(area))
    }

    @Test
    fun aCoverCanBeEndedWhereItGotLost() = hiding { hide ->
        speed = 0
        change = ::covered
        hide.hide(box)
        hide.followed()
        editor.check(hide.doubt as HideDoubt.At)
        val id = hide.areas.single().id
        hide.leaveOutLoss(id)
        hide.followed()
        val area = hide.areas.single()
        assertTrue(area.endChosen)
        assertEquals(20 / 30.0, area.end, 0.1)
        assertNull(area.coverOver(1.0, 1.0))
        assertNull(hide.doubt)
        assertNull(editor.firstUnchecked)
    }

    @Test
    fun aCoverCanStartAfterItWasLostOnTheWayBack() = hiding { hide ->
        editor.seek(1.6)
        hide.hide(box)
        hide.followed()
        val id = hide.areas.single().id
        editor.change(
            editor.project.changingHidden(id) { it.copy(lost = listOf(HideLoss(0.0, 1.3))) }
        )
        editor.check(hide.doubt as HideDoubt.At)
        assertEquals(HideDoubt.Here(id, before = true), hide.doubt)
        hide.leaveOutLoss(id)
        val area = hide.areas.single()
        assertTrue(area.startChosen)
        assertEquals(1.3, area.start, 0.01)
        assertEquals(DURATION, area.end, 0.0)
        assertNull(editor.firstUnchecked)
    }

    /** From the 20th frame on something else is where the box was, on the same page. */
    private fun covered(frame: Int, luma: ByteArray): ByteArray {
        if (frame < 20) return luma
        val other = Random(12).nextBytes(luma.size)
        return ByteArray(luma.size) { if (it / WIDTH in 20..130) other[it] else luma[it] }
    }

    @Test
    fun movingABoxWhileItIsFollowedStartsAgainFromTheNewPlace() = hiding { hide ->
        hide.hide(box)
        val id = hide.areas.single().id
        hide.move(id, box.copy(y = 0.3))
        val waiting = checkNotNull(editor.hideHints.following)
        assertEquals(0.0, waiting.range.end - waiting.range.start, 0.0)
        hide.move(id, box.copy(y = 0.3))
        assertSame(waiting, editor.hideHints.following)
        hide.finish()
        hide.followed()
        assertEquals(0.3, hide.areas.single().boxAt(0.0).y, 0.001)
        assertEquals(0.3 - 1.0 * (FRAMES - 1) / HEIGHT, hide.areas.single().boxAt(DURATION).y, 0.02)
    }

    @Test
    fun aRecordingThatCannotBeReadKeepsTheBoxWhereItWasDrawnAndSaysSo() = hiding { hide ->
        unreadable = true
        hide.hide(box)
        hide.followed()
        val area = hide.areas.single()
        assertTrue(hide.couldNotFollow(area))
        assertEquals(box, area.boxAt(DURATION))
    }

    @Test
    fun theNextBoxLooksLikeTheLastOne() = hiding { hide ->
        hide.hide(box)
        val first = hide.areas.single().id
        hide.restyle(first, HideStyle.SOLID)
        hide.recolour(first, Rgb(255, 255, 255))
        hide.hide(box.copy(y = 0.1))
        hide.followed()
        val second = hide.areas.last()
        assertEquals(HideStyle.SOLID, second.style)
        assertEquals(Rgb(255, 255, 255), second.color)
        hide.remove(first)
        assertEquals(listOf(second.id), hide.areas.map { it.id })
        assertNull(hide.current)
    }

    @Test
    fun pickingAnAreaOnTheTimelineOpensHideAndClosingItPutsItDown() = hiding { hide ->
        hide.hide(box)
        hide.followed()
        editor.closePanel()
        assertEquals(TimelineSelection.Nothing, editor.selection)
        editor.select(TimelineSelection.Hidden(0))
        assertEquals(StudioEditorModel.Tool.HIDE, editor.tool)
        assertEquals(hide.areas.single(), hide.current)
        editor.select(TimelineSelection.Clip(0))
        assertNull(editor.tool)
        assertNull(hide.current)
    }

    private companion object {
        const val WIDTH = 90
        const val HEIGHT = 200
        const val FRAMES = 60
        const val DURATION = 2.0
    }
}
