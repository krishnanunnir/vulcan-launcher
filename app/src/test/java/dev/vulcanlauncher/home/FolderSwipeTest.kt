package dev.vulcanlauncher.home

import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.itemsFromJson
import dev.vulcanlauncher.model.itemsToJson
import dev.vulcanlauncher.model.pinsByApp
import dev.vulcanlauncher.model.shortcutCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Folder child icon swipe actions (#285): the gesture disambiguation ([folderChildSwipeDir]), that swipe fields persist
 * on folder children through the store, and that [pinsByApp] keeps shortcuts a folder child's swipe opens.
 */
class FolderSwipeTest {

    // ---- Gesture disambiguation ----

    @Test
    fun swipeUpClaimedWhenChildHasSwipeUpAction() {
        assertEquals("up", folderChildSwipeDir(dx = 0f, dy = -50f, slop = 10f, hasUp = true, hasDown = false))
    }

    @Test
    fun swipeDownClaimedWhenChildHasSwipeDownAction() {
        assertEquals("down", folderChildSwipeDir(dx = 0f, dy = 50f, slop = 10f, hasUp = false, hasDown = true))
    }

    @Test
    fun swipeUpNotClaimedWhenChildHasNoSwipeUpAction() {
        // The ScrollView scrolls instead.
        assertNull(folderChildSwipeDir(dx = 0f, dy = -50f, slop = 10f, hasUp = false, hasDown = true))
    }

    @Test
    fun swipeDownNotClaimedWhenChildHasNoSwipeDownAction() {
        assertNull(folderChildSwipeDir(dx = 0f, dy = 50f, slop = 10f, hasUp = true, hasDown = false))
    }

    @Test
    fun horizontalMoveNotClaimedEvenWithSwipeActions() {
        // The Workspace pager turns the page.
        assertNull(folderChildSwipeDir(dx = -50f, dy = 5f, slop = 10f, hasUp = true, hasDown = true))
        assertNull(folderChildSwipeDir(dx = 50f, dy = -5f, slop = 10f, hasUp = true, hasDown = true))
    }

    @Test
    fun diagonalMoveWithHorizontalDominantNotClaimed() {
        assertNull(folderChildSwipeDir(dx = 40f, dy = -30f, slop = 10f, hasUp = true, hasDown = true))
    }

    @Test
    fun diagonalMoveWithVerticalDominantClaimed() {
        assertEquals("up", folderChildSwipeDir(dx = 5f, dy = -50f, slop = 10f, hasUp = true, hasDown = true))
        assertEquals("down", folderChildSwipeDir(dx = -5f, dy = 50f, slop = 10f, hasUp = true, hasDown = true))
    }

    @Test
    fun movementWithinSlopNotClaimed() {
        assertNull(folderChildSwipeDir(dx = 0f, dy = -5f, slop = 10f, hasUp = true, hasDown = true))
        assertNull(folderChildSwipeDir(dx = 0f, dy = 10f, slop = 10f, hasUp = true, hasDown = true))
    }

    @Test
    fun exactlyAtSlopNotClaimed() {
        assertNull(folderChildSwipeDir(dx = 0f, dy = -10f, slop = 10f, hasUp = true, hasDown = true))
    }

    @Test
    fun childWithBothActionsClaimsEitherDirection() {
        assertEquals("up", folderChildSwipeDir(dx = 0f, dy = -50f, slop = 10f, hasUp = true, hasDown = true))
        assertEquals("down", folderChildSwipeDir(dx = 0f, dy = 50f, slop = 10f, hasUp = true, hasDown = true))
    }

    @Test
    fun childWithNoActionsClaimsNothing() {
        assertNull(folderChildSwipeDir(dx = 0f, dy = -50f, slop = 10f, hasUp = false, hasDown = false))
        assertNull(folderChildSwipeDir(dx = 0f, dy = 50f, slop = 10f, hasUp = false, hasDown = false))
    }

    // ---- Swipe persistence on folder children ----

    @Test
    fun folderChildSwipeFieldsSurviveStoreRoundTrip() {
        val child =
            Item(
                0,
                0,
                0,
                pkg = "com.example.app",
                cls = "Main",
                swipe = "drawer",
                swipeDown = "notifications",
            )
        val folder = Item(0, 0, 0, folder = true, label = "Apps", children = listOf(child))
        val restored = itemsFromJson(itemsToJson(listOf(folder)))[0]
        assertEquals("drawer", restored.children[0].swipe)
        assertEquals("notifications", restored.children[0].swipeDown)
    }

    @Test
    fun folderChildEmptySwipeFieldsSurviveStoreRoundTrip() {
        val child = Item(0, 0, 0, pkg = "com.example.app", cls = "Main")
        val folder = Item(0, 0, 0, folder = true, children = listOf(child))
        val restored = itemsFromJson(itemsToJson(listOf(folder)))[0]
        assertEquals("", restored.children[0].swipe)
        assertEquals("", restored.children[0].swipeDown)
    }

    @Test
    fun folderChildSwipeCopyPreservesFields() {
        // The edit flow copies the item with updated fields; unused fields stay.
        val child = Item(0, 0, 0, pkg = "com.example.app", swipe = "drawer", swipeDown = "search")
        val edited = child.copy(label = "New label")
        assertEquals("drawer", edited.swipe)
        assertEquals("search", edited.swipeDown)
    }

    // ---- pinsByApp retention ----

    @Test
    fun pinsByAppIncludesFolderChildSwipeShortcuts() {
        val child =
            Item(
                0,
                0,
                0,
                pkg = "com.example.app",
                swipe = shortcutCode("com.example.app", "swipeUpShortcut", 0),
                swipeDown = shortcutCode("com.example.app", "swipeDownShortcut", 0),
            )
        val folder = Item(0, 0, 0, folder = true, children = listOf(child))
        val pins = pinsByApp(listOf(folder), emptyList())
        assertEquals(
            setOf("swipeUpShortcut", "swipeDownShortcut"),
            pins["com.example.app" to 0L]?.toSet(),
        )
    }

    @Test
    fun pinsByAppIncludesFolderChildItselfAndItsSwipeShortcuts() {
        val shortcutChild = Item(0, 0, 0, pkg = "com.example.app", shortcutId = "pinned", user = 0)
        val swipeChild =
            Item(
                0,
                1,
                0,
                pkg = "com.example.app",
                swipe = shortcutCode("com.example.app", "fromSwipe", 0),
            )
        val folder = Item(0, 0, 0, folder = true, children = listOf(shortcutChild, swipeChild))
        val pins = pinsByApp(listOf(folder), emptyList())
        assertEquals(setOf("pinned", "fromSwipe"), pins["com.example.app" to 0L]?.toSet())
    }

    @Test
    fun pinsByAppIgnoresNonShortcutSwipeActions() {
        val child = Item(0, 0, 0, pkg = "com.example.app", swipe = "drawer", swipeDown = "page:2")
        val folder = Item(0, 0, 0, folder = true, children = listOf(child))
        val pins = pinsByApp(listOf(folder), emptyList())
        // No shortcut codes, so nothing is pinned for this app.
        assertNull(pins["com.example.app" to 0L])
    }
}
