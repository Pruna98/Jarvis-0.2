package com.example.jarvis

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class VisualCaptureTest {

    @Test
    fun captureRunningAppScreens() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: error("Launcher activity not found")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        instrumentation.startActivitySync(launchIntent)
        device.waitForIdle(5_000)

        // Dismiss first-run permission guidance without granting permissions in the test.
        device.findObject(By.text("Позже"))?.click()
        assertTrue("Home screen did not become ready", device.wait(Until.hasObject(By.textContains("Голосовой сервис")), 15_000))

        val captureDirectory = File(context.getExternalFilesDir(null) ?: context.filesDir, "visual-captures")
        captureDirectory.mkdirs()
        val width = device.displayWidth
        val height = device.displayHeight

        SystemClock.sleep(7_000) // allow the GLB model to load
        assertTrue("Could not capture home screen", device.takeScreenshot(File(captureDirectory, "home.png")))

        // Home is page 1; swipe right to page 0 (statistics).
        device.swipe(width / 5, height / 2, width * 4 / 5, height / 2, 24)
        assertTrue("Statistics page did not open", device.wait(Until.hasObject(By.text("Статистика")), 10_000))
        SystemClock.sleep(3_000)
        assertTrue("Could not capture statistics screen", device.takeScreenshot(File(captureDirectory, "statistics.png")))

        // Swipe left through home to page 2 (analytics).
        device.swipe(width * 4 / 5, height / 2, width / 5, height / 2, 24)
        device.waitForIdle()
        device.swipe(width * 4 / 5, height / 2, width / 5, height / 2, 24)
        assertTrue("Analytics page did not open", device.wait(Until.hasObject(By.text("Аналитика")), 10_000))
        SystemClock.sleep(3_000)
        assertTrue("Could not capture analytics screen", device.takeScreenshot(File(captureDirectory, "analytics.png")))

        // Return to home and open the real archive browser.
        device.swipe(width / 5, height / 2, width * 4 / 5, height / 2, 24)
        device.waitForIdle()
        device.findObject(By.textContains("АРХИВ"))?.click()
        assertTrue("Archive timeline did not open", device.wait(Until.hasObject(By.text("СОБЫТИЯ ДНЯ")), 10_000))
        SystemClock.sleep(3_000)
        assertTrue("Could not capture archive screen", device.takeScreenshot(File(captureDirectory, "archive.png")))
    }
}
