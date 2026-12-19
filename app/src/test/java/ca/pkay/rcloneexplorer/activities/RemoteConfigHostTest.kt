package ca.pkay.rcloneexplorer.activities

import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.DynamicRemoteConfigFragment
import ca.pkay.rcloneexplorer.RemoteConfig.ProviderListFragment
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfig
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushCompose
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class RemoteConfigHostTest {
    private val application: RoundSyncApplication
        get() = RuntimeEnvironment.getApplication() as RoundSyncApplication
    private val providerCacheFile: File
        get() = File(application.cacheDir, "rclone.provider.${BuildConfig.VERSION_CODE}")
    private var originalProviderCache: ByteArray? = null
    private var providerCacheExisted = false
    private var controller: ActivityController<RemoteConfig>? = null
    private var rcloneInstallation: TestRcloneInstallation? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        providerCacheExisted = providerCacheFile.exists()
        originalProviderCache = if (providerCacheExisted) providerCacheFile.readBytes() else null
        writeProviderCache()
        val rclone =
            Rclone(
                application,
                ProcessExecutor { _, _ -> TestProcess(exitCode = 0) },
            )
        rcloneInstallation = installTestRclone(application, rclone)
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(Looper.getMainLooper()).idle()
        rcloneInstallation?.close()
        rcloneInstallation = null
        if (providerCacheExisted) {
            originalProviderCache?.let { providerCacheFile.writeBytes(it) }
        } else {
            providerCacheFile.delete()
        }
    }

    private fun writeProviderCache() {
        val providers =
            JSONArray()
                .put(
                    JSONObject()
                        .put("Name", "webdav")
                        .put("Description", "WebDAV")
                        .put("Prefix", "webdav")
                        .put("Options", JSONArray()),
                ).put(
                    JSONObject()
                        .put("Name", "s3")
                        .put("Description", "Amazon S3")
                        .put("Prefix", "s3")
                        .put("Options", JSONArray()),
                )
        providerCacheFile.parentFile?.mkdirs()
        providerCacheFile.writeText(providers.toString())
    }

    private fun launch(savedState: Bundle? = null): RemoteConfig {
        val intent = Intent(application, RemoteConfig::class.java)
        val next = Robolectric.buildActivity(RemoteConfig::class.java, intent)
        controller = next
        if (savedState == null) {
            next.create()
        } else {
            next.create(savedState)
        }
        next.start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks(24)
        val activity = next.get()
        awaitCondition {
            val fragment = activity.supportFragmentManager.findFragmentById(R.id.flFragment)
            when (fragment) {
                is ProviderListFragment -> fragment.currentUiState().providers.isNotEmpty()
                is DynamicRemoteConfigFragment -> fragment.currentFormState() != null
                else -> true
            }
        }
        settle(activity)
        return activity
    }

    private fun awaitCondition(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            flushComposeTasks(16)
            if (System.nanoTime() >= deadline) error("Timed out waiting for condition")
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun recreate(): RemoteConfig {
        val savedState = Bundle()
        val currentController = checkNotNull(controller)
        currentController.saveInstanceState(savedState)
        currentController.pause().stop().destroy()
        controller = null
        shadowOf(Looper.getMainLooper()).idle()
        return launch(savedState)
    }

    private fun topBarOf(activity: RemoteConfig): ComposeView {
        val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as LinearLayout
        return root.getChildAt(0) as ComposeView
    }

    private fun contentComposeOf(activity: RemoteConfig): ComposeView {
        val container = activity.findViewById<FrameLayout>(R.id.flFragment)
        return checkNotNull(findFirstComposeView(container))
    }

    private fun findFirstComposeView(view: View): ComposeView? =
        when (view) {
            is ComposeView -> view
            is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findFirstComposeView(view.getChildAt(it)) }
            else -> null
        }

    private fun settle(activity: RemoteConfig) {
        repeat(2) {
            shadowOf(Looper.getMainLooper()).idle()
            flushComposeTasks(24)
            val topBar = topBarOf(activity)
            val content = findFirstComposeView(activity.findViewById(R.id.flFragment))
            topBar.flushCompose()
            content?.flushCompose()
            topBar.relayoutForTest()
            content?.relayoutForTest()
        }
    }

    private fun View.forceLayoutRecursive() {
        forceLayout()
        if (this is ViewGroup) {
            for (index in 0 until childCount) {
                getChildAt(index).forceLayoutRecursive()
            }
        }
    }

    private fun ComposeView.relayoutForTest() {
        val width = measuredWidth
        val height = measuredHeight
        if (width > 0 && height > 0) {
            forceLayoutRecursive()
            measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            layout(left, top, right, bottom)
        }
    }

    private fun openSearch(activity: RemoteConfig) {
        val topBar = topBarOf(activity)
        val button = topBar.findTagged(R.id.searchButton)
        assertNotNull("Search button should be exposed in the host top bar", button)
        button!!.click()
        settle(activity)
    }

    private fun setSearchText(
        activity: RemoteConfig,
        query: String,
    ) {
        val topBar = topBarOf(activity)
        val field = topBar.findTagged(R.id.search_field)
        assertNotNull("Search field should be exposed while search is visible", field)
        val setText = field!!.config[SemanticsActions.SetText].action
        assertNotNull("Search field should expose SetText", setText)
        assertTrue("Search field should accept typed text", setText!!.invoke(AnnotatedString(query)))
        settle(activity)
        val updated = topBar.findTagged(R.id.search_field)
        assertNotNull("Search field should remain visible after typing", updated)
        assertEquals(
            "Typed query should be reflected in the search field",
            query,
            updated!!.config[SemanticsProperties.EditableText].text,
        )
    }

    @Test
    fun hostRendersComposeTopBarAndWiresSearchToProviderList() {
        val activity = launch()
        val topBar = topBarOf(activity)
        flushComposeTasks(24)
        topBar.flushCompose()

        assertNotNull(activity.findViewById<View>(R.id.flFragment))
        assertTrue(
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is ProviderListFragment,
        )
        assertNotNull(topBar.findTagged(R.id.toolbar))
        val title = activity.getString(R.string.title_activity_remote_config)
        assertEquals(title, activity.title.toString())
        val titleNode = topBar.semanticsNodes(merged = true).firstOrNull { it.hasText(title) }
        assertNotNull("Host top bar should render its title", titleNode)
        assertTrue(
            "Host top bar title should expose heading semantics",
            titleNode!!.config.contains(SemanticsProperties.Heading),
        )

        val content = contentComposeOf(activity)
        val providerTexts = content.semanticsNodes(merged = true).flatMap { it.textValues() }
        assertTrue("Provider list should show webdav, was $providerTexts", providerTexts.any { it == "Webdav" })
        assertTrue("Provider list should show s3, was $providerTexts", providerTexts.any { it == "S3" })

        openSearch(activity)
        assertNotNull(topBar.findTagged(R.id.search_bar))
        assertNotNull(topBar.findTagged(R.id.search_field))
        assertNull("Search button should be hidden while search is visible", topBar.findTagged(R.id.searchButton))

        setSearchText(activity, "web")
        var providerList =
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) as ProviderListFragment
        assertEquals(
            "Typed query should be forwarded to the provider list",
            "web",
            providerList.currentUiState().query,
        )
        assertEquals(
            "Provider list filtering should use the forwarded query",
            listOf("webdav"),
            providerList.currentUiState().filteredProviders.map { it.name },
        )

        val clear = topBar.findTagged(R.id.search_clear)
        assertNotNull(clear)
        clear!!.click()
        settle(activity)
        providerList =
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) as ProviderListFragment
        assertEquals("Clearing search should empty the provider query", "", providerList.currentUiState().query)
        assertEquals(
            "Clearing search should restore all providers",
            listOf("s3", "webdav"),
            providerList.currentUiState().filteredProviders.map { it.name },
        )
        assertNotNull("First clear should keep search visible", topBar.findTagged(R.id.search_field))

        topBar.findTagged(R.id.search_clear)!!.click()
        settle(activity)
        assertNull("Second clear with empty query should close search", topBar.findTagged(R.id.search_field))
        assertNotNull(topBar.findTagged(R.id.searchButton))
    }

    @Test
    fun backClosesSearchBeforeFinishingProviderList() {
        val activity = launch()
        openSearch(activity)
        assertNotNull(topBarOf(activity).findTagged(R.id.search_field))

        activity.onBackPressedDispatcher.onBackPressed()
        settle(activity)
        assertFalse("Back from search should keep the activity open", activity.isFinishing)
        assertNull(topBarOf(activity).findTagged(R.id.search_field))
        assertNotNull(topBarOf(activity).findTagged(R.id.searchButton))

        activity.onBackPressedDispatcher.onBackPressed()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Back from provider list should finish", activity.isFinishing)
    }

    @Test
    fun recreationRestoresVisibleSearchQueryIntoProviderList() {
        val activity = launch()
        openSearch(activity)
        setSearchText(activity, "web")

        val restored = recreate()
        settle(restored)
        val topBar = topBarOf(restored)
        val field = topBar.findTagged(R.id.search_field)
        assertNotNull("Saved search visibility should be restored", field)
        assertEquals(
            "web",
            field!!.config[SemanticsProperties.EditableText].text,
        )
        val providerList =
            restored.supportFragmentManager.findFragmentById(R.id.flFragment) as ProviderListFragment
        assertEquals("web", providerList.currentUiState().query)
        assertEquals(
            listOf("webdav"),
            providerList.currentUiState().filteredProviders.map { it.name },
        )
    }

    @Test
    fun recreationRestoresDynamicConfigTitleAndVisibleSearchQuery() {
        val activity = launch()
        val providerList =
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) as ProviderListFragment
        val webdav = providerList.currentUiState().providers.first { it.name == "webdav" }
        activity.onProviderSelected(webdav)
        settle(activity)
        assertTrue(
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is DynamicRemoteConfigFragment,
        )
        assertEquals("Webdav", activity.title.toString())
        openSearch(activity)
        setSearchText(activity, "url")

        val restored = recreate()
        settle(restored)
        assertEquals("Webdav", restored.title.toString())
        val topBar = topBarOf(restored)
        val field = topBar.findTagged(R.id.search_field)
        assertNotNull("Search should remain visible after recreation", field)
        assertEquals(
            "url",
            field!!.config[SemanticsProperties.EditableText].text,
        )
        val config =
            restored.supportFragmentManager.findFragmentById(R.id.flFragment) as DynamicRemoteConfigFragment
        assertEquals("url", config.currentFormState()?.query)
    }

    @Test
    fun hiddenSearchQueryIsNotRestoredIntoRecreatedProviderList() {
        val activity = launch()
        openSearch(activity)
        setSearchText(activity, "web")
        activity.onBackPressedDispatcher.onBackPressed()
        settle(activity)
        assertNull(topBarOf(activity).findTagged(R.id.search_field))

        val restored = recreate()
        settle(restored)
        val topBar = topBarOf(restored)
        assertNull("Hidden search must stay hidden after recreation", topBar.findTagged(R.id.search_field))
        assertNotNull(topBar.findTagged(R.id.searchButton))
        val providerList =
            restored.supportFragmentManager.findFragmentById(R.id.flFragment) as ProviderListFragment
        assertEquals("", providerList.currentUiState().query)
        assertEquals(
            listOf("s3", "webdav"),
            providerList.currentUiState().filteredProviders.map { it.name },
        )
    }

    @Test
    fun activeProviderSearchDoesNotLeakIntoRecreatedDynamicConfig() {
        val activity = launch()
        openSearch(activity)
        setSearchText(activity, "web")
        val providerList =
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) as ProviderListFragment
        val webdav = providerList.currentUiState().providers.first { it.name == "webdav" }
        activity.onProviderSelected(webdav)
        settle(activity)
        assertNull(topBarOf(activity).findTagged(R.id.search_field))
        val config =
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) as DynamicRemoteConfigFragment
        assertEquals("", config.currentFormState()?.query)

        val restored = recreate()
        settle(restored)
        assertEquals("Webdav", restored.title.toString())
        assertNull("Hidden search must stay hidden after recreation", topBarOf(restored).findTagged(R.id.search_field))
        val restoredConfig =
            restored.supportFragmentManager.findFragmentById(R.id.flFragment) as DynamicRemoteConfigFragment
        assertEquals(
            "Stale provider search query must not filter the restored form",
            "",
            restoredConfig.currentFormState()?.query,
        )
    }

    @Test
    fun selectingProviderStartsConfigAndBackReturnsToPreselectedProviderList() {
        val activity = launch()
        val content = contentComposeOf(activity)
        flushComposeTasks(24)
        content.flushCompose()
        val providerNode =
            content
                .semanticsNodes(merged = true)
                .firstOrNull { node ->
                    node.hasText("Webdav") && node.config.contains(SemanticsActions.OnClick)
                }
        assertNotNull("Provider row should be clickable", providerNode)
        providerNode!!.click()
        settle(activity)

        val nextNode =
            contentComposeOf(activity)
                .semanticsNodes(merged = true)
                .firstOrNull {
                    it.contentDescriptions().contains(activity.getString(R.string.remote_creation_next_step))
                }
        assertNotNull("Next FAB should appear after selecting a provider", nextNode)
        nextNode!!.click()
        settle(activity)

        assertTrue(
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is DynamicRemoteConfigFragment,
        )
        assertEquals("Webdav", activity.title.toString())
        val titleNode = topBarOf(activity).semanticsNodes(merged = true).firstOrNull { it.hasText("Webdav") }
        assertNotNull("Provider config title should render in Compose top bar", titleNode)
        val fieldNode =
            contentComposeOf(activity)
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText("Remote name") }
        assertNotNull("Config form should be rendered after provider selection", fieldNode)

        activity.onBackPressedDispatcher.onBackPressed()
        settle(activity)
        assertTrue(
            "Back from new config should return to the provider list",
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is ProviderListFragment,
        )
        assertEquals(
            activity.getString(R.string.title_activity_remote_config),
            activity.title.toString(),
        )
        val preselected =
            contentComposeOf(activity)
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText("Webdav") && it.config.contains(SemanticsProperties.Selected) }
        assertNotNull("Returning from config should preselect the previous provider", preselected)
    }
}
