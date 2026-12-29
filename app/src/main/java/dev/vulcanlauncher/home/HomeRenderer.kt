package dev.vulcanlauncher.home

import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.icons.BadgeStyle
import dev.vulcanlauncher.icons.IconStyle
import dev.vulcanlauncher.icons.accessibleActions
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.dockIndex
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.ui.onHold

/** Owns the work queued for the current view tree. Home owns the item model and the live view indexes. */
internal class HomeRenderer(private val a: MainActivity) {
    private var mounted: List<Item>? = null
    private var modelVersion = -1L
    private var deferredItems: List<Item> = emptyList()
    private var deferredRender: Runnable? = null

    fun reset() {
        mounted = null
        cancel()
    }

    private fun cancel() {
        deferredItems = emptyList()
        deferredRender?.let { a.root.removeCallbacks(it) }
        deferredRender = null
    }

    private fun mountItem(item: Item, home: IconStyle, dockStyle: IconStyle, badge: BadgeStyle): Unit =
        with(a) {
            val cell =
                (if (isDock(item.page)) dockPages.getOrNull(dockIndex(item.page)) else pages.getOrNull(item.page))
                    ?: return
            if (item.x + item.w > cell.cols || item.y + item.h > cell.rows) return // no room after a grid change
            val v = itemView(item, if (isDock(item.page)) dockStyle else home, badge) ?: return
            v.layoutParams = CellLayout.CellParams(item.x, item.y, item.w, item.h)
            v.onHold { drag.startDrag(it, item) }
            attachActions(v, item)
            cell.addView(v)
            views[item] = v
            viewItems[v] = item
        }

    private fun attachActions(v: View, item: Item): Unit =
        with(a) {
            val inner =
                accessibleActions(
                    v,
                    { homeMenus.showPopup(v, item) },
                    if (locked) null
                    else {
                        { moveToPage(item) }
                    },
                    if (locked) emptyMap() else accessibleMoveDirs(item),
                )
            if (v is WidgetStack) preserveStackScrollActions(v, inner)
        }

    /** Re-applies item accessibility actions, e.g. after the layout lock changes which moves are offered. */
    fun refreshAccessibility(): Unit =
        with(a) {
            for ((v, item) in viewItems) attachActions(v, item)
        }

    /**
     * [accessibleActions] installs a delegate, whose defaults dispatch to View's `*Internal` hooks and so bypass
     * [WidgetStack]'s public overrides for scrolling. Wrap [inner] directly (without using API 29's
     * `getAccessibilityDelegate`) so TalkBack keeps both the menu/move actions and stack scroll actions.
     */
    private fun preserveStackScrollActions(v: WidgetStack, inner: View.AccessibilityDelegate) {
        v.accessibilityDelegate =
            object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    inner.onInitializeAccessibilityNodeInfo(host, info)
                    info.isScrollable = true
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
                }

                override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean =
                    when (action) {
                        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> {
                            v.flipBy(1)
                            true
                        }
                        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> {
                            v.flipBy(-1)
                            true
                        }
                        else -> inner.performAccessibilityAction(host, action, args)
                    }
            }
    }

    /** Populates any off-screen pages deferred past frame 1. Safe to call repeatedly; no-op once flushed. */
    fun flush(): Unit =
        with(a) {
            if (deferredItems.isEmpty()) return
            val pending = deferredItems
            cancel()
            if (isDestroyed) return
            val home = style("")
            val dockStyle = style("dock")
            val badge = badgeStyle()
            for (item in pending) mountItem(item, home, dockStyle, badge)
            badges.update()
            glance.update()
            folderFx.settle()
        }

    /** Local edits only. Compare ordered lists so overlap changes and both ends of a move are included. */
    fun edited() {
        val previous = mounted
        if (previous == null || deferredItems.isNotEmpty() || modelVersion != a.repo.version) {
            render(false)
            return
        }
        val before = previous.groupBy { it.page }
        val after = a.items.groupBy { it.page }
        val dirty = (before.keys + after.keys).filterTo(mutableSetOf()) { before[it] != after[it] }
        render(false, dirty)
    }

    /**
     * Apps that are missing are skipped, not deleted; ones Android still has show greyed (#173). When [deferOffscreen]
     * is true (initial build), non-visible pages mount right after frame 1 so off-screen widgets and icons don't stall
     * cold start.
     */
    fun render(deferOffscreen: Boolean, dirty: Set<Int>? = null): Unit =
        with(a) {
            cancel()
            mounted = items
            modelVersion = repo.version
            for (cell in pages + dockPages) {
                if (dirty == null || cell.page in dirty) cell.removeAllViews()
            }
            if (dirty == null) {
                views.clear()
                viewItems.clear()
                iconViews.clear()
            } else {
                views.keys.removeAll { it.page in dirty }
                viewItems.values.removeAll { it.page in dirty }
                iconViews.removeAll { it.parent == null }
            }
            val home = style("")
            val dockStyle = style("dock")
            val badge = badgeStyle()
            val visiblePage = workspace.current
            val visibleDock = dock.current
            val deferred = if (deferOffscreen) ArrayList<Item>() else null
            for (item in items) {
                if (dirty != null && item.page !in dirty) continue
                if (
                    deferred != null &&
                        if (isDock(item.page)) dockIndex(item.page) != visibleDock else item.page != visiblePage
                ) {
                    deferred += item
                    continue
                }
                mountItem(item, home, dockStyle, badge)
            }
            if (!deferred.isNullOrEmpty()) {
                deferredItems = deferred
                val r = Runnable(lifetime.bind(this@HomeRenderer::flush))
                deferredRender = r
                // root isn't attached yet during build(): root.post queues until after frame 1's performTraversals.
                root.post(r)
            }
            widgetFlow.pruneViews()
            badges.update()
            glance.update()
            folderFx.settle()
            refreshOverlay()
            chrome.reconcile()
        }
}
