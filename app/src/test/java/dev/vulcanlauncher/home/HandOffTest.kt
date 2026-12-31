package dev.vulcanlauncher.home

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every hand-off to another app is one tracked flow, and each way it ends has one handler (#297, #298). */
class HandOffTest {
    /** A home whose stored hand-off ([saved]) outlives each [HandOffs] made over it, as data outlives the process. */
    private class Home(var clock: Long = 1_000L) {
        var saved: String? = null
        val ends = ArrayList<Pair<HandOff, HandOffEnd>>()

        fun start() =
            HandOffs(read = { saved }, write = { saved = it }, now = { clock }) { h, end, _ -> ends += h to end }
    }

    @Test
    fun aLaunchThatThrowsEndsAtOnceAndLeavesNothingOpen() {
        val home = Home()
        val flows = home.start()
        assertFalse(flows.start(REQ_VOICE, "x") { throw IllegalStateException("no app handles it") })
        assertNull(flows.current)
        assertNull(home.saved)
        assertEquals(listOf(HandOff(REQ_VOICE, "x", 1_000L) to HandOffEnd.FAILED), home.ends)
    }

    @Test
    fun itIsRecordedOnlyOnceTheLaunchReturned() {
        val home = Home()
        val flows = home.start()
        var openDuringLaunch: HandOff? = HandOff(-1)
        assertTrue(flows.start(REQ_CONFIG, "{\"id\":7}") { openDuringLaunch = flows.current })
        assertNull(openDuringLaunch)
        assertEquals(HandOff(REQ_CONFIG, "{\"id\":7}", 1_000L), flows.current)
        assertTrue(home.ends.isEmpty())
    }

    @Test
    fun aResultEndsItDeliveredOnce() {
        val home = Home()
        val flows = home.start()
        flows.start(REQ_SAVE_APK, "pkg 0 App 1.0.apk") {}
        flows.result(REQ_SAVE_APK, ok = true, data = null)
        flows.result(REQ_SAVE_APK, ok = true, data = null) // a second answer finds nothing open
        assertEquals(listOf(HandOff(REQ_SAVE_APK, "pkg 0 App 1.0.apk", 1_000L) to HandOffEnd.DELIVERED), home.ends)
        assertNull(flows.current)
    }

    @Test
    fun cancelEndsItCancelled() {
        val home = Home()
        val flows = home.start()
        flows.start(REQ_BIND, "w") {}
        flows.result(REQ_BIND, ok = false, data = null)
        assertEquals(HandOffEnd.CANCELLED, home.ends.single().second)
        assertNull(flows.current)
    }

    @Test
    fun anAnswerForAnotherCodeIsDropped() {
        val home = Home()
        val flows = home.start()
        flows.start(REQ_CONFIG, "w") {}
        flows.result(REQ_ICON, ok = true, data = null)
        assertTrue(home.ends.isEmpty())
        assertEquals(REQ_CONFIG, flows.current?.code)
    }

    @Test
    fun aColdStartKeepsARecentHandOff() {
        val home = Home()
        home.start().start(REQ_CONFIG, "w") {}
        home.clock += HANDOFF_MAX_AGE // killed while the setup screen was open, back within the age
        val restarted = home.start()
        restarted.expire()
        assertTrue(home.ends.isEmpty())
        assertEquals(HandOff(REQ_CONFIG, "w", 1_000L), restarted.current)
    }

    @Test
    fun aColdStartExpiresAnOldHandOff() {
        val home = Home()
        home.start().start(REQ_CONFIG, "w") {}
        home.clock += HANDOFF_MAX_AGE + 1 // the phone restarted mid-setup: no answer will come
        val restarted = home.start()
        restarted.expire()
        assertEquals(listOf(HandOff(REQ_CONFIG, "w", 1_000L) to HandOffEnd.EXPIRED), home.ends)
        assertNull(restarted.current)
    }

    @Test
    fun aResultAfterAProcessRestartIsDeliveredWithItsPayload() {
        val home = Home()
        home.start().start(REQ_CONFIG, "{\"id\":42}") {}
        home.clock += 3 * HANDOFF_MAX_AGE // however long the setup took: the answer comes before home resumes
        val restarted = home.start()
        restarted.result(REQ_CONFIG, ok = true, data = null)
        restarted.expire()
        assertEquals(listOf(HandOff(REQ_CONFIG, "{\"id\":42}", 1_000L) to HandOffEnd.DELIVERED), home.ends)
    }

    @Test
    fun aNewHandOffGivesUpTheOneNoAnswerCameFor() {
        val home = Home()
        val flows = home.start()
        flows.start(REQ_BIND, "old") {}
        flows.start(REQ_VOICE) {}
        assertEquals(listOf(HandOff(REQ_BIND, "old", 1_000L) to HandOffEnd.EXPIRED), home.ends)
        assertEquals(REQ_VOICE, flows.current?.code)
    }

    @Test
    fun aHandlerMayStartTheNextStep() {
        val home = Home()
        lateinit var flows: HandOffs
        flows =
            HandOffs(read = { home.saved }, write = { home.saved = it }, now = { home.clock }) { h, end, _ ->
                home.ends += h to end
                if (h.code == REQ_BIND && end == HandOffEnd.DELIVERED) flows.start(REQ_CONFIG, h.payload) {}
            }
        flows.start(REQ_BIND, "w") {}
        flows.result(REQ_BIND, ok = true, data = null)
        assertEquals(listOf(HandOff(REQ_BIND, "w", 1_000L) to HandOffEnd.DELIVERED), home.ends)
        assertEquals(HandOff(REQ_CONFIG, "w", 1_000L), flows.current)
    }

    @Test
    fun aPayloadKeepsItsSpaces() {
        val h = HandOff(REQ_SAVE_APK, "com.app 10 My App 2.1.apk", 5L)
        assertEquals(h, HandOff.decode(h.encode()))
        assertNull(HandOff.decode("garbage"))
        assertNull(HandOff.decode(null))
    }

    @Test
    fun failedSyncCommitDoesNotDoubleFireOrDropInProcessHandOff() {
        val files = dev.vulcanlauncher.model.FakeFiles()
        var clock = 1_000L
        val ends = ArrayList<Pair<HandOff, HandOffEnd>>()
        var syncWrites = 0
        var syncFailures = 0
        val flows =
            HandOffs(
                read = { files["data"].getString(HAND_OFF, null) },
                write = { v ->
                    persistHandOff(
                        v,
                        syncWrite = { encoded ->
                            syncWrites++
                            dev.vulcanlauncher.model.editSaved(files::get, sync = true) {
                                data.putString(HAND_OFF, encoded)
                            }
                        },
                        asyncWrite = { next ->
                            dev.vulcanlauncher.model.editSaved(files::get) {
                                if (next == null) data.remove(HAND_OFF) else data.putString(HAND_OFF, next)
                            }
                        },
                        onSyncFailure = { syncFailures++ },
                    )
                },
                now = { clock },
                ended = { h, end, _ -> ends += h to end },
            )
        // 1) Clearing on delivery uses async write (never fsyncs on UI thread and never rolls back into memory).
        assertTrue(flows.start(REQ_CONFIG, "{\"id\":42}") {})
        assertEquals(1, syncWrites)
        files["data"].failCommit = true
        flows.result(REQ_CONFIG, ok = true, data = null)
        assertEquals(1, syncWrites)
        assertNull("HAND_OFF must be cleared in memory even if disk sync would fail", flows.current)
        clock += HANDOFF_MAX_AGE + 1
        flows.expire()
        assertEquals(1, ends.size)

        // 2) Starting when sync commit fails falls back to async write so the live process still delivers the answer.
        ends.clear()
        assertTrue(flows.start(REQ_BIND, "{\"id\":43}") {})
        assertEquals(2, syncWrites)
        assertEquals(1, syncFailures)
        assertEquals(REQ_BIND, flows.current?.code)
        flows.result(REQ_BIND, ok = true, data = null)
        assertEquals(listOf(HandOff(REQ_BIND, "{\"id\":43}", clock) to HandOffEnd.DELIVERED), ends)
    }

    /** The guard: a hand-off started or answered anywhere else would bypass the flow and its handlers again. */
    @Test
    fun onlyTheFlowStartsHandOffs() {
        // The flow, and the activities that receive answers. PinActivity is Android's "add to home screen" dialog: its
        // widget bind is a hand-off too, routed through HandOffs.
        val allowed = setOf("home/HandOff.kt", "MainActivity.kt", "SettingsUi.kt", "PinActivity.kt")
        val call =
            Regex(
                "\\b(startActivityForResult|startActivityIfNeeded|startIntentSenderForResult|startAppWidgetConfigureActivityForResult)\\(",
            )
        val answer = Regex("\\bonActivityResult\\(")
        val code = Regex("\\bREQ_[A-Z_]+\\s*=")
        val root =
            listOf(File("src/main/java/dev/vulcanlauncher"), File("app/src/main/java/dev/vulcanlauncher")).firstOrNull {
                it.isDirectory
            } ?: error("Could not locate src/main/java/dev/vulcanlauncher")
        val files = root.walkTopDown().filter { it.extension == "kt" || it.extension == "java" }.toList()
        assertTrue("Expected Kotlin/Java source files under $root", files.isNotEmpty())
        val offenders =
            files
                .flatMap { f ->
                    val path = f.relativeTo(root).invariantSeparatorsPath
                    f.readLines().mapIndexedNotNull { i, line ->
                        val bad =
                            when {
                                code.containsMatchIn(line) -> path != "home/HandOff.kt"
                                call.containsMatchIn(line) ->
                                    path != "home/HandOff.kt" && !(path in allowed && overrides(line))
                                answer.containsMatchIn(line) -> path !in allowed
                                else -> false
                            }
                        if (bad) "$path:${i + 1}: ${line.trim()}" else null
                    }
                }
                .toList()
        assertTrue("start hand-offs through HandOffs.launch:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    /** SettingsActivity overrides startActivityForResult only to mark that it is leaving for a child screen. */
    private fun overrides(line: String) = line.trimStart().startsWith("override fun ") || line.contains("super.")
}
