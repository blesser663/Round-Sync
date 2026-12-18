@file:OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)

package ca.pkay.rcloneexplorer.shell

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.View
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.InfiniteAnimationPolicy
import androidx.compose.ui.platform.WindowRecomposerFactory
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.core.os.HandlerCompat
import kotlinx.coroutines.awaitCancellation
import java.lang.ref.WeakReference
import java.util.Collections

private val trackedRecomposers = Collections.synchronizedList(mutableListOf<WeakReference<Recomposer>>())

/**
 * Keeps indeterminate Compose animations (for example a loading spinner) from continuously
 * scheduling frames on the Robolectric main looper. The operation stays suspended until the
 * recomposer is cancelled, so bounded frame pumps and `ActivityController.setup()` remain
 * deterministic and cannot spin forever on a leaked animation.
 */
private object SuspendedInfiniteAnimationPolicy : InfiniteAnimationPolicy {
    override suspend fun <R> onInfiniteOperation(block: suspend () -> R): R = awaitCancellation()
}

private val testWindowRecomposerFactory =
    object : WindowRecomposerFactory {
        override fun createRecomposer(view: View): Recomposer =
            view
                .createLifecycleAwareWindowRecomposer(SuspendedInfiniteAnimationPolicy, null)
                .also { recomposer ->
                    trackedRecomposers.add(WeakReference(recomposer))
                }
    }

/**
 * Robolectric recreates the main looper and Choreographer for each test, while
 * Compose caches its main dispatcher (and stale frame clock) in a static lazy. Active
 * recomposers from the previous test must also be cancelled because replacing the lazy
 * dispatcher does not stop their already-running frame loops.
 */
internal fun resetComposeMainDispatcher() {
    cancelTrackedRecomposers()
    WindowRecomposerPolicy.setFactory(testWindowRecomposerFactory)

    val delegateField = AndroidUiDispatcher::class.java.getDeclaredField("Main\$delegate")
    delegateField.isAccessible = true
    val replacement =
        lazy {
            val constructor =
                AndroidUiDispatcher::class.java.getDeclaredConstructor(
                    Choreographer::class.java,
                    Handler::class.java,
                )
            constructor.isAccessible = true
            val dispatcher =
                constructor.newInstance(
                    Choreographer.getInstance(),
                    HandlerCompat.createAsync(Looper.getMainLooper()),
                ) as AndroidUiDispatcher
            dispatcher + dispatcher.frameClock
        }
    setStaticFinalField(delegateField, replacement)
}

private fun cancelTrackedRecomposers() {
    val stale =
        synchronized(trackedRecomposers) {
            trackedRecomposers.toList().also { trackedRecomposers.clear() }
        }
    stale.forEach { reference -> reference.get()?.cancel() }
}

private fun setStaticFinalField(
    field: java.lang.reflect.Field,
    value: Any,
) {
    val unsafeClass = Class.forName("sun.misc.Unsafe")
    val unsafe =
        unsafeClass
            .getDeclaredField("theUnsafe")
            .apply { isAccessible = true }
            .get(null)
    val fieldClass = java.lang.reflect.Field::class.java
    val base = unsafeClass.getMethod("staticFieldBase", fieldClass).invoke(unsafe, field)
    val offset = unsafeClass.getMethod("staticFieldOffset", fieldClass).invoke(unsafe, field) as Long
    unsafeClass
        .getMethod("putObject", Any::class.java, Long::class.javaPrimitiveType, Any::class.java)
        .invoke(unsafe, base, offset, value)
}
