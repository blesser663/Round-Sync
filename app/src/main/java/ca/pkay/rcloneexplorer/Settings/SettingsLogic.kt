package ca.pkay.rcloneexplorer.Settings

internal val thumbnailSizeUnitMultipliers = longArrayOf(1L, 1024L, 1024L * 1024L)

/** Parses the unit-based thumbnail size dialog input; returns null for invalid input. */
internal fun parseThumbnailSize(
    input: String,
    unitIndex: Int,
): Long? {
    val multiplier = thumbnailSizeUnitMultipliers.getOrNull(unitIndex)
    val value = input.trim().replace(',', '.').toDoubleOrNull()
    return if (multiplier == null || value == null) {
        null
    } else if (value.isNaN() || value.isInfinite() || value < 0) {
        null
    } else {
        val bytes = (value * multiplier).toLong()
        bytes.takeIf { it >= 0 }
    }
}

internal fun thumbnailSizeMb(bytes: Long): Float = bytes / (1024f * 1024f)

/** Returns the dropdown index for a stored value, falling back to the first entry. */
internal fun optionIndex(
    values: List<String>,
    selected: String,
): Int = values.indexOf(selected).coerceAtLeast(0)

internal fun optionIndexOrNull(
    values: List<String>,
    selected: String,
): Int? = values.indexOf(selected).takeIf { it >= 0 }
