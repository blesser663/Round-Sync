package ca.pkay.rcloneexplorer.saf

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.os.IBinder
import ca.pkay.rcloneexplorer.ConnectionGate
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.Services.RcdService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Owns the asynchronous binding to [RcdService] and exposes the shared rcd client.
 * Late or stale service callbacks are ignored by [ConnectionGate].
 */
internal class RcdSession(
    context: Context,
    private val preferences: SharedPreferences,
    private val scope: CoroutineScope,
    private val gate: ConnectionGate<RcloneRcd> = ConnectionGate(TIMEOUT_MS),
) {
    private val appContext = context.applicationContext

    private val clientLock = Any()

    @Volatile private var connection: ServiceConnection? = null

    @Volatile private var rcdService: RcdService? = null

    @Volatile var client: RcloneRcd? = null
        private set

    /**
     * Monotonic token identifying the current rcd process/client. Pending async jobs are
     * bound to this token so a restarted rcd cannot match a reused bare job id.
     */
    @Volatile var generation: Long = 0L
        private set

    fun acquire(): RcloneRcd? = acquireWithGeneration()?.first

    fun acquireWithGeneration(): Pair<RcloneRcd, Long>? {
        if (!canAcquire()) return null
        val acquired = acquireClient()
        val generation = updateClient(acquired)
        if (acquired != null) {
            rcdService?.onNotifyUse()
        }
        return acquired?.let { it to generation }
    }

    private fun canAcquire(): Boolean =
        preferences.getBoolean(appContext.getString(R.string.pref_key_enable_vcp), false) &&
            android.os.Looper.myLooper() != android.os.Looper.getMainLooper()

    private fun acquireClient(): RcloneRcd? =
        gate.acquire({ it.isAlive() }) { ready ->
            connection?.let { appContext.unbindService(it) }
            connection = null
            val binding =
                object : ServiceConnection {
                    override fun onServiceConnected(
                        name: ComponentName?,
                        service: IBinder?,
                    ) {
                        if (connection !== this) return
                        val owner = (service as? RcdService.RcdBinder)?.getService()
                        rcdService = owner
                        scope.launch {
                            if (connection === this) {
                                val client = runCatching { owner?.getLocalRcd() }.getOrNull()
                                ready(client?.takeIf { it.awaitListening() })
                            }
                        }
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        synchronized(gate) {
                            if (connection === this) {
                                rcdService = null
                                updateClient(null)
                                gate.disconnect()
                            }
                        }
                    }

                    override fun onBindingDied(name: ComponentName?) = onServiceDisconnected(name)

                    override fun onNullBinding(name: ComponentName?) = onServiceDisconnected(name)
                }
            val intent = android.content.Intent(appContext, RcdService::class.java)
            connection = binding
            if (!appContext.bindService(
                    intent,
                    binding,
                    Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
                )
            ) {
                connection = null
                ready(null)
            }
        }

    private fun updateClient(newClient: RcloneRcd?): Long =
        synchronized(clientLock) {
            if (client !== newClient) {
                client = newClient
                generation++
            }
            generation
        }

    fun notifyUseIfReady() {
        if (gate.state == ConnectionGate.State.READY) {
            rcdService?.onNotifyUse()
        }
    }

    fun shutdown() {
        gate.disconnect {
            connection?.let { appContext.unbindService(it) }
            connection = null
            rcdService = null
            updateClient(null)
        }
    }

    companion object {
        private const val TIMEOUT_MS = 3000L
    }
}
