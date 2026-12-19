package ca.pkay.rcloneexplorer.shell

/**
 * Queues startup/deep-link actions received before the shell content is ready
 * and executes them in arrival order once initial content has been applied.
 */
internal class ShellStartupActionCoordinator(
    private val execute: (StartupAction) -> Unit,
) {
    private val pending = ArrayDeque<StartupAction>()
    private var contentReady = false

    fun dispatch(action: StartupAction) {
        if (action == StartupAction.NONE) return
        if (contentReady) {
            execute(action)
        } else {
            pending.addLast(action)
        }
    }

    fun setContentReady() {
        contentReady = true
    }

    fun drainPending() {
        while (pending.isNotEmpty()) {
            execute(pending.removeFirst())
        }
    }
}
