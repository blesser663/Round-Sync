package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Database.json.DatabaseBackup
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.config.SharedPreferencesBackup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    @Test
    fun legacyFieldsAndReferencesSurviveRoundTrip() {
        val legacy =
            """
            {
              "tasks":[{"id":10,"name":"Photos","syncDirection":2,"filterId":30}],
              "trigger":[{"id":20,"enabled":false,"whatToTrigger":10}],
              "filters":[{"id":30,"name":"Pictures","filters":"+*.jpg"}],
              "metadata":{}
            }
            """.trimIndent()
        val encoded = DatabaseBackup.decode(legacy).encode()
        assertEquals(setOf("tasks", "trigger", "filters"), Json.parseToJsonElement(encoded).jsonObject.keys)
        val restored = DatabaseBackup.decode(encoded)
        val task = restored.tasks.single()
        val trigger = restored.triggers.single()
        val filter = restored.filters.single()
        assertEquals("Photos", task.title)
        assertEquals(2, task.direction)
        assertEquals(10L, task.id)
        assertEquals(task.id, trigger.triggerTarget)
        assertFalse(trigger.isEnabled)
        assertEquals(30L, filter.id)
        assertEquals(task.filterId, filter.id)
        assertEquals("Pictures", filter.title)
        assertEquals("+*.jpg", filter.getFiltersRaw())
    }

    @Test
    fun missingOrInvalidRowsAreNotTreatedAsEmptyBackups() {
        assertThrows(NoSuchElementException::class.java) {
            DatabaseBackup.decode("""{"tasks":[],"trigger":[]}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DatabaseBackup.decode("""{"tasks":[],"trigger":[],"filters":[{}]}""")
        }
        val empty = """{"tasks":[],"trigger":[],"filters":[]}"""
        assertEquals(empty, DatabaseBackup.decode(empty).encode())
    }

    @Test
    fun restoresBooleanAndNumericThemeFormats() {
        assertEquals("1", SharedPreferencesBackup.themeValue(true))
        assertEquals("2", SharedPreferencesBackup.themeValue(false))
        assertEquals("0", SharedPreferencesBackup.themeValue("0"))
    }

    @Test
    fun remoteRootModeRoundTripsAndLegacyTasksStayUnknown() {
        val legacy =
            "{\"tasks\":[{\"id\":1,\"title\":\"Legacy\",\"remoteId\":\"drive\"," +
                "\"remoteType\":${RemoteItem.SFTP},\"remotePath\":\"/photos\"}]," +
                "\"trigger\":[],\"filters\":[]}"
        val decodedLegacy = DatabaseBackup.decode(legacy).tasks.single()
        assertEquals("/photos", decodedLegacy.remotePath)
        assertNull(decodedLegacy.remoteRootMode)

        val explicit =
            Task(2).apply {
                title = "Explicit"
                remoteId = "drive"
                remoteType = RemoteItem.SFTP
                remotePath = "/"
                remoteRootMode = true
            }
        val encoded = DatabaseBackup(listOf(explicit), emptyList(), emptyList()).encode()
        val encodedTask =
            Json
                .parseToJsonElement(encoded)
                .jsonObject
                .getValue("tasks")
                .jsonArray
                .single()
                .jsonObject
        assertTrue(encodedTask.containsKey("remoteRootMode"))
        assertEquals("true", encodedTask.getValue("remoteRootMode").jsonPrimitive.content)
        val decodedExplicit = DatabaseBackup.decode(encoded).tasks.single()
        assertEquals(true, decodedExplicit.remoteRootMode)

        val explicitHome =
            Task(3).apply {
                title = "Home"
                remoteId = "drive"
                remoteType = RemoteItem.SFTP
                remotePath = "photos"
                remoteRootMode = false
            }
        val homeEncoded =
            DatabaseBackup(listOf(explicitHome), emptyList(), emptyList()).encode()
        assertEquals(
            false,
            DatabaseBackup
                .decode(homeEncoded)
                .tasks
                .single()
                .remoteRootMode,
        )
    }
}
