package ca.pkay.rcloneexplorer.process

import android.system.Os
import android.system.OsConstants

/**
 * Forces termination of an Android child process.
 *
 * Android's `java.lang.Process.destroyForcibly()` default implementation only calls
 * `destroy()` and returns this; the platform process implementation does not override it with
 * SIGKILL. Reflection therefore appears to succeed while still sending only SIGTERM. Extract the
 * child PID and send SIGKILL through [Os.kill] (available since API 21). If the PID cannot be
 * obtained or SIGKILL delivery fails, fall back to `destroyForcibly()` where the runtime implements
 * it, then to `destroy()` only when `destroyForcibly()` is unavailable (not when it throws, because
 * callers normally attempted a graceful `destroy()` before invoking the killer). The return value
 * is true only when SIGKILL was actually delivered.
 */
internal class ProcessForceKiller(
    private val pidExtractor: (Process) -> Long? = ::extractProcessId,
    private val sigkillSender: (Long) -> Boolean = ::sendSigkill,
    private val destroyForciblyInvoker: (Process) -> Boolean = ::invokeDestroyForcibly,
    private val destroyInvoker: (Process) -> Unit = { process -> runCatching { process.destroy() } },
) {
    fun forceKill(process: Process): Boolean {
        val pid = runCatching { pidExtractor(process) }.getOrNull()
        val killedBySignal =
            pid != null &&
                pid > 0L &&
                pid <= Int.MAX_VALUE &&
                runCatching { sigkillSender(pid) }.getOrDefault(false)
        if (killedBySignal) {
            return true
        }
        val forcibly = runCatching { destroyForciblyInvoker(process) }
        if (forcibly.getOrNull() == false) {
            runCatching { destroyInvoker(process) }
        }
        return false
    }
}

internal fun extractProcessId(process: Process): Long? {
    val pidMethod =
        runCatching { Process::class.java.getMethod("pid") }.getOrNull()
            ?: runCatching {
                process.javaClass.getMethod("pid").also { it.isAccessible = true }
            }.getOrNull()
    val fromMethod =
        pidMethod?.let { method ->
            runCatching {
                (method.invoke(process) as? Number)?.toLong()?.takeIf { it > 0 }
            }.getOrNull()
        }
    return fromMethod ?: extractPidFromField(process) ?: extractPidFromToString(process)
}

private fun extractPidFromField(process: Process): Long? {
    var type: Class<*>? = process.javaClass
    while (type != null && type != Process::class.java) {
        val fromField =
            runCatching {
                val field = type.getDeclaredField("pid")
                field.isAccessible = true
                (field.get(process) as? Number)?.toLong()?.takeIf { it > 0 }
            }.getOrNull()
        if (fromField != null) return fromField
        type = type.superclass
    }
    return null
}

private fun extractPidFromToString(process: Process): Long? {
    val rendered = runCatching { process.toString() }.getOrDefault("")
    return PROCESS_PID_PATTERN
        .find(rendered)
        ?.groupValues
        ?.getOrNull(1)
        ?.toLongOrNull()
        ?.takeIf { it > 0 }
}

private fun sendSigkill(pid: Long): Boolean =
    runCatching {
        Os.kill(pid.toInt(), OsConstants.SIGKILL)
        true
    }.getOrDefault(false)

private fun invokeDestroyForcibly(process: Process): Boolean {
    val method =
        runCatching { Process::class.java.getMethod("destroyForcibly") }.getOrNull()
            ?: runCatching {
                process.javaClass.getMethod("destroyForcibly").also { it.isAccessible = true }
            }.getOrNull()
            ?: return false
    return method.invoke(process) != null
}

internal val defaultProcessForceKiller = ProcessForceKiller()

private val PROCESS_PID_PATTERN = Regex("""\bpid=(\d+)""")
