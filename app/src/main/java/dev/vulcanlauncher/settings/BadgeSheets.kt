package dev.vulcanlauncher.settings

import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.BadgeService
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.applyChoice
import dev.vulcanlauncher.icons.badgeAxisCenter
import dev.vulcanlauncher.icons.badgeOutline
import dev.vulcanlauncher.icons.lightenBadgeColor
import dev.vulcanlauncher.icons.mainColor
import dev.vulcanlauncher.icons.outlinePath
import dev.vulcanlauncher.icons.shapeOutline
import dev.vulcanlauncher.model.BadgeMode
import dev.vulcanlauncher.model.choiceName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Picks 4 columns for a badge card grid when every card's longest single word fits inside [cardInnerTextPx] and
 * [longestLabelPx] fits within two lines, or falls back to 2×2 so large font scales and verbose locales never break
 * words mid-word or truncate.
 */
fun badgeShapeColumns(cardInnerTextPx: Float, longestWordPx: Float, longestLabelPx: Float = 0f): Int =
    if (longestWordPx > cardInnerTextPx || longestLabelPx > cardInnerTextPx * 1.9f) 2 else 4

/** Picks one key from [systemKeys] (falling back to [allKeys]) using [seed], or null when both are empty. */
fun pickPreviewAppKey(systemKeys: List<String>, allKeys: List<String>, seed: Int): String? {
    val pool = systemKeys.ifEmpty { allKeys }
    if (pool.isEmpty()) return null
    return pool[Math.floorMod(seed, pool.size)]
}

/**
 * Direct single-screen Notification badges settings page (docs/SETTINGS-PATTERNS.md).
 *
 * Only 5 real settings (`badges`, `badgePos`, `badgeShape`, `badgeSize`, `badgeColor`), so everything lives directly on
 * one live screen with zero nested picker dialogs (only Color opens Vulcan's shared [pickColor] sheet).
 */
fun SettingsActivity.badgesPage(list: LinearLayout) {
    val styleChoice = choiceOf("badges")!!
    val posChoice = choiceOf("badgePos")!!
    val shapeChoice = choiceOf("badgeShape")!!
    val sizeChoice = choiceOf("badgeSize")!!
    val insetChoice = choiceOf("badgeInset")!!
    val colorChoice = choiceOf("badgeColor")!!

    // Pick one random personal-profile system app icon per open in a single pass (never hardcoded).
    val demoSeed = Random.nextInt()
    val personalKeys = ArrayList<String>()
    val systemKeys = ArrayList<String>()
    for (app in home.repo.apps.values) {
        if (home.repo.spaces.isWork(app) || home.repo.spaces.isPrivate(app)) continue
        personalKeys += app.key
        if ((app.info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0) systemKeys += app.key
    }
    val demoApp = pickPreviewAppKey(systemKeys, personalKeys, demoSeed)?.let { home.repo.app(it) }
    val demoIcon: Drawable? =
        demoApp?.let { app ->
            runCatching { home.repo.icon(app).let { d -> d.constantState?.newDrawable(resources)?.mutate() ?: d } }
                .getOrNull()
        }
    // Computed lazily so fixed-colour badge modes never decode a 16x16 software bitmap.
    val demoIconColor: Int? by
        lazy(LazyThreadSafetyMode.NONE) {
            demoIcon?.let { d ->
                runCatching {
                    val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                    try {
                        val prev = d.copyBounds()
                        d.setBounds(0, 0, 16, 16)
                        d.draw(Canvas(bmp))
                        d.bounds = prev
                        val px = IntArray(16 * 16).also { bmp.getPixels(it, 0, 16, 0, 0, 16, 16) }
                        mainColor(px)
                    } finally {
                        bmp.recycle()
                    }
                }
                    .getOrNull()
            }
        }
    val demoShapePoints = shapeOutline(looks.str("shape"))
    val boldTypeface = Typeface.create("sans-serif", Typeface.BOLD)
    var sweptOnce = false

    val previewHolder = FrameLayout(this)
    val bannerHolder = FrameLayout(this)
    val styleHolder = FrameLayout(this).apply { tag = "badges" }
    val appearHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    val hMargin = (16 * dp).roundToInt()
    list.addView(
        previewHolder,
        LinearLayout.LayoutParams(-1, -2).apply { setMargins(hMargin, (4 * dp).roundToInt(), hMargin, 0) },
    )
    list.addView(
        bannerHolder,
        LinearLayout.LayoutParams(-1, -2).apply { setMargins(hMargin, (6 * dp).roundToInt(), hMargin, 0) },
    )
    panel(list, null, listOf(styleHolder))
    list.addView(appearHolder, LinearLayout.LayoutParams(-1, -2))

    fun hasNotificationAccess(): Boolean {
        val cn = ComponentName(this, BadgeService::class.java)
        return if (Build.VERSION.SDK_INT >= 27) {
            runCatching {
                    getSystemService(android.app.NotificationManager::class.java)
                        .isNotificationListenerAccessGranted(cn)
                }
                .getOrDefault(false)
        } else {
            val listeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
            cn.flattenToString() in listeners || cn.flattenToShortString() in listeners
        }
    }

    fun badgeScaleOf(sizeKey: String) =
        when (sizeKey) {
            "small" -> 0.8f
            "large" -> 1.3f
            else -> 1f
        }

    fun shortStyleLabel(key: String) =
        when (key) {
            "numeric" -> getString(R.string.badges_numeric_short)
            "dynamic" -> getString(R.string.badges_dynamic_short)
            else -> choiceName(styleChoice, styleChoice.values.indexOf(key).coerceAtLeast(0))
        }

    fun drawPreviewBadge(
        canvas: Canvas,
        p: Paint,
        path: Path,
        badgeRect: Rect,
        cx: Float,
        cy: Float,
        br: Float,
        showsDyn: Boolean,
        lightFill: Int,
        ink: Int,
        countText: String?,
    ) {
        if (showsDyn) {
            canvas.save()
            canvas.clipPath(path)
            p.color = 0xFF5B6CE2.toInt()
            canvas.drawRect(badgeRect, p)
            p.color = 0xFFEEF1FF.toInt()
            canvas.drawCircle(cx, cy - br * 0.20f, br * 0.34f, p)
            canvas.drawCircle(cx, cy + br * 0.66f, br * 0.58f, p)
            canvas.restore()
            return
        }
        p.color = lightFill
        canvas.drawPath(path, p)
        if (countText != null) {
            p.color = ink
            p.textSize = br * 1.18f
            p.typeface = boldTypeface
            p.textAlign = Paint.Align.CENTER
            val baseline = cy - (p.ascent() + p.descent()) / 2f
            canvas.drawText(countText, cx, baseline, p)
        }
    }

    fun badgeIconDrawable(
        sizeDp: Float,
        iconBg: Int,
        glyph: Int, // 0=none, 1=chat, 2=mail, 3=cal
        mode: BadgeMode,
        pos: String,
        shape: String,
        scale: Float,
        badgeColor: Int,
        count: Int,
        avatar: Boolean,
        insetDpOf: () -> Float = { 0f },
    ): Drawable {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = RectF()
        val rect = Rect()
        val right = pos.endsWith("Right")
        val top = pos.startsWith("top")
        val showsDyn = mode == BadgeMode.DYNAMIC && avatar
        val badgeShapePoints = badgeOutline(shape, pos)
        val lightFill = lightenBadgeColor(badgeColor)
        val ink = onColor(lightFill)
        val countText = if (mode != BadgeMode.DOTS && !showsDyn) count.toString() else null
        var cachedPath: Path? = null
        var prevL = Int.MIN_VALUE
        var prevT = Int.MIN_VALUE
        var prevR = Int.MIN_VALUE
        var prevB = Int.MIN_VALUE
        return canvasDrawable(sizeDp, sizeDp) { canvas, w, h ->
            val s = minOf(w, h)
            val pad = s * 0.11f
            val isz = s - pad * 2f
            val l = (w - isz) / 2f
            val t = (h - isz) / 2f

            // App icon blank
            p.color = iconBg
            r.set(l, t, l + isz, t + isz)
            canvas.drawRoundRect(r, isz * 0.28f, isz * 0.28f, p)

            // Crisp vector glyph for preview stage icons
            if (glyph != 0) {
                p.color = withAlpha(Color.WHITE, 0xF0)
                when (glyph) {
                    1 -> { // Chat bubble
                        r.set(l + isz * 0.22f, t + isz * 0.26f, l + isz * 0.78f, t + isz * 0.68f)
                        canvas.drawRoundRect(r, isz * 0.14f, isz * 0.14f, p)
                        val tail =
                            Path().apply {
                                moveTo(l + isz * 0.34f, t + isz * 0.65f)
                                lineTo(l + isz * 0.26f, t + isz * 0.78f)
                                lineTo(l + isz * 0.48f, t + isz * 0.65f)
                                close()
                            }
                        canvas.drawPath(tail, p)
                    }
                    2 -> { // Envelope
                        r.set(l + isz * 0.20f, t + isz * 0.29f, l + isz * 0.80f, t + isz * 0.71f)
                        canvas.drawRoundRect(r, isz * 0.08f, isz * 0.08f, p)
                        p.style = Paint.Style.STROKE
                        p.strokeWidth = isz * 0.06f
                        p.color = iconBg
                        val v =
                            Path().apply {
                                moveTo(l + isz * 0.23f, t + isz * 0.33f)
                                lineTo(l + isz * 0.50f, t + isz * 0.54f)
                                lineTo(l + isz * 0.77f, t + isz * 0.33f)
                            }
                        canvas.drawPath(v, p)
                        p.style = Paint.Style.FILL
                    }
                    3 -> { // Calendar
                        r.set(l + isz * 0.22f, t + isz * 0.22f, l + isz * 0.78f, t + isz * 0.78f)
                        canvas.drawRoundRect(r, isz * 0.11f, isz * 0.11f, p)
                        p.color = withAlpha(Color.BLACK, 0x26)
                        r.set(l + isz * 0.22f, t + isz * 0.22f, l + isz * 0.78f, t + isz * 0.38f)
                        canvas.drawRoundRect(r, isz * 0.08f, isz * 0.08f, p)
                        p.color = iconBg
                        p.textSize = isz * 0.30f
                        p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        p.textAlign = Paint.Align.CENTER
                        canvas.drawText(
                            "7",
                            l + isz * 0.5f,
                            t + isz * 0.68f,
                            p,
                        )
                    }
                }
            }

            if (mode == BadgeMode.OFF) return@canvasDrawable

            val baseRad = if (mode == BadgeMode.DOTS) isz * 0.135f else isz * 0.195f
            val br = (baseRad * scale).coerceIn(isz * 0.095f, isz * 0.27f)
            val over = br * 0.55f
            // Scale the dp offset relative to a typical 64 dp icon so preview proportions match home/drawer.
            val insetPx = if (showsDyn) 0f else insetDpOf() * (isz / 64f)
            val cx = badgeAxisCenter(if (right) l + isz else l, br, over, over, insetPx, atEnd = right)
            val cy = badgeAxisCenter(if (top) t else t + isz, br, over, over, insetPx, atEnd = !top)
            val l2 = (cx - br).roundToInt()
            val t2 = (cy - br).roundToInt()
            val r2 = (cx + br).roundToInt()
            val b2 = (cy + br).roundToInt()
            if (cachedPath == null || l2 != prevL || t2 != prevT || r2 != prevR || b2 != prevB) {
                prevL = l2
                prevT = t2
                prevR = r2
                prevB = b2
                rect.set(l2, t2, r2, b2)
                cachedPath = outlinePath(badgeShapePoints, rect)
            }
            drawPreviewBadge(canvas, p, cachedPath!!, rect, cx, cy, br, showsDyn, lightFill, ink, countText)
        }
    }

    fun posGrid(currentPos: String, enabled: Boolean, onPick: (String) -> Unit): View {
        val values = posChoice.values
        val currentIdx = values.indexOf(currentPos).coerceAtLeast(0)
        return LinearLayout(this).apply {
            tag = "badgePos"
            orientation = LinearLayout.VERTICAL
            val hPad = (16 * dp).roundToInt()
            setPaddingRelative(hPad, (8 * dp).roundToInt(), hPad, (9 * dp).roundToInt())
            addView(
                LinearLayout(context).apply {
                    setPadding(0, 0, 0, (6 * dp).roundToInt())
                    addView(
                        text(getString(posChoice.title), 14.5f, if (enabled) m3.onSurface else m3.onSurfaceVariant),
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (12 * dp).roundToInt() },
                    )
                    addView(
                        text(choiceName(posChoice, currentIdx), 13f, m3.onSurfaceVariant).apply {
                            gravity = Gravity.END
                            textAlignment = View.TEXT_ALIGNMENT_VIEW_END
                        },
                    )
                },
            )
            val gap = (6 * dp).roundToInt()
            values.chunked(2).forEachIndexed { rowIdx, pair ->
                val row =
                    LinearLayout(context).apply {
                        // Corner labels ("Top left", "Top right") are physical screen corners: keep left on the left in
                        // RTL.
                        layoutDirection = View.LAYOUT_DIRECTION_LTR
                        isBaselineAligned = false
                        pair.forEachIndexed { colIdx, key ->
                            val i = rowIdx * 2 + colIdx
                            val selected = key == currentPos
                            val bg = chipFace(selected, enabled, radius = 11 * dp)
                            addView(
                                text(choiceName(posChoice, i), 13f, chipInk(selected, enabled), medium = true).apply {
                                    gravity = Gravity.CENTER
                                    textDirection = View.TEXT_DIRECTION_LOCALE
                                    minimumHeight = (48 * dp).roundToInt()
                                    setPadding(
                                        (8 * dp).roundToInt(),
                                        (4 * dp).roundToInt(),
                                        (8 * dp).roundToInt(),
                                        (4 * dp).roundToInt(),
                                    )
                                    background = if (enabled) pressable(bg, 11 * dp) else bg
                                    isEnabled = enabled
                                    radioAccessibility(selected)
                                    setOnClickListener {
                                        if (enabled) {
                                            tick()
                                            onPick(key)
                                        }
                                    }
                                },
                                LinearLayout.LayoutParams(0, -2, 1f).apply { if (colIdx > 0) marginStart = gap },
                            )
                        }
                    }
                addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (rowIdx > 0) topMargin = gap })
            }
        }
    }

    lateinit var renderAll: () -> Unit
    renderAll = render@{
        val styleKey = looks[styleChoice]
        val mode = BadgeMode.of(styleKey)
        val enabled = mode.shows
        val pos = looks[posChoice]
        val shape = looks[shapeChoice]
        val sizeKey = looks[sizeChoice]
        val scale = badgeScaleOf(sizeKey)
        val insetKey = looks[insetChoice]
        val insetTargetDp = insetKey.toFloatOrNull() ?: 0f
        var animInsetDp = if (!sweptOnce && insetTargetDp > 0f && ValueAnimator.areAnimatorsEnabled()) 0f else insetTargetDp
        val insetIdx = insetChoice.values.indexOf(insetKey).coerceAtLeast(0)
        val colorKey = looks[colorChoice]
        // "From the app icon": the samples show each in their own icon's colour, the cards in the default red.
        val fromIcon = colorKey == "match"
        val badgeColor = if (fromIcon) Color.parseColor(colorChoice.default) else looks.color("badgeColor")
        val previewIcons = mutableListOf<ImageView>()

        // 1. Live 3-icon wallpaper preview
        val samples =
            listOf(
                Triple(getString(R.string.badge_sample_messages), 0xFF4E8F3A.toInt(), 1 to 4),
                Triple(getString(R.string.badge_sample_mail), 0xFF3B82F6.toInt(), 2 to 12),
                Triple(getString(R.string.badge_sample_calendar), 0xFFE8721C.toInt(), 3 to 1),
            )
        val iconSide = scaledPreviewHeight(fraction = 0.065f, minDp = 42f, maxDp = 48f)
        val previewContent =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER
                        samples.forEachIndexed { idx, (label, tint, pair) ->
                            val (glyph, count) = pair
                            addView(
                                LinearLayout(context).apply {
                                    orientation = LinearLayout.VERTICAL
                                    gravity = Gravity.CENTER_HORIZONTAL
                                    addView(
                                        ImageView(context).apply {
                                            setImageDrawable(
                                                badgeIconDrawable(
                                                    46f,
                                                    tint,
                                                    glyph,
                                                    mode,
                                                    pos,
                                                    shape,
                                                    scale,
                                                    if (fromIcon) tint else badgeColor,
                                                    count,
                                                    avatar = idx == 0,
                                                    insetDpOf = { animInsetDp },
                                                ),
                                            )
                                            scaleType = ImageView.ScaleType.FIT_CENTER
                                            if (mode != BadgeMode.DYNAMIC || idx != 0) previewIcons += this
                                        },
                                        LinearLayout.LayoutParams(iconSide, iconSide),
                                    )
                                    addView(
                                        text(label, 11f, withAlpha(Color.WHITE, 0xEC), medium = true).apply {
                                            gravity = Gravity.CENTER_HORIZONTAL
                                            maxLines = 1
                                            ellipsize = TextUtils.TruncateAt.END
                                            setPadding(
                                                (2 * dp).roundToInt(),
                                                (3 * dp).roundToInt(),
                                                (2 * dp).roundToInt(),
                                                0,
                                            )
                                        },
                                        LinearLayout.LayoutParams(-2, -2),
                                    )
                                },
                                LinearLayout.LayoutParams(0, -2, 1f),
                            )
                        }
                    },
                    LinearLayout.LayoutParams(-1, -2),
                )
                // Off: no caption, the note under the style cards already says so.
                val caption =
                    when (mode) {
                        BadgeMode.OFF -> null
                        BadgeMode.DYNAMIC -> getString(R.string.badges_preview_dynamic)
                        else ->
                            listOf(
                                    shortStyleLabel(styleKey),
                                    choiceName(posChoice, posChoice.values.indexOf(pos).coerceAtLeast(0)),
                                    choiceName(shapeChoice, shapeChoice.values.indexOf(shape).coerceAtLeast(0)),
                                    choiceName(sizeChoice, sizeChoice.values.indexOf(sizeKey).coerceAtLeast(0)),
                                )
                                .joinToString(" · ")
                    }
                if (caption != null)
                    addView(
                        text(caption, 11.5f, withAlpha(Color.WHITE, 0xCC)).apply {
                            gravity = Gravity.CENTER
                            setPadding(0, (4 * dp).roundToInt(), 0, 0)
                        },
                    )
            }
        previewHolder.removeAllViews()
        previewHolder.addView(
            sheetPreviewStage(previewContent, wallpaper = true).apply {
                setPadding((12 * dp).roundToInt(), (9 * dp).roundToInt(), (12 * dp).roundToInt(), (8 * dp).roundToInt())
            },
            FrameLayout.LayoutParams(-1, -2),
        )

        // 2. Contextual notification access banner (only when badges are ON and permission is not yet granted)
        bannerHolder.removeAllViews()
        val granted = hasNotificationAccess()
        if (enabled && granted && BadgeService.instance == null) {
            runCatching {
                android.service.notification.NotificationListenerService.requestRebind(
                    ComponentName(this, BadgeService::class.java),
                )
            }
        }
        val needsPerm = enabled && !granted
        bannerHolder.visibility = if (needsPerm) View.VISIBLE else View.GONE
        if (needsPerm) {
            val allowBtn =
                text(getString(R.string.perm_allow), 13f, onColor(tabFill()), medium = true).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = (48 * dp).roundToInt()
                    minWidth = (48 * dp).roundToInt()
                    setPadding(
                        (14 * dp).roundToInt(),
                        (6 * dp).roundToInt(),
                        (14 * dp).roundToInt(),
                        (6 * dp).roundToInt(),
                    )
                    background = pressable(rounded(tabFill(), 18 * dp), 18 * dp)
                    setOnClickListener {
                        tick()
                        runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                            .onFailure { toast(R.string.no_app_handles) }
                    }
                }
            val banner =
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = rounded(m3.well, 16 * dp, m3.signal, 1.2f * dp)
                    setPaddingRelative(
                        (14 * dp).roundToInt(),
                        (10 * dp).roundToInt(),
                        (12 * dp).roundToInt(),
                        (10 * dp).roundToInt(),
                    )
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(text(getString(R.string.badges_perm_title), 14f, m3.onSurface, medium = true))
                            addView(text(getString(R.string.badges_perm_info), 12.5f, m3.onSurfaceVariant))
                        },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (10 * dp).roundToInt() },
                    )
                    addView(allowBtn, LinearLayout.LayoutParams(-2, -2))
                }
            bannerHolder.addView(banner, FrameLayout.LayoutParams(-1, -2))
        }

        val labelPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 12.5f * resources.displayMetrics.scaledDensity
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        val panelWidthPx = minOf(resources.displayMetrics.widthPixels, (640 * dp).roundToInt()) - (32 * dp)
        fun cardGridColumns(cards: List<VisualCardItem>, outerInsetDp: Float): Int {
            val fourColCardInnerPx = (panelWidthPx - (outerInsetDp * dp) - (24 * dp)) / 4f - (16 * dp)
            val longestWordPx =
                cards.flatMap { it.label.split(Regex("\\s+")) }.maxOfOrNull { labelPaint.measureText(it) } ?: 0f
            val longestLabelPx = cards.maxOfOrNull { labelPaint.measureText(it.label) } ?: 0f
            return badgeShapeColumns(fourColCardInnerPx, longestWordPx, longestLabelPx)
        }

        // 3. Badge style visual cards (4-up, falling back to 2x2 when labels would wrap mid-word)
        val styleCards =
            styleChoice.values.map { key ->
                VisualCardItem(
                    shortStyleLabel(key),
                    badgeIconDrawable(
                        30f,
                        m3.onSurfaceVariant,
                        0,
                        BadgeMode.of(key),
                        pos,
                        shape,
                        1.0f,
                        badgeColor,
                        count = 3,
                        avatar = true,
                        insetDpOf = { animInsetDp },
                    ),
                )
            }
        val styleCols = cardGridColumns(styleCards, outerInsetDp = 16f)
        styleHolder.removeAllViews()
        styleHolder.addView(
            visualCardGrid(styleCards, styleChoice.values.indexOf(styleKey).coerceAtLeast(0), columns = styleCols) { idx
                    ->
                    applyChoice(styleChoice, styleChoice.values[idx])
                    renderAll()
                }
                .apply {
                    val p = (8 * dp).roundToInt()
                    setPadding(p, p, p, p)
                },
            FrameLayout.LayoutParams(-1, -2),
        )

        // 4. Appearance panel (Position, Shape, Size, Color): folded away while badges are off, so the page isn't a
        // block of controls that do nothing.
        appearHolder.removeAllViews()
        if (!enabled) {
            appearHolder.addView(
                text(getString(R.string.badges_pick_style), 13f, m3.onSurfaceVariant).apply {
                    gravity = Gravity.CENTER
                    val h = (24 * dp).roundToInt()
                    setPaddingRelative(h, (14 * dp).roundToInt(), h, (8 * dp).roundToInt())
                },
                LinearLayout.LayoutParams(-1, -2),
            )
            return@render
        }
        val rows = mutableListOf<View>()
        rows +=
            posGrid(pos, enabled) { picked ->
                applyChoice(posChoice, picked)
                renderAll()
            }

        val shapeCards =
            shapeChoice.values.mapIndexed { i, sh ->
                VisualCardItem(
                    choiceName(shapeChoice, i),
                    badgeIconDrawable(
                        28f,
                        m3.onSurfaceVariant,
                        0,
                        BadgeMode.DOTS,
                        pos,
                        sh,
                        1.25f,
                        badgeColor,
                        3,
                        avatar = false,
                    ),
                )
            }
        val shapeIdx = shapeChoice.values.indexOf(shape).coerceAtLeast(0)
        val shapeCols = cardGridColumns(shapeCards, outerInsetDp = 32f)
        rows +=
            LinearLayout(this).apply {
                tag = "badgeShape"
                orientation = LinearLayout.VERTICAL
                val hPad = (16 * dp).roundToInt()
                setPaddingRelative(hPad, (8 * dp).roundToInt(), hPad, (9 * dp).roundToInt())
                addView(
                    LinearLayout(context).apply {
                        setPadding(0, 0, 0, (6 * dp).roundToInt())
                        addView(
                            text(
                                getString(shapeChoice.title),
                                14.5f,
                                if (enabled) m3.onSurface else m3.onSurfaceVariant,
                            ),
                            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (12 * dp).roundToInt() },
                        )
                        addView(
                            text(choiceName(shapeChoice, shapeIdx), 13f, m3.onSurfaceVariant).apply {
                                gravity = Gravity.END
                                textAlignment = View.TEXT_ALIGNMENT_VIEW_END
                            },
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                    },
                )
                addView(
                    visualCardGrid(shapeCards, shapeIdx, columns = shapeCols, enabled = enabled) { idx ->
                        applyChoice(shapeChoice, shapeChoice.values[idx])
                        renderAll()
                    },
                    LinearLayout.LayoutParams(-1, -2),
                )
            }

        val sizeLabels = sizeChoice.values.indices.map { choiceName(sizeChoice, it) }
        val sizeIdx = sizeChoice.values.indexOf(sizeKey).coerceAtLeast(0)
        rows +=
            segmentedRow(
                    getString(sizeChoice.title),
                    sizeLabels,
                    sizeIdx,
                    enabled = enabled,
                ) { idx ->
                    applyChoice(sizeChoice, sizeChoice.values[idx])
                    renderAll()
                }
                .apply {
                    tag = "badgeSize"
                    setPaddingRelative(
                        (16 * dp).roundToInt(),
                        (7 * dp).roundToInt(),
                        (16 * dp).roundToInt(),
                        (8 * dp).roundToInt(),
                    )
                }

        val demoSizePx = (66 * dp).roundToInt()
        val demoFill = if (fromIcon && demoIconColor != null) demoIconColor!! else badgeColor
        val demoLightFill = lightenBadgeColor(demoFill)
        val demoInk = onColor(demoLightFill)
        val demoBadgePoints = badgeOutline(shape, pos)
        val demoShowsDyn = mode == BadgeMode.DYNAMIC
        val demoCountText = if (mode == BadgeMode.NUMERIC) "4" else null
        val demoRight = pos.endsWith("Right")
        val demoTop = pos.startsWith("top")
        val insetDemoView =
            object : View(this) {
                private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                private val guidePaint =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 1f * dp
                        color = m3.outlineVariant
                        pathEffect = DashPathEffect(floatArrayOf(3f * dp, 3f * dp), 0f)
                    }
                private val iconRect = Rect()
                private val iconRectF = RectF()
                private val badgeRect = Rect()
                private var guidePath: Path? = null
                private var guideW = -1
                private var guideH = -1
                private var badgePath: Path? = null
                private var prevL = Int.MIN_VALUE
                private var prevT = Int.MIN_VALUE
                private var prevR = Int.MIN_VALUE
                private var prevB = Int.MIN_VALUE
                private var animator: ValueAnimator? = null

                fun animateInsetTo(target: Float, fromStart: Float = animInsetDp) {
                    animator?.cancel()
                    if (!ValueAnimator.areAnimatorsEnabled() || kotlin.math.abs(target - fromStart) < 0.01f) {
                        animInsetDp = target
                        invalidate()
                        previewIcons.forEach { it.invalidate() }
                        return
                    }
                    animator =
                        ValueAnimator.ofFloat(fromStart, target).apply {
                            duration = 200L
                            interpolator = DecelerateInterpolator()
                            addUpdateListener {
                                val next = it.animatedValue as Float
                                if (kotlin.math.abs(next - animInsetDp) >= 0.02f || next == target) {
                                    animInsetDp = next
                                    invalidate()
                                    previewIcons.forEach { iv -> iv.invalidate() }
                                }
                            }
                            start()
                        }
                }

                override fun onDetachedFromWindow() {
                    animator?.cancel()
                    animator = null
                    super.onDetachedFromWindow()
                }

                override fun onDraw(canvas: Canvas) {
                    val s = minOf(width, height).toFloat()
                    val isz = s * 0.72f
                    val l = (width - isz) / 2f
                    val t = (height - isz) / 2f
                    if (width != guideW || height != guideH) {
                        guideW = width
                        guideH = height
                        iconRect.set(l.roundToInt(), t.roundToInt(), (l + isz).roundToInt(), (t + isz).roundToInt())
                        iconRectF.set(iconRect)
                        guidePath = demoShapePoints?.let { outlinePath(it, iconRect) }
                    }

                    // Draw dashed outer boundary guide in the user's selected icon shape.
                    val gPath = guidePath
                    if (gPath != null) canvas.drawPath(gPath, guidePaint)
                    else {
                        val cr = isz * 0.24f
                        canvas.drawRoundRect(iconRectF, cr, cr, guidePaint)
                    }

                    // Draw the dynamically picked system app icon (already rendered with the user's selected shape).
                    val icon = demoIcon
                    if (icon != null) {
                        icon.bounds = iconRect
                        icon.draw(canvas)
                    } else {
                        paint.color = m3.onSurfaceVariant
                        if (gPath != null) canvas.drawPath(gPath, paint)
                        else {
                            val cr = isz * 0.24f
                            canvas.drawRoundRect(iconRectF, cr, cr, paint)
                        }
                    }

                    if (mode == BadgeMode.OFF) return
                    val br = isz * 0.16f * scale * (if (mode == BadgeMode.DOTS) 0.8f else 1.25f)
                    val over = br * 0.55f
                    val insetPx = if (demoShowsDyn) 0f else animInsetDp * (isz / 64f)
                    val cx = badgeAxisCenter(if (demoRight) l + isz else l, br, over, over, insetPx, atEnd = demoRight)
                    val cy = badgeAxisCenter(if (demoTop) t else t + isz, br, over, over, insetPx, atEnd = !demoTop)
                    val l2 = (cx - br).roundToInt()
                    val t2 = (cy - br).roundToInt()
                    val r2 = (cx + br).roundToInt()
                    val b2 = (cy + br).roundToInt()
                    if (badgePath == null || l2 != prevL || t2 != prevT || r2 != prevR || b2 != prevB) {
                        prevL = l2
                        prevT = t2
                        prevR = r2
                        prevB = b2
                        badgeRect.set(l2, t2, r2, b2)
                        badgePath = outlinePath(demoBadgePoints, badgeRect)
                    }
                    drawPreviewBadge(
                        canvas,
                        paint,
                        badgePath!!,
                        badgeRect,
                        cx,
                        cy,
                        br,
                        demoShowsDyn,
                        demoLightFill,
                        demoInk,
                        demoCountText,
                    )
                }
            }
                .apply {
                    background = rounded(m3.well, 14 * dp)
                    contentDescription = demoApp?.let { home.repo.label(it) } ?: getString(insetChoice.title)
                }

        var lastInsetIdx = insetIdx
        val insetSlider =
            sheetSlider(
                    title = getString(insetChoice.title),
                    valueText = choiceName(insetChoice, insetIdx),
                    max = insetChoice.values.lastIndex,
                    progress = insetIdx,
                    enabled = enabled,
                ) { idx, valView ->
                    if (idx == lastInsetIdx) return@sheetSlider
                    lastInsetIdx = idx
                    val v = insetChoice.values[idx]
                    val targetDp = v.toFloatOrNull() ?: 0f
                    valView.text = choiceName(insetChoice, idx)
                    applyChoice(insetChoice, v)
                    insetDemoView.animateInsetTo(targetDp)
                }
                .apply { tag = "badgeInset" }

        rows +=
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(
                    (16 * dp).roundToInt(),
                    (8 * dp).roundToInt(),
                    (16 * dp).roundToInt(),
                    (8 * dp).roundToInt(),
                )
                addView(
                    insetSlider,
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (12 * dp).roundToInt() },
                )
                addView(insetDemoView, LinearLayout.LayoutParams(demoSizePx, demoSizePx))
            }

        if (!sweptOnce) {
            sweptOnce = true
            if (insetTargetDp > 0f && ValueAnimator.areAnimatorsEnabled()) {
                insetDemoView.post { insetDemoView.animateInsetTo(insetTargetDp, fromStart = 0f) }
            }
        }

        rows +=
            colorLinkRow(
                    colorChoice,
                    colorKey,
                    enabled = enabled,
                    disabledSummary = getString(R.string.badges_off_unused),
                ) { picked ->
                    applyChoice(colorChoice, picked)
                    renderAll()
                }
                .apply { tag = "badgeColor" }

        appearHolder.removeAllViews()
        panel(appearHolder, null, rows)
    }

    renderAll()
}
