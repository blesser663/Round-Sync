package ca.pkay.rcloneexplorer.config

import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal class AliasCommandHarness {
    val configs = mutableMapOf<String, Map<String, String>>()
    val mutations = mutableListOf<String>()

    @Volatile
    private var started = CountDownLatch(0)

    @Volatile
    private var release = CountDownLatch(0)

    fun prepareBlockingMutation(): CountDownLatch {
        started = CountDownLatch(1)
        release = CountDownLatch(1)
        return started
    }

    fun releaseBlockingMutation() {
        release.countDown()
    }

    fun executor(): ProcessExecutor =
        ProcessExecutor { args, _ ->
            val configIndex = args.indexOf("config")
            val task = args[configIndex + 1]
            val remoteId = args.getOrNull(configIndex + 2)
            if (task == "dump") {
                val dump =
                    synchronized(configs) {
                        JSONObject()
                            .apply {
                                configs.forEach { (id, values) -> put(id, JSONObject(values)) }
                            }.toString()
                    }
                OutputProcess(dump)
            } else {
                mutations += "$task:$remoteId"
                val startedLatch = started
                val releaseLatch = release
                OutputProcess(
                    waitAction = {
                        startedLatch.countDown()
                        releaseLatch.await(5, TimeUnit.SECONDS)
                        if (task == "delete" && remoteId != null) {
                            synchronized(configs) { configs.remove(remoteId) }
                        }
                        0
                    },
                )
            }
        }
}

internal class OutputProcess(
    private val outputText: String = "",
    private val waitAction: () -> Int = { 0 },
) : Process() {
    private val output = ByteArrayInputStream(outputText.toByteArray())

    override fun waitFor(): Int = waitAction()

    override fun exitValue(): Int = 0

    override fun destroy() = Unit

    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

    override fun getInputStream(): InputStream = output

    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
}

internal class DestroyAwareProcess(
    private val waitAction: (DestroyAwareProcess) -> Int,
) : Process() {
    val destroyed = AtomicBoolean(false)

    override fun waitFor(): Int = waitAction(this)

    override fun destroy() {
        destroyed.set(true)
    }

    override fun exitValue(): Int = 0

    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

    override fun getInputStream(): InputStream = ByteArrayInputStream("{}".toByteArray())

    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
}

@Suppress("LongParameterList")
internal class FakeAliasOperations(
    val failOnCreate: String? = null,
    val cancelOnCreate: String? = null,
    val failOnDelete: String? = null,
    val cancelOnDelete: String? = null,
    val cancelOnUpdate: String? = null,
    val configFailureOn: String? = null,
    private val createGate: CountDownLatch? = null,
    private val createEntered: CountDownLatch? = null,
    private val deleteGate: CountDownLatch? = null,
    private val deleteEntered: CountDownLatch? = null,
) : LocalAliasOperations {
    val configs = mutableMapOf<String, Map<String, String>>()
    val events = mutableListOf<String>()
    val active = AtomicInteger(0)
    val maxActive = AtomicInteger(0)

    override suspend fun configOf(remoteId: String): Map<String, String>? {
        if (remoteId == configFailureOn) {
            error("config read failed for $remoteId")
        }
        return configs[remoteId]
    }

    override suspend fun createAlias(alias: LocalAliasDescriptor): Boolean {
        val current = active.incrementAndGet()
        maxActive.accumulateAndGet(current) { previous, value -> maxOf(previous, value) }
        try {
            events += "create:${alias.id}"
            if (alias.id == cancelOnCreate) {
                throw CancellationException("cancelled during create")
            }
            createEntered?.countDown()
            createGate?.await(2, TimeUnit.SECONDS)
            if (alias.id == failOnCreate) return false
            configs[alias.id] = mapOf("type" to "alias", "remote" to alias.path)
            return true
        } finally {
            active.decrementAndGet()
        }
    }

    override suspend fun updateAlias(alias: LocalAliasDescriptor): Boolean {
        events += "update:${alias.id}"
        if (alias.id == cancelOnUpdate) {
            throw CancellationException("cancelled during update")
        }
        configs[alias.id] = mapOf("type" to "alias", "remote" to alias.path)
        return true
    }

    override suspend fun deleteAlias(remoteId: String): Boolean {
        events += "delete:$remoteId"
        if (remoteId == cancelOnDelete) {
            throw CancellationException("cancelled during delete")
        }
        if (remoteId == failOnDelete) return false
        deleteEntered?.countDown()
        deleteGate?.await(2, TimeUnit.SECONDS)
        configs.remove(remoteId)
        return true
    }

    override suspend fun restoreAlias(
        remoteId: String,
        config: Map<String, String>,
    ): Boolean {
        events += "restore:$remoteId"
        configs[remoteId] = config
        return true
    }
}
