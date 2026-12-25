package dev.vulcanlauncher.model

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Saved state has one write path (docs/ARCHITECTURE.md, Data flow): the guard. Scans the app's sources, so a new writer
 * outside [editSaved], or a swallowed failure on the restore and import paths, fails here.
 */
class WritePathTest {
    private val root = File("src/main/java/dev/vulcanlauncher")

    private fun sources() =
        root.walk().filter { it.extension == "kt" }.map { it.relativeTo(root).path to it.readLines() }

    /** The one file that may open a SharedPreferences editor: the edit path itself ([SavedEdit], [editSaved]). */
    private val editPath = setOf("model/Store.kt")

    private val raw =
        Regex(
            """(?<!\bstore)\.edit\s*\(\s*(?:commit\s*=\s*)?(?:true|false)?\s*\)|\.edit\s*\(\s*commit\s*=|(?<!\bstore)(?:\w+|\))::edit\b|\bstore\.save\(""",
        )

    @Test
    fun savedStateIsWrittenOnlyThroughTheEditPath() {
        val found =
            sources()
                .filter { (path, _) -> path !in editPath }
                .flatMap { (path, lines) ->
                    lines
                        .withIndex()
                        .filter { (_, l) ->
                            val trimmed = l.trimStart()
                            !trimmed.startsWith("*") &&
                                !trimmed.startsWith("/*") &&
                                raw.containsMatchIn(l.substringBefore("//"))
                        }
                        .map { (n, l) -> "$path:${n + 1}: ${l.trim()}" }
                }
                .toList()
        assertEquals(
            "Write saved state with store.edit { } or editSaved { }, not a raw editor",
            emptyList<String>(),
            found,
        )
    }

    @Test
    fun rawEditorPatternMatchesAliasesWithoutFalsePositives() {
        assertEquals(true, raw.containsMatchIn("""prefs.edit().putString("k", "v").apply()"""))
        assertEquals(true, raw.containsMatchIn("""prefs.edit(commit = true) { putString("k", "v") }"""))
        assertEquals(true, raw.containsMatchIn("""prefs.edit(true) { putString("k", "v") }"""))
        assertEquals(true, raw.containsMatchIn("""val fn = prefs::edit"""))
        assertEquals(true, raw.containsMatchIn("""store.save(items)"""))
        assertEquals(false, raw.containsMatchIn("""store.edit { data.putString("k", "v") }"""))
        assertEquals(false, raw.containsMatchIn("""store.edit(sync = true) { data.putString("k", "v") }"""))
        assertEquals(false, raw.containsMatchIn("""store.edit(true) { data.putString("k", "v") }"""))
        assertEquals(false, raw.containsMatchIn("""fun edit() {}"""))
    }

    @Test
    fun restoreAndImportFallbacksAreMarked() {
        val found =
            sources()
                .filter { (path, _) -> path == "model/Store.kt" || path.startsWith("importer/") }
                .flatMap { (path, lines) -> unmarkedFallbacks(lines).map { "$path:${it + 1}: ${lines[it].trim()}" } }
                .toList()
        assertEquals("Say why a swallowed failure is safe in a // fallback: comment", emptyList<String>(), found)
    }

    @Test
    fun theScannerFindsOnlyUnmarkedFallbacks() {
        val lines =
            """
            val a = runCatching { f("{") }.getOrNull()
            val d = runCatching {
                    f()
                }
                .getOrElse { 0 }
            val c = runCatching { f() }.getOrThrow()
            val e = runCatching { f() }.unlessCorrupt { 0 }
            // fallback: none is fine
            val b = runCatching { f() }.getOrDefault(0)
            """
                .trimIndent()
                .lines()
        assertEquals(listOf(0, 1), unmarkedFallbacks(lines))
    }
}

/**
 * Lines of [lines] where a `runCatching` result is turned into a value on failure (getOrNull, getOrDefault, getOrElse)
 * without a `// fallback:` comment on that line or the three before it.
 */
fun unmarkedFallbacks(lines: List<String>): List<Int> {
    val text = lines.joinToString("\n")
    val starts = lines.runningFold(0) { at, l -> at + l.length + 1 }
    return Regex("""\brunCatching\b""")
        .findAll(text)
        .mapNotNull { m ->
            val line = starts.indexOfLast { it <= m.range.first }
            var i = m.range.last + 1
            while (i < text.length && text[i].isWhitespace()) i++
            // Past the block (or the argument) runCatching takes, skipping string literals.
            val open = text.getOrNull(i) ?: return@mapNotNull null
            val close = if (open == '{') '}' else if (open == '(') ')' else return@mapNotNull null
            var depth = 0
            var inString = false
            while (i < text.length) {
                val ch = text[i]
                if (inString) {
                    if (ch == '\\') i++ else if (ch == '"') inString = false
                } else if (ch == '"') inString = true
                else if (ch == open) depth++ else if (ch == close && --depth == 0) break
                i++
            }
            val after = text.substring(i + 1).trimStart()
            val swallowed = Regex("""^\.(getOrNull|getOrDefault|getOrElse)\b""").containsMatchIn(after)
            val marked = (maxOf(0, line - 3)..line).any { "// fallback:" in lines[it] }
            line.takeIf { swallowed && !marked }
        }
        .distinct()
        .toList()
}
