package dev.vulcanlauncher.home

import dev.vulcanlauncher.model.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which home icon an app swiped home from shrinks into (T1-03). */
class CloseTargetTest {
    private fun app(page: Int, x: Int, pkg: String, cls: String = "$pkg.Main", user: Long = 0) =
        Item(page, x, 0, pkg = pkg, cls = cls, user = user)

    private fun target(items: List<Item>, pkg: String, cls: String = "$pkg.Main", user: Long = 0) =
        closeTarget(items, pkg, cls, user, pages = listOf(1, -1))

    @Test
    fun exactAppOnTheShownPage() {
        val mail = app(1, 2, "mail")
        assertEquals(mail, target(listOf(app(1, 0, "maps"), mail), "mail"))
    }

    @Test
    fun otherPagesAndHiddenDockPagesDontCount() {
        // Page 0, and dock page 2 (-2), aren't showing.
        assertNull(target(listOf(app(0, 0, "mail"), app(-2, 0, "mail")), "mail"))
    }

    @Test
    fun homePageBeforeDock() {
        val onPage = app(1, 0, "mail")
        assertEquals(onPage, target(listOf(app(-1, 0, "mail"), onPage), "mail"))
        val inDock = app(-1, 0, "mail")
        assertEquals(inDock, target(listOf(inDock, app(0, 0, "mail")), "mail"))
    }

    @Test
    fun exactActivityBeforeAnotherOfItsPackage() {
        val contacts = app(1, 0, "contacts", "contacts.People")
        val dialer = app(-1, 0, "contacts", "contacts.Dialer")
        assertEquals(dialer, target(listOf(contacts, dialer), "contacts", "contacts.Dialer"))
        // No exact match: the package's icon (a shortcut or another activity of it) still beats nothing.
        assertEquals(contacts, target(listOf(contacts), "contacts", "contacts.Settings"))
    }

    @Test
    fun theWorkProfileTwinIsAnotherApp() {
        val work = app(1, 1, "mail", user = 10)
        val items = listOf(app(1, 0, "mail"), work)
        assertEquals(work, target(items, "mail", user = 10))
        assertNull(target(listOf(app(1, 0, "mail")), "mail", user = 10))
    }

    @Test
    fun anAppInAFolderClosesIntoTheFolder() {
        val folder = Item(1, 3, 0, folder = true, children = listOf(app(0, 0, "chat"), app(0, 0, "mail")))
        assertEquals(folder, target(listOf(folder), "mail"))
        // The app's own icon beats the folder holding it.
        val mail = app(-1, 0, "mail")
        assertEquals(mail, target(listOf(folder, mail), "mail"))
    }

    @Test
    fun widgetsOfTheAppArentTargets() {
        assertNull(target(listOf(Item(1, 0, 0, w = 4, h = 2, pkg = "mail", cls = "mail.Widget", widgetId = 7)), "mail"))
    }
}
