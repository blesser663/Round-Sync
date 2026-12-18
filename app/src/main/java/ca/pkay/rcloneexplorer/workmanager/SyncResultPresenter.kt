package ca.pkay.rcloneexplorer.workmanager

internal interface SyncResultPresenter {
    suspend fun showCancelled(
        title: String,
        notificationId: Int,
        taskId: Long,
    )

    suspend fun showSuccess(
        title: String,
        notificationId: Int,
        taskId: Long,
    )

    suspend fun showFail(
        title: String,
        notificationId: Int,
        taskId: Long,
        content: String,
    )
}
