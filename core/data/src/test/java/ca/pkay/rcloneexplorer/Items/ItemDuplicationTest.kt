package ca.pkay.rcloneexplorer.Items

import org.junit.Assert.assertEquals
import org.junit.Test

class ItemDuplicationTest {
    @Test
    fun taskDuplicateCopiesEveryFieldAndAppliesNewId() {
        val original =
            Task(11).apply {
                title = "Backup"
                remoteId = "gdrive"
                remoteType = 4
                remotePath = "remote:photos"
                localPath = "/sdcard/photos"
                direction = 2
                md5sum = true
                wifionly = true
                filterId = 5L
                deleteExcluded = true
                onFailFollowup = 6L
                onSuccessFollowup = 7L
                remoteRootMode = true
            }

        val copy = original.duplicate(newId = 0)
        assertEquals(0L, copy.id)
        assertEquals(original.title, copy.title)
        assertEquals(original.remoteId, copy.remoteId)
        assertEquals(original.remoteType, copy.remoteType)
        assertEquals(original.remotePath, copy.remotePath)
        assertEquals(original.localPath, copy.localPath)
        assertEquals(original.direction, copy.direction)
        assertEquals(original.md5sum, copy.md5sum)
        assertEquals(original.wifionly, copy.wifionly)
        assertEquals(original.filterId, copy.filterId)
        assertEquals(original.deleteExcluded, copy.deleteExcluded)
        assertEquals(original.onFailFollowup, copy.onFailFollowup)
        assertEquals(original.onSuccessFollowup, copy.onSuccessFollowup)
        assertEquals(true, copy.remoteRootMode)
    }

    @Test
    fun triggerDuplicateCopiesWeekdaysAndSchedule() {
        val original =
            Trigger(3).apply {
                title = "Nightly"
                isEnabled = false
                setWeekdays(0b00101010)
                time = 90
                triggerTarget = 8L
                type = Trigger.TRIGGER_TYPE_INTERVAL
            }

        val copy = original.duplicate(newId = 0)
        assertEquals(0L, copy.id)
        assertEquals(original.title, copy.title)
        assertEquals(original.isEnabled, copy.isEnabled)
        assertEquals(original.getWeekdays(), copy.getWeekdays())
        assertEquals(original.time, copy.time)
        assertEquals(original.triggerTarget, copy.triggerTarget)
        assertEquals(original.type, copy.type)
    }

    @Test
    fun filterDuplicateCopiesTitleAndRules() {
        val original =
            Filter(9).apply {
                title = "Photos"
                setFilters(listOf(FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp")))
            }

        val copy = original.duplicate(newId = 0)
        assertEquals(0L, copy.id)
        assertEquals("Photos", copy.title)
        assertEquals(original.getFilters().single().filter, copy.getFilters().single().filter)
        assertEquals(original.getFilters().single().filterType, copy.getFilters().single().filterType)
    }
}
