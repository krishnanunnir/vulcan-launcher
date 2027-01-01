package dev.vulcanlauncher.settings

import android.app.AlertDialog
import android.content.ComponentName
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.applyChoice
import dev.vulcanlauncher.icons.CORNER_STYLES
import dev.vulcanlauncher.icons.IconPack
import dev.vulcanlauncher.icons.SHAPES
import dev.vulcanlauncher.icons.customCorners
import dev.vulcanlauncher.icons.customShape
import dev.vulcanlauncher.icons.iconPacks
import dev.vulcanlauncher.icons.loadIconPack
import dev.vulcanlauncher.icons.maskDrawsShape
import dev.vulcanlauncher.icons.shapePath
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.Choice
import dev.vulcanlauncher.model.LOOK
import dev.vulcanlauncher.model.NIGHT_MODES
import dev.vulcanlauncher.model.choiceName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.model.chunks
import dev.vulcanlauncher.model.isSchedule
import dev.vulcanlauncher.model.nightMode
import dev.vulcanlauncher.model.scheduleMinutes
import dev.vulcanlauncher.model.scheduleName
import dev.vulcanlauncher.model.scheduleTime
import dev.vulcanlauncher.model.withoutCustomIcons
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.showPage
import dev.vulcanlauncher.ui.contrast
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.legend
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.well
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Consolidated Look & feel rows & interactive pickers (docs/SETTINGS-PATTERNS.md).
 *
 * - [lookIconPackRow] / [iconPackPage]: dedicated Icon pack subpage (`iconPack+themedIcons+autogen`) with uniform
 *   5-icon wallpaper preview cards for System icons, System themed (Android 13+), and every installed icon pack loaded
 *   off the main thread.
 * - [lookIconShapeRow]: 2-tab fixed-height [sheetTabDeck] (`shape+reshape+normalize+iconShadow+legacyIcons`) showing a
 *   live Adaptive / Unthemed / Pack-styled wallpaper preview above all 15 shape silhouettes and Legacy & shadow
 *   controls.
 * - [lookNightModeRow]: staged 0-tab sheet (`nightMode+nightStart+nightEnd`) with Day/Night mini-cards, 24h timeline
 *   bar, 5 icon mode cards, and locale-formatted schedule hour sliders.
 * - [lookAppAnimRow]: 0-tab visual radio sheet (`launchAnim`) with drawn motion diagrams and live mini-stage replay.
 */
const val ICON_PACK_PAGE = "IconPack"

private val PACK_LOADER =
    java.util.concurrent
        .ThreadPoolExecutor(
            1,
            1,
            10L,
            java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
        ) { r ->
            Thread(r, "vulcan-pack-preview").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
        .apply { allowCoreThreadTimeOut(true) }
private val MAIN_HANDLER = Handler(Looper.getMainLooper())

@Volatile private var iconPacksCache: List<Pair<String, String>>? = null

private val SYSTEM_SWATCH_COLORS =
    intArrayOf(0xFF2F6CE5.toInt(), 0xFF4E8F3A.toInt(), 0xFFE8721C.toInt(), 0xFF7C5CE0.toInt())

private val LAUNCH_ANIM_INFO =
    mapOf(
        "system" to R.string.launchAnim_system_info,
        "zoom" to R.string.launchAnim_zoom_info,
        "reveal" to R.string.launchAnim_reveal_info,
        "circle" to R.string.launchAnim_circle_info,
        "fade" to R.string.launchAnim_fade_info,
        "slideUp" to R.string.launchAnim_slideup_info,
        "slideLeft" to R.string.launchAnim_slideleft_info,
        "none" to R.string.launchAnim_none_info,
    )

private fun SettingsActivity.lookChoiceLabel(c: Choice, value: String): String {
    if (customCorners(value) != null) return getString(R.string.shape_custom)
    if (c.isSchedule)
        scheduleName(value)?.let {
            return it
        }
    val i = c.values.indexOf(value).coerceAtLeast(0)
    return choiceName(c, i)
}

private fun SettingsActivity.systemThemePair(): Pair<Int, Int> {
    if (Build.VERSION.SDK_INT >= 33) {
        val night =
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return if (night) {
            getColor(android.R.color.system_neutral1_800) to getColor(android.R.color.system_accent1_100)
        } else {
            getColor(android.R.color.system_accent1_100) to getColor(android.R.color.system_neutral2_700)
        }
    }
    return 0xFFD2E3EC.toInt() to 0xFF223642.toInt()
}

private fun SettingsActivity.iconPackSettingChoice(packs: List<Pair<String, String>>): Choice =
    Choice(
        LOOK,
        "iconPack",
        R.string.set_iconPack,
        "",
        listOf("") + packs.map { it.first },
        shown = listOf(getString(R.string.iconPack_system)) + packs.map { it.second },
    )

// ---- 1. Icon pack (iconPack + themedIcons + autogen) ----

private class SampleApp(val app: App, val label: String, val raw: Drawable, val hasMonochrome: Boolean)

private fun SettingsActivity.collectSampleApps(limit: Int = 5): List<SampleApp> {
    val candidates =
        home.repo.apps.values
            .filter { !home.repo.spaces.isWork(it) }
            .sortedBy { home.repo.label(it).lowercase() }
            .take(40)
    val pm = packageManager
    val loaded = candidates.mapNotNull { app ->
        val raw =
            runCatching { pm.getActivityIcon(ComponentName(app.pkg, app.cls)) }.getOrNull() ?: return@mapNotNull null
        val hasMono = Build.VERSION.SDK_INT >= 33 && (raw as? AdaptiveIconDrawable)?.monochrome != null
        SampleApp(app, home.repo.label(app), raw, hasMono)
    }
    val ordered = loaded.sortedByDescending { it.hasMonochrome }
    return ordered.take(limit)
}

/** Renders [drawable] once into a small [sizePx]-square bitmap, catching pack errors and OOM (#291). */
private fun SettingsActivity.flattenPreview(drawable: Drawable?, sizePx: Int): Drawable? {
    if (drawable == null || sizePx <= 0) return null
    return try {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        try {
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(Canvas(bmp))
            android.graphics.drawable.BitmapDrawable(resources, bmp)
        } catch (_: Throwable) {
            bmp.recycle()
            null
        }
    } catch (_: Throwable) {
        null
    }
}

private fun SettingsActivity.clippedDrawableView(
    drawable: Drawable?,
    shape: String,
    sizeDp: Float,
    fallbackColor: Int = 0xFF3E4E5E.toInt(),
): ImageView =
    ImageView(this).apply {
        val px = (sizeDp * dp).roundToInt()
        // Never pass Vulcan's resources to a third-party icon pack's ConstantState.newDrawable(resources), which can
        // throw Resources.NotFoundException for vector/adaptive pack drawables (#291).
        val copy =
            if (drawable is android.graphics.drawable.BitmapDrawable) {
                drawable.constantState?.newDrawable(resources)?.mutate() ?: drawable
            } else {
                try {
                    drawable?.constantState?.newDrawable()?.mutate() ?: drawable
                } catch (_: Throwable) {
                    drawable
                }
            }
        setImageDrawable(
            canvasDrawable(sizeDp, sizeDp) { canvas, w, h ->
                val rect = Rect(0, 0, w.roundToInt(), h.roundToInt())
                val path = shapePath(shape, rect)
                canvas.save()
                canvas.clipPath(path)
                if (copy != null) {
                    try {
                        copy.setBounds(0, 0, w.roundToInt(), h.roundToInt())
                        copy.draw(canvas)
                    } catch (_: Throwable) {
                        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fallbackColor }
                        canvas.drawRect(0f, 0f, w, h, p)
                    }
                } else {
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fallbackColor }
                    canvas.drawRect(0f, 0f, w, h, p)
                }
                canvas.restore()
                val ring =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 0.7f * dp
                        color = withAlpha(Color.WHITE, 0x2A)
                    }
                canvas.drawPath(path, ring)
            },
        )
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(px, px)
    }

private fun SettingsActivity.themedVariant(raw: Drawable): Drawable {
    if (Build.VERSION.SDK_INT >= 33 && raw is AdaptiveIconDrawable) {
        val mono = raw.monochrome
        if (mono != null) {
            val (bg, fg) = systemThemePair()
            // Never pass Vulcan's Resources to another app's monochrome drawable (#291).
            val copy = runCatching { mono.constantState?.newDrawable()?.mutate() }.getOrNull() ?: mono.mutate()
            copy.setTint(fg)
            return AdaptiveIconDrawable(ColorDrawable(bg), copy)
        }
    }
    return raw
}

private fun SettingsActivity.autogenPreview(pack: IconPack, raw: Drawable, pkg: String, sizePx: Int): Drawable {
    fun pick(list: List<String>) = if (list.isEmpty()) null else pack.drawable(list[abs(pkg.hashCode() % list.size)])
    val back = pick(pack.back)
    val mask = pick(pack.masks)
    val upon = pick(pack.upons)
    if (back == null && mask == null && upon == null) return raw
    return try {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val inner = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(bmp)
            back?.let {
                it.setBounds(0, 0, sizePx, sizePx)
                it.draw(c)
            }
            val ic = Canvas(inner)
            val pad = ((1f - pack.scale.coerceIn(0.3f, 1f)) * sizePx / 2f).toInt()
            val copy = runCatching { raw.constantState?.newDrawable()?.mutate() }.getOrNull() ?: raw
            copy.setBounds(pad, pad, sizePx - pad, sizePx - pad)
            copy.draw(ic)
            mask?.let { m ->
                val maskBmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                try {
                    m.setBounds(0, 0, sizePx, sizePx)
                    m.draw(Canvas(maskBmp))
                    val mode = if (maskDrawsShape(maskBmp)) PorterDuff.Mode.DST_IN else PorterDuff.Mode.DST_OUT
                    ic.drawBitmap(
                        maskBmp,
                        0f,
                        0f,
                        Paint().apply { xfermode = PorterDuffXfermode(mode) },
                    )
                } finally {
                    maskBmp.recycle()
                }
            }
            c.drawBitmap(inner, 0f, 0f, null)
            upon?.let {
                it.setBounds(0, 0, sizePx, sizePx)
                it.draw(c)
            }
            android.graphics.drawable.BitmapDrawable(resources, bmp)
        } catch (_: Throwable) {
            bmp.recycle()
            raw
        } finally {
            inner.recycle()
        }
    } catch (_: Throwable) {
        raw
    }
}

private fun SettingsActivity.iconPackThumbDrawable(
    activePkg: String,
    themed: Boolean,
    activeIcon: Drawable? = null,
): Drawable {
    val icon =
        activeIcon
            ?: if (activePkg.isNotEmpty()) runCatching { packageManager.getApplicationIcon(activePkg) }.getOrNull()
            else null
    val (bgThemed, fgThemed) = systemThemePair()
    return canvasDrawable(44f, 32f) { canvas, w, h ->
        if (icon != null) {
            val side = (minOf(w, h) * 0.82f).roundToInt()
            val l = ((w - side) / 2f).roundToInt()
            val t = ((h - side) / 2f).roundToInt()
            icon.setBounds(l, t, l + side, t + side)
            icon.draw(canvas)
            return@canvasDrawable
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val cell = minOf(w, h) * 0.36f
        val gap = 3f * dp
        val startX = (w - cell * 2 - gap) / 2f
        val startY = (h - cell * 2 - gap) / 2f
        val rad = cell * 0.30f
        for (idx in 0 until 4) {
            val cx = startX + (idx % 2) * (cell + gap)
            val cy = startY + (idx / 2) * (cell + gap)
            p.color = if (themed) bgThemed else SYSTEM_SWATCH_COLORS[idx]
            canvas.drawRoundRect(cx, cy, cx + cell, cy + cell, rad, rad, p)
            if (themed) {
                p.color = fgThemed
                canvas.drawCircle(cx + cell / 2f, cy + cell / 2f, cell * 0.22f, p)
            }
        }
    }
}

internal fun SettingsActivity.lookIconPackRow(): View {
    val activePkg = looks.iconPack
    val nightPkg = looks.nightIconPack
    val themed = looks.on("themedIcons") && Build.VERSION.SDK_INT >= 33
    val autogen = looks.on("autogen")
    fun summaryFor(packLabel: String?, nightLabel: String?): String {
        val base =
            when {
                activePkg.isNotEmpty() && packLabel != null ->
                    if (autogen) "$packLabel · ${getString(R.string.iconPack_autogen_short)}" else packLabel
                themed -> getString(R.string.iconPack_themed)
                else -> getString(R.string.iconPack_system)
            }
        return if (nightPkg.isNotEmpty() && nightLabel != null) {
            "$base · ${getString(R.string.nightIconPack_short, nightLabel)}"
        } else base
    }
    val cachedLabel = iconPacksCache?.firstOrNull { it.first == activePkg }?.second
    val cachedNightLabel = iconPacksCache?.firstOrNull { it.first == nightPkg }?.second
    // No PackageManager/Alloy I/O on the UI thread: draw the swatch first, then swap in the active pack icon.
    val row =
        thumbRow(
            getString(R.string.set_iconPack),
            summaryFor(cachedLabel, cachedNightLabel),
            iconPackThumbDrawable("", activePkg.isEmpty() && themed),
        ) {
            showPage(ICON_PACK_PAGE)
        }
    val summaryView = ((row as? LinearLayout)?.getChildAt(0) as? LinearLayout)?.getChildAt(1) as? TextView
    val thumbView = ((row as? LinearLayout)?.getChildAt(1) as? FrameLayout)?.getChildAt(0) as? ImageView
    val appCtx = applicationContext
    val actRef = WeakReference(this)
    PACK_LOADER.execute {
        val packs = runCatching { iconPacks(appCtx) }.getOrDefault(emptyList())
        iconPacksCache = packs
        val label = packs.firstOrNull { it.first == activePkg }?.second
        val nightLabel = packs.firstOrNull { it.first == nightPkg }?.second
        val activeIcon =
            if (activePkg.isNotEmpty() && label != null)
                runCatching { appCtx.packageManager.getApplicationIcon(activePkg) }.getOrNull()
            else null
        MAIN_HANDLER.post {
            val ui = actRef.get() ?: return@post
            if (ui.isDestroyed || !row.isAttachedToWindow) return@post
            val base =
                when {
                    activePkg.isNotEmpty() && label != null ->
                        if (autogen) "$label · ${ui.getString(R.string.iconPack_autogen_short)}" else label
                    themed -> ui.getString(R.string.iconPack_themed)
                    else -> ui.getString(R.string.iconPack_system)
                }
            summaryView?.text =
                if (nightPkg.isNotEmpty() && nightLabel != null) {
                    "$base · ${ui.getString(R.string.nightIconPack_short, nightLabel)}"
                } else base
            if (label != null && activeIcon != null && thumbView != null) {
                thumbView.setImageDrawable(ui.iconPackThumbDrawable(activePkg, false, activeIcon))
            }
        }
    }
    return row
}

/** Dedicated Icon pack subpage pushed from Look & feel: spacious 5-icon preview cards + clean Pack options panel. */
fun SettingsActivity.iconPackPage(list: LinearLayout) {
    var installedPacks = iconPacksCache ?: emptyList()
    var packChoice = iconPackSettingChoice(installedPacks)
    val themedChoice = choiceOf("themedIcons")!!
    val autogenChoice = choiceOf("autogen")!!
    val shape = looks.str("shape")
    val iconPx = (44 * dp).roundToInt()

    var samples: List<SampleApp> = emptyList()
    var selectedPkg = looks.iconPack
    var nightPkg = looks.nightIconPack
    var themedOn = looks.on("themedIcons") && Build.VERSION.SDK_INT >= 33
    var autogenOn = looks.on("autogen")

    // Store only tiny flattened preview bitmaps per pack, never full IconPack maps/AssetManagers, so scrolling through
    // dozens of installed icon packs never hits OOM (#291).
    val previewCache = LinkedHashMap<String, List<Pair<Drawable?, String>>>()
    val loadGen = AtomicInteger(0)
    val host = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    list.addView(host, LinearLayout.LayoutParams(-1, -2))

    val hMargin = (16 * dp).roundToInt()
    val cardGap = (10 * dp).roundToInt()
    val builtinHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val packHolders = LinkedHashMap<String, FrameLayout>()
    val optionsHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val installedSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    fun radioIndicator(selected: Boolean): View =
        View(this).apply {
            background =
                canvasDrawable(20f, 20f) { c, w, h ->
                    val p = Paint(Paint.ANTI_ALIAS_FLAG)
                    val r = minOf(w, h) / 2f - 1.5f * dp
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 2f * dp
                    p.color = if (selected) m3.on else m3.outline
                    c.drawCircle(w / 2f, h / 2f, r, p)
                    if (selected) {
                        p.style = Paint.Style.FILL
                        p.color = m3.on
                        c.drawCircle(w / 2f, h / 2f, r * 0.52f, p)
                    }
                }
            layoutParams =
                LinearLayout.LayoutParams((20 * dp).roundToInt(), (20 * dp).roundToInt()).apply {
                    marginEnd = (12 * dp).roundToInt()
                }
        }

    fun packCard(
        title: String,
        subtitle: String,
        active: Boolean,
        icons: List<Pair<Drawable?, String>>,
        highlightLastAsUncovered: Boolean,
        onTap: () -> Unit,
    ): View {
        val bg =
            if (active) rounded(m3.raised, 18 * dp, m3.onSurface, 2f * dp)
            else if (m3.housing) housingFace(m3.surfaceContainer, 18 * dp)
            else rounded(m3.surfaceContainer, 18 * dp, m3.outlineVariant, dp)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (12 * dp).roundToInt()
            setPadding(pad, pad, pad, pad)
            background = pressable(bg, 18 * dp)
            radioAccessibility(active)
            contentDescription = "$title, $subtitle"
            setOnClickListener {
                tick()
                onTap()
            }

            // Header row: radio + title/sub + pill tag
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(radioIndicator(active))
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(
                                text(title, 15.5f, m3.onSurface, medium = active).apply {
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                },
                            )
                            addView(
                                text(subtitle, 12.5f, m3.onSurfaceVariant).apply {
                                    maxLines = 2
                                    ellipsize = TextUtils.TruncateAt.END
                                },
                            )
                        },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                },
            )

            // 5-icon spacious wallpaper preview strip
            val wall =
                LinearLayout(context).apply {
                    background =
                        GradientDrawable(
                                GradientDrawable.Orientation.TL_BR,
                                intArrayOf(0xFF33404E.toInt(), 0xFF242E38.toInt(), 0xFF1E232B.toInt()),
                            )
                            .apply { cornerRadius = 14 * dp }
                    setPadding(
                        (8 * dp).roundToInt(),
                        (10 * dp).roundToInt(),
                        (8 * dp).roundToInt(),
                        (8 * dp).roundToInt(),
                    )
                    isBaselineAligned = false
                    icons.take(5).forEachIndexed { idx, (drawable, label) ->
                        val isUnc = highlightLastAsUncovered && idx == icons.lastIndex
                        addView(
                            LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.CENTER_HORIZONTAL
                                addView(clippedDrawableView(drawable, shape, 40f))
                                addView(
                                    text(
                                            label,
                                            10.5f,
                                            if (isUnc) 0xFFF7B27B.toInt() else withAlpha(Color.WHITE, 0xD8),
                                            medium = isUnc,
                                        )
                                        .apply {
                                            gravity = Gravity.CENTER
                                            maxLines = 1
                                            ellipsize = TextUtils.TruncateAt.END
                                            setPadding(0, (5 * dp).roundToInt(), 0, 0)
                                        },
                                )
                            },
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                    }
                }
            addView(wall, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() })
        }
    }

    fun sectionLabel(titleRes: Int, first: Boolean = false): View =
        legend(getString(titleRes), 12f).apply {
            val h = (20 * dp).roundToInt()
            setPaddingRelative(h, ((if (first) 6 else 16) * dp).roundToInt(), h, (8 * dp).roundToInt())
        }

    fun placeholderIcons(withUncovered: Boolean): List<Pair<Drawable?, String>> =
        if (withUncovered) {
            List(4) { null to "" } + listOf(null to getString(R.string.iconPack_uncovered_short))
        } else {
            List(5) { null to "" }
        }

    fun buildPackPreviewIcons(
        loaded: IconPack?,
        curSamples: List<SampleApp>,
        useAutogen: Boolean,
        useThemed: Boolean,
    ): List<Pair<Drawable?, String>> {
        if (loaded == null) {
            return if (curSamples.isEmpty()) placeholderIcons(true)
            else
                curSamples.take(4).map { null to it.label } +
                    listOf(null to getString(R.string.iconPack_uncovered_short))
        }
        val matched = ArrayList<Pair<Drawable?, String>>(4)
        var uncoveredSample: SampleApp? = null
        for (s in curSamples) {
            val resName = loaded.map["${s.app.pkg}/${s.app.cls}"]
            val dr = resName?.let { name -> flattenPreview(loaded.drawable(name), iconPx) }
            if (dr != null && matched.size < 4) {
                matched += dr to s.label
            } else if (dr == null && uncoveredSample == null) {
                uncoveredSample = s
            }
        }
        if (matched.size < 4) {
            for (name in loaded.map.values) {
                if (matched.size >= 4) break
                val dr = flattenPreview(loaded.drawable(name), iconPx) ?: continue
                matched += dr to ""
            }
        }
        while (matched.size < 4) {
            val s = curSamples.getOrNull(matched.size)
            matched += flattenPreview(s?.raw, iconPx) to (s?.label ?: "")
        }
        val uncApp = uncoveredSample ?: curSamples.lastOrNull()
        val uncDrawable =
            if (uncApp != null) {
                val base = if (useThemed) themedVariant(uncApp.raw) else uncApp.raw
                val rendered =
                    if (
                        useAutogen &&
                            (loaded.back.isNotEmpty() || loaded.masks.isNotEmpty() || loaded.upons.isNotEmpty())
                    ) {
                        autogenPreview(loaded, base, uncApp.app.pkg, iconPx)
                    } else base
                flattenPreview(rendered, iconPx)
            } else null
        return matched + listOf(uncDrawable to getString(R.string.iconPack_uncovered_short))
    }

    lateinit var refreshBuiltins: () -> Unit
    lateinit var refreshPackCard: (String, String) -> Unit
    lateinit var refreshOptions: () -> Unit
    lateinit var recomputePackPreviewsAsync: () -> Unit
    lateinit var renderInstalled: () -> Unit
    lateinit var refreshInstalledPacks: () -> Unit

    fun selectBuiltin(themed: Boolean) {
        val prevPkg = selectedPkg
        val changed = themedOn != themed
        selectedPkg = ""
        themedOn = themed
        applyChoice(packChoice, "")
        if (Build.VERSION.SDK_INT >= 33) applyChoice(themedChoice, if (themed) "on" else "off")
        refreshBuiltins()
        if (changed && installedPacks.isNotEmpty()) {
            previewCache.clear()
            recomputePackPreviewsAsync()
        } else if (prevPkg.isNotEmpty()) {
            installedPacks.firstOrNull { it.first == prevPkg }?.let { refreshPackCard(it.first, it.second) }
        }
        refreshOptions()
    }

    fun applyInstalledPack(pkg: String) {
        val prevPkg = selectedPkg
        selectedPkg = pkg
        applyChoice(packChoice, pkg)
        refreshBuiltins()
        if (prevPkg.isNotEmpty() && prevPkg != pkg) {
            installedPacks.firstOrNull { it.first == prevPkg }?.let { refreshPackCard(it.first, it.second) }
        }
        installedPacks.firstOrNull { it.first == pkg }?.let { refreshPackCard(it.first, it.second) }
        refreshOptions()
    }

    fun selectInstalledPack(pkg: String) {
        // Re-check off the UI thread before applying: the pack may have been uninstalled while the picker was open.
        val actRef = WeakReference(this)
        val appCtx = applicationContext
        PACK_LOADER.execute {
            val installed = runCatching { appCtx.packageManager.getApplicationInfo(pkg, 0) }.isSuccess
            MAIN_HANDLER.post {
                val ui = actRef.get() ?: return@post
                if (ui.isDestroyed || !host.isAttachedToWindow) return@post
                if (installed) applyInstalledPack(pkg) else refreshInstalledPacks()
            }
        }
    }

    refreshBuiltins = {
        builtinHolder.removeAllViews()
        val sysIcons =
            if (samples.isEmpty()) placeholderIcons(false) else samples.map { it.raw as Drawable? to it.label }
        builtinHolder.addView(
            packCard(
                getString(R.string.iconPack_system),
                getString(R.string.iconPack_system_info),
                active = selectedPkg.isEmpty() && !themedOn,
                icons = sysIcons,
                highlightLastAsUncovered = false,
            ) {
                selectBuiltin(false)
            },
            LinearLayout.LayoutParams(-1, -2).apply { setMargins(hMargin, 0, hMargin, 0) },
        )
        if (Build.VERSION.SDK_INT >= 33) {
            val themedIcons =
                if (samples.isEmpty()) placeholderIcons(false)
                else samples.map { themedVariant(it.raw) as Drawable? to it.label }
            builtinHolder.addView(
                packCard(
                    getString(R.string.iconPack_themed),
                    getString(R.string.iconPack_themed_info),
                    active = selectedPkg.isEmpty() && themedOn,
                    icons = themedIcons,
                    highlightLastAsUncovered = false,
                ) {
                    selectBuiltin(true)
                },
                LinearLayout.LayoutParams(-1, -2).apply { setMargins(hMargin, cardGap, hMargin, 0) },
            )
        }
    }

    refreshPackCard = { pkg, label ->
        val slot = packHolders[pkg]
        if (slot != null) {
            slot.removeAllViews()
            val icons = previewCache[pkg] ?: placeholderIcons(true)
            slot.addView(
                packCard(
                    label,
                    pkg,
                    active = selectedPkg == pkg,
                    icons = icons,
                    highlightLastAsUncovered = true,
                ) {
                    selectInstalledPack(pkg)
                },
                FrameLayout.LayoutParams(-1, -2),
            )
        }
    }

    renderInstalled = {
        installedSection.removeAllViews()
        packHolders.clear()
        if (installedPacks.isEmpty()) {
            installedSection.addView(
                text(getString(R.string.iconPack_none_installed), 13.5f, m3.onSurfaceVariant).apply {
                    background = if (m3.housing) well(16 * dp) else rounded(m3.well, 16 * dp, m3.outlineVariant, dp)
                    val p = (14 * dp).roundToInt()
                    setPadding(p, p, p, p)
                },
                LinearLayout.LayoutParams(-1, -2).apply { setMargins(hMargin, 0, hMargin, 0) },
            )
        } else {
            installedPacks.forEachIndexed { idx, (pkg, label) ->
                val slot = FrameLayout(this)
                packHolders[pkg] = slot
                installedSection.addView(
                    slot,
                    LinearLayout.LayoutParams(-1, -2).apply {
                        setMargins(hMargin, if (idx == 0) 0 else cardGap, hMargin, 0)
                    },
                )
                refreshPackCard(pkg, label)
            }
            installedSection.addView(optionsHolder, LinearLayout.LayoutParams(-1, -2))
        }
    }

    fun loadPackPreviewsAsync(gen: Int, curSamples: List<SampleApp>, useAutogen: Boolean, useThemed: Boolean) {
        val actRef = WeakReference(this)
        PACK_LOADER.execute {
            for ((pkg, label) in installedPacks.toList()) {
                if (loadGen.get() != gen) return@execute
                val a = actRef.get() ?: return@execute
                if (a.isDestroyed) return@execute
                val icons =
                    try {
                        val activePack = runCatching { a.home.repo.activeIconPack }.getOrNull()
                        val pack = if (activePack?.pkg == pkg) activePack else loadIconPack(a, pkg)
                        a.run { buildPackPreviewIcons(pack, curSamples, useAutogen, useThemed) }
                    } catch (_: Throwable) {
                        a.run { buildPackPreviewIcons(null, curSamples, useAutogen, useThemed) }
                    }
                MAIN_HANDLER.post {
                    val ui = actRef.get() ?: return@post
                    if (!ui.isDestroyed && host.isAttachedToWindow && loadGen.get() == gen) {
                        previewCache[pkg] = icons
                        refreshPackCard(pkg, label)
                    }
                }
            }
        }
    }

    recomputePackPreviewsAsync = {
        val gen = loadGen.incrementAndGet()
        loadPackPreviewsAsync(gen, samples, autogenOn, themedOn)
    }

    refreshInstalledPacks = {
        val actRef = WeakReference(this)
        val appCtx = applicationContext
        PACK_LOADER.execute {
            val loaded = runCatching { iconPacks(appCtx) }.getOrDefault(emptyList())
            iconPacksCache = loaded
            MAIN_HANDLER.post {
                val ui = actRef.get() ?: return@post
                if (ui.isDestroyed || !host.isAttachedToWindow) return@post
                if (loaded == installedPacks) return@post
                val selectedGone = selectedPkg.isNotEmpty() && loaded.none { it.first == selectedPkg }
                installedPacks = loaded
                packChoice = iconPackSettingChoice(loaded)
                if (selectedGone) {
                    selectedPkg = ""
                    ui.applyChoice(packChoice, "")
                    refreshBuiltins()
                }
                previewCache.keys.retainAll(loaded.map { it.first }.toSet())
                renderInstalled()
                refreshOptions()
                recomputePackPreviewsAsync()
            }
        }
    }

    refreshOptions = {
        optionsHolder.removeAllViews()
        if (installedPacks.isNotEmpty()) {
            val isCustom = selectedPkg.isNotEmpty()
            val rows = mutableListOf<View>()
            rows +=
                sheetToggle(
                    getString(R.string.iconPack_autogen_title),
                    getString(if (isCustom) R.string.iconPack_autogen_info else R.string.iconPack_autogen_unused),
                    checked = autogenOn,
                    enabled = isCustom,
                ) { checked ->
                    autogenOn = checked
                    applyChoice(autogenChoice, if (checked) "on" else "off")
                    recomputePackPreviewsAsync()
                }
            if (Build.VERSION.SDK_INT >= 33) {
                rows +=
                    sheetToggle(
                        getString(R.string.set_themedIcons),
                        getString(if (isCustom) R.string.iconPack_themed_info else R.string.iconPack_autogen_unused),
                        checked = themedOn,
                        enabled = isCustom,
                    ) { checked ->
                        themedOn = checked
                        applyChoice(themedChoice, if (checked) "on" else "off")
                        recomputePackPreviewsAsync()
                    }
            }
            // Optional separate icon pack while Night mode is active (#285).
            val nightPackLabel =
                if (nightPkg.isEmpty()) getString(R.string.nightIconPack_same)
                else
                    installedPacks.firstOrNull { it.first == nightPkg }?.second
                        ?: getString(R.string.nightIconPack_same)
            rows +=
                listItem(
                    symbol("moon"),
                    getString(R.string.set_nightIconPack),
                    nightPackLabel,
                ) {
                    val nightChoice =
                        Choice(
                            LOOK,
                            "nightIconPack",
                            R.string.set_nightIconPack,
                            "",
                            listOf("") + installedPacks.map { it.first },
                            shown = listOf(getString(R.string.nightIconPack_same)) + installedPacks.map { it.second },
                        )
                    val labels = nightChoice.shown!!.toTypedArray()
                    val checkedIdx = nightChoice.values.indexOf(nightPkg).coerceAtLeast(0)
                    sheet()
                        .setTitle(R.string.set_nightIconPack)
                        .setSingleChoiceItems(labels, checkedIdx) { dlg, idx ->
                            dlg.dismiss()
                            nightPkg = nightChoice.values[idx]
                            applyChoice(nightChoice, nightPkg)
                            refreshOptions()
                        }
                        .show()
                }
            panel(optionsHolder, getString(R.string.sec_icon_pack_options), rows)
        }
    }

    host.addView(sectionLabel(R.string.sec_icon_pack_builtin, first = true))
    host.addView(builtinHolder, LinearLayout.LayoutParams(-1, -2))
    host.addView(sectionLabel(R.string.sec_icon_pack_installed))
    host.addView(installedSection, LinearLayout.LayoutParams(-1, -2))

    refreshBuiltins()
    renderInstalled()
    refreshOptions()
    refreshInstalledPacks()

    val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
        if (hasFocus) refreshInstalledPacks()
    }
    host.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
    host.addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}

            override fun onViewDetachedFromWindow(v: View) {
                v.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            }
        },
    )

    // Load sample icons and installed icon packs off the UI thread so the page opens with zero main-thread disk I/O.
    val initialGen = loadGen.incrementAndGet()
    val actRef = WeakReference(this)
    PACK_LOADER.execute {
        val act = actRef.get() ?: return@execute
        if (act.isDestroyed || loadGen.get() != initialGen) return@execute
        val loadedSamples = runCatching { act.collectSampleApps(5) }.getOrDefault(emptyList())
        MAIN_HANDLER.post {
            val ui = actRef.get() ?: return@post
            if (!ui.isDestroyed && host.isAttachedToWindow) {
                samples = loadedSamples
                refreshBuiltins()
                if (loadGen.get() != initialGen) recomputePackPreviewsAsync()
            }
        }
        act.run { loadPackPreviewsAsync(initialGen, loadedSamples, autogenOn, themedOn) }
    }
}

// ---- 2. Icon shape & style (shape + reshape + normalize + iconShadow) ----

private fun SettingsActivity.shapeThumbDrawable(shape: String, shadow: Boolean): Drawable =
    canvasDrawable(44f, 32f) { canvas, w, h ->
        val side = (minOf(w, h) * 0.78f).roundToInt()
        val l = ((w - side) / 2f).roundToInt()
        val t = ((h - side) / 2f).roundToInt()
        val path = shapePath(shape, Rect(l, t, l + side, t + side))
        if (shadow) {
            val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Color.BLACK, 0x42) }
            canvas.save()
            canvas.translate(0f, 1.8f * dp)
            canvas.drawPath(path, sp)
            canvas.restore()
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m3.signal }
        canvas.drawPath(path, fill)
        if (contrast(m3.signal, m3.well) < 1.8) {
            val edge =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp
                    color = m3.outlineVariant
                }
            canvas.drawPath(path, edge)
        }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = onColor(m3.signal) }
        canvas.drawCircle(w / 2f, h / 2f, side * 0.18f, dot)
    }

private fun SettingsActivity.shapePreviewIcon(
    kind: Int, // 0 = adaptive, 1 = unthemed legacy, 2 = pack-styled
    shape: String,
    reshape: String,
    normalize: Boolean,
    shadow: Boolean,
    legacy: Boolean, // Android 7.1 icons: the legacy sample is an app's older square icon
): Drawable =
    canvasDrawable(44f, 44f) { canvas, w, h ->
        val pad = (3 * dp).roundToInt()
        val rect = Rect(pad, pad, w.roundToInt() - pad, h.roundToInt() - pad)
        val path = shapePath(shape, rect)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        fun drawShadowIfOn(customPath: Path = path) {
            if (!shadow) return
            p.style = Paint.Style.FILL
            p.color = withAlpha(Color.BLACK, 0x55)
            canvas.save()
            canvas.translate(0f, 2.2f * dp)
            canvas.drawPath(customPath, p)
            canvas.restore()
        }

        val scale = if (normalize) 1f else 0.86f
        val cx = w / 2f
        val cy = h / 2f

        when (kind) {
            0 -> {
                // Adaptive mail app — always clipped to chosen shape
                drawShadowIfOn()
                canvas.save()
                canvas.clipPath(path)
                p.style = Paint.Style.FILL
                p.color = 0xFF2F6CE5.toInt()
                canvas.drawRect(0f, 0f, w, h, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.9f * dp
                p.strokeCap = Paint.Cap.ROUND
                p.strokeJoin = Paint.Join.ROUND
                p.color = Color.WHITE
                val mw = w * 0.44f
                val mh = h * 0.32f
                val mr = RectF(cx - mw / 2f, cy - mh / 2f, cx + mw / 2f, cy + mh / 2f)
                canvas.drawRoundRect(mr, 2.5f * dp, 2.5f * dp, p)
                val flap =
                    Path().apply {
                        moveTo(mr.left + 1.5f * dp, mr.top + 1.5f * dp)
                        lineTo(cx, cy + 1f * dp)
                        lineTo(mr.right - 1.5f * dp, mr.top + 1.5f * dp)
                    }
                canvas.drawPath(flap, p)
                canvas.restore()
            }
            1 -> {
                // Unthemed legacy triangle icon — reshaped on "unthemed" or "always"; a 7.1 icon only on "always"
                val reshaped = reshape == "always" || (!legacy && reshape == "unthemed")
                val tri =
                    Path().apply {
                        val r = (w * (if (reshaped) 0.25f else 0.36f * scale))
                        moveTo(cx, cy - r)
                        lineTo(cx + r * 0.96f, cy + r * 0.85f)
                        lineTo(cx - r * 0.96f, cy + r * 0.85f)
                        close()
                    }
                if (reshaped) {
                    drawShadowIfOn()
                    canvas.save()
                    canvas.clipPath(path)
                    p.style = Paint.Style.FILL
                    p.color = 0xFF33322E.toInt()
                    canvas.drawRect(0f, 0f, w, h, p)
                    p.color = 0xFFF08230.toInt()
                    canvas.drawPath(tri, p)
                    p.color = Color.WHITE
                    canvas.drawCircle(cx, cy + 2.5f * dp, 2.5f * dp, p)
                    canvas.restore()
                } else if (legacy) {
                    val r = w * 0.36f * scale
                    val square =
                        Path().apply { addRoundRect(cx - r, cy - r, cx + r, cy + r, r / 4, r / 4, Path.Direction.CW) }
                    drawShadowIfOn(square)
                    p.style = Paint.Style.FILL
                    p.color = 0xFFF08230.toInt()
                    canvas.drawPath(square, p)
                    p.color = Color.WHITE
                    canvas.drawCircle(cx, cy, 3f * dp, p)
                } else {
                    drawShadowIfOn(tri)
                    p.style = Paint.Style.FILL
                    p.color = 0xFFF08230.toInt()
                    canvas.drawPath(tri, p)
                    p.color = Color.WHITE
                    canvas.drawCircle(cx, cy + 3.2f * dp, 3f * dp, p)
                }
            }
            else -> {
                // Pack-styled freeform leaf icon — keeps pack shape on "off"/"unthemed", framed only on "always"
                val forcedPlate = reshape == "always"
                val leaf =
                    Path().apply {
                        val r = w * (if (forcedPlate) 0.27f else 0.39f * scale)
                        moveTo(cx, cy - r)
                        cubicTo(cx + r * 0.85f, cy - r * 0.4f, cx + r * 0.95f, cy + r * 0.65f, cx, cy + r)
                        cubicTo(cx - r * 0.95f, cy + r * 0.65f, cx - r * 0.85f, cy - r * 0.4f, cx, cy - r)
                        close()
                    }
                if (forcedPlate) {
                    drawShadowIfOn()
                    canvas.save()
                    canvas.clipPath(path)
                    p.style = Paint.Style.FILL
                    p.color = 0xFF28403A.toInt()
                    canvas.drawRect(0f, 0f, w, h, p)
                    p.color = 0xFF63B398.toInt()
                    canvas.drawPath(leaf, p)
                    canvas.restore()
                } else {
                    drawShadowIfOn(leaf)
                    p.style = Paint.Style.FILL
                    p.color = 0xFF63B398.toInt()
                    canvas.drawPath(leaf, p)
                }
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.6f * dp
                p.strokeCap = Paint.Cap.ROUND
                p.color = Color.WHITE
                val stem = w * (if (forcedPlate) 0.14f else 0.21f * scale)
                canvas.drawLine(cx, cy - stem * 0.5f, cx, cy + stem, p)
                canvas.drawLine(cx, cy + stem * 0.1f, cx + stem * 0.55f, cy - stem * 0.35f, p)
            }
        }
    }

internal fun SettingsActivity.lookIconShapeRow(): View {
    val shapeChoice = choiceOf("shape")!!
    val reshapeChoice = choiceOf("reshape")!!
    val shape = looks.str("shape")
    val reshape = looks.str("reshape")
    val normalize = looks.on("normalize")
    val shadow = looks.on("iconShadow")
    val legacy = looks.on("legacyIcons")

    val parts = ArrayList(listOf(lookChoiceLabel(shapeChoice, shape)))
    if (reshape != "off") {
        val shortReshape =
            if (reshape == "unthemed") getString(R.string.reshape_unthemed_short)
            else lookChoiceLabel(reshapeChoice, reshape)
        val loc = resources.configuration.locales[0]
        val formatted = if (loc.language == "de") shortReshape else shortReshape.lowercase(loc)
        parts += getString(R.string.shape_summary_reshape, formatted)
    }
    if (normalize) parts += getString(R.string.shape_summary_normalized)
    if (shadow) parts += getString(R.string.statusBar_shadow)
    if (legacy) parts += getString(R.string.shape_summary_legacy)

    return thumbRow(
        getString(R.string.sheet_icon_shape_style),
        parts.joinToString(" · "),
        shapeThumbDrawable(shape, shadow),
    ) {
        showIconShapeSheet()
    }
}

private fun SettingsActivity.showIconShapeSheet() {
    val shapeChoice = choiceOf("shape")!!
    val reshapeChoice = choiceOf("reshape")!!
    val normalizeChoice = choiceOf("normalize")!!
    val shadowChoice = choiceOf("iconShadow")!!
    val legacyChoice = choiceOf("legacyIcons")!!

    var shape = looks.str("shape")
    var reshape = looks.str("reshape")
    var normalize = looks.on("normalize")
    var shadow = looks.on("iconShadow")
    var legacy = looks.on("legacyIcons")
    var activeTab = 0

    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    fun compactShapeGrid(onPick: (String) -> Unit): View {
        val gap = (5 * dp).roundToInt()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            (SHAPES + CUSTOM_TILE).chunks(4).forEachIndexed { rowIdx, rowShapes ->
                val row =
                    LinearLayout(context).apply {
                        isBaselineAligned = false
                        rowShapes.forEachIndexed { colIdx, shapeKey ->
                            val custom = shapeKey == CUSTOM_TILE
                            val selected = if (custom) customCorners(shape) != null else shapeKey == shape
                            val label = lookChoiceLabel(shapeChoice, shapeKey)
                            val drawn = if (custom && !selected) CUSTOM_TILE else if (custom) shape else shapeKey
                            val bg =
                                if (selected) rounded(m3.raised, 12 * dp, m3.onSurface, 2f * dp)
                                else rounded(m3.well, 12 * dp, m3.outlineVariant, dp)
                            val card =
                                LinearLayout(context).apply {
                                    orientation = LinearLayout.VERTICAL
                                    gravity = Gravity.CENTER_HORIZONTAL
                                    minimumHeight = (54 * dp).roundToInt()
                                    setPadding(
                                        (3 * dp).roundToInt(),
                                        (7 * dp).roundToInt(),
                                        (3 * dp).roundToInt(),
                                        (6 * dp).roundToInt(),
                                    )
                                    background = pressable(bg, 12 * dp)
                                    radioAccessibility(selected)
                                    contentDescription = label
                                    addView(
                                        ImageView(context).apply {
                                            setImageDrawable(
                                                canvasDrawable(22f, 22f) { c, w, h ->
                                                    val inset = (1.5f * dp).roundToInt()
                                                    val path =
                                                        shapePath(
                                                            drawn,
                                                            Rect(
                                                                inset,
                                                                inset,
                                                                w.roundToInt() - inset,
                                                                h.roundToInt() - inset,
                                                            ),
                                                        )
                                                    val paint =
                                                        Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                                            color = if (selected) m3.signal else m3.onSurfaceVariant
                                                        }
                                                    c.drawPath(path, paint)
                                                },
                                            )
                                            scaleType = ImageView.ScaleType.FIT_CENTER
                                        },
                                        LinearLayout.LayoutParams((22 * dp).roundToInt(), (22 * dp).roundToInt()),
                                    )
                                    addView(
                                        text(
                                                label,
                                                10f,
                                                if (selected) m3.onSurface else m3.onSurfaceVariant,
                                                medium = selected,
                                            )
                                            .apply {
                                                gravity = Gravity.CENTER
                                                maxLines = 2
                                                ellipsize = TextUtils.TruncateAt.END
                                                setPadding(0, (4 * dp).roundToInt(), 0, 0)
                                            },
                                    )
                                    setOnClickListener {
                                        tick()
                                        onPick(shapeKey)
                                    }
                                }
                            addView(
                                card,
                                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                                    if (colIdx > 0) marginStart = gap
                                },
                            )
                        }
                    }
                addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (rowIdx > 0) topMargin = gap })
            }
        }
    }

    fun rebuild() {
        root.removeAllViews()

        // Live 3-icon wallpaper stage: Adaptive | Unthemed | Pack-styled
        val previewContent =
            LinearLayout(this).apply {
                gravity = Gravity.CENTER
                isBaselineAligned = false
                val specs =
                    listOf(
                        Triple(0, getString(R.string.shape_preview_adaptive), Color.WHITE),
                        Triple(
                            1,
                            getString(if (legacy) R.string.shape_preview_legacy else R.string.shape_preview_unthemed),
                            0xFFF7B27B.toInt(),
                        ),
                        Triple(2, getString(R.string.shape_preview_styled), 0xFF9ADEC7.toInt()),
                    )
                specs.forEach { (kind, label, labelColor) ->
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            addView(
                                ImageView(context).apply {
                                    setImageDrawable(shapePreviewIcon(kind, shape, reshape, normalize, shadow, legacy))
                                },
                                LinearLayout.LayoutParams((46 * dp).roundToInt(), (46 * dp).roundToInt()),
                            )
                            addView(
                                text(label, 12f, labelColor, medium = true).apply {
                                    gravity = Gravity.CENTER
                                    setPadding(0, (5 * dp).roundToInt(), 0, 0)
                                },
                            )
                        },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                }
            }
        root.addView(sheetPreviewStage(previewContent, wallpaper = true))

        // Tab switcher
        root.addView(
            sheetTabs(
                listOf(getString(R.string.tab_icon_shape), getString(R.string.tab_icon_legacy_shadow)),
                activeTab,
            ) {
                activeTab = it
                rebuild()
            },
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = (10 * dp).roundToInt()
                bottomMargin = (10 * dp).roundToInt()
            },
        )

        // Tab 0: the 15 shapes and Custom in a 4x4 grid; Custom opens the corner editor over the sheet.
        fun pick(picked: String) {
            shape = picked
            applyChoice(shapeChoice, picked)
            changed(shapeChoice.reload)
            rebuild()
        }
        val shapePage = compactShapeGrid { picked ->
            if (picked == CUSTOM_TILE) showCustomShapeSheet(shape, ::pick) else pick(picked)
        }

        // Tab 1: Reshape legacy icons + Normalize + Icon shadow + Android 7.1 icons
        val reshapeLabels =
            listOf(
                getString(R.string.reshape_off),
                getString(R.string.reshape_unthemed_short),
                getString(R.string.reshape_always),
            )
        val reshapeIdx = reshapeChoice.values.indexOf(reshape).coerceAtLeast(0)
        val legacyPage =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    sheetPanel(
                        listOf(
                            segmentedRow(getString(R.string.set_reshape), reshapeLabels, reshapeIdx) { idx ->
                                reshape = reshapeChoice.values[idx]
                                applyChoice(reshapeChoice, reshape)
                                changed(reshapeChoice.reload)
                                rebuild()
                            },
                            sheetToggle(getString(R.string.set_normalize), checked = normalize) { on ->
                                normalize = on
                                applyChoice(normalizeChoice, if (on) "on" else "off")
                                changed(normalizeChoice.reload)
                                rebuild()
                            },
                            sheetToggle(getString(R.string.set_iconShadow), checked = shadow) { on ->
                                shadow = on
                                applyChoice(shadowChoice, if (on) "on" else "off")
                                changed(shadowChoice.reload)
                                rebuild()
                            },
                            sheetToggle(
                                getString(R.string.set_legacyIcons),
                                getString(R.string.set_legacyIcons_info),
                                checked = legacy,
                            ) { on ->
                                legacy = on
                                applyChoice(legacyChoice, if (on) "on" else "off")
                                changed(legacyChoice.reload)
                                rebuild()
                            },
                        ),
                    ),
                )
            }

        root.addView(sheetTabDeck(listOf(shapePage, legacyPage), activeTab))

        // Under both tabs: after an icon pack change, every icon picked by hand at once.
        val custom = customIconCount()
        if (custom > 0)
            root.addView(
                sheetPanel(
                    listOf(
                        listItem(
                            null,
                            getString(R.string.reset_icons),
                            resources.getQuantityString(R.plurals.reset_icons_info, custom, custom),
                        ) {
                            dialog()
                                .setTitle(resources.getQuantityString(R.plurals.reset_icons_title, custom, custom))
                                .setMessage(R.string.reset_icons_body)
                                .setNegativeButton(R.string.cancel, null)
                                .setPositiveButton(R.string.reset_icons_ok) { _, _ ->
                                    resetCustomIcons()
                                    rebuild()
                                }
                                .show()
                        },
                    ),
                ),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() },
            )
    }

    rebuild()
    compositeSheet(R.string.sheet_icon_shape_style, root, staged = false)
}

/** Icons picked in Edit: on home, in the dock and folders ([withoutCustomIcons]) and in the drawer (repo.customs). */
private fun SettingsActivity.customIconCount(): Int =
    withoutCustomIcons(home.items).second +
        synchronized(home.repo.customs) {
            home.repo.customs.keys().asSequence().count {
                val c = home.repo.customs.optJSONObject(it)
                c?.optString("icon").orEmpty().isNotEmpty() || c?.optString("night").orEmpty().isNotEmpty()
            }
        }

/** Puts every icon picked in Edit back to the default, in one layout edit; names and other edits stay. */
private fun SettingsActivity.resetCustomIcons() {
    val h = home
    h.editLayout(redraw = false) { it.copy(items = withoutCustomIcons(it.items).first) }
    val pkgs =
        synchronized(h.repo.customs) {
            val keys =
                h.repo.customs.keys().asSequence().toList().filter {
                    val c = h.repo.customs.optJSONObject(it)
                    c?.optString("icon").orEmpty().isNotEmpty() || c?.optString("night").orEmpty().isNotEmpty()
                }
            keys.forEach { k ->
                val c = h.repo.customs.getJSONObject(k)
                c.remove("icon")
                c.remove("night")
                if (c.length() == 0) h.repo.customs.remove(k)
            }
            store.putObj("custom", h.repo.customs)
            keys.map { it.substringBefore('/') }.distinct()
        }
    if (pkgs.isNotEmpty()) h.repo.loadApps(pkgs)
    h.drawerOrNull?.invalidate()
    h.stale = true
}

/** The Custom tile of the shape grid, drawn as this shape until a custom shape is chosen. */
private const val CUSTOM_TILE = "custom:r50,c20,r50,c20"

/** The corner editor the Custom tile opens: a size and style per corner, the four linked until one is picked. */
private fun SettingsActivity.showCustomShapeSheet(current: String, onDone: (String) -> Unit) {
    val corners = (customCorners(current) ?: List(4) { 'r' to 20 }).toMutableList()
    var corner = if (corners.distinct().size == 1) -1 else 0 // -1: all four
    val cornerNames =
        listOf(
                R.string.corner_top_left,
                R.string.corner_top_right,
                R.string.corner_bottom_right,
                R.string.corner_bottom_left,
            )
            .map(::getString)
    val styleNames = listOf(R.string.corner_round, R.string.corner_squircle, R.string.corner_cut).map(::getString)
    val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    var tapX = 0f
    var tapY = 0f
    val preview =
        object : View(this) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)

            override fun onDraw(canvas: Canvas) {
                val side = 120 * dp
                val l = (width - side) / 2
                val t = (height - side) / 2
                val box = Rect(l.roundToInt(), t.roundToInt(), (l + side).roundToInt(), (t + side).roundToInt())
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                canvas.drawPath(shapePath(customShape(corners), box), paint)
                paint.color = 0xFF3D7BE0.toInt()
                canvas.drawCircle(width / 2f, height / 2f, side * 0.2f, paint)
                // A handle just outside each corner; the one being edited is ringed and carries the signal dot.
                val out = 6 * dp
                listOf(
                        l - out to t - out,
                        l + side + out to t - out,
                        l + side + out to t + side + out,
                        l - out to t + side + out,
                    )
                    .forEachIndexed { i, (x, y) ->
                        val on = i == corner
                        paint.style = Paint.Style.FILL
                        paint.color = m3.raised
                        canvas.drawCircle(x, y, 11 * dp, paint)
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = if (on) 2 * dp else dp
                        paint.color = if (on) m3.on else m3.outlineVariant
                        canvas.drawCircle(x, y, 11 * dp, paint)
                        paint.style = Paint.Style.FILL
                        paint.color = if (on) m3.signal else m3.outline
                        canvas.drawCircle(x, y, 3.5f * dp, paint)
                    }
            }

            override fun onTouchEvent(e: MotionEvent): Boolean {
                tapX = e.x
                tapY = e.y
                return super.onTouchEvent(e)
            }
        }
    fun rebuild() {
        preview.invalidate()
        controls.removeAllViews()
        val shown = corners[corner.coerceAtLeast(0)]
        fun set(change: (Pair<Char, Int>) -> Pair<Char, Int>) {
            for (i in if (corner < 0) 0..3 else corner..corner) corners[i] = change(corners[i])
            preview.invalidate()
        }
        controls.addView(
            wrappingChipsRow(
                getString(R.string.corners),
                listOf(getString(R.string.corner_all)) + cornerNames,
                corner + 1,
            ) {
                corner = it - 1
                rebuild()
            },
        )
        controls.addView(
            sheetSlider(
                getString(R.string.corner_size),
                getString(R.string.percent, shown.second),
                50,
                shown.second.coerceIn(0, 50),
            ) { i, value ->
                set { (style, _) -> style to i }
                value.text = getString(R.string.percent, i)
            },
        )
        controls.addView(
            segmentedRow(getString(R.string.corner_style), styleNames, CORNER_STYLES.indexOf(shown.first)) { i ->
                set { (_, n) -> CORNER_STYLES[i] to n }
                rebuild()
            },
        )
    }
    preview.contentDescription = getString(R.string.sheet_custom_shape)
    preview.setOnClickListener {
        corner =
            if (tapY < preview.height / 2) (if (tapX < preview.width / 2) 0 else 1)
            else if (tapX < preview.width / 2) 3 else 2
        rebuild()
    }
    rebuild()
    val root =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                sheetPreviewStage(
                    FrameLayout(context).apply {
                        addView(preview, FrameLayout.LayoutParams(-1, (166 * dp).roundToInt()))
                    },
                ),
            )
            addView(controls)
        }
    compositeSheet(R.string.sheet_custom_shape, root) { onDone(customShape(corners)) }
}

// ---- 3. Night mode (nightMode + nightStart + nightEnd) ----

private fun SettingsActivity.nightThumbDrawable(): Drawable =
    canvasDrawable(44f, 32f) { canvas, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val pad = 3f * dp
        val mid = w / 2f
        // Left Day half
        p.color = 0xFFF3F2EE.toInt()
        canvas.drawRoundRect(pad, pad, mid - 1f * dp, h - pad, 5f * dp, 5f * dp, p)
        p.color = 0xFFE8721C.toInt()
        canvas.drawCircle((pad + mid - 1f * dp) / 2f, h / 2f, 3.6f * dp, p)
        // Right Night half
        p.color = 0xFF1C1C1A.toInt()
        canvas.drawRoundRect(mid + 1f * dp, pad, w - pad, h - pad, 5f * dp, 5f * dp, p)
        val mcx = (mid + 1f * dp + w - pad) / 2f
        val mcy = h / 2f
        val mr = 4f * dp
        p.color = 0xFFECEAE4.toInt()
        canvas.drawCircle(mcx, mcy, mr, p)
        p.color = 0xFF1C1C1A.toInt()
        canvas.drawCircle(mcx + mr * 0.45f, mcy - mr * 0.25f, mr * 0.8f, p)
    }

private fun SettingsActivity.nightModeGlyph(mode: String, tint: Int): Drawable =
    canvasDrawable(20f, 20f) { canvas, w, h ->
        val p =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = tint
                style = Paint.Style.STROKE
                strokeWidth = 1.7f * dp
                strokeCap = Paint.Cap.ROUND
            }
        val cx = w / 2f
        val cy = h / 2f
        when (mode) {
            "off" -> {
                canvas.drawCircle(cx, cy, 3.5f * dp, p)
                for (a in 0 until 8) {
                    val rad = a * Math.PI / 4.0
                    val x1 = cx + (5.8f * dp * kotlin.math.cos(rad)).toFloat()
                    val y1 = cy + (5.8f * dp * kotlin.math.sin(rad)).toFloat()
                    val x2 = cx + (7.6f * dp * kotlin.math.cos(rad)).toFloat()
                    val y2 = cy + (7.6f * dp * kotlin.math.sin(rad)).toFloat()
                    canvas.drawLine(x1, y1, x2, y2, p)
                }
            }
            "on" -> {
                p.style = Paint.Style.FILL
                val moon =
                    Path().apply {
                        addCircle(cx, cy, 6.2f * dp, Path.Direction.CW)
                    }
                val cut =
                    Path().apply {
                        addCircle(cx + 3.2f * dp, cy - 2f * dp, 5.2f * dp, Path.Direction.CW)
                    }
                moon.op(cut, Path.Op.DIFFERENCE)
                canvas.drawPath(moon, p)
            }
            "system" -> {
                canvas.drawCircle(cx, cy, 6.5f * dp, p)
                p.style = Paint.Style.FILL
                canvas.drawArc(
                    RectF(cx - 6.5f * dp, cy - 6.5f * dp, cx + 6.5f * dp, cy + 6.5f * dp),
                    -90f,
                    180f,
                    true,
                    p,
                )
            }
            "schedule" -> {
                canvas.drawCircle(cx, cy, 6.5f * dp, p)
                canvas.drawLine(cx, cy - 3.8f * dp, cx, cy, p)
                canvas.drawLine(cx, cy, cx + 3f * dp, cy + 1.8f * dp, p)
            }
            else -> {
                // Sun (horizon + rising/setting half sun)
                val hy = cy + 3.2f * dp
                canvas.drawLine(cx - 7.2f * dp, hy, cx + 7.2f * dp, hy, p)
                canvas.drawArc(
                    RectF(cx - 4.6f * dp, hy - 4.6f * dp, cx + 4.6f * dp, hy + 4.6f * dp),
                    180f,
                    180f,
                    false,
                    p,
                )
                canvas.drawLine(cx, hy - 7.8f * dp, cx, hy - 6f * dp, p)
            }
        }
    }

internal fun SettingsActivity.lookNightModeRow(): View {
    val modeChoice = choiceOf("nightMode")!!
    val startChoice = choiceOf("nightStart")!!
    val endChoice = choiceOf("nightEnd")!!
    val mode = looks.nightMode().key
    val summary =
        if (mode == "schedule") {
            val s = lookChoiceLabel(startChoice, looks.str("nightStart"))
            val e = lookChoiceLabel(endChoice, looks.str("nightEnd"))
            getString(R.string.night_schedule_summary, lookChoiceLabel(modeChoice, mode), s, e)
        } else {
            lookChoiceLabel(modeChoice, mode)
        }
    return thumbRow(getString(R.string.set_nightMode), summary, nightThumbDrawable()) { showNightModeSheet() }
}

private fun SettingsActivity.showNightModeSheet() {
    val modeChoice = choiceOf("nightMode")!!
    val startChoice = choiceOf("nightStart")!!
    val endChoice = choiceOf("nightEnd")!!

    var mode = looks.nightMode().key
    // The stored times ("22:30", or "22" from before 0.36.2) stay as they are unless a new time is picked.
    var start = looks.str("nightStart")
    var end = looks.str("nightEnd")

    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    fun shortModeName(m: String): String =
        when (m) {
            "off" -> getString(R.string.night_off)
            "on" -> getString(R.string.night_on_short)
            "system" -> getString(R.string.night_system_short)
            "schedule" -> getString(R.string.night_schedule)
            else -> getString(R.string.night_sun_short)
        }

    fun miniThemeCard(isDark: Boolean, highlighted: Boolean): View {
        val bg = if (isDark) 0xFF1C1C1A.toInt() else 0xFFF3F2EE.toInt()
        val fg = if (isDark) 0xFFECEAE4.toInt() else 0xFF1A1A18.toInt()
        val bar = if (isDark) 0xFF33332E.toInt() else 0xFFE0DED5.toInt()
        val stroke = if (highlighted) m3.signal else withAlpha(fg, 0x26)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(bg, 12 * dp, stroke, if (highlighted) 2f * dp else dp)
            val p = (9 * dp).roundToInt()
            setPadding(p, (8 * dp).roundToInt(), p, (8 * dp).roundToInt())
            addView(
                text(
                    getString(if (isDark) R.string.night_dark_label else R.string.night_day_label),
                    11f,
                    fg,
                    medium = true,
                ),
            )
            addView(
                View(context).apply { background = rounded(m3.signal, 99 * dp) },
                LinearLayout.LayoutParams((36 * dp).roundToInt(), (5 * dp).roundToInt()).apply {
                    topMargin = (5 * dp).roundToInt()
                },
            )
            addView(
                View(context).apply { background = rounded(bar, 99 * dp) },
                LinearLayout.LayoutParams(-1, (5 * dp).roundToInt()).apply { topMargin = (4 * dp).roundToInt() },
            )
        }
    }

    fun timelineDrawable(curMode: String, sMin: Int, eMin: Int): Drawable =
        canvasDrawable(300f, 12f) { canvas, w, h ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = if (m3.dark) 0xFF363632.toInt() else 0xFFDCDAD1.toInt()
            canvas.drawRoundRect(0f, 0f, w, h, h / 2f, h / 2f, p)
            if (curMode == "off") return@canvasDrawable
            val path = Path().apply { addRoundRect(0f, 0f, w, h, h / 2f, h / 2f, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(path)
            p.color = 0xFF2B3A4E.toInt()
            when (curMode) {
                "on" -> canvas.drawRect(0f, 0f, w, h, p)
                "system" -> canvas.drawRect(w / 2f, 0f, w, h, p)
                else -> {
                    val s = if (curMode == "sun") 18 * 60 else sMin
                    val e = if (curMode == "sun") 6 * 60 else eMin
                    val sx = (s / 1440f) * w
                    val ex = (e / 1440f) * w
                    if (s == e) {
                        // Zero-length schedule: isNight is never true, so draw no night span.
                    } else if (s > e) {
                        canvas.drawRect(0f, 0f, ex, h, p)
                        canvas.drawRect(sx, 0f, w, h, p)
                    } else {
                        canvas.drawRect(sx, 0f, ex, h, p)
                    }
                }
            }
            canvas.restore()
        }

    fun rebuild() {
        root.removeAllViews()
        val isSched = mode == "schedule"
        val isSun = mode == "sun"
        val timelineImg =
            ImageView(this).apply {
                setImageDrawable(
                    timelineDrawable(mode, scheduleMinutes(start) ?: 20 * 60, scheduleMinutes(end) ?: 7 * 60),
                )
                scaleType = ImageView.ScaleType.FIT_XY
                // Mirrored with the tick labels under it in a right-to-left language.
                if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) scaleX = -1f
            }

        // Top Day/Night preview + 24h timeline bar
        val is24h = android.text.format.DateFormat.is24HourFormat(this)
        val tickLabels =
            if (is24h) listOf("0:00", "6:00", "12:00", "18:00", "24:00")
            else listOf(0, 6, 12, 18, 0).map { lookChoiceLabel(startChoice, it.toString()).replace(":00", "") }
        val stageContent =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    LinearLayout(context).apply {
                        val gap = (8 * dp).roundToInt()
                        addView(
                            miniThemeCard(isDark = false, highlighted = mode != "on"),
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                        addView(
                            miniThemeCard(isDark = true, highlighted = mode != "off"),
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = gap },
                        )
                    },
                )
                if (mode != "system") {
                    addView(
                        timelineImg,
                        LinearLayout.LayoutParams(-1, (10 * dp).roundToInt()).apply {
                            topMargin = (9 * dp).roundToInt()
                        },
                    )
                    addView(
                        LinearLayout(context).apply {
                            tickLabels.forEachIndexed { idx, tickLbl ->
                                addView(
                                    text(tickLbl, 10f, m3.onSurfaceVariant).apply {
                                        gravity =
                                            when (idx) {
                                                0 -> Gravity.START
                                                4 -> Gravity.END
                                                else -> Gravity.CENTER_HORIZONTAL
                                            }
                                    },
                                    LinearLayout.LayoutParams(0, -2, 1f),
                                )
                            }
                        },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = (3 * dp).roundToInt() },
                    )
                }
            }
        root.addView(sheetPreviewStage(stageContent, wallpaper = false))

        // 5-column mode card row, wrapping to 3+2 at large font scales or narrow cover widths so "System" / "Schedule"
        // never split mid-word.
        val wrapGrid = resources.configuration.fontScale > 1.35f || resources.configuration.screenWidthDp < 360
        val cols = if (wrapGrid) 3 else NIGHT_MODES.size
        val modeGrid =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val gap = (5 * dp).roundToInt()
                NIGHT_MODES.chunks(cols).forEachIndexed { rowIdx, rowModes ->
                    val row =
                        LinearLayout(context).apply {
                            isBaselineAligned = false
                            rowModes.forEachIndexed { idx, m ->
                                val selected = m == mode
                                val bg =
                                    if (selected) rounded(m3.raised, 13 * dp, m3.onSurface, 2f * dp)
                                    else rounded(m3.well, 13 * dp, m3.outlineVariant, dp)
                                val tint = if (selected) m3.signal else m3.onSurfaceVariant
                                addView(
                                    LinearLayout(context).apply {
                                        orientation = LinearLayout.VERTICAL
                                        gravity = Gravity.CENTER_HORIZONTAL
                                        minimumHeight = (54 * dp).roundToInt()
                                        setPadding(
                                            (3 * dp).roundToInt(),
                                            (9 * dp).roundToInt(),
                                            (3 * dp).roundToInt(),
                                            (8 * dp).roundToInt(),
                                        )
                                        background = pressable(bg, 13 * dp)
                                        radioAccessibility(selected)
                                        contentDescription = lookChoiceLabel(modeChoice, m)
                                        addView(
                                            ImageView(context).apply { setImageDrawable(nightModeGlyph(m, tint)) },
                                            LinearLayout.LayoutParams((20 * dp).roundToInt(), (20 * dp).roundToInt()),
                                        )
                                        addView(
                                            text(
                                                    shortModeName(m),
                                                    10.5f,
                                                    if (selected) m3.onSurface else m3.onSurfaceVariant,
                                                    medium = selected,
                                                )
                                                .apply {
                                                    gravity = Gravity.CENTER
                                                    maxLines = 2
                                                    ellipsize = TextUtils.TruncateAt.END
                                                    setPadding(0, (5 * dp).roundToInt(), 0, 0)
                                                },
                                        )
                                        setOnClickListener {
                                            tick()
                                            mode = m
                                            rebuild()
                                        }
                                    },
                                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                                        if (idx > 0) marginStart = gap
                                    },
                                )
                            }
                        }
                    addView(
                        row,
                        LinearLayout.LayoutParams(-1, -2).apply { if (rowIdx > 0) topMargin = gap },
                    )
                }
            }
        root.addView(
            modeGrid,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = (10 * dp).roundToInt()
                bottomMargin = (10 * dp).roundToInt()
            },
        )

        // Schedule start and end: Android's time picker, to the minute, in the phone's 12- or 24-hour clock.
        fun timeRow(title: Int, choice: Choice, value: String, sun: Int, pick: (String) -> Unit) =
            listItem(
                    null,
                    getString(title),
                    if (isSun) getString(sun) else lookChoiceLabel(choice, value),
                    onClick =
                        if (isSched) {
                            {
                                val m = scheduleMinutes(value) ?: 0
                                val dark = onColor(m3.surfaceHigh) == Color.WHITE
                                val picker =
                                    android.app.TimePickerDialog(
                                        this,
                                        when {
                                            m3.housing ->
                                                if (dark) R.style.VulcanDialogApplianceDark
                                                else R.style.VulcanDialogAppliance
                                            else -> if (dark) R.style.VulcanDialogDark else R.style.VulcanDialog
                                        },
                                        { _, h, min ->
                                            pick(scheduleTime(h * 60 + min))
                                            rebuild()
                                        },
                                        m / 60,
                                        m % 60,
                                        android.text.format.DateFormat.is24HourFormat(this),
                                    )
                                // Tracked, so a rotation closes it with the activity instead of leaking its window.
                                picker.setOnDismissListener { dialogs -= picker }
                                dialogs += picker
                                picker.show()
                            }
                        } else null,
                )
                .apply { if (!isSched) alpha = 0.5f }
        val timeRows =
            mutableListOf<View>(
                timeRow(R.string.set_nightStart, startChoice, start, R.string.night_sunset) { start = it },
                timeRow(R.string.set_nightEnd, endChoice, end, R.string.night_sunrise) { end = it },
            )
        val noteRes =
            when {
                isSun -> R.string.night_sun_note
                isSched -> R.string.night_surface_hint
                else -> R.string.night_schedule_unused
            }
        timeRows +=
            text(getString(noteRes), 12.5f, m3.onSurfaceVariant).apply {
                setPadding(
                    (16 * dp).roundToInt(),
                    (8 * dp).roundToInt(),
                    (16 * dp).roundToInt(),
                    (10 * dp).roundToInt(),
                )
            }
        root.addView(sheetPanel(timeRows))
    }

    rebuild()
    compositeSheet(R.string.set_nightMode, root, staged = true) {
        applyChoice(modeChoice, mode)
        applyChoice(startChoice, start)
        applyChoice(endChoice, end)
        changed(modeChoice.reload)
    }
}

// ---- 4. App animation (launchAnim) ----

private fun SettingsActivity.launchAnimGlyph(anim: String, tint: Int): Drawable =
    canvasDrawable(42f, 26f) { canvas, w, h ->
        val p =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = tint
                style = Paint.Style.STROKE
                strokeWidth = 1.5f * dp
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        val pad = 4f * dp
        val cx = w / 2f
        val cy = h / 2f
        when (anim) {
            "system" -> {
                p.alpha = 0x66
                canvas.drawRoundRect(pad, pad, w - pad, h - pad, 3.5f * dp, 3.5f * dp, p)
                p.alpha = 0xFF
                canvas.drawRoundRect(w * 0.28f, h * 0.26f, w * 0.72f, h * 0.74f, 2.5f * dp, 2.5f * dp, p)
            }
            "zoom" -> {
                p.style = Paint.Style.FILL
                p.alpha = 0x42
                canvas.drawRoundRect(w * 0.36f, h * 0.32f, w * 0.64f, h * 0.68f, 2f * dp, 2f * dp, p)
                p.style = Paint.Style.STROKE
                p.alpha = 0xFF
                canvas.drawRoundRect(pad * 1.4f, pad, w - pad * 1.4f, h - pad, 3.5f * dp, 3.5f * dp, p)
                canvas.drawLine(w * 0.28f, h * 0.26f, w * 0.36f, h * 0.35f, p)
                canvas.drawLine(w * 0.72f, h * 0.26f, w * 0.64f, h * 0.35f, p)
                canvas.drawLine(w * 0.28f, h * 0.74f, w * 0.36f, h * 0.65f, p)
                canvas.drawLine(w * 0.72f, h * 0.74f, w * 0.64f, h * 0.65f, p)
            }
            "reveal" -> {
                p.style = Paint.Style.FILL
                p.alpha = 0x45
                canvas.drawRoundRect(cx - 4f * dp, cy - 3f * dp, cx + 4f * dp, cy + 3f * dp, 1.5f * dp, 1.5f * dp, p)
                p.style = Paint.Style.STROKE
                p.alpha = 0x95
                canvas.drawRoundRect(cx - 9f * dp, cy - 6f * dp, cx + 9f * dp, cy + 6f * dp, 2f * dp, 2f * dp, p)
                p.alpha = 0xFF
                p.pathEffect = DashPathEffect(floatArrayOf(2.5f * dp, 2f * dp), 0f)
                canvas.drawRoundRect(pad, pad * 0.5f, w - pad, h - pad * 0.5f, 3f * dp, 3f * dp, p)
            }
            "circle" -> {
                canvas.clipRect(pad, pad * 0.5f, w - pad, h - pad * 0.5f)
                p.style = Paint.Style.FILL
                p.alpha = 0x42
                canvas.drawCircle(w * 0.3f, h * 0.7f, 12f * dp, p)
                p.alpha = 0xFF
                canvas.drawCircle(w * 0.3f, h * 0.7f, 3.5f * dp, p)
                p.style = Paint.Style.STROKE
                canvas.drawCircle(w * 0.3f, h * 0.7f, 12f * dp, p)
            }
            "fade" -> {
                p.style = Paint.Style.FILL
                p.alpha = 0x28
                canvas.drawRoundRect(pad, pad, w * 0.44f, h - pad, 2.5f * dp, 2.5f * dp, p)
                p.alpha = 0x62
                canvas.drawRoundRect(w * 0.32f, pad, w * 0.68f, h - pad, 2.5f * dp, 2.5f * dp, p)
                p.alpha = 0xC8
                canvas.drawRoundRect(w * 0.56f, pad, w - pad, h - pad, 2.5f * dp, 2.5f * dp, p)
            }
            "slideUp" -> {
                p.alpha = 0x66
                canvas.drawRoundRect(pad * 1.5f, pad, w - pad * 1.5f, h - pad, 3.5f * dp, 3.5f * dp, p)
                p.alpha = 0xFF
                canvas.drawLine(cx, h - pad * 1.6f, cx, pad * 1.6f, p)
                canvas.drawLine(cx - 3.5f * dp, pad * 2.5f, cx, pad * 1.6f, p)
                canvas.drawLine(cx + 3.5f * dp, pad * 2.5f, cx, pad * 1.6f, p)
            }
            "slideLeft" -> {
                p.alpha = 0x66
                canvas.drawRoundRect(pad * 1.5f, pad, w - pad * 1.5f, h - pad, 3.5f * dp, 3.5f * dp, p)
                p.alpha = 0xFF
                canvas.drawLine(w - pad * 2.6f, cy, pad * 2.6f, cy, p)
                canvas.drawLine(pad * 3.6f, cy - 3.5f * dp, pad * 2.6f, cy, p)
                canvas.drawLine(pad * 3.6f, cy + 3.5f * dp, pad * 2.6f, cy, p)
            }
            else -> {
                canvas.drawRoundRect(pad * 1.6f, pad * 1.2f, w - pad * 1.6f, h - pad * 1.2f, 3f * dp, 3f * dp, p)
                p.alpha = 0x80
                canvas.drawLine(cx - 5f * dp, cy, cx + 5f * dp, cy, p)
            }
        }
    }

internal fun SettingsActivity.lookAppAnimRow(): View {
    val animChoice = choiceOf("launchAnim")!!
    val current = looks.str("launchAnim")
    return thumbRow(
        getString(R.string.set_launchAnim),
        lookChoiceLabel(animChoice, current),
        launchAnimGlyph(current, m3.onSurface),
    ) {
        showAppAnimSheet()
    }
}

private fun SettingsActivity.showAppAnimSheet() {
    val animChoice = choiceOf("launchAnim")!!
    var chosen = looks.str("launchAnim")

    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    // Live animated mini-stage at top of sheet
    val appCard =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(0xFFFAFAF8.toInt(), 11 * dp)
            val p = (10 * dp).roundToInt()
            setPadding(p, p, p, p)
            addView(
                View(context).apply { background = rounded(m3.signal, 99 * dp) },
                LinearLayout.LayoutParams((44 * dp).roundToInt(), (6 * dp).roundToInt()),
            )
            addView(
                View(context).apply { background = rounded(0xFFD6D4CC.toInt(), 99 * dp) },
                LinearLayout.LayoutParams((86 * dp).roundToInt(), (6 * dp).roundToInt()).apply {
                    topMargin = (5 * dp).roundToInt()
                },
            )
        }

    // Circle's disc, grown from the middle of the stage behind the app card.
    val disc =
        View(this).apply {
            background = rounded(m3.signal, 99 * dp)
            alpha = 0f
        }

    fun playAnim(kind: String) {
        disc.animate().cancel()
        disc.alpha = 0f
        appCard.animate().cancel()
        appCard.animate().startDelay = 0
        appCard.scaleX = 1f
        appCard.scaleY = 1f
        appCard.alpha = 1f
        appCard.translationX = 0f
        appCard.translationY = 0f
        when (kind) {
            "none" -> Unit
            "zoom" -> {
                appCard.scaleX = 0.25f
                appCard.scaleY = 0.25f
                appCard.alpha = 0.2f
                appCard.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(320).start()
            }
            "reveal" -> {
                appCard.scaleX = 0.12f
                appCard.scaleY = 0.12f
                appCard.alpha = 0.5f
                appCard.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(360).start()
            }
            "fade" -> {
                appCard.alpha = 0f
                appCard.animate().alpha(1f).setDuration(360).start()
            }
            "circle" -> {
                disc.alpha = 1f
                disc.scaleX = 0.2f
                disc.scaleY = 0.2f
                disc
                    .animate()
                    .scaleX(9f)
                    .scaleY(9f)
                    .setDuration(320)
                    .withEndAction { disc.animate().alpha(0f).setDuration(240).start() }
                    .start()
                appCard.alpha = 0f
                appCard.animate().alpha(1f).setStartDelay(90).setDuration(260).start()
            }
            "slideUp" -> {
                appCard.translationY = 48 * dp
                appCard.alpha = 0.2f
                appCard.animate().translationY(0f).alpha(1f).setDuration(300).start()
            }
            "slideLeft" -> {
                appCard.translationX = 88 * dp
                appCard.alpha = 0.2f
                appCard.animate().translationX(0f).alpha(1f).setDuration(300).start()
            }
            else -> {
                appCard.scaleX = 0.78f
                appCard.scaleY = 0.78f
                appCard.translationY = 12 * dp
                appCard.alpha = 0f
                appCard.animate().scaleX(1f).scaleY(1f).translationY(0f).alpha(1f).setDuration(300).start()
            }
        }
    }

    val stageBox =
        FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, (64 * dp).roundToInt())
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER
                    repeat(4) { i ->
                        addView(
                            View(context).apply { background = rounded(withAlpha(Color.WHITE, 0x3A), 5 * dp) },
                            LinearLayout.LayoutParams((18 * dp).roundToInt(), (18 * dp).roundToInt()).apply {
                                if (i > 0) marginStart = (10 * dp).roundToInt()
                            },
                        )
                    }
                },
                FrameLayout.LayoutParams(-1, -1, Gravity.CENTER),
            )
            addView(disc, FrameLayout.LayoutParams((18 * dp).roundToInt(), (18 * dp).roundToInt(), Gravity.CENTER))
            addView(
                appCard,
                FrameLayout.LayoutParams((146 * dp).roundToInt(), (44 * dp).roundToInt(), Gravity.CENTER),
            )
        }
    val stage = sheetPreviewStage(stageBox, wallpaper = true) { playAnim(chosen) }
    val listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    fun rebuildList() {
        listHost.removeAllViews()
        val chosenIdx = animChoice.values.indexOf(chosen).coerceAtLeast(0)
        val items =
            animChoice.values.mapIndexed { idx, v ->
                VisualRadioItem(
                    title = choiceName(animChoice, idx),
                    summary = LAUNCH_ANIM_INFO[v]?.let(::getString),
                    drawable = launchAnimGlyph(v, if (idx == chosenIdx) m3.signal else m3.onSurface),
                )
            }
        listHost.addView(
            visualRadioList(items, chosenIdx) { idx ->
                chosen = animChoice.values[idx]
                applyChoice(animChoice, chosen)
                changed(animChoice.reload)
                rebuildList()
                playAnim(chosen)
            },
        )
    }

    root.addView(stage)
    root.addView(listHost, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() })
    rebuildList()
    compositeSheet(R.string.set_launchAnim, root, staged = false)
    stage.post { playAnim(chosen) }
}

// ---- Motion: Wiggle (Off / Held icon / All icons) ----

private val WIGGLE_INFO =
    mapOf("off" to R.string.wiggle_off_info, "held" to R.string.wiggle_held_info, "on" to R.string.wiggle_all_info)

private fun SettingsActivity.wiggleGlyph(value: String, tint: Int): Drawable =
    canvasDrawable(42f, 26f) { canvas, w, h ->
        val p =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = tint
                style = Paint.Style.STROKE
                strokeWidth = 1.5f * dp
            }
        val r = 3f * dp
        when (value) {
            "held" -> { // the picture off-centre, clipped by its disc
                val cx = w / 2f
                val cy = h / 2f
                val rad = h * 0.38f
                canvas.save()
                canvas.clipPath(Path().apply { addCircle(cx, cy, rad, Path.Direction.CW) })
                p.style = Paint.Style.FILL
                p.alpha = 0x80
                canvas.drawRoundRect(cx - rad * 0.2f, cy - rad * 0.35f, cx + rad * 0.9f, cy + rad * 0.75f, r, r, p)
                canvas.restore()
                p.style = Paint.Style.STROKE
                p.alpha = 0xFF
                canvas.drawCircle(cx, cy, rad, p)
            }
            "on" -> // three icons, rocking
            for (i in 0..2) {
                    val cx = w * (0.2f + 0.3f * i)
                    val s = h * 0.2f
                    canvas.save()
                    canvas.rotate(if (i % 2 == 0) -14f else 14f, cx, h / 2f)
                    canvas.drawRoundRect(cx - s, h / 2f - s, cx + s, h / 2f + s, r, r, p)
                    canvas.restore()
                }
            else -> { // one still icon, filled so it doesn't read as an empty checkbox
                val l = w / 2f - h * 0.32f
                val rr = w / 2f + h * 0.32f
                p.style = Paint.Style.FILL
                p.alpha = 0x55
                canvas.drawRoundRect(l, h * 0.18f, rr, h * 0.82f, r, r, p)
                p.style = Paint.Style.STROKE
                p.alpha = 0xFF
                canvas.drawRoundRect(l, h * 0.18f, rr, h * 0.82f, r, r, p)
            }
        }
    }

internal fun SettingsActivity.lookWiggleRow(): View {
    val c = choiceOf("wiggle")!!
    val cur = looks.str("wiggle")
    return thumbRow(getString(c.title), lookChoiceLabel(c, cur), wiggleGlyph(cur, m3.onSurface)) {
        var dlg: AlertDialog? = null
        val chosen = c.values.indexOf(cur).coerceAtLeast(0)
        val items =
            c.values.mapIndexed { i, v ->
                VisualRadioItem(
                    title = choiceName(c, i),
                    summary = WIGGLE_INFO[v]?.let(::getString),
                    drawable = wiggleGlyph(v, if (i == chosen) m3.signal else m3.onSurface),
                )
            }
        val list =
            visualRadioList(items, chosen) { i ->
                applyChoice(c, c.values[i])
                dlg?.dismiss()
                changed(c.reload)
            }
        dlg = compositeSheet(c.title, list, staged = false)
    }
}
