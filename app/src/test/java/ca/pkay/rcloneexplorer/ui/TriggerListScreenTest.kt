package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerListScreenTest {
    @Test
    fun scheduleRowCarriesWeekdaysTimeAndTaskTitle() {
        val trigger =
            Trigger(1).apply {
                title = "Nightly"
                triggerTarget = 7L
                time = 125
                type = Trigger.TRIGGER_TYPE_SCHEDULE
                setWeekdays(0b01010101)
                isEnabled = false
            }
        val row = triggerRowUi(trigger, mapOf(7L to "Backup"))
        assertEquals("Nightly", row.title)
        assertEquals("Backup", row.targetTitle)
        assertFalse(row.enabled)
        assertFalse(row.isInterval)
        assertNull(row.intervalLabelRes)
        assertEquals(125, row.timeOfDayMinutes)
        assertEquals(
            listOf(true, false, true, false, true, false, true),
            row.weekdaysEnabled,
        )
    }

    @Test
    fun intervalRowUsesIntervalLabelAndMissingTaskFallback() {
        val trigger =
            Trigger(2).apply {
                title = "Frequent"
                triggerTarget = 99L
                time = 15
                type = Trigger.TRIGGER_TYPE_INTERVAL
                isEnabled = true
            }
        val row = triggerRowUi(trigger, emptyMap())
        assertEquals("ERR: NOTFOUND", row.targetTitle)
        assertTrue(row.enabled)
        assertTrue(row.isInterval)
        assertEquals(R.string.trigger_interval_15_min, row.intervalLabelRes)
    }

    @Test
    fun intervalDurationLabelsMatchLegacyMapping() {
        fun labelFor(time: Int): Int? {
            val trigger =
                Trigger(3).apply {
                    type = Trigger.TRIGGER_TYPE_INTERVAL
                    this.time = time
                }
            return triggerRowUi(trigger, emptyMap()).intervalLabelRes
        }
        assertEquals(R.string.trigger_interval_15_min, labelFor(15))
        assertEquals(R.string.trigger_interval_30_min, labelFor(30))
        assertEquals(R.string.trigger_interval_60_min, labelFor(60))
        assertEquals(R.string.trigger_interval_120_min, labelFor(120))
        assertEquals(R.string.trigger_interval_60_min, labelFor(45))
    }

    @Test
    fun weekdayPresentationReusesPrecomputedMasks() {
        val mondayAndWednesday =
            Trigger(4).apply {
                setWeekdays(0b00000101)
            }
        val another =
            Trigger(5).apply {
                setWeekdays(0b00000101)
            }
        val first = triggerRowUi(mondayAndWednesday, null as String?)
        val second = triggerRowUi(another, null as String?)
        assertSame(first.weekdaysEnabled, second.weekdaysEnabled)
        assertEquals(
            listOf(true, false, true, false, false, false, false),
            first.weekdaysEnabled,
        )
    }
}
