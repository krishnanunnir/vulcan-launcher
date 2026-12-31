package dev.vulcanlauncher.home

import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.ui.Toggle
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.readAsSwitch
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick

private const val HANDOFF_RELOCK_MS = 2 * 60_000L

/** Hand-offs that leave home temporarily to complete a layout edit (binding/configuring a widget, picking an icon). */
private val EDIT_HANDOFFS = setOf(REQ_BIND, REQ_CONFIG, REQ_SHORTCUT, REQ_ICON, REQ_RECONFIG, REQ_ACTION_SHORTCUT)

/**
 * The layout lock (`lockLayout`) and Nova's "unlock with automatic relock": an unlock for now ends whenever home is out
 * of sight (an app, Recents, Settings, the screen off), so Settings never shows a lock that home isn't keeping. A
 * rotation keeps it (saved state); a restart locks again.
 */
class LayoutLock(private val a: MainActivity) {
    private var unlockedForNow = false
    private var unlockedAt = 0L
    private var keptForHandOff: HandOff? = null

    val locked
        get() = a.looks.on("lockLayout") && !unlockedForNow

    /** [relock]: unlocked until home is left; otherwise the lock is turned off. */
    fun unlock(relock: Boolean) {
        val was = locked
        if (relock) {
            unlockedForNow = true
            unlockedAt = System.currentTimeMillis()
            keptForHandOff = null
        } else a.looks["lockLayout"] = "off"
        if (locked != was) a.refreshAccessibility()
    }

    fun lock() {
        val was = locked
        unlockedForNow = false
        unlockedAt = 0L
        keptForHandOff = null
        a.looks["lockLayout"] = "on"
        if (locked != was) a.refreshAccessibility()
    }

    /**
     * onStop: home went out of sight. [rotating]: only recreated for a configuration change. Behind a fresh edit screen
     * home just opened for its answer (a widget's setup, an image) it hasn't been left, once per hand-off; a stale or
     * abandoned hand-off still relocks cleanly (#106).
     */
    fun leftHome(rotating: Boolean) {
        if (rotating || !unlockedForNow) return
        val now = System.currentTimeMillis()
        val h = a.handOffs.current
        val keep =
            h != null &&
                h != keptForHandOff &&
                h.code in EDIT_HANDOFFS &&
                h.at >= unlockedAt &&
                now - h.at in 0 until HANDOFF_RELOCK_MS
        if (keep) {
            keptForHandOff = h
            return
        }
        keptForHandOff = null
        unlockedForNow = false
        unlockedAt = 0L
        a.refreshAccessibility()
    }

    fun save(out: Bundle) {
        out.putBoolean("unlockedForNow", unlockedForNow)
        out.putLong("unlockedAt", unlockedAt)
    }

    fun restore(state: Bundle?) {
        unlockedForNow = state?.getBoolean("unlockedForNow") == true
        unlockedAt = state?.getLong("unlockedAt") ?: 0L
        keptForHandOff = null
    }

    /**
     * Nova's lock sheet, wherever a locked layout blocks an edit: a padlock, why, and Unlock, by default only until
     * home is left. [then] runs after unlocking, to show the screen it came from unlocked.
     */
    fun ask(then: () -> Unit = {}) {
        var relock = true
        val toggle = Toggle(a, true)
        val pad = (24 * a.dp).toInt()
        val content =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    ImageView(a).apply { setImageDrawable(a.symbol("lock", a.m3.onSurfaceVariant, 36f)) },
                    LinearLayout.LayoutParams(-2, -2).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        bottomMargin = pad / 2
                    },
                )
                addView(
                    a.text(a.getString(R.string.lock_sheet_info), 14f, a.m3.onSurfaceVariant).apply {
                        setPadding(pad, 0, pad, pad / 3)
                    },
                )
                addView(
                    a.listItem(
                            null,
                            a.getString(R.string.lock_relock),
                            a.getString(R.string.lock_relock_info),
                            trailing = toggle,
                        ) {
                            toggle.checked = !toggle.checked
                            toggle.tick()
                            relock = toggle.checked
                        }
                        .apply {
                            readAsSwitch(toggle)
                            setPadding(pad, paddingTop, pad, paddingBottom) // lined up with the text above
                        },
                )
            }
        a.sheet()
            .setTitle(R.string.layout_locked)
            .setView(content)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.unlock) { _, _ ->
                unlock(relock)
                a.toast(R.string.layout_unlocked)
                then()
            }
            .show()
    }
}
