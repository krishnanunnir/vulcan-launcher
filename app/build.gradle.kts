import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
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

    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val localeDir = Regex("""^values-(?:([a-z]{2,3})(?:-r([A-Z]{2}))?|b\+([a-zA-Z0-9+]+))$""")
        val src = srcResDir.get().asFile
        val out = outputDir.get().asFile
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
        for (dir in src.listFiles().orEmpty().sortedBy { it.name }) {
            if (!dir.isDirectory) continue
            val isLocaleValues = localeDir.matches(dir.name)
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
                } else {
                    f.copyTo(File(destDir, f.name), overwrite = true)
                }
            }
            if (destDir.listFiles().isNullOrEmpty()) destDir.delete()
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

abstract class CompileL10nAssetsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val srcResDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val rTxtFile: RegularFileProperty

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
        out.deleteRecursively()
        val l10nDir = File(out, "l10n").apply { mkdirs() }

        val stringIds = HashMap<String, Int>()
        val pluralIds = HashMap<String, Int>()
        rTxtFile.get().asFile.forEachLine(Charsets.UTF_8) { line ->
            val parts = line.split(' ')
            if (parts.size == 4 && parts[0] == "int" && parts[3].startsWith("0x")) {
                val id = parts[3].substring(2).toLong(16).toInt()
                when (parts[1]) {
                    "string" -> stringIds[parts[2]] = id
                    "plurals" -> pluralIds[parts[2]] = id
                }
            }
        }

        val qtyCodes = mapOf("zero" to 0, "one" to 1, "two" to 2, "few" to 3, "many" to 4, "other" to 5)
        val dbf = DocumentBuilderFactory.newInstance()
        val tags = ArrayList<String>()

        for (dir in src.listFiles().orEmpty().sortedBy { it.name }) {
            if (!dir.isDirectory) continue
            val tag = localeTag(dir.name) ?: continue
            val f = File(dir, "strings.xml").takeIf { it.isFile } ?: continue
            val doc = dbf.newDocumentBuilder().parse(f)

            val stringsMap = LinkedHashMap<Int, String>()
            val sNodes = doc.getElementsByTagName("string")
            for (i in 0 until sNodes.length) {
                val n = sNodes.item(i)
                val name = n.attributes.getNamedItem("name").nodeValue
                val id = stringIds[name] ?: continue
                stringsMap[id] = unescape(n.textContent)
            }
            val strings = stringsMap.entries.map { it.key to it.value }.sortedBy { it.first }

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
                if (itemsMap.isNotEmpty()) {
                    pluralsMap[id] = itemsMap.entries.map { it.key to it.value }.sortedBy { it.first }
                }
            }
            val plurals = pluralsMap.entries.map { it.key to it.value }.sortedBy { it.first }

            DataOutputStream(BufferedOutputStream(File(l10nDir, "$tag.l10n").outputStream())).use { d ->
                d.writeByte('V'.code)
                d.writeByte(1)
                d.writeShort(strings.size)
                if (strings.isNotEmpty()) {
                    var prev = strings[0].first
                    d.writeInt(prev)
                    val utf8s = ArrayList<ByteArray>(strings.size)
                    for ((id, text) in strings) {
                        val step = id - prev
                        require(step in 0..65535) { "String ID step out of range for $tag: $step" }
                        d.writeShort(step)
                        prev = id
                        utf8s += text.toByteArray(Charsets.UTF_8)
                    }
                    for (b in utf8s) {
                        require(b.size <= 65535) { "String too long for $tag: ${b.size}" }
                        d.writeShort(b.size)
                    }
                    for (b in utf8s) d.write(b)
                }
                d.writeShort(plurals.size)
                if (plurals.isNotEmpty()) {
                    var prev = plurals[0].first
                    d.writeInt(prev)
                    for ((id, _) in plurals) {
                        val step = id - prev
                        require(step in 0..65535) { "Plural ID step out of range for $tag: $step" }
                        d.writeShort(step)
                        prev = id
                    }
                    val allBytes = ArrayList<List<Pair<Int, ByteArray>>>(plurals.size)
                    for ((_, items) in plurals) {
                        d.writeByte(items.size)
                        allBytes += items.map { (code, text) -> code to text.toByteArray(Charsets.UTF_8) }
                    }
                    for (items in allBytes) {
                        for ((code, b) in items) {
                            require(b.size <= 65535) { "Plural string too long for $tag: ${b.size}" }
                            d.writeByte(code)
                            d.writeShort(b.size)
                        }
                    }
                    for (items in allBytes) for ((_, b) in items) d.write(b)
                }
            }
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
        versionCode = 43
        versionName = "0.37.3"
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

val filterL10nRes =
    tasks.register<FilterL10nResTask>("filterL10nRes") {
        srcResDir.set(file("src/main/res"))
        manifestFile.set(file("src/main/AndroidManifest.xml"))
        outputDir.set(layout.buildDirectory.dir("generated/l10n/res"))
    }

androidComponents {
    onVariants { variant ->
        val cap = variant.name.replaceFirstChar { it.uppercaseChar() }
        variant.sources.res?.addGeneratedSourceDirectory(filterL10nRes, FilterL10nResTask::outputDir)
        val compileL10n =
            tasks.register<CompileL10nAssetsTask>("compile${cap}L10nAssets") {
                srcResDir.set(file("src/main/res"))
                rTxtFile.set(
                    layout.buildDirectory.file("intermediates/runtime_symbol_list/${variant.name}/process${cap}Resources/R.txt"),
                )
                outputDir.set(layout.buildDirectory.dir("generated/l10n/assets/${variant.name}"))
                dependsOn("process${cap}Resources")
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
