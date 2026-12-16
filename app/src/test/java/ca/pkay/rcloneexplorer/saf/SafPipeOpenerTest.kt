package ca.pkay.rcloneexplorer.saf

import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
class SafPipeOpenerTest {
    private class TrackingInputStream : InputStream() {
        val closed = AtomicBoolean(false)

        override fun read(): Int = -1

        override fun close() {
            closed.set(true)
        }
    }

    private class TrackingOutputStream : OutputStream() {
        val closed = AtomicBoolean(false)

        override fun write(b: Int) = Unit

        override fun close() {
            closed.set(true)
        }
    }

    private fun pipePair(): Array<ParcelFileDescriptor> = ParcelFileDescriptor.createPipe()

    private fun closeQuietly(vararg descriptors: ParcelFileDescriptor) {
        descriptors.forEach { runCatching { it.close() } }
    }

    @Test(timeout = 10_000)
    fun openReadOnCanceledSignalClosesStreamsAndDescriptors() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pipe = pipePair()
        try {
            val opener = SafPipeOpener(PipeTransfer(scope)) { pipe }
            val source = TrackingInputStream()
            val signal = CancellationSignal()
            signal.cancel()

            assertThrows(OperationCanceledException::class.java) {
                opener.openRead({ source }, signal)
            }

            assertTrue(source.closed.get())
            assertFalse(pipe[0].fileDescriptor.valid())
            assertFalse(pipe[1].fileDescriptor.valid())
        } finally {
            closeQuietly(pipe[0], pipe[1])
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun openWriteOnCanceledScopeClosesStreamsAndDescriptors() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pipe = pipePair()
        try {
            val opener = SafPipeOpener(PipeTransfer(scope)) { pipe }
            val sink = TrackingOutputStream()
            scope.cancel()

            assertThrows(OperationCanceledException::class.java) {
                opener.openWrite({ sink }, CancellationSignal())
            }

            assertTrue(sink.closed.get())
            assertFalse(pipe[0].fileDescriptor.valid())
            assertFalse(pipe[1].fileDescriptor.valid())
        } finally {
            closeQuietly(pipe[0], pipe[1])
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun openReadFailureConvertsIOExceptionAndReleasesDescriptors() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pipe = pipePair()
        try {
            val opener = SafPipeOpener(PipeTransfer(scope)) { pipe }
            assertThrows(IllegalArgumentException::class.java) {
                opener.openRead({ throw IOException("open failed") }, CancellationSignal())
            }
            assertFalse(pipe[0].fileDescriptor.valid())
            assertFalse(pipe[1].fileDescriptor.valid())
        } finally {
            closeQuietly(pipe[0], pipe[1])
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun openWriteFailureConvertsIOExceptionAndReleasesDescriptors() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pipe = pipePair()
        try {
            val opener = SafPipeOpener(PipeTransfer(scope)) { pipe }
            assertThrows(IllegalArgumentException::class.java) {
                opener.openWrite({ throw IOException("upload failed") }, CancellationSignal())
            }
            assertFalse(pipe[0].fileDescriptor.valid())
            assertFalse(pipe[1].fileDescriptor.valid())
        } finally {
            closeQuietly(pipe[0], pipe[1])
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun pipeCreationFailureConvertsIOException() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            assertThrows(IllegalArgumentException::class.java) {
                SafPipeOpener(PipeTransfer(scope)) { throw IOException("pipe failed") }
                    .openRead({ ByteArrayInputStream(ByteArray(0)) }, CancellationSignal())
            }
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun successfulOpenReturnsPipeEndWithoutClosingIt() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pipe = pipePair()
        try {
            val transfer = PipeTransfer(scope)
            val opener = SafPipeOpener(transfer) { pipe }
            val opened = opener.openRead({ ByteArrayInputStream(ByteArray(0)) }, CancellationSignal())
            assertSame(pipe[0], opened)
            assertTrue(pipe[0].fileDescriptor.valid())
        } finally {
            closeQuietly(pipe[0], pipe[1])
            scope.cancel()
        }
    }
}
