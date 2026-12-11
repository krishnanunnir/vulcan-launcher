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
            d.writeByte('V'.code)
            d.writeByte(1)
            val s = strings.sortedBy { it.first }
            d.writeShort(s.size)
            if (s.isNotEmpty()) {
                var prev = s[0].first
                d.writeInt(prev)
                val utf8s = s.map { (id, txt) ->
                    d.writeShort(id - prev)
                    prev = id
                    txt.toByteArray(Charsets.UTF_8)
                }
                for (b in utf8s) d.writeShort(b.size)
                for (b in utf8s) d.write(b)
            }
            val p = plurals.sortedBy { it.first }
            d.writeShort(p.size)
            if (p.isNotEmpty()) {
                var prev = p[0].first
                d.writeInt(prev)
                for ((id, _) in p) {
                    d.writeShort(id - prev)
                    prev = id
                }
                val allBytes = p.map { (_, items) ->
                    val sorted = items.sortedBy { it.first }
                    d.writeByte(sorted.size)
                    sorted.map { (code, txt) -> code to txt.toByteArray(Charsets.UTF_8) }
                }
                for (items in allBytes) {
                    for ((code, b) in items) {
                        d.writeByte(code.toInt())
                        d.writeShort(b.size)
                    }
                }
                for (items in allBytes) for ((_, b) in items) d.write(b)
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
