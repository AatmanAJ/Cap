package so.cap.mobile.services

import org.junit.Assert.assertEquals
import org.junit.Test
import so.cap.kit.OverlayBounds

class WidgetShapeTest {
    @Test
    fun aSingleCellIsOneButton() {
        assertEquals(WidgetLayout.Button, widgetShape(57f, 90f).layout)
        assertEquals(WidgetLayout.Button, widgetShape(140f, 90f).layout)
    }

    @Test
    fun aNarrowTallWidgetStacksTheThreeStarts() {
        assertEquals(WidgetShape(WidgetLayout.Column, starts = 3), widgetShape(150f, 200f))
    }

    @Test
    fun aRowDropsTheThirdStartAndTheDetailBeforeItSqueezesThem() {
        assertEquals(WidgetShape(WidgetLayout.Row, starts = 2), widgetShape(220f, 50f))
        assertEquals(
            WidgetShape(WidgetLayout.Row, starts = 3, details = true),
            widgetShape(340f, 90f),
        )
    }

    @Test
    fun aTallerWidgetShowsOnlyWholeRowsAndNeverMoreThanFive() {
        assertEquals(1, widgetShape(340f, 140f).caps)
        assertEquals(2, widgetShape(340f, 190f).caps)
        assertEquals(2, widgetShape(340f, 230f).caps)
        assertEquals(5, widgetShape(340f, 900f).caps)
    }

    @Test
    fun everyButtonFindsTheSameWidgetAroundIt() {
        val row = OverlayBounds(40, 200, 740, 360)
        for (index in 0..2) {
            val left = 56 + index * 228
            val button = OverlayBounds(left, 216, left + 212, 344)
            assertEquals(row, StartPlace(WidgetLayout.Row, index, 3, 80).widget(button, 2f))
            assertEquals(
                row.copy(bottom = 640),
                StartPlace(WidgetLayout.Recents, index, 3, 220).widget(button, 2f),
            )
        }
        val column = OverlayBounds(40, 200, 340, 600)
        for (index in 0..2) {
            val top = 216 + index * 128
            val button = OverlayBounds(56, top, 324, top + 112)
            assertEquals(column, StartPlace(WidgetLayout.Column, index, 3, 200).widget(button, 2f))
        }
        val cell = OverlayBounds(10, 20, 100, 110)
        assertEquals(cell, StartPlace(WidgetLayout.Button, 0, 1, 0).widget(cell, 2f))
    }
}
