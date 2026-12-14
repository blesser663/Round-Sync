package ca.pkay.rcloneexplorer

import androidx.annotation.IntDef
import ca.pkay.rcloneexplorer.util.FLog
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.util.Collections
import java.util.LinkedList
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Run a process using interactive interfaces
 */
class InteractiveRunner(
    private val scope: CoroutineScope,
    startingStep: Step,
    errorHandler: ErrorHandler,
    process: Process
) {

    private val process: Process = process
    private val runner = StepRunner(process, startingStep, errorHandler)
    private var job: Job? = null

    fun runSteps() {
        job = scope.launch(Dispatchers.IO) { runner.runSteps() }
    }

    fun forceStop() {
        job?.cancel()
        process.destroy()
    }

    /**
     * A single interaction. Consists of one trigger, one action and may
     * contain multiple following steps. The interaction sequence should in
     * general follow a tree-like structure. If there are multiple following
     * steps, the order of iteration is not guaranteed.
     *
     *
     * You can loop around by adding the same step node as a following node,
     * but you may want to add a max loop condition to your step action.
     * To halt the the execution, you can also throw any [RuntimeException].
     */
    open class Step {

        @Retention(AnnotationRetention.SOURCE)
        @IntDef(CONTAINS, ENDS_WITH)
        annotation class TriggerType

        /**
         * The string match must end with this string. Recommended trigger type
         * because it will match as soon as possible.
         */
        @Retention(AnnotationRetention.SOURCE)
        @IntDef(STDOUT, STDERR, INTERLEAVED)
        annotation class StreamType

        private val trigger: String
        @TriggerType
        private var matchType: Int
        @StreamType
        private var streamType: Int
        private val action: Action
        private val followingSteps: MutableList<Step> = LinkedList()

        /**
         * Create a Step with default settings
         * @param trigger String to trigger on
         * @param action Action to execute on trigger
         */
        constructor(trigger: String, action: Action) : this(trigger, ENDS_WITH, INTERLEAVED, action)

        /**
         * Create a Step with default settings
         * @param trigger String to trigger on
         * @param action String to print on trigger
         */
        constructor(trigger: String, action: String) : this(trigger, ENDS_WITH, INTERLEAVED, StringAction(action))

        /**
         * Create a step
         * @param trigger String to trigger on
         * @param matchType Location of the trigger String in the process' output
         * @param streamType If the trigger should match on stdout, stderr or character-interleaved
         * @param action [Action] to execute when the trigger matches
         */
        constructor(trigger: String, @TriggerType matchType: Int, @StreamType streamType: Int, action: Action) {
            this.trigger = trigger
            this.matchType = matchType
            this.streamType = streamType
            this.action = action
        }

        fun addFollowing(step: Step): Step {
            followingSteps.add(step)
            return step
        }

        fun addFollowing(trigger: String, action: String): Step {
            return addFollowing(Step(trigger, StringAction(action)))
        }

        fun addFollowing(trigger: String, action: String, @StreamType streamType: Int): Step {
            return addFollowing(Step(trigger, ENDS_WITH, streamType, StringAction(action)))
        }

        fun getFollowing(): List<Step> {
            return Collections.unmodifiableList(followingSteps)
        }

        fun getTrigger(): String {
            return trigger
        }

        fun getMatchType(): Int {
            return matchType
        }

        fun getAction(): Action {
            return action
        }

        fun getStreamType(): Int {
            return streamType
        }

        /**
         * Wait 10 seconds before timeout
         * @return timeout value
         */
        open fun getTimeout(): Long {
            return 10000L
        }

        companion object {
            /**
             * The string match must contain the trigger word. Note that you must
             * ensure that the trigger is unique, or else it may match on
             * transcript that is already in the transcript buffer.
             */
            const val CONTAINS = 0

            /**
             * The string match must end with this string. Recommended trigger type
             * because it will match as soon as possible.
             */
            const val ENDS_WITH = 1

            /**
             * Match if token appears on standard output. Only effective if all
             * Steps at the current level are also STDOUT, otherwise INTERLEAVED.
             */
            const val STDOUT = 1

            /**
             * Match if token appears on standard error. Only effective if all
             * Steps at the current level are also STDERR, otherwise INTERLEAVED.
             */
            const val STDERR = 2

            /**
             * Match if token appears in any output stream. This will first query
             * STDERR for available characters, otherwise switch immedeately to
             * STDOUT and wait for the trigger or timeout.
             */
            const val INTERLEAVED = 3
        }
    }

    /**
     * A action that is taken on a specific CLI input
     */
    interface Action {
        /**
         * Invoked when the cli encounters the trigger
         * @param cliBuffer the current cli buffer
         */
        fun onTrigger(cliBuffer: String)

        /**
         * Send this string to the application as an cli input
         * @return
         */
        fun getInput(): String
    }

    /**
     * A simple [Action] that prints the specified String to the
     * processes STDIN followed by a newline character.
     */
    open class StringAction(private val action: String) : Action {

        override fun onTrigger(cliBuffer: String) {
            // do nothing
        }

        override fun getInput(): String {
            return action
        }
    }

    /**
     * A error handler
     */
    fun interface ErrorHandler {
        /**
         * Called if the recipe could not be executed successfully.
         * @param exception An [IOException] if one of the pipes breaks,
         * a [TimeoutException] if the runner timed out
         * waiting for a trigger or any other
         * [RuntimeException].
         */
        fun onError(exception: Exception)
    }

    private class StepRunner(
        private val process: Process,
        private val firstStep: Step,
        private val errorHandler: ErrorHandler
    ) {

        /**
         * Wait for a trigger to appear and then input the specified sequence.
         * Note that if the trigger does not appear, the runner will timeout
         * after 10 seconds (or other, if the Step defines a custom timeout).
         */
        suspend fun runSteps() {
            // kept at top scope to enable debug logging
            var bufferContent: String? = null
            var currentSteps: List<Step> = Collections.singletonList(firstStep)

            try {
                InputStreamReader(process.inputStream).use { stdout ->
                    InputStreamReader(process.errorStream).use { stderr ->
                        PrintWriter(OutputStreamWriter(process.outputStream)).use { stdin ->
                            // Store the last 256 characters for matching on triggers
                            val buffer = CharArray(256)
                            var bufPos = 0

                            while (currentCoroutineContext().isActive) {
                                // Set to interleaved if there are multiple nodes at the same
                                // level with different stream types
                                var streamType = currentSteps[0].getStreamType()
                                for (step in currentSteps) {
                                    if (step.getStreamType() != streamType) {
                                        streamType = Step.INTERLEAVED
                                        break
                                    }
                                }

                                // Wait if required (e.g. OAuth)
                                val timeout = currentSteps[0].getTimeout()

                                // Read the next character and build an in-order string representation for triggers
                                readChar(buffer, bufPos, streamType, timeout, stdout, stderr)
                                bufPos++
                                if (bufPos != buffer.size) {
                                    bufferContent = String(buffer, bufPos, buffer.size - bufPos)
                                    bufferContent += String(buffer, 0, bufPos)
                                } else {
                                    bufferContent = String(buffer)
                                }

                                if (bufferContent!!.endsWith("\n")) {
                                    var index = bufferContent!!.lastIndexOf('\n', bufferContent!!.length - 2)
                                    if (index < 0) {
                                        index = 0
                                    }
                                    FLog.d(TAG, "rclone: %s", bufferContent!!.substring(index))
                                }

                                // Test if any of the current steps have matching triggers
                                val matchedStep = matchToTriggers(bufferContent!!, currentSteps)

                                if (null != matchedStep) {
                                    FLog.d(TAG, "run: Match for Step on '%s'", matchedStep.getTrigger())
                                    val action = matchedStep.getAction()
                                    action.onTrigger(bufferContent!!)
                                    FLog.d(TAG, "run: entering '%s'", action.getInput())
                                    stdin.println(action.getInput())
                                    stdin.flush()

                                    // copy to buffer (full transcript for debugging)
                                    val input = action.getInput().toCharArray()
                                    val inputTranscript = CharArray(input.size + 1)
                                    inputTranscript[inputTranscript.size - 1] = '\n'
                                    System.arraycopy(input, 0, inputTranscript, 0, input.size)
                                    for (c in inputTranscript) {
                                        if (bufPos >= buffer.size) {
                                            bufPos = 0
                                        }
                                        buffer[bufPos] = c
                                        bufPos++
                                    }
                                    // Promote the current step node as main path
                                    currentSteps = matchedStep.getFollowing()
                                    if (currentSteps.size <= 1) {
                                        FLog.d(TAG, "Run script finished")
                                        break
                                    }
                                }
                                if (bufPos >= buffer.size) {
                                    bufPos = 0
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (!currentCoroutineContext().isActive) return
                makeDebugReport(bufferContent, currentSteps, e)
                errorHandler.onError(e)
            } catch (e: TimeoutException) {
                if (!currentCoroutineContext().isActive) return
                makeDebugReport(bufferContent, currentSteps, e)
                errorHandler.onError(e)
            } catch (e: RuntimeException) {
                if (!currentCoroutineContext().isActive) return
                makeDebugReport(bufferContent, currentSteps, e)
                errorHandler.onError(e)
            }
        }

        fun matchToTriggers(bufferContent: String, currentSteps: List<Step>): Step? {
            var isMatch = false
            var matchedStep: Step? = null
            for (step in currentSteps) {
                when (step.getMatchType()) {
                    Step.ENDS_WITH -> isMatch = bufferContent.endsWith(step.getTrigger())
                    Step.CONTAINS -> isMatch = bufferContent.contains(step.getTrigger())
                }
                if (isMatch) {
                    matchedStep = step
                    break
                }
            }
            return matchedStep
        }

        private fun makeDebugReport(bufferContent: String?, currentSteps: List<Step>?, e: Exception) {
            if (null != bufferContent) {
                val sb = StringBuilder()
                if (null != currentSteps) {
                    for (step in currentSteps) {
                        sb.append(" - '").append(step.getTrigger()).append('\'')
                    }
                } else {
                    sb.append("(none)")
                }
                FLog.e(TAG, "run: transcript: \n%s\n active triggers:\n%s", e, bufferContent, sb)
            } else {
                FLog.e(TAG, "run: (no transcript)", e)
            }
        }

        @Throws(IOException::class, TimeoutException::class)
        private suspend fun readChar(
            buffer: CharArray,
            pos: Int,
            @Step.StreamType streamType: Int,
            timeout: Long,
            stdout: InputStreamReader,
            stderr: InputStreamReader
        ) {
            when (streamType) {
                Step.STDOUT -> buffer[pos] = readWithTimeout(stdout, timeout)
                Step.STDERR -> buffer[pos] = readWithTimeout(stderr, timeout)
                Step.INTERLEAVED ->
                    // Disable timeout for stderr to avoid delays in case when only stdout is used
                    buffer[pos] = if (stderr.ready()) readWithTimeout(stderr, timeout) else readWithTimeout(stdout, timeout)
            }
        }

        /**
         * Timeout if the specified interface is not ready within 10 seconds.
         * @param reader
         * @throws IOException
         */
        @Throws(IOException::class, TimeoutException::class)
        private suspend fun readWithTimeout(reader: InputStreamReader, timeout: Long): Char {
            var remaining = timeout
            if (reader.ready()) {
                return reader.read().toChar()
            } else {
                while (remaining > 0L) {
                    val startedAt = System.currentTimeMillis()
                    delay(100L)
                    if (reader.ready()) {
                        return reader.read().toChar()
                    }
                    val now = System.currentTimeMillis()
                    remaining -= now - startedAt
                }
                throw TimeoutException("Could not read char from CLI")
            }
        }
    }

    companion object {
        private const val TAG = "InteractiveRunner"
    }
}
