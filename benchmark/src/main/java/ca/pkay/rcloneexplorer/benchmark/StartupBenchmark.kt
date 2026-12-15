package ca.pkay.rcloneexplorer.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun coldStartup() =
        benchmarkRule.measureRepeated(
            packageName = BenchmarkFixtures.PACKAGE_NAME,
            metrics = listOf(StartupTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Last)),
            iterations = 5,
            startupMode = StartupMode.COLD,
            compilationMode = CompilationMode.Partial(),
            setupBlock = {
                // Runs before Macrobenchmark kills the process and drops shader/page caches
                // for cold startup, so it validates provisioning and launch destination
                // without warming the measured process.
                verifyLaunchDestination()
            },
        ) {
            pressHome()
            startActivityAndWait()
        }

    @Test
    fun warmStartup() =
        benchmarkRule.measureRepeated(
            packageName = BenchmarkFixtures.PACKAGE_NAME,
            metrics = listOf(StartupTimingMetric()),
            iterations = 5,
            startupMode = StartupMode.WARM,
            compilationMode = CompilationMode.Partial(),
            setupBlock = { verifyLaunchDestination() },
        ) {
            pressHome()
            startActivityAndWait()
        }

    private fun MacrobenchmarkScope.verifyLaunchDestination() {
        pressHome()
        startActivityAndWait()
        BenchmarkFixtures.verifyMainScreen(device)
        pressHome()
    }
}
