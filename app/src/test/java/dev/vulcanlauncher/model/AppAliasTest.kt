package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAliasTest {
    @Test
    fun parseAppKeyHandlesValidAndMalformed() {
        assertEquals(
            Triple("com.ftband.mono", "com.ftband.mono.NewYear", 0L),
            parseAppKey("com.ftband.mono/com.ftband.mono.NewYear/0"),
        )
        assertEquals(Triple("com.a", "com.a.Main", 10L), parseAppKey("com.a/com.a.Main/10"))
        assertNull(parseAppKey("folder:Work"))
        assertNull(parseAppKey("com.a/com.a.Main"))
        assertNull(parseAppKey("com.a/com.a.Main/notnum"))
        assertNull(parseAppKey("com.a/b/c/0"))
    }

    @Test
    fun resolveAppKeyPrefersExactMatchThenSolePackageAlias() {
        val active =
            setOf(
                "com.ftband.mono/com.ftband.mono.NewYear/0",
                "com.multi/com.multi.A/0",
                "com.multi/com.multi.B/0",
                "com.ftband.mono/com.ftband.mono.Work/10",
            )
        // Exact match wins
        assertEquals("com.multi/com.multi.A/0", resolveAppKey("com.multi/com.multi.A/0", active))
        // Swapped alias resolves to sole active activity in same profile
        assertEquals(
            "com.ftband.mono/com.ftband.mono.NewYear/0",
            resolveAppKey("com.ftband.mono/com.ftband.mono.Default/0", active),
        )
        // Profile isolation: user 10 resolves to user 10, user 99 does not cross-match user 0
        assertEquals(
            "com.ftband.mono/com.ftband.mono.Work/10",
            resolveAppKey("com.ftband.mono/com.ftband.mono.OldWork/10", active),
        )
        assertNull(resolveAppKey("com.ftband.mono/com.ftband.mono.Default/99", active))
        // Ambiguous multi-activity package never guesses
        assertNull(resolveAppKey("com.multi/com.multi.Old/0", active))
        // Non-app keys stay null
        assertNull(resolveAppKey("folder:Work", active))
    }

    @Test
    fun rebindItemsUpdatesHomeDockAndFolderChildren() {
        val active = setOf("com.kashcal/com.kashcal.Day10/0", "com.chrome/com.chrome.Main/0")
        val resolve: (String) -> String? = { resolveAppKey(it, active) }
        val dockItem = Item(DOCK, 0, 0, pkg = "com.kashcal", cls = "com.kashcal.Day09", user = 0)
        val folder =
            Item(
                0,
                1,
                1,
                folder = true,
                label = "Cal",
                children =
                    listOf(
                        Item(0, 0, 0, pkg = "com.kashcal", cls = "com.kashcal.Day09", user = 0),
                        Item(0, 0, 0, pkg = "com.chrome", cls = "com.chrome.Main", user = 0),
                    ),
            )
        val action = Item(0, 2, 0, action = "lock")

        val (updated, changed) = rebindItems(listOf(dockItem, folder, action), resolve)
        assertTrue(changed)
        assertEquals("com.kashcal.Day10", updated[0].cls)
        assertEquals("com.kashcal.Day10", updated[1].children[0].cls)
        assertEquals("com.chrome.Main", updated[1].children[1].cls)
        assertEquals("lock", updated[2].action)

        val (_, secondChanged) = rebindItems(updated, resolve)
        assertFalse(secondChanged)
    }

    @Test
    fun rebindGroupsAndKeysDeduplicateAndPreserveFolderTokens() {
        val active = setOf("com.kashcal/com.kashcal.Day10/0", "com.chrome/com.chrome.Main/0")
        val resolve: (String) -> String? = { resolveAppKey(it, active) }
        val g =
            Group(
                name = "Tools",
                type = GroupType.FOLDER,
                apps = listOf("com.kashcal/com.kashcal.Day09/0", "com.chrome/com.chrome.Main/0"),
                order = listOf("folder:Tools", "com.kashcal/com.kashcal.Day09/0", "com.kashcal/com.kashcal.Day10/0"),
                keepInDrawer = false,
            )
        val (groups, changed) = rebindGroups(listOf(g), resolve)
        assertTrue(changed)
        assertEquals(listOf("com.kashcal/com.kashcal.Day10/0", "com.chrome/com.chrome.Main/0"), groups[0].apps)
        assertEquals(listOf("folder:Tools", "com.kashcal/com.kashcal.Day10/0"), groups[0].order)
    }

    @Test
    fun packageIndexRetainsAmbiguousPackagesAndIsolatesProfiles() {
        val keys =
            listOf(
                "com.ftband.mono/com.ftband.mono.NewYear/0",
                "com.multi/com.multi.A/0",
                "com.multi/com.multi.B/0",
                "com.ftband.mono/com.ftband.mono.Work/10",
            )
        val index = packageIndex(keys) { key -> parseAppKey(key)?.let { it.first to it.third } }
        assertTrue(("com.multi" to 0L) in index)
        assertNull(index["com.multi" to 0L])
        assertFalse(("com.multi" to 10L) in index)
        assertEquals(
            mapOf(
                ("com.multi" to 0L) to null,
                ("com.ftband.mono" to 0L) to "com.ftband.mono/com.ftband.mono.NewYear/0",
                ("com.ftband.mono" to 10L) to "com.ftband.mono/com.ftband.mono.Work/10",
            ),
            index,
        )
    }

    @Test
    fun rebindKeyMapSkipsExistingTargets() {
        val active = setOf("com.a/com.a.New/0", "com.b/com.b.New/0")
        val resolve: (String) -> String? = { resolveAppKey(it, active) }
        val keys = setOf("com.a/com.a.Old/0", "com.b/com.b.Old/0", "com.b/com.b.New/0")
        val moves = rebindKeyMap(keys, resolve)
        assertEquals(mapOf("com.a/com.a.Old/0" to "com.a/com.a.New/0"), moves)
    }
}
