package dev.vulcanlauncher

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class L10nTest {
    private fun encodePack(
        strings: List<Pair<Int, String>>,
        plurals: List<Pair<Int, List<Pair<Byte, String>>>> = emptyList(),
    ): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            fun writeIds(ids: List<Int>) {
                d.writeShort(ids.size)
                if (ids.isEmpty()) return
                val base = ids.first()
                val span = ids.last() - base + 1
                d.writeInt(base)
                d.writeInt(span)
                val bitmap = ByteArray((span + 7) ushr 3)
                for (id in ids) {
                    val k = id - base
                    bitmap[k ushr 3] = (bitmap[k ushr 3].toInt() or (1 shl (k and 7))).toByte()
                }
                d.write(bitmap)
            }
            d.writeByte('V'.code)
            d.writeByte(2)
            val s = strings.sortedBy { it.first }
            writeIds(s.map { it.first })
            for ((_, txt) in s) {
                d.write(txt.toByteArray(Charsets.UTF_8))
                d.writeByte(0)
            }
            val p = plurals.sortedBy { it.first }
            writeIds(p.map { it.first })
            for ((_, items) in p) {
                val sorted = items.sortedBy { it.first }
                var mask = 0
                for ((code, _) in sorted) mask = mask or (1 shl code.toInt())
                d.writeByte(mask)
                for ((_, txt) in sorted) {
                    d.write(txt.toByteArray(Charsets.UTF_8))
                    d.writeByte(0)
                }
            }
        }
        return out.toByteArray()
    }

    @Test
    fun packRoundTripsStringsPluralsAndParentFallback() {
        val baseBytes =
            encodePack(
                strings = listOf(0x7f070001 to "Einstellungen", 0x7f070005 to "Zurück\nZeile 2"),
                plurals =
                    listOf(
                        0x7f050000 to
                            listOf(
                                L10n.quantityCode("one") to "%1\$d App",
                                L10n.quantityCode("other") to "%1\$d Apps",
                            ),
                    ),
            )
        val childBytes = encodePack(strings = listOf(0x7f070001 to "Österreich"))
        val simpleSelector: (Int) -> Byte = { q -> if (q == 1) 1 else 5 }
        val parent = L10nPack.read(ByteArrayInputStream(baseBytes), Locale.GERMAN, pluralSelector = simpleSelector)
        val child =
            L10nPack.read(
                ByteArrayInputStream(childBytes),
                Locale("de", "AT"),
                parent = parent,
                pluralSelector = simpleSelector,
            )

        assertEquals("Österreich", child.string(0x7f070001))
        assertEquals("Zurück\nZeile 2", child.string(0x7f070005))
        assertNull(child.string(0x7f070099))
        assertEquals("%1\$d App", child.plural(0x7f050000, 1))
        assertEquals("%1\$d Apps", child.plural(0x7f050000, 3))
        assertNull(child.plural(0x7f050099, 1))

        // Collapsed plural (only `other` stored): requested `one` falls back cleanly to `other`.
        val collapsedBytes =
            encodePack(
                strings = emptyList(),
                plurals = listOf(0x7f200000 to listOf(L10n.quantityCode("other") to "%1\$d items")),
            )
        val collapsed =
            L10nPack.read(ByteArrayInputStream(collapsedBytes), Locale.ENGLISH, pluralSelector = simpleSelector)
        assertEquals("%1\$d items", collapsed.plural(0x7f200000, 1))
        assertEquals("%1\$d items", collapsed.plural(0x7f200000, 5))
    }

    @Test
    fun localeResolutionHonorsPriorityRegionalChainAndEnglishFallback() {
        val available = setOf("de", "fr", "pt", "pt-br", "ru", "he")

        // English anywhere before a match stops lookup so English wins over secondary languages.
        assertNull(L10n.resolveLocaleTags(listOf(Locale.US, Locale.GERMAN), available))
        assertNull(L10n.resolveLocaleTags(listOf(Locale("en", "XA"), Locale.GERMAN), available))
        assertNull(L10n.resolveLocaleTags(listOf(Locale.JAPANESE, Locale.UK, Locale.GERMAN), available))

        // Unsupported first language falls through to supported second language.
        val jaDe = L10n.resolveLocaleTags(listOf(Locale.JAPANESE, Locale("de", "CH")), available)
        assertEquals(listOf("de"), jaDe?.tags)

        // Regional pack chains into base language pack.
        val ptBr = L10n.resolveLocaleTags(listOf(Locale("pt", "BR")), available)
        assertEquals(listOf("pt-br", "pt"), ptBr?.tags)

        // Legacy Java ISO-639 language code normalizes to modern BCP-47 tag.
        val hebrew = L10n.resolveLocaleTags(listOf(Locale("iw", "IL")), available)
        assertEquals(listOf("he"), hebrew?.tags)

        // Script + country and legacy Indonesian/Yiddish codes resolve properly.
        val withExtras = available + setOf("en-gb", "zh-hans-cn", "zh-hans", "id", "yi")
        assertEquals(listOf("en-gb"), L10n.resolveLocaleTags(listOf(Locale.UK, Locale.GERMAN), withExtras)?.tags)
        assertNull(L10n.resolveLocaleTags(listOf(Locale.US, Locale.GERMAN), withExtras))
        assertEquals(
            listOf("zh-hans-cn", "zh-hans"),
            L10n.resolveLocaleTags(listOf(Locale.forLanguageTag("zh-Hans-CN")), withExtras)?.tags,
        )
        assertEquals(listOf("id"), L10n.resolveLocaleTags(listOf(Locale("in", "ID")), withExtras)?.tags)
        assertEquals(listOf("yi"), L10n.resolveLocaleTags(listOf(Locale("ji")), withExtras)?.tags)

        // Release builds bundle "en" in available: English and unsupported locales resolve to en.l10n.
        val releaseAvailable = available + setOf("en", "en-gb")
        assertEquals(listOf("en"), L10n.resolveLocaleTags(listOf(Locale.US, Locale.GERMAN), releaseAvailable)?.tags)
        assertEquals(listOf("en-gb", "en"), L10n.resolveLocaleTags(listOf(Locale.UK), releaseAvailable)?.tags)
        assertEquals(listOf("en"), L10n.resolveLocaleTags(listOf(Locale.KOREAN), releaseAvailable)?.tags)
        assertEquals(listOf("de"), L10n.resolveLocaleTags(listOf(Locale.GERMAN), releaseAvailable)?.tags)
    }

    @Test
    fun languageListNormalizationAndMatching() {
        assertEquals("zh-CN", L10n.normalizeBcp47("zh-cn"))
        assertEquals("pt-BR", L10n.normalizeBcp47("pt_br"))
        assertEquals("sr-Latn", L10n.normalizeBcp47("sr-latn"))
        assertEquals("he", L10n.normalizeBcp47("iw"))

        val langs = L10n.availableLanguages(setOf("zh-cn", "de", "fr", "pt"))
        assertEquals(listOf("en", "de", "fr", "pt", "zh-CN"), langs)

        assertEquals(0, L10n.matchLanguageIndex("en-GB", langs))
        assertEquals(1, L10n.matchLanguageIndex("de-AT", langs))
        assertEquals(4, L10n.matchLanguageIndex("zh-CN", langs))
        assertEquals(-1, L10n.matchLanguageIndex(null, langs))
        assertEquals("English", L10n.nativeLanguageName("en"))
        assertEquals("Deutsch", L10n.nativeLanguageName("de"))
    }
}
