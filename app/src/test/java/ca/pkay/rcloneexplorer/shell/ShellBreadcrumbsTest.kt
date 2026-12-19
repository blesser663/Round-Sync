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

    @Test
    fun buildFromPathMatchesLegacyBreadcrumbPathMatrix() {
        val expected =
            listOf(
                Triple(
                    "remote:/folder/sub",
                    listOf("remote:", "folder", "sub"),
                    listOf("remote:", "remote:/folder", "remote:/folder/sub"),
                ),
                Triple("/drive", listOf("/drive"), listOf("/drive")),
                Triple("/drive/folder", listOf("folder"), listOf("/drive/folder")),
                Triple("/drive/folder/sub", listOf("sub"), listOf("/drive/folder/sub")),
                Triple("//drive", listOf("drive"), listOf("//drive")),
                Triple("//drive/folder", listOf("folder"), listOf("//drive/folder")),
                Triple("root", listOf("root"), listOf("root")),
            )

        expected.forEach { (path, titles, paths) ->
            val crumbs = ShellBreadcrumbs.buildFromPath(path)
            assertEquals("Titles for $path", titles, crumbs.map { it.title })
            assertEquals("Paths for $path", paths, crumbs.map { it.path })
        }
    }

    @Test
    fun removeUpToMatchesLegacyBreadcrumbRemovalMatrix() {
        val crumbs =
            listOf(
                ShellBreadcrumb("drive", "//drive"),
                ShellBreadcrumb("folder", "//drive/folder"),
                ShellBreadcrumb("sub", "//drive/folder/sub"),
            )

        assertEquals(
            listOf("//drive", "//drive/folder", "//drive/folder/sub"),
            ShellBreadcrumbs.removeUpTo(crumbs, "//drive/folder/sub").map { it.path },
        )
        assertEquals(
            listOf("//drive", "//drive/folder"),
            ShellBreadcrumbs.removeUpTo(crumbs, "//drive/folder").map { it.path },
        )
        assertEquals(
            listOf("//drive"),
            ShellBreadcrumbs.removeUpTo(crumbs, "//drive").map { it.path },
        )
        assertEquals(emptyList<String>(), ShellBreadcrumbs.removeUpTo(crumbs, "//missing").map { it.path })
    }
}
