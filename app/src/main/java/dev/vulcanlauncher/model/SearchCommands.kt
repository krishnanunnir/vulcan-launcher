package dev.vulcanlauncher.model

import java.net.URLEncoder
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Store.data key holding custom searchable URI deep links & exported Activity commands as JSON. */
const val SEARCH_COMMANDS_KEY = "searchCommands"

/** Kind of target launched by a user-defined [SearchCommand]. */
enum class CommandKind(val key: String) {
    URI("uri"),
    ACTIVITY("activity");

    companion object {
        fun of(v: String?): CommandKind = entries.firstOrNull { it.key == v } ?: URI
    }
}

/**
 * A user-defined searchable command: either a custom URI deep link (optionally containing `%s` for a typed argument,
 * such as `obsidian://search?query=%s` or `mailto:%s`) or an exported app Activity (`pkg/cls`).
 */
data class SearchCommand(
    val id: String,
    val name: String,
    val kind: CommandKind,
    val target: String,
    val aliases: List<String> = emptyList(),
)

/** Ranked match of [command] against a user search query, with optional extracted [argument] for `%s` templates. */
data class CommandMatch(val command: SearchCommand, val argument: String, val score: Int)

private val BLOCKED_SCHEMES = setOf("javascript", "file", "content", "data", "intent", "android-app", "blob", "about")
private val URI_SCHEME_RE = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):(.*)$")
private val PKG_RE = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
private val CLS_RE = Regex("^\\.?[a-zA-Z_][a-zA-Z0-9_.$]*$")

/**
 * Validates and normalizes a command [target] for [kind]. Returns null if the target is malformed, uses a blocked
 * scheme (`javascript:`, `file:`, `content:`, `data:`, `intent:`, `android-app:`, `blob:`, `about:`), or targets
 * [selfPackage] directly.
 */
fun validateCommandTarget(kind: CommandKind, raw: String, selfPackage: String = ""): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > 512) return null
    if (trimmed.any { it.isISOControl() }) return null
    return when (kind) {
        CommandKind.URI -> {
            if (trimmed.any(Char::isWhitespace)) return null
            val m = URI_SCHEME_RE.matchEntire(trimmed) ?: return null
            val scheme = m.groupValues[1].lowercase(Locale.ROOT)
            val rest = m.groupValues[2]
            if (scheme in BLOCKED_SCHEMES || rest.isEmpty()) return null
            "$scheme:$rest"
        }
        CommandKind.ACTIVITY -> {
            val slash = trimmed.indexOf('/')
            if (slash <= 0 || slash >= trimmed.lastIndex || trimmed.indexOf('/', slash + 1) >= 0) return null
            val pkg = trimmed.substring(0, slash)
            val rawCls = trimmed.substring(slash + 1)
            if (!PKG_RE.matches(pkg) || !CLS_RE.matches(rawCls)) return null
            if (selfPackage.isNotEmpty() && pkg == selfPackage) return null
            val cls = if (rawCls.startsWith(".")) "$pkg$rawCls" else rawCls
            "$pkg/$cls"
        }
    }
}

/** Splits a validated `pkg/cls` activity target into `(packageName, className)`, or null if invalid. */
fun parseActivityTarget(target: String, selfPackage: String = ""): Pair<String, String>? {
    val clean = validateCommandTarget(CommandKind.ACTIVITY, target, selfPackage) ?: return null
    val slash = clean.indexOf('/')
    return clean.substring(0, slash) to clean.substring(slash + 1)
}

/** Whether [target] accepts a typed argument via `%s`. */
fun SearchCommand.takesArgument(): Boolean = kind == CommandKind.URI && "%s" in target

/** Substitutes [argument] into a URI [template] containing `%s` using percent-encoding (`%20` for spaces). */
fun resolveCommandUri(template: String, argument: String): String {
    if ("%s" !in template) return template
    val encoded = URLEncoder.encode(argument.trim(), "UTF-8").replace("+", "%20")
    return template.replace("%s", encoded)
}

/** Normalizes comma- or space-separated aliases into clean lowercase tokens. */
fun parseCommandAliases(raw: String): List<String> =
    raw.split(',', ';', ' ')
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() && it.length <= 24 }
        .distinct()
        .take(6)

/**
 * Matches [commands] against [rawQuery]:
 * 1. Prefix alias + argument (`ob meeting notes` → alias `ob`, argument `meeting notes`).
 * 2. Suffix alias + argument when [suffixAliases] is true (`meeting notes ob`).
 * 3. Exact alias match (`ob`) or fuzzy name/alias match (`obsidian`).
 */
fun matchCustomCommands(
    commands: List<SearchCommand>,
    rawQuery: String,
    suffixAliases: Boolean = false,
): List<CommandMatch> {
    val trimmed = rawQuery.trim()
    if (trimmed.isEmpty() || commands.isEmpty()) return emptyList()
    val lower = trimmed.lowercase(Locale.ROOT)
    val firstSpace = trimmed.indexOf(' ')
    val lastSpace = trimmed.lastIndexOf(' ')
    val prefixWord = if (firstSpace > 0) lower.substring(0, firstSpace) else null
    val prefixRest = if (firstSpace > 0) trimmed.substring(firstSpace + 1).trim() else ""
    val suffixWord = if (suffixAliases && lastSpace > 0) lower.substring(lastSpace + 1) else null
    val suffixRest = if (suffixAliases && lastSpace > 0) trimmed.substring(0, lastSpace).trim() else ""

    val out = ArrayList<CommandMatch>()
    for (cmd in commands) {
        val normAliases = cmd.aliases.map { it.lowercase(Locale.ROOT) }
        val match =
            when {
                prefixWord != null && prefixWord in normAliases && prefixRest.isNotEmpty() ->
                    CommandMatch(cmd, prefixRest, 100)
                suffixWord != null && suffixWord in normAliases && suffixRest.isNotEmpty() ->
                    CommandMatch(cmd, suffixRest, 95)
                lower in normAliases -> CommandMatch(cmd, "", 90)
                trimmed.length >= 2 -> {
                    val nameScore = matchScore(cmd.name, trimmed)
                    val aliasScore = normAliases.maxOfOrNull { matchScore(it, trimmed) } ?: 0
                    val best = maxOf(nameScore, aliasScore)
                    if (best > 0) CommandMatch(cmd, "", best * 10) else null
                }
                else -> null
            }
        if (match != null) out += match
    }
    return out.sortedWith(
        compareByDescending<CommandMatch> { it.score }.thenBy { it.command.name.lowercase(Locale.ROOT) },
    )
}

/** Encodes custom commands into compact JSON for [SEARCH_COMMANDS_KEY]. */
fun commandsToJson(commands: List<SearchCommand>): String =
    JSONArray()
        .apply {
            for (c in commands.take(100)) {
                val target = validateCommandTarget(c.kind, c.target) ?: continue
                put(
                    JSONObject()
                        .put("id", c.id)
                        .put("name", c.name.trim().take(80))
                        .put("kind", c.kind.key)
                        .put("target", target)
                        .put("aliases", JSONArray(c.aliases.take(6))),
                )
            }
        }
        .toString()

/** Decodes [raw] JSON into validated [SearchCommand] entries; ignores corrupt or unsafe items safely. */
fun commandsFromJson(raw: String?): List<SearchCommand> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<SearchCommand>()
            for (i in 0 until minOf(arr.length(), 100)) {
                val o = arr.optJSONObject(i) ?: continue
                val kind = CommandKind.of(o.optString("kind", "uri"))
                val target = validateCommandTarget(kind, o.optString("target", "")) ?: continue
                val name = o.optString("name", "").trim().take(80)
                if (name.isEmpty()) continue
                val id = o.optString("id", "").trim().ifEmpty { "cmd_$i" }
                val aliasArr = o.optJSONArray("aliases")
                val aliases =
                    if (aliasArr != null) {
                        (0 until minOf(aliasArr.length(), 6))
                            .mapNotNull { idx -> (aliasArr.opt(idx) as? String)?.trim()?.lowercase(Locale.ROOT) }
                            .filter { it.isNotEmpty() && it.length <= 24 }
                            .distinct()
                    } else emptyList()
                out += SearchCommand(id, name, kind, target, aliases)
            }
            out
        }
        .getOrDefault(emptyList())
}
