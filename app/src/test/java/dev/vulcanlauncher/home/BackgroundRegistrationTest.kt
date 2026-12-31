package dev.vulcanlauncher.home

import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Home's receivers are registered off the UI thread and must be undone exactly once, whatever the timing. */
class BackgroundRegistrationTest {
    /** Runs queued work only when told to, as a worker thread that hasn't got to it yet. */
    private class Queue : Executor {
        val tasks = ArrayList<Runnable>()

        override fun execute(command: Runnable) {
            tasks += command
        }

        fun runAll() {
            val now = tasks.toList()
            tasks.clear()
            now.forEach { it.run() }
        }
    }

    @Test
    fun registersOnTheWorkerAndTheOwnerUndoesFinishedWork() {
        val q = Queue()
        val r = BackgroundRegistration(q)
        val log = ArrayList<String>()
        assertTrue(r.start({ log += "register" }, { log += "undo" }))
        assertEquals(emptyList<String>(), log) // nothing on the caller's thread
        q.runAll()
        assertEquals(listOf("register"), log)
        assertTrue(r.cancel()) // finished: the owner undoes it itself
        assertEquals(listOf("register"), log)
    }

    @Test
    fun startsOnlyOnce() {
        val q = Queue()
        val r = BackgroundRegistration(q)
        var registered = 0
        assertTrue(r.start({ registered++ }, {}))
        assertFalse(r.start({ registered++ }, {})) // a rebuild asks again
        q.runAll()
        assertEquals(1, registered)
    }

    @Test
    fun cancelledBeforeItRanRegistersNothing() {
        val q = Queue()
        val r = BackgroundRegistration(q)
        val log = ArrayList<String>()
        r.start({ log += "register" }, { log += "undo" })
        assertFalse(r.cancel()) // nothing to undo yet
        q.runAll()
        assertEquals(emptyList<String>(), log)
        assertFalse(r.start({ log += "register" }, {})) // and never starts again
    }

    @Test
    fun cancelledWhileRunningUndoesItsOwnWork() {
        lateinit var r: BackgroundRegistration
        val log = ArrayList<String>()
        r = BackgroundRegistration(Executor { it.run() })
        r.start(
            {
                log += "register"
                // onDestroy lands while the Binder calls are still under way.
                assertFalse(r.cancel())
            },
            { log += "undo" },
        )
        assertEquals(listOf("register", "undo"), log)
    }

    @Test
    fun aFailedRegistrationCancelledMidwayIsStillUndone() {
        lateinit var r: BackgroundRegistration
        val log = ArrayList<String>()
        r = BackgroundRegistration(Executor { runCatching { it.run() } })
        r.start(
            {
                r.cancel()
                error("system_server refused")
            },
            { log += "undo" },
        )
        assertEquals(listOf("undo"), log)
    }
}
