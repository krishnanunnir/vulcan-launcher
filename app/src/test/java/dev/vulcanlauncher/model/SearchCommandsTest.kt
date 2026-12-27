package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchCommandsTest {
    @Test
    fun validatesUriAndActivityTargetsSafely() {
        assertEquals("obsidian://search?query=%s", validateCommandTarget(CommandKind.URI, "Obsidian://search?query=%s"))
        assertEquals("mailto:%s", validateCommandTarget(CommandKind.URI, "MAILTO:%s"))
        assertEquals("geo:0,0?q=%s", validateCommandTarget(CommandKind.URI, "geo:0,0?q=%s"))
        // Blocked dangerous schemes
        assertNull(validateCommandTarget(CommandKind.URI, "javascript:alert(1)"))
        assertNull(validateCommandTarget(CommandKind.URI, "file:///etc/passwd"))
        assertNull(validateCommandTarget(CommandKind.URI, "content://contacts/people"))
        assertNull(validateCommandTarget(CommandKind.URI, "intent://scan/#Intent;end"))
        assertNull(validateCommandTarget(CommandKind.URI, "android-app://dev.vulcanlauncher"))
        assertNull(validateCommandTarget(CommandKind.URI, "no-scheme-here"))
        assertNull(validateCommandTarget(CommandKind.URI, "https://example.com/has space"))

        // Activity targets resolve short dot notation cleanly and refuse self-package targets
        assertEquals(
            "com.android.settings/com.android.settings.Settings\$WifiSettingsActivity",
            validateCommandTarget(
                CommandKind.ACTIVITY,
                "com.android.settings/.Settings\$WifiSettingsActivity",
                "dev.vulcanlauncher",
            ),
        )
        assertEquals(
            "com.example.app" to "com.example.app.DeepActivity",
            parseActivityTarget("com.example.app/.DeepActivity", "dev.vulcanlauncher"),
        )
        assertNull(
            validateCommandTarget(CommandKind.ACTIVITY, "dev.vulcanlauncher/.SettingsActivity", "dev.vulcanlauncher"),
        )
        assertNull(parseActivityTarget("dev.vulcanlauncher/.SettingsActivity", "dev.vulcanlauncher"))
        assertNull(validateCommandTarget(CommandKind.ACTIVITY, "badpkg/Act"))
        assertNull(validateCommandTarget(CommandKind.ACTIVITY, "com.example.app/"))
        assertNull(validateCommandTarget(CommandKind.ACTIVITY, "com.example.app/a/b"))
    }

    @Test
    fun resolvesTemplateUriWithPercent20Spaces() {
        assertEquals(
            "obsidian://search?query=weekly%20review",
            resolveCommandUri("obsidian://search?query=%s", "weekly review"),
        )
        assertEquals("geo:0,0?q=coffee%20shop", resolveCommandUri("geo:0,0?q=%s", "  coffee shop  "))
        assertEquals("https://github.com/pulls", resolveCommandUri("https://github.com/pulls", "ignored"))
    }

    @Test
    fun matchesPrefixSuffixExactAndFuzzyCommands() {
        val cmds =
            listOf(
                SearchCommand(
                    "1",
                    "Obsidian Search",
                    CommandKind.URI,
                    "obsidian://search?query=%s",
                    listOf("ob", "vault"),
                ),
                SearchCommand(
                    "2",
                    "Wi-Fi Settings",
                    CommandKind.ACTIVITY,
                    "com.android.settings/.WifiActivity",
                    listOf("wf"),
                ),
            )

        val prefix = matchCustomCommands(cmds, "ob daily note")
        assertEquals(1, prefix.size)
        assertEquals("1", prefix[0].command.id)
        assertEquals("daily note", prefix[0].argument)
        assertEquals(100, prefix[0].score)

        val suffix = matchCustomCommands(cmds, "daily note ob", suffixAliases = true)
        assertEquals(1, suffix.size)
        assertEquals("daily note", suffix[0].argument)
        assertEquals(95, suffix[0].score)

        // Suffix disabled ignores trailing alias
        assertTrue(matchCustomCommands(cmds, "daily note ob", suffixAliases = false).isEmpty())

        // Exact alias without argument
        val exact = matchCustomCommands(cmds, "wf")
        assertEquals("2", exact[0].command.id)
        assertEquals("", exact[0].argument)

        // Fuzzy name match
        val fuzzy = matchCustomCommands(cmds, "obsid")
        assertEquals("1", fuzzy[0].command.id)
    }

    @Test
    fun jsonRoundTripAndCorruptRecovery() {
        val original =
            listOf(
                SearchCommand("c1", "Obsidian", CommandKind.URI, "obsidian://search?query=%s", listOf("ob")),
                SearchCommand(
                    "c2",
                    "Dev Options",
                    CommandKind.ACTIVITY,
                    "com.android.settings/com.android.settings.DevActivity",
                    listOf("dev"),
                ),
            )
        assertEquals(original, commandsFromJson(commandsToJson(original)))

        // Unsafe and malformed entries are dropped safely without throwing.
        val mixed =
            """[
                {"id":"bad1","name":"Evil","kind":"uri","target":"javascript:alert(1)"},
                {"id":"bad2","name":"","kind":"uri","target":"https://ok.dev"},
                {"id":"good","name":"Mail","kind":"uri","target":"mailto:%s","aliases":["mail", 123]}
            ]"""
        val decoded = commandsFromJson(mixed)
        assertEquals(1, decoded.size)
        assertEquals("Mail", decoded[0].name)
        assertEquals(listOf("mail"), decoded[0].aliases)
        assertTrue(commandsFromJson("{broken").isEmpty())
    }
}
