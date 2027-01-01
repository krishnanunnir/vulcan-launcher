import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

abstract class FilterL10nResTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val srcResDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifestFile: RegularFileProperty

    @get:Input abstract val extractEnglish: Property<Boolean>

    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val localeDir = Regex("""^values-(?:([a-z]{2,3})(?:-r([A-Z]{2}))?|b\+([a-zA-Z0-9+]+))$""")
        val src = srcResDir.get().asFile
        val out = outputDir.get().asFile
        val extractEn = extractEnglish.get()
        out.deleteRecursively()
        out.mkdirs()

        // Keep any @string/ referenced by AndroidManifest.xml or res/xml/ in resources.arsc so Android System Settings
        // still displays localized accessibility/notification service labels and descriptions.
        val refRegex = Regex("""@string/([A-Za-z0-9_]+)""")
        val keepNames = LinkedHashSet<String>()
        fun scanXml(f: File) {
            if (f.isFile) refRegex.findAll(f.readText(Charsets.UTF_8)).forEach { keepNames += it.groupValues[1] }
        }
        scanXml(manifestFile.get().asFile)
        File(src, "xml").listFiles { f -> f.extension == "xml" }?.sortedBy { it.name }?.forEach(::scanXml)

        fun xmlEscape(s: String): String =
            buildString(s.length) {
                for (i in s.indices) {
                    val c = s[i]
                    when {
                        c == '&' -> append("&amp;")
                        c == '<' -> append("&lt;")
                        c == '>' -> append("&gt;")
                        c == '\'' && (i == 0 || s[i - 1] != '\\') -> append("\\'")
                        else -> append(c)
                    }
                }
            }

        fun bcp47LocaleTag(dirName: String): String? {
            val m = localeDir.matchEntire(dirName) ?: return null
            fun normLang(l: String) =
                when (l.lowercase()) {
                    "iw" -> "he"
                    "in" -> "id"
                    "ji" -> "yi"
                    else -> l.lowercase()
                }
            val bcp = m.groupValues[3]
            if (bcp.isNotEmpty()) {
                val parts = bcp.split("+").filter { it.isNotEmpty() }
                return (listOf(normLang(parts[0])) + parts.drop(1)).joinToString("-")
            }
            val lang = normLang(m.groupValues[1])
            val region = m.groupValues[2].uppercase()
            return if (region.isEmpty()) lang else "$lang-$region"
        }

        val dbf = DocumentBuilderFactory.newInstance()
        val localeTags = LinkedHashSet<String>().apply { add("en") }
        val untranslatableKeep = ArrayList<String>()
        for (dir in src.listFiles().orEmpty().sortedBy { it.name }) {
            if (!dir.isDirectory) continue
            val isLocaleValues = localeDir.matches(dir.name)
            val isDefaultValues = dir.name == "values"
            val destDir = File(out, dir.name)
            destDir.mkdirs()
            for (f in dir.listFiles().orEmpty().sortedBy { it.name }) {
                if (!f.isFile) continue
                if (isLocaleValues && f.name == "strings.xml") {
                    bcp47LocaleTag(dir.name)?.let { localeTags += it }
                    val doc = dbf.newDocumentBuilder().parse(f)
                    val strings = doc.getElementsByTagName("string")
                    val kept = ArrayList<Pair<String, String>>()
                    for (i in 0 until strings.length) {
                        val n = strings.item(i)
                        val name = n.attributes.getNamedItem("name").nodeValue
                        if (name in keepNames) kept += name to n.textContent
                    }
                    if (kept.isNotEmpty()) {
                        kept.sortBy { it.first }
                        val xml = buildString {
                            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                            for ((k, v) in kept) append("    <string name=\"").append(k).append("\">").append(xmlEscape(v)).append("</string>\n")
                            append("</resources>\n")
                        }
                        File(destDir, "strings.xml").writeText(xml, Charsets.UTF_8)
                    }
                } else if (extractEn && isDefaultValues && f.name == "strings.xml") {
                    // Release: keep only manifest/xml-referenced and translatable="false" strings in resources.arsc;
                    // all other English strings and all plurals are packed into compressed assets/l10n/en.l10n.
                    val doc = dbf.newDocumentBuilder().parse(f)
                    val strings = doc.getElementsByTagName("string")
                    val kept = ArrayList<Triple<String, String, Boolean>>()
                    for (i in 0 until strings.length) {
                        val n = strings.item(i)
                        val name = n.attributes.getNamedItem("name").nodeValue
                        val untrans = n.attributes.getNamedItem("translatable")?.nodeValue == "false"
                        if (name in keepNames || untrans) {
                            kept += Triple(name, n.textContent, untrans)
                            if (untrans && name !in keepNames) untranslatableKeep += name
                        }
                    }
                    kept.sortBy { it.first }
                    val xml = buildString {
                        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                        for ((k, v, untrans) in kept) {
                            append("    <string name=\"").append(k).append("\"")
                            if (untrans) append(" translatable=\"false\"")
                            append(">").append(xmlEscape(v)).append("</string>\n")
                        }
                        append("</resources>\n")
                    }
                    File(destDir, "strings.xml").writeText(xml, Charsets.UTF_8)
                } else {
                    f.copyTo(File(destDir, f.name), overwrite = true)
                }
            }
            if (destDir.listFiles().isNullOrEmpty()) destDir.delete()
        }

        if (extractEn && untranslatableKeep.isNotEmpty()) {
            untranslatableKeep.sort()
            val rawDir = File(out, "raw").apply { mkdirs() }
            val keepList = untranslatableKeep.joinToString(",") { "@string/$it" }
            File(rawDir, "keep.xml").writeText(
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                    "<resources xmlns:tools=\"http://schemas.android.com/tools\" tools:keep=\"$keepList\" />\n",
                Charsets.UTF_8,
            )
        }

        // Generate res/xml/locales_config.xml from the same values-* scan as assets/l10n/index so Android 13+
        // per-app language settings stay automatically in sync with every bundled translation (#213).
        val xmlDir = File(out, "xml").apply { mkdirs() }
        val localeConfig = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<locale-config xmlns:android=\"http://schemas.android.com/apk/res/android\">\n")
            for (tag in localeTags) append("    <locale android:name=\"").append(tag).append("\" />\n")
            append("</locale-config>\n")
        }
        File(xmlDir, "locales_config.xml").writeText(localeConfig, Charsets.UTF_8)
    }
}

abstract class GenerateStringIdsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val srcResDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifestFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val rTxtFile: RegularFileProperty

    @get:Input abstract val extractEnglish: Property<Boolean>

    @get:OutputDirectory abstract val kotlinOutDir: DirectoryProperty

    @get:OutputFile abstract val idMapFile: RegularFileProperty

    @TaskAction
    fun run() {
        val src = srcResDir.get().asFile
        val extractEn = extractEnglish.get()

        val refRegex = Regex("""@string/([A-Za-z0-9_]+)""")
        val keepNames = LinkedHashSet<String>()
        fun scanXml(f: File) {
            if (f.isFile) refRegex.findAll(f.readText(Charsets.UTF_8)).forEach { keepNames += it.groupValues[1] }
        }
        scanXml(manifestFile.get().asFile)
        File(src, "xml").listFiles { f -> f.extension == "xml" }?.sortedBy { it.name }?.forEach(::scanXml)

        val realStringIds = HashMap<String, Int>()
        val realPluralIds = HashMap<String, Int>()
        val usedRealIds = HashSet<Int>()
        rTxtFile.get().asFile.forEachLine(Charsets.UTF_8) { line ->
            val parts = line.split(' ')
            if (parts.size == 4 && parts[0] == "int" && parts[3].startsWith("0x")) {
                val id = parts[3].substring(2).toLong(16).toInt()
                usedRealIds += id
                when (parts[1]) {
                    "string" -> realStringIds[parts[2]] = id
                    "plurals" -> realPluralIds[parts[2]] = id
                }
            }
        }

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(src, "values/strings.xml"))
        val keptStrings = ArrayList<String>()
        val movedStrings = ArrayList<String>()
        val sNodes = doc.getElementsByTagName("string")
        for (i in 0 until sNodes.length) {
            val n = sNodes.item(i)
            val name = n.attributes.getNamedItem("name").nodeValue
            val untrans = n.attributes.getNamedItem("translatable")?.nodeValue == "false"
            if (extractEn && (name in keepNames || untrans)) keptStrings += name else movedStrings += name
        }
        keptStrings.sort()
        movedStrings.sort()

        val pluralNames = ArrayList<String>()
        val pNodes = doc.getElementsByTagName("plurals")
        for (i in 0 until pNodes.length) {
            pluralNames += pNodes.item(i).attributes.getNamedItem("name").nodeValue
        }
        pluralNames.sort()

        val allStrings = LinkedHashMap<String, Int>()
        val mapLines = ArrayList<String>(keptStrings.size + movedStrings.size + pluralNames.size)

        if (extractEn) {
            for (name in keptStrings) {
                val id = requireNotNull(realStringIds[name]) { "Missing kept R.string.$name in R.txt" }
                allStrings[name] = id
                mapLines += "k $name ${Integer.toHexString(id)}"
            }
            for ((idx, name) in movedStrings.withIndex()) {
                val id = 0x7f100000 + idx
                require(id !in usedRealIds) { "Synthetic string ID collision: 0x${Integer.toHexString(id)}" }
                allStrings[name] = id
                mapLines += "s $name ${Integer.toHexString(id)}"
            }
        } else {
            for (name in movedStrings) {
                val id = requireNotNull(realStringIds[name]) { "Missing R.string.$name in R.txt" }
                allStrings[name] = id
                mapLines += "s $name ${Integer.toHexString(id)}"
            }
        }

        val allPlurals = LinkedHashMap<String, Int>()
        if (extractEn) {
            for ((idx, name) in pluralNames.withIndex()) {
                val id = 0x7f200000 + idx
                require(id !in usedRealIds) { "Synthetic plural ID collision: 0x${Integer.toHexString(id)}" }
                allPlurals[name] = id
                mapLines += "p $name ${Integer.toHexString(id)}"
            }
        } else {
            for (name in pluralNames) {
                val id = requireNotNull(realPluralIds[name]) { "Missing R.plurals.$name in R.txt" }
                allPlurals[name] = id
                mapLines += "p $name ${Integer.toHexString(id)}"
            }
        }

        val idMapOut = idMapFile.get().asFile
        idMapOut.parentFile.mkdirs()
        idMapOut.writeText(mapLines.joinToString("\n") + "\n", Charsets.UTF_8)

        val outRoot = kotlinOutDir.get().asFile
        outRoot.deleteRecursively()
        val javaOut = File(outRoot, "dev/vulcanlauncher/S.java")
        javaOut.parentFile.mkdirs()
        val srcOut = buildString {
            append("package dev.vulcanlauncher;\n\n")
            append("public final class S {\n")
            append("    public static final class s {\n")
            for ((name, id) in allStrings.entries.sortedBy { it.key }) {
                append("        public static final int ").append(name).append(" = 0x").append(Integer.toHexString(id)).append(";\n")
            }
            append("    }\n\n")
            append("    public static final class p {\n")
            for ((name, id) in allPlurals.entries.sortedBy { it.key }) {
                append("        public static final int ").append(name).append(" = 0x").append(Integer.toHexString(id)).append(";\n")
            }
            append("    }\n")
            append("}\n")
        }
        javaOut.writeText(srcOut, Charsets.UTF_8)
    }
}

abstract class CompileL10nAssetsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val srcResDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val idMapFile: RegularFileProperty

    @get:Input abstract val extractEnglish: Property<Boolean>

    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val localeDir = Regex("""^values-(?:([a-z]{2,3})(?:-r([A-Z]{2}))?|b\+([a-zA-Z0-9+]+))$""")
        fun localeTag(dirName: String): String? {
            val m = localeDir.matchEntire(dirName) ?: return null
            fun normLang(l: String) =
                when (l.lowercase()) {
                    "iw" -> "he"
                    "in" -> "id"
                    "ji" -> "yi"
                    else -> l.lowercase()
                }
            val bcp = m.groupValues[3]
            if (bcp.isNotEmpty()) {
                val parts = bcp.split("+").filter { it.isNotEmpty() }
                return (listOf(normLang(parts[0])) + parts.drop(1).map { it.lowercase() }).joinToString("-")
            }
            val lang = normLang(m.groupValues[1])
            val region = m.groupValues[2].lowercase()
            return if (region.isEmpty()) lang else "$lang-$region"
        }

        fun unescape(raw: String): String {
            val out = StringBuilder(raw.length)
            var inQuotes = false
            var pendingSpace = false
            var i = 0
            while (i < raw.length) {
                val ch = raw[i]
                if (ch == '\\' && i + 1 < raw.length) {
                    if (pendingSpace && out.isNotEmpty()) {
                        out.append(' ')
                        pendingSpace = false
                    }
                    when (val next = raw[i + 1]) {
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        '\'', '"', '\\', '?', '@' -> out.append(next)
                        'u' -> {
                            if (i + 5 < raw.length) {
                                val cp = raw.substring(i + 2, i + 6).toIntOrNull(16)
                                if (cp != null) {
                                    out.append(cp.toChar())
                                    i += 4
                                } else out.append('u')
                            } else out.append('u')
                        }
                        else -> out.append(next)
                    }
                    i += 2
                    continue
                }
                if (ch == '"') {
                    if (pendingSpace && out.isNotEmpty()) {
                        out.append(' ')
                        pendingSpace = false
                    }
                    inQuotes = !inQuotes
                    i++
                    continue
                }
                if (!inQuotes && ch.isWhitespace()) {
                    if (out.isNotEmpty()) pendingSpace = true
                    i++
                    continue
                }
                if (pendingSpace && out.isNotEmpty()) {
                    out.append(' ')
                    pendingSpace = false
                }
                out.append(ch)
                i++
            }
            return out.toString()
        }

        val src = srcResDir.get().asFile
        val out = outputDir.get().asFile
        val extractEn = extractEnglish.get()
        out.deleteRecursively()
        val l10nDir = File(out, "l10n").apply { mkdirs() }

        val stringIds = HashMap<String, Int>()
        val pluralIds = HashMap<String, Int>()
        idMapFile.get().asFile.forEachLine(Charsets.UTF_8) { line ->
            val parts = line.split(' ')
            if (parts.size == 3) {
                val id = parts[2].toLong(16).toInt()
                when (parts[0]) {
                    "s" -> stringIds[parts[1]] = id
                    "p" -> pluralIds[parts[1]] = id
                }
            }
        }

        val qtyCodes = mapOf("zero" to 0, "one" to 1, "two" to 2, "few" to 3, "many" to 4, "other" to 5)
        val dbf = DocumentBuilderFactory.newInstance()

        fun parseXml(f: File): Pair<LinkedHashMap<Int, String>, LinkedHashMap<Int, List<Pair<Int, String>>>> {
            val doc = dbf.newDocumentBuilder().parse(f)
            val stringsMap = LinkedHashMap<Int, String>()
            val sNodes = doc.getElementsByTagName("string")
            for (i in 0 until sNodes.length) {
                val n = sNodes.item(i)
                val name = n.attributes.getNamedItem("name").nodeValue
                val id = stringIds[name] ?: continue
                stringsMap[id] = unescape(n.textContent)
            }
            val pluralsMap = LinkedHashMap<Int, List<Pair<Int, String>>>()
            val pNodes = doc.getElementsByTagName("plurals")
            for (i in 0 until pNodes.length) {
                val n = pNodes.item(i)
                val name = n.attributes.getNamedItem("name").nodeValue
                val id = pluralIds[name] ?: continue
                val itemsMap = LinkedHashMap<Int, String>()
                val kids = n.childNodes
                for (j in 0 until kids.length) {
                    val c = kids.item(j)
                    if (c.nodeName == "item") {
                        val qty = c.attributes.getNamedItem("quantity").nodeValue
                        val code = qtyCodes[qty] ?: 5
                        itemsMap[code] = unescape(c.textContent)
                    }
                }
                // Collapse plural forms byte-identical to own `other` (code 5); L10nPack.plural falls back to `other`.
                val otherText = itemsMap[5]
                if (otherText != null) {
                    val it = itemsMap.entries.iterator()
                    while (it.hasNext()) {
                        val e = it.next()
                        if (e.key != 5 && e.value == otherText) it.remove()
                    }
                }
                if (itemsMap.isNotEmpty()) {
                    pluralsMap[id] = itemsMap.entries.map { it.key to it.value }.sortedBy { it.first }
                }
            }
            return stringsMap to pluralsMap
        }

        fun writeBitmapIds(d: DataOutputStream, ids: List<Int>, tag: String) {
            d.writeShort(ids.size)
            if (ids.isEmpty()) return
            val base = ids.first()
            val span = ids.last() - base + 1
            require(span in 1..65536) { "ID bitmap span out of range for $tag: $span" }
            d.writeInt(base)
            d.writeInt(span)
            val bitmap = ByteArray((span + 7) ushr 3)
            for (id in ids) {
                val k = id - base
                bitmap[k ushr 3] = (bitmap[k ushr 3].toInt() or (1 shl (k and 7))).toByte()
            }
            d.write(bitmap)
        }

        fun writePack(
            tag: String,
            stringsMap: Map<Int, String>,
            pluralsMap: Map<Int, List<Pair<Int, String>>>,
        ) {
            val strings = stringsMap.entries.map { it.key to it.value }.sortedBy { it.first }
            val plurals = pluralsMap.entries.map { it.key to it.value }.sortedBy { it.first }
            DataOutputStream(BufferedOutputStream(File(l10nDir, "$tag.l10n").outputStream())).use { d ->
                d.writeByte('V'.code)
                d.writeByte(2)
                writeBitmapIds(d, strings.map { it.first }, tag)
                for ((_, text) in strings) {
                    val utf8 = text.toByteArray(Charsets.UTF_8)
                    require(0.toByte() !in utf8) { "NUL byte in string for $tag" }
                    d.write(utf8)
                    d.writeByte(0)
                }
                writeBitmapIds(d, plurals.map { it.first }, tag)
                for ((_, items) in plurals) {
                    var mask = 0
                    for ((code, _) in items) mask = mask or (1 shl code)
                    d.writeByte(mask)
                    for ((_, text) in items) {
                        val utf8 = text.toByteArray(Charsets.UTF_8)
                        require(0.toByte() !in utf8) { "NUL byte in plural for $tag" }
                        d.write(utf8)
                        d.writeByte(0)
                    }
                }
            }
        }

        val tags = ArrayList<String>()
        val enParsed = if (extractEn) parseXml(File(src, "values/strings.xml")) else null
        if (enParsed != null) {
            writePack("en", enParsed.first, enParsed.second)
            tags += "en"
        }

        for (dir in src.listFiles().orEmpty().sortedBy { it.name }) {
            if (!dir.isDirectory) continue
            val tag = localeTag(dir.name) ?: continue
            val f = File(dir, "strings.xml").takeIf { it.isFile } ?: continue
            val (stringsMap, pluralsMap) = parseXml(f)
            if (enParsed != null) {
                // Guarantee every moved ID resolves from this locale pack without needing en.l10n loaded too.
                for ((id, text) in enParsed.first) stringsMap.putIfAbsent(id, text)
                for ((id, items) in enParsed.second) pluralsMap.putIfAbsent(id, items)
            }
            writePack(tag, stringsMap, pluralsMap)
            tags += tag
        }
        tags.sort()
        File(l10nDir, "index").writeText(tags.joinToString("\n") + if (tags.isNotEmpty()) "\n" else "", Charsets.UTF_8)
    }
}

android {
    namespace = "dev.vulcanlauncher"
    compileSdk = 36

    sourceSets {
        // Non-English strings.xml stay in src/main/res/ for translators, but AGP compiles the filtered copy below
        // (English + manifest service labels only) while CompileL10nAssetsTask packs full translations into assets/.
        getByName("main").res.setSrcDirs(emptyList<Any>())
    }

    defaultConfig {
        applicationId = "dev.vulcanlauncher"
        minSdk = 26
        targetSdk = 36
        versionCode = 45
        versionName = "0.38.1"
        // On-device gesture check (app/src/androidTest); a plain Instrumentation, no test libraries.
        testInstrumentationRunner = "dev.vulcanlauncher.DeviceCheck"
    }

    // F-Droid rejects AGP's encrypted dependency metadata in the APK signing block.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // Keep all locales in Play App Bundles so the in-app and per-app language picker can switch to any language.
    bundle {
        language { enableSplit = false }
    }

    // Release signing comes from keystore.properties (git-ignored, outside the repo's history). Without it,
    // assembleRelease still builds, unsigned.
    val keys = rootProject.file("keystore.properties").takeIf { it.exists() }
        ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
    signingConfigs {
        if (keys != null) create("release") {
            storeFile = file(keys.getProperty("storeFile"))
            storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias")
            keyPassword = keys.getProperty("keyPassword")
        }
    }
    buildTypes {
        // Debug only: the en-XA pseudo-locale shows every translatable string accented, so hardcoded text stands out.
        debug { isPseudoLocalesEnabled = true }
        release {
            if (keys != null) signingConfig = signingConfigs.getByName("release")
            // Release only: the unminified dex carried the whole Kotlin stdlib (~2.5 MB); R8 keeps what's used.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    packaging {
        // Kotlin reflection metadata and build tooling files: nothing reads them without kotlin-reflect.
        resources.excludes += setOf("kotlin/**", "kotlin-tooling-metadata.json")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // Internal null-check intrinsics; they mostly vanish under R8 anyway, so don't emit them.
        freeCompilerArgs += listOf("-Xno-param-assertions", "-Xno-call-assertions", "-Xno-receiver-assertions")
    }
}

androidComponents {
    onVariants { variant ->
        val cap = variant.name.replaceFirstChar { it.uppercaseChar() }
        val isRelease = variant.buildType == "release"
        val filterRes =
            tasks.register<FilterL10nResTask>("filter${cap}L10nRes") {
                srcResDir.set(file("src/main/res"))
                manifestFile.set(file("src/main/AndroidManifest.xml"))
                extractEnglish.set(isRelease)
                outputDir.set(layout.buildDirectory.dir("generated/l10n/res/${variant.name}"))
            }
        variant.sources.res?.addGeneratedSourceDirectory(filterRes, FilterL10nResTask::outputDir)

        val genIds =
            tasks.register<GenerateStringIdsTask>("generate${cap}StringIds") {
                srcResDir.set(file("src/main/res"))
                manifestFile.set(file("src/main/AndroidManifest.xml"))
                rTxtFile.set(
                    layout.buildDirectory.file("intermediates/runtime_symbol_list/${variant.name}/process${cap}Resources/R.txt"),
                )
                extractEnglish.set(isRelease)
                idMapFile.set(layout.buildDirectory.file("generated/l10n/ids/${variant.name}/ids.txt"))
                dependsOn("process${cap}Resources")
            }
        variant.sources.java?.addGeneratedSourceDirectory(genIds, GenerateStringIdsTask::kotlinOutDir)

        val compileL10n =
            tasks.register<CompileL10nAssetsTask>("compile${cap}L10nAssets") {
                srcResDir.set(file("src/main/res"))
                idMapFile.set(genIds.flatMap { it.idMapFile })
                extractEnglish.set(isRelease)
                outputDir.set(layout.buildDirectory.dir("generated/l10n/assets/${variant.name}"))
            }
        variant.sources.assets?.addGeneratedSourceDirectory(compileL10n, CompileL10nAssetsTask::outputDir)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // real org.json for JVM tests; Android supplies its own at runtime
    testImplementation("net.sf.kxml:kxml2:2.3.0") // an XmlPullParser for JVM tests of icon-pack parsing; Android has its own
}

// SchemaTest reads the published backup schema, FlowLabelsTest reads flows/, and StringsTest and LooksTest read
// src/main from disk; a change to any of them must rerun the tests, not leave them up to date.
tasks.withType<Test>().configureEach {
    inputs.file(rootProject.file("docs/schema/vulcan-backup-2.json"))
    inputs.dir(rootProject.file("flows"))
    inputs.dir("src/main/res")
    inputs.dir("src/main/java") // LooksTest.everyKeyReadExists reads the setting keys the sources use
}

// Release APKs carry META-INF/version-control-info.textproto, which AGP omits in a git worktree (.git is a file there):
// the APK then fails F-Droid's reproducible-build verification (docs/BUILDING.md).
val inGitWorktree = rootProject.file(".git").isFile
tasks
    .matching {
        it.name.startsWith("package") && (it.name.endsWith("Release") || it.name.endsWith("ReleaseBundle"))
    }
    .configureEach {
        doFirst {
            if (inGitWorktree) {
                throw GradleException("Build release APKs/AABs from a normal git clone, not a git worktree")
            }
        }
    }

// Gradle uninstalls the app after connectedAndroidTest, which wipes a personal phone's home screen.
// Run on-device tests via tools/check.sh (am instrument) or pass -PvulcanDisposable=true on a throwaway emulator.
val disposableDevice = providers.gradleProperty("vulcanDisposable").orNull == "true"
tasks
    .matching { it.name.startsWith("connected") && it.name.endsWith("AndroidTest") }
    .configureEach {
        doFirst {
            if (!disposableDevice) {
                throw GradleException(
                    "connectedAndroidTest uninstalls Vulcan and wipes home screen data. Use tools/check.sh on an " +
                        "emulator, or pass -PvulcanDisposable=true on a throwaway device.",
                )
            }
        }
    }
