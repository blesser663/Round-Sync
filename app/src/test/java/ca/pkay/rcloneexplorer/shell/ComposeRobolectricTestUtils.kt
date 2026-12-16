package ca.pkay.rcloneexplorer.shell

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.core.os.HandlerCompat

/**
 * Robolectric recreates the main looper and Choreographer for each test, while
 * Compose caches its main dispatcher (and stale frame clock) in a static lazy.
 */
internal fun resetComposeMainDispatcher() {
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
