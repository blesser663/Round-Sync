package ca.pkay.rcloneexplorer.config

import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal class RcloneLocalAliasOperations(
    private val rclone: Rclone,
) : LocalAliasOperations {
    override suspend fun configOf(remoteId: String): Map<String, String>? =
        inConfigTransaction {
            val output =
                AliasProcessSupport.capture(rclone.config("dump", emptyList()))
                    ?: throw LocalAliasRefreshException("Could not read rclone config for $remoteId")
            if (output.exitCode != 0) {
                FLog.w(TAG, "rclone config dump ended with exit code %d", output.exitCode)
                throw LocalAliasRefreshException("Could not read rclone config for $remoteId")
            }
            val selected =
                try {
                    JSONObject(output.stdout).optJSONObject(remoteId)
                } catch (e: JSONException) {
                    throw LocalAliasRefreshException("Invalid rclone config output", e)
                } ?: return@inConfigTransaction null
            val options = HashMap<String, String>()
            val keys = selected.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                options[key] = selected.optString(key)
            }
            options
        }

    override suspend fun createAlias(alias: LocalAliasDescriptor): Boolean =
        inConfigTransaction {
            awaitSuccess(rclone.configCreate(alias.createOptions.toMutableList()))
        }

    override suspend fun updateAlias(alias: LocalAliasDescriptor): Boolean =
        inConfigTransaction {
            awaitSuccess(rclone.config("update", alias.updateOptions))
        }

    override suspend fun deleteAlias(remoteId: String): Boolean =
        inConfigTransaction {
            val existed = configOf(remoteId) != null
            val exitCode = AliasProcessSupport.await(rclone.config("delete", listOf(remoteId)))
            if (exitCode != null && exitCode != 0) {
                FLog.w(TAG, "rclone config delete ended with exit code %d", exitCode)
            }
            !existed || configOf(remoteId) == null
        }

    override suspend fun restoreAlias(
        remoteId: String,
        config: Map<String, String>,
    ): Boolean =
        inConfigTransaction {
            val type = config["type"] ?: return@inConfigTransaction false
            val existing = configOf(remoteId)
            val options = mutableListOf(remoteId)
            if (existing == null) {
                options.add(type)
            }
            config.forEach { (key, value) ->
                if (key != "type" && key != Rclone.RCLONE_CONFIG_NAME_KEY) {
                    options.add(key)
                    options.add(value)
                }
            }
            val process =
                if (existing == null) {
                    rclone.configCreate(options)
                } else {
                    rclone.config("update", options)
                }
            awaitSuccess(process)
        }

    private suspend fun <T> inConfigTransaction(block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            ConfigFileCoordinator.withTransaction { block() }
        }

    private suspend fun awaitSuccess(process: Process?): Boolean {
        val exitCode = AliasProcessSupport.await(process) ?: return false
        if (exitCode != 0) {
            FLog.w(TAG, "rclone config process ended with exit code %d", exitCode)
        }
        return exitCode == 0
    }

    private companion object {
        const val TAG = "LocalAliasManager"
    }
}
