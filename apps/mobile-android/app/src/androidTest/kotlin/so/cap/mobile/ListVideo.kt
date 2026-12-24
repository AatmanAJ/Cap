package so.cap.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import java.io.File
import kotlin.random.Random
import so.cap.kit.StudioRect
import so.cap.mobile.features.studio.Picture
import so.cap.mobile.features.studio.PictureFormat

internal const val LIST_WIDTH = 540
internal const val LIST_HEIGHT = 1080
internal const val LIST_ROW = 90

/** Rows of a contacts screen: a face, a name and a phone number. */
internal fun drawList(into: Bitmap, random: Random) {
    val canvas = Canvas(into)
    canvas.drawColor(Color.WHITE)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    for (top in 0 until into.height step LIST_ROW) {
        paint.color = Color.rgb(random.nextInt(200), random.nextInt(200), random.nextInt(200))
        canvas.drawCircle(60f, top + LIST_ROW / 2f, 28f, paint)
        paint.color = Color.BLACK
        paint.textSize = 30f
        canvas.drawText("Person ${random.nextInt(100, 999)}", 120f, top + 40f, paint)
        paint.color = Color.DKGRAY
        paint.textSize = 24f
        canvas.drawText("0${random.nextLong(7_000_000_000, 7_999_999_999)}", 120f, top + 74f, paint)
    }
}

/** Another page altogether: a picture, a heading and lines of text. */
private fun drawArticle(into: Bitmap, random: Random) {
    val canvas = Canvas(into)
    canvas.drawColor(Color.rgb(24, 28, 40))
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    repeat(40) {
        paint.color = Color.rgb(random.nextInt(255), random.nextInt(255), random.nextInt(255))
        canvas.drawCircle(random.nextFloat() * into.width, random.nextFloat() * 380f, 50f, paint)
    }
    paint.color = Color.WHITE
    paint.textSize = 52f
    canvas.drawText("Seven quiet walks", 40f, 470f, paint)
    paint.textSize = 27f
    for (line in 0 until 14) {
        val words = List(6) { ('a' + random.nextInt(26)).toString().repeat(random.nextInt(2, 8)) }
        canvas.drawText(words.joinToString(" "), 40f, 540f + line * 39f, paint)
    }
}

/**
 * A recording of a list [rows] long, [scroll] pixels up at each second of it. When [elsewhere] it
 * shows another page.
 */
internal fun listVideo(
    out: File,
    rows: Int,
    seconds: Int,
    elsewhere: (Double) -> Boolean = { false },
    scroll: (Double) -> Int,
) {
    val page = createBitmap(LIST_WIDTH, rows * LIST_ROW).also { drawList(it, Random(3)) }
    val times = List(seconds * 30) { it * 1_000_000L / 30 }
    val article = createBitmap(LIST_WIDTH, LIST_HEIGHT).also { drawArticle(it, Random(5)) }
    var picture: Picture? = null
    var other: Picture? = null
    drawnVideo(
        out,
        PictureFormat(LIST_WIDTH, LIST_HEIGHT, 8_000_000, 30),
        times,
        seconds * 1_000_000L,
    ) { canvas, frame ->
        val time = times[frame] / 1_000_000.0
        if (elsewhere(time)) {
            val shown = other ?: canvas.upload(article).also { other = it }
            val whole = StudioRect(0.0, 0.0, LIST_WIDTH.toDouble(), LIST_HEIGHT.toDouble())
            canvas.draw(shown, whole, opaque = true)
            return@drawnVideo
        }
        val shown = picture ?: canvas.upload(page).also { picture = it }
        val top = -scroll(time).toDouble()
        val at = StudioRect(0.0, top, page.width.toDouble(), page.height.toDouble())
        canvas.draw(shown, at, opaque = true)
    }
}
