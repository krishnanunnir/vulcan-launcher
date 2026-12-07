package dev.vulcanlauncher.home

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.BUILTIN_CARDS
import dev.vulcanlauncher.model.CARD_DATA_KEY
import dev.vulcanlauncher.model.CARD_MAX_SAVED
import dev.vulcanlauncher.model.CARD_PARAMS_KEY
import dev.vulcanlauncher.model.CARD_STATE_KEY
import dev.vulcanlauncher.model.CardKind
import dev.vulcanlauncher.model.CardParamType
import dev.vulcanlauncher.model.CardRefresh
import dev.vulcanlauncher.model.CardTemplate
import dev.vulcanlauncher.model.CardThemeVars
import dev.vulcanlauncher.model.DecodeResult
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.LocalCardEnv
import dev.vulcanlauncher.model.WORLD_TZ_PRESETS
import dev.vulcanlauncher.model.effectiveCardParams
import dev.vulcanlauncher.model.encodeCardLink
import dev.vulcanlauncher.model.evaluateDslCard
import dev.vulcanlauncher.model.htmlCardStateHash
import dev.vulcanlauncher.model.parseCardTemplate
import dev.vulcanlauncher.model.prepareHtmlCardDocument
import dev.vulcanlauncher.ui.Toggle
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.text
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Manages offline Vulcan Cards (built-in + user-imported `.html` snapshot cards and `.json` DSL cards), per-instance
 * parameter overrides, local device telemetry, and resumed-only minute tick updates. Zero INTERNET, zero extra APKs.
 */
class CardHost(private val a: MainActivity) {
    private val app: Context
        get() = a.applicationContext

    private var tickReceiver: BroadcastReceiver? = null

    /** Returns all available cards: user-imported cards first (so custom overrides win), then built-in starters. */
    fun allCards(): List<CardTemplate> {
        val custom = savedCards()
        val customIds = custom.mapTo(HashSet()) { it.id }
        return custom + BUILTIN_CARDS.filter { it.id !in customIds }
    }

    fun savedCards(): List<CardTemplate> {
        val raw = a.store.data.getString(CARD_DATA_KEY, null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<CardTemplate>(arr.length())
        for (i in 0 until minOf(arr.length(), CARD_MAX_SAVED)) {
            val src = arr.optString(i)
            val parsed = parseCardTemplate(src, builtIn = false)
            if (parsed is DecodeResult.Ok) out += parsed.value
        }
        return out
    }

    fun findCard(id: String): CardTemplate? = allCards().firstOrNull { it.id == id }

    /** Imports a `.html` card, `.json` DSL card, or `#c=` share link into `Store.data["cards"]`. */
    fun importCard(rawInput: String): DecodeResult<CardTemplate> {
        val parsed = parseCardTemplate(rawInput, builtIn = false)
        if (parsed !is DecodeResult.Ok) return parsed
        val card = parsed.value
        val existing = savedCards().filter { it.id != card.id }.take(CARD_MAX_SAVED - 1)
        val arr = JSONArray()
        arr.put(card.rawSource)
        for (c in existing) arr.put(c.rawSource)
        a.store.data.edit().putString(CARD_DATA_KEY, arr.toString()).apply()
        return parsed
    }

    fun deleteCard(id: String) {
        val remaining = savedCards().filter { it.id != id }
        val arr = JSONArray()
        for (c in remaining) arr.put(c.rawSource)
        a.store.data.edit().putString(CARD_DATA_KEY, arr.toString()).apply()
    }

    /** Per-placed-instance parameter overrides keyed by `item.shortcutId` (or `item.cls` if empty). */
    fun paramOverrides(instanceKey: String): Map<String, String> {
        val raw = a.store.data.getString(CARD_PARAMS_KEY, null) ?: return emptyMap()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        val obj = root.optJSONObject(instanceKey) ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = obj.optString(k)
        }
        return out
    }

    fun saveParamOverrides(instanceKey: String, overrides: Map<String, String>) {
        val raw = a.store.data.getString(CARD_PARAMS_KEY, null)
        val root = runCatching { if (raw != null) JSONObject(raw) else JSONObject() }.getOrElse { JSONObject() }
        val obj = JSONObject()
        for ((k, v) in overrides) obj.put(k, v)
        root.put(instanceKey, obj)
        a.store.data.edit().putString(CARD_PARAMS_KEY, root.toString()).apply()
    }

    fun removeParamOverrides(instanceKey: String) {
        val raw = a.store.data.getString(CARD_PARAMS_KEY, null) ?: return
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (root.has(instanceKey)) {
            root.remove(instanceKey)
            a.store.data.edit().putString(CARD_PARAMS_KEY, root.toString()).apply()
        }
    }

    fun readLocalEnv(): LocalCardEnv {
        val bat = runCatching { app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val level = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val batteryPct = if (level >= 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else 100
        val status = bat?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING
        val full = status == BatteryManager.BATTERY_STATUS_FULL
        val tempC = (bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 250) ?: 250) / 10f
        val volts = (bat?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 4200) ?: 4200) / 1000f

        val am = app.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(mi) }
        val totalRam = mi.totalMem.coerceAtLeast(1L)
        val usedRam = (totalRam - mi.availMem).coerceIn(0L, totalRam)
        val ramPct = ((usedRam * 100.0) / totalRam).roundToInt().coerceIn(0, 100)
        val ramUsedGb = (usedRam / 1_073_741_824.0).toFloat()
        val ramTotalGb = (totalRam / 1_073_741_824.0).toFloat()

        val stat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        val totalStorage = stat?.totalBytes?.coerceAtLeast(1L) ?: 1L
        val freeStorage = stat?.availableBytes?.coerceIn(0L, totalStorage) ?: 0L
        val storagePct = (((totalStorage - freeStorage) * 100.0) / totalStorage).roundToInt().coerceIn(0, 100)
        val storageFreeGb = (freeStorage / 1_000_000_000.0).toFloat()
        val storageTotalGb = (totalStorage / 1_000_000_000.0).toFloat()

        val uptimeSec = SystemClock.elapsedRealtime() / 1000L
        val days = uptimeSec / 86_400L
        val hours = (uptimeSec % 86_400L) / 3600L
        val mins = (uptimeSec % 3600L) / 60L
        val uptimeShort =
            when {
                days > 0 -> "${days}d ${hours}h"
                hours > 0 -> "${hours}h ${mins}m"
                else -> "${mins}m"
            }

        val stateObj = runCatching {
            JSONObject(a.store.data.getString(CARD_STATE_KEY, "{}") ?: "{}")
        }
            .getOrElse { JSONObject() }
        val counters = LinkedHashMap<String, Int>()
        stateObj.optJSONObject("counters")?.let { cObj ->
            val keys = cObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                counters[k] = cObj.optInt(k, 0)
            }
        }
        return LocalCardEnv(
            nowMs = System.currentTimeMillis(),
            batteryPct = batteryPct,
            batteryCharging = charging,
            batteryFull = full,
            batteryTempC = tempC,
            batteryVolts = volts,
            ramUsedGb = ramUsedGb,
            ramTotalGb = ramTotalGb,
            ramPct = ramPct,
            storageFreeGb = storageFreeGb,
            storageTotalGb = storageTotalGb,
            storagePct = storagePct,
            uptimeShort = uptimeShort,
            deviceModel = Build.MODEL ?: "Android",
            androidRelease = Build.VERSION.RELEASE ?: "",
            counters = counters,
        )
    }

    fun themeVars(surface: String): CardThemeVars {
        val floating = surface == "floating"
        val ink = if (floating) a.looks.color("labelColor") else a.m3.onSurface
        val muted = if (floating) ((ink and 0x00FFFFFF) or 0xCC000000.toInt()) else a.m3.onSurfaceVariant
        val track = if (floating) ((ink and 0x00FFFFFF) or 0x33000000) else a.m3.surfaceHigh
        return CardThemeVars(
            dark = a.night,
            surfaceHex = argbToCss(a.m3.surfaceContainer),
            inkHex = argbToCss(ink),
            mutedHex = argbToCss(muted),
            accentHex = argbToCss(a.m3.signalInk),
            trackHex = argbToCss(track),
            floating = floating,
        )
    }

    /** Executes an allow-listed local card tap action (`counter:`, `copy:`, `vulcan:`, `app:`). */
    fun runCardAction(action: String) {
        if (action.isEmpty()) return
        when {
            action.startsWith("copy:") -> {
                val txt = action.removePrefix("copy:")
                val cm = app.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("Vulcan Card", txt))
                a.toast(R.string.copied)
            }
            action.startsWith("vulcan:") -> {
                val cmd = action.removePrefix("vulcan:")
                if (cmd in setOf("search", "now", "settings", "notifications", "quicksettings")) {
                    a.homeMenus.perform(cmd)
                }
            }
            action.startsWith("counter:") -> {
                val parts = action.removePrefix("counter:").split(':')
                val key = parts.getOrNull(0).orEmpty()
                val op = parts.getOrNull(1).orEmpty()
                if (key.isEmpty()) return
                val stateObj = runCatching {
                    JSONObject(a.store.data.getString(CARD_STATE_KEY, "{}") ?: "{}")
                }
                    .getOrElse { JSONObject() }
                val counters = stateObj.optJSONObject("counters") ?: JSONObject().also { stateObj.put("counters", it) }
                val cur = counters.optInt(key, 0)
                val next =
                    when (op) {
                        "reset" -> 0
                        else -> (cur + (op.toIntOrNull() ?: 1)).coerceIn(0, 99_999)
                    }
                counters.put(key, next)
                a.store.data.edit().putString(CARD_STATE_KEY, stateObj.toString()).apply()
                a.refreshLocalCards()
            }
        }
    }

    /**
     * Registers `ACTION_TIME_TICK` strictly while Home is resumed AND at least one placed card needs minute updates.
     */
    fun onHomeResumed() {
        val placed = a.items.filter { it.isLocalCard }
        if (placed.isEmpty()) {
            unregisterTick()
            return
        }
        val needsTick = placed.any { item -> findCard(item.cls)?.refresh != CardRefresh.STATIC }
        if (needsTick && tickReceiver == null) {
            val rx =
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        if (!a.isDestroyed && a.resumed) a.refreshLocalCards()
                    }
                }
            runCatching {
                val filter = IntentFilter(Intent.ACTION_TIME_TICK)
                app.registerReceiver(rx, filter)
                tickReceiver = rx
            }
        } else if (!needsTick) {
            unregisterTick()
        }
    }

    fun onHomePaused() {
        unregisterTick()
    }

    fun destroy() {
        unregisterTick()
    }

    private fun unregisterTick() {
        tickReceiver?.let { runCatching { app.unregisterReceiver(it) } }
        tickReceiver = null
    }

    fun shareCardLink(template: CardTemplate) {
        val link = encodeCardLink(template.rawSource)
        if (link == null) {
            a.toast(R.string.cards_share_too_large)
            return
        }
        val cm = app.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(template.name, link))
        a.toast(R.string.cards_share_copied)
    }
}

private fun argbToCss(color: Int): String {
    val a = (color ushr 24) and 0xFF
    val r = (color ushr 16) and 0xFF
    val g = (color ushr 8) and 0xFF
    val b = color and 0xFF
    return if (a == 255) String.format("#%02X%02X%02X", r, g, b)
    else String.format("rgba(%d,%d,%d,%.2f)", r, g, b, a / 255f)
}

/**
 * Builds a placed Home-screen offline Vulcan Card (HTML Snapshot or Native 6-Block JSON DSL) inside [WidgetFrame] with
 * matching `5dp` outer gutter and `Card` / `Translucent` / `Floating` surfaces. Never returns null.
 */
fun MainActivity.homeLocalCardView(item: Item): View {
    val surface = item.surface.ifEmpty { "card" }
    val compact = item.h <= sub
    val snug = !compact && item.h <= 2 * sub
    val template = cards.findCard(item.cls)
    val instanceKey = item.shortcutId.ifEmpty { item.cls }
    val inset = (5 * dp).toInt()

    val container =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background =
                when (surface) {
                    "floating" -> null
                    "tint" ->
                        rounded(
                            (m3.surfaceContainer and 0x00FFFFFF) or 0xB0000000.toInt(),
                            22 * dp,
                            (m3.outlineVariant and 0x00FFFFFF) or 0x99000000.toInt(),
                            dp,
                        )
                    else ->
                        rounded(
                            m3.surfaceContainer,
                            22 * dp,
                            (m3.outlineVariant and 0x00FFFFFF) or 0x55000000,
                            dp,
                        )
                }
            clipToOutline = surface != "floating"
        }

    if (template == null) {
        val pad = (14 * dp).toInt()
        container.setPadding(pad, pad, pad, pad)
        container.addView(
            text(item.label.ifEmpty { item.cls }, 14f, m3.onSurface, medium = true).apply { maxLines = 1 },
        )
        container.addView(text(getString(R.string.cards_missing), 12f, m3.onSurfaceVariant))
    } else {
        val env = cards.readLocalEnv()
        val overrides = cards.paramOverrides(instanceKey)
        when (template.kind) {
            CardKind.DSL -> {
                val padH = ((if (compact) 14 else 16) * dp).toInt()
                val padV = ((if (compact || snug) 9 else 14) * dp).toInt()
                container.setPadding(padH, padV, padH, padV)
                val payload = evaluateDslCard(template, env, overrides)
                if (payload != null) {
                    val ec =
                        CachedExtCard(
                            "vulcan.card",
                            template.id,
                            template.name,
                            payload,
                            night,
                            null,
                            emptyMap(),
                            emptyMap(),
                        )
                    val body =
                        buildExtCardBody(
                            ec,
                            surface = surface,
                            compact = compact,
                            snug = snug,
                            showSubtitle = !compact && !snug,
                            onInlineRefresh = { refreshLocalCards() },
                        )
                    container.addView(body, LinearLayout.LayoutParams(-1, -2))
                }
            }
            CardKind.HTML -> {
                val theme = cards.themeVars(surface)
                val stateHash = htmlCardStateHash(template, env, overrides, theme)
                val estW =
                    ((resources.displayMetrics.widthPixels * item.w) / maxOf(1, looks.cols * sub) - inset * 2).coerceIn(
                        120,
                        1200,
                    )
                val estH =
                    (((resources.displayMetrics.heightPixels * 0.65f) * item.h) / maxOf(1, looks.rows * sub) -
                            inset * 2)
                        .roundToInt()
                        .coerceIn(80, 1200)
                val key = WebCardRenderer.cacheKey(instanceKey, estW, estH, stateHash)
                val img =
                    ImageView(this).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        contentDescription = template.name
                    }
                val cached = WebCardRenderer.getCached(this, key)
                if (cached != null) {
                    img.setImageBitmap(cached)
                    container.addView(img, LinearLayout.LayoutParams(-1, -1))
                } else {
                    val stale = WebCardRenderer.getStaleFallback(this, instanceKey, estW, estH)
                    if (stale != null) {
                        img.setImageBitmap(stale)
                        container.addView(img, LinearLayout.LayoutParams(-1, -1))
                    } else {
                        val placeholder =
                            text(
                                    getString(R.string.cards_rendering),
                                    12f,
                                    if (surface == "floating") looks.color("labelColor") else m3.onSurfaceVariant,
                                )
                                .apply {
                                    gravity = Gravity.CENTER
                                }
                        container.addView(placeholder, LinearLayout.LayoutParams(-1, -1))
                    }
                    val htmlDoc = prepareHtmlCardDocument(template, env, overrides, theme)
                    WebCardRenderer.render(this, key, htmlDoc, estW, estH) { bmp ->
                        if (bmp != null && !isDestroyed) {
                            container.removeAllViews()
                            img.setImageBitmap(bmp)
                            container.addView(img, LinearLayout.LayoutParams(-1, -1))
                        }
                    }
                }
            }
        }
        if (template.tapAction.isNotEmpty()) {
            container.setOnClickListener { cards.runCardAction(template.tapAction) }
        }
    }

    return WidgetFrame(this).apply {
        addView(
            container,
            FrameLayout.LayoutParams(-1, -1).apply {
                setMargins(inset, inset, inset, inset)
            },
        )
    }
}

/** Re-renders placed offline Vulcan Cards on Home. */
fun MainActivity.refreshLocalCards() {
    if (items.any { it.isLocalCard }) render()
}

/** Auto-generated native M3 sheet for editing a placed Vulcan Card's declared `params` (zero WYSIWYG bloat). */
fun MainActivity.editLocalCardParams(item: Item) {
    val template = cards.findCard(item.cls) ?: return
    if (template.params.isEmpty()) return
    val instanceKey = item.shortcutId.ifEmpty { item.cls }
    val current = effectiveCardParams(template, cards.paramOverrides(instanceKey)).toMutableMap()
    val pad = (16 * dp).toInt()
    val body =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, (8 * dp).toInt())
        }
    val readers = ArrayList<() -> Unit>()

    for (p in template.params) {
        val value = current[p.key] ?: p.defaultValue
        when (p.type) {
            CardParamType.TOGGLE -> {
                val toggle = Toggle(this, value.equals("true", ignoreCase = true))
                body.addView(
                    listItem(null, p.label, null, trailing = toggle) {
                        toggle.checked = !toggle.checked
                        current[p.key] = toggle.checked.toString()
                    },
                )
            }
            CardParamType.TZ -> {
                val curPreset =
                    WORLD_TZ_PRESETS.firstOrNull { it.tzId == value || it.code.equals(value, true) }
                        ?: WORLD_TZ_PRESETS.first()
                var chosen = curPreset.tzId
                lateinit var row: View
                row =
                    listItem(null, p.label, curPreset.label) {
                        val labels = WORLD_TZ_PRESETS.map { it.label }.toTypedArray()
                        val idx = WORLD_TZ_PRESETS.indexOfFirst { it.tzId == chosen }.coerceAtLeast(0)
                        sheet()
                            .setTitle(p.label)
                            .setSingleChoiceItems(labels, idx) { d, which ->
                                d.dismiss()
                                val sel = WORLD_TZ_PRESETS[which]
                                chosen = sel.tzId
                                current[p.key] = chosen
                                // Update summary label in place.
                                (row as? LinearLayout)?.let {
                                    for (c in 0 until it.childCount) {
                                        val col = it.getChildAt(c) as? LinearLayout ?: continue
                                        if (col.childCount >= 2) {
                                            (col.getChildAt(1) as? android.widget.TextView)?.text = sel.label
                                        }
                                    }
                                }
                            }
                            .show()
                    }
                body.addView(row)
            }
            CardParamType.CHOICE -> {
                val opts = p.options.ifEmpty { listOf(value) }
                var chosen = value.ifEmpty { opts.first() }
                lateinit var row: View
                row =
                    listItem(null, p.label, chosen) {
                        val idx = opts.indexOf(chosen).coerceAtLeast(0)
                        sheet()
                            .setTitle(p.label)
                            .setSingleChoiceItems(opts.toTypedArray(), idx) { d, which ->
                                d.dismiss()
                                chosen = opts[which]
                                current[p.key] = chosen
                                (row as? LinearLayout)?.let {
                                    for (c in 0 until it.childCount) {
                                        val col = it.getChildAt(c) as? LinearLayout ?: continue
                                        if (col.childCount >= 2) {
                                            (col.getChildAt(1) as? android.widget.TextView)?.text = chosen
                                        }
                                    }
                                }
                            }
                            .show()
                    }
                body.addView(row)
            }
            CardParamType.TEXT,
            CardParamType.DATE,
            CardParamType.INT -> {
                body.addView(
                    text(p.label, 12f, m3.onSurfaceVariant, medium = true).apply {
                        setPadding((4 * dp).toInt(), (8 * dp).toInt(), 0, (4 * dp).toInt())
                    },
                )
                val edit =
                    EditText(this).apply {
                        setText(value)
                        setSingleLine()
                        setTextColor(m3.onSurface)
                        setHintTextColor(m3.onSurfaceVariant)
                        inputType =
                            when (p.type) {
                                CardParamType.INT -> InputType.TYPE_CLASS_NUMBER
                                else -> InputType.TYPE_CLASS_TEXT
                            }
                    }
                readers += {
                    val raw = edit.text.toString().trim()
                    current[p.key] =
                        if (p.type == CardParamType.INT) {
                            (raw.toIntOrNull()?.coerceIn(p.min, p.max) ?: p.defaultValue.toIntOrNull() ?: p.min)
                                .toString()
                        } else raw
                }
                body.addView(edit, LinearLayout.LayoutParams(-1, -2))
            }
        }
    }

    sheet()
        .setTitle(template.name)
        .setView(ScrollView(this).apply { addView(body) })
        .setPositiveButton(R.string.ok) { _, _ ->
            readers.forEach { it() }
            cards.saveParamOverrides(instanceKey, current)
            refreshLocalCards()
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}
