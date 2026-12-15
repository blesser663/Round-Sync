package ca.pkay.rcloneexplorer.saf

import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import java.util.Comparator

/** Decodes the single-column SAF sort orders accepted by the provider. */
internal object DocumentSorting {
    fun comparator(sortOrder: String?): Comparator<ListItem> {
        val comparator = Comparator<ListItem> { _, _ -> 0 }
        if (sortOrder == null) return comparator

        var normalized = sortOrder
        if (normalized.contains(",")) {
            normalized = normalized.substring(0, normalized.indexOf(","))
        }
        val column = normalized.substring(0, normalized.lastIndexOf(" "))
        val asc = if (normalized.endsWith(" ASC")) -1 else 1

        return when (column) {
            Document.COLUMN_DISPLAY_NAME -> {
                Comparator { a, b ->
                    if (a.name != null && b.name != null) {
                        asc * a.name!!.compareTo(b.name!!)
                    } else {
                        0
                    }
                }
            }

            Document.COLUMN_LAST_MODIFIED -> {
                Comparator { a, b ->
                    if (a.lastModified > 0 && b.lastModified >= 0) {
                        (asc * java.lang.Long.compare(a.lastModified, b.lastModified)).toInt()
                    } else {
                        0
                    }
                }
            }

            Document.COLUMN_SIZE -> {
                Comparator { a, b ->
                    if (a.size > 0 && b.size >= 0) {
                        (asc * java.lang.Long.compare(a.size, b.size)).toInt()
                    } else {
                        0
                    }
                }
            }

            else -> {
                comparator
            }
        }
    }
}
