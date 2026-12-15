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
class DirectoryLoadBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @After
    fun removeFixture() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        BenchmarkFixtures.removeScrollFixture(device)
    }

    @Test
    fun localDirectoryLoad() =
        benchmarkRule.measureRepeated(
            packageName = BenchmarkFixtures.PACKAGE_NAME,
            metrics = listOf(FrameTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Last)),
            iterations = 5,
            compilationMode = CompilationMode.Partial(),
            setupBlock = {
                // Setup creates and verifies the fixture, restarts the app and navigates to
                // Download where the fixture directory is asserted to be listed. The measured
                // block clicks that directory and includes the wait/assertion protocol for its
                // verified sorted rows; those waits overlap the trace.
                BenchmarkFixtures.prepareScrollFixture(device)
                pressHome()
                killProcess()
                startActivityAndWait()
                BenchmarkFixtures.openLocalDownloadDirectory(device)
            },
        ) {
            BenchmarkFixtures.openScrollFixtureDirectory(device)
        }
}
