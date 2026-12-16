package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.CancellationException

internal enum class TransferOutcome {
    SUCCESS,
    FAILED,
    CANCELLED,
    NO_UNMETERED,
    NO_CONNECTION,
    CONNECTIVITY_CHANGED,
    PROCESS_STILL_RUNNING,
    ;

    companion object {
        inline fun execute(
            type: Type,
            stopped: () -> Boolean,
            run: (Type) -> Int?,
        ): TransferOutcome {
            if (stopped()) return CANCELLED
            var interrupted = false
            val exit =
                try {
                    run(type)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    interrupted = true
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            return when {
                interrupted -> CANCELLED
                stopped() -> CANCELLED
                exit == 0 -> SUCCESS
                else -> FAILED
            }
        }
    }
}
