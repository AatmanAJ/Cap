package so.cap.mobile.app

import androidx.lifecycle.SavedStateHandle
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import so.cap.kit.CapApi
import so.cap.kit.CredentialSnapshot
import so.cap.mobile.app.ApiServer.Companion.json

@OptIn(ExperimentalCoroutinesApi::class)
class LoomImportWatchTest {
    @get:Rule val folder = TemporaryFolder()

    private var server: ApiServer? = null
    private val rejectedSessions = Channel<CredentialSnapshot>(capacity = 4)

    @After
    fun stopTheServer() {
        server?.close()
    }

    private fun api(upload: String): CapApi {
        val started = ApiServer { json(Samples.statuses("cap_loom" to upload)) }
        server = started
        return CapApi(started.environment, "Cap-Android/test", credentials = { Samples.richie })
    }

    @Test
    fun anImportThatNeverFinishesIsClearedWhenTheChecksRunOut() = runTest {
        val api = api(Samples.processing(40))
        val shown = mutableListOf<LiveState>()
        var cleared = false

        followLoomImport(
            api,
            "cap_loom",
            { state, _ -> shown += state },
            { cleared = true },
            testTimeSource,
        )

        assertEquals(
            LOOM_IMPORT_CHECKS,
            checkNotNull(server).count("POST", "/api/mobile/caps/statuses"),
        )
        assertTrue(shown.all { it.phase == LivePhase.Importing })
        assertTrue(cleared)
    }

    private fun signedIn(): CredentialVault =
        SessionFiles(folder.root).vault().also { it.replace(Samples.richie) }

    private suspend fun TestScope.importBeingWatched(vault: CredentialVault): List<String> {
        val api = api(Samples.processing(40))
        val cleared = mutableListOf<String>()
        val firstCheck = CompletableDeferred<Unit>()
        val watches = LoomImportWatches(backgroundScope, vault) { cleared += it }
        watches.watch("cap_loom") {
            followLoomImport(
                api,
                "cap_loom",
                { state, _ -> if (state.fraction > 0) firstCheck.complete(Unit) },
                { cleared += "cap_loom" },
                testTimeSource,
            )
        }
        firstCheck.await()
        return cleared
    }

    private fun TestScope.model(vault: CredentialVault) =
        AppModel(
            vault,
            CapApi(
                checkNotNull(server).environment,
                "Cap-Android/test",
                credentials = { vault.credentials },
            ),
            backgroundScope,
            rejectedSessions.receiveAsFlow(),
            removeLocalData = {},
            saved = SavedStateHandle(),
        )

    private fun TestScope.assertStoppedAndCleared(cleared: List<String>) {
        advanceTimeBy(1.hours)
        runCurrent()

        assertEquals(1, checkNotNull(server).count("POST", "/api/mobile/caps/statuses"))
        assertEquals(listOf("cap_loom"), cleared)
    }

    @Test
    fun signingOutStopsAnImportWatchAndClearsItsNotification() = runTest {
        val vault = signedIn()
        val cleared = importBeingWatched(vault)
        val model = model(vault)

        checkNotNull(model.signOut()).join()

        assertStoppedAndCleared(cleared)
    }

    @Test
    fun aSessionTheServerRejectsStopsAnImportWatchAndClearsItsNotification() = runTest {
        val vault = signedIn()
        val cleared = importBeingWatched(vault)
        model(vault)

        rejectedSessions.send(Samples.richie)
        runCurrent()

        assertNull(vault.credentials)
        assertStoppedAndCleared(cleared)
    }

    @Test
    fun anotherUserSigningInStopsAnImportWatchButTheSameUserDoesNot() = runTest {
        val vault = signedIn()
        val cleared = importBeingWatched(vault)

        vault.replace(Samples.richie)
        assertTrue(cleared.isEmpty())
        vault.replace(CredentialSnapshot(Samples.richie.apiKey, "user_sam"))

        assertStoppedAndCleared(cleared)
    }

    @Test
    fun aFinishedImportStaysInTheShadeAsDone() = runTest {
        val api = api(Samples.upload("complete"))
        val shown = mutableListOf<LiveState>()
        var cleared = false

        followLoomImport(
            api,
            "cap_loom",
            { state, _ -> shown += state },
            { cleared = true },
            testTimeSource,
        )

        assertEquals(1, checkNotNull(server).count("POST", "/api/mobile/caps/statuses"))
        assertEquals(LivePhase.Done, shown.last().phase)
        assertFalse(cleared)
    }
}
