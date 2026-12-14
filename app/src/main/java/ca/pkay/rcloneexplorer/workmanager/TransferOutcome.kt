package ca.pkay.rcloneexplorer.workmanager

internal enum class TransferOutcome {
    SUCCESS, FAILED, CANCELLED, NO_UNMETERED, NO_CONNECTION, CONNECTIVITY_CHANGED;

    companion object {
        inline fun execute(type: Type, stopped: () -> Boolean, run: (Type) -> Int?): TransferOutcome {
            if (stopped()) return CANCELLED
            val exit = try {
                run(type)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return CANCELLED
            } catch (_: java.util.concurrent.CancellationException) {
                return CANCELLED
            } catch (_: Exception) {
                null
            }
            return when {
                stopped() -> CANCELLED
                exit == 0 -> SUCCESS
                else -> FAILED
            }
        }
    }
}
