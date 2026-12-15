package ca.pkay.rcloneexplorer.benchmark

import android.graphics.Rect
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import kotlin.math.roundToInt

/**
 * Deterministic device fixtures and readiness checks for macrobenchmarks.
 *
 * Benchmarks require a provisioned device/emulator: onboarding must be completed and
 * storage access granted so the local storage alias is visible on the main screen.
 * Fixture creation, app launch and setup navigation belong in `setupBlock`; measured
 * blocks invoke the interaction plus their synchronization/assertion helpers, which are
 * part of the measurement protocol.
 */
@Suppress("TooManyFunctions")
internal object BenchmarkFixtures {
    const val PACKAGE_NAME = "de.felixnuesse.extract"
    const val LOCAL_STORAGE_LABEL = "Internal shared storage"
    const val DOWNLOAD_LABEL = "Download"
    const val ADD_REMOTE_DESCRIPTION = "Add remote"

    // Leading digit keeps the fixture directory at the top of the default alpha-sorted
    // Download folder, so navigation does not depend on the device's existing files.
    const val SCROLL_FIXTURE_DIR = "0-roundsync-scroll-fixture"
    const val SCROLL_FIXTURE_COUNT = 48
    const val MIN_VISIBLE_SCROLL_ITEMS = 3
    const val SCROLL_SWIPE_STEPS = 100
    const val SCROLL_SWIPES_PER_MEASUREMENT = 3
    const val ROW_TOP_ALIGNMENT_TOLERANCE_DP = 24

    private const val UI_TIMEOUT_MS = 20_000L
    private const val SCROLL_TIMEOUT_MS = 5_000L
    private const val POLL_INTERVAL_MS = 50L
    private const val MAX_RESET_SWIPES = 32
    private const val MAX_NAVIGATION_SWIPES = 16
    private const val DOWNLOAD_PATH = "/sdcard/Download"
    private const val MIN_ROW_TEXT_HEIGHT_DP = 12
    private const val LARGE_NAVIGATION_SWIPE_FRACTION = 0.45f
    private const val SMALL_NAVIGATION_SWIPE_FRACTION = 0.12f
    private const val RESET_LARGE_SWIPE_FRACTION = 0.25f
    private const val RESET_SMALL_SWIPE_DP = 40
    private const val NEAR_TOP_FIXTURE_INDEX = 4

    // Resource package differs between namespace and applicationId in some builds, so match
    // only the entry name and let the foreground-package assertion handle attribution.
    private val EXPLORER_LIST_SELECTOR = By.res(Pattern.compile(".*:id/file_explorer_list"))
    private val FILE_NAME_SELECTOR = By.res(Pattern.compile(".*:id/file_name"))

    private val displayDensity: Float by lazy {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val metrics = instrumentation.context.resources.displayMetrics
        metrics.density
    }

    private data class VisibleFixtureRow(
        val name: String,
        val bounds: Rect,
    )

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

    /** Verifies the target main screen via the local alias and main-screen add action. */
    fun verifyMainScreen(device: UiDevice) {
        verifyTargetForeground(device)
        waitForText(
            device = device,
            text = LOCAL_STORAGE_LABEL,
            description = "local storage entry on the main screen",
            hint = provisionedDeviceHint(),
        )
        val addRemote =
            waitForDescription(
                device = device,
                descriptionValue = ADD_REMOTE_DESCRIPTION,
                description = "main-screen add-remote action",
                hint = provisionedDeviceHint(),
            )
        check(isVisible(addRemote)) {
            "Main-screen add-remote action is not visible. ${provisionedDeviceHint()}"
        }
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
        verifyExplorerRoot(device)
        clickExplorerText(
            device = device,
            text = DOWNLOAD_LABEL,
            description = "Download directory in local storage root",
            hint = navigationHint(),
        )
        waitForExplorerBreadcrumbText(
            device = device,
            text = DOWNLOAD_LABEL,
            description = "Download directory breadcrumb",
            hint = navigationHint(),
        )
        waitForExplorerFileNameRows(
            device = device,
            description = "Download directory contents",
            hint = navigationHint(),
        )
        findExplorerTextByScrolling(
            device = device,
            text = SCROLL_FIXTURE_DIR,
            description = "deterministic scroll fixture directory in Download",
            hint = navigationHint(),
        )
        verifyTargetForeground(device)
    }

    /** Opens the prepared fixture directory and verifies its populated content at the top. */
    fun openScrollFixtureDirectory(device: UiDevice) {
        clickExplorerText(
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
        val visibleAfter = visibleScrollFixtureRows(device).map { row -> row.name }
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

        val listBounds = explorerListBounds(device)
        val initialRows = visibleScrollFixtureRows(device)
        val initialVisible = initialRows.map { row -> row.name }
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
        check(isScrollFixtureAtViewportTop(initialRows, listBounds)) {
            "Scroll fixture first-row filename is not at full height within " +
                "${ROW_TOP_ALIGNMENT_TOLERANCE_DP}dp of the explorer list viewport top: " +
                "listBounds=$listBounds, rows=$initialRows"
        }
    }

    fun scrollToTop(device: UiDevice) {
        val firstName = scrollFixtureName(0)
        repeat(MAX_RESET_SWIPES) {
            val listBounds = explorerListBounds(device)
            val rows = visibleScrollFixtureRows(device)
            if (isScrollFixtureAtViewportTop(rows, listBounds)) return
            val topVisibleIndex = rows.firstOrNull()?.let { row -> fixtureIndex(row.name) }
            val distancePx =
                if (topVisibleIndex != null && topVisibleIndex <= NEAR_TOP_FIXTURE_INDEX) {
                    dpToPx(RESET_SMALL_SWIPE_DP)
                } else {
                    (listBounds.height() * RESET_LARGE_SWIPE_FRACTION).roundToInt()
                }
            swipeDownWithinList(device, listBounds, distancePx)
            device.waitForIdle()
            verifyTargetForeground(device)
        }
        val listBounds = explorerListBounds(device)
        val rows = visibleScrollFixtureRows(device)
        check(isScrollFixtureAtViewportTop(rows, listBounds)) {
            "Unable to align $firstName at full height within " +
                "${ROW_TOP_ALIGNMENT_TOLERANCE_DP}dp of the explorer list viewport top after " +
                "$MAX_RESET_SWIPES downward swipes (listBounds=$listBounds, rows=$rows)"
        }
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

    private fun verifyExplorerRoot(device: UiDevice) {
        explorerListBounds(device)
        val mainScreenGone =
            device.wait(Until.gone(By.desc(ADD_REMOTE_DESCRIPTION)), UI_TIMEOUT_MS) == true
        check(mainScreenGone) {
            "Main-screen add-remote action did not disappear after opening local storage. " +
                provisionedDeviceHint()
        }
        waitForExplorerBreadcrumbText(
            device = device,
            text = LOCAL_STORAGE_LABEL,
            description = "local storage root breadcrumb",
            hint = navigationHint(),
        )
        waitForExplorerFileNameRows(
            device = device,
            description = "local storage root contents",
            hint = navigationHint(),
        )
        verifyTargetForeground(device)
    }

    private fun clickExplorerText(
        device: UiDevice,
        text: String,
        description: String,
        hint: String,
    ) {
        findExplorerTextByScrolling(device, text, description, hint).click()
        verifyTargetForeground(device)
    }

    private fun findExplorerTextByScrolling(
        device: UiDevice,
        text: String,
        description: String,
        hint: String,
    ): UiObject2 {
        waitForExplorerFileNameRows(device, description, hint)
        for (attempt in 0..MAX_NAVIGATION_SWIPES) {
            val listBounds = explorerListBounds(device)
            val candidate =
                device.findObjects(By.text(text)).firstOrNull { object2 ->
                    val bounds = object2.visibleBounds
                    hasVisibleArea(bounds) &&
                        bounds.top >= listBounds.top &&
                        bounds.bottom <= listBounds.bottom
                }
            val maxTextHeight = maxVisibleFileNameHeight(device, listBounds)
            val minTextHeight = dpToPx(MIN_ROW_TEXT_HEIGHT_DP)
            if (candidate != null && isFullyVisibleRowText(candidate, maxTextHeight, minTextHeight)) {
                return candidate
            }
            if (attempt == MAX_NAVIGATION_SWIPES) break
            val fraction =
                if (candidate != null) {
                    SMALL_NAVIGATION_SWIPE_FRACTION
                } else {
                    LARGE_NAVIGATION_SWIPE_FRACTION
                }
            swipeUpWithinList(device, listBounds, fraction)
            device.waitForIdle()
            verifyTargetForeground(device)
        }
        error(
            "Timed out after ${UI_TIMEOUT_MS}ms locating $description ('$text') in the explorer " +
                "list after $MAX_NAVIGATION_SWIPES upward scrolls. $hint",
        )
    }

    private fun waitForExplorerFileNameRows(
        device: UiDevice,
        description: String,
        hint: String,
    ) {
        val found = device.wait(Until.hasObject(FILE_NAME_SELECTOR), UI_TIMEOUT_MS) == true
        check(found) {
            "Timed out after ${UI_TIMEOUT_MS}ms waiting for explorer file rows before locating " +
                "$description. $hint"
        }
        device.waitForIdle()
        verifyTargetForeground(device)
    }

    private fun waitForExplorerBreadcrumbText(
        device: UiDevice,
        text: String,
        description: String,
        hint: String,
    ) {
        val deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MS
        var lastListBounds: Rect? = null
        while (SystemClock.uptimeMillis() <= deadline) {
            val listBounds = device.findObject(EXPLORER_LIST_SELECTOR)?.visibleBounds
            if (listBounds != null && hasVisibleArea(listBounds)) {
                lastListBounds = listBounds
                val found =
                    device.findObjects(By.text(text)).any { object2 ->
                        val objectBounds = object2.visibleBounds
                        hasVisibleArea(objectBounds) && objectBounds.bottom <= listBounds.top
                    }
                if (found) {
                    device.waitForIdle()
                    verifyTargetForeground(device)
                    return
                }
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        error(
            "Timed out after ${UI_TIMEOUT_MS}ms waiting for $description ('$text') in the explorer " +
                "breadcrumb (last list bounds: $lastListBounds). $hint",
        )
    }

    private fun maxVisibleFileNameHeight(
        device: UiDevice,
        listBounds: Rect,
    ): Int {
        var maxHeight = 0
        device.findObjects(FILE_NAME_SELECTOR).forEach { object2 ->
            val bounds = object2.visibleBounds
            if (
                hasVisibleArea(bounds) &&
                bounds.top >= listBounds.top &&
                bounds.bottom <= listBounds.bottom
            ) {
                maxHeight = maxOf(maxHeight, bounds.height())
            }
        }
        return maxHeight
    }

    private fun isFullyVisibleRowText(
        object2: UiObject2,
        maxTextHeight: Int,
        minTextHeight: Int,
    ): Boolean {
        val bounds = object2.visibleBounds
        return bounds.width() > 0 &&
            bounds.height() >= maxTextHeight &&
            bounds.height() >= minTextHeight
    }

    private fun isScrollFixtureAtViewportTop(
        rows: List<VisibleFixtureRow>,
        listBounds: Rect,
    ): Boolean {
        if (rows.size < MIN_VISIBLE_SCROLL_ITEMS) return false
        val firstRow = rows.first()
        if (firstRow.name != scrollFixtureName(0)) return false
        val maxTextHeight = rows.maxOf { row -> row.bounds.height() }
        if (maxTextHeight < dpToPx(MIN_ROW_TEXT_HEIGHT_DP)) return false
        val tolerancePx = dpToPx(ROW_TOP_ALIGNMENT_TOLERANCE_DP)
        return firstRow.bounds.height() >= maxTextHeight &&
            firstRow.bounds.top >= listBounds.top &&
            firstRow.bounds.top <= listBounds.top + tolerancePx &&
            firstRow.bounds.bottom <= listBounds.bottom
    }

    private fun swipeUpWithinList(
        device: UiDevice,
        listBounds: Rect,
        fraction: Float,
    ) {
        val distance = (listBounds.height() * fraction).roundToInt().coerceAtLeast(1)
        val x = listBounds.centerX()
        val startY = listBounds.top + (listBounds.height() * 0.75f).toInt()
        val endY = (startY - distance).coerceAtLeast(listBounds.top + 1)
        check(device.swipe(x, startY, x, endY, SCROLL_SWIPE_STEPS)) {
            "Unable to swipe up within explorer list bounds $listBounds"
        }
    }

    private fun swipeDownWithinList(
        device: UiDevice,
        listBounds: Rect,
        distancePx: Int,
    ) {
        val distance = distancePx.coerceAtLeast(1)
        val x = listBounds.centerX()
        val startY = listBounds.top + (listBounds.height() * 0.25f).toInt()
        val endY = (startY + distance).coerceAtMost(listBounds.bottom - 1)
        check(device.swipe(x, startY, x, endY, SCROLL_SWIPE_STEPS)) {
            "Unable to swipe down within explorer list bounds $listBounds"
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

    private fun waitForDescription(
        device: UiDevice,
        descriptionValue: String,
        description: String,
        hint: String = "",
    ): UiObject2 =
        device.wait(Until.findObject(By.desc(descriptionValue)), UI_TIMEOUT_MS)
            ?: error(
                "Timed out after ${UI_TIMEOUT_MS}ms waiting for $description " +
                    "('$descriptionValue'). $hint",
            )

    private fun explorerListBounds(device: UiDevice): Rect {
        val list =
            device.wait(Until.findObject(EXPLORER_LIST_SELECTOR), UI_TIMEOUT_MS)
                ?: error(
                    "Timed out after ${UI_TIMEOUT_MS}ms waiting for explorer list. " +
                        navigationHint(),
                )
        val bounds = list.visibleBounds
        check(hasVisibleArea(bounds)) {
            "Explorer list has no visible area (bounds=$bounds). ${navigationHint()}"
        }
        return bounds
    }

    private fun visibleScrollFixtureRows(device: UiDevice): List<VisibleFixtureRow> {
        val fixtureNames = fixtureNames()
        val matching =
            device.findObjects(By.textStartsWith("scroll-")).mapNotNull { object2 ->
                val name = object2.text?.takeIf(fixtureNames::contains) ?: return@mapNotNull null
                val bounds = object2.visibleBounds
                if (!hasVisibleArea(bounds)) return@mapNotNull null
                VisibleFixtureRow(name, bounds)
            }
        return matching.sortedBy { row -> row.bounds.top }
    }

    private fun isVisible(object2: UiObject2?): Boolean {
        val bounds = object2?.visibleBounds ?: return false
        return hasVisibleArea(bounds)
    }

    private fun hasVisibleArea(bounds: Rect): Boolean = bounds.width() > 0 && bounds.height() > 0

    private fun dpToPx(dp: Int): Int = (dp * displayDensity).roundToInt()

    private fun fixtureIndex(name: String): Int? {
        val suffixRemoved = name.removePrefix("scroll-").removeSuffix(".txt")
        return suffixRemoved.toIntOrNull()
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
