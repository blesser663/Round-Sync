package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncWorkerOutcomeHandlerTest {
    private class RecordingPresenter : SyncResultPresenter {
        val events = mutableListOf<String>()

        override suspend fun showCancelled(
            title: String,
            notificationId: Int,
            taskId: Long,
        ) {
            events += "cancelled:$notificationId:$taskId:$title"
        }

        override suspend fun showSuccess(
            title: String,
            notificationId: Int,
            taskId: Long,
        ) {
            events += "success:$notificationId:$taskId:$title"
        }

        override suspend fun showFail(
            title: String,
            notificationId: Int,
            taskId: Long,
            content: String,
        ) {
            events += "fail:$notificationId:$taskId:$title:$content"
        }
    }

    private class RecordingFormatter(
        private val content: String? = null,
    ) : SyncOutcomeFormatter {
        val logs = mutableListOf<String>()

        override fun failureContent(reason: SyncWorker.FailureReason): String? = content?.let { "$it:$reason" }

        override fun log(message: String) {
            logs += "L:$message"
        }

        override fun logWarning(message: String) {
            logs += "W:$message"
        }
    }

    private class FakeRuntime(
        var current: Boolean = true,
        var persist: Boolean = true,
    ) : SyncPostSyncRuntime {
        var persistCalls = 0
        val updatedReasons = mutableListOf<SyncWorker.FailureReason>()

        override fun nextNotificationId(): Int = 99

        override suspend fun isRequestGenerationCurrent(): Boolean = current

        override suspend fun persistCompletedTask(): Boolean {
            persistCalls++
            return persist
        }

        override fun updateFailureReason(reason: SyncWorker.FailureReason) {
            updatedReasons += reason
        }
    }

    private fun task(
        successFollowup: Long? = 9L,
        failureFollowup: Long? = 8L,
        chain: List<Long> = emptyList(),
    ): SyncOutcomeTask =
        SyncOutcomeTask(
            taskId = 42L,
            title = "Photos",
            followupChain = chain,
            successFollowup = successFollowup,
            failureFollowup = failureFollowup,
        )

    @Test
    fun successfulPostSyncPersistsPresentsAndSchedulesSuccessFollowup() =
        runBlocking {
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val runtime = FakeRuntime()
            val handler =
                SyncOutcomeHandler(
                    task = task(),
                    presenter = presenter,
                    scheduleFollowup = { id, chain -> followups += id to chain },
                    formatter = RecordingFormatter(),
                )

            val reason =
                handler.postSync(
                    initialReason = SyncWorker.FailureReason.NO_FAILURE,
                    processExitedSuccessfully = false,
                    runtime = runtime,
                )

            assertEquals(SyncWorker.FailureReason.NO_FAILURE, reason)
            assertEquals(1, runtime.persistCalls)
            assertEquals(listOf("success:99:42:Photos"), presenter.events)
            assertEquals(listOf(9L to listOf(42L)), followups)
            assertTrue(runtime.updatedReasons.isEmpty())
        }

    @Test
    fun staleGenerationPresentsCancellationWithoutPersistenceOrFollowup() =
        runBlocking {
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val runtime = FakeRuntime(current = false)
            val handler =
                SyncOutcomeHandler(
                    task = task(),
                    presenter = presenter,
                    scheduleFollowup = { id, chain -> followups += id to chain },
                    formatter = RecordingFormatter("failed"),
                )

            val reason =
                handler.postSync(
                    initialReason = SyncWorker.FailureReason.NO_FAILURE,
                    processExitedSuccessfully = false,
                    runtime = runtime,
                )

            assertEquals(SyncWorker.FailureReason.STALE_CONFIGURATION, reason)
            assertEquals(0, runtime.persistCalls)
            assertEquals(
                listOf(SyncWorker.FailureReason.STALE_CONFIGURATION),
                runtime.updatedReasons,
            )
            assertEquals(listOf("cancelled:99:42:Photos"), presenter.events)
            assertTrue(followups.isEmpty())
        }

    @Test
    fun persistenceFailurePresentsFailureAndSchedulesFailureFollowup() =
        runBlocking {
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val runtime = FakeRuntime(persist = false)
            val handler =
                SyncOutcomeHandler(
                    task = task(),
                    presenter = presenter,
                    scheduleFollowup = { id, chain -> followups += id to chain },
                    formatter = RecordingFormatter("failed"),
                )

            val reason =
                handler.postSync(
                    initialReason = SyncWorker.FailureReason.NO_FAILURE,
                    processExitedSuccessfully = true,
                    runtime = runtime,
                )

            assertEquals(SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED, reason)
            assertEquals(
                listOf(SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED),
                runtime.updatedReasons,
            )
            assertEquals(
                listOf(
                    "fail:99:42:Photos:failed:INITIALIZATION_PERSISTENCE_FAILED",
                ),
                presenter.events,
            )
            assertEquals(listOf(8L to listOf(42L)), followups)
        }

    @Test
    fun cancelledOutcomePresentsCancellationWithoutFailureFollowup() =
        runBlocking {
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val runtime = FakeRuntime()
            val handler =
                SyncOutcomeHandler(
                    task = task(),
                    presenter = presenter,
                    scheduleFollowup = { id, chain -> followups += id to chain },
                    formatter = RecordingFormatter("failed"),
                )

            val reason =
                handler.postSync(
                    initialReason = SyncWorker.FailureReason.CANCELLED,
                    processExitedSuccessfully = false,
                    runtime = runtime,
                )

            assertEquals(SyncWorker.FailureReason.CANCELLED, reason)
            assertEquals(listOf("cancelled:99:42:Photos"), presenter.events)
            assertTrue(followups.isEmpty())
        }

    @Test
    fun staleConfigurationFailurePresentsCancellationWithoutContentOrFollowup() =
        runBlocking {
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val formatter = RecordingFormatter("failed")
            val handler =
                SyncOutcomeHandler(
                    task = task(),
                    presenter = presenter,
                    scheduleFollowup = { id, chain -> followups += id to chain },
                    formatter = formatter,
                )

            val reason =
                handler.postSync(
                    initialReason = SyncWorker.FailureReason.STALE_CONFIGURATION,
                    processExitedSuccessfully = false,
                    runtime = FakeRuntime(),
                )

            assertEquals(SyncWorker.FailureReason.STALE_CONFIGURATION, reason)
            assertEquals(listOf("cancelled:99:42:Photos"), presenter.events)
            assertTrue(followups.isEmpty())
            assertTrue(formatter.logs.isEmpty())
        }

    @Test
    fun blockedFailureFollowupLogsAndDoesNotSchedule() =
        runBlocking {
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val formatter = RecordingFormatter("failed")
            val handler =
                SyncOutcomeHandler(
                    task = task(chain = List(SyncFollowupChain.MAX_DEPTH) { it.toLong() }),
                    presenter = presenter,
                    scheduleFollowup = { id, chain -> followups += id to chain },
                    formatter = formatter,
                )

            val reason =
                handler.postSync(
                    initialReason = SyncWorker.FailureReason.RCLONE_ERROR,
                    processExitedSuccessfully = false,
                    runtime = FakeRuntime(),
                )

            assertEquals(SyncWorker.FailureReason.RCLONE_ERROR, reason)
            assertEquals(
                listOf("fail:99:42:Photos:failed:RCLONE_ERROR"),
                presenter.events,
            )
            assertTrue(followups.isEmpty())
            assertEquals(
                listOf("L:Blocked follow-up chain exceeding ${SyncFollowupChain.MAX_DEPTH} tasks"),
                formatter.logs,
            )
        }

    @Test
    fun staleFollowupLogsWarningAndDoesNotSchedule() =
        runBlocking {
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val formatter = RecordingFormatter("failed")
            val runtime = FakeRuntime()
            var currentChecks = 0
            val gatedRuntime =
                object : SyncPostSyncRuntime by runtime {
                    override suspend fun isRequestGenerationCurrent(): Boolean {
                        currentChecks++
                        return currentChecks == 1
                    }
                }
            val handler =
                SyncOutcomeHandler(
                    task = task(failureFollowup = 8L),
                    presenter = presenter,
                    scheduleFollowup = { id, chain -> followups += id to chain },
                    formatter = formatter,
                )

            // Success persistence consumes the first generation check, then the
            // follow-up gate observes a configuration change.
            val reason =
                handler.postSync(
                    initialReason = SyncWorker.FailureReason.NO_FAILURE,
                    processExitedSuccessfully = false,
                    runtime = gatedRuntime,
                )

            assertEquals(SyncWorker.FailureReason.NO_FAILURE, reason)
            assertEquals(listOf("success:99:42:Photos"), presenter.events)
            assertTrue(followups.isEmpty())
            assertEquals(
                listOf("W:Dropping stale follow-up request after configuration change"),
                formatter.logs,
            )
        }
}
