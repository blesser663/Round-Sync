package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.rclone.RemoteLookupResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncWorkerTaskResolverTest {
    @Test
    fun taskLoaderPrefersEphemeralJsonOverPersistentLookup() =
        runBlocking {
            val persistent = Task(7L).apply { title = "Persistent" }
            var lookups = 0
            var errors = 0
            val loaded =
                SyncTaskLoader.load(
                    taskId = 7L,
                    ephemeralTaskJson = """{"id":9,"title":"Ephemeral","remoteId":"drive"}""",
                    lookupTask = {
                        lookups++
                        persistent
                    },
                    onDeserializeError = { errors++ },
                )
            assertEquals(1, lookups)
            assertEquals(0, errors)
            assertEquals(9L, loaded?.id)
            assertEquals("Ephemeral", loaded?.title)
        }

    @Test
    fun taskLoaderKeepsPersistentTaskForEmptyOrMalformedEphemeralJson() =
        runBlocking {
            val persistent = Task(7L).apply { title = "Persistent" }
            var errors = 0
            val empty =
                SyncTaskLoader.load(
                    taskId = 7L,
                    ephemeralTaskJson = "",
                    lookupTask = { persistent },
                    onDeserializeError = { errors++ },
                )
            assertSame(persistent, empty)
            assertEquals(0, errors)

            val malformed =
                SyncTaskLoader.load(
                    taskId = 7L,
                    ephemeralTaskJson = "{not-json}",
                    lookupTask = { persistent },
                    onDeserializeError = { errors++ },
                )
            assertSame(persistent, malformed)
            assertEquals(1, errors)

            val malformedOnly =
                SyncTaskLoader.load(
                    taskId = null,
                    ephemeralTaskJson = "{not-json}",
                    lookupTask = { error("unexpected task lookup") },
                    onDeserializeError = { errors++ },
                )
            assertNull(malformedOnly)
            assertEquals(2, errors)
        }

    @Test
    fun storedEphemeralTargetMustMatchRemoteAndRemainUnchanged() =
        runBlocking {
            val logs = mutableListOf<String>()
            val resolver = SyncTargetResolver(log = { logs += it }, logError = { logs += "E:$it" })
            val stored = SyncRemoteTarget.create("drive", false, listOf("docs"))
            val valid =
                Task(1L).apply {
                    remoteId = "drive"
                    syncTarget = stored
                }
            assertEquals(
                SyncTargetResolution.Ready(stored),
                resolver.ensureEphemeralTarget(valid) { error("unexpected lookup") },
            )
            assertTrue(logs.isEmpty())

            val invalid = Task(2L).apply { remoteId = "other" }
            invalid.syncTarget = stored
            assertEquals(
                SyncTargetResolution.Failed(SyncWorker.FailureReason.INVALID_SYNC_TARGET),
                resolver.ensureEphemeralTarget(invalid) { error("unexpected lookup") },
            )
            assertTrue(logs.isEmpty())
        }

    @Test
    fun legacyEphemeralTargetReconstructsAndMutatesTaskRemoteType() =
        runBlocking {
            val logs = mutableListOf<String>()
            val resolver = SyncTargetResolver(log = { logs += it }, logError = { logs += "E:$it" })
            val task =
                Task(3L).apply {
                    remoteId = "drive"
                    remoteType = 0
                    remotePath = "/photos"
                }
            val remote = RemoteItem("drive", RemoteItem.GOOGLE_DRIVE, "drive")
            val result =
                resolver.ensureEphemeralTarget(task) { RemoteLookupResult.Found(remote) }
            val ready = result as SyncTargetResolution.Ready
            assertNotNull(ready.target)
            assertEquals(listOf("photos"), ready.target?.relativeSegments)
            assertTrue(ready.target?.rootMode == true)
            assertEquals(RemoteItem.GOOGLE_DRIVE, task.remoteType)
            assertEquals(ready.target, task.syncTarget)
            assertTrue(logs.isEmpty())
        }

    @Test
    fun legacySftpAmbiguousPathRequiresReselectionWithLogs() =
        runBlocking {
            val logs = mutableListOf<String>()
            val resolver = SyncTargetResolver(log = { logs += it }, logError = { logs += "E:$it" })
            val task =
                Task(4L).apply {
                    remoteId = "photos"
                    remoteType = 0
                    remotePath = "/home/docs"
                }
            val remote = RemoteItem("photos", RemoteItem.SFTP, "sftp")
            val result =
                resolver.ensureEphemeralTarget(task) { RemoteLookupResult.Found(remote) }
            assertEquals(
                SyncTargetResolution.Failed(
                    SyncWorker.FailureReason.REMOTE_PATH_RESELECTION_REQUIRED,
                ),
                result,
            )
            assertEquals(RemoteItem.SFTP, task.remoteType)
            assertNull(task.syncTarget)
            assertEquals(
                listOf(
                    "E:Sync: legacy ephemeral SFTP path '/home/docs' requires folder reselection",
                    "Sync: remote folder requires reselection",
                ),
                logs,
            )
        }

    @Test
    fun legacyRemoteLookupFailuresReportResolutionFailure() =
        runBlocking {
            val logs = mutableListOf<String>()
            val resolver = SyncTargetResolver(log = { logs += it }, logError = { logs += "E:$it" })
            val task =
                Task(5L).apply {
                    remoteId = "missing"
                    remoteType = 0
                    remotePath = "/photos"
                }
            val missing =
                resolver.ensureEphemeralTarget(task) { RemoteLookupResult.Missing }
            assertEquals(
                SyncTargetResolution.Failed(SyncWorker.FailureReason.REMOTE_RESOLUTION_FAILED),
                missing,
            )
            val failure =
                resolver.ensureEphemeralTarget(task) {
                    RemoteLookupResult.Failure(reason = "catalog offline")
                }
            assertEquals(
                SyncTargetResolution.Failed(SyncWorker.FailureReason.REMOTE_RESOLUTION_FAILED),
                failure,
            )
            assertEquals(
                listOf(
                    "Sync: legacy remote 'missing' is not configured",
                    "Sync: could not resolve legacy remote 'missing': catalog offline",
                ),
                logs,
            )
            val blank =
                Task(6L).apply {
                    remoteId = ""
                    remotePath = "photos"
                }
            assertEquals(
                SyncTargetResolution.Failed(SyncWorker.FailureReason.INVALID_SYNC_TARGET),
                resolver.ensureEphemeralTarget(blank) { error("unexpected lookup") },
            )
        }

    @Test
    fun launchTargetResolutionCoversStructuredEphemeralAndPersistentSftpTasks() =
        runBlocking {
            val logs = mutableListOf<String>()
            val resolver = SyncTargetResolver(log = { logs += it }, logError = { logs += "E:$it" })
            val stored = SyncRemoteTarget.create("drive", true, listOf("photos"))
            val ephemeral =
                Task(10L).apply {
                    remoteId = "drive"
                    syncTarget = stored
                }
            val remote = RemoteItem("drive", RemoteItem.GOOGLE_DRIVE, "drive")
            assertEquals(
                SyncTargetResolution.Ready(stored),
                resolver.resolveLaunchTarget(ephemeral, remote, false) {
                    error("unexpected lookup")
                },
            )
            assertEquals(
                SyncTargetResolution.Ready(null),
                resolver.resolveLaunchTarget(ephemeral, remote, true) {
                    error("unexpected lookup")
                },
            )

            val sftp = RemoteItem("photos", RemoteItem.SFTP, "sftp")
            val task =
                Task(11L).apply {
                    remoteId = "photos"
                    remotePath = "home/docs"
                    remoteRootMode = false
                }
            val ready = resolver.resolveLaunchTarget(task, sftp, true) { error("unexpected lookup") }
            val target = (ready as SyncTargetResolution.Ready).target
            assertEquals(listOf("home", "docs"), target?.relativeSegments)
            assertEquals("photos", target?.remoteName)
            assertTrue(logs.isEmpty())
        }

    @Test
    fun persistentSftpResolutionReportsReselectionAndInvalidTargets() =
        runBlocking {
            val logs = mutableListOf<String>()
            val resolver = SyncTargetResolver(log = { logs += it }, logError = { logs += "E:$it" })
            val sftp = RemoteItem("photos", RemoteItem.SFTP, "sftp")
            val legacy =
                Task(12L).apply {
                    remoteId = "photos"
                    remotePath = "/home"
                    remoteRootMode = null
                }
            assertEquals(
                SyncTargetResolution.Failed(
                    SyncWorker.FailureReason.REMOTE_PATH_RESELECTION_REQUIRED,
                ),
                resolver.resolveLaunchTarget(legacy, sftp, true) { error("unexpected lookup") },
            )
            assertEquals(
                listOf(
                    "E:Sync: legacy SFTP path '/home' requires folder reselection",
                    "Sync: remote folder requires reselection",
                ),
                logs,
            )

            val invalid =
                Task(13L).apply {
                    remoteId = "photos"
                    remotePath = "//other/path"
                    remoteRootMode = false
                }
            assertEquals(
                SyncTargetResolution.Failed(SyncWorker.FailureReason.INVALID_SYNC_TARGET),
                resolver.resolveLaunchTarget(invalid, sftp, true) { error("unexpected lookup") },
            )
            assertEquals(
                listOf(
                    "E:Sync: legacy SFTP path '/home' requires folder reselection",
                    "Sync: remote folder requires reselection",
                    "E:Sync: invalid stored SFTP target '//other/path' rootMode=false",
                    "Sync: invalid stored remote target",
                ),
                logs,
            )

            val legacyFallback =
                Task(14L).apply {
                    remoteId = "photos"
                    remotePath = "home"
                    remoteRootMode = null
                }
            assertEquals(
                SyncTargetResolution.Ready(null),
                resolver.resolveLaunchTarget(legacyFallback, sftp, true) {
                    error("unexpected lookup")
                },
            )
        }
}
