package ca.pkay.rcloneexplorer.feature.explorer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale
import kotlin.math.max

/**
 * JVM microbenchmark for [DirectoryOrganizer] search filtering.
 *
 * This runs on a desktop JVM test worker, NOT on an Android device or emulator.
 * It compares lowercasing every item on each query with the cached
 * [DirectoryOrganizer.SearchKeyIndex] used by the explorer and folder picker.
 */
class DirectorySearchMicrobenchmark {
    private data class Item(
        override val name: String,
        override val size: Long = 0L,
        override val modTime: Long = 0L,
        override val isDir: Boolean = false,
    ) : ExplorerItem

    private data class Measurement(
        val nanosPerPass: Double,
        val bytesPerPass: Double?,
    )

    private val queries =
        listOf(
            "ph",
            "Photo",
            "report",
            "jpg",
            "download",
            "archive",
            "not-found",
            "beta",
        )

    @Volatile
    private var blackhole: Long = 0L

    @Test
    fun reportJvmSearchFilteringCostAgainstPerQueryLowercasing() {
        println("JVM microbenchmark (non-device): DirectoryOrganizer search filtering")
        println("size,queries,legacy_ms_per_query,indexed_ms_per_query,speedup,legacy_bytes,indexed_bytes")
        for (size in listOf(48, 1024)) {
            reportSize(size)
        }
    }

    private fun reportSize(size: Int) {
        val fixture = fixture(size)
        val index = DirectoryOrganizer.searchIndex(fixture)
        for (query in queries) {
            assertEquals(
                "indexed order must match legacy filtering for '$query' at size $size",
                DirectoryOrganizer.filter(fixture, query).map { it.name },
                index.filter(query).map { it.name },
            )
        }
        val rounds = 5
        val iterations = if (size <= 64) 300 else 40
        val warmup = if (size <= 64) 80 else 15
        val legacy =
            measure(fixture, warmup, iterations, rounds) { source ->
                var checksum = 0L
                for (query in queries) {
                    checksum += checksum(DirectoryOrganizer.filter(source, query))
                }
                checksum
            }
        val indexed =
            measure(fixture, warmup, iterations, rounds) { source ->
                val searchIndex = DirectoryOrganizer.searchIndex(source)
                var checksum = 0L
                for (query in queries) {
                    checksum += checksum(searchIndex.filter(query))
                }
                checksum
            }
        val speedup = legacy.nanosPerPass / max(indexed.nanosPerPass, 1.0)
        println(
            String.format(
                Locale.ROOT,
                "%d,%d,%.4f,%.4f,%.2fx,%s,%s",
                size,
                queries.size,
                legacy.nanosPerPass / queries.size / 1_000_000.0,
                indexed.nanosPerPass / queries.size / 1_000_000.0,
                speedup,
                formatBytes(legacy.bytesPerPass?.div(queries.size)),
                formatBytes(indexed.bytesPerPass?.div(queries.size)),
            ),
        )
    }

    private fun measure(
        fixture: List<Item>,
        warmup: Int,
        iterations: Int,
        rounds: Int,
        operation: (List<Item>) -> Long,
    ): Measurement {
        repeat(warmup) {
            blackhole += operation(fixture)
        }
        val nanosPerRound = ArrayList<Double>(rounds)
        val bytesPerRound = ArrayList<Double>(rounds)
        repeat(rounds) {
            val allocationBean = allocationBean()
            val allocationBefore = allocatedBytes(allocationBean)
            var checksum = 0L
            val start = System.nanoTime()
            repeat(iterations) {
                checksum += operation(fixture)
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
            nanosPerPass = nanosPerRound[nanosPerRound.size / 2],
            bytesPerPass = if (bytesPerRound.isEmpty()) null else bytesPerRound[bytesPerRound.size / 2],
        )
    }

    private fun checksum(list: List<Item>): Long {
        if (list.isEmpty()) return 0L
        val first = list.first()
        val last = list.last()
        return list.size.toLong() + first.name.length + last.name.hashCode()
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
