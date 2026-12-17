package ca.pkay.rcloneexplorer.rclone

import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal class ZipExtractionHooks(
    val openZipFile: (File) -> ZipFile = { ZipFile(it) },
    val openCrcStream: (File) -> InputStream = { it.inputStream() },
    val beforeReturn: () -> Unit = {},
)

/** Bounded, cancellation-aware extraction and verification of rclone backup ZIP entries. */
@Suppress("TooManyFunctions")
internal object ConfigZipExtractor {
    @Throws(IOException::class)
    internal suspend fun extractZipEntryCancellable(
        archive: File,
        entryName: String,
        targetFile: File,
        hooks: ZipExtractionHooks = ZipExtractionHooks(),
    ): File? {
        currentCoroutineContext().ensureActive()
        return useZipFileCancellable(archive, hooks.openZipFile) { zip ->
            val entry =
                ConfigFileCoordinator.runInterruptibleIo { zip.getEntry(entryName) }
                    ?: return@useZipFileCancellable null
            ConfigFileCoordinator.runInterruptibleIo { prepareExtractionTarget(entry, targetFile) }
            var extracted = false
            try {
                val input = ConfigFileCoordinator.openInterruptibleIo { zip.getInputStream(entry) }
                input.use { stream ->
                    ConfigFileCoordinator.copyStreamCancellable(stream, targetFile)
                }
                verifyZipEntryCancellable(targetFile, entry, hooks.openCrcStream)
                hooks.beforeReturn()
                currentCoroutineContext().ensureActive()
                val result = targetFile
                extracted = true
                result
            } finally {
                if (!extracted) {
                    targetFile.delete()
                }
            }
        }
    }

    @Throws(IOException::class)
    internal fun extractZipEntry(
        archive: File,
        entryName: String,
        targetFile: File,
    ): File? {
        ZipFile(archive).use { zip ->
            val entry = zip.getEntry(entryName) ?: return null
            prepareExtractionTarget(entry, targetFile)
            try {
                zip.getInputStream(entry).use { input ->
                    copyStreamToFile(input, targetFile)
                }
                verifyZipEntry(targetFile, entry)
            } catch (e: IOException) {
                targetFile.delete()
                throw e
            }
        }
        return targetFile
    }

    @Throws(IOException::class)
    private fun copyStreamToFile(
        input: InputStream,
        target: File,
    ) {
        try {
            FileOutputStream(target).use { output ->
                input.copyTo(output)
                output.flush()
            }
        } catch (e: IOException) {
            target.delete()
            throw e
        }
    }

    @Throws(IOException::class)
    private fun prepareExtractionTarget(
        entry: ZipEntry,
        targetFile: File,
    ) {
        if (entry.isDirectory) {
            throw IOException("Zip entry is a directory: ${entry.name}")
        }
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Unable to create staging directory")
        }
    }

    @Throws(IOException::class)
    private fun verifyZipEntry(
        extractedFile: File,
        entry: ZipEntry,
    ) {
        if (entry.size >= 0 && extractedFile.length() != entry.size) {
            throw IOException("Corrupt zip entry size: ${entry.name}")
        }
        if (entry.crc >= 0 && computeCrc32(extractedFile) != entry.crc) {
            throw IOException("Corrupt zip entry checksum: ${entry.name}")
        }
    }

    @Throws(IOException::class)
    private fun computeCrc32(file: File): Long {
        val crc = CRC32()
        CheckedInputStream(file.inputStream(), crc).use { input ->
            val buffer = ByteArray(4096)
            while (input.read(buffer) >= 0) {
                // Read the entry to update the checksum.
            }
        }
        return crc.value
    }

    @Throws(IOException::class)
    private suspend fun verifyZipEntryCancellable(
        extractedFile: File,
        entry: ZipEntry,
        openCrcStream: (File) -> InputStream,
    ) {
        if (entry.size >= 0 && extractedFile.length() != entry.size) {
            throw IOException("Corrupt zip entry size: ${entry.name}")
        }
        if (entry.crc >= 0 && computeCrc32Cancellable(extractedFile, openCrcStream) != entry.crc) {
            throw IOException("Corrupt zip entry checksum: ${entry.name}")
        }
    }

    @Throws(IOException::class)
    private suspend fun computeCrc32Cancellable(
        file: File,
        openCrcStream: (File) -> InputStream,
    ): Long =
        computeCrc32CancellableStream(
            ConfigFileCoordinator.openInterruptibleIo { openCrcStream(file) },
        )
}

@Suppress("TooGenericExceptionCaught")
private suspend fun <T> useZipFileCancellable(
    archive: File,
    openZipFile: (File) -> ZipFile,
    block: suspend (ZipFile) -> T,
): T {
    val zip = ConfigFileCoordinator.openInterruptibleIo { openZipFile(archive) }
    var failure: Throwable? = null
    return try {
        block(zip)
    } catch (e: Throwable) {
        failure = e
        throw e
    } finally {
        closeZipFile(zip, failure)
    }
}

@Suppress("TooGenericExceptionCaught")
private suspend fun closeZipFile(
    zip: ZipFile,
    failure: Throwable?,
) {
    var closeFailure: Throwable? = null
    withContext(NonCancellable) {
        try {
            ConfigFileCoordinator.runInterruptibleIo { zip.close() }
        } catch (e: Throwable) {
            closeFailure = e
        }
    }
    closeFailure?.let { error ->
        if (failure != null) {
            if (error !== failure) {
                failure.addSuppressed(error)
            }
        } else {
            throw error
        }
    }
}

private suspend fun computeCrc32CancellableStream(stream: InputStream): Long {
    val crc = CRC32()
    CheckedInputStream(stream, crc).use { input ->
        ConfigFileCoordinator.withCloseOnCancellation(input) {
            updateCrcCancellable(input)
        }
    }
    currentCoroutineContext().ensureActive()
    return crc.value
}

private suspend fun updateCrcCancellable(stream: InputStream) {
    val buffer = ByteArray(4096)
    while (ConfigFileCoordinator.runInterruptibleIo { stream.read(buffer) } >= 0) {
        // Read the entry to update the checksum.
    }
}
