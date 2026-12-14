package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.RemoteItem
import java.util.Collections

/** Each refresh owns its snapshot so a configuration change cannot reuse an earlier dump. */
internal class RemoteRepository(private val load: () -> List<RemoteItem>) {
    constructor(rclone: Rclone) : this({ rclone.remotes })

    fun refresh(): List<RemoteItem> = Collections.unmodifiableList(ArrayList(load()))
}
