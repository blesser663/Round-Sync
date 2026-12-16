package ca.pkay.rcloneexplorer.saf

import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
class ProviderDocumentOperationsTest {
    private class FakeCache : ProviderDocumentCache {
        val items = HashMap<String, ListItem>()
        val putStickies = ArrayList<Pair<String, ListItem>>()
        val removed = ArrayList<String>()
        val misses = ArrayList<String>()

        override fun findItem(shortDocumentId: String): ListItem? = items[shortDocumentId]

        override fun putSticky(
            shortDocumentId: String,
            item: ListItem,
        ) {
            items[shortDocumentId] = item
            putStickies.add(shortDocumentId to item)
        }

        override fun remove(shortDocumentId: String) {
            removed.add(shortDocumentId)
            items.remove(shortDocumentId)
        }

        override fun onMetadataMiss(shortDocumentId: String) {
            misses.add(shortDocumentId)
        }
    }

    private class FakePermissions : PermissionEnvironment {
        val revoked = ArrayList<String>()

        override fun isGrantAllEnabled(): Boolean = false

        override fun callingPackage(): String? = null

        override fun checkCallingUriPermission(
            uri: Uri,
            modeFlags: Int,
        ): Int = PackageManager.PERMISSION_DENIED

        override fun checkCallingPermission(permission: String): Int = PackageManager.PERMISSION_DENIED

        override fun outgoingPersistedUriPermissions(): List<Uri> = emptyList()

        override fun grantUriPermission(
            packageName: String,
            uri: Uri,
            modeFlags: Int,
        ) = Unit

        override fun revokeDocumentPermission(documentId: String) {
            revoked.add(documentId)
        }
    }

    private class Fixture {
        val client = FakeProviderRcdClient()
        val gateway = FakeProviderRcdGateway(client)
        val cache = FakeCache()
        val permissionsEnvironment = FakePermissions()
        val notifications = ArrayList<Uri>()
        val notifier = DocumentNotifier { notifications.add(it) }
        val operations =
            ProviderDocumentOperations(
                gateway = gateway,
                cache = cache,
                permissions = DocumentPermissionManager(permissionsEnvironment),
                notifier = notifier,
            )
        val calls = ArrayList<Any>()

        init {
            client.onMkDir = { remote, path -> calls.add(listOf("mkdir", remote, path)) }
            client.onMoveFile = { srcRemote, srcPath, dstRemote, dstPath, handler ->
                calls.add(listOf("moveFile", srcRemote, srcPath, dstRemote, dstPath))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
            client.onDeleteFile = { remote, path, handler ->
                calls.add(listOf("deleteFile", remote, path))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
            client.onPurge = { remote, path, handler ->
                calls.add(listOf("purge", remote, path))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
            client.onCopy = { srcFs, dstFs, handler ->
                calls.add(listOf("copy", srcFs, dstFs))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
            client.onCopyFile = { srcRemote, srcPath, dstRemote, dstPath, handler ->
                calls.add(listOf("copyFile", srcRemote, srcPath, dstRemote, dstPath))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
            client.onMove = { srcFs, dstFs, handler ->
                calls.add(listOf("move", srcFs, dstFs))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
        }
    }

    private fun fileItem(
        path: String,
        name: String = path.substringAfterLast('/'),
    ): ListItem =
        ListItem().apply {
            this.path = path
            this.name = name
            mimeType = "text/plain"
            isDir = false
        }

    private fun dirItem(path: String): ListItem =
        fileItem(path, path.substringAfterLast('/')).apply {
            mimeType = DocumentsContract.Document.MIME_TYPE_DIR
            isDir = true
        }

    private fun treeUri(rooted: String): Uri = DocumentsContract.buildTreeDocumentUri(BuildConfig.VCP_AUTHORITY, rooted)

    @Test
    fun createDocumentUsesConflictSuffixForItemNameAndNormalizesParent() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt", "file.txt")

        val created =
            fixture.operations.createDocument(
                "rclone/remotes/remote:/dir",
                "text/plain",
                "file.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/file.txt (2)", created)
        val (cacheId, item) = fixture.cache.putStickies.single()
        assertEquals("remote:/dir/file.txt (2)", cacheId)
        assertEquals("file.txt (2)", item.name)
        assertEquals("dir/file.txt (2)", item.path)
        assertEquals(listOf(treeUri("rclone/remotes/remote:/dir/file.txt (2)")), fixture.notifications)
    }

    @Test
    fun createDocumentSanitizesSlashesAndCreatesDirectoriesThroughRcd() {
        val fixture = Fixture()

        val fileId =
            fixture.operations.createDocument(
                "rclone/remotes/remote:/",
                "text/plain",
                "a/b.txt",
            )
        assertEquals("rclone/remotes/remote:/a_b.txt", fileId)
        assertEquals(
            "a_b.txt",
            fixture.cache.putStickies
                .single()
                .second.name,
        )

        val dirId =
            fixture.operations.createDocument(
                "rclone/remotes/remote:/dir",
                DocumentsContract.Document.MIME_TYPE_DIR,
                "sub",
            )
        assertEquals("rclone/remotes/remote:/dir/sub", dirId)
        assertEquals(listOf("mkdir", "remote", "dir/sub"), fixture.calls.single())
        assertEquals(2, fixture.cache.putStickies.size)
        val (dirCacheId, dirItem) = fixture.cache.putStickies.last()
        assertEquals("remote:/dir/sub", dirCacheId)
        assertTrue(dirItem.isDir)
        assertEquals("sub", dirItem.name)
        assertEquals("dir/sub", dirItem.path)

        fixture.client.onMkDir = { _, _ -> throw FakeRcdOpException("read-only") }
        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.createDocument(
                "rclone/remotes/remote:/dir",
                DocumentsContract.Document.MIME_TYPE_DIR,
                "other",
            )
        }
    }

    @Test
    fun renameDocumentMovesFileRemovesSourceCacheAndNotifiesBothIds() {
        val fixture = Fixture()

        val target =
            fixture.operations.renameDocument(
                "rclone/remotes/remote:/dir/old.txt",
                "new.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/new.txt", target)
        assertEquals(
            listOf("moveFile", "remote", "dir/old.txt", "remote", "dir/new.txt"),
            fixture.calls.single(),
        )
        assertEquals(listOf("remote:/dir/old.txt"), fixture.cache.removed)
        assertEquals(
            listOf(
                treeUri("rclone/remotes/remote:/dir/old.txt"),
                treeUri("rclone/remotes/remote:/dir/new.txt"),
            ),
            fixture.notifications,
        )
        assertTrue(fixture.permissionsEnvironment.revoked.isEmpty())
    }

    @Test
    fun deleteDocumentUsesCacheOnlyAndRevokesPermissionOnSuccess() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")

        fixture.operations.deleteDocument("rclone/remotes/remote:/dir/file.txt")

        assertEquals(listOf("deleteFile", "remote", "dir/file.txt"), fixture.calls.single())
        assertEquals(listOf("remote:/dir/file.txt"), fixture.cache.removed)
        assertEquals(listOf("rclone/remotes/remote:/dir/file.txt"), fixture.permissionsEnvironment.revoked)
        assertEquals(listOf(treeUri("rclone/remotes/remote:/dir/file.txt")), fixture.notifications)
    }

    @Test
    fun deleteDirectoryUsesPurgeAndCacheMissSchedulesRefreshWithoutRcd() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir"] = dirItem("dir")
        fixture.operations.deleteDocument("rclone/remotes/remote:/dir")
        assertEquals(listOf("purge", "remote", "dir"), fixture.calls.single())

        val second = Fixture()
        assertThrows(FileNotFoundException::class.java) {
            second.operations.deleteDocument("rclone/remotes/remote:/missing")
        }
        assertEquals(listOf("remote:/missing"), second.cache.misses)
        assertEquals(0, second.gateway.acquireCalls)
    }

    @Test
    fun movingFileAndDirectoryCleansUpSourceCacheAndRevokesPermission() {
        val fixture = Fixture()
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        val target =
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        assertEquals("rclone/remotes/remote:/dest/file.txt", target)
        assertEquals(
            listOf("moveFile", "remote", "src/file.txt", "remote", "dest/file.txt"),
            fixture.calls.single(),
        )
        assertEquals(listOf("remote:/src/file.txt"), fixture.cache.removed)
        assertEquals(listOf("rclone/remotes/remote:/src/file.txt"), fixture.permissionsEnvironment.revoked)
        assertEquals(
            listOf(
                treeUri("rclone/remotes/remote:/src/file.txt"),
                treeUri("rclone/remotes/remote:/dest/file.txt"),
            ),
            fixture.notifications,
        )

        val directoryFixture = Fixture()
        directoryFixture.cache.items["remote:/src/dir"] = dirItem("src/dir")
        directoryFixture.operations.moveDocument(
            "rclone/remotes/remote:/src/dir",
            "rclone/remotes/remote:/dest",
        )
        assertEquals(listOf("move", "remote:src/dir", "remote:dest/dir"), directoryFixture.calls.single())
    }

    @Test
    fun copyFailsOnCacheMissAndUsesFileAndDirectoryOperations() {
        val missing = Fixture()
        assertThrows(FileNotFoundException::class.java) {
            missing.operations.copyDocument(
                "rclone/remotes/remote:/missing.txt",
                "rclone/remotes/remote:/dest",
            )
        }
        assertEquals(listOf("remote:/missing.txt"), missing.cache.misses)
        assertEquals(0, missing.gateway.acquireCalls)

        val fixture = Fixture()
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        val target =
            fixture.operations.copyDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        assertEquals("rclone/remotes/remote:/dest/file.txt", target)
        assertEquals(
            listOf("copyFile", "remote", "src/file.txt", "remote", "dest/file.txt"),
            fixture.calls.single(),
        )
        assertEquals(listOf(treeUri("rclone/remotes/remote:/dest/file.txt")), fixture.notifications)

        val directoryFixture = Fixture()
        directoryFixture.cache.items["remote:/src/dir"] = dirItem("src/dir")
        directoryFixture.operations.copyDocument(
            "rclone/remotes/remote:/src/dir",
            "rclone/remotes/remote:/dest",
        )
        assertEquals(listOf("copy", "remote:src/dir", "remote:dest/dir"), directoryFixture.calls.single())
    }

    @Test
    fun failedJobLeavesCacheAndPermissionsUntouched() {
        val fixture = Fixture()
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        fixture.client.onDeleteFile = { _, _, handler ->
            handler.handleJobStatus(
                RcloneRcd.JobStatusResponse().apply {
                    success = false
                    error = "failed"
                    finished = true
                },
            )
        }

        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.deleteDocument("rclone/remotes/remote:/src/file.txt")
        }
        assertTrue(fixture.cache.removed.isEmpty())
        assertTrue(fixture.permissionsEnvironment.revoked.isEmpty())
        assertTrue(fixture.notifications.isEmpty())
        assertSame(fixture.cache.items["remote:/src/file.txt"], fixture.cache.items["remote:/src/file.txt"])
    }

    @Test
    fun listenerSideEffectFailuresDoNotEscapeOrSkipRemainingCleanup() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")
        val throwingNotifier = DocumentNotifier { throw IllegalStateException("notify failed") }
        val throwingPermissions =
            DocumentPermissionManager(
                object : PermissionEnvironment by fixture.permissionsEnvironment {
                    override fun revokeDocumentPermission(documentId: String): Unit =
                        throw IllegalArgumentException("revoke failed")
                },
            )
        val operations =
            ProviderDocumentOperations(
                gateway = fixture.gateway,
                cache = fixture.cache,
                permissions = throwingPermissions,
                notifier = throwingNotifier,
            )

        operations.deleteDocument("rclone/remotes/remote:/dir/file.txt")

        assertEquals(listOf("remote:/dir/file.txt"), fixture.cache.removed)
        assertEquals(listOf("deleteFile", "remote", "dir/file.txt"), fixture.calls.single())
    }

    @Test
    fun remoteDocumentMutationsAreRejected() {
        val fixture = Fixture()
        assertThrows(UnsupportedOperationException::class.java) {
            fixture.operations.deleteDocument("rclone/remotes/remote:")
        }
        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.renameDocument("rclone/remotes/remote:", "x")
        }
        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.copyDocument(
                "rclone/remotes/remote:",
                "rclone/remotes/remote:/dest",
            )
        }
        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:",
                "rclone/remotes/remote:/dest",
            )
        }
        assertNull(fixture.cache.putStickies.firstOrNull())
    }
}
