package dev.vulcanlauncher

import android.app.LocaleManager
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.content.res.TypedArray
import android.content.res.XmlResourceParser
import android.graphics.Movie
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.icu.text.PluralRules
import android.os.Build
import android.os.LocaleList
import android.util.AttributeSet
import android.util.DisplayMetrics
import android.util.TypedValue
import dev.vulcanlauncher.model.editSaved
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Arrays
import java.util.Locale

/**
 * Runtime loader for compressed translation packs (`assets/l10n/<tag>.l10n`).
 *
 * Android 11+ requires `resources.arsc` to be stored uncompressed in the APK. Keeping strings and plurals in compressed
 * v2 packs (including `en.l10n` in release builds, leaving only manifest/xml and untranslatable entries in
 * `resources.arsc`) keeps translators on standard `res/values-<lang>/strings.xml` files while cutting ~185 KB from the
 * APK. Debug builds keep English in `resources.arsc` so Android's `en-XA` pseudo-locale stays intact.
 */
object L10n {
    private const val MAGIC = 'V'.code
    private const val VERSION = 2
    /** Stored in `data` SharedPreferences on API < 33; API 33+ uses Android's `LocaleManager`. */
    const val PREF_LANGUAGE = "appLanguage"

    @Volatile private var availableTags: Set<String>? = null
    @Volatile private var legacyTagLoaded = false
    @Volatile private var legacyTag: String? = null
    private val packLock = Any()
    private var cachedKey: String? = null
    private var cachedPack: L10nPack? = null

    /** Thread-safe per-activity cache so `getResources()` allocates nothing while configuration is unchanged. */
    class Holder {
        private class State(
            val base: Resources,
            val locales: LocaleList,
            val overrideTag: String?,
            val config: Configuration,
            val result: Resources,
        )

        @Volatile private var state: State? = null

        fun get(base: Resources, overrideTag: String? = null): Resources {
            val cfg = base.configuration
            val locales = cfg.locales
            val s = state
            if (
                s != null &&
                    s.base === base &&
                    s.locales == locales &&
                    s.overrideTag == overrideTag &&
                    (s.result === base || s.config == cfg)
            )
                return s.result
            return synchronized(this) {
                val cur = state
                if (
                    cur != null &&
                        cur.base === base &&
                        cur.locales == locales &&
                        cur.overrideTag == overrideTag &&
                        (cur.result === base || cur.config == cfg)
                )
                    return@synchronized cur.result
                val wrapped = wrap(base, overrideTag)
                state = State(base, locales, overrideTag, Configuration(cfg), wrapped)
                wrapped
            }
        }
    }

    fun wrap(base: Resources, overrideTag: String? = null): Resources {
        val locales =
            if (!overrideTag.isNullOrBlank()) listOf(Locale.forLanguageTag(overrideTag))
            else {
                val list = base.configuration.locales
                if (list.size() == 0) return base
                List(list.size()) { list[it] }
            }
        val tags = available(base)
        if (tags.isEmpty()) return base
        // Fast path (debug builds without en.l10n): English and en-XA live in resources.arsc.
        if (locales[0].language.equals("en", ignoreCase = true) && tags.none { it == "en" || it.startsWith("en-") })
            return base
        val resolved = resolveLocaleTags(locales, tags) ?: return base
        val pack = loadChain(base, resolved.tags, resolved.locale) ?: return base
        return L10nResources(base, pack)
    }

    /**
     * On API < 33, wraps [base] in a configuration context for the chosen language without mutating
     * `Locale.setDefault()` (which would accidentally change hosted widgets' date/clock locales). API 33+ uses platform
     * `LocaleManager` directly.
     */
    fun applyLocaleContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val tag = legacyOverride(base) ?: return base
        val loc = Locale.forLanguageTag(tag)
        val cfg =
            Configuration(base.resources.configuration).apply {
                setLocales(LocaleList(loc))
                setLayoutDirection(loc)
            }
        return base.createConfigurationContext(cfg)
    }

    /** Legacy (API < 33) override tag, or null on API 33+ where `LocaleManager` updates `Configuration.locales`. */
    fun legacyOverride(context: Context): String? {
        if (Build.VERSION.SDK_INT >= 33) return null
        if (!legacyTagLoaded) {
            legacyTag =
                context
                    .getSharedPreferences("data", Context.MODE_PRIVATE)
                    .getString(PREF_LANGUAGE, null)
                    ?.trim()
                    ?.ifEmpty { null }
            legacyTagLoaded = true
        }
        return legacyTag
    }

    /** Currently selected per-app language BCP-47 tag, or null when following the system language. */
    fun currentLanguageTag(context: Context): String? {
        if (Build.VERSION.SDK_INT >= 33) {
            val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            val first = locales?.takeUnless { it.isEmpty }?.get(0) ?: return null
            return normalizeBcp47(first.toLanguageTag())
        }
        return legacyOverride(context)?.let(::normalizeBcp47)
    }

    /** Sets the per-app language to [tag] (BCP-47) or null to follow the system language. */
    fun setLanguage(context: Context, tag: String?) {
        val clean = tag?.trim()?.ifEmpty { null }?.let(::normalizeBcp47)
        if (Build.VERSION.SDK_INT >= 33) {
            val lm = context.getSystemService(LocaleManager::class.java) ?: return
            lm.applicationLocales =
                if (clean == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(clean)
            return
        }
        legacyTag = clean
        legacyTagLoaded = true
        context.editSaved { if (clean == null) data.remove(PREF_LANGUAGE) else data.putString(PREF_LANGUAGE, clean) }
    }

    /** Every bundled language tag ("en" first, then sorted BCP-47 tags from `assets/l10n/index`). */
    fun availableLanguages(base: Resources): List<String> = availableLanguages(available(base))

    fun availableLanguages(tags: Set<String>): List<String> =
        (listOf("en") + tags.map(::normalizeBcp47).filterNot { it.equals("en", ignoreCase = true) }.sorted()).distinct()

    /** Normalizes lowercase asset tags (`zh-cn`, `pt-br`, `sr-latn`) into standard BCP-47 casing (`zh-CN`, `pt-BR`). */
    fun normalizeBcp47(tag: String): String {
        val parts = tag.trim().replace('_', '-').split('-').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        val out = ArrayList<String>(parts.size)
        out += normalizeLanguage(parts[0])
        for (i in 1 until parts.size) {
            val p = parts[i]
            out +=
                when {
                    p.length == 4 && p.all(Char::isLetter) ->
                        p.lowercase(Locale.ROOT).replaceFirstChar { it.uppercaseChar() }
                    p.length == 2 && p.all(Char::isLetter) -> p.uppercase(Locale.ROOT)
                    else -> p
                }
        }
        return out.joinToString("-")
    }

    /** Native display name for a language tag in that language itself (so users can always find their own language). */
    fun nativeLanguageName(tag: String): String {
        val locale = Locale.forLanguageTag(normalizeBcp47(tag))
        val raw = locale.getDisplayName(locale).ifBlank { tag }
        return raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    }

    /** Matches [tag] against [languages] by exact BCP-47 tag or language code fallback (e.g. `en-GB` → `en`). */
    fun matchLanguageIndex(tag: String?, languages: List<String>): Int {
        if (tag.isNullOrBlank()) return -1
        val norm = normalizeBcp47(tag)
        val exact = languages.indexOfFirst { it.equals(norm, ignoreCase = true) }
        if (exact >= 0) return exact
        val lang = normalizeLanguage(Locale.forLanguageTag(norm).language)
        return languages.indexOfFirst { normalizeLanguage(Locale.forLanguageTag(it).language) == lang }
    }

    private fun available(base: Resources): Set<String> {
        availableTags?.let {
            return it
        }
        val loaded =
            runCatching {
                base.assets.open("l10n/index").bufferedReader(Charsets.UTF_8).use { r ->
                    val out = LinkedHashSet<String>()
                    while (true) {
                        val line = r.readLine() ?: break
                        val t = line.trim()
                        if (t.isNotEmpty()) out += t
                    }
                    out
                }
            }
                .getOrNull() ?: return emptySet()
        availableTags = loaded
        return loaded
    }

    private fun loadChain(base: Resources, tags: List<String>, locale: Locale): L10nPack? {
        val key = "${tags.joinToString(",")}|${locale.toLanguageTag()}"
        synchronized(packLock) {
            if (cachedKey == key) return cachedPack
            var parent: L10nPack? = null
            // Load from broadest fallback (e.g. "pt") to most specific (e.g. "pt-br").
            for (i in tags.indices.reversed()) {
                val tag = tags[i]
                val decoded = runCatching {
                    base.assets.open("l10n/$tag.l10n").use { raw -> L10nPack.read(raw, locale, parent) }
                }
                    .getOrNull()
                if (decoded != null) parent = decoded
            }
            cachedKey = key
            cachedPack = parent
            return parent
        }
    }

    class ResolvedLocale(val tags: List<String>, val locale: Locale)

    /**
     * Picks the first locale in [locales] that matches either English (returns null → use `resources.arsc`) or a
     * bundled translation pack in [available]. When both a regional pack (`pt-br`) and base pack (`pt`) exist, returns
     * both in specificity order so untranslated regional entries fall back to the base language before English.
     */
    fun resolveLocaleTags(locales: List<Locale>, available: Set<String>): ResolvedLocale? {
        for (loc in locales) {
            val lang = normalizeLanguage(loc.language)
            if (lang.isEmpty()) continue
            val country = loc.country.lowercase(Locale.ROOT)
            val script = loc.script.lowercase(Locale.ROOT)
            val chain = ArrayList<String>(3)
            if (script.isNotEmpty() && country.isNotEmpty()) {
                val t = "$lang-$script-$country"
                if (t in available) chain += t
            }
            if (script.isNotEmpty()) {
                val t = "$lang-$script"
                if (t in available) chain += t
            }
            if (country.isNotEmpty()) {
                val t = "$lang-$country"
                if (t in available) chain += t
            }
            // Stop on English: in release builds "en" is bundled in assets/l10n/en.l10n; in debug it lives in arsc.
            if (lang == "en") {
                if ("en" in available) chain += "en"
                return if (chain.isNotEmpty()) ResolvedLocale(chain, loc) else null
            }
            if (lang in available) chain += lang
            if (chain.isNotEmpty()) return ResolvedLocale(chain, loc)
        }
        // Unsupported system locale(s) on release builds fall back to bundled en.l10n rather than missing arsc entries.
        return if ("en" in available) ResolvedLocale(listOf("en"), Locale.ENGLISH) else null
    }

    /** Java's legacy ISO-639 codes (`iw`→`he`, `in`→`id`, `ji`→`yi`) normalized to modern BCP-47 tags. */
    private fun normalizeLanguage(lang: String): String =
        when (val l = lang.lowercase(Locale.ROOT)) {
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            else -> l
        }

    fun quantityCode(keyword: String): Byte =
        when (keyword) {
            "zero" -> 0
            "one" -> 1
            "two" -> 2
            "few" -> 3
            "many" -> 4
            else -> 5 // "other"
        }

    fun readPackHeader(bytes: ByteArray) {
        require(bytes.size >= 2) { "Truncated L10n pack" }
        val magic = bytes[0].toInt() and 0xFF
        val version = bytes[1].toInt() and 0xFF
        require(magic == MAGIC && version == VERSION) { "Bad L10n header: $magic/$version" }
    }
}

/** One decoded locale table (sorted int arrays for zero-boxing binary search). */
class L10nPack(
    val locale: Locale,
    private val stringIds: IntArray,
    private val stringVals: Array<String>,
    private val pluralIds: IntArray,
    private val pluralCodes: Array<ByteArray>,
    private val pluralVals: Array<Array<String>>,
    private val parent: L10nPack? = null,
    private val pluralSelector: (Int) -> Byte = defaultPluralSelector(locale),
) {
    fun string(id: Int): String? {
        val idx = Arrays.binarySearch(stringIds, id)
        if (idx >= 0) return stringVals[idx]
        return parent?.string(id)
    }

    fun plural(id: Int, quantity: Int): String? {
        val idx = Arrays.binarySearch(pluralIds, id)
        if (idx >= 0) {
            val want = pluralSelector(quantity)
            val codes = pluralCodes[idx]
            val vals = pluralVals[idx]
            var otherIdx = -1
            for (i in codes.indices) {
                if (codes[i] == want) return vals[i]
                if (codes[i].toInt() == 5) otherIdx = i
            }
            if (otherIdx >= 0) return vals[otherIdx]
        }
        return parent?.plural(id, quantity)
    }

    companion object {
        private fun defaultPluralSelector(locale: Locale): (Int) -> Byte {
            val rules = PluralRules.forLocale(locale)
            return { qty -> L10n.quantityCode(rules.select(qty.toDouble())) }
        }

        private fun readAll(stream: InputStream): ByteArray {
            val out = ByteArrayOutputStream(maxOf(4096, stream.available()))
            val buf = ByteArray(8192)
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        fun read(
            stream: InputStream,
            locale: Locale,
            parent: L10nPack? = null,
            pluralSelector: (Int) -> Byte = defaultPluralSelector(locale),
        ): L10nPack {
            val b = readAll(stream)
            L10n.readPackHeader(b)
            var pos = 2
            fun u8(): Int = b[pos++].toInt() and 0xFF
            fun u16(): Int = (u8() shl 8) or u8()
            fun i32(): Int = (u8() shl 24) or (u8() shl 16) or (u8() shl 8) or u8()
            fun readStr(): String {
                val start = pos
                while (b[pos].toInt() != 0) pos++
                val s = String(b, start, pos - start, Charsets.UTF_8)
                pos++ // NUL terminator
                return s
            }
            fun readIds(): IntArray {
                val count = u16()
                val ids = IntArray(count)
                if (count == 0) return ids
                val base = i32()
                val span = i32()
                val bmStart = pos
                pos += (span + 7) ushr 3
                var idx = 0
                for (k in 0 until span) {
                    if ((b[bmStart + (k ushr 3)].toInt() and (1 shl (k and 7))) != 0) ids[idx++] = base + k
                }
                return ids
            }

            val sIds = readIds()
            val sVals = Array(sIds.size) { readStr() }

            val pIds = readIds()
            val pCodes = Array(pIds.size) { ByteArray(0) }
            val pVals = Array(pIds.size) { emptyArray<String>() }
            for (i in pIds.indices) {
                val mask = u8()
                val n = Integer.bitCount(mask)
                val codes = ByteArray(n)
                val vals = Array(n) { "" }
                var j = 0
                for (code in 0..5) {
                    if ((mask and (1 shl code)) != 0) {
                        codes[j] = code.toByte()
                        vals[j] = readStr()
                        j++
                    }
                }
                pCodes[i] = codes
                pVals[i] = vals
            }
            return L10nPack(locale, sIds, sVals, pIds, pCodes, pVals, parent, pluralSelector)
        }
    }
}

/**
 * Thin `Resources` delegator that intercepts string and plural lookups via [pack] and forwards every other call to
 * [base] so display metrics, configuration, drawables, colors, and raw resources stay 100% platform-managed.
 */
// ponytail: uses the deprecated Resources(assets, metrics, config) constructor, which creates a separate ResourcesImpl
// for Theme bindings; Android has no public non-deprecated Resources wrapper API without ResourcesLoader (API 30+).
@Suppress("DEPRECATION")
private class L10nResources(private val base: Resources, private val pack: L10nPack) :
    Resources(base.assets, base.displayMetrics, base.configuration) {

    override fun getText(id: Int): CharSequence = pack.string(id) ?: base.getText(id)

    override fun getText(id: Int, def: CharSequence?): CharSequence? = pack.string(id) ?: base.getText(id, def)

    override fun getString(id: Int): String = pack.string(id) ?: base.getString(id)

    override fun getString(id: Int, vararg formatArgs: Any?): String =
        pack.string(id)?.let { String.format(pack.locale, it, *formatArgs) } ?: base.getString(id, *formatArgs)

    override fun getQuantityText(id: Int, quantity: Int): CharSequence =
        pack.plural(id, quantity) ?: base.getQuantityText(id, quantity)

    override fun getQuantityString(id: Int, quantity: Int): String =
        pack.plural(id, quantity) ?: base.getQuantityString(id, quantity)

    override fun getQuantityString(id: Int, quantity: Int, vararg formatArgs: Any?): String =
        pack.plural(id, quantity)?.let { String.format(pack.locale, it, *formatArgs) }
            ?: base.getQuantityString(id, quantity, *formatArgs)

    override fun getDisplayMetrics(): DisplayMetrics = base.displayMetrics

    override fun getConfiguration(): Configuration = base.configuration

    override fun getTextArray(id: Int): Array<CharSequence> = base.getTextArray(id)

    override fun getStringArray(id: Int): Array<String> = base.getStringArray(id)

    override fun getIntArray(id: Int): IntArray = base.getIntArray(id)

    override fun obtainTypedArray(id: Int): TypedArray = base.obtainTypedArray(id)

    override fun getDimension(id: Int): Float = base.getDimension(id)

    override fun getDimensionPixelOffset(id: Int): Int = base.getDimensionPixelOffset(id)

    override fun getDimensionPixelSize(id: Int): Int = base.getDimensionPixelSize(id)

    override fun getFraction(id: Int, baseVal: Int, pbase: Int): Float = base.getFraction(id, baseVal, pbase)

    override fun getDrawable(id: Int): Drawable = base.getDrawable(id)

    override fun getDrawable(id: Int, theme: Theme?): Drawable = base.getDrawable(id, theme)

    override fun getDrawableForDensity(id: Int, density: Int): Drawable? = base.getDrawableForDensity(id, density)

    override fun getDrawableForDensity(id: Int, density: Int, theme: Theme?): Drawable? =
        base.getDrawableForDensity(id, density, theme)

    override fun getMovie(id: Int): Movie = base.getMovie(id)

    override fun getColor(id: Int): Int = base.getColor(id)

    override fun getColor(id: Int, theme: Theme?): Int = base.getColor(id, theme)

    override fun getColorStateList(id: Int): ColorStateList = base.getColorStateList(id)

    override fun getColorStateList(id: Int, theme: Theme?): ColorStateList = base.getColorStateList(id, theme)

    override fun getBoolean(id: Int): Boolean = base.getBoolean(id)

    override fun getInteger(id: Int): Int = base.getInteger(id)

    override fun getFloat(id: Int): Float =
        if (Build.VERSION.SDK_INT >= 29) base.getFloat(id) else TypedValue().also { base.getValue(id, it, true) }.float

    override fun getFont(id: Int): Typeface = base.getFont(id)

    override fun getLayout(id: Int): XmlResourceParser = base.getLayout(id)

    override fun getAnimation(id: Int): XmlResourceParser = base.getAnimation(id)

    override fun getXml(id: Int): XmlResourceParser = base.getXml(id)

    override fun openRawResource(id: Int): InputStream = base.openRawResource(id)

    override fun openRawResource(id: Int, value: TypedValue?): InputStream = base.openRawResource(id, value)

    override fun openRawResourceFd(id: Int): AssetFileDescriptor = base.openRawResourceFd(id)

    override fun getValue(id: Int, outValue: TypedValue?, resolveRefs: Boolean) =
        base.getValue(id, outValue, resolveRefs)

    override fun getValueForDensity(id: Int, density: Int, outValue: TypedValue?, resolveRefs: Boolean) =
        base.getValueForDensity(id, density, outValue, resolveRefs)

    override fun getValue(name: String?, outValue: TypedValue?, resolveRefs: Boolean) =
        base.getValue(name, outValue, resolveRefs)

    override fun obtainAttributes(set: AttributeSet?, attrs: IntArray?): TypedArray = base.obtainAttributes(set, attrs)

    override fun getIdentifier(name: String?, defType: String?, defPackage: String?): Int =
        base.getIdentifier(name, defType, defPackage)

    override fun getResourceName(resid: Int): String = base.getResourceName(resid)

    override fun getResourcePackageName(resid: Int): String = base.getResourcePackageName(resid)

    override fun getResourceTypeName(resid: Int): String = base.getResourceTypeName(resid)

    override fun getResourceEntryName(resid: Int): String = base.getResourceEntryName(resid)
}
