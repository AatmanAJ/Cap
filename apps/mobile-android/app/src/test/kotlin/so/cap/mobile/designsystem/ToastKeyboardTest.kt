package so.cap.mobile.designsystem

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ToastKeyboardTest {
    private var height by mutableStateOf(800)
    private var goal by mutableStateOf(800)

    private fun TestScope.toast() = launch {
        untilKeyboardIsDecided({ height > 0 }, { goal < height })
    }
        .also { runCurrent() }

    private fun TestScope.after(millis: Int, change: () -> Unit = {}) {
        advanceTimeBy(millis.milliseconds)
        change()
        Snapshot.sendApplyNotifications()
        runCurrent()
    }

    @Test
    fun aToastWaitsUntilALeavingKeyboardHasGone() = runTest {
        val waits = toast()
        after(60) { goal = 0 }
        after(200) { height = 100 }
        assertTrue(waits.isActive)
        after(50) { height = 0 }
        assertFalse(waits.isActive)
    }

    @Test
    fun aKeyboardThatStaysHoldsNothingUp() = runTest {
        val waits = toast()
        after(100)
        assertTrue(waits.isActive)
        after(100)
        assertFalse(waits.isActive)
    }
}
