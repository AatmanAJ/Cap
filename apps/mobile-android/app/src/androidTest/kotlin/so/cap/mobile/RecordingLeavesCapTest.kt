package so.cap.mobile

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.Settings
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.core.graphics.get
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.io.RandomAccessFile
import java.util.regex.Pattern
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import so.cap.media.TrackFile
import so.cap.mobile.services.ScreenRecordingService
import so.cap.mobile.services.ScreenRecordingState
import so.cap.mobile.services.StudioRecordingService
import so.cap.mobile.services.StudioRecordingState

/** A film of the whole screen, started inside Cap over a blue page, opens on the blue page. */
@RunWith(AndroidJUnit4::class)
class RecordingLeavesCapTest {
    @get:Rule(order = FreshAppState.OUTERMOST) val fresh = FreshAppState()
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val test = TestName()

    private val app = ApplicationProvider.getApplicationContext<CapApplication>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val relay =
        FixtureRelay(
            InstrumentationRegistry.getArguments().getString("capFixtureUrl")
                ?: "http://localhost:4310"
        )
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun openCapOverABluePage() {
        val automation = instrumentation.uiAutomation
        automation.grantRuntimePermission(app.packageName, Manifest.permission.CAMERA)
        automation.grantRuntimePermission(app.packageName, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            automation.grantRuntimePermission(
                app.packageName,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }
        relay.createsRecordings = true
        app.services.studioProjects.removeAll()
        // The controls float where the blue is measured once there is a camera with them.
        app.services.settings.setRecordingCameraOn(false)
        val tests = instrumentation.context
        app.startActivity(
            Intent()
                .setClassName(tests.packageName, BlueActivity::class.java.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        assertTrue(device.wait(Until.hasObject(By.pkg(tests.packageName)), WAIT_MILLIS))
        scenario =
            ActivityScenario.launch(
                Intent(app, MainActivity::class.java)
                    .putExtra(LaunchArguments.API_BASE_URL, relay.origin)
                    .putExtra(
                        LaunchArguments.DEBUG_SESSION,
                        "0f3a5c2e-6b4d-4a7f-9e1c-2d3b4a5c6d7e:user_richie",
                    )
            )
    }

    @After
    fun signOut() {
        ScreenRecordingService.stop(app)
        StudioRecordingService.stop(app)
        await { ScreenRecordingService.current.first { it == ScreenRecordingState.Idle } }
        await {
            StudioRecordingService.current.first {
                it is StudioRecordingState.Idle || it is StudioRecordingState.Saved
            }
        }
        scenario.close()
        device.pressBack()
        relay.close()
        app.services.vault.clear()
        (StudioRecordingService.current.value as? StudioRecordingState.Saved)?.let {
            StudioRecordingService.opened(it.projectId)
        }
        app.services.studioProjects.removeAll()
    }

    @Test
    fun anInstantRecordingWithTheFloatingCountdownOpensOnTheAppBehindCap() {
        recordOverCap(floating = true, countdown = 3)
        startInstant()
        assertOpensOnBlue(instantFilm())
    }

    @Test
    fun anInstantRecordingWithoutFloatingControlsOpensOnTheAppBehindCap() {
        recordOverCap(floating = false, countdown = 3)
        startInstant()
        assertOpensOnBlue(instantFilm())
    }

    @Test
    fun anInstantRecordingWithoutACountdownOpensOnTheAppBehindCap() {
        recordOverCap(floating = true, countdown = 0)
        startInstant()
        assertOpensOnBlue(instantFilm())
    }

    @Test
    fun aStudioRecordingWithTheFloatingCountdownOpensOnTheAppBehindCap() {
        recordOverCap(floating = true, countdown = 3)
        startStudio()
        assertOpensOnBlue(studioFilm())
        assertTheFirstPictureStandsForIt()
    }

    @Test
    fun aStudioRecordingWithoutFloatingControlsOpensOnTheAppBehindCap() {
        recordOverCap(floating = false, countdown = 3)
        startStudio()
        assertOpensOnBlue(studioFilm())
        assertTheFirstPictureStandsForIt()
    }

    @Test
    fun aStudioRecordingWithoutACountdownOpensOnTheAppBehindCap() {
        recordOverCap(floating = false, countdown = 0)
        startStudio()
        assertOpensOnBlue(studioFilm())
        assertTheFirstPictureStandsForIt()
    }

    @Test
    fun comingBackToCapDuringTheFloatingCountdownStays() {
        recordOverCap(floating = true, countdown = 10)
        startInstant()
        await { app.window.shows.first { !it } }
        app.startActivity(
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        await { app.window.shows.first { it } }
        assertTrue(ScreenRecordingService.current.value is ScreenRecordingState.Counting)

        await { ScreenRecordingService.current.first { it is ScreenRecordingState.Recording } }

        assertTrue(app.window.shows.value)
    }

    private fun recordOverCap(floating: Boolean, countdown: Int) {
        app.services.settings.setRecordingCountdownSeconds(countdown)
        if (!floating) return recordWithoutTheOverlay(app)
        instrumentation.uiAutomation
            .executeShellCommand("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow")
            .close()
        compose.waitUntil(WAIT_MILLIS) { Settings.canDrawOverlays(app) }
    }

    private fun startInstant() {
        compose.onNode(hasTestTag("recording-source")).performClick()
        compose.onNode(hasTestTag("source-SCREEN")).performClick()
        start()
    }

    private fun startStudio() {
        compose.onNode(hasContentDescription("Studio Mode")).performClick()
        start()
    }

    private fun start() {
        compose.onNode(hasContentDescription("Start recording")).performClick()
        val allow = device.wait(Until.findObject(By.text(START)), WAIT_MILLIS)
        assertNotNull(allow)
        allow.click()
    }

    private fun instantFilm(): File {
        val first = "segments/video/segment_001.m4s"
        compose.waitUntil(FILM_MILLIS) { relay.stored.containsKey(first) }
        val pieces =
            listOf("segments/video/init.mp4", first).mapIndexed { index, piece ->
                File(app.cacheDir, "leaves-cap-$index.m4s").apply {
                    writeBytes(relay.stored.getValue(piece))
                }
            }
        val film = film()
        film.delete()
        RandomAccessFile(film, "rw").use {
            TrackFile.join(listOf(pieces), it.channel, it.channel)
        }
        return film
    }

    private fun studioFilm(): File {
        await { StudioRecordingService.current.first { it is StudioRecordingState.Recording } }
        val projects = app.services.studioProjects
        val id = projects.directory("").listFiles()!!.single { it.isDirectory }.name
        val screen = projects.screen(id)
        var written = screen.length()
        repeat(3) {
            compose.waitUntil(FILM_MILLIS) { screen.length() > written }
            written = screen.length()
        }
        val film = screen.copyTo(film(), overwrite = true)
        TrackFile.finish(film)
        return film
    }

    private fun assertTheFirstPictureStandsForIt() {
        StudioRecordingService.stop(app)
        val saved = await {
            StudioRecordingService.current.first { it is StudioRecordingState.Saved }
        }
        val project =
            app.services.studioProjects.load((saved as StudioRecordingState.Saved).projectId)
        assertEquals(0.0, checkNotNull(project).recording.cover, 0.0)
    }

    private fun film() = File(app.cacheDir, "leaves-cap-${test.methodName}.mp4")

    private fun assertOpensOnBlue(film: File) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(film.path)
            val count =
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)!!
                    .toInt()
            val pictures = retriever.getFramesAtIndex(0, count.coerceAtMost(FIRST_PICTURES))
            pictures.forEachIndexed { index, picture -> assertBlue(index, picture) }
            assertEquals(count.coerceAtMost(FIRST_PICTURES), pictures.size)
        } finally {
            retriever.release()
        }
    }

    // The middle of the screen, where Cap's dial would be.
    private fun assertBlue(index: Int, picture: Bitmap) {
        for (row in 3..6) for (column in 2..8) {
            val colour = picture[picture.width * column / 10, picture.height * row / 10]
            val blue = Color.blue(colour) > 200 && Color.red(colour) < 60
            if (!blue) {
                File(app.cacheDir, "leaves-cap-$index.png").outputStream().use {
                    picture.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
            assertTrue("Picture $index has ${Integer.toHexString(colour)}", blue)
        }
    }

    private fun <T> await(block: suspend () -> T): T = runBlocking {
        withTimeout(FILM_MILLIS) { block() }
    }

    private companion object {
        const val WAIT_MILLIS = 10_000L
        const val FILM_MILLIS = 30_000L
        const val FIRST_PICTURES = 10
        val START: Pattern =
            Pattern.compile("Start( now| recording)?|Share screen", Pattern.CASE_INSENSITIVE)
    }
}
