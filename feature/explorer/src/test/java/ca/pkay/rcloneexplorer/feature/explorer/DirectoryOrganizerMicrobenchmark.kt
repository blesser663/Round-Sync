package ca.pkay.rcloneexplorer.feature.explorer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Collections
import java.util.Locale
import kotlin.math.max

/**
 * JVM microbenchmark for [DirectoryOrganizer] sorting.
 *
 * This runs on a desktop JVM test worker, NOT on an Android device or emulator.
 * Results are indicative only: they exclude filesystem/listing work, UI
 * rendering and Android runtime effects. Timings are compared against the
 * legacy [FileComparators] instances that [DirectoryOrganizer] previously used
 * directly.
 */
class DirectoryOrganizerMicrobenchmark {
    private data class Item(
        override val name: String,
        override val size: Long,
        override val modTime: Long,
        override val isDir: Boolean,
    ) : ExplorerItem

    private data class Mode(
        val label: String,
        val field: SortField,
        val ascending: Boolean,
        val legacyComparator: () -> Comparator<ExplorerItem>,
    )

    private data class Measurement(
        val nanosPerSort: Double,
        val bytesPerSort: Double?,
    )

    @Volatile
    private var blackhole: Long = 0L

    private val modes =
        listOf(
            Mode("alpha-asc", SortField.NAME, true) { FileComparators.SortAlphaAscending() },
            Mode("alpha-desc", SortField.NAME, false) { FileComparators.SortAlphaDescending() },
            Mode("time-asc", SortField.DATE, true) { FileComparators.SortModTimeAscending() },
            Mode("time-desc", SortField.DATE, false) { FileComparators.SortModTimeDescending() },
            Mode("size-asc", SortField.SIZE, true) { FileComparators.SortSizeAscending() },
            Mode("size-desc", SortField.SIZE, false) { FileComparators.SortSizeDescending() },
        )

    @Test
    fun reportJvmSortingCostAgainstLegacyComparators() {
        val sizes = listOf(48, 1024)
        println("JVM microbenchmark (non-device): DirectoryOrganizer sorting")
        println("size,mode,legacy_ms_per_sort,optimized_ms_per_sort,speedup,legacy_bytes,sort_optimized_bytes")
        for (size in sizes) {
            val fixture = fixture(size)
            val rounds = 5
            val iterations = if (size <= 64) 1000 else 100
            val warmup = if (size <= 64) 200 else 30
            for (mode in modes) {
                val legacyOperation = { list: MutableList<Item> ->
                    Collections.sort(list, mode.legacyComparator())
                }
                val optimizedOperation: (MutableList<Item>) -> Unit = { list ->
                    DirectoryOrganizer.sortBySelection(list, mode.field, mode.ascending)
                    Unit
                }
                assertEquals(
                    "optimized order must match legacy for ${mode.label} at size $size",
                    legacySort(fixture, mode.legacyComparator()),
                    optimizedSort(fixture, mode),
                )
                val legacy =
                    measure(
                        fixture,
                        warmup,
                        iterations,
                        rounds,
                        legacyOperation,
                    )
                val optimized =
                    measure(
                        fixture,
                        warmup,
                        iterations,
                        rounds,
                        optimizedOperation,
                    )
                val speedup = legacy.nanosPerSort / max(optimized.nanosPerSort, 1.0)
                println(
                    String.format(
                        Locale.ROOT,
                        "%d,%s,%.4f,%.4f,%.2fx,%s,%s",
                        size,
                        mode.label,
                        legacy.nanosPerSort / 1_000_000.0,
                        optimized.nanosPerSort / 1_000_000.0,
                        speedup,
                        formatBytes(legacy.bytesPerSort),
                        formatBytes(optimized.bytesPerSort),
                    ),
                )
            }
        }
    }

    private fun legacySort(
        fixture: List<Item>,
        comparator: Comparator<ExplorerItem>,
    ): List<Item> {
        val sorted = fixture.toMutableList()
        Collections.sort(sorted, comparator)
        return sorted
    }

    private fun optimizedSort(
        fixture: List<Item>,
        mode: Mode,
    ): List<Item> {
        val sorted = fixture.toMutableList()
        DirectoryOrganizer.sortBySelection(sorted, mode.field, mode.ascending)
        return sorted
    }

    private fun measure(
        fixture: List<Item>,
        warmup: Int,
        iterations: Int,
        rounds: Int,
        operation: (MutableList<Item>) -> Unit,
    ): Measurement {
        repeat(warmup) {
            val list = fixture.toMutableList()
            operation(list)
            blackhole += checksum(list)
        }
        val nanosPerRound = ArrayList<Double>(rounds)
        val bytesPerRound = ArrayList<Double>(rounds)
        repeat(rounds) {
            // Input lists are prepared outside the timed/allocation window.
            val lists = List(iterations) { fixture.toMutableList() }
            val allocationBean = allocationBean()
            val allocationBefore = allocatedBytes(allocationBean)
            var checksum = 0L
            val start = System.nanoTime()
            for (list in lists) {
                operation(list)
                checksum += checksum(list)
            }
            val elapsed = System.nanoTime() - start
            val allocationAfter = allocatedBytes(allocationBean)
            blackhole += checksum
            nanosPerRound.add(elapsed.toDouble() / iterations)
            if (allocationBefore != null && allocationAfter != null) {
                bytesPerRound.add((allocationAfter - allocationBefore).toDouble() / iterations)
            }
        }
        nanosPerRound.sort()
        bytesPerRound.sort()
        return Measurement(
            nanosPerSort = nanosPerRound[nanosPerRound.size / 2],
            bytesPerSort = if (bytesPerRound.isEmpty()) null else bytesPerRound[bytesPerRound.size / 2],
        )
    }

    private fun checksum(list: MutableList<Item>): Long {
        if (list.isEmpty()) return 0L
        val first = list.first()
        val middle = list[list.size / 2]
        val last = list.last()
        return first.name.length + middle.size + last.modTime + last.name.hashCode()
    }

    private fun allocationBean(): Any? =
        try {
            val factory = Class.forName("java.lang.management.ManagementFactory")
            val bean = factory.getMethod("getThreadMXBean").invoke(null)
            val threadBeanType = Class.forName("com.sun.management.ThreadMXBean")
            if (threadBeanType.isInstance(bean)) bean else null
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: LinkageError) {
            null
        } catch (_: SecurityException) {
            null
        }

    private fun allocatedBytes(bean: Any?): Long? =
        if (bean == null) {
            null
        } else {
            try {
                val threadBeanType = Class.forName("com.sun.management.ThreadMXBean")
                val supported =
                    threadBeanType
                        .getMethod("isThreadAllocatedMemorySupported")
                        .invoke(bean) as? Boolean
                if (supported == true) {
                    val id = Thread.currentThread().id
                    threadBeanType
                        .getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType!!)
                        .invoke(bean, id) as? Long
                } else {
                    null
                }
            } catch (_: ReflectiveOperationException) {
                null
            } catch (_: LinkageError) {
                null
            } catch (_: SecurityException) {
                null
            }
        }

    private fun formatBytes(value: Double?): String =
        if (value == null) "n/a" else String.format(Locale.ROOT, "%.0f", value)

    private fun fixture(size: Int): List<Item> {
        val stems =
            listOf(
                "Photos",
                "alpha.txt",
                "Report.pdf",
                "beta",
                "archive.zip",
                "notes.md",
                "Zeta",
                "image.jpg",
            )
        return List(size) { index ->
            val stem = stems[index % stems.size]
            val name = if (index < stems.size) stem else "$stem-${index / stems.size}"
            Item(
                name = name,
                size = ((index * 7919L) % 5000L),
                modTime = ((index * 104729L) % 10000L),
                isDir = index % 7 == 0,
            )
        }
    }
}
