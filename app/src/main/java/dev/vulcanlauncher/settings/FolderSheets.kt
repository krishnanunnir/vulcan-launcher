package dev.vulcanlauncher.settings

import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.applyChoice
import dev.vulcanlauncher.home.FolderIcon
import dev.vulcanlauncher.home.PREVIEWS
import dev.vulcanlauncher.home.resolveFolderIconDp
import dev.vulcanlauncher.home.resolveFolderIconTint
import dev.vulcanlauncher.icons.shapePath
import dev.vulcanlauncher.model.Choice
import dev.vulcanlauncher.model.choiceName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.well
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Consolidated Folders settings rows & interactive bottom sheets (docs/SETTINGS-PATTERNS.md).
 *
 * Four focused rows cover all 18 folder settings with zero nested sub-dialogs (except shared [pickColor]):
 * - [folderIconRow]: closed folder on home screen (`folderPreview+folderBg+folderClip+folderFirstBig+folderIconColor`).
 * - [folderWindowRow]: opened folder window (`folderWindow+folderScroll+folderColor+folderAlpha+folderRadius`).
 * - [folderGridRow]: open folder grid layout (`folderCols+folderRows`).
 * - [folderLabelsRow]: folder icons, title & app labels
 *   (`folderIconSize+folderNames+folderLabelSize+folderLabelFont+folderLabelColor`).
 */
private val FOLDER_PALETTE =
    intArrayOf(
        0xFFE8721C.toInt(),
        0xFF4E8F3A.toInt(),
        0xFF3B82F6.toInt(),
        0xFFD97706.toInt(),
        0xFF8B5CF6.toInt(),
        0xFF14B8A6.toInt(),
        0xFFEC4899.toInt(),
        0xFF0EA5E9.toInt(),
        0xFF84CC16.toInt(),
    )

private val FOLDER_BG_DISPLAY_ORDER =
    listOf("icon", "circle", "disc", "platform", "square", "squircle", "border", "none")

private fun SettingsActivity.choiceLabel(c: Choice, value: String): String {
    val i = c.values.indexOf(value).coerceAtLeast(0)
    return choiceName(c, i)
}

private fun SettingsActivity.folderPreviewIcons(): List<Drawable> = FOLDER_PALETTE.map { tint ->
    canvasDrawable(24f, 24f) { canvas, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val pad = w * 0.06f
        p.color = tint
        canvas.drawRoundRect(pad, pad, w - pad, h - pad, w * 0.26f, w * 0.26f, p)
        p.color = withAlpha(Color.WHITE, 0xCC)
        canvas.drawCircle(w * 0.5f, h * 0.5f, w * 0.16f, p)
    }
}

private fun SettingsActivity.folderTintColor(
    iconColorKey: String,
    windowColorKey: String,
    alphaPct: Int,
    border: Boolean = false,
): Int {
    val fallback = if (border && m3.dark) m3.onSurfaceVariant else m3.surfaceHigh
    val base =
        if (windowColorKey == "system") fallback
        else runCatching { Color.parseColor(windowColorKey) }.getOrDefault(fallback)
    return resolveFolderIconTint(iconColorKey, base, alphaPct) {
        runCatching { Color.parseColor(it) }.getOrNull()
    }
}

private fun SettingsActivity.folderIconPreviewDrawable(
    preview: String,
    bg: String,
    clip: String,
    firstBig: Boolean,
    iconColorKey: String,
    colorKey: String,
    alphaPct: Int,
    wDp: Float,
    hDp: Float,
    onWallpaper: Boolean = false,
): Drawable {
    val resolvedBg = if (bg == "icon" || bg == "border") "$bg:" + looks.str("shape") else bg
    val icon =
        FolderIcon(
            folderPreviewIcons(),
            preview,
            resolvedBg,
            folderTintColor(iconColorKey, colorKey, alphaPct, border = bg == "border"),
            clip,
            firstBig,
        )
    return canvasDrawable(wDp, hDp) { canvas, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (onWallpaper) {
            p.color = 0xFF283543.toInt()
            canvas.drawRoundRect(0f, 0f, w, h, 8 * dp, 8 * dp, p)
        }
        val side = (minOf(w, h) * (if (onWallpaper) 0.76f else 0.90f)).roundToInt()
        val l = ((w - side) / 2f).roundToInt()
        val t = ((h - side) / 2f).roundToInt()
        if (bg == "none") {
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.2f * dp
            p.color = withAlpha(if (onWallpaper) Color.WHITE else m3.onSurfaceVariant, 0x70)
            p.pathEffect = DashPathEffect(floatArrayOf(3f * dp, 2.5f * dp), 0f)
            canvas.drawRoundRect(
                l.toFloat(),
                t.toFloat(),
                (l + side).toFloat(),
                (t + side).toFloat(),
                side * 0.24f,
                side * 0.24f,
                p,
            )
            p.pathEffect = null
        }
        icon.bounds = Rect(l, t, l + side, t + side)
        icon.draw(canvas)
    }
}

/** Small silhouette of a folder background shape for the Background tab's visual cards. */
private fun SettingsActivity.folderBgShapeDrawable(bg: String): Drawable =
    canvasDrawable(34f, 34f) { canvas, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val pad = (w * 0.14f).roundToInt()
        val rect = Rect(pad, pad, (w - pad).roundToInt(), (h - pad).roundToInt())
        val rf = RectF(rect)
        val side = rf.width()
        val fill = withAlpha(m3.onSurfaceVariant, 0x4A)
        val stroke = withAlpha(m3.onSurface, 0x99)
        when (bg) {
            "none" -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.4f * dp
                p.color = stroke
                p.pathEffect = DashPathEffect(floatArrayOf(3.2f * dp, 2.6f * dp), 0f)
                canvas.drawRoundRect(rf, side * 0.24f, side * 0.24f, p)
            }
            "circle" -> {
                p.style = Paint.Style.FILL
                p.color = fill
                canvas.drawCircle(rf.centerX(), rf.centerY(), side / 2f, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.3f * dp
                p.color = stroke
                canvas.drawCircle(rf.centerX(), rf.centerY(), side / 2f - 0.65f * dp, p)
            }
            "disc" -> {
                p.style = Paint.Style.FILL
                p.color = fill
                canvas.drawCircle(rf.centerX(), rf.centerY(), side / 2f, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.6f * dp
                p.color = stroke
                canvas.drawCircle(rf.centerX(), rf.centerY(), side / 2f - 1.3f * dp, p)
            }
            "platform" -> {
                val oval = RectF(rf.left, rf.bottom - side * 0.34f, rf.right, rf.bottom)
                p.style = Paint.Style.FILL
                p.color = fill
                canvas.drawOval(oval, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.3f * dp
                p.color = stroke
                canvas.drawOval(oval, p)
            }
            "square" -> {
                p.style = Paint.Style.FILL
                p.color = fill
                canvas.drawRoundRect(rf, side * 0.20f, side * 0.20f, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.3f * dp
                p.color = stroke
                canvas.drawRoundRect(rf, side * 0.20f, side * 0.20f, p)
            }
            "border" -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.6f * dp
                p.color = stroke
                canvas.drawPath(shapePath(looks.str("shape"), rect), p)
            }
            else -> {
                val shapeName = if (bg == "icon") looks.str("shape") else bg
                val path = shapePath(shapeName, rect)
                p.style = Paint.Style.FILL
                p.color = fill
                canvas.drawPath(path, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.3f * dp
                p.color = stroke
                canvas.drawPath(path, p)
            }
        }
    }

private fun SettingsActivity.folderWindowPreviewDrawable(
    windowMode: String,
    horizontal: Boolean,
    colorKey: String,
    alphaPct: Int,
    radiusDp: Int,
    showTitle: Boolean,
    colsKey: String,
    rowsKey: String,
    labelSizeKey: String,
    wDp: Float,
    hDp: Float,
    thumbnail: Boolean = false,
): Drawable =
    canvasDrawable(wDp, hDp) { canvas, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = RectF()
        val full = windowMode == "fullscreen"
        val stageCorner = if (thumbnail) 8 * dp else 14 * dp

        // Thumbnails draw their own dusk wallpaper card; the live sheet preview sits directly inside sheetPreviewStage.
        if (thumbnail) {
            p.color = 0xFF283543.toInt()
            r.set(0f, 0f, w, h)
            canvas.drawRoundRect(r, stageCorner, stageCorner, p)
        }

        // Subtle dimmed home screen icons & dock behind a Popup window so Popup clearly reads as floating over home.
        if (!full && !thumbnail) {
            p.color = withAlpha(Color.WHITE, 0x26)
            val ghost = 11 * dp
            val gxLeft = w * 0.06f
            val gxRight = w - w * 0.06f - ghost
            for (gy in listOf(h * 0.14f, h * 0.44f)) {
                r.set(gxLeft, gy, gxLeft + ghost, gy + ghost)
                canvas.drawRoundRect(r, 3 * dp, 3 * dp, p)
                r.set(gxRight, gy, gxRight + ghost, gy + ghost)
                canvas.drawRoundRect(r, 3 * dp, 3 * dp, p)
            }
            // Faint dock pill along bottom edge behind popup
            p.color = withAlpha(Color.WHITE, 0x22)
            r.set(w * 0.24f, h - 10 * dp, w * 0.76f, h - 3 * dp)
            canvas.drawRoundRect(r, 3.5f * dp, 3.5f * dp, p)
        }

        val atBottom = windowMode == "bottom"
        val padX = if (full) 0f else w * (if (atBottom) 0.05f else if (thumbnail) 0.15f else 0.18f)
        val padY = if (full) 0f else h * (if (atBottom) 0.05f else if (thumbnail) 0.14f else 0.13f)
        val boxL = padX
        val boxT = if (atBottom) h * 0.3f else padY
        val boxR = w - padX
        val boxB = h - padY
        val boxW = (boxR - boxL).coerceAtLeast(1f)
        val boxH = (boxB - boxT).coerceAtLeast(1f)

        val baseColor =
            if (colorKey == "system") m3.surfaceHigh
            else runCatching { Color.parseColor(colorKey) }.getOrDefault(m3.surfaceHigh)
        val boxAlpha = (255 * alphaPct.coerceIn(0, 100) / 100)
        val fill = withAlpha(baseColor, boxAlpha)
        val corner = if (full) stageCorner else (radiusDp / 32f) * minOf(boxW, boxH) * 0.26f

        // Soft elevation shadow under Popup card
        if (!full && !thumbnail && alphaPct > 15) {
            p.style = Paint.Style.FILL
            p.color = withAlpha(Color.BLACK, 0x42)
            r.set(boxL, boxT + 2.5f * dp, boxR, boxB + 2.5f * dp)
            canvas.drawRoundRect(r, corner, corner, p)
        }

        p.style = Paint.Style.FILL
        p.color = fill
        r.set(boxL, boxT, boxR, boxB)
        canvas.drawRoundRect(r, corner, corner, p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = if (thumbnail) 0.8f * dp else 1.2f * dp
        p.color = withAlpha(Color.WHITE, if (alphaPct < 20) 0x55 else if (full) 0x1E else 0x38)
        canvas.drawRoundRect(r, corner, corner, p)
        p.style = Paint.Style.FILL

        val ink = if (alphaPct < 35) Color.WHITE else onColor(baseColor)

        // Subtle status bar cue at top of Fullscreen preview so it reads as edge-to-edge full screen.
        if (full && !thumbnail) {
            p.color = withAlpha(ink, 0x66)
            r.set(boxL + 10 * dp, boxT + 5 * dp, boxL + 24 * dp, boxT + 7.2f * dp)
            canvas.drawRoundRect(r, dp, dp, p)
            canvas.drawCircle(boxR - 12 * dp, boxT + 6 * dp, 1.8f * dp, p)
            canvas.drawCircle(boxR - 18 * dp, boxT + 6 * dp, 1.8f * dp, p)
        }

        val topChrome = if (full && !thumbnail) 10 * dp else 0f
        val titleH =
            if (showTitle) (if (thumbnail) boxH * 0.22f else 20 * dp + topChrome)
            else (if (thumbnail) boxH * 0.08f else 8 * dp + topChrome)
        if (showTitle) {
            if (thumbnail) {
                p.color = withAlpha(ink, 0xB8)
                val tw = boxW * 0.34f
                val th = maxOf(1.5f * dp, boxH * 0.08f)
                r.set(w / 2f - tw / 2f, boxT + boxH * 0.11f, w / 2f + tw / 2f, boxT + boxH * 0.11f + th)
                canvas.drawRoundRect(r, th / 2f, th / 2f, p)
            } else {
                p.color = ink
                p.textSize = (if (full) 12.5f else 11.5f) * resources.displayMetrics.scaledDensity
                p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                p.textAlign = Paint.Align.CENTER
                canvas.drawText(getString(R.string.folder_sample_name), w / 2f, boxT + topChrome + 15 * dp, p)
            }
        }

        val cols = colsKey.toIntOrNull()?.coerceIn(2, 6) ?: 3
        val rows = rowsKey.toIntOrNull()?.coerceIn(1, 3) ?: 2
        val gridL = boxL + boxW * 0.08f
        val gridR = boxR - boxW * 0.08f
        val gridT = boxT + titleH
        val dotsSpace = if (horizontal && !thumbnail) 12 * dp else 0f
        val gridB = boxB - boxH * 0.08f - dotsSpace
        val gw = (gridR - gridL).coerceAtLeast(1f)
        val gh = (gridB - gridT).coerceAtLeast(1f)
        val cw = gw / cols
        val ch = gh / rows
        val showLabels = labelSizeKey != "off" && !thumbnail
        val iconSz = minOf(cw * 0.60f, ch * (if (showLabels) 0.56f else 0.68f), if (thumbnail) 7 * dp else 24 * dp)
        val labelScale =
            when (labelSizeKey) {
                "home" -> 1f
                else -> ((labelSizeKey.toIntOrNull() ?: 12) / 14f).coerceIn(0.65f, 1.35f)
            }

        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val cx = gridL + cw * (col + 0.5f)
                val cy = gridT + ch * (row + 0.5f) - (if (showLabels) 2.5f * dp else 0f)
                val half = iconSz / 2f
                p.color = FOLDER_PALETTE[(row * cols + col) % FOLDER_PALETTE.size]
                r.set(cx - half, cy - half, cx + half, cy + half)
                canvas.drawRoundRect(r, iconSz * 0.28f, iconSz * 0.28f, p)
                if (showLabels) {
                    p.color = withAlpha(ink, 0x8C)
                    val lw = iconSz * 0.85f * labelScale.coerceAtMost(1.1f)
                    val lh = (2.2f * dp * labelScale).coerceIn(1.8f * dp, 3.4f * dp)
                    val ly = cy + half + 3 * dp
                    r.set(cx - lw / 2f, ly, cx + lw / 2f, ly + lh)
                    canvas.drawRoundRect(r, lh / 2f, lh / 2f, p)
                }
            }
        }
        if (horizontal && !thumbnail) {
            val dotY = boxB - 7 * dp
            val dotStep = 8 * dp
            for (i in -1..1) {
                p.color = if (i == -1) m3.signal else withAlpha(ink, 0x55)
                canvas.drawCircle(w / 2f + i * dotStep, dotY, if (i == -1) 2.6f * dp else 2f * dp, p)
            }
        }
    }

private fun SettingsActivity.folderSheetBody(vararg children: View): View =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        children.forEachIndexed { idx, child ->
            addView(
                child,
                LinearLayout.LayoutParams(-1, -2).apply { if (idx > 0) topMargin = (12 * dp).roundToInt() },
            )
        }
    }

/**
 * Consolidated row + 2-tab live sheet for closed folder icon appearance: `folderPreview`, `folderFirstBig`, `folderBg`,
 * `folderClip`, `folderIconColor`.
 */
fun SettingsActivity.folderIconRow(): View {
    val prevChoice = choiceOf("folderPreview")!!
    val bgChoice = choiceOf("folderBg")!!
    val clipChoice = choiceOf("folderClip")!!
    val bigChoice = choiceOf("folderFirstBig")!!
    val iconColorChoice = choiceOf("folderIconColor")!!

    val curPrev = looks[prevChoice]
    val curBg = looks[bgChoice]
    val curClip = looks[clipChoice]
    val curBig = looks.on("folderFirstBig")
    val curIconColor = looks[iconColorChoice]
    val curColor = looks.str("folderColor")
    val curAlpha = looks.int("folderAlpha")

    val bgText = choiceLabel(bgChoice, curBg)
    val summary =
        if (curBig) "${getString(bigChoice.title)} · $bgText"
        else
            buildString {
                append(choiceLabel(prevChoice, curPrev))
                append(" · ")
                append(bgText)
                if (curClip != "off" && curBg != "none" && curBg != "platform") {
                    append(" · ")
                    append(
                        if (curClip == "overhang") getString(R.string.folderClip_overhang)
                        else getString(R.string.folder_clipped_short),
                    )
                }
                if (curIconColor != "window" && curBg != "none") {
                    val idx = iconColorChoice.values.indexOf(curIconColor)
                    append(" · ")
                    append(if (idx >= 0) choiceName(iconColorChoice, idx) else curIconColor)
                }
            }

    val thumb =
        folderIconPreviewDrawable(
            curPrev,
            curBg,
            curClip,
            curBig,
            curIconColor,
            curColor,
            curAlpha,
            44f,
            32f,
            onWallpaper = true,
        )

    return thumbRow(getString(R.string.sec_folder_icon), summary, thumb) {
        var preview = curPrev
        var bg = curBg
        var clip = curClip
        var firstBig = curBig
        var iconColor = curIconColor
        var tab = 0

        val previewImg = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val previewBox =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                val iconSide = scaledPreviewHeight(fraction = 0.10f, minDp = 52f, maxDp = 68f)
                addView(previewImg, LinearLayout.LayoutParams(iconSide, iconSide))
                addView(
                    text(getString(R.string.folder_sample_name), 12.5f, Color.WHITE, medium = true).apply {
                        setPadding(0, (5 * dp).roundToInt(), 0, 0)
                    },
                    LinearLayout.LayoutParams(-2, -2),
                )
            }

        fun updatePreview() {
            previewImg.setImageDrawable(
                folderIconPreviewDrawable(preview, bg, clip, firstBig, iconColor, curColor, curAlpha, 64f, 64f),
            )
        }
        updatePreview()

        val tabsHolder = FrameLayout(this)
        val bodyHolder = FrameLayout(this)

        lateinit var rebuild: () -> Unit
        rebuild = {
            tabsHolder.removeAllViews()
            tabsHolder.addView(
                sheetTabs(
                    listOf(getString(R.string.sec_layout), getString(R.string.set_dockBg)),
                    tab,
                ) { next ->
                    tab = next
                    rebuild()
                },
                FrameLayout.LayoutParams(-1, -2),
            )

            val cards = PREVIEWS.map { id ->
                VisualCardItem(
                    choiceLabel(prevChoice, id),
                    folderIconPreviewDrawable(id, bg, clip, false, iconColor, curColor, curAlpha, 38f, 38f),
                )
            }
            val layoutTab =
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        visualCardGrid(cards, if (firstBig) -1 else PREVIEWS.indexOf(preview), columns = 3) { idx ->
                            firstBig = false
                            preview = PREVIEWS[idx]
                            updatePreview()
                            rebuild()
                        },
                        LinearLayout.LayoutParams(-1, -2),
                    )
                    addView(
                        sheetPanel(
                            listOf(
                                sheetToggle(
                                    getString(bigChoice.title),
                                    getString(R.string.folder_first_big_info),
                                    checked = firstBig,
                                ) { checked ->
                                    firstBig = checked
                                    updatePreview()
                                    rebuild()
                                },
                            ),
                        ),
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() },
                    )
                }

            val bgValues = FOLDER_BG_DISPLAY_ORDER.filter { it in bgChoice.values }
            val bgCards = bgValues.map { id ->
                val label = if (id == "icon") getString(R.string.folderbg_icon_short) else choiceLabel(bgChoice, id)
                VisualCardItem(label, folderBgShapeDrawable(id))
            }
            val clipApplies = bg != "none" && bg != "platform"
            val clipSummary =
                when (bg) {
                    "none" -> getString(R.string.folder_clip_none_unused)
                    "platform" -> getString(R.string.folder_clip_platform_unused)
                    else -> getString(R.string.folder_clip_info)
                }
            val backgroundTab =
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        visualCardGrid(bgCards, bgValues.indexOf(bg).coerceAtLeast(0), columns = 4) { idx ->
                            bg = bgValues[idx]
                            updatePreview()
                            rebuild()
                        },
                        LinearLayout.LayoutParams(-1, -2),
                    )
                    addView(
                        sheetPanel(
                            listOf(
                                colorLinkRow(
                                    iconColorChoice,
                                    iconColor,
                                    enabled = bg != "none",
                                    disabledSummary = getString(R.string.folder_clip_none_unused),
                                ) { picked ->
                                    iconColor = picked
                                    updatePreview()
                                    rebuild()
                                },
                                wrappingChipsRow(
                                    getString(clipChoice.title),
                                    clipChoice.values.indices.map { i -> choiceName(clipChoice, i) },
                                    clipChoice.values.indexOf(clip).coerceAtLeast(0),
                                    enabled = clipApplies,
                                    footer =
                                        text(clipSummary, 12f, m3.onSurfaceVariant).apply {
                                            setPadding(0, (4 * dp).roundToInt(), 0, 0)
                                        },
                                ) { idx ->
                                    clip = clipChoice.values[idx]
                                    updatePreview()
                                    rebuild()
                                },
                            ),
                        ),
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() },
                    )
                }

            bodyHolder.removeAllViews()
            bodyHolder.addView(sheetTabDeck(listOf(layoutTab, backgroundTab), tab), FrameLayout.LayoutParams(-1, -2))
        }
        rebuild()

        compositeSheet(
            R.string.sec_folder_icon,
            folderSheetBody(sheetPreviewStage(previewBox, wallpaper = true), tabsHolder, bodyHolder),
            staged = true,
        ) {
            applyChoice(prevChoice, preview)
            applyChoice(bgChoice, bg)
            applyChoice(clipChoice, clip)
            applyChoice(bigChoice, if (firstBig) "on" else "off")
            applyChoice(iconColorChoice, iconColor)
            changed()
        }
    }
}

/**
 * Consolidated row + zero-tab live sheet for the opened folder window box: `folderWindow`, `folderScroll`,
 * `folderColor`, `folderAlpha`, `folderRadius`.
 */
fun SettingsActivity.folderWindowRow(): View {
    val winChoice = choiceOf("folderWindow")!!
    val scrollChoice = choiceOf("folderScroll")!!
    val colorChoice = choiceOf("folderColor")!!
    val alphaChoice = choiceOf("folderAlpha")!!
    val radiusChoice = choiceOf("folderRadius")!!

    val curWin = looks[winChoice]
    val curScroll = looks[scrollChoice]
    val curColor = looks[colorChoice]
    val curAlpha = looks.int("folderAlpha")
    val curRadius = looks.int("folderRadius")
    val curNames = looks.str("folderNames") != "off"
    val curCols = looks.str("folderCols")
    val curRows = looks.str("folderRows")
    val curLbl = looks.str("folderLabelSize")

    val parts = mutableListOf<String>()
    parts += choiceLabel(winChoice, curWin)
    if (curScroll == "horizontal") parts += getString(R.string.folderScroll_horizontal_short)
    if (curWin != "fullscreen") parts += getString(R.string.folder_radius_summary, curRadius)
    parts += "$curAlpha%"

    val thumb =
        folderWindowPreviewDrawable(
            curWin,
            curScroll == "horizontal",
            curColor,
            curAlpha,
            curRadius,
            curNames,
            curCols,
            curRows,
            curLbl,
            44f,
            32f,
            thumbnail = true,
        )

    return thumbRow(getString(R.string.set_folderWindow), parts.joinToString(" · "), thumb) {
        var winMode = curWin
        var scrollDir = curScroll
        var color = curColor
        var alpha = curAlpha
        var radius = curRadius

        val previewH = scaledPreviewHeight(fraction = 0.145f, minDp = 84f, maxDp = 116f)
        val previewImg = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val previewHint =
            text("", 12f, withAlpha(Color.WHITE, 0xD2)).apply {
                gravity = Gravity.CENTER
                setPadding(0, (4 * dp).roundToInt(), 0, 0)
            }
        val previewBox =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(previewImg, LinearLayout.LayoutParams(-1, previewH))
                addView(previewHint, LinearLayout.LayoutParams(-1, -2))
            }

        fun updatePreview() {
            val isHoriz = scrollDir == "horizontal"
            previewImg.setImageDrawable(
                folderWindowPreviewDrawable(
                    winMode,
                    isHoriz,
                    color,
                    alpha,
                    radius,
                    curNames,
                    curCols,
                    curRows,
                    curLbl,
                    220f,
                    (previewH / dp),
                ),
            )
            val modeParts =
                ArrayList<String>().apply {
                    add(choiceLabel(winChoice, winMode))
                    if (isHoriz) add(getString(R.string.folderScroll_horizontal_short))
                    if (winMode != "fullscreen") add("$radius dp")
                    add("$alpha%")
                }
            previewHint.text = modeParts.joinToString(" · ")
        }
        updatePreview()

        val bodyHolder = FrameLayout(this)

        /** A small portrait phone: a floating card (Pop-up), a card along the bottom (Bottom) or the whole screen. */
        fun windowModeGlyph(mode: String, selected: Boolean): Drawable =
            canvasDrawable(22f, 28f) { canvas, w, h ->
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                val r = RectF()
                val strokeColor = if (selected) m3.onSurface else m3.onSurfaceVariant
                p.style = Paint.Style.FILL
                p.color = withAlpha(m3.onSurfaceVariant, 0x22)
                r.set(dp, dp, w - dp, h - dp)
                canvas.drawRoundRect(r, 4.5f * dp, 4.5f * dp, p)

                if (mode == "fullscreen") {
                    p.color = withAlpha(if (selected) m3.on else m3.onSurfaceVariant, 0x3D)
                    canvas.drawRoundRect(r, 4.5f * dp, 4.5f * dp, p)
                    p.color = strokeColor
                    val dot = 3.2f * dp
                    val gx = w * 0.34f
                    val gy = h * 0.36f
                    val step = 5.6f * dp
                    for (ix in 0..1) {
                        for (iy in 0..1) {
                            r.set(
                                gx + ix * step - dot / 2f,
                                gy + iy * step - dot / 2f,
                                gx + ix * step + dot / 2f,
                                gy + iy * step + dot / 2f,
                            )
                            canvas.drawRoundRect(r, 0.9f * dp, 0.9f * dp, p)
                        }
                    }
                } else {
                    val bottom = mode == "bottom"
                    p.color = m3.raised
                    if (bottom) r.set(3 * dp, h * 0.48f, w - 3 * dp, h - 3 * dp)
                    else r.set(4.5f * dp, 7.5f * dp, w - 4.5f * dp, h - 9.5f * dp)
                    canvas.drawRoundRect(r, 3 * dp, 3 * dp, p)
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 1.2f * dp
                    p.color = if (selected) m3.on else strokeColor
                    canvas.drawRoundRect(r, 3 * dp, 3 * dp, p)
                    p.style = Paint.Style.FILL
                    // The dock, under a pop-up; the bottom card covers it.
                    if (!bottom) {
                        p.color = withAlpha(strokeColor, 0x66)
                        r.set(5 * dp, h - 5.2f * dp, w - 5 * dp, h - 3.4f * dp)
                        canvas.drawRoundRect(r, dp, dp, p)
                    }
                }

                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.1f * dp
                p.color = withAlpha(strokeColor, 0x8C)
                r.set(dp, dp, w - dp, h - dp)
                canvas.drawRoundRect(r, 4.5f * dp, 4.5f * dp, p)
            }

        // Three cards side by side: each glyph over its name, so a longer name in another language still fits.
        fun windowModeRow(current: String, onPick: (String) -> Unit): View =
            LinearLayout(this).apply {
                isBaselineAligned = false
                val gap = (8 * dp).roundToInt()
                winChoice.values.forEachIndexed { i, mode ->
                    val label = choiceLabel(winChoice, mode)
                    val selected = current == mode
                    val cardBg =
                        if (selected) rounded(m3.raised, 14 * dp, m3.onSurface, 2f * dp)
                        else rounded(m3.well, 14 * dp, m3.outlineVariant, dp)
                    val card =
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                            minimumHeight = (72 * dp).roundToInt()
                            setPadding(
                                (6 * dp).roundToInt(),
                                (8 * dp).roundToInt(),
                                (6 * dp).roundToInt(),
                                (8 * dp).roundToInt(),
                            )
                            background = pressable(cardBg, 14 * dp)
                            isSelected = selected
                            addView(
                                ImageView(context).apply {
                                    setImageDrawable(windowModeGlyph(mode, selected))
                                    scaleType = ImageView.ScaleType.FIT_CENTER
                                },
                                LinearLayout.LayoutParams((22 * dp).roundToInt(), (28 * dp).roundToInt()).apply {
                                    bottomMargin = (6 * dp).roundToInt()
                                },
                            )
                            addView(
                                text(
                                        label,
                                        13f,
                                        if (selected) m3.onSurface else m3.onSurfaceVariant,
                                        medium = selected,
                                    )
                                    .apply { gravity = Gravity.CENTER },
                            )
                            accessibilityDelegate =
                                object : View.AccessibilityDelegate() {
                                    override fun onInitializeAccessibilityNodeInfo(
                                        v: View,
                                        info: android.view.accessibility.AccessibilityNodeInfo,
                                    ) {
                                        super.onInitializeAccessibilityNodeInfo(v, info)
                                        info.className = android.widget.RadioButton::class.java.name
                                        info.isCheckable = true
                                        info.isChecked = selected
                                    }
                                }
                            setOnClickListener {
                                if (!selected) {
                                    tick()
                                    onPick(mode)
                                }
                            }
                        }
                    addView(
                        card,
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                            if (i > 0) marginStart = gap
                        },
                    )
                }
            }

        val scrollOptions = scrollChoice.values.indices.map { choiceName(scrollChoice, it) }
        lateinit var rebuild: () -> Unit
        rebuild = {
            val isFull = winMode == "fullscreen"
            val content =
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        windowModeRow(winMode) { next ->
                            winMode = next
                            updatePreview()
                            rebuild()
                        },
                        LinearLayout.LayoutParams(-1, -2),
                    )
                    addView(
                        sheetPanel(
                            listOf(
                                segmentedRow(
                                    getString(scrollChoice.title),
                                    scrollOptions,
                                    scrollChoice.values.indexOf(scrollDir).coerceAtLeast(0),
                                ) { idx ->
                                    scrollDir = scrollChoice.values[idx]
                                    updatePreview()
                                    rebuild()
                                },
                                sheetSlider(
                                    getString(alphaChoice.title),
                                    "$alpha%",
                                    alphaChoice.values.size - 1,
                                    alphaChoice.values.indexOf(alpha.toString()).coerceAtLeast(0),
                                ) { i, valView ->
                                    alpha = alphaChoice.values[i].toInt()
                                    valView.text = choiceName(alphaChoice, i)
                                    updatePreview()
                                },
                                sheetSlider(
                                    getString(radiusChoice.title),
                                    "$radius dp",
                                    radiusChoice.values.size - 1,
                                    radiusChoice.values.indexOf(radius.toString()).coerceAtLeast(0),
                                    enabled = !isFull,
                                    disabledSummary = getString(R.string.folder_radius_fullscreen_unused),
                                ) { i, valView ->
                                    radius = radiusChoice.values[i].toInt()
                                    valView.text = choiceName(radiusChoice, i)
                                    updatePreview()
                                },
                                colorLinkRow(colorChoice, color) { picked ->
                                    color = picked
                                    updatePreview()
                                    rebuild()
                                },
                            ),
                        ),
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() },
                    )
                }
            bodyHolder.removeAllViews()
            bodyHolder.addView(content, FrameLayout.LayoutParams(-1, -2))
        }
        rebuild()

        compositeSheet(
            R.string.set_folderWindow,
            folderSheetBody(sheetPreviewStage(previewBox, wallpaper = true), bodyHolder),
            staged = true,
        ) {
            applyChoice(winChoice, winMode)
            applyChoice(scrollChoice, scrollDir)
            applyChoice(colorChoice, color)
            applyChoice(alphaChoice, alpha.toString())
            applyChoice(radiusChoice, radius.toString())
            changed()
        }
    }
}

/** Tactile `− label +` stepper row for indexed choices such as Auto + integer counts. */
private fun SettingsActivity.choiceStepperRow(
    title: CharSequence,
    summary: CharSequence?,
    labels: List<String>,
    index: Int,
    onStep: (Int) -> Unit,
): View {
    val label = labels[index.coerceIn(0, labels.lastIndex)]
    val valView =
        text(label, 13.5f, m3.onSurface, medium = true).apply {
            gravity = Gravity.CENTER
            minWidth = (36 * dp).roundToInt()
            contentDescription = "$title: $label"
        }
    fun btn(glyph: String, desc: String, canTap: Boolean, delta: Int) =
        text(glyph, 16f, if (canTap) m3.onSurface else m3.outline, medium = true).apply {
            gravity = Gravity.CENTER
            contentDescription = desc
            minWidth = (48 * dp).roundToInt()
            minHeight = (48 * dp).roundToInt()
            background =
                if (canTap)
                    pressable(if (m3.housing) housingFace(m3.raised, 9 * dp) else rounded(m3.raised, 9 * dp), 9 * dp)
                else rounded(m3.well, 9 * dp)
            isEnabled = canTap
            setOnClickListener {
                tick()
                onStep((index + delta).coerceIn(0, labels.lastIndex))
            }
        }
    val pill =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = if (m3.housing) well(12 * dp) else rounded(m3.well, 12 * dp)
            val p = (3 * dp).roundToInt()
            setPadding(p, p, p, p)
            addView(btn("−", getString(R.string.stepper_decrease, title), index > 0, -1))
            addView(
                valView,
                LinearLayout.LayoutParams(-2, -2).apply {
                    setMargins((4 * dp).roundToInt(), 0, (4 * dp).roundToInt(), 0)
                },
            )
            addView(btn("+", getString(R.string.stepper_increase, title), index < labels.lastIndex, 1))
        }
    return listItem(null, title, summary, trailing = pill, onClick = null)
}

/**
 * Consolidated row + zero-tab live sheet for open folder grid layout (`folderCols`, `folderRows`). Live 9-app preview
 * clearly demonstrates Auto sizing vs. fixed columns and row scroll cutoff.
 */
fun SettingsActivity.folderGridRow(): View {
    val colsChoice = choiceOf("folderCols")!!
    val rowsChoice = choiceOf("folderRows")!!

    val curCols = looks[colsChoice]
    val curRows = looks[rowsChoice]
    val curColor = looks.str("folderColor")
    val curAlpha = looks.int("folderAlpha")

    val summary =
        if (curCols == "auto" && curRows == "auto") getString(R.string.folder_grid_auto_summary)
        else
            getString(
                R.string.folder_grid_custom_summary,
                choiceLabel(colsChoice, curCols),
                choiceLabel(rowsChoice, curRows),
            )

    // Blueprint wireframe thumbnail (distinct from colored Folder icon and Window style thumbnails).
    val thumb =
        canvasDrawable(44f, 32f) { canvas, w, h ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val r = RectF(6 * dp, 5 * dp, w - 6 * dp, h - 5 * dp)
            val tc = curCols.toIntOrNull()?.coerceIn(2, 5) ?: 3
            val tr = curRows.toIntOrNull()?.coerceIn(1, 3) ?: 2
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.1f * dp
            p.color = withAlpha(m3.onSurfaceVariant, 0x7A)
            for (i in 1 until tc) {
                val x = r.left + r.width() * i / tc
                canvas.drawLine(x, r.top, x, r.bottom, p)
            }
            for (j in 1 until tr) {
                val y = r.top + r.height() * j / tr
                canvas.drawLine(r.left, y, r.right, y, p)
            }
            p.strokeWidth = 1.4f * dp
            p.color = m3.onSurface
            canvas.drawRoundRect(r, 4 * dp, 4 * dp, p)
        }

    return thumbRow(getString(R.string.sheet_folder_grid), summary, thumb) {
        var colsIdx = colsChoice.values.indexOf(curCols).coerceAtLeast(0)
        var rowsIdx = rowsChoice.values.indexOf(curRows).coerceAtLeast(0)
        val colLabels = colsChoice.values.indices.map { choiceName(colsChoice, it) }
        val rowLabels = rowsChoice.values.indices.map { choiceName(rowsChoice, it) }

        val previewH = scaledPreviewHeight(fraction = 0.17f, minDp = 104f, maxDp = 140f)
        val previewImg = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val previewHint =
            text("", 12f, withAlpha(Color.WHITE, 0xD8)).apply {
                gravity = Gravity.CENTER
                setPadding(0, (5 * dp).roundToInt(), 0, 0)
            }
        val previewBox =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(previewImg, LinearLayout.LayoutParams(-1, previewH))
                addView(previewHint, LinearLayout.LayoutParams(-1, -2))
            }

        fun updatePreview() {
            val colsVal = colsChoice.values[colsIdx]
            val rowsVal = rowsChoice.values[rowsIdx]
            val cols = colsVal.toIntOrNull() ?: 3
            val totalRows = ceil(9.0 / cols).toInt()
            val maxVis = rowsVal.toIntOrNull() ?: totalRows
            val visRows = minOf(totalRows, maxVis).coerceIn(1, 5)
            val scrolls = (rowsVal != "auto" && totalRows > maxVis) || totalRows > visRows

            previewImg.setImageDrawable(
                canvasDrawable(220f, previewH / dp) { canvas, w, h ->
                    val p = Paint(Paint.ANTI_ALIAS_FLAG)
                    val r = RectF()
                    val baseColor =
                        if (curColor == "system") m3.surfaceHigh
                        else runCatching { Color.parseColor(curColor) }.getOrDefault(m3.surfaceHigh)
                    val ink = if (curAlpha < 35) Color.WHITE else onColor(baseColor)
                    val boxW = w * 0.72f
                    val boxL = (w - boxW) / 2f
                    val boxR = boxL + boxW
                    val boxT = 2 * dp
                    val boxB = h - 2 * dp
                    r.set(boxL, boxT, boxR, boxB)
                    p.color = withAlpha(baseColor, (255 * curAlpha.coerceIn(20, 100) / 100))
                    canvas.drawRoundRect(r, 14 * dp, 14 * dp, p)
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = dp
                    p.color = withAlpha(Color.WHITE, 0x2E)
                    canvas.drawRoundRect(r, 14 * dp, 14 * dp, p)
                    p.style = Paint.Style.FILL

                    // Sample title
                    p.color = ink
                    p.textSize = 11f * resources.displayMetrics.scaledDensity
                    p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    p.textAlign = Paint.Align.CENTER
                    canvas.drawText(getString(R.string.folder_sample_name), w / 2f, boxT + 15 * dp, p)

                    // 9 sample apps arranged into cols × visRows
                    val gl = boxL + 12 * dp
                    val gr = boxR - (if (scrolls) 15 * dp else 12 * dp)
                    val gt = boxT + 22 * dp
                    val gb = boxB - 8 * dp
                    val cw = (gr - gl) / cols
                    val ch = (gb - gt) / visRows
                    val sz = minOf(cw * 0.62f, ch * 0.62f, 22 * dp)
                    var drawn = 0
                    for (rr in 0 until visRows) {
                        for (cc in 0 until cols) {
                            if (drawn >= 9) break
                            val cx = gl + cw * (cc + 0.5f)
                            val cy = gt + ch * (rr + 0.5f)
                            p.color = FOLDER_PALETTE[drawn % FOLDER_PALETTE.size]
                            r.set(cx - sz / 2f, cy - sz / 2f, cx + sz / 2f, cy + sz / 2f)
                            canvas.drawRoundRect(r, sz * 0.28f, sz * 0.28f, p)
                            drawn++
                        }
                    }

                    // Subtle scrollbar cue when apps continue past visible rows
                    if (scrolls) {
                        p.color = withAlpha(ink, 0x7A)
                        val sbX = boxR - 7 * dp
                        val sbH = ((gb - gt) * visRows / totalRows.toFloat()).coerceIn(14 * dp, (gb - gt) * 0.72f)
                        r.set(sbX - 1.6f * dp, gt, sbX + 1.6f * dp, gt + sbH)
                        canvas.drawRoundRect(r, 2 * dp, 2 * dp, p)
                    }
                },
            )

            previewHint.text =
                if (scrolls) resources.getQuantityString(R.plurals.folder_grid_preview_scrolls, visRows, cols, visRows)
                else resources.getQuantityString(R.plurals.folder_grid_preview_fits, visRows, cols, visRows)
        }
        updatePreview()

        val controlsHolder = FrameLayout(this)

        lateinit var rebuild: () -> Unit
        rebuild = {
            val colsVal = colsChoice.values[colsIdx]
            val rowsVal = rowsChoice.values[rowsIdx]
            val colHint =
                if (colsVal == "auto") getString(R.string.folder_cols_auto_info)
                else {
                    val n = colsVal.toIntOrNull() ?: 3
                    resources.getQuantityString(R.plurals.folder_cols_fixed_info, n, n)
                }
            val rowHint =
                if (rowsVal == "auto") getString(R.string.folder_rows_auto_info)
                else {
                    val n = rowsVal.toIntOrNull() ?: 3
                    resources.getQuantityString(R.plurals.folder_rows_fixed_info, n, n)
                }
            controlsHolder.removeAllViews()
            controlsHolder.addView(
                sheetPanel(
                    listOf(
                        choiceStepperRow(getString(colsChoice.title), colHint, colLabels, colsIdx) { next ->
                            colsIdx = next
                            updatePreview()
                            rebuild()
                        },
                        choiceStepperRow(getString(rowsChoice.title), rowHint, rowLabels, rowsIdx) { next ->
                            rowsIdx = next
                            updatePreview()
                            rebuild()
                        },
                    ),
                ),
                FrameLayout.LayoutParams(-1, -2),
            )
        }
        rebuild()

        compositeSheet(
            R.string.sheet_folder_grid,
            folderSheetBody(sheetPreviewStage(previewBox, wallpaper = true), controlsHolder),
            staged = true,
        ) {
            applyChoice(colsChoice, colsChoice.values[colsIdx])
            applyChoice(rowsChoice, rowsChoice.values[rowsIdx])
            changed()
        }
    }
}

/**
 * Consolidated row + 2-tab live sheet for open folder icons & typography: `folderIconSize`, `folderNames`,
 * `folderLabelSize`, `folderLabelFont`, `folderLabelColor`.
 */
fun SettingsActivity.folderLabelsRow(): View {
    val iconSizeChoice = choiceOf("folderIconSize")!!
    val namesChoice = choiceOf("folderNames")!!
    val sizeChoice = choiceOf("folderLabelSize")!!
    val fontChoice = choiceOf("folderLabelFont")!!
    val colorChoice = choiceOf("folderLabelColor")!!

    val curIconSize = looks[iconSizeChoice]
    val curTitlePos =
        when (looks.str("folderNames")) {
            "off" -> "off"
            "top" -> "top"
            else -> "bottom"
        }
    val curSize = looks[sizeChoice]
    val curFont = looks[fontChoice]
    val curColor = looks[colorChoice]
    val curWinColor = looks.str("folderColor")
    val curWinAlpha = looks.int("folderAlpha")
    val homeIconDp = looks.int("iconSize")
    val homeFont = looks.str("labelFont")
    val homeLabelSp = looks.int("labelSize")

    fun resolveTypeface(fontKey: String): Typeface {
        val effective = if (fontKey == "home") homeFont else fontKey
        return if (effective == "system") Typeface.DEFAULT else Typeface.create(effective, Typeface.NORMAL)
    }

    fun resolveFolderInk(labelColorKey: String): Int {
        if (labelColorKey != "system") {
            return runCatching { Color.parseColor(labelColorKey) }.getOrDefault(m3.onSurface)
        }
        val baseColor =
            if (curWinColor == "system") m3.surfaceHigh
            else runCatching { Color.parseColor(curWinColor) }.getOrDefault(m3.surfaceHigh)
        return if (curWinAlpha < 35) Color.WHITE else onColor(baseColor)
    }

    fun shortIconSizeLabel(v: String): String =
        when (v) {
            "home" -> getString(R.string.drawer_label_same_as_home)
            else -> choiceLabel(iconSizeChoice, v)
        }

    fun shortSizeLabel(v: String): String =
        when (v) {
            "home" -> getString(R.string.drawer_label_same_as_home)
            else -> choiceLabel(sizeChoice, v)
        }

    fun shortFontLabel(v: String): String =
        when (v) {
            "home" -> getString(R.string.drawer_label_same_as_home)
            else -> choiceLabel(fontChoice, v)
        }

    val parts = mutableListOf<String>()
    if (curIconSize != "home") parts += shortIconSizeLabel(curIconSize)
    if (curTitlePos == "off") parts += getString(R.string.folder_title_hidden_short)
    else if (curTitlePos == "top") parts += choiceLabel(namesChoice, "top")
    parts += shortSizeLabel(curSize)
    if (curFont != "home") parts += shortFontLabel(curFont)
    if (curColor != "system") {
        val idx = colorChoice.values.indexOf(curColor)
        parts += if (idx >= 0) choiceName(colorChoice, idx) else curColor
    }

    val thumb =
        canvasDrawable(44f, 32f) { canvas, w, h ->
            val p =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (curColor == "system") m3.onSurface else resolveFolderInk(curColor)
                    textSize = 14f * resources.displayMetrics.scaledDensity
                    typeface = Typeface.create(resolveTypeface(curFont), Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
            val baseline = h / 2f - (p.ascent() + p.descent()) / 2f
            canvas.drawText("Aa", w / 2f, baseline, p)
        }

    return thumbRow(getString(R.string.sheet_icons_labels), parts.joinToString(" · "), thumb) {
        var iconSizeVal = curIconSize
        var titlePos = curTitlePos
        var sizeVal = curSize
        var fontVal = curFont
        var colorVal = curColor
        var tab = 0

        val previewH = scaledPreviewHeight(fraction = 0.155f, minDp = 96f, maxDp = 122f)
        val previewImg = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val previewBox =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(previewImg, LinearLayout.LayoutParams(-1, previewH))
            }

        fun updatePreview() {
            val tf = resolveTypeface(fontVal)
            val ink = resolveFolderInk(colorVal)
            val showAppLabels = sizeVal != "off"
            val sp = (sizeVal.toIntOrNull() ?: homeLabelSp).coerceIn(8, 20)
            val effectiveIconDp = resolveFolderIconDp(iconSizeVal, homeIconDp)
            val iconScale = (effectiveIconDp / 64f).coerceIn(0.55f, 1.35f)
            val sampleNames =
                listOf(
                    getString(R.string.badge_sample_mail),
                    getString(R.string.badge_sample_calendar),
                    getString(R.string.folder_sample_notes),
                )
            previewImg.setImageDrawable(
                canvasDrawable(220f, previewH / dp) { canvas, w, h ->
                    val p = Paint(Paint.ANTI_ALIAS_FLAG)
                    val r = RectF()
                    val baseColor =
                        if (curWinColor == "system") m3.surfaceHigh
                        else runCatching { Color.parseColor(curWinColor) }.getOrDefault(m3.surfaceHigh)
                    val boxW = w * 0.84f
                    val boxL = (w - boxW) / 2f
                    val boxR = boxL + boxW
                    val boxT = 2 * dp
                    val boxB = h - 2 * dp
                    r.set(boxL, boxT, boxR, boxB)
                    p.color = withAlpha(baseColor, (255 * curWinAlpha.coerceIn(20, 100) / 100))
                    canvas.drawRoundRect(r, 14 * dp, 14 * dp, p)
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = dp
                    p.color = withAlpha(Color.WHITE, 0x2E)
                    canvas.drawRoundRect(r, 14 * dp, 14 * dp, p)
                    p.style = Paint.Style.FILL

                    val iconSz = (24 * dp * iconScale).coerceIn(15 * dp, 34 * dp)
                    val availTop = if (titlePos == "top") boxT + 24 * dp else boxT + 8 * dp
                    val availBot = if (titlePos == "bottom") boxB - 24 * dp else boxB - 8 * dp
                    val contentH = iconSz + (if (showAppLabels) 15 * dp else 0f)
                    val iconsTop = (availTop + availBot - contentH) / 2f
                    val colW = (boxW - 20 * dp) / 3f
                    for (i in 0..2) {
                        val cx = boxL + 10 * dp + colW * (i + 0.5f)
                        p.color = FOLDER_PALETTE[i]
                        r.set(cx - iconSz / 2f, iconsTop, cx + iconSz / 2f, iconsTop + iconSz)
                        canvas.drawRoundRect(r, iconSz * 0.28f, iconSz * 0.28f, p)
                        if (showAppLabels) {
                            p.color = ink
                            p.textSize = (sp * 0.85f).coerceIn(8.5f, 14.5f) * resources.displayMetrics.scaledDensity
                            p.typeface = tf
                            p.textAlign = Paint.Align.CENTER
                            canvas.drawText(sampleNames[i], cx, iconsTop + iconSz + 13 * dp, p)
                        }
                    }

                    if (titlePos != "off") {
                        p.color = ink
                        p.textSize = 13f * resources.displayMetrics.scaledDensity
                        p.typeface = Typeface.create(tf, Typeface.BOLD)
                        p.textAlign = Paint.Align.CENTER
                        val titleY = if (titlePos == "top") boxT + 18 * dp else boxB - 8 * dp
                        canvas.drawText(getString(R.string.folder_sample_name), w / 2f, titleY, p)
                    }
                },
            )
        }
        updatePreview()

        val tabsHolder = FrameLayout(this)
        val deckHolder = FrameLayout(this)
        val titleHolder = FrameLayout(this)
        val dependentHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleOptions = namesChoice.values.indices.map { choiceName(namesChoice, it) }
        val sizeSliderValues = listOf("off", "home") + sizeChoice.values.filterNot { it == "off" || it == "home" }
        val fontLabels = fontChoice.values.map(::shortFontLabel)
        var fontScrollX = 0

        lateinit var rebuildTitle: () -> Unit
        lateinit var rebuildDependent: () -> Unit

        rebuildTitle = {
            titleHolder.removeAllViews()
            titleHolder.addView(
                segmentedRow(
                    getString(R.string.folder_open_title),
                    titleOptions,
                    namesChoice.values.indexOf(titlePos).coerceAtLeast(0),
                ) { idx ->
                    val wasVisible = titlePos != "off" || sizeVal != "off"
                    titlePos = namesChoice.values[idx]
                    updatePreview()
                    rebuildTitle()
                    val nowVisible = titlePos != "off" || sizeVal != "off"
                    if (wasVisible != nowVisible) rebuildDependent()
                },
                FrameLayout.LayoutParams(-1, -2),
            )
        }

        rebuildDependent = {
            val anyTextVisible = titlePos != "off" || sizeVal != "off"
            dependentHolder.removeAllViews()
            dependentHolder.addView(
                sheetPanel(
                    listOf(
                        horizontalChipsRow(
                            getString(fontChoice.title),
                            fontLabels,
                            fontChoice.values.indexOf(fontVal).coerceAtLeast(0),
                            enabled = anyTextVisible,
                            initialScrollX = fontScrollX,
                            onScrollChanged = { fontScrollX = it },
                        ) { idx ->
                            fontVal = fontChoice.values[idx]
                            updatePreview()
                            rebuildDependent()
                        },
                        colorLinkRow(
                            colorChoice,
                            colorVal,
                            enabled = anyTextVisible,
                            disabledSummary = getString(R.string.labels_off_unused),
                        ) { picked ->
                            colorVal = picked
                            updatePreview()
                            rebuildDependent()
                        },
                    ),
                ),
                LinearLayout.LayoutParams(-1, -2),
            )
        }

        // Keep both SeekBars attached in stable slots so dragging never destroys them.
        val iconSizeSlider =
            sameAsHomeSlider(
                title = getString(iconSizeChoice.title),
                values = iconSizeChoice.values,
                homeValue = "home",
                initial = iconSizeChoice.values.indexOf(iconSizeVal).coerceAtLeast(0),
                ownStart = iconSizeChoice.values.indexOf(looks.int("iconSize").toString()).coerceAtLeast(1),
                homeText = "${looks.int("iconSize")} dp",
                readout = { shortIconSizeLabel(iconSizeChoice.values[it]) },
            ) { idx ->
                iconSizeVal = iconSizeChoice.values[idx]
                updatePreview()
            }

        val sizeSlider =
            sameAsHomeSlider(
                title = getString(sizeChoice.title),
                values = sizeSliderValues,
                homeValue = "home",
                initial = sizeSliderValues.indexOf(sizeVal).coerceAtLeast(0),
                ownStart = sizeSliderValues.indexOf(looks.int("labelSize").toString()).coerceAtLeast(2),
                offValue = "off",
                homeText = "${looks.int("labelSize")} sp",
                readout = { shortSizeLabel(sizeSliderValues[it]) },
            ) { idx ->
                val wasVisible = titlePos != "off" || sizeVal != "off"
                sizeVal = sizeSliderValues[idx]
                updatePreview()
                val nowVisible = titlePos != "off" || sizeVal != "off"
                if (wasVisible != nowVisible) rebuildDependent()
            }

        rebuildTitle()
        rebuildDependent()

        val sizeTab = sheetPanel(listOf(iconSizeSlider, sizeSlider, titleHolder))

        lateinit var rebuildTabs: () -> Unit
        rebuildTabs = {
            tabsHolder.removeAllViews()
            tabsHolder.addView(
                sheetTabs(
                    listOf(getString(R.string.sheet_tab_size), getString(R.string.sheet_tab_font_color)),
                    tab,
                ) { next ->
                    tab = next
                    rebuildTabs()
                },
                FrameLayout.LayoutParams(-1, -2),
            )
            (sizeTab.parent as? android.view.ViewGroup)?.removeView(sizeTab)
            (dependentHolder.parent as? android.view.ViewGroup)?.removeView(dependentHolder)
            deckHolder.removeAllViews()
            deckHolder.addView(sheetTabDeck(listOf(sizeTab, dependentHolder), tab), FrameLayout.LayoutParams(-1, -2))
        }
        rebuildTabs()

        compositeSheet(
            R.string.sheet_icons_labels,
            folderSheetBody(sheetPreviewStage(previewBox, wallpaper = true), tabsHolder, deckHolder),
            staged = true,
        ) {
            applyChoice(iconSizeChoice, iconSizeVal)
            applyChoice(namesChoice, titlePos)
            applyChoice(sizeChoice, sizeVal)
            applyChoice(fontChoice, fontVal)
            applyChoice(colorChoice, colorVal)
            changed()
        }
    }
}
