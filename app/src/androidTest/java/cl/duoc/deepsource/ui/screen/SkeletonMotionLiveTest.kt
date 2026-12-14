package cl.duoc.deepsource.ui.screen

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.ui.component.SkeletonKind
import cl.duoc.deepsource.ui.component.SkeletonRows
import cl.duoc.deepsource.ui.theme.DeepSourceDarkSurface06
import cl.duoc.deepsource.ui.theme.DeepSourceTheme
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SkeletonMotionLiveTest {
    @Test
    fun rendersDifferentFramesOnlyWithSystemAnimationsEnabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("deepSourceLive") == "true")
        assumeTrue(Build.VERSION.SDK_INT >= 26)
        check(BuildConfig.DEBUG && BuildConfig.AUTH_PROJECT == "demo-deepsource")
        val context = instrumentation.targetContext
        val animate = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0
        // Use Android's real frame clock. Compose's test clock can suppress infinite transitions.
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DeepSourceTheme {
                        Box(Modifier.fillMaxSize().background(DeepSourceDarkSurface06), contentAlignment = Alignment.Center) {
                            SkeletonRows(SkeletonKind.TASK, count = 1)
                        }
                    }
                }
            }
            val first = captureSkeletonFrame(scenario)
            try {
                SystemClock.sleep(510)
                val second = captureSkeletonFrame(scenario)
                try {
                    if (InstrumentationRegistry.getArguments().getString("eftLoadingEvidence") == "true") {
                        val folder = checkNotNull(context.getExternalFilesDir("final-improvements-stage4"))
                        val mode = if (animate) "normal" else "reducido"
                        for ((index, frame) in listOf(first, second).withIndex()) {
                            File(folder, "shimmer-$mode-${index + 1}.png").outputStream().use {
                                frame.compress(Bitmap.CompressFormat.PNG, 100, it)
                            }
                        }
                    }
                    assertEquals("Shimmer should move exactly when system animations are enabled", animate, !first.sameAs(second))
                } finally {
                    second.recycle()
                }
            } finally {
                first.recycle()
            }
        }
    }

    private fun captureSkeletonFrame(scenario: ActivityScenario<ComponentActivity>): Bitmap {
        repeat(30) {
            val frame = captureCenter(scenario)
            if (frame != null && frame.getPixel(0, 0) == DeepSourceDarkSurface06.toArgb()) return frame
            frame?.recycle()
            SystemClock.sleep(100)
        }
        error("The skeleton host did not replace Android's starting window")
    }

    private fun captureCenter(scenario: ActivityScenario<ComponentActivity>): Bitmap? {
        val rendered = CountDownLatch(1)
        var frame: Bitmap? = null
        scenario.onActivity { activity ->
            val view = activity.window.decorView
            val width = view.width * 3 / 4
            val height = view.height / 3
            if (width == 0 || height == 0) {
                rendered.countDown()
                return@onActivity
            }
            val left = (view.width - width) / 2
            val top = (view.height - height) / 2
            val buffer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                PixelCopy.request(activity.window, Rect(left, top, left + width, top + height), buffer, { result ->
                    if (result == PixelCopy.SUCCESS) frame = buffer else buffer.recycle()
                    rendered.countDown()
                }, Handler(Looper.getMainLooper()))
            } catch (_: IllegalArgumentException) {
                buffer.recycle()
                rendered.countDown()
            }
        }
        check(rendered.await(3, TimeUnit.SECONDS)) { "Android did not return the activity frame" }
        return frame
    }
}
