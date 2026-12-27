package dev.vulcanlauncher

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import dev.vulcanlauncher.model.ParsedQuery

/**
 * Drawer search end to end, on the real drawer: quick answers, conversions, aliases and their chip, app names an alias
 * must leave alone, a section browsed with a trailing space, the app strip keeping the drawer's row height beside rich
 * results (#151), hostile queries, and a search handed in from outside (selected text). Changes nothing it doesn't put
 * back: queries only. Run: adb shell am instrument -w -e check search
 * dev.vulcanlauncher.test/dev.vulcanlauncher.DeviceCheck
 */
class SearchCheck(private val test: Instrumentation) {
    private lateinit var a: MainActivity
    private val log = StringBuilder()
    private var failures = 0

    private fun ui(block: () -> Unit) = test.runOnMainSync(block)

    private fun <T> onUi(block: () -> T): T {
        val out = ArrayList<T>(1)
        ui { out += block() }
        return out[0]
    }

    private fun expect(name: String, ok: Boolean) {
        log.append("${if (ok) "PASS" else "FAIL"} $name\n")
        if (!ok) failures++
    }

    /** [done] runs on the test thread: it reads views through [onUi] or the helpers below. */
    private fun poll(ms: Long = 4000, done: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) {
            if (done()) return true
            SystemClock.sleep(100)
        }
        return done()
    }

    private val search
        get() = field(a.drawer, "search") as EditText

    private val parsed
        get() = field(a.drawer, "lastParsed") as ParsedQuery?

    private val panel
        get() = field(a.drawer, "searchPanel")!!

    private val richScroll
        get() = field(panel, "richScroll") as View

    private val chip
        get() = field(a.drawer, "scopeChip") as TextView

    private fun searchPanelClip() = field(panel, "clipboardBar") as View

    private fun type(q: String) {
        ui { search.setText(q) }
        test.waitForIdleSync()
        SystemClock.sleep(300)
    }

    /** Types [q] from a clean field with no filter pinned, as a fresh search starts. */
    private fun fresh(q: String) {
        ui {
            a.drawer.javaClass.getDeclaredMethod("unpin").apply { isAccessible = true }.invoke(a.drawer)
            search.setText("")
        }
        type(q)
    }

    private fun fieldText() = onUi { search.text.toString() }

    /** Every shown text in the rich results. */
    private fun richTexts() = onUi {
        all(richScroll).filter { it is TextView && it.isShown }.joinToString(" | ") { (it as TextView).text }
    }

    private fun appsShown() = onUi {
        (field(a.drawer, "entries") as List<*>).count { it?.javaClass?.simpleName == "AppE" }
    }

    fun run() {
        val context = test.targetContext
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        poll(10000) { MainActivity.running?.get()?.let { !it.isDestroyed && it.hasWindowFocus() } == true }
        a = MainActivity.running?.get() ?: error("Launcher did not start")
        val savedConfig = a.store.searchConfig()
        try {
            ui {
                a.store.saveSearchConfig(dev.vulcanlauncher.model.SearchConfig())
                a.drawer.invalidate()
                // A link on the clipboard, which the strip would offer were it on.
                a.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("link", "https://example.com/a"))
                a.drawer.show(false)
            }
            SystemClock.sleep(800)
            // Out of the box, what's new is off: an engine's alias is a plain word, and no clipboard strip shows.
            fresh("yt lo-fi")
            expect("by default yt is a plain word", parsed?.engine == null && fieldText() == "yt lo-fi")
            expect("by default no clipboard strip", onUi { !searchPanelClip().isShown })
            ui {
                a.store.saveSearchConfig(
                    dev.vulcanlauncher.model.SearchConfig(
                        enabledOverrides = mapOf("youtube" to true, "play" to true),
                        searchNotes = true,
                    ),
                )
                a.drawer.invalidate()
            }
            val rowBefore = onUi { field(field(a.drawer, "cells")!!, "rowHeight") as Int }

            type("12*7")
            expect("calculator answers 12*7 = 84", poll { onUi { richScroll.isShown } } && "84" in richTexts())

            type("5 km in mi")
            expect("conversion 5 km in mi shows 3.107", poll { "3.107" in richTexts() })

            type("time in tokyo")
            expect("world clock answers time in tokyo", poll { "Tokyo" in richTexts() })

            fresh("yt lo-fi")
            expect("yt alias picks YouTube", parsed?.engine?.id == "youtube")
            expect(
                "its chip shows and names it for TalkBack",
                onUi {
                    chip.isShown && chip.contentDescription?.contains("YouTube") == true
                },
            )
            expect("the alias moves into the chip, the field keeps \"lo-fi\"", fieldText() == "lo-fi")
            ui { search.setText("") }
            expect("the empty field says what it searches", onUi { search.hint.contains("YouTube") })
            ui { search.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)) }
            test.waitForIdleSync()
            expect("backspace in the empty field takes the chip off", onUi { !chip.isShown })

            fresh("play:store")
            expect("colon form always forces the alias", parsed?.engine?.id == "play" && fieldText() == "store")

            // An installed app whose name starts with an alias word stays an app search (#: play store, map my run).
            val aliases = setOf("c", "s", "n", "b", "yt", "g", "m", "w", "r", "play", "store", "maps", "cal", "note")
            val spaced = onUi {
                a.repo.apps.values.map { a.repo.label(it) }
            }
                .firstOrNull { l -> ' ' in l && l.substringBefore(' ').lowercase() in aliases }
            if (spaced == null) log.append("SKIP alias vs app name: no app here starts with an alias word\n")
            else {
                fresh(spaced)
                expect(
                    "\"$spaced\" stays an app search",
                    parsed?.engine == null && appsShown() > 0 && fieldText() == spaced,
                )
            }

            fresh("n ")
            expect("trailing-space alias browses Notes", parsed?.browseSection == true)

            fresh("settings")
            // An app and settings rows together: the apps sit in a one-row strip of the drawer's own row height.
            if (poll { onUi { richScroll.isShown } } && appsShown() > 0) {
                val (content, row) =
                    onUi {
                        val grid = field(a.drawer, "grid") as View
                        (grid.parent as View).height - grid.paddingTop - grid.paddingBottom to
                            (field(field(a.drawer, "cells")!!, "rowHeight") as Int)
                    }
                expect("app strip is one drawer row ($content px vs $row px)", row > 0 && content == row)
                expect("row height unchanged by search ($rowBefore → $row)", rowBefore <= 0 || row == rowBefore)
            } else log.append("SKIP strip height: \"settings\" showed no app beside rich results\n")

            for (q in
                listOf(
                    "((((((((((1",
                    "1/0",
                    "%s",
                    "javascript:alert(1)",
                    ":",
                    "c:",
                    "yt:",
                    "x".repeat(500),
                    "😀 🙂",
                    "0,125*8",
                    "2^3^2^2^2",
                    "in 10000 years",
                    "#zzzzzz",
                    "rgb(999,999,999)",
                )) {
                fresh(q)
            }
            expect("hostile queries leave the launcher up", onUi { !a.isDestroyed && a.drawer.visible })

            fresh("")
            expect("clearing hides rich results and the chip", poll { onUi { !richScroll.isShown && !chip.isShown } })

            // Selected text handed in from another app opens the drawer on it.
            ui { a.drawer.hide(false) }
            SystemClock.sleep(400)
            context.startActivity(
                Intent(Intent.ACTION_PROCESS_TEXT)
                    .setClassName(context, "dev.vulcanlauncher.EntryActivity")
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_PROCESS_TEXT, "  5 km in mi  ")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            expect(
                "selected text opens the drawer searching it",
                poll(6000) { onUi { a.drawer.visible && search.text.toString() == "5 km in mi" } },
            )

            // Handed in with an alias: the alias moves into the chip as the text lands (it once crashed the launcher).
            ui { a.drawer.hide(false) }
            SystemClock.sleep(400)
            context.startActivity(
                Intent(Intent.ACTION_PROCESS_TEXT)
                    .setClassName(context, "dev.vulcanlauncher.EntryActivity")
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_PROCESS_TEXT, "yt lo-fi")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            expect(
                "selected \"yt lo-fi\" opens on YouTube with \"lo-fi\" typed",
                poll(6000) {
                    onUi { !a.isDestroyed && a.drawer.visible && search.text.toString() == "lo-fi" } &&
                        parsed?.engine?.id == "youtube"
                },
            )

            // More text handed in is a new search: the YouTube filter left pinned doesn't carry over.
            context.startActivity(
                Intent(Intent.ACTION_PROCESS_TEXT)
                    .setClassName(context, "dev.vulcanlauncher.EntryActivity")
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_PROCESS_TEXT, "weather")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            expect(
                "new selected text drops the old filter",
                poll(6000) { onUi { search.text.toString() == "weather" && !chip.isShown } },
            )
        } catch (e: Throwable) {
            failures++
            log.append("ERROR ${e.stackTraceToString()}\n")
        } finally {
            runCatching {
                ui {
                    a.store.saveSearchConfig(savedConfig)
                    a.drawer.invalidate()
                    search.setText("")
                    a.drawer.hide(false)
                }
            }
        }
        log.append(if (failures == 0) "ALL SEARCH CHECKS PASSED\n" else "$failures FAILED\n")
        test.finish(
            if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", log.toString()) },
        )
    }
}
