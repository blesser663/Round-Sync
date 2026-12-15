package ca.pkay.rcloneexplorer.Settings

import java.math.BigDecimal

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

internal const val THUMBNAIL_SIZE_DISPLAY_UNIT_INDEX = 2
private const val MAX_PENDING_FIELD_VALUES = 16

internal data class ThumbnailSizeInput(
    val value: String,
    val unitIndex: Int,
)

internal fun initialThumbnailSizeInput(bytes: Long): ThumbnailSizeInput =
    ThumbnailSizeInput(
        value = formatThumbnailSize(bytes, THUMBNAIL_SIZE_DISPLAY_UNIT_INDEX),
        unitIndex = THUMBNAIL_SIZE_DISPLAY_UNIT_INDEX,
    )

internal fun formatThumbnailSize(
    bytes: Long,
    unitIndex: Int,
): String {
    val multiplier = thumbnailSizeUnitMultipliers.getOrNull(unitIndex)
    return if (multiplier == null || bytes < 0) {
        ""
    } else {
        formatScaledValue(BigDecimal.valueOf(bytes), multiplier)
    }
}

internal fun convertThumbnailSizeInput(
    input: String,
    fromUnitIndex: Int,
    toUnitIndex: Int,
): String? {
    val fromMultiplier = thumbnailSizeUnitMultipliers.getOrNull(fromUnitIndex)
    val toMultiplier = thumbnailSizeUnitMultipliers.getOrNull(toUnitIndex)
    if (fromMultiplier == null || toMultiplier == null) {
        return null
    }
    val value =
        input
            .trim()
            .replace(',', '.')
            .toBigDecimalOrNull()
            ?.takeIf { it >= BigDecimal.ZERO }
    return value?.let {
        formatScaledValue(it.multiply(BigDecimal.valueOf(fromMultiplier)), toMultiplier)
    }
}

private fun formatScaledValue(
    value: BigDecimal,
    multiplier: Long,
): String {
    val scaled = value.divide(BigDecimal.valueOf(multiplier)).stripTrailingZeros()
    return if (scaled.compareTo(BigDecimal.ZERO) == 0) "0" else scaled.toPlainString()
}

/**
 * Local text-field state that accepts snapshot updates without clobbering in-flight typing.
 *
 * Own writes echo back through the snapshot flow; those echo values are tracked in
 * [pendingValues] until the snapshot catches up with [value]. Any other snapshot change is
 * treated as an external update (for example a settings import) and replaces the local value.
 */
internal data class SyncedTextFieldState(
    val value: String,
    val lastSnapshotValue: String,
    val pendingValues: List<String> = emptyList(),
) {
    fun withLocalValue(newValue: String): SyncedTextFieldState =
        copy(
            value = newValue,
            pendingValues = (pendingValues + newValue).takeLast(MAX_PENDING_FIELD_VALUES),
        )

    fun withSnapshotValue(snapshotValue: String): SyncedTextFieldState {
        if (snapshotValue == lastSnapshotValue) {
            return this
        }
        return when {
            snapshotValue == value -> {
                copy(lastSnapshotValue = snapshotValue, pendingValues = emptyList())
            }

            snapshotValue in pendingValues -> {
                copy(
                    lastSnapshotValue = snapshotValue,
                    pendingValues = pendingValues.filterNot { it == snapshotValue },
                )
            }

            else -> {
                copy(
                    value = snapshotValue,
                    lastSnapshotValue = snapshotValue,
                    pendingValues = emptyList(),
                )
            }
        }
    }
}
