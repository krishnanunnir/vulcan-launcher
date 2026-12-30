package dev.vulcanlauncher.home

import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runs one set of Binder registrations (broadcast receivers, a LauncherApps callback, content observers) on [worker]
 * instead of the UI thread, and makes sure they are undone exactly once. Each registration is a call into
 * system_server; under its lock contention (cold boot, a busy OEM build) one took past the input timeout on the UI
 * thread and Play counted an ANR (`MainActivity.registerListeners`, 0.37.1).
 *
 * [start] queues the work once. [cancel], from the owner's teardown, returns true when the registrations have finished,
 * so the owner undoes them itself right away; a queued run is dropped instead, and one still running undoes its own
 * work on [worker] when it ends. Callbacks still arrive where each registration says (the UI thread's handler).
 */
class BackgroundRegistration(private val worker: Executor) {
    private val state = AtomicInteger(IDLE)

    /** Queues [register] on the worker, once; false if it was already started or cancelled. */
    fun start(register: () -> Unit, undo: () -> Unit): Boolean {
        if (!state.compareAndSet(IDLE, QUEUED)) return false
        worker.execute {
            if (!state.compareAndSet(QUEUED, RUNNING)) return@execute
            try {
                register()
            } finally {
                // Cancelled while registering: nobody else will undo what got registered.
                if (!state.compareAndSet(RUNNING, DONE)) undo()
            }
        }
        return true
    }

    /** Ends the registration for good. True when it had finished: the caller undoes it now, on its own thread. */
    fun cancel(): Boolean = state.getAndSet(CANCELLED) == DONE

    private companion object {
        const val IDLE = 0
        const val QUEUED = 1
        const val RUNNING = 2
        const val DONE = 3
        const val CANCELLED = 4
    }
}
