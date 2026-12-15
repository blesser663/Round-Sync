package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskEditorScreenTest {
    private val standardLabels =
        listOf(
            "Sync local to remote",
            "Sync remote to local",
            "Copy local to remote",
            "Copy remote to local",
        )

    @Test
    fun standardDirectionsDoNotExposeBidirectionalOption() {
        for (direction in 1..4) {
            val options =
                taskDirectionOptions(
                    currentDirection = direction,
                    standardLabels = standardLabels,
                    bidirectionalLabel = "Bidirectional",
                )
            assertEquals(4, options.size)
            assertTrue(options.none { it.direction == SyncDirectionObject.SYNC_BIDIRECTIONAL })
            assertTrue(options.none { it.direction == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL })
            assertEquals(direction - 1, taskDirectionSelectedIndex(options, direction))
        }
    }

    @Test
    fun persistedInitialBidirectionalIsShownInsteadOfClampedToCopyOption() {
        val options =
            taskDirectionOptions(
                currentDirection = SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                standardLabels = standardLabels,
                bidirectionalLabel = "Bidirectional",
            )

        assertEquals(5, options.size)
        assertEquals(4, taskDirectionSelectedIndex(options, SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL))
        assertEquals("Bidirectional", options[4].label)
        assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, options[4].direction)
        assertEquals(
            SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
            options[3].direction,
        )
    }

    @Test
    fun persistedIncrementalBidirectionalIsShownAccuratelyAndCanMoveToStandardDirection() {
        val options =
            taskDirectionOptions(
                currentDirection = SyncDirectionObject.SYNC_BIDIRECTIONAL,
                standardLabels = standardLabels,
                bidirectionalLabel = "Bidirectional",
            )

        assertEquals(5, options.size)
        assertEquals(4, taskDirectionSelectedIndex(options, SyncDirectionObject.SYNC_BIDIRECTIONAL))
        assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, options[4].direction)
        assertEquals(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, options[0].direction)
        assertFalse(options.take(4).any { it.direction > 4 })
    }
}
