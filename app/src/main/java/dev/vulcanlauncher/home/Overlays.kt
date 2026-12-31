package dev.vulcanlauncher.home

import android.view.View
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.model.keepWidgets
import dev.vulcanlauncher.ui.snackbar

/**
 * What can be open over home. Panels (all but [MENU]) take one slot, a menu its own slot above them, so a folder's ⋮
 * menu opens over its folder. [darkScrim]: it sits on a dark scrim, which keeps light status bar icons over it.
 */
enum class OverlayKind(val darkScrim: Boolean = false) {
    FOLDER,
    OVERVIEW(darkScrim = true),
    RESIZE,
    NOW,
    MENU,
}

/**
 * One thing open over home: its [view] in the root, and its one way to close ([close]): [exit] plays its exit animation
 * (null: it just goes), then [closed] runs. [refresh] shows home's data again after it changed (see refreshOverlay);
 * false means what it showed is gone, and it closes. Opened and closed only through [OverlayHost].
 */
class Overlay(
    val kind: OverlayKind,
    val view: View,
    private val exit: ((done: () -> Unit) -> Unit)? = null,
    val refresh: (() -> Boolean)? = null,
    val coversTop: Boolean = true,
    val closed: () -> Unit = {},
) {
    internal var host: OverlayHost? = null

    fun close(animate: Boolean = true) {
        host?.close(this, animate)
    }

    /** Back inside it closes it, with its exit animation. */
    fun onBack() = close()

    internal fun playExit(done: () -> Unit) =
        exit?.let {
            it(done)
            true
        } ?: false
}

/** Home's open panel and menu: the only code that sets or clears them. */
class OverlayHost(private val a: MainActivity) {
    var panel: Overlay? = null
        private set

    var menu: Overlay? = null
        private set

    /** Opens [o], closing the panel (or menu) it replaces. */
    fun show(o: Overlay) {
        if (o.kind == OverlayKind.MENU) close(menu)
        else {
            close(menu, animate = false)
            close(panel)
        }
        a.root.addView(o.view)
        o.host = this
        if (o.kind == OverlayKind.MENU) menu = o else panel = o
        a.chrome.reconcile()
    }

    /** [animate] false: it goes at once (a reopen in place, a rebuild, its view already removed). */
    fun close(o: Overlay?, animate: Boolean = true) {
        when {
            o == null -> return
            o === panel -> {
                panel = null
                close(menu, animate = false)
            }
            o === menu -> menu = null
            else -> return // closed already
        }
        // Cleared first, so the root's onViewRemoved doesn't close it a second time.
        a.root.removeView(o.view)
        // An exit animation plays in the root's overlay layer: drawn, but already gone for touch, drags and Back.
        if (animate) {
            a.root.overlay.add(o.view)
            if (!o.playExit { a.root.overlay.remove(o.view) }) a.root.overlay.remove(o.view)
        }
        o.closed()
        a.chrome.reconcile()
    }

    /** Everything open, without animation: home is about to be built again. */
    fun closeAll() {
        close(menu, animate = false)
        close(panel, animate = false)
    }

    /**
     * The root lost [v]: an overlay whose view it was is closed, so the state never says open for a view that's gone.
     */
    fun removed(v: View) {
        listOfNotNull(menu, panel).firstOrNull { it.view === v }?.let { close(it, animate = false) }
    }
}

fun MainActivity.showOverlay(o: Overlay) = overlays.show(o)

/** Closes the open panel (not a menu over it). */
fun MainActivity.closeOverlay(animate: Boolean = true) = overlays.close(overlay, animate)

/**
 * Home's data changed (items, apps, labels, icons): the open panel shows it again, or closes when what it showed is
 * gone. The one call after a change; render() and the app callbacks make it.
 */
fun MainActivity.refreshOverlay() {
    overlay?.let { o -> if (o.refresh?.invoke() == false) o.close() }
}

/** "Item removed · Undo" for 2.5 seconds, just above the navigation bar; [finalize] runs if it wasn't undone. */
// Finalize is skipped if the activity is destroyed within the 2.5 s; the next start frees that widget ID
// (MainActivity.onCreate).
fun MainActivity.showUndo(item: Item, finalize: () -> Unit) {
    if (!looks.on("undoBar")) {
        finalize()
        return
    }
    val ids = item.widgetIds
    widgetFlow.undoWidgetIds += ids
    snackbar(
        getString(R.string.item_removed),
        onTimeout = {
            widgetFlow.undoWidgetIds -= ids
            finalize()
        },
    ) {
        widgetFlow.undoWidgetIds -= ids
        if (locked) {
            finalize()
            toast(R.string.layout_locked)
            return@snackbar
        }
        val restored =
            if (item.isWidget) {
                val kept = keepWidgets(listOf(item), ::widgetAlive).singleOrNull()
                if (kept == null) {
                    finalize()
                    return@snackbar
                }
                (item.widgetIds - kept.widgetIds.toSet()).forEach(widgetFlow::dropWidget)
                kept
            } else item
        // Its page may have been removed or its cells taken in the meantime: it then goes to the first free spot.
        val validPage = isDock(restored.page) || restored.page in 0 until pageLayout.pages
        val occupied =
            !validPage ||
                items.any {
                    it.page == restored.page &&
                        overlaps(restored.x, restored.y, restored.w, restored.h, it.x, it.y, it.w, it.h)
                }
        if (occupied) {
            // A dock item counts whole dock columns: on home it takes sub-cells.
            val (w, h) = dropSpan(restored, toDock = false, sub, looks.cols * sub, looks.rows * sub)
            if (!addItem(if (isDock(restored.page)) restored.copy(w = w, h = h) else restored, quiet = true)) {
                finalize()
                toast(R.string.no_room)
            }
        } else {
            editItems { it += restored }
        }
    }
}
