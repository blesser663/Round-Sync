package ca.pkay.rcloneexplorer.config

internal interface LocalAliasOperations {
    suspend fun configOf(remoteId: String): Map<String, String>?

    suspend fun createAlias(alias: LocalAliasDescriptor): Boolean

    suspend fun updateAlias(alias: LocalAliasDescriptor): Boolean

    suspend fun deleteAlias(remoteId: String): Boolean

    suspend fun restoreAlias(
        remoteId: String,
        config: Map<String, String>,
    ): Boolean
}
