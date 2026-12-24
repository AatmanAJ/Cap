package so.cap.mobile.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import so.cap.mobile.baselineprofile.Journeys.awaitLibrary
import so.cap.mobile.baselineprofile.Journeys.dragShareSheet
import so.cap.mobile.baselineprofile.Journeys.find
import so.cap.mobile.baselineprofile.Journeys.freshHome
import so.cap.mobile.baselineprofile.Journeys.holdFirstCap
import so.cap.mobile.baselineprofile.Journeys.openAnalytics
import so.cap.mobile.baselineprofile.Journeys.openCapEditor
import so.cap.mobile.baselineprofile.Journeys.openFirstCap
import so.cap.mobile.baselineprofile.Journeys.openScreenshotEditor
import so.cap.mobile.baselineprofile.Journeys.openSettings
import so.cap.mobile.baselineprofile.Journeys.openSettingsPages
import so.cap.mobile.baselineprofile.Journeys.resumeStudio
import so.cap.mobile.baselineprofile.Journeys.returnHome
import so.cap.mobile.baselineprofile.Journeys.scrollLibrary
import so.cap.mobile.baselineprofile.Journeys.switchModes
import so.cap.mobile.baselineprofile.Journeys.tapDelete
import so.cap.mobile.baselineprofile.Journeys.tapUndo
import so.cap.mobile.baselineprofile.Journeys.tapLibrary
import so.cap.mobile.baselineprofile.Journeys.tapShare
import so.cap.mobile.baselineprofile.Journeys.tapSignOut

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test
    fun startup() =
        rule.collect(packageName = Journeys.target, includeInStartupProfile = true) { freshHome() }

    @Test
    fun journeys() =
        rule.collect(packageName = Journeys.target, maxIterations = 4) {
            freshHome()
            switchModes()
            tapLibrary()
            awaitLibrary()
            scrollLibrary()
            returnHome()
            tapLibrary()
            awaitLibrary()
            holdFirstCap()
            tapDelete()
            tapUndo()
            openFirstCap()
            tapShare()
            dragShareSheet()
            openCapEditor()
            returnHome()
            openSettings()
            tapSignOut()
            find(listOf(By.res("confirm-leave")))
            device.waitForIdle()
            returnHome()
            openSettingsPages()
            returnHome()
            openAnalytics()
            returnHome()
            openScreenshotEditor()
            returnHome()
            resumeStudio()
            returnHome()
        }
}
