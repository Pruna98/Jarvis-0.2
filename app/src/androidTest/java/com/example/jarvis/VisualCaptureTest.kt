package com.example.jarvis

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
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
        val externalFiles = context.getExternalFilesDir(null)
            ?: error("External app files directory is unavailable; screenshot artifact path cannot be guaranteed")
        val captureDirectory = File(externalFiles, "visual-captures")
        assertTrue("Could not create visual capture directory", captureDirectory.mkdirs() || captureDirectory.isDirectory)
        println("JARVIS_VISUAL_CAPTURE_DIR=${captureDirectory.absolutePath}")

        try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?: error("Launcher activity not found")
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

            // Do not use Instrumentation.startActivitySync here. It waits for the
            // app main looper to become idle; this UI intentionally runs continuous
            // Compose/Filament animation, so the queue may never satisfy that condition.
            // Launch asynchronously and synchronize on observable UI state instead.
            context.startActivity(launchIntent)

            // Check the foreground package directly. By.pkg() depends on a complete
            // accessibility tree; on a cold emulator Quickstep can temporarily return
            // a null root even after ActivityTaskManager has displayed the app.
            fun waitForJarvisForeground(timeoutMs: Long): Boolean {
                val deadline = SystemClock.elapsedRealtime() + timeoutMs
                while (SystemClock.elapsedRealtime() < deadline) {
                    if (device.currentPackageName == context.packageName) return true
                    if (device.wait(Until.hasObject(By.text("Wait")), 250)) {
                        device.findObject(By.text("Wait"))?.click()
                    }
                    SystemClock.sleep(250)
                }
                return device.currentPackageName == context.packageName
            }
            val appVisible = waitForJarvisForeground(60_000)
            if (!appVisible) {
                val hierarchy = File(captureDirectory, "launch-failure-hierarchy.xml")
                runCatching { device.dumpWindowHierarchy(hierarchy) }
                runCatching {
                    saveLogcat(instrumentation, File(captureDirectory, "launch-failure-logcat.txt"), 2500)
                }
                runCatching { device.takeScreenshot(File(captureDirectory, "launch-failure.png")) }
                error(
                    "Jarvis did not become the foreground package after launch. " +
                        "currentPackage=${device.currentPackageName}; " +
                        "hierarchy=${hierarchy.absolutePath}"
                )
            }

            // The "Позже" label is rendered as a non-clickable TextView inside
            // a clickable Compose surface. UiObject2.click() on the label is a no-op;
            // tap the center of the visible label to dismiss the guidance dialog.
            if (device.wait(Until.hasObject(By.text("Позже")), 10_000)) {
                val laterLabel = device.findObject(By.text("Позже"))
                val bounds = laterLabel.visibleBounds
                assertTrue(
                    "Could not tap the first-run guidance dismissal",
                    device.click(bounds.centerX(), bounds.centerY())
                )
                assertTrue(
                    "First-run guidance dialog did not close",
                    device.wait(Until.gone(By.text("Позже")), 5_000)
                )
            }
            // The dashboard's initial page is Home (pager page 1). The archive
            // entry is a stable visible marker there; voice-service status is on
            // the separate status page and must not be used as the home-ready gate.
            val homeReady = device.wait(
                Until.hasObject(By.textContains("АРХИВ")),
                30_000
            )
            if (!homeReady) {
                runCatching { device.dumpWindowHierarchy(File(captureDirectory, "home-not-ready-hierarchy.xml")) }
                runCatching { device.takeScreenshot(File(captureDirectory, "home-not-ready.png")) }
                error(
                    "Jarvis activity is visible but expected home text is absent. " +
                        "currentPackage=${device.currentPackageName}"
                )
            }

            val width = device.displayWidth
            val height = device.displayHeight
            SystemClock.sleep(7_000) // allow the GLB model to load
            assertTrue("Could not capture home screen", device.takeScreenshot(File(captureDirectory, "home.png")))

            // Home is page 1; swipe right to page 0 (statistics).
            assertTrue("Could not swipe to statistics", device.swipe(width / 5, height / 2, width * 4 / 5, height / 2, 24))
            assertTrue("Statistics page did not open", device.wait(Until.hasObject(By.text("Статистика")), 10_000))
            SystemClock.sleep(3_000)
            assertTrue("Could not capture statistics screen", device.takeScreenshot(File(captureDirectory, "statistics.png")))

            // Swipe left through home to page 2 (analytics).
            assertTrue("Could not return from statistics to home", device.swipe(width * 4 / 5, height / 2, width / 5, height / 2, 24))
            assertTrue("Home page did not return after statistics", device.wait(Until.hasObject(By.textContains("АРХИВ")), 10_000))
            assertTrue("Could not swipe from home to analytics", device.swipe(width * 4 / 5, height / 2, width / 5, height / 2, 24))
            assertTrue("Analytics page did not open", device.wait(Until.hasObject(By.text("Аналитика")), 10_000))
            SystemClock.sleep(3_000)
            assertTrue("Could not capture analytics screen", device.takeScreenshot(File(captureDirectory, "analytics.png")))

            // Return to home and prove that the archive entry exists before clicking it.
            assertTrue("Could not return from analytics to home", device.swipe(width / 5, height / 2, width * 4 / 5, height / 2, 24))
            assertTrue(
                "Home/archive entry was not visible after returning from analytics",
                device.wait(Until.hasObject(By.textContains("АРХИВ")), 10_000)
            )
            val archiveEntry = device.findObject(By.textContains("АРХИВ"))
            assertNotNull("Archive entry was not found in the accessibility hierarchy", archiveEntry)
            archiveEntry!!.click()
            assertTrue(
                "Archive timeline did not open after clicking the visible archive entry",
                device.wait(Until.hasObject(By.text("СОБЫТИЯ ДНЯ")), 15_000)
            )
            SystemClock.sleep(3_000)
            assertTrue("Could not capture archive screen", device.takeScreenshot(File(captureDirectory, "archive.png")))
        } finally {
            // Preserve evidence even when an assertion fails.
            runCatching { device.takeScreenshot(File(captureDirectory, "failure.png")) }
            runCatching { device.dumpWindowHierarchy(File(captureDirectory, "window-hierarchy.xml")) }

        }
    }
}

