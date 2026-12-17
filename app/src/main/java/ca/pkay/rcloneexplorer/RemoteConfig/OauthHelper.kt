package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import ca.pkay.rcloneexplorer.InteractiveRunner
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.lang.ref.WeakReference
import java.util.regex.Pattern

private const val TAG = "OAuthHelper"
private const val OAUTH_REGEX = "go to the following link: ([^\\s]+)"

private fun launchBrowser(
    context: Context,
    url: String,
) {
    val builder = CustomTabsIntent.Builder()
    val customTabsIntent = builder.build()
    try {
        customTabsIntent.launchUrl(context, url.toUri())
    } catch (e: SecurityException) {
        // This happens if a buggy third party component is registered for
        // browser intents with a non-exported activity.
        // TODO: Fix this for Android TV
        FLog.e(TAG, "Could not launch browser", e)
    }
}

/**
 * Provides utility methods for authorization of OAuth remotes
 */
class OauthHelper {
    companion object {
        private val oauthProcessToken = OauthProcessToken()

        /**
         * Ensure that an OAuth attempt can be made.
         */
        @JvmStatic
        fun registerRunner(runner: InteractiveRunner) {
            oauthProcessToken.forceRelease()
            oauthProcessToken.acquire(runner)
        }

        /**
         * Save the options in the rclone config file and start the OAuth authentication process
         * for a new remote.
         */
        @JvmStatic
        suspend fun createOptionsWithOauth(
            options: ArrayList<String>,
            rclone: Rclone,
            context: Context,
        ): Boolean = createOptionsWithOauth(RemoteConfigOperation.CREATE, options, rclone, context)

        /**
         * Save the options in the rclone config file using the requested create/update command
         * and start the OAuth authentication process.
         * @param operation whether this is a new remote or an edit of an existing remote
         * @param options a list of rclone arguments matching the operation
         * @param rclone the rclone to use
         * @param context a context to start
         * @return true if successful
         */
        @JvmStatic
        suspend fun createOptionsWithOauth(
            operation: RemoteConfigOperation,
            options: ArrayList<String>,
            rclone: Rclone,
            context: Context,
        ): Boolean {
            // Since authorization uses a fixed port, shut down previous attempt before
            // waiting for the configuration transaction lock.
            oauthProcessToken.forceRelease()

            return ConfigFileCoordinator.withTransaction {
                val process = startConfigProcess(rclone, operation, options) ?: return@withTransaction false
                val authScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val currentAuth = UrlAuthSession(process, context, authScope)
                oauthProcessToken.acquire(currentAuth)
                currentAuth.start()
                try {
                    val exitCode = runInterruptible(Dispatchers.IO) { process.waitFor() }
                    exitCode == 0
                } catch (e: CancellationException) {
                    FLog.d(TAG, "Auth stopped by cancellation")
                    throw e
                } finally {
                    currentAuth.forceStop()
                    authScope.cancel()
                }
            }
        }
    }

    interface AuthAttempt {
        fun forceStop()

        fun isStopped(): Boolean
    }

    // Since OAuth always blocks port 53682, only a single authentication
    // attempt is allowed at a time.
    class OauthProcessToken {
        @Volatile
        private var threadAuthThread: WeakReference<AuthAttempt>? = null

        @Volatile
        private var runner: WeakReference<InteractiveRunner>? = null

        @Synchronized
        fun acquire(controlThread: AuthAttempt): Boolean {
            val oldAttemptStopped = forceRelease()
            threadAuthThread = WeakReference(controlThread)
            return oldAttemptStopped
        }

        @Synchronized
        fun acquire(runner: InteractiveRunner): Boolean {
            val oldAttemptStopped = forceRelease()
            this.runner = WeakReference(runner)
            return oldAttemptStopped
        }

        @Synchronized
        fun forceRelease(): Boolean {
            val oldThread = threadAuthThread?.get()
            val oldRunner = runner?.get()
            threadAuthThread = null
            runner = null
            var killed = false

            if (oldThread != null) {
                if (!oldThread.isStopped()) {
                    FLog.d(TAG, "Removing old auth attempt")
                    killed = true
                }
                // Even if the stderr reader has finished, the rclone process
                // may still be alive; always clean it up before another attempt.
                oldThread.forceStop()
            }

            if (oldRunner != null) {
                FLog.d(TAG, "Removing old re-auth attempt")
                oldRunner.forceStop()
                killed = true
            }

            return killed
        }
    }

    /**
     * Monitor a rclone process for an authentication url and launch a browser
     * tab for the user. Note: this consumes the processes InputStream (stdout).
     */
    class UrlAuthSession(
        private val process: Process,
        private val context: Context,
        private val scope: CoroutineScope,
    ) : AuthAttempt {
        private companion object {
            private val pattern = Pattern.compile(OAUTH_REGEX, 0)
            private const val URL_AUTH_TAG = "UrlAuthSession"
        }

        @Volatile
        private var stopped = false

        fun start() {
            scope.launch {
                try {
                    BufferedReader(InputStreamReader(process.errorStream)).use { br ->
                        var line = br.readLine()
                        while (line != null) {
                            val matcher = pattern.matcher(line)
                            if (matcher.find()) {
                                val url = matcher.group(1)
                                if (url != null) {
                                    launchBrowser(context, url)
                                }

                                // Do NOT break here, or the stream will be closed.
                                // When rclone then tries to write to the stream, it will receive SIGPIPE
                                // and rclone will exit confused why it can't just output its log messages.
                                // Instead, wait for rclone to close the stream.
                            }
                            line = br.readLine()
                        }
                    }
                } catch (e: IOException) {
                    if (stopped) {
                        FLog.v(URL_AUTH_TAG, "Authentication attempt stopped")
                        return@launch
                    }
                    FLog.e(URL_AUTH_TAG, "Could not read auth url", e)
                    process.destroy()
                } finally {
                    stopped = true
                }
            }
        }

        override fun forceStop() {
            stopped = true
            process.destroy()
        }

        override fun isStopped(): Boolean = stopped
    }

    private class OauthAction(
        private val context: Context,
    ) : InteractiveRunner.Action {
        companion object {
            private val pattern = Pattern.compile(OAUTH_REGEX, 0)
        }

        override fun onTrigger(cliBuffer: String) {
            val matcher = pattern.matcher(cliBuffer)
            if (matcher.find()) {
                val url = matcher.group(1)
                if (url != null) {
                    launchBrowser(context, url)
                }
            } else {
                FLog.w(TAG, "onTrigger: could not extract auth URL from buffer: %s", cliBuffer)
            }
        }

        override fun getInput(): String = ""
    }

    class InitOauthStep(
        context: Context,
    ) : InteractiveRunner.Step(
            TRIGGER,
            OauthAction(context),
        ) {
        companion object {
            private const val TRIGGER = "Log in and authorize rclone for access"
        }
    }

    class OauthFinishStep :
        InteractiveRunner.Step(
            TRIGGER,
            InteractiveRunner.Step.ENDS_WITH,
            InteractiveRunner.Step.STDOUT,
            InteractiveRunner.StringAction(""),
        ) {
        companion object {
            private const val TRIGGER = "Got code\n"
        }

        override fun getTimeout(): Long = 5 * 60 * 1000L
    }
}
