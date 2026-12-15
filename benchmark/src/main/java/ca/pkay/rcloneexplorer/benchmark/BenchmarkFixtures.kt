package ca.pkay.rcloneexplorer.benchmark

import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

/**
 * Deterministic device fixtures and readiness checks for macrobenchmarks.
 *
 * Benchmarks require a provisioned device/emulator: onboarding must be completed and
 * storage access granted so the local storage alias is visible on the main screen.
 * Fixture creation, app launch and navigation belong in `setupBlock`; the measured
 * block should only exercise the interaction being measured.
 */
@Suppress("TooManyFunctions")
internal object BenchmarkFixtures {
    const val PACKAGE_NAME = "de.felixnuesse.extract"
    const val LOCAL_STORAGE_LABEL = "Internal shared storage"
    const val DOWNLOAD_LABEL = "Download"

    // Leading digit keeps the fixture directory at the top of the default alpha-sorted
    // Download folder, so navigation does not depend on the device's existing files.
    const val SCROLL_FIXTURE_DIR = "0-roundsync-scroll-fixture"
    const val SCROLL_FIXTURE_COUNT = 48
    const val MIN_VISIBLE_SCROLL_ITEMS = 3
    const val SCROLL_SWIPE_STEPS = 100
    const val SCROLL_SWIPES_PER_MEASUREMENT = 3

    private const val UI_TIMEOUT_MS = 20_000L
    private const val SCROLL_TIMEOUT_MS = 5_000L
    private const val MAX_RESET_SWIPES = 16
    private const val DOWNLOAD_PATH = "/sdcard/Download"

    fun scrollFixtureName(index: Int): String {
        require(index in 0 until SCROLL_FIXTURE_COUNT) {
            "Fixture index $index out of range 0..${SCROLL_FIXTURE_COUNT - 1}"
        }
        return "scroll-${index.toString().padStart(3, '0')}.txt"
    }

    fun prepareScrollFixture(device: UiDevice) {
        val directory = fixtureDirectory()
        val files =
            (0 until SCROLL_FIXTURE_COUNT).map { index ->
                shellQuote("$directory/${scrollFixtureName(index)}")
            }
        val command =
            buildString {
                append("rm -rf ")
                append(shellQuote(directory))
                append(" && mkdir -p ")
                append(shellQuote(directory))
                append(" && touch ")
                append(files.joinToString(" "))
            }
        val shellOutput = device.executeShellCommand(command)
        val expected = fixtureNames()
        val actual =
            device
                .executeShellCommand("ls -1 ${shellQuote(directory)}")
                .lineSequence()
                .map(String::trim)
                .filter(String::isNotEmpty)
                .toSet()
        check(actual == expected) {
            "Unable to prepare deterministic scroll fixture in $directory " +
                "(shell output: $shellOutput; missing=${expected - actual}; " +
                "unexpected=${actual - expected})"
        }
    }

    fun removeScrollFixture(device: UiDevice) {
        val directory = fixtureDirectory()
        device.executeShellCommand("rm -rf ${shellQuote(directory)}")
    }

    /** Verifies that the target app is on its main screen with the local alias visible. */
    fun verifyMainScreen(device: UiDevice) {
        waitForText(
            device = device,
            text = LOCAL_STORAGE_LABEL,
            description = "local storage entry on the main screen",
            hint = provisionedDeviceHint(),
        )
        verifyTargetForeground(device)
    }

    /** Opens local storage -> Download and verifies the fixture directory is listed. */
    fun openLocalDownloadDirectory(device: UiDevice) {
        verifyMainScreen(device)
        clickText(
            device = device,
            text = LOCAL_STORAGE_LABEL,
            description = "local storage entry on the main screen",
            hint = provisionedDeviceHint(),
        )
        clickText(
            device = device,
            text = DOWNLOAD_LABEL,
            description = "Download directory in local storage root",
            hint = navigationHint(),
        )
        waitForText(
            device = device,
            text = SCROLL_FIXTURE_DIR,
            description = "deterministic scroll fixture directory",
            hint = navigationHint(),
        )
        verifyTargetForeground(device)
    }

    /** Opens the prepared fixture directory and verifies its populated content at the top. */
    fun openScrollFixtureDirectory(device: UiDevice) {
        clickText(
            device = device,
            text = SCROLL_FIXTURE_DIR,
            description = "deterministic scroll fixture directory",
            hint = navigationHint(),
        )
        verifyScrollFixtureAtTop(device)
    }

    /** Opens the prepared fixture directory and proves its list is populated and scrollable. */
    fun openPopulatedScrollFixture(device: UiDevice) {
        openLocalDownloadDirectory(device)
        openScrollFixtureDirectory(device)

        // Probe one scroll before measuring so an empty/wrong list fails setup, not a trace.
        swipeUp(device)
        device.waitForIdle()
        val firstName = scrollFixtureName(0)
        val moved = device.wait(Until.gone(By.text(firstName)), SCROLL_TIMEOUT_MS) == true
        val visibleAfter = visibleScrollFixtureNamesTopToBottom(device)
        check(moved && firstName !in visibleAfter) {
            "Scroll probe failed: first fixture item stayed visible after an upward swipe"
        }
        check(visibleAfter.isNotEmpty()) {
            "Scroll probe failed: no fixture items remained visible after an upward swipe"
        }
        val lastName = scrollFixtureName(SCROLL_FIXTURE_COUNT - 1)
        check(lastName !in visibleAfter) {
            "Scroll probe reached the end of the fixture; list is too short for measured swipes"
        }
    }

    fun verifyScrollFixtureAtTop(device: UiDevice) {
        waitForText(
            device = device,
            text = scrollFixtureName(0),
            description = "first fixture item in the scroll directory",
            hint = navigationHint(),
        )
        device.waitForIdle()
        verifyTargetForeground(device)

        val initialVisible = visibleScrollFixtureNamesTopToBottom(device)
        check(initialVisible.size >= MIN_VISIBLE_SCROLL_ITEMS) {
            "Scroll fixture list is not populated: expected at least " +
                "$MIN_VISIBLE_SCROLL_ITEMS visible fixture items, found $initialVisible"
        }
        val expectedPrefix = initialVisible.indices.map { index -> scrollFixtureName(index) }
        check(initialVisible == expectedPrefix) {
            "Scroll fixture list is not at the top in ascending order: " +
                "expected $expectedPrefix, found $initialVisible"
        }
        val lastName = scrollFixtureName(SCROLL_FIXTURE_COUNT - 1)
        check(lastName !in initialVisible) {
            "Scroll fixture does not extend beyond the first viewport; cannot benchmark scrolling"
        }
    }

    fun scrollToTop(device: UiDevice) {
        val firstName = scrollFixtureName(0)
        repeat(MAX_RESET_SWIPES) {
            if (isVisible(device.findObject(By.text(firstName)))) {
                verifyTargetForeground(device)
                return
            }
            swipeDown(device)
            device.waitForIdle()
        }
        check(isVisible(device.findObject(By.text(firstName)))) {
            "Unable to reset scroll fixture to the first item"
        }
        verifyTargetForeground(device)
    }

    fun swipeUp(device: UiDevice) {
        val width = device.displayWidth
        val height = device.displayHeight
        val x = width / 2
        val startY = (height * 0.75f).toInt()
        val endY = (height * 0.25f).toInt()
        check(device.swipe(x, startY, x, endY, SCROLL_SWIPE_STEPS)) {
            "Unable to swipe up on ${width}x$height display"
        }
    }

    private fun swipeDown(device: UiDevice) {
        val width = device.displayWidth
        val height = device.displayHeight
        val x = width / 2
        val startY = (height * 0.25f).toInt()
        val endY = (height * 0.75f).toInt()
        check(device.swipe(x, startY, x, endY, SCROLL_SWIPE_STEPS)) {
            "Unable to swipe down on ${width}x$height display"
        }
    }

    private fun clickText(
        device: UiDevice,
        text: String,
        description: String,
        hint: String,
    ) {
        waitForText(device, text, description, hint).click()
        verifyTargetForeground(device)
    }

    private fun waitForText(
        device: UiDevice,
        text: String,
        description: String,
        hint: String = "",
    ): UiObject2 =
        device.wait(Until.findObject(By.text(text)), UI_TIMEOUT_MS)
            ?: error(
                "Timed out after ${UI_TIMEOUT_MS}ms waiting for $description ('$text'). $hint",
            )

    private fun visibleScrollFixtureNamesTopToBottom(device: UiDevice): List<String> {
        val fixtureNames = fixtureNames()
        val visibleItems =
            device
                .findObjects(By.textStartsWith("scroll-"))
                .mapNotNull { object2 ->
                    val name = object2.text?.takeIf(fixtureNames::contains) ?: return@mapNotNull null
                    if (!isVisible(object2)) return@mapNotNull null
                    name to object2.visibleBounds.top
                }
        return visibleItems.sortedBy { it.second }.map { it.first }
    }

    private fun isVisible(object2: UiObject2?): Boolean {
        if (object2 == null) return false
        val bounds = object2.visibleBounds
        return bounds.width() > 0 && bounds.height() > 0
    }

    private fun verifyTargetForeground(device: UiDevice) {
        val currentPackage = device.currentPackageName
        check(currentPackage == PACKAGE_NAME) {
            "Expected $PACKAGE_NAME in the foreground, found $currentPackage. " +
                provisionedDeviceHint()
        }
    }

    private fun fixtureDirectory(): String = "$DOWNLOAD_PATH/$SCROLL_FIXTURE_DIR"

    private fun fixtureNames(): Set<String> =
        (0 until SCROLL_FIXTURE_COUNT).map { index -> scrollFixtureName(index) }.toSet()

    private fun provisionedDeviceHint(): String =
        "Provision the benchmark device first: complete onboarding, grant all-files access, " +
            "and ensure the local storage alias is visible on the main screen."

    private fun navigationHint(): String =
        "Use a fresh device with default local-storage and explorer sort settings; " +
            "see docs/benchmark.md."

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
