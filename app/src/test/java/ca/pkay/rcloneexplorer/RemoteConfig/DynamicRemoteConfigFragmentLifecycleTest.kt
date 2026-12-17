@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.os.Bundle
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.ui.RemoteConfigFormEvent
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
import org.robolectric.fakes.RoboMenuItem
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DynamicRemoteConfigHostActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        val container =
            FrameLayout(this).apply {
                id = R.id.flFragment
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
            }
        setContentView(container)
    }
}

@RunWith(RobolectricTestRunner::class)
class DynamicRemoteConfigFragmentLifecycleTest {
    private val commands: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
    private var handler: (String, List<String>) -> Process = { _, _ -> RemoteConfigTestProcess() }
    private var rcloneInstallation: TestRcloneInstallation? = null

    @Before
    fun setUp() {
        commands.clear()
        handler = { _, _ -> RemoteConfigTestProcess() }
        writeProviderCache()
        val app = RuntimeEnvironment.getApplication() as RoundSyncApplication
        val executor =
            ProcessExecutor { rawArgs, _ ->
                val args = rawArgs.toList()
                commands += args
                val configIndex = args.indexOf("config")
                val task = args.getOrNull(configIndex + 1).orEmpty()
                handler(task, args)
            }
        rcloneInstallation = installTestRclone(app, Rclone(app, executor))
    }

    @After
    fun tearDown() {
        rcloneInstallation?.close()
        rcloneInstallation = null
    }

    private fun writeProviderCache() {
        val options =
            JSONArray()
                .put(option("url", "string", required = true))
                .put(option("pass", "string", required = true, isPassword = true))
                .put(option("user", "string"))
                .put(option("scope", "string"))
                .put(option("bwlimit", "SizeSuffix"))
                .put(option("advanced_opt", "string", advanced = true))
        val provider =
            JSONObject()
                .put("Name", "webdav")
                .put("Description", "WebDAV")
                .put("Prefix", "webdav")
                .put("Options", options)
        val file = File(RuntimeEnvironment.getApplication().cacheDir, "rclone.provider.${BuildConfig.VERSION_CODE}")
        file.parentFile?.mkdirs()
        file.writeText(JSONArray().put(provider).toString())
    }

    private fun option(
        name: String,
        type: String,
        required: Boolean = false,
        isPassword: Boolean = false,
        advanced: Boolean = false,
    ): JSONObject =
        JSONObject()
            .put("Name", name)
            .put("Help", "$name help")
            .put("Type", type)
            .put("Required", required)
            .put("IsPassword", isPassword)
            .put("Advanced", advanced)

    private fun restoredEditFragment(remoteName: String = "backup"): DynamicRemoteConfigFragment =
        DynamicRemoteConfigFragment("webdav").apply {
            requireArguments().putBoolean("edit_mode", true)
            requireArguments().putString("edit_remote_name", remoteName)
        }

    private fun launchFragment(
        fragment: DynamicRemoteConfigFragment,
    ): Pair<ActivityController<DynamicRemoteConfigHostActivity>, DynamicRemoteConfigFragment> {
        val controller = Robolectric.buildActivity(DynamicRemoteConfigHostActivity::class.java).create()
        val activity = controller.get()
        activity.supportFragmentManager
            .beginTransaction()
            .add(R.id.flFragment, fragment, TAG)
            .commitNow()
        controller.start().resume()
        idleMain()
        return controller to fragment
    }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun awaitCondition(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            idleMain()
            if (System.nanoTime() >= deadline) error("Timed out waiting for condition")
            Thread.sleep(5)
        }
        idleMain()
    }

    private fun uiStateOf(fragment: DynamicRemoteConfigFragment): RemoteConfigFormState? = fragment.currentFormState()

    private fun isLoading(fragment: DynamicRemoteConfigFragment): Boolean = fragment.isLoadingConfigState()

    private fun loadFailed(fragment: DynamicRemoteConfigFragment): Boolean = fragment.hasConfigLoadFailed()

    private fun setRemoteName(
        fragment: DynamicRemoteConfigFragment,
        value: String,
    ) {
        fragment.onFormEvent(RemoteConfigFormEvent.RemoteNameChanged(value))
    }

    private fun setField(
        fragment: DynamicRemoteConfigFragment,
        name: String,
        value: String,
    ) {
        fragment.onFormEvent(RemoteConfigFormEvent.FieldValueChanged(name, value))
    }

    private fun submit(fragment: DynamicRemoteConfigFragment) {
        fragment.onFormEvent(RemoteConfigFormEvent.Next)
    }

    private fun configCalls(task: String): List<List<String>> =
        synchronized(commands) {
            commands.filter { args ->
                args.indexOf("config").let { index -> index >= 0 && args.getOrNull(index + 1) == task }
            }
        }

    private fun dumpOutput(
        url: String = "http://old.invalid",
        pass: String = "existing-pass",
        user: String = "alice",
    ): String =
        JSONObject()
            .put(
                "backup",
                JSONObject()
                    .put("type", "webdav")
                    .put("url", url)
                    .put("pass", pass)
                    .put("user", user),
            ).toString()

    private fun optionValue(
        args: List<String>,
        key: String,
    ): String? {
        val index = args.indexOf(key)
        return if (index >= 0) args.getOrNull(index + 1) else null
    }

    private fun successDumpProcess(json: String): RemoteConfigTestProcess = RemoteConfigTestProcess(outputText = json)

    @Test
    fun restoredEditFragmentLoadsConfigAsynchronouslyAndShowsValues() {
        handler = { task, _ ->
            if (task == "dump") {
                successDumpProcess(dumpOutput())
            } else {
                RemoteConfigTestProcess()
            }
        }
        val (controller, fragment) = launchFragment(restoredEditFragment())
        try {
            awaitCondition { uiStateOf(fragment) != null }
            val state = checkNotNull(uiStateOf(fragment))
            assertFalse(isLoading(fragment))
            assertFalse(loadFailed(fragment))
            assertTrue(state.isEdit)
            assertTrue(state.nameLocked)
            assertEquals("backup", state.remoteName)
            assertEquals("http://old.invalid", state.values["url"])
            assertEquals("alice", state.values["user"])
            assertEquals("existing-pass", state.values["pass"])
            assertEquals(1, configCalls("dump").size)
            assertNotNull(fragment.view)
            assertTrue(fragment.view is ComposeView)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun failedEditLoadShowsFailureAndRetryLoadsConfig() {
        val dumpCalls = AtomicInteger()
        handler = { task, _ ->
            if (task == "dump") {
                if (dumpCalls.incrementAndGet() == 1) {
                    RemoteConfigTestProcess(exitCode = 1, errorText = "dump failed")
                } else {
                    successDumpProcess(dumpOutput())
                }
            } else {
                RemoteConfigTestProcess()
            }
        }
        val (controller, fragment) = launchFragment(restoredEditFragment())
        try {
            awaitCondition { loadFailed(fragment) && !isLoading(fragment) }
            assertNull(uiStateOf(fragment))
            assertEquals(1, configCalls("dump").size)
            awaitCondition { !isLoading(fragment) }

            fragment.onRetryLoad()
            assertTrue(isLoading(fragment))
            assertFalse(loadFailed(fragment))
            awaitCondition { uiStateOf(fragment) != null && !isLoading(fragment) }
            assertFalse(loadFailed(fragment))
            assertEquals("http://old.invalid", uiStateOf(fragment)?.values?.get("url"))
            assertEquals(2, configCalls("dump").size)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun rotationDuringInFlightEditLoadCancelsOldProcessAndReloads() {
        val firstProcess =
            RemoteConfigTestProcess(
                outputText = dumpOutput(url = "http://first.invalid"),
                waitAction = {
                    Thread.sleep(60_000)
                    0
                },
            )
        val dumpCalls = AtomicInteger()
        handler = { task, _ ->
            if (task == "dump") {
                if (dumpCalls.incrementAndGet() == 1) {
                    firstProcess
                } else {
                    successDumpProcess(dumpOutput())
                }
            } else {
                RemoteConfigTestProcess()
            }
        }
        val (controller, fragment) = launchFragment(restoredEditFragment())
        try {
            assertTrue(firstProcess.waitStarted.await(5, TimeUnit.SECONDS))
            assertTrue(isLoading(fragment))
            assertNull(uiStateOf(fragment))

            controller.recreate()
            idleMain()
            val restored =
                controller.get().supportFragmentManager.findFragmentByTag(TAG) as DynamicRemoteConfigFragment
            assertTrue(restored !== fragment)
            awaitCondition { uiStateOf(restored) != null && !isLoading(restored) }
            awaitCondition { firstProcess.destroyed }
            assertEquals("http://old.invalid", uiStateOf(restored)?.values?.get("url"))
            assertTrue(configCalls("dump").size >= 2)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Suppress("DEPRECATION")
    @Test
    fun rotationRestoresDraftQueryAdvancedEditsAndSecretReentryWithoutReloading() {
        handler = { task, _ ->
            if (task == "dump") successDumpProcess(dumpOutput()) else RemoteConfigTestProcess()
        }
        val (controller, fragment) = launchFragment(restoredEditFragment())
        try {
            awaitCondition { uiStateOf(fragment) != null }
            setField(fragment, "url", "http://new.invalid")
            setField(fragment, "pass", "new-clear-secret")
            fragment.setSearchterm("url")
            assertTrue(fragment.onOptionsItemSelected(RoboMenuItem(R.id.action_toggle_advanced)))
            assertEquals("url", uiStateOf(fragment)?.query)
            assertTrue(uiStateOf(fragment)?.showAdvanced == true)
            assertEquals(1, configCalls("dump").size)

            controller.recreate()
            idleMain()
            val restored =
                controller.get().supportFragmentManager.findFragmentByTag(TAG) as DynamicRemoteConfigFragment
            awaitCondition { uiStateOf(restored) != null }
            val state = checkNotNull(uiStateOf(restored))
            assertEquals(1, configCalls("dump").size)
            assertFalse(isLoading(restored))
            assertTrue(state.isEdit)
            assertTrue(state.nameLocked)
            assertEquals("backup", state.remoteName)
            assertEquals("url", state.query)
            assertTrue(state.showAdvanced)
            assertEquals("http://new.invalid", state.values["url"])
            assertNull(state.values["pass"])
            assertEquals(setOf("pass"), state.credentialReentryFields)
            assertEquals(setOf("pass"), state.missingRequiredFields)
            assertTrue(state.discardedSecretFields.contains("pass"))

            val bundle = Bundle()
            restored.onSaveInstanceState(bundle)
            val serialized =
                bundle.keySet().flatMap { key ->
                    @Suppress("UNCHECKED_CAST")
                    when (val value = bundle.get(key)) {
                        is String -> listOf(value)
                        is ArrayList<*> -> value.filterIsInstance<String>()
                        else -> emptyList()
                    }
                }
            assertFalse(serialized.any { it.contains("new-clear-secret") || it.contains("existing-pass") })
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Suppress("DEPRECATION")
    private fun Bundle.allStrings(): List<String> =
        keySet().flatMap { key ->
            @Suppress("UNCHECKED_CAST")
            when (val value = get(key)) {
                is String -> listOf(value)
                is ArrayList<*> -> value.filterIsInstance<String>()
                else -> emptyList()
            }
        }

    private fun managedSecretsDump(
        managedToken: String,
        managedClientSecret: String,
    ): String =
        JSONObject(dumpOutput())
            .getJSONObject("backup")
            .put("token", managedToken)
            .put("client_secret", managedClientSecret)
            .let { JSONObject().put("backup", it).toString() }

    private fun assertSavedStateOmits(
        fragment: DynamicRemoteConfigFragment,
        vararg secrets: String,
    ) {
        val bundle = Bundle()
        fragment.onSaveInstanceState(bundle)
        assertFalse(bundle.allStrings().any { text -> secrets.any { text.contains(it) } })
    }

    private fun assertRestoredSearchRotatedState(
        state: RemoteConfigFormState,
        managedToken: String,
        managedClientSecret: String,
    ) {
        assertEquals("url", state.query)
        assertFalse(state.showAdvanced)
        assertEquals("http://new.invalid", state.values["url"])
        assertNull(state.values["pass"])
        assertNull(state.values["token"])
        assertNull(state.values["client_secret"])
        assertFalse(
            state.values.values.any {
                it.contains(managedToken) || it.contains(managedClientSecret)
            },
        )
        assertEquals(setOf("pass"), state.credentialReentryFields)
        assertEquals(setOf("pass"), state.missingRequiredFields)
        assertOptionVisible(state, "url")
        assertOptionVisible(state, "pass")
        assertFalse(
            visibleProviderOptions(
                state.options,
                state.query,
                state.showAdvanced,
                state.revealedFields,
            ).any { it.name == "advanced_opt" },
        )
    }

    private fun assertUpdateOmitsManagedSecrets(
        update: List<String>,
        managedToken: String,
        managedClientSecret: String,
    ) {
        assertFalse(update.contains("token"))
        assertFalse(update.contains("client_secret"))
        assertFalse(update.any { it.contains(managedToken) || it.contains(managedClientSecret) })
    }

    @Test
    fun rotationWithActiveSearchCollapsedAdvancedAndManagedOptionRestoresValuesWithoutLeakingSecrets() {
        val managedToken = "managed-refresh-token"
        val managedClientSecret = "managed-client-secret"
        val updateProcess = RemoteConfigTestProcess(exitCode = 0)
        handler = { task, _ ->
            when (task) {
                "dump" -> successDumpProcess(managedSecretsDump(managedToken, managedClientSecret))
                "update" -> updateProcess
                else -> RemoteConfigTestProcess()
            }
        }
        val (controller, fragment) = launchFragment(restoredEditFragment())
        try {
            awaitCondition { uiStateOf(fragment) != null }
            setField(fragment, "url", "http://new.invalid")
            fragment.setSearchterm("url")
            assertFalse(checkNotNull(uiStateOf(fragment)).showAdvanced)
            assertEquals(1, configCalls("dump").size)

            controller.recreate()
            idleMain()
            val restored =
                controller.get().supportFragmentManager.findFragmentByTag(TAG) as DynamicRemoteConfigFragment
            awaitCondition { uiStateOf(restored) != null }
            val state = checkNotNull(uiStateOf(restored))
            assertEquals(1, configCalls("dump").size)
            assertRestoredSearchRotatedState(state, managedToken, managedClientSecret)
            assertSavedStateOmits(restored, managedToken, managedClientSecret)

            setField(restored, "pass", "reentered-secret")
            submit(restored)
            awaitCondition { controller.get().isFinishing }
            val update = configCalls("update").single()
            assertEquals("http://new.invalid", optionValue(update, "url"))
            assertEquals("reentered-secret", optionValue(update, "pass"))
            assertUpdateOmitsManagedSecrets(update, managedToken, managedClientSecret)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun secretReentryBlocksSubmissionAndAllowsUpdateAfterReentry() {
        val updateProcess = RemoteConfigTestProcess(exitCode = 0)
        handler = { task, _ ->
            when (task) {
                "dump" -> successDumpProcess(dumpOutput())
                "update" -> updateProcess
                else -> RemoteConfigTestProcess()
            }
        }
        val (controller, fragment) = launchFragment(restoredEditFragment())
        try {
            awaitCondition { uiStateOf(fragment) != null }
            controller.recreate()
            idleMain()
            val restored =
                controller.get().supportFragmentManager.findFragmentByTag(TAG) as DynamicRemoteConfigFragment
            awaitCondition { uiStateOf(restored) != null }
            val restoredState = checkNotNull(uiStateOf(restored))
            assertTrue(restoredState.credentialReentryFields.contains("pass"))
            assertTrue(restoredState.missingRequiredFields.contains("pass"))
            assertEquals(1, configCalls("dump").size)

            submit(restored)
            idleMain()
            assertEquals(0, configCalls("update").size)
            assertFalse(controller.get().isFinishing)
            assertEquals(setOf("pass"), uiStateOf(restored)?.missingRequiredFields)
            assertTrue(uiStateOf(restored)?.revealedFields?.contains("pass") == true)

            setField(restored, "pass", "new-secret")
            submit(restored)
            awaitCondition { controller.get().isFinishing }
            val update = configCalls("update").single()
            assertTrue(update.contains("update"))
            assertEquals("backup", update[update.indexOf("update") + 1])
            assertEquals("new-secret", optionValue(update, "pass"))
            assertEquals("http://old.invalid", optionValue(update, "url"))
            assertFalse(update.contains("--obscure"))
            assertTrue(updateProcess.waitStarted.count == 0L)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun failedSubmissionResetsStateIgnoresDuplicatesAndAllowsRetry() {
        val releaseFirst = CountDownLatch(1)
        val firstProcess =
            RemoteConfigTestProcess(
                waitAction = {
                    releaseFirst.await(5, TimeUnit.SECONDS)
                    1
                },
            )
        val secondProcess = RemoteConfigTestProcess(exitCode = 0)
        val createCalls = AtomicInteger()
        handler = { task, _ ->
            if (task == "create") {
                if (createCalls.incrementAndGet() == 1) firstProcess else secondProcess
            } else {
                RemoteConfigTestProcess()
            }
        }
        val (controller, fragment) = launchFragment(DynamicRemoteConfigFragment("webdav"))
        try {
            awaitCondition { uiStateOf(fragment) != null }
            setRemoteName(fragment, "backup")
            setField(fragment, "url", "http://example.invalid")
            setField(fragment, "pass", "secret")
            submit(fragment)
            awaitCondition {
                firstProcess.waitStarted.count == 0L &&
                    uiStateOf(fragment)?.isSubmitting == true
            }
            val callsWhileRunning = configCalls("create").size

            submit(fragment)
            idleMain()
            assertEquals(callsWhileRunning, configCalls("create").size)
            releaseFirst.countDown()
            awaitCondition { uiStateOf(fragment)?.isSubmitting == false }
            assertEquals(1, configCalls("create").size)
            assertFalse(controller.get().isFinishing)
            assertEquals("backup", uiStateOf(fragment)?.remoteName)
            assertEquals("http://example.invalid", uiStateOf(fragment)?.values?.get("url"))

            submit(fragment)
            awaitCondition { controller.get().isFinishing }
            val createCalls = configCalls("create")
            assertEquals(2, createCalls.size)
            assertCreateArgs(createCalls[1])
        } finally {
            releaseFirst.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun rotationDuringActiveSubmissionCancelsProcessAndRestoresInterruptedMarker() {
        val firstProcess =
            RemoteConfigTestProcess(
                waitAction = {
                    Thread.sleep(60_000)
                    0
                },
            )
        val secondProcess = RemoteConfigTestProcess(exitCode = 0)
        val createCalls = AtomicInteger()
        handler = { task, _ ->
            if (task == "create") {
                if (createCalls.incrementAndGet() == 1) firstProcess else secondProcess
            } else {
                RemoteConfigTestProcess()
            }
        }
        val (controller, fragment) = launchFragment(DynamicRemoteConfigFragment("webdav"))
        try {
            awaitCondition { uiStateOf(fragment) != null }
            setRemoteName(fragment, "backup")
            setField(fragment, "url", "http://example.invalid")
            setField(fragment, "pass", "secret")
            submit(fragment)
            awaitCondition {
                firstProcess.waitStarted.count == 0L &&
                    uiStateOf(fragment)?.isSubmitting == true
            }
            assertEquals(1, configCalls("create").size)

            controller.recreate()
            idleMain()
            val restored =
                controller.get().supportFragmentManager.findFragmentByTag(TAG) as DynamicRemoteConfigFragment
            awaitCondition { uiStateOf(restored) != null && firstProcess.destroyed }
            val restoredState = checkNotNull(uiStateOf(restored))
            assertTrue(restoredState.submissionInterrupted)
            assertFalse(restoredState.isSubmitting)
            assertFalse(restoredState.authInProgress)
            assertEquals("backup", restoredState.remoteName)
            assertEquals("http://example.invalid", restoredState.values["url"])
            assertNull(restoredState.values["pass"])
            assertTrue(restoredState.credentialReentryFields.contains("pass"))
            assertTrue(restoredState.missingRequiredFields.contains("pass"))
            assertEquals(1, configCalls("create").size)

            setField(restored, "pass", "reentered-secret")
            submit(restored)
            awaitCondition { controller.get().isFinishing }
            assertEquals(2, configCalls("create").size)
            assertEquals(
                "reentered-secret",
                optionValue(configCalls("create")[1], "pass"),
            )
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun missingRequiredFieldRevealQueryAndAdvancedSurviveRotationWithoutSubmitting() {
        handler = { _, _ -> RemoteConfigTestProcess() }
        val (controller, fragment) = launchFragment(DynamicRemoteConfigFragment("webdav"))
        try {
            awaitCondition { uiStateOf(fragment) != null }
            setRemoteName(fragment, "backup")
            fragment.setSearchterm("advanced_opt")
            assertTrue(fragment.onOptionsItemSelected(RoboMenuItem(R.id.action_toggle_advanced)))
            assertFalse(
                visibleProviderOptions(
                    checkNotNull(uiStateOf(fragment)).options,
                    "advanced_opt",
                    false,
                    emptySet(),
                ).any { it.name == "url" },
            )

            submit(fragment)
            idleMain()
            assertEquals(0, configCalls("create").size)
            val validated = checkNotNull(uiStateOf(fragment))
            assertEquals(setOf("url", "pass"), validated.missingRequiredFields)
            assertTrue(validated.revealedFields.contains("url"))
            assertOptionVisible(validated, "url")
            assertOptionVisible(validated, "advanced_opt")

            controller.recreate()
            idleMain()
            val restored =
                controller.get().supportFragmentManager.findFragmentByTag(TAG) as DynamicRemoteConfigFragment
            awaitCondition { uiStateOf(restored) != null }
            val state = checkNotNull(uiStateOf(restored))
            assertEquals("backup", state.remoteName)
            assertEquals("advanced_opt", state.query)
            assertTrue(state.showAdvanced)
            assertEquals(setOf("url", "pass"), state.missingRequiredFields)
            assertTrue(state.revealedFields.contains("url"))
            assertOptionVisible(state, "url")
            assertEquals(0, configCalls("create").size)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun assertCreateArgs(args: List<String>) {
        assertEquals("backup", args[args.indexOf("create") + 1])
        assertEquals("webdav", args[args.indexOf("create") + 2])
        assertEquals("http://example.invalid", optionValue(args, "url"))
    }

    private fun assertOptionVisible(
        state: RemoteConfigFormState,
        name: String,
    ) {
        assertTrue(
            visibleProviderOptions(state.options, state.query, state.showAdvanced, state.revealedFields)
                .any { it.name == name },
        )
    }

    private companion object {
        const val TAG = "dynamic-config"
    }
}
