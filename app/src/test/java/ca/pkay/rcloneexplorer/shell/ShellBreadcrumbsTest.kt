package ca.pkay.rcloneexplorer.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ShellBreadcrumbsTest {
    @Test
    fun removeUpToReusesTailListAndCopiesMatchedPrefix() {
        val crumbs =
            listOf(
                ShellBreadcrumb("drive", "//drive"),
                ShellBreadcrumb("folder", "//drive/folder"),
                ShellBreadcrumb("sub", "//drive/folder/sub"),
            )

        assertSame(crumbs, ShellBreadcrumbs.removeUpTo(crumbs, "//drive/folder/sub"))
        assertEquals(
            listOf("//drive", "//drive/folder"),
            ShellBreadcrumbs.removeUpTo(crumbs, "//drive/folder").map { it.path },
        )
        assertEquals(emptyList<String>(), ShellBreadcrumbs.removeUpTo(crumbs, "//missing").map { it.path })
    }

    @Test
    fun buildFromPathBuildsSegmentTitlesForRemotePaths() {
        val crumbs = ShellBreadcrumbs.buildFromPath("remote:/folder/sub")

        assertEquals(listOf("remote:", "folder", "sub"), crumbs.map { it.title })
        assertEquals(
            listOf("remote:", "remote:/folder", "remote:/folder/sub"),
            crumbs.map { it.path },
        )
    }
}
