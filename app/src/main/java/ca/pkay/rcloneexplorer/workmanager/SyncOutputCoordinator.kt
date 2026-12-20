package ca.pkay.rcloneexplorer.workmanager

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream

internal sealed interface SyncOutputResult {
    data object ExitedSuccessfully : SyncOutputResult

    data object ExitedWithFailure : SyncOutputResult

    data object StaleConfiguration : SyncOutputResult

    data object ReadFailed : SyncOutputResult

    data object Interrupted : SyncOutputResult
}

internal interface SyncOutputObserver {
    suspend fun isRequestGenerationCurrent(): Boolean

    fun onStaleConfiguration()

    fun destroyProcess()

    suspend fun onProgress(record: JSONObject)

    suspend fun awaitExitCode(): Int
}

internal interface SyncOutputLogging {
    fun rawLine(line: String)

    fun malformed(
        line: String,
        error: Throwable,
    )

    fun readFailure(error: IOException)

    fun interrupted(error: InterruptedException)
}

/**
 * Consumes the rclone sync process output stream while preserving the worker's
 * generation, logging, notification and exit-status contract.
 *
 * Configuration changes are checked before every line: a stale request marks
 * stale configuration and destroys the child instead of awaiting its exit.
 * Malformed records and progress parsing failures are logged and skipped so a
 * single bad line never aborts the sync. Read failures and termination
 * interrupts return a result for the worker to map, with the interrupt flag
 * restored before returning.
 */
internal class SyncOutputCoordinator(
    private val observer: SyncOutputObserver,
    private val logging: SyncOutputLogging,
) {
    suspend fun watch(stream: InputStream): SyncOutputResult =
        try {
            watchLines(stream)
        } catch (e: IOException) {
            logging.readFailure(e)
            SyncOutputResult.ReadFailed
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            logging.interrupted(e)
            SyncOutputResult.Interrupted
        }

    private suspend fun watchLines(stream: InputStream): SyncOutputResult {
        stream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (!observer.isRequestGenerationCurrent()) {
                    observer.onStaleConfiguration()
                    observer.destroyProcess()
                    return SyncOutputResult.StaleConfiguration
                }
                processLine(line)
            }
        }
        return if (observer.awaitExitCode() == 0) {
            SyncOutputResult.ExitedSuccessfully
        } else {
            SyncOutputResult.ExitedWithFailure
        }
    }

    private suspend fun processLine(line: String) {
        when (val parsed = SyncOutputPolicy.classify(line)) {
            is SyncOutputPolicy.Classification.Malformed -> {
                logging.malformed(line, parsed.error)
            }

            SyncOutputPolicy.Classification.Ignored -> {
                Unit
            }

            is SyncOutputPolicy.Classification.Progress -> {
                if (parsed.isError) {
                    logging.rawLine(line)
                }
                try {
                    observer.onProgress(parsed.record)
                } catch (e: JSONException) {
                    logging.rawLine(line)
                    logging.malformed(line, e)
                }
            }
        }
    }
}
