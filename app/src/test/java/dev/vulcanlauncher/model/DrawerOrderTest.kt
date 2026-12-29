package dev.vulcanlauncher.model

import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The drawer's order has one owner (DrawerOrder.kt). These pin what it does under every sort and folder place, the
 * properties any order must keep, and that no second copy of the rule exists in the sources (#144).
 */
class DrawerOrderTest {
    private data class E(val name: String, val folder: Boolean = false, val id: Int = 0)

    private val en = Locale.ENGLISH

    private fun app(name: String, installed: Long, launches: Int, rank: Int = Int.MAX_VALUE) =
        E(name) to SortKey(name, installed, launches, rank)

    private fun folder(name: String, members: List<SortKey>, rank: Int = Int.MAX_VALUE) =
        E(name, true) to folderSortKey(name, members, rank)

    // Folders listed Office, Games: the Folders page's order, not A–Z, so FIRST visibly keeps it.
    private fun fixture(manual: Boolean = false): Pair<List<Pair<E, SortKey>>, List<Pair<E, SortKey>>> {
        val rank = { r: Int -> if (manual) r else Int.MAX_VALUE }
        val apps =
            listOf(app("Camera", 3, 5), app("Maps", 1, 20, rank(2)), app("Notes", 5, 0), app("Zoom", 2, 1, rank(0)))
        val folders =
            listOf(
                folder("Office", listOf(SortKey("Docs", 0, 30))),
                folder("Games", listOf(SortKey("Chess", 4, 2), SortKey("Go", 6, 3)), rank(1)),
            )
        return apps to folders
    }

    private fun order(sort: DrawerSort, place: FolderPlace) =
        fixture(sort == DrawerSort.MANUAL).let { (apps, folders) ->
            drawerList(apps, folders, DrawerOrdering(sort, place), en).map { it.name }
        }

    @Test
    fun issue144_sortedWithAppsInterleavesFolders() {
        assertEquals(
            listOf("Camera", "Games", "Maps", "Notes", "Office", "Zoom"),
            order(DrawerSort.AZ, FolderPlace.WITH_APPS),
        )
    }

    /** Every sort × place, written out: a change to any of them is a decision, not an accident. */
    @Test
    fun everySortAndPlace() {
        val expected =
            mapOf(
                DrawerSort.AZ to listOf("Camera", "Games", "Maps", "Notes", "Office", "Zoom"),
                DrawerSort.ZA to listOf("Zoom", "Office", "Notes", "Maps", "Games", "Camera"),
                // A folder is as new as its newest app (Games: 6) and as used as its apps together (Office: 30).
                DrawerSort.INSTALLED to listOf("Games", "Notes", "Camera", "Zoom", "Maps", "Office"),
                DrawerSort.USED to listOf("Office", "Maps", "Camera", "Games", "Zoom", "Notes"),
                // Arranged: Zoom, then the Games folder, then Maps; the rest after them, A–Z.
                DrawerSort.MANUAL to listOf("Zoom", "Games", "Maps", "Camera", "Notes", "Office"),
            )
        DrawerSort.entries.forEach { sort ->
            assertEquals("$sort with apps", expected.getValue(sort), order(sort, FolderPlace.WITH_APPS))
            val expectedFolders =
                if (sort == DrawerSort.MANUAL) listOf("Office", "Games")
                else expected.getValue(sort).filter { it == "Office" || it == "Games" }
            val apps = expected.getValue(sort).filter { it != "Office" && it != "Games" }
            assertEquals("$sort first", expectedFolders + apps, order(sort, FolderPlace.FIRST))
        }
    }

    @Test
    fun zaKeepsTheLocalesOwnScriptFirst() {
        val ru = Locale("ru")
        val names = listOf("Банк", "Яблоко", "Alpha", "Zulu")
        val keys = names.map { SortKey(it, 0, 0) }
        assertEquals(
            listOf("Банк", "Яблоко", "Alpha", "Zulu"),
            keys.sortedWith(drawerComparator(DrawerSort.AZ, ru)).map { it.label },
        )
        assertEquals(
            listOf("Яблоко", "Банк", "Zulu", "Alpha"),
            keys.sortedWith(drawerComparator(DrawerSort.ZA, ru)).map { it.label },
        )
        assertEquals(
            listOf("Яблоко", "Банк", "Zulu", "Alpha"),
            drawerList(
                    names.map { E(it) to SortKey(it, 0, 0) },
                    emptyList(),
                    DrawerOrdering(DrawerSort.ZA, FolderPlace.WITH_APPS),
                    ru,
                )
                .map { it.name },
        )
    }

    @Test
    fun sortGroupAppsSortsResolvedAlphabeticallyAndKeepsUnresolvedAtEnd() {
        val g = Group("Tools", GroupType.FOLDER, listOf("z/c/0", "gone/x/0", "a/c/0", "m/c/0"))
        val labels = mapOf("z/c/0" to "Zoom", "a/c/0" to "Alpha", "m/c/0" to "Maps")
        val sorted = sortGroupApps(g, labels::get, en)
        assertEquals(listOf("a/c/0", "m/c/0", "z/c/0", "gone/x/0"), sorted.apps)
        // Sorting an already-sorted group returns the same instance.
        assertEquals(sorted, sortGroupApps(sorted, labels::get, en))
    }

    @Test
    fun aFolderComesBeforeAnAppOfTheSameName() {
        val list =
            drawerList(
                listOf(app("Music", 0, 0)),
                listOf(folder("Music", emptyList())),
                DrawerOrdering(DrawerSort.AZ, FolderPlace.WITH_APPS),
                en,
            )
        assertEquals(listOf(E("Music", true), E("Music")), list)
    }

    @Test
    fun folderFactsComeFromItsApps() {
        val k = folderSortKey("F", listOf(SortKey("a", 4, 2), SortKey("b", 9, 3)), 7)
        assertEquals(listOf(9L, 5, 7), listOf(k.installed, k.launches.toLong(), k.rank.toLong()))
        val empty = folderSortKey("E", emptyList())
        assertEquals(
            listOf(0L, 0L, Int.MAX_VALUE.toLong()),
            listOf(empty.installed, empty.launches.toLong(), empty.rank.toLong()),
        )
    }

    // ---- Properties, over random drawers in every sort, place and a few languages ----

    private val names =
        listOf(
            "Äpfel",
            "apple",
            "Apple",
            "Ёлка",
            "Елка",
            "Zebra",
            "ögon",
            "Öffi",
            "Čaj",
            "cab",
            "chata",
            "hra",
            "123",
            "Ψ",
        )
    private val locales = listOf(Locale.ENGLISH, Locale.GERMAN, Locale("ru"), Locale("sv"), Locale("cs"), Locale("tr"))

    private fun randomDrawer(r: Random): Pair<List<Pair<E, SortKey>>, List<Pair<E, SortKey>>> {
        fun key(n: String) =
            SortKey(n, r.nextLong(0, 3), r.nextInt(0, 3), if (r.nextBoolean()) r.nextInt(0, 4) else Int.MAX_VALUE)
        // Each entry its own id: two apps can share a name.
        val apps = List(r.nextInt(0, 12)) { i -> names.random(r).let { n -> E(n, false, i) to key(n) } }
        val folders = List(r.nextInt(0, 4)) { i -> names.random(r).let { n -> E(n, true, i) to key(n) } }
        return apps to folders
    }

    @Test
    fun everyOrderKeepsItsProperties() {
        val r = Random(144)
        repeat(300) {
            val (apps, folders) = randomDrawer(r)
            val keyOf = (apps + folders).associate { it.first to it.second }
            for (locale in locales) for (sort in DrawerSort.entries) for (place in FolderPlace.entries) {
                val o = DrawerOrdering(sort, place)
                val cmp = drawerComparator(sort, locale)
                val out = drawerList(apps, folders, o, locale)
                val case = "$locale $sort $place $out"
                // Nothing lost, nothing added.
                assertEquals(
                    case,
                    (apps + folders).map { it.first }.sortedBy { it.toString() },
                    out.sortedBy { it.toString() },
                )
                val sorted =
                    when (place) {
                        FolderPlace.FIRST -> {
                            val firstFolders = out.take(folders.size)
                            if (sort == DrawerSort.MANUAL) {
                                assertEquals(case, folders.map { it.first }, firstFolders)
                            } else {
                                assertEquals(
                                    case,
                                    folders.map { it.first }.sortedBy { it.toString() },
                                    firstFolders.sortedBy { it.toString() },
                                )
                                firstFolders.zipWithNext().forEach { (x, y) ->
                                    assertTrue(case, cmp.compare(keyOf.getValue(x), keyOf.getValue(y)) <= 0)
                                }
                            }
                            out.drop(folders.size)
                        }
                        FolderPlace.WITH_APPS -> out
                    }
                sorted.zipWithNext().forEach { (x, y) ->
                    val c = cmp.compare(keyOf.getValue(x), keyOf.getValue(y))
                    assertTrue(case, c <= 0)
                    // On a tie a folder comes first.
                    if (c == 0 && place == FolderPlace.WITH_APPS) assertTrue(case, x.folder || !y.folder)
                }
                // Sorting what's sorted changes nothing.
                val again =
                    drawerList(
                        out.filterNot { it.folder }.map { it to keyOf.getValue(it) },
                        out.filter { it.folder }.map { it to keyOf.getValue(it) },
                        o,
                        locale,
                    )
                assertEquals(case, out, again)
                // The index: only name orders, each letter once, in list order, every entry under its own section.
                val sections = drawerSections(out, { it.name }, { it.folder }, o, locale)
                if (!sort.byName) assertEquals(case, emptyList<Section>(), sections)
                else if (out.isNotEmpty()) {
                    assertEquals(case, 0, sections.first().start)
                    assertEquals(case, sections.map { it.letter }.distinct(), sections.map { it.letter })
                    assertEquals(case, sections.map { it.start }.sorted().distinct(), sections.map { it.start })
                    out.indices.forEach { p ->
                        val s = sections[sectionAt(sections, p)]
                        assertTrue(case, s.start <= p)
                    }
                    if (place == FolderPlace.FIRST && folders.isNotEmpty())
                        assertEquals(case, FOLDERS_SECTION, sections.first().letter)
                }
            }
        }
    }

    @Test
    fun comparatorIsATotalOrder() {
        val r = Random(7)
        val keys = List(40) { SortKey(names.random(r), r.nextLong(0, 3), r.nextInt(0, 3), r.nextInt(0, 3)) }
        for (locale in locales) for (sort in DrawerSort.entries) {
            val c = drawerComparator(sort, locale)
            for (a in keys) for (b in keys) {
                assertEquals("$locale $sort", Integer.signum(c.compare(a, b)), -Integer.signum(c.compare(b, a)))
                for (d in keys.take(12)) if (c.compare(a, b) <= 0 && c.compare(b, d) <= 0)
                    assertTrue(c.compare(a, d) <= 0)
            }
        }
    }

    @Test
    fun indexLettersFollowTheLanguage() {
        assertEquals("A", indexLetter("Äpfel", Locale.GERMAN))
        assertEquals("Ö", indexLetter("Öffi", Locale("sv"))) // a letter of its own, after Z
        assertEquals("O", indexLetter("Öffi", Locale.GERMAN))
        assertEquals("Е", indexLetter("Ёлка", Locale("ru")))
        assertEquals("#", indexLetter("1Password", Locale.ENGLISH))
        assertEquals("İ", indexLetter("iyi", Locale("tr"))) // dotted and dotless i are two letters in Turkish
        assertEquals("I", indexLetter("ılık", Locale("tr")))
        assertEquals("I", indexLetter("instagram", Locale.ENGLISH))
        val sv = listOf("Zebra", "Öffi", "Oslo").sortedWith(labelOrder(Locale("sv")))
        val o = DrawerOrdering(DrawerSort.AZ, FolderPlace.WITH_APPS)
        assertEquals(listOf("O", "Z", "Ö"), drawerSections(sv, { it }, { false }, o, Locale("sv")).map { it.letter })
    }

    // ---- Manual order and folder places ----

    @Test
    fun tabGroupRanksAreItsOwnList() {
        val groups = listOf(Group("T", GroupType.TAB, listOf("c", "a", "x", "b", "a")))
        val ranks = drawerRanks(groups, "T", listOf("b", "folder:F"))
        assertEquals(mapOf("c" to 0, "a" to 1, "x" to 2, "b" to 3), ranks)
        // The other tabs share data.drawerOrder, folders' places included.
        assertEquals(mapOf("b" to 0, "folder:F" to 1), drawerRanks(groups, "", listOf("b", "folder:F")))
    }

    @Test
    fun anArrangedTabGroupRanksByItsOrderFoldersIncluded() {
        val tab = Group("T", GroupType.TAB, listOf("a", "b"), order = listOf("b", "folder:F", "a"))
        assertEquals(mapOf("b" to 0, "folder:F" to 1, "a" to 2), drawerRanks(listOf(tab), "T", emptyList()))
        // In the drawer: the folder between the two apps, as arranged.
        val list =
            drawerList(
                listOf("a" to SortKey("a", 0, 0, 2), "b" to SortKey("b", 0, 0, 0)),
                listOf("F" to folderSortKey("F", emptyList(), 1)),
                DrawerOrdering(DrawerSort.MANUAL, FolderPlace.WITH_APPS),
            )
        assertEquals(listOf("b", "F", "a"), list)
    }

    @Test
    fun aTabGroupsOrderFollowsRenameAndDelete() {
        val groups =
            listOf(
                Group("T", GroupType.TAB, listOf("a"), order = listOf("folder:Old", "a", "folder:Gone")),
                Group("New", GroupType.FOLDER, listOf("b")),
            )
        assertEquals(listOf("folder:New", "a"), tabsInOrder(groups, "Old" to "New")[0].order)
        // Never arranged: stays empty, so the tab keeps ranking by its apps list.
        assertEquals(emptyList<String>(), tabsInOrder(listOf(Group("U", GroupType.TAB, listOf("a"))))[0].order)
    }

    @Test
    fun aTabGroupsOrderSurvivesTheBackupAndIsLeftOutWhenEmpty() {
        val arranged = Group("T", GroupType.TAB, listOf("a"), order = listOf("folder:F", "a"))
        assertEquals(listOf(arranged), groupsFromJson(groupsToJson(listOf(arranged))))
        assertTrue("order" !in groupsToJson(listOf(Group("U", GroupType.TAB, listOf("a")))))
    }

    @Test
    fun folderPlacesFollowRenameAndDelete() {
        val groups = listOf(Group("Fun", GroupType.FOLDER, listOf("a")), Group("Work", GroupType.FOLDER, listOf("b")))
        val order = listOf("x", "folder:Games", "y", "folder:Work", "folder:Gone")
        assertEquals(
            listOf("x", "folder:Fun", "y", "folder:Work"),
            foldersInOrder(order, groups, renamed = "Games" to "Fun"),
        )
        // A folder made a tab loses its place; app keys never change.
        assertEquals(listOf("x", "y"), foldersInOrder(order, listOf(Group("Work", GroupType.TAB, listOf("b")))))
        assertTrue(isFolderKey(folderOrderKey("a")))
        assertTrue(!isFolderKey("com.app/.Main/0"))
    }

    @Test
    fun previewIsASliceOfTheList() {
        val list = (0 until 20).map { it to (it == 9) }
        // From the row before the first folder's row: rows of 4, folder at 9 (row 2), so rows 1 and 2.
        assertEquals((4 until 12).toList(), previewSlice(list, { it.second }, 4, 2).map { it.first })
        assertEquals(
            (0 until 8).toList(),
            previewSlice(list.map { it.first to false }, { it.second }, 4, 2).map { it.first },
        )
    }

    // ---- Contracts that keep the rule in one place ----

    @Test
    fun sortsAndTheirNamesMatchTheEnum() {
        assertEquals(DrawerSort.entries.map { it.key }, SORTS)
        assertEquals(SORTS.size, SORT_NAMES.size)
        assertEquals(SORTS, LOOKS.first { it.key == "drawerSort" }.values)
        DrawerSort.entries.forEach { assertEquals(it, DrawerSort.of(it.key)) }
        assertEquals(DrawerSort.AZ, DrawerSort.of("nonsense"))
    }

    /**
     * The drawer's order settings are read in DrawerOrder.kt only, and nothing outside it sorts drawer entries or glues
     * folders to apps: a second copy of the rule is how #144 happened.
     */
    @Test
    fun noSecondCopyOfTheOrder() {
        val owner = setOf("DrawerOrder.kt", "Looks.kt")
        val rules =
            listOf(
                // Reads and writes by key (a view's tag naming the setting, for settings search, is neither).
                Regex("""(?:\b(?:str|on)\(\s*|\[\s*|==\s*)"(?:drawerSort|foldersFirst)""""),
                Regex("""\bdrawerComparator\("""),
                Regex("""\bfolders\s*\+\s*(list|apps)\b|\b(list|apps)\s*\+\s*folders\b"""),
            )
        val found =
            java.io
                .File("src/main/java")
                .walk()
                .filter { it.extension == "kt" && it.name !in owner }
                .flatMap { f ->
                    val text = f.readText()
                    rules.flatMap { r -> r.findAll(text).map { "${f.name}: ${it.value}" } }
                }
                .toList()
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun drawerFoldersNestedInTabsRoundTripAndSurviveTabChanges() {
        val games = Group("Games", GroupType.TAB, listOf("a", "b", "c"))
        val arcade = Group("Arcade", GroupType.FOLDER, listOf("b"), keepInDrawer = false, tab = "Games")
        val tools = Group("Tools", GroupType.FOLDER, listOf("d"), keepInDrawer = false, tab = null)
        val initial = listOf(games, arcade, tools)

        // JSON round-trip preserves folder tab assignment and omits it when unassigned.
        val decoded = groupsFromJson(groupsToJson(initial))
        assertEquals(initial, decoded)

        // Arcade sits inside Games; Tools sits on homeTab ("").
        val visible = setOf("Games")
        assertEquals(listOf(tools), tabFolders(initial, "", "", visible))
        assertEquals(listOf(arcade), tabFolders(initial, "Games", "", visible))

        // Inside Games, Arcade's app "b" is hidden from the loose list when keepInDrawer is false.
        assertEquals(
            listOf("a", "c"),
            tabApps(listOf("a", "b", "c", "d"), initial, "Games", emptySet(), false, emptySet(), false),
        )

        // Keeping tab apps in All Apps must not override a folder's own visibility rule (#189, #208).
        val all = listOf("a", "b", "c", "d")
        assertEquals(listOf("a", "c"), tabApps(all, initial, "", emptySet(), true, emptySet(), false))
        val shared = initial + tools.copy(name = "Shared", apps = listOf("b"), keepInDrawer = true)
        assertEquals(listOf("a", "b", "c"), tabApps(all, shared, "", emptySet(), true, emptySet(), false))

        // Hiding Games temporarily falls Arcade back to homeTab without losing its tab preference.
        val hiddenGames = listOf(games.copy(hidden = true), arcade, tools)
        assertEquals(listOf(arcade, tools), tabFolders(hiddenGames, "", "", emptySet()))

        // Renaming Games moves Arcade with it; deleting Games clears Arcade back to null (homeTab).
        val renamed = normalizeFolderTabs(listOf(games.copy(name = "Play"), arcade, tools), "Games" to "Play")
        assertEquals("Play", renamed.first { it.name == "Arcade" }.tab)
        val deleted = normalizeFolderTabs(listOf(arcade, tools))
        assertEquals(null, deleted.first { it.name == "Arcade" }.tab)
    }
}
