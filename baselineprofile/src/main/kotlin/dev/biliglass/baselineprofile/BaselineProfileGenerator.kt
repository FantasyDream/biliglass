package dev.biliglass.baselineprofile

import android.content.Intent
import android.net.Uri
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records the code cold start, feed scrolling, tab switching and opening a video run, from which
 * the app's baseline profile is made. Runs on a connected device with
 * `./gradlew :app:generateBaselineProfile`; the generated package is `dev.biliglass.bp` so it is
 * installed beside the regular app.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun startup() = rule.collect(packageName = TARGET_PACKAGE, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
    }

    @Test
    fun generate() = rule.collect(packageName = TARGET_PACKAGE, includeInStartupProfile = false) {
        pressHome()
        startActivityAndWait()
        waitForFeed()
        flingFeed()

        device.findObject(By.res(TAB_DYNAMICS))?.click()
        device.waitForIdle()
        device.findObject(By.res(TAB_HOME))?.click()
        waitForFeed()

        openLink(DEEP_LINK)
        check(device.wait(Until.hasObject(By.res(VIDEO_DETAIL)), LOAD_TIMEOUT)) {
            "video_detail did not appear within ${LOAD_TIMEOUT}ms"
        }
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()

        repeat(FLINGS) { fling(Direction.UP) }
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.openLink(link: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(TARGET_PACKAGE)
        startActivityAndWait(intent)
    }

    private fun MacrobenchmarkScope.waitForFeed() {
        check(device.wait(Until.hasObject(By.res(HOME_FEED)), LOAD_TIMEOUT)) {
            "home_feed did not appear within ${LOAD_TIMEOUT}ms"
        }
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.flingFeed() {
        repeat(FLINGS) { fling(Direction.DOWN) }
        repeat(FLINGS) { fling(Direction.UP) }
    }

    private fun MacrobenchmarkScope.fling(direction: Direction) {
        repeat(ATTEMPTS) {
            try {
                val list: UiObject2 = device.findObject(By.res(HOME_FEED)) ?: return
                list.setGestureMargin(device.displayWidth / 5)
                list.fling(direction)
                device.waitForIdle()
                return
            } catch (_: StaleObjectException) {
                device.waitForIdle()
            }
        }
    }

    private companion object {
        const val TARGET_PACKAGE = "dev.biliglass.bp"
        const val HOME_FEED = "home_feed"
        const val TAB_HOME = "tab_home"
        const val TAB_DYNAMICS = "tab_dynamics"
        const val VIDEO_DETAIL = "video_detail"
        const val DEEP_LINK = "bilibili://video/BV1xx411c7mD?p=2&t=90"
        const val FLINGS = 3
        const val ATTEMPTS = 3
        const val LOAD_TIMEOUT = 10_000L
    }
}
