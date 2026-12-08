package com.example.jarvis

import android.app.Instrumentation
import android.content.Intent
import android.os.ParcelFileDescriptor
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

            // First confirm that Android actually brought the target app to the foreground.
            // A missing text node alone must not hide an activity-launch/crash failure.
            var appVisible = device.wait(
                Until.hasObject(By.pkg(context.packageName)),
                30_000
            )
            // A cold Android emulator can show a system ANR dialog for Quickstep
            // while its launcher is initializing. Dismiss with "Wait", then retry
            // the app launch instead of misclassifying the system dialog as an app crash.
            if (!appVisible && device.wait(Until.hasObject(By.text("Wait")), 2_000)) {
                device.findObject(By.text("Wait"))?.click()
                device.waitForIdle(5_000)
                context.startActivity(launchIntent)
                appVisible = device.wait(
                    Until.hasObject(By.pkg(context.packageName)),
                    30_000
                )
            }
            if (!appVisible) {
                val hierarchy = File(captureDirectory, "launch-failure-hierarchy.xml")
                runCatching { device.dumpWindowHierarchy(hierarchy) }
                runCatching {
                    saveLogcat(instrumentation, File(captureDirectory, "launch-failure-logcat.txt"), 2500)
                }
                runCatching { device.takeScreenshot(File(captureDirectory, "launch-failure.png")) }
                error(
                    "Jarvis package did not become visible after launch. " +
                        "currentPackage=${device.currentPackageName}; " +
                        "hierarchy=${hierarchy.absolutePath}"
                )
            }

            // Dismiss first-run permission guidance without granting permissions in the test.
            if (device.wait(Until.hasObject(By.text("Позже")), 10_000)) {
                device.findObject(By.text("Позже"))?.click()
            }
            val homeReady = device.wait(
                Until.hasObject(By.textContains("Голосовой сервис")),
                30_000
            )
            if (!homeReady) {
                runCatching { device.dumpWindowHierarchy(File(captureDirectory, "home-not-ready-hierarchy.xml")) }
                runCatching {
                    saveLogcat(instrumentation, File(captureDirectory, "home-not-ready-logcat.txt"), 3500)
                }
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
            runCatching {
                File(captureDirectory, "device-state.txt").writeText(
                    "package=${device.currentPackageName}\n" +
                        "display=${device.displayWidth}x${device.displayHeight}\n" +
                        "archiveVisible=${device.hasObject(By.textContains("АРХИВ"))}\n" +
                        "archiveTimelineVisible=${device.hasObject(By.text("СОБЫТИЯ ДНЯ"))}\n"
                )
            }
            // Gradle may uninstall the test target immediately after instrumentation
            // finishes. Copy evidence to shared Downloads before that cleanup happens.
            runCatching { copyCapturesToSharedStorage(instrumentation, captureDirectory) }
        }
    }
}

private fun saveLogcat(instrumentation: Instrumentation, destination: File, lineCount: Int) {
    val descriptor = instrumentation.uiAutomation.executeShellCommand(
        "logcat -d -v threadtime -t $lineCount"
    )
    ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
        destination.outputStream().use { output -> input.copyTo(output) }
    }
}

private fun copyCapturesToSharedStorage(instrumentation: Instrumentation, captureDirectory: File) {
    val source = captureDirectory.absolutePath
    val command = "mkdir -p /sdcard/Download/jarvis-visual-captures && " +
        "cp -f $source/* /sdcard/Download/jarvis-visual-captures/ 2>/dev/null || true"
    val descriptor = instrumentation.uiAutomation.executeShellCommand(command)
    ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
}
