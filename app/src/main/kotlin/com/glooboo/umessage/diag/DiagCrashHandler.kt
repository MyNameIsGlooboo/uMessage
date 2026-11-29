@file:Suppress("TooGenericExceptionCaught", "SwallowedException", "EmptyCatchBlock")

package com.glooboo.umessage.diag

/**
 * Records a fatal exception synchronously, then always calls the handler that was installed before. Installing it a
 * second time (Robolectric builds many Applications) does not wrap the handler again.
 */
object DiagCrashHandler {
    private val lock = Any()
    private var installed = false

    fun install() {
        install(
            get = { Thread.getDefaultUncaughtExceptionHandler() },
            set = { Thread.setDefaultUncaughtExceptionHandler(it) },
            write = { error -> Diag.logSync(DiagEvent.CrashEvent(System.currentTimeMillis()), error) },
        )
    }

    internal fun install(
        get: () -> Thread.UncaughtExceptionHandler?,
        set: (Thread.UncaughtExceptionHandler) -> Unit,
        write: (Throwable) -> Unit,
    ): Boolean = synchronized(lock) {
        if (installed) return false
        set(wrap(get(), write))
        installed = true
        true
    }

    internal fun wrap(
        previous: Thread.UncaughtExceptionHandler?,
        write: (Throwable) -> Unit,
    ): Thread.UncaughtExceptionHandler = Handler(previous, write)

    internal fun resetForTest() = synchronized(lock) {
        installed = false
    }

    private class Handler(
        private val previous: Thread.UncaughtExceptionHandler?,
        private val write: (Throwable) -> Unit,
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            try {
                write(error)
            } catch (_: Throwable) {
            } finally {
                try {
                    previous?.uncaughtException(thread, error)
                } catch (_: Throwable) {
                }
            }
        }
    }
}
