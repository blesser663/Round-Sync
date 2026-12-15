package ca.pkay.rcloneexplorer.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class ScrollingBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @After
    fun removeFixture() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        BenchmarkFixtures.removeScrollFixture(device)
    }

    @Test
    fun localDirectoryScroll() =
        benchmarkRule.measureRepeated(
            packageName = BenchmarkFixtures.PACKAGE_NAME,
            metrics = listOf(FrameTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Last)),
            iterations = 5,
            compilationMode = CompilationMode.Partial(),
            setupBlock = {
                // Setup is outside the measured trace: create a fresh fixture, launch the
                // app, navigate to the fixture directory and verify the list is populated,
                // aligned to the top and scrollable. The measured block performs swipes plus
                // UI idle waits, which are part of the traced protocol.
                BenchmarkFixtures.prepareScrollFixture(device)
                pressHome()
                killProcess()
                startActivityAndWait()
                BenchmarkFixtures.openPopulatedScrollFixture(device)
                BenchmarkFixtures.scrollToTop(device)
                BenchmarkFixtures.verifyScrollFixtureAtTop(device)
            },
        ) {
            repeat(BenchmarkFixtures.SCROLL_SWIPES_PER_MEASUREMENT) {
                BenchmarkFixtures.swipeUp(device)
                device.waitForIdle()
            }
        }
}
