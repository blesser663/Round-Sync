package ca.pkay.rcloneexplorer.Items

// Identical patterns can appear in separate rows and must be removed independently.
class FilterEntry(@JvmField var filterType: Int, @JvmField var filter: String) {
    companion object {
        const val FILTER_INCLUDE = 0
        const val FILTER_EXCLUDE = 1
    }
}
