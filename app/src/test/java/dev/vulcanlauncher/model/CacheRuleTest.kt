package dev.vulcanlauncher.model

import dev.vulcanlauncher.icons.appIconTarget
import dev.vulcanlauncher.icons.customIconTarget
import dev.vulcanlauncher.icons.packIconTarget
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Every cache that outlives one draw knows what it depends on (docs/ARCHITECTURE.md, Caches). A map field (`HashMap`,
 * `LruCache`, `ConcurrentHashMap`, their kin, `mutableMapOf`) or a `getOrPut` cache in the app's code must be listed
 * here with its inputs and how it is dropped: by the model's version (or the event that moves it), with the views it
 * belongs to, or because what it is keyed by can't change. A new one fails until it says which.
 */
class CacheRuleTest {
    private val allowed =
        mapOf(
            // Model data, dropped when an input moves.
            "model/AppRepo.kt:iconCache" to
                "icons by app key; generation-keyed: package, restyle, night, custom-icon events drop entries",
            "model/AppRepo.kt:shortcutFaces" to
                "a shortcut's last live icon, by profile/pkg/id; cleared on restyle and matching package events",
            "model/AppRepo.kt:pendingPrefetch" to "queued icon loads, by app key; each carries its generation check",
            "model/AppRepo.kt:greyedFaces" to
                "a paused or suspended app's greyed copy keyed weakly by its base drawable; drops with the base icon" +
                    " and cleared on evictAllIcons/clearDiskIcons",
            "drawer/Drawer.kt:built" to
                "one tab's sorted list, inside Lists, which baseInputs() (the version) rebuilds",
            "drawer/Drawer.kt:bound" to "view-local: which app a recycled cell shows now (weak keys)",
            "drawer/Drawer.kt:folderBound" to
                "view-local: which folder and stamp a recycled folder cell shows now (weak keys); cleared on trimMemory",
            "drawer/Drawer.kt:folderFaces" to
                "a drawer folder's finished icon by folder name, with the model version, contents and folder look it" +
                    " was drawn from; cleared on invalidate, private-lock refresh or trimMemory",
            "drawer/Drawer.kt:shortcutFaces" to
                "resolved drawer shortcut icons by model version and shortcut key; cleared on invalidate, private-lock" +
                    " refresh or trimMemory",
            "drawer/DrawerSearch.kt:installedCache" to
                "whether a messenger or engine app is installed, by package; cleared once per drawer opening",
            "drawer/DrawerSearch.kt:shortcutIcons" to
                "a shortcut's rendered search icon, by profile/pkg/id/px; cleared once per drawer opening",
            "home/Badges.kt:icons" to
                "a badge's face, by notification key and post time; dropped with the notification",
            "home/HomeMenus.kt:shortcutIconStates" to
                "bounded LruCache of shortcut icon ConstantStates by pkg/id/density/timestamp; recreated when" +
                    " HomeMenus is rebuilt with MainActivity",
            // Disk icons and what draws them.
            "icons/Icons.kt:mtimes" to "APK mtimes by path; cleared by every package event (AppCache.forget)",
            "icons/Icons.kt:fileStamps" to
                "overlay/OEM theme file mtime:length stamps by path; cleared on forget, clearIcons and restyle",
            "icons/Icons.kt:labels" to "labels stamped with APK, mtime, build and locale (labelStamp)",
            "icons/Icons.kt:forgotten" to "packages whose disk entries are being deleted; removed when done",
            "icons/Icons.kt:cache" to "cachedFileMtime and cachedFileStamp's memo map passed in",
            "icons/Icons.kt:customs" to
                "custom faces by custom string, per Icons (its settings); app:/pack: faces dropped on package events",
            "icons/Icons.kt:builtIcons" to "shaped and action icons by their spec, per Icons (its settings)",
            "icons/Icons.kt:cachedBitmaps" to
                "weak-key set of bitmaps owned by an Icons LruCache so AppCache.icon never recycles a shared custom" +
                    " icon; drops with the bitmap",
            "icons/Icons.kt:badImageUris" to
                "negative cache of unreadable picked image URIs; cleared in Icons.evictCaches() on restyle/trim",
            "icons/Icons.kt:parsedPacks" to
                "parsed packs keyed by package, install version, night, density and systemIconTheme; cleared on restyle/package events",
            "icons/Icons.kt:shapeOutlines" to "immutable input: a shape's outline by its name",
            "icons/IconView.kt:profileBadges" to
                "a profile's badge by serial, densityDpi and uiModeNight; cleared in clearProfileCaches() on trim",
            "icons/IconView.kt:profileLabelTemplates" to
                "a profile's TalkBack label template by serial and locale; cleared in clearProfileCaches() on trim",
            "model/Store.kt:editors" to "view-local: one SavedEdit's open editors, committed and dropped with it",
            "icons/Icons.kt:map" to "immutable input: an IconPack's parsed appfilter",
            "icons/Icons.kt:calendars" to "immutable input: an IconPack's parsed calendar entries",
            "icons/IconView.kt:badgeOutlines" to "immutable input: a badge outline by shape and corner",
            "icons/IconView.kt:greyedFaceMarks" to
                "immutable input: which drawables are a paused or suspended app's greyed icon, by the drawable (weak" +
                    " keys)",
            "icons/IconView.kt:iconColors" to "immutable input: a drawable's colour, by the drawable (weak keys)",
            "icons/IconView.kt:colorWaiters" to
                "view-local: views waiting on an icon's colour being computed (weak keys)",
            "icons/IconView.kt:shadows" to "immutable input: a drawable's shadow, by the drawable (weak keys)",
            "icons/IconView.kt:shadowWaiters" to "view-local: views waiting on a shadow being drawn (weak keys)",
            // Home's views and their state, dropped with the views.
            "MainActivity.kt:views" to "view-local: each item's view, rebuilt by render",
            "MainActivity.kt:viewItems" to "view-local: each view's item, rebuilt by render",
            "home/WidgetFlow.kt:widgetFrames" to "view-local: widget frames by id, kept across renders; keepViews",
            "home/WidgetFlow.kt:tints" to "view-local: a kept widget view's colour; keepViews",
            "home/WidgetFlow.kt:stackShown" to "view-local: the widget a stack shows; keepViews",
            "home/WidgetFlow.kt:providerInfos" to
                "cached AppWidgetProviderInfo by widget id; dropped in keepViews, dropWidget and invalidateProviderCache",
            "home/WidgetFlow.kt:defaultPaddings" to
                "cached widget default padding by provider component; cleared on density change and invalidateProviderCache",
            "home/WidgetFlow.kt:profileProviders" to
                "cached installed widget providers by profile serial for restored slots; cleared in invalidateProviderCache",
            "home/Welcome.kt:picks" to "the welcome's picks, read from the store once and written back",
            "settings/Reorder.kt:siblingTargets" to "view-local: one drag's sibling positions",
            "SettingsUi.kt:leftAt" to "where each settings page was scrolled; positions, not model data",
            // Locals of one call, and keys that can't change.
            "importer/ImportInfoPb.kt:out" to "a local of one parse",
            "drawer/DrawerSearch.kt:phonesById" to "a local of one contacts query",
            "drawer/DrawerSearch.kt:mimeDataById" to "a local of one contacts query",
            "model/Actions.kt:localeSorts" to "immutable input: a collator by locale",
        )

    @Test
    fun everyCacheSaysWhatItDependsOn() {
        val found = caches(File("src/main/java/dev/vulcanlauncher"))
        val unlisted = found - allowed.keys
        val gone = allowed.keys - found
        assertEquals(
            "List each new cache in CacheRuleTest with its inputs and invalidation; drop entries that are gone",
            emptySet<String>() to emptySet<String>(),
            unlisted to gone,
        )
    }

    @Test
    fun anAppShowingAnothersIconChangesWithIt() {
        assertEquals("com.b", appIconTarget("app:com.b/com.b.Main"))
        assertNull(appIconTarget("pack:com.pack:icon"))
        assertNull(appIconTarget(""))
        assertEquals("com.pack", packIconTarget("pack:com.pack:icon"))
        assertNull(packIconTarget("app:com.b/com.b.Main"))
        assertNull(packIconTarget("pack::icon"))
        assertEquals("com.b", customIconTarget("app:com.b/com.b.Main"))
        assertEquals("com.pack", customIconTarget("pack:com.pack:icon"))
        assertNull(customIconTarget("uri:content://foo"))
        val customs =
            JSONObject()
                .put("com.a/com.a.Main", JSONObject().put("icon", "app:com.b/com.b.Main"))
                .put("com.c/com.c.Main", JSONObject().put("night", "app:com.b/com.b.Night"))
                .put("com.d/com.d.Main", JSONObject().put("icon", "pack:com.b:x").put("label", "D"))
                .put("com.e/com.e.Main", JSONObject().put("night", "pack:com.p:y"))
        assertEquals(setOf("com.a", "com.c", "com.d"), drawnFrom(customs, setOf("com.b")))
        assertEquals(setOf("com.e"), drawnFrom(customs, setOf("com.p")))
        assertEquals(emptySet<String>(), drawnFrom(customs, setOf("com.z")))
    }

    @Test
    fun cacheKindMatchesSparseArrayVariants() {
        val kind = cacheKind
        assertEquals(true, kind.containsMatchIn("LongSparseArray<String>()"))
        assertEquals(true, kind.containsMatchIn("SparseIntArray()"))
        assertEquals(true, kind.containsMatchIn("SparseBooleanArray()"))
        assertEquals(true, kind.containsMatchIn("SparseLongArray()"))
        assertEquals(true, kind.containsMatchIn("ArrayMap<String, Int>()"))
    }

    private val cacheKind = Regex("""\b(\w*HashMap|LruCache|mutableMapOf|\w*Sparse\w*Array|ArrayMap|TreeMap)\b""")

    /**
     * `File.kt:name` of each map field (a class's or the file's, not a function's local) and each `getOrPut` receiver.
     * A line scan: strings and comments are blanked, and braces tell a class body from a function's.
     */
    private fun caches(root: File): Set<String> {
        val decl =
            Regex("""^\s*(?:(?:private|internal|protected|public|override|lateinit|@Volatile)\s+)*va[lr]\s+(\w+)""")
        val kind = cacheKind
        val header = Regex("""(?<![:.\w])(class|interface)\s+\w|\bobject\b""")
        val out = HashSet<String>()
        root
            .walk()
            .filter { it.extension == "kt" }
            .forEach { f ->
                val rel = f.relativeTo(root).invariantSeparatorsPath
                val scopes = ArrayList<Boolean>() // true: a class body
                var pendingClass = false
                var parens = 0
                val lines = f.readLines()
                for ((i, raw) in lines.withIndex()) {
                    if (raw.trimStart().let { it.startsWith("*") || it.startsWith("/*") }) continue // KDoc
                    val line = raw.replace(Regex(""""(?:\\.|[^"\\])*""""), "\"\"").substringBefore("//")
                    val field = decl.find(line)?.groupValues?.get(1)?.takeIf { scopes.lastOrNull() != false }
                    if (field != null) {
                        // The declaration and, when it goes on, the next line (`=` / `by` at the end of this one).
                        val next =
                            lines.getOrNull(i + 1)?.takeIf {
                                line.trimEnd().endsWith("=") || line.trimEnd().endsWith("by")
                            }
                        if (kind.containsMatchIn(line + " " + next.orEmpty())) out += "$rel:$field"
                    }
                    Regex("""(\w+)\??\.getOrPut\b""").findAll(line).forEach { out += "$rel:${it.groupValues[1]}" }
                    if (header.containsMatchIn(line)) pendingClass = true
                    for (c in line) when (c) {
                        '(' -> parens++
                        ')' -> parens--
                        '{' -> scopes += pendingClass.also { pendingClass = false }
                        '}' -> scopes.removeLastOrNull()
                    }
                    if (parens <= 0) {
                        parens = 0
                        pendingClass = false
                    }
                }
            }
        return out
    }
}
