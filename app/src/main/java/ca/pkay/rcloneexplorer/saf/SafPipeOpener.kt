package ca.pkay.rcloneexplorer.saf

import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.ParcelFileDescriptor
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Owns reliable-pipe setup and cleanup around [PipeTransfer]. */
internal class SafPipeOpener(
    private val transfer: PipeTransfer,
    private val createPipe: () -> Array<ParcelFileDescriptor> = {
        ParcelFileDescriptor.createReliablePipe()
    },
) {
    fun openRead(
        openSource: () -> InputStream,
        signal: CancellationSignal,
    ): ParcelFileDescriptor {
        val descriptors = createDescriptors()
        val consumer = descriptors[0]
        val producer = descriptors[1]
        var handedOff = false
        try {
            val source = openSource()
            val sink = ParcelFileDescriptor.AutoCloseOutputStream(producer)
            val started =
                transfer.start(source, sink, signal) { message ->
                    runCatching { producer.closeWithError(message) }
                }
            if (started == null) {
                throw OperationCanceledException()
            }
            handedOff = true
            return consumer
        } catch (e: IOException) {
            throw IllegalArgumentException("Unable to open pipe stream", e)
        } finally {
            if (!handedOff) {
                closeQuietly(consumer)
                closeQuietly(producer)
            }
        }
    }

    fun openWrite(
        openSink: () -> OutputStream,
        signal: CancellationSignal,
    ): ParcelFileDescriptor {
        val descriptors = createDescriptors()
        val consumer = descriptors[0]
        val producer = descriptors[1]
        var handedOff = false
        try {
            val source = ParcelFileDescriptor.AutoCloseInputStream(consumer)
            val sink = openSink()
            val started =
                transfer.start(source, sink, signal) { message ->
                    runCatching { consumer.closeWithError(message) }
                }
            if (started == null) {
                throw OperationCanceledException()
            }
            handedOff = true
            return producer
        } catch (e: IOException) {
            throw IllegalArgumentException("Unable to open pipe stream", e)
        } finally {
            if (!handedOff) {
                closeQuietly(consumer)
                closeQuietly(producer)
            }
        }
    }

    private fun createDescriptors(): Array<ParcelFileDescriptor> =
        try {
            createPipe()
        } catch (e: IOException) {
            throw IllegalArgumentException("Unable to create pipe", e)
        }

    private fun closeQuietly(descriptor: ParcelFileDescriptor) {
        runCatching { descriptor.close() }
    }
}
