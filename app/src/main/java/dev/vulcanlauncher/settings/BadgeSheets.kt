package dev.vulcanlauncher.settings

import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.BadgeService
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.applyChoice
import dev.vulcanlauncher.icons.badgeOutline
import dev.vulcanlauncher.icons.outlinePath
import dev.vulcanlauncher.model.BadgeMode
import dev.vulcanlauncher.model.choiceName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.model.chunks
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import kotlin.math.roundToInt

/**
 * Picks 4 columns for a badge card grid when every card's longest single word fits inside [cardInnerTextPx] and
 * [longestLabelPx] fits within two lines, or falls back to 2×2 so large font scales and verbose locales never break
 * words mid-word or truncate.
 */
fun badgeShapeColumns(cardInnerTextPx: Float, longestWordPx: Float, longestLabelPx: Float = 0f): Int =
    if (longestWordPx > cardInnerTextPx || longestLabelPx > cardInnerTextPx * 1.9f) 2 else 4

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
    val colorChoice = choiceOf("badgeColor")!!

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
    ): Drawable =
        canvasDrawable(sizeDp, sizeDp) { canvas, w, h ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val r = RectF()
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

            val right = pos.endsWith("Right")
            val top = pos.startsWith("top")
            val baseRad = if (mode == BadgeMode.DOTS) isz * 0.135f else isz * 0.195f
            val br = (baseRad * scale).coerceIn(isz * 0.095f, isz * 0.27f)
            // Mirrors IconView.kt (over = 0.55r -> center sits 0.45r inside the icon edge).
            val cx = if (right) l + isz - br * 0.45f else l + br * 0.45f
            val cy = if (top) t + br * 0.45f else t + isz - br * 0.45f
            val rect =
                Rect((cx - br).roundToInt(), (cy - br).roundToInt(), (cx + br).roundToInt(), (cy + br).roundToInt())
            val path = outlinePath(badgeOutline(shape, pos), rect)

            if (mode == BadgeMode.DYNAMIC && avatar) {
                canvas.save()
                canvas.clipPath(path)
                p.color = 0xFF5B6CE2.toInt()
                canvas.drawRect(rect, p)
                p.color = 0xFFEEF1FF.toInt()
                canvas.drawCircle(cx, cy - br * 0.20f, br * 0.34f, p)
                canvas.drawCircle(cx, cy + br * 0.66f, br * 0.58f, p)
                canvas.restore()
            } else {
                p.color = badgeColor
                canvas.drawPath(path, p)
                if (mode != BadgeMode.DOTS) {
                    p.color = onColor(badgeColor)
                    p.textSize = br * 1.18f
                    p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    p.textAlign = Paint.Align.CENTER
                    val baseline = cy - (p.ascent() + p.descent()) / 2f
                    canvas.drawText(count.toString(), cx, baseline, p)
                }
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
            values.chunks(2).forEachIndexed { rowIdx, pair ->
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
        val colorKey = looks[colorChoice]
        // "From the app icon": the samples show each in their own icon's colour, the cards in the default red.
        val fromIcon = colorKey == "match"
        val badgeColor = if (fromIcon) Color.parseColor(colorChoice.default) else looks.color("badgeColor")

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
                                                ),
                                            )
                                            scaleType = ImageView.ScaleType.FIT_CENTER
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
                        3,
                        avatar = true,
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
