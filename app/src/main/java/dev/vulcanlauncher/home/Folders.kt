package dev.vulcanlauncher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.vulcanlauncher.FolderChild
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.drawer.drawerPageIndicatorStyle
import dev.vulcanlauncher.icons.IconStyle
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.icons.ShapePlaceholderDrawable
import dev.vulcanlauncher.icons.Symbol
import dev.vulcanlauncher.icons.shapePath
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.badgeMode
import dev.vulcanlauncher.model.chunks
import dev.vulcanlauncher.model.labelOrder
import dev.vulcanlauncher.model.takeFromFolder
import dev.vulcanlauncher.settings.appSwitches
import dev.vulcanlauncher.ui.confirm
import dev.vulcanlauncher.ui.iconButton
import dev.vulcanlauncher.ui.luminance
import dev.vulcanlauncher.ui.onHold
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.softInk
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.withAlpha
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

const val MAX_FOLDER_PREVIEW = 9
val PREVIEWS = listOf("grid", "grid3", "stack", "line", "fan", "radial")
val PREVIEW_NAMES =
    listOf(
        R.string.sheet_tab_grid,
        R.string.preview_grid3,
        R.string.preview_stack,
        R.string.preview_line,
        R.string.preview_fan,
        R.string.preview_radial,
    )
val FOLDER_BGS = listOf("none", "circle", "disc", "platform", "square", "squircle", "icon", "border")
val FOLDER_BG_NAMES =
    listOf(
        R.string.folderbg_none,
        R.string.folderbg_circle,
        R.string.folderbg_disc,
        R.string.folderbg_platform,
        R.string.folderbg_square,
        R.string.shape_squircle,
        R.string.folderbg_icon,
        R.string.folderbg_border,
    )

/** Where one preview icon goes inside a folder icon: centre and size as fractions of the icon, rotation in degrees. */
data class Slot(val cx: Float, val cy: Float, val size: Float, val rotation: Float = 0f)

/** Preview slots for the first [n] folder items, in drawing order of the items (item 0 first). */
fun folderPreview(style: String, n: Int, firstBig: Boolean): List<Slot> {
    if (n == 0) return emptyList()
    if (firstBig)
        return listOf(Slot(0.5f, 0.42f, 0.56f)) +
            listOf(Slot(0.25f, 0.82f, 0.26f), Slot(0.5f, 0.82f, 0.26f), Slot(0.75f, 0.82f, 0.26f)).take(n - 1)
    return when (style) {
        // For 4 or fewer icons, scale up to the 2×2 preview so small folders don't leave empty 3×3 columns (#274).
        // For 5+, rows sit in the middle and a short last row is centred (L4-08).
        "grid3" ->
            if (n <= 4) folderPreview("grid", n, false)
            else {
                val shown = minOf(n, MAX_FOLDER_PREVIEW)
                val rows = (shown + 2) / 3
                List(shown) { i ->
                    val inRow = if (i / 3 == rows - 1) shown - (rows - 1) * 3 else 3
                    Slot(0.5f + 0.26f * (i % 3 - (inRow - 1) / 2f), 0.5f + 0.26f * (i / 3 - (rows - 1) / 2f), 0.24f)
                }
            }
        "stack" -> List(minOf(n, 3)) { Slot(0.42f + 0.08f * it, 0.42f + 0.08f * it, 0.56f) }
        "line" -> {
            val count = minOf(n, 3)
            List(count) { Slot(0.5f + 0.3f * (it - (count - 1) / 2f), 0.5f, 0.28f) }
        }
        "fan" ->
            listOf(Slot(0.5f, 0.52f, 0.52f), Slot(0.36f, 0.56f, 0.48f, -18f), Slot(0.64f, 0.56f, 0.48f, 18f)).take(n)
        "radial" -> {
            val count = minOf(n, 6)
            if (count == 1) listOf(Slot(0.5f, 0.5f, 0.3f))
            else
                List(count) {
                    val a = -Math.PI / 2 + 2 * Math.PI * it / count
                    Slot((0.5 + 0.28 * Math.cos(a)).toFloat(), (0.5 + 0.28 * Math.sin(a)).toFloat(), 0.3f)
                }
        }
        // One or two icons sit on the middle row; three form an upright triangle (one centred on top, two below, #186).
        else ->
            when (n) {
                1 -> listOf(Slot(0.5f, 0.5f, 0.42f))
                2 -> listOf(Slot(0.29f, 0.5f, 0.41f), Slot(0.71f, 0.5f, 0.41f))
                3 -> listOf(Slot(0.5f, 0.29f, 0.41f), Slot(0.29f, 0.71f, 0.41f), Slot(0.71f, 0.71f, 0.41f))
                else ->
                    listOf(
                            Slot(0.29f, 0.29f, 0.41f),
                            Slot(0.71f, 0.29f, 0.41f),
                            Slot(0.29f, 0.71f, 0.41f),
                            Slot(0.71f, 0.71f, 0.41f),
                        )
                        .take(n)
            }
    }
}

/** How far a clipped folder preview expands about the icon's centre, so its icons reach across the background's rim. */
private const val CLIP_SPREAD = 1.1f

/**
 * The preview slots a folder icon draws with [clip] (`"off"` = inset, `"on"` = spread and cut at the rim, `"overhang"`
 * = spread and drawn past the rim, #186, #227) and background [bg]. With `"on"` or `"overhang"` on a background with a
 * rim, the layout expands about the icon's centre so preview icons reach across the rim; with `"off"` or a rimless
 * background (`"none"`, `"platform"`), the slots are [folderPreview]'s, inset inside the shape.
 */
fun folderDrawSlots(style: String, n: Int, firstBig: Boolean, clip: String, bg: String): List<Slot> {
    val slots = folderPreview(style, n, firstBig)
    if (clip == "off" || bg == "none" || bg == "platform") return slots
    return slots.map { s ->
        Slot(
            0.5f + (s.cx - 0.5f) * CLIP_SPREAD,
            0.5f + (s.cy - 0.5f) * CLIP_SPREAD,
            s.size * CLIP_SPREAD,
            s.rotation,
        )
    }
}

/** A folder's home-screen icon: background plus previews of its first items. */
class FolderIcon(
    private val icons: List<Drawable>,
    private val style: String,
    private val bg: String,
    private val color: Int,
    private val clip: String,
    private val firstBig: Boolean,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val b = RectF()
    private val oval = RectF()
    private val shape = Path()
    private val slots = folderDrawSlots(style, icons.size, firstBig, clip, bg)
    private val shapeBounds = Rect()
    private var shapeReady = false
    /** "border": the icon shape's outline only, in the folder icon colour, with no fill. */
    private val border = bg.startsWith("border:")

    /** True while any preview slot is still waiting for async icon decoding. */
    internal val hasPlaceholders: Boolean
        get() = icons.any { it is ShapePlaceholderDrawable }

    /**
     * Paints a [size]×[size] software representation off the UI thread for [dev.vulcanlauncher.icons.IconImage] shadow
     * and badge-colour extraction, avoiding synchronous UI-thread `HardwareRenderer` snapshots per folder.
     */
    internal fun drawSoftware(canvas: Canvas, size: Int, silhouetteOnly: Boolean = true) {
        val rect = Rect(0, 0, size, size)
        val w = size.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val clipPath =
            if (bg != "none") {
                val path = Path()
                when (bg) {
                    "circle",
                    "disc" -> path.addCircle(w / 2f, w / 2f, w / 2f, Path.Direction.CW)
                    "square" -> path.addRoundRect(RectF(rect), w / 5f, w / 5f, Path.Direction.CW)
                    "platform" -> path.addOval(RectF(0f, w * 0.7f, w, w), Path.Direction.CW)
                    else ->
                        path.set(
                            shapePath(
                                bg.substringAfter(':'),
                                if (border) Rect(rect).apply { (size / 48).let { inset(it, it) } } else rect,
                            ),
                        )
                }
                if (!border) {
                    p.style = Paint.Style.FILL
                    p.color = if (silhouetteOnly) color or 0xFF000000.toInt() else color
                    canvas.drawPath(path, p)
                    if (silhouetteOnly && bg != "platform") return
                } else {
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = w / 24f
                    p.color = color or 0xFF000000.toInt()
                    canvas.drawPath(path, p)
                }
                if (clip == "on" && bg != "platform") path else null
            } else null
        val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.save()
        if (clipPath != null) canvas.clipPath(clipPath)
        for (i in slots.indices.reversed()) {
            val s = slots[i]
            val half = s.size * w / 2f
            val cx = s.cx * w
            val cy = s.cy * w
            val dst = Rect((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
            val dr = icons.getOrNull(i) ?: continue
            val bd = dr as? android.graphics.drawable.BitmapDrawable
            val bmp = bd?.bitmap?.takeIf { !it.isRecycled }
            if (bmp != null) {
                val sw =
                    if (bmp.config == android.graphics.Bitmap.Config.HARDWARE)
                        bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                    else bmp
                if (sw != null) {
                    canvas.save()
                    if (s.rotation != 0f) canvas.rotate(s.rotation, cx, cy)
                    canvas.drawBitmap(sw, null, dst, bmpPaint)
                    canvas.restore()
                    if (sw !== bmp) sw.recycle()
                }
            } else if (silhouetteOnly) {
                canvas.save()
                if (s.rotation != 0f) canvas.rotate(s.rotation, cx, cy)
                p.style = Paint.Style.FILL
                p.color = 0xFF000000.toInt()
                canvas.drawOval(RectF(dst), p)
                canvas.restore()
            }
        }
        canvas.restore()
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        shapeReady = false
    }

    private fun updateShape(bounds: Rect) {
        shapeBounds.set(bounds)
        shapeReady = true
        b.set(bounds)
        val w = b.width()
        shape.rewind()
        when (bg) {
            "circle",
            "disc" -> shape.addCircle(b.centerX(), b.centerY(), w / 2, Path.Direction.CW)
            "square" -> shape.addRoundRect(b, w / 5, w / 5, Path.Direction.CW)
            "platform" ->
                shape.addOval(oval.apply { set(b.left, b.bottom - w * 0.3f, b.right, b.bottom) }, Path.Direction.CW)
            "none" -> {}
            // "squircle", "icon:<icon shape>", or "border:<icon shape>", inset so the whole ring shows.
            else ->
                shape.set(
                    shapePath(
                        bg.substringAfter(':'),
                        if (border) Rect(bounds).apply { (bounds.width() / 48).let { inset(it, it) } } else bounds,
                    ),
                )
        }
    }

    override fun draw(canvas: Canvas) {
        if (!shapeReady || shapeBounds != bounds) updateShape(bounds)
        val w = b.width()
        paint.style = Paint.Style.FILL
        paint.color = color
        if (bg != "none" && !border) canvas.drawPath(shape, paint)
        if (border) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = w / 24
            paint.color = color or 0xFF000000.toInt()
            canvas.drawPath(shape, paint)
        } else if (bg == "disc") {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = w / 24
            paint.color = color or 0xFF000000.toInt()
            canvas.drawCircle(b.centerX(), b.centerY(), w / 2 - w / 48, paint)
        } else if (bg != "none" && bg != "platform") {
            // Subtle crisp hairline rim so folder plates read cleanly over any wallpaper (#186).
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(1f, w / 48f)
            paint.color = 0x4DFFFFFF
            canvas.drawPath(shape, paint)
        }
        canvas.save()
        if (clip == "on" && bg != "none" && bg != "platform") canvas.clipPath(shape)
        for (i in slots.indices.reversed()) { // first item on top
            val s = slots[i]
            val half = s.size * w / 2
            val cx = b.left + s.cx * w
            val cy = b.top + s.cy * b.height()
            canvas.save()
            if (s.rotation != 0f) canvas.rotate(s.rotation, cx, cy)
            icons[i].setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
            icons[i].draw(canvas)
            canvas.restore()
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Deprecated("Required override") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * Initials for a [GlyphIcon] from the first [count] Unicode code points of [name], uppercased. Slices by code point so
 * emoji and other supplementary characters are never split into lone UTF-16 surrogates (tofu).
 */
fun glyphInitials(name: String, count: Int): String {
    if (name.isEmpty() || count <= 0) return ""
    val end = name.offsetByCodePoints(0, minOf(count, name.codePointCount(0, name.length)))
    return name.substring(0, end).uppercase()
}

private fun withoutLoneSurrogates(s: String): String {
    if (s.none { Character.isSurrogate(it) }) return s
    val out = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) {
            out.append(c).append(s[i + 1])
            i += 2
        } else {
            if (!Character.isSurrogate(c)) out.append(c)
            i++
        }
    }
    return out.toString()
}

/** Icon for an action shortcut, web search or contact: a tonal disc with a [symbol] or a short [text]. */
class GlyphIcon(
    private val bg: Int,
    private val fg: Int,
    text: String? = null,
    private val symbol: String? = null,
) : Drawable() {
    private val text = text?.let(::withoutLoneSurrogates)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val cachedSymbol = symbol?.let { Symbol(it, fg, 0) }

    override fun draw(canvas: Canvas) {
        val b = bounds
        paint.color = bg
        canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), b.width() / 2f, paint)
        if (cachedSymbol != null) {
            val q = b.width() / 4
            cachedSymbol.setBounds(b.left + q, b.top + q, b.right - q, b.bottom - q)
            cachedSymbol.draw(canvas)
            return
        }
        paint.color = fg
        paint.textSize = b.height() * 0.42f
        canvas.drawText(text ?: "", b.exactCenterX(), b.exactCenterY() - (paint.ascent() + paint.descent()) / 2, paint)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Deprecated("Required override") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

// ---- Folder behaviour: making one by dragging, emptying it, and its window (as in Launcher3) ----

/**
 * Resolves the closed folder icon background fill (#168). When [iconColor] is `"window"`, follows the open folder's
 * [windowColor] and [windowAlpha] (`0..100`). Otherwise uses the user's independent `#RRGGBB` (opaque) or `#AARRGGBB`
 * (custom opacity) colour.
 */
fun resolveFolderIconTint(
    iconColor: String,
    windowColor: Int,
    windowAlpha: Int,
    parse: (String) -> Int?,
): Int {
    if (iconColor != "window") {
        val parsed = parse(iconColor)
        if (parsed != null) {
            val hex = iconColor.trim().removePrefix("#")
            return if (hex.length == 8) parsed else (parsed and 0xFFFFFF) or 0xFF000000.toInt()
        }
    }
    return (windowColor and 0xFFFFFF) or ((0xE6 * windowAlpha.coerceIn(0, 100) / 100) shl 24)
}

/** Open folder icon size in dp: `"home"` (or unset/invalid) follows [homeIconDp]; otherwise clamped to 32..96 dp. */
fun resolveFolderIconDp(setting: String, homeIconDp: Int): Int = setting.toIntOrNull()?.coerceIn(32, 96) ?: homeIconDp

/**
 * Folder labels take home's label shadow where it helps: light text on a see-through window, with the wallpaper behind
 * it. On an opaque window, or under dark text, the dark shadow only smudges (Nova's folders have it off by default).
 */
fun folderLabelShadow(homeShadow: Boolean, windowAlphaPercent: Int, ink: Int): Boolean =
    homeShadow && windowAlphaPercent < 100 && luminance(ink) > 0.5

/**
 * How many rows fit in a folder window page (or before vertical scroll). A page can't scroll, so paged rows are capped
 * at [fitRows], the rows the window's height holds (in landscape, five rows ran off the screen: L4-06).
 */
fun folderPageRows(
    totalRows: Int,
    shownRows: Int?,
    full: Boolean,
    horizontal: Boolean,
    fitRows: Int = Int.MAX_VALUE,
): Int =
    when {
        horizontal -> minOf(shownRows ?: if (full) 5 else 4, maxOf(1, fitRows))
        shownRows != null -> shownRows
        full -> maxOf(1, totalRows)
        else -> minOf(maxOf(1, totalRows), 4)
    }

/**
 * Viewport height in px of a vertically scrolling folder's [ScrollView]: honours [shownRows] (or 4 rows in a pop-up or
 * bottom card, all rows in fullscreen) while clamping to [availHeight] so the card's title bar and ⋮ menu never clip
 * off-screen in landscape.
 */
fun folderScrollHeight(totalRows: Int, shownRows: Int?, cellH: Int, availHeight: Int, full: Boolean): Int {
    val desired =
        (if (full && shownRows == null) maxOf(1, totalRows) else minOf(maxOf(1, totalRows), shownRows ?: 4)) * cellH
    return if (availHeight > 0) minOf(desired, maxOf(cellH, availHeight)) else desired
}

/** Number of horizontal pages needed for [itemCount] apps at [cols] × [pageRows]. */
fun folderPageCount(itemCount: Int, cols: Int, pageRows: Int): Int =
    maxOf(1, ceil(itemCount / maxOf(1, cols * pageRows).toDouble()).toInt())

/**
 * The direction a folder child icon swipe takes, from the touch's displacement ([dx], [dy]) past [slop]. Returns `"up"`
 * or `"down"` when the vertical movement is dominant and that direction has an action ([hasUp], [hasDown]); null for a
 * tap, a sideways move (the folder's horizontal paging takes it), or a direction with no action (the ScrollView
 * scrolls). Screen coordinates: negative [dy] is up.
 */
fun folderChildSwipeDir(dx: Float, dy: Float, slop: Float, hasUp: Boolean, hasDown: Boolean): String? {
    if (abs(dy) <= slop || abs(dx) >= abs(dy)) return null
    return when {
        dy < 0 && hasUp -> "up"
        dy > 0 && hasDown -> "down"
        else -> null
    }
}

/** Fill of folder icons, also used by the hover disc that previews a new folder. */
// A chosen colour is as solid as the theme's: at 60% a dark wallpaper showed through, and the icon was darker than its
// open window. Folder opacity scales it when following the open window, or folderIconColor overrides independently
// (#168).
fun MainActivity.folderTint(surfaceFallback: Int = m3.surfaceHigh) =
    resolveFolderIconTint(
        looks.str("folderIconColor"),
        if (looks.str("folderColor") == "system") surfaceFallback else looks.color("folderColor"),
        looks.int("folderAlpha"),
    ) {
        runCatching { android.graphics.Color.parseColor(it) }.getOrNull()
    }

fun MainActivity.folderIcon(children: List<Item>) =
    folderFace(children.take(MAX_FOLDER_PREVIEW).mapNotNull { resolve(it)?.second })

internal fun MainActivity.folderFace(
    previews: List<Drawable>,
    surfaceFallback: Int = m3.surfaceHigh,
    borderFallback: Int = if (m3.dark) m3.onSurfaceVariant else surfaceFallback,
): FolderIcon {
    val bg = looks.str("folderBg")
    return FolderIcon(
        previews,
        looks.str("folderPreview"),
        if (bg == "icon" || bg == "border") "$bg:" + looks.str("shape") else bg,
        folderTint(if (bg == "border") borderFallback else surfaceFallback),
        looks.str("folderClip"),
        looks.on("folderFirstBig"),
    )
}

/**
 * Drag feedback for folders: the hover disc while making one, and the settle of a folder icon whose contents changed.
 */
class FolderFx(private val a: MainActivity) {
    private var hover: Item? = null
    private var hoverCell: CellLayout? = null
    private var ringAnim: ValueAnimator? = null
    private var settling: Item? = null
    private var settleFrom = 1f
    /** `(page, x, y)` of the currently open home folder whose tile stays hidden across [MainActivity.render] (#186). */
    private var openFolderSpot: Triple<Int, Int, Int>? = null
    private var openFolderToken = 0L

    private fun openFolderTile(): View? {
        val (p, x, y) = openFolderSpot ?: return null
        return a.views.entries.firstOrNull { (it, _) -> it.folder && it.page == p && it.x == x && it.y == y }?.value
    }

    fun hideOpenFolder(spot: Triple<Int, Int, Int>): Long {
        openFolderTile()?.alpha = 1f
        openFolderSpot = spot
        openFolderTile()?.alpha = 0f
        return ++openFolderToken
    }

    /** Restores the hidden folder tile only if [token] is still the active open folder (#186). */
    fun showOpenFolder(token: Long) {
        if (openFolderToken != token) return
        openFolderTile()?.alpha = 1f
        openFolderSpot = null
    }

    /** Drops open-folder tracking on home teardown so a cancelled close animation never leaves a tile hidden. */
    fun clearOpenFolder() {
        openFolderToken++
        openFolderTile()?.alpha = 1f
        openFolderSpot = null
        clearHover()
    }

    /**
     * While a drag rests on an icon it can merge with, a folder-coloured disc grows behind that icon and the icon sinks
     * a little into it; moving off ([target] null) shrinks the disc away.
     */
    fun hover(cell: CellLayout, target: Item?) {
        if (target == hover && (target == null || cell === hoverCell)) return
        hover
            ?.let { a.views[it] }
            ?.let { (it as? IconView)?.image?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(150)?.start() }
        ringAnim?.cancel()
        hoverCell?.takeIf { it !== cell }?.ringR = 0f
        hover = target
        hoverCell = cell
        val image = target?.let { a.views[it] as? IconView }?.image
        val to =
            if (image != null) {
                val v = image.parent as View
                cell.ringX = v.left + image.left + image.width / 2f
                cell.ringY = v.top + image.top + image.height / 2f
                cell.ringPaint.color = a.folderTint()
                image.animate().scaleX(0.88f).scaleY(0.88f).setDuration(200).start()
                cell.tick()
                image.width * 0.75f
            } else 0f
        ringAnim =
            ValueAnimator.ofFloat(cell.ringR, to).apply {
                duration = if (to > 0) 220 else 150
                interpolator = if (to > 0) OvershootInterpolator(1.6f) else DecelerateInterpolator()
                addUpdateListener { cell.ringR = it.animatedValue as Float }
                start()
            }
    }

    fun clearHover() {
        ringAnim?.cancel()
        ringAnim = null
        hover
            ?.let { a.views[it] }
            ?.let { (it as? IconView)?.image?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(150)?.start() }
        hoverCell?.ringR = 0f
        hover = null
        hoverCell = null
    }

    /**
     * After the next render, [item]'s icon eases from [from]× to its size: grown out of the disc, or shrunk by a loss.
     */
    fun settleNext(item: Item, from: Float) {
        settling = item
        settleFrom = from
    }

    /** Called at the end of every render. */
    fun settle() {
        openFolderTile()?.alpha = 0f
        val image = settling?.let { a.views[it] as? IconView }?.image
        settling = null
        image ?: return
        image.scaleX = settleFrom
        image.scaleY = settleFrom
        image.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(OvershootInterpolator(2f)).start()
    }
}

/** The icon or folder under ([px], [py]) that dropping [payload] there would merge into, or null. */
fun MainActivity.mergeTarget(cell: CellLayout, px: Float, py: Float, payload: Any?): Item? {
    if (!drag.dragMoved || drag.asChild(payload) == null) return null
    val (fx, fy) = cell.cellAt(px, py)
    val view = cell.viewAt(fx, fy, ignore = (payload as? Item)?.let(views::get)) ?: return null
    val target = viewItems[view] ?: return null
    // Only the inner 70% center zone merges into a folder; outer edges let make-space reorder push icons aside.
    if (view.width > 0 && view.height > 0) {
        val rx = (px - view.left) / view.width
        val ry = (py - view.top) / view.height
        if (rx < 0.15f || rx > 0.85f || ry < 0.15f || ry > 0.85f) return null
    }
    return target.takeIf {
        it != payload &&
            !(payload is FolderChild &&
                it.folder &&
                it.page == payload.page &&
                it.x == payload.x &&
                it.y == payload.y) &&
            (it.isApp || it.folder || it.isShortcut || it.isAction || it.action == "activity")
    }
}

/**
 * Drops [child] (the dragged [payload] as a folder item) onto [target]: into it if it's a folder, else a new folder of
 * both.
 */
fun MainActivity.mergeIntoFolder(target: Item, child: Item, payload: Any?): Boolean {
    val merged =
        if (target.folder) target.copy(children = target.children + child)
        else
            Item(
                target.page,
                target.x,
                target.y,
                target.w,
                target.h,
                folder = true,
                label = "",
                children = listOf(drag.asChild(target)!!, child),
            )
    // Both still there, or nothing changes: the dragged icon then reappears where it was.
    if (target !in items) return false
    val rest = detached(items, payload)?.toMutableList() ?: return false
    // still there: detached only touches the dragged icon or its own folder, never the target
    rest[rest.indexOf(target).takeIf { it >= 0 } ?: return false] = merged
    editLayout(redraw = false) { it.copy(items = rest) }
    root.confirm()
    folderFx.settleNext(merged, 1.3f)
    renderEdit()
    return true
}

/**
 * Where [f] is in [list]. A folder window, menu or drag holds the folder as it was when it opened, and a rename or sort
 * since has replaced that item: it's then found by its cell.
 */
fun folderIndexIn(list: List<Item>, f: Item): Int =
    list.indexOf(f).takeIf { it >= 0 }
        ?: list.indexOfFirst { it.folder && it.page == f.page && it.x == f.x && it.y == f.y }

/** Where [f] is in [MainActivity.items] (see [folderIndexIn]). */
fun MainActivity.folderIndex(f: Item) = folderIndexIn(items, f)

/**
 * [list] with one item taken out of a folder, or null when it's gone; a folder left with one item turns back into that
 * item. The rest settles in place.
 */
fun MainActivity.withoutFolderChild(list: List<Item>, fc: FolderChild): List<Item>? {
    val now = takeFromFolder(list, fc.page, fc.x, fc.y, fc.child) ?: return null
    // What's left on that cell (the folder, or its last icon) settles into place.
    if (now.size == list.size)
        now.firstOrNull { it.page == fc.page && it.x == fc.x && it.y == fc.y }?.let { folderFx.settleNext(it, 0.82f) }
    return now
}

/** Takes one item out of a folder ([withoutFolderChild]) and saves; false when it was gone. */
fun MainActivity.removeFromFolder(fc: FolderChild, redraw: Boolean = true): Boolean {
    val now = withoutFolderChild(items, fc) ?: return false
    editLayout(redraw) { it.copy(items = now) }
    if (fc.child.isShortcut) syncPins(fc.child.pkg, fc.child.user)
    return true
}

/** The folder [fc] came from, as it is now. */
fun MainActivity.folderOf(fc: FolderChild) = items.firstOrNull {
    it.folder && it.page == fc.page && it.x == fc.x && it.y == fc.y
}

/**
 * Launcher3's folder reveal. [card]'s background grows out of the folder icon's shape at [from] (root coordinates) into
 * its rounded box, while each icon in [grid] flies from its spot in the icon's preview ([slots], fractions of the icon)
 * to its cell; icons past the preview grow out of the icon's centre. [name] fades in last. Closing ([open] false) runs
 * it all back into the icon, then calls [done]. It starts on the first frame after layout, so nothing flashes in place
 * first.
 */
private fun MainActivity.reveal(
    card: View,
    grid: ViewGroup,
    name: View,
    from: Rect,
    slots: List<Slot>,
    startCorner: Float,
    corner: Float,
    open: Boolean,
    at: Float = if (open) 0f else 1f,
    started: (ValueAnimator) -> Unit = {},
    done: () -> Unit = {},
): () -> Unit {
    var f = at
    fun lerp(x: Float, y: Float) = x + (y - x) * f
    // The folder icon draws in the largest square of its view, centred.
    val side = minOf(from.width(), from.height()).toFloat()
    val sx = from.left + (from.width() - side) / 2
    val sy = from.top + (from.height() - side) / 2
    card.outlineProvider =
        object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                val l = sx - v.left
                val t = sy - v.top - v.translationY
                o.setRoundRect(
                    lerp(l, 0f).roundToInt(),
                    lerp(t, 0f).roundToInt(),
                    lerp(l + side, v.width.toFloat()).roundToInt(),
                    lerp(t + side, v.height.toFloat()).roundToInt(),
                    lerp(startCorner, corner),
                )
            }
        }
    card.clipToOutline = true
    val iconFill = if (looks.str("folderBg").let { it == "none" || it == "border" }) 0 else folderTint()
    card.backgroundTintMode = android.graphics.PorterDuff.Mode.SRC_ATOP
    /** Where one icon starts: offset from its cell (px), scale and rotation; [label] fades with the reveal. */
    class Fly(
        val v: View,
        val dx: Float,
        val dy: Float,
        val s: Float,
        val rot: Float,
        val label: View?,
        val inPreview: Boolean,
    )
    var flies = emptyList<Fly>()
    fun frame() {
        val k = 1 - f
        for (fl in flies) fl.v.apply {
            translationX = fl.dx * k
            translationY = fl.dy * k
            scaleX = lerp(fl.s, 1f)
            scaleY = scaleX
            rotation = fl.rot * k
            if (!fl.inPreview) alpha = f
            fl.label?.alpha = ((f - 0.4f) / 0.6f).coerceIn(0f, 1f)
        }
        name.alpha = ((f - 0.5f) * 2).coerceIn(0f, 1f)
        // The background starts in the folder icon's own colour and blends into the window's (Launcher3 does the same).
        if (iconFill != 0)
            card.backgroundTintList =
                android.content.res.ColorStateList.valueOf(
                    iconFill and 0xFFFFFF or ((1 - f) * android.graphics.Color.alpha(iconFill)).roundToInt().shl(24),
                )
        card.invalidateOutline()
    }
    fun begin() {
        flies =
            (0 until grid.childCount).mapNotNull { i ->
                val v = grid.getChildAt(i) as? IconView ?: return@mapNotNull null
                val img = v.image
                val r = homeMenus.screenRect(img)
                val size = minOf(img.width, img.height).toFloat().coerceAtLeast(1f)
                v.pivotX = img.left + img.width / 2f
                v.pivotY = img.top + img.height / 2f
                val label = if (v.childCount > 1) v.getChildAt(1) else null
                val slot = slots.getOrNull(i)
                if (slot != null)
                    Fly(
                        v,
                        sx + slot.cx * side - r.exactCenterX(),
                        sy + slot.cy * side - r.exactCenterY(),
                        slot.size * side / size,
                        slot.rotation,
                        label,
                        true,
                    )
                else Fly(v, sx + side / 2 - r.exactCenterX(), sy + side / 2 - r.exactCenterY(), 0.2f, 0f, label, false)
            }
        frame()
        ValueAnimator.ofFloat(f, if (open) 1f else 0f).apply {
            // Short cubic ease-out both ways: moving from the first frame and done when it looks done. Emphasized
            // curves
            // (a long creep in, a slow start out) measured as half a second of lag on a 120 Hz phone.
            // A close that cuts an open short runs back from where the open got to, in its share of the time.
            duration = ((if (open) 200 else 160) * abs((if (open) 1f else 0f) - f)).toLong()
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                f = it.animatedValue as Float
                frame()
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (open) {
                            card.clipToOutline = false
                            card.outlineProvider = ViewOutlineProvider.BACKGROUND
                            card.backgroundTintList = null
                        }
                        done()
                    }
                },
            )
            start()
            started(this)
        }
    }
    val token = lifetime.token()
    var cancelled = false
    if (card.isLaidOut && !card.isLayoutRequested) {
        begin()
        return { cancelled = true }
    }
    val observer = card.viewTreeObserver
    val listener =
        object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val target = if (observer.isAlive) observer else card.viewTreeObserver
                if (target.isAlive) target.removeOnPreDrawListener(this)
                if (!cancelled && token() && card.isAttachedToWindow) begin()
                return true
            }
        }
    observer.addOnPreDrawListener(listener)
    return {
        cancelled = true
        val target = if (observer.isAlive) observer else card.viewTreeObserver
        if (target.isAlive) target.removeOnPreDrawListener(listener)
    }
}

/** Opens a home-screen folder; its name is editable in the window. */
fun MainActivity.openFolder(item: Item) {
    drawerOrNull?.hide()
    var folder = item
    var reordered = false
    openFolderWindow(
        item.label,
        item.children,
        if (locked) null
        else
            { name ->
                var renamed = false
                editItems { list ->
                    val i = folderIndexIn(list, folder)
                    if (i >= 0 && name != list[i].label) {
                        folder = list[i].copy(label = name)
                        list[i] = folder
                        renamed = true
                    }
                }
                if (!renamed && reordered) render()
            },
        reorder =
            if (locked) null
            else
                { from, to ->
                    editItems(redraw = false) { list ->
                        val i = folderIndexIn(list, folder)
                        if (i >= 0) {
                            val cur = list[i]
                            if (from in cur.children.indices && to in cur.children.indices) {
                                if (from != to) reordered = true
                                folder =
                                    cur.copy(children = cur.children.toMutableList().apply { add(to, removeAt(from)) })
                                list[i] = folder
                            }
                        }
                    }
                    folder.children
                },
        icon = (views[item] as? IconView)?.image,
        anchorSpot = Triple(item.page, item.x, item.y),
        // Locked: the name opens the lock sheet, and unlocking opens the folder again, its name editable.
        onLockedTitle =
            if (locked) {
                {
                    layoutLock.ask {
                        closeOverlay(animate = false)
                        items
                            .firstOrNull { it.folder && it.page == folder.page && it.x == folder.x && it.y == folder.y }
                            ?.let { openFolder(it) }
                    }
                }
            } else null,
        more =
            if (locked) null
            else
                { v ->
                    homeMenus.showMenu(homeMenus.screenRect(v), narrow = true) {
                        with(homeMenus) {
                            addActions(folderActions(folder, reopen = true), 4, lead = setOf("check", "sort"))
                        }
                    }
                },
        reload = {
            items
                .firstOrNull { it.folder && it.page == folder.page && it.x == folder.x && it.y == folder.y }
                ?.also { folder = it }
                ?.children
        },
    ) { _, child ->
        FolderChild(folder.page, folder.x, folder.y, child)
    }
}

/** Nova's folder actions: pick its apps, or sort them A to Z. [reopen] shows the folder again after a sort. */
fun MainActivity.folderActions(f: Item, reopen: Boolean = false) =
    listOf(
        Triple("check", getString(R.string.folder_select_apps)) {
            closeOverlay()
            val live = items.getOrNull(folderIndex(f)) ?: f
            selectFolderApps(live)
        },
        Triple("sort", getString(R.string.folder_sort)) {
            val live = items.getOrNull(folderIndex(f)) ?: f
            val order = labelOrder()
            // setFolderChildren triggers render() -> refreshOverlay(), updating an open folder in place without
            // closing.
            setFolderChildren(live, live.children.sortedWith(compareBy(order) { resolve(it)?.first?.toString() ?: "" }))
        },
    )

/**
 * Ticks the folder's apps on or off: kept ones stay in place, new ones go at the end; its shortcuts and actions stay.
 */
private fun MainActivity.selectFolderApps(f: Item) {
    val keys = f.children.mapNotNull { c -> drag.appOf(c)?.key?.takeIf { c.isApp } }
    appSwitches(f.label.ifEmpty { getString(R.string.folder) }, keys) { chosen ->
        val kept = keptFolderChildren(f.children, chosen) { drag.appOf(it)?.key }
        val added = chosen.filter { it !in keys }.mapNotNull { repo.app(it)?.let(drag::asChild) }
        setFolderChildren(f, kept + added)
    }
}

/**
 * A folder's [children] left after picking [chosen] apps. Apps the picker couldn't show ([keyOf] null: a locked Private
 * Space, mid-update) stay, as do shortcuts and actions.
 */
fun keptFolderChildren(children: List<Item>, chosen: Collection<String>, keyOf: (Item) -> String?) =
    children.filter { c ->
        !c.isApp || keyOf(c)?.let { it in chosen } ?: true
    }

/** Replaces [old]'s children; with one left it turns back into that item, with none it goes. */
fun MainActivity.setFolderChildren(old: Item, children: List<Item>) {
    editItems { list ->
        val i = folderIndexIn(list, old)
        if (i < 0) return@editItems
        val f = list[i]
        when (children.size) {
            0 -> list.removeAt(i)
            1 -> list[i] = children[0].copy(page = f.page, x = f.x, y = f.y, w = f.w, h = f.h)
            else -> list[i] = f.copy(children = children)
        }
    }
}

/**
 * Room in dp around the grid of an open folder: symmetric 16 dp padding on all sides so top icons don't press against
 * the card's upper rim (#352).
 */
fun folderPadding(full: Boolean) = 16

/** Start of a [size] span centred on [center], kept within [min]..[max] (or at [min] if it doesn't fit). */
fun spanAround(center: Int, size: Int, min: Int, max: Int) = (center - size / 2).coerceIn(min, maxOf(min, max - size))

/**
 * A folder window's columns and cell width for [n] items. Sized to its contents: 2 items 2×1, 4 are 2×2, 6 are 3×2, 16
 * are 4×4, and larger folders expand up to 5 columns in portrait (6 in landscape) when width allows (#197), or [want]
 * columns when set. Cells narrow from [cellW] to fit [avail] px; a column goes only when they'd be under [minW].
 */
fun folderGrid(
    n: Int,
    cellW: Int,
    minW: Int,
    avail: Int,
    want: Int? = null,
    landscape: Boolean = false,
): Pair<Int, Int> {
    val maxAuto = if (landscape) 6 else 5
    val cols = (want ?: ceil(sqrt(n.toDouble())).toInt().coerceIn(1, maxAuto)).coerceAtMost(maxOf(1, avail / minW))
    return cols to minOf(cellW, avail / cols)
}

/**
 * Safe horizontal span `[left, right]` inside a [rootWidth]-px window, clear of bars, cutouts and a side dock: a column
 * dock on the right limits the right edge ([dockLeft]), one on the left (RTL) limits the left edge ([dockRight]).
 */
fun folderHorizontalBounds(
    rootWidth: Int,
    insetLeft: Int,
    insetRight: Int,
    dockLeft: Int?,
    dockRight: Int? = null,
): Pair<Int, Int> {
    val left = insetLeft.coerceIn(0, maxOf(0, rootWidth))
    val safeRight = (rootWidth - insetRight).coerceIn(left, maxOf(0, rootWidth))
    val start = if (dockRight != null) maxOf(left, dockRight.coerceIn(left, safeRight)) else left
    val right = if (dockLeft != null) dockLeft.coerceIn(start, safeRight) else safeRight
    return start to right
}

/**
 * Shows [children] in a pop-up or full-screen folder window. [payload] makes the drag payload for child [i]. With
 * [reorder] (home and drawer folders), icons reorder as in Launcher3 (it returns the new order); dragged off the
 * folder, an icon leaves the window for home ([payload] decides whether the drop moves it or copies it). With [icon]
 * (the folder icon's image), the pop-up grows out of it and closes back into it, under the thumb, instead of opening
 * mid-screen; the icon hides while the folder is open, as in Launcher3. It opens over whatever is showing: from the
 * drawer, Back closes it back to the drawer. [more] opens the folder's own menu from a ⋮ beside its name.
 */
fun MainActivity.openFolderWindow(
    title: String,
    children: List<Item>,
    onRename: ((String) -> Unit)?,
    reorder: ((from: Int, to: Int) -> List<Item>)? = null,
    icon: View? = null,
    anchorSpot: Triple<Int, Int, Int>? = null,
    more: ((View) -> Unit)? = null,
    reload: (() -> List<Item>?)? = null,
    onLockedTitle: (() -> Unit)? = null,
    payload: (Int, Item) -> Any?,
) {
    val anchor = icon?.takeIf { it.isLaidOut }?.let(homeMenus::screenRect)
    val full = looks.str("folderWindow") == "fullscreen"
    // Bottom: a card along the screen's bottom, within the thumb's reach wherever the folder sits.
    val atBottom = looks.str("folderWindow") == "bottom"
    val horizontal = looks.str("folderScroll") == "horizontal"
    val base = style("")
    val folderIconPx = (resolveFolderIconDp(looks.str("folderIconSize"), looks.int("iconSize")) * dp).toInt()
    // Folder background color paints the window as well as the icon (#87); its text turns dark on a light colour unless
    // a custom folder label color is chosen.
    val tinted = looks.str("folderColor") != "system"
    val windowColor = looks.color("folderColor") or 0xFF000000.toInt()
    val folderAlpha = looks.int("folderAlpha")
    val autoInk =
        if (!tinted) panelText else if (folderAlpha < 35) android.graphics.Color.WHITE else softInk(windowColor)
    val ink = if (looks.str("folderLabelColor") == "system") autoInk else looks.color("folderLabelColor")
    val folderFont = looks.str("folderLabelFont").let { if (it == "home") base.font else it }
    // Label size "off" hides the names under a folder's icons (#94).
    val style =
        IconStyle(
            folderIconPx,
            looks.str("folderLabelSize") != "off",
            looks.labelSize("folderLabelSize"),
            ink,
            folderLabelShadow(looks.on("labelShadow"), looks.int("folderAlpha"), ink),
            base.iconShadow,
            font = folderFont,
            lines = base.lines,
            exactSize = base.exactSize,
            swipeHints = looks.on("iconSwipeHints"),
        )
    // Stay clear of horizontal bars/cutouts and the dock: above it in portrait, left of its column in landscape.
    val dockR = if (dockBox.visibility == View.VISIBLE && dockBox.isLaidOut) homeMenus.screenRect(dockBox) else null
    val bottom = if (dockR != null && dockR.width() > dockR.height()) dockR.top else root.height - insets.bottom
    val columnDock = dockR?.takeIf { it.width() <= it.height() }
    val dockOnLeft = columnDock != null && columnDock.left + columnDock.right < root.width
    val (left, right) =
        folderHorizontalBounds(
            root.width,
            insets.left,
            insets.right,
            dockLeft = columnDock?.takeIf { !dockOnLeft }?.left,
            dockRight = columnDock?.takeIf { dockOnLeft }?.right,
        )
    val pad = folderPadding(full)
    // Within the safe horizontal span, less the window's margins (16 dp each side) and padding.
    val (cols, cellW) =
        folderGrid(
            children.size,
            folderIconPx + (36 * dp).toInt(),
            folderIconPx + (8 * dp).toInt(),
            maxOf(0, right - left - ((32 + 2 * pad) * dp).toInt()),
            looks.str("folderCols").toIntOrNull(),
            landscape = landscape,
        )
    val rows = maxOf(1, ceil(children.size / cols.toDouble()).toInt())
    val cellH = folderIconPx + ((if (style.labels) 44 else 16) * dp).toInt()
    // Rows shown before the grid scrolls or pages: four in the pop-up (five in fullscreen paged) unless set.
    val shownRows = looks.str("folderRows").toIntOrNull()
    val margin = (16 * dp).toInt()
    // The window's padding, name, page dots (when paged) and (outside fullscreen) outer margins.
    val chrome =
        ((2 * pad +
                (if (horizontal) 18 else 0) +
                (if (looks.str("folderNames") == "off") 0 else 48) +
                (if (full) 0 else 32)) * dp)
            .toInt()
    val bottomBound = if (full || atBottom) root.height - insets.bottom else bottom
    val availGridH = if (root.height > 0) bottomBound - insets.top - chrome else 0
    val fitRows = if (availGridH > 0) availGridH / cellH else Int.MAX_VALUE
    val pageRows = folderPageRows(rows, shownRows, full, horizontal, fitRows)
    val visibleRows = minOf(rows, pageRows)
    val perPage = cols * pageRows
    val cell = if (horizontal) null else CellLayout(this, cols, rows, 0)
    val pager = if (horizontal) Workspace(this) else null
    val folderIndicator =
        if (horizontal)
            Indicator(
                this,
                folderPageCount(children.size, cols, pageRows),
                drawerPageIndicatorStyle(looks.str("indicator")),
                ink,
                m3.signal,
                shadow = false,
                collapseWhenSingle = true,
            )
        else null
    if (pager != null && folderIndicator != null) {
        pager.onScroll = { folderIndicator.position = it }
        folderIndicator.setOnTouchListener { v, e ->
            val at = IntArray(2).also(v::getLocationInWindow)
            val target = IntArray(2).also(pager::getLocationInWindow)
            val ev =
                android.view.MotionEvent.obtain(e).apply {
                    offsetLocation((at[0] - target[0]).toFloat(), (at[1] - target[1]).toFloat())
                }
            pager.dispatchTouchEvent(ev).also { ev.recycle() }
        }
    }
    var pagerCells = listOf<CellLayout>()
    fun activeCell(): CellLayout =
        if (pager != null) pagerCells.getOrNull(pager.current) ?: pagerCells.first() else cell!!
    /** The icon in each slot, by position; null for an item that no longer resolves. */
    var order = mutableListOf<View?>()
    // Pending moves of the gap, and the window's leaving under a drag held off it.
    var from = -1
    var gap = -1
    var target = -1
    var shuffle: Runnable? = null
    var leave: Runnable? = null
    var refill: Runnable? = null
    fun stopShuffle() {
        cancelLater(shuffle)
        shuffle = null
    }
    fun stay() {
        cancelLater(leave)
        leave = null
    }
    fun stopRefill() {
        cancelLater(refill)
        refill = null
    }
    /**
     * Puts [v] in slot [r]: on its page, moved to that page's grid if it was on another (L4-04). Returns its grid, or
     * null when it changed page: it went out of sight, so it doesn't slide.
     */
    fun place(v: View, r: Int): CellLayout? {
        val host = (if (pager != null) pagerCells.getOrNull(r / perPage) else cell) ?: return null
        val local = if (pager != null) r % perPage else r
        v.animate().cancel()
        val moved = v.parent !== host
        if (moved) {
            (v.parent as? ViewGroup)?.removeView(v)
            v.translationX = 0f
            v.translationY = 0f
        }
        v.layoutParams = CellLayout.CellParams(local % cols, local / cols, 1, 1)
        if (moved) host.addView(v)
        return host.takeUnless { moved }
    }
    /**
     * Moves the gap to [to], on any page: each icon between slides one slot over, 230 ms, each starting a little after
     * the last.
     */
    fun moveGap(to: Int) {
        if (gap < 0 || to == gap) return
        val dragged = order.removeAt(gap)
        order.add(to, dragged)
        var delay = 0f
        var step = 30f
        for (r in if (to > gap) gap until to else gap downTo to + 1) {
            val v = order[r] ?: continue
            val oldX = v.left
            val oldY = v.top
            val hostCell = place(v, r) ?: continue
            val local = if (pager != null) r % perPage else r
            v.translationX += oldX - hostCell.spanLeft(local % cols, 1)
            v.translationY += oldY - local / cols * hostCell.cellH
            v.animate()
                .translationX(0f)
                .translationY(0f)
                .setDuration(230)
                .setStartDelay(delay.toLong())
                .setInterpolator(DecelerateInterpolator())
                .start()
            delay += step
            step *= 0.9f
        }
        dragged?.let { place(it, to) }
        gap = to
    }
    lateinit var fill: (List<Item>) -> Unit
    fun attachReorder(hostCell: CellLayout, offset: Int, pageSize: Int) {
        if (reorder == null) return
        hostCell.setOnDragListener { v, e ->
            drag.trackDrag(v, e, keepOverlay = true)
            when (e.action) {
                DragEvent.ACTION_DRAG_STARTED -> {
                    stopRefill()
                    order
                        .indexOf(drag.dragSource)
                        .takeIf { it >= 0 && (pager == null || it / perPage == offset / perPage) }
                        ?.let {
                            from = it
                            gap = it
                            target = it
                            order[it]?.alpha = 0f
                        }
                }
                DragEvent.ACTION_DRAG_LOCATION ->
                    if (drag.dragMoved && gap >= 0) {
                        stay()
                        // Held at either side, the folder turns the page, and the icon can go to a slot there.
                        pager?.let { drag.edgeFlip(it, e.x, hostCell.width) }
                        // Vertically scrolling folder: auto-scroll when dragging near the top or bottom band.
                        (hostCell.parent as? ScrollView)?.let { sv ->
                            val yInScroll = e.y - sv.scrollY
                            val band = 40 * dp
                            when {
                                yInScroll < band -> sv.smoothScrollBy(0, -(12 * dp).toInt())
                                yInScroll > sv.height - band -> sv.smoothScrollBy(0, (12 * dp).toInt())
                            }
                        }
                        val (x, y) = hostCell.cellAt(e.x, e.y)
                        val maxSlot = minOf(offset + pageSize - 1, order.size - 1)
                        val t = (offset + y * cols + x).coerceIn(offset, maxOf(offset, maxSlot))
                        if (t != target) {
                            target = t
                            stopShuffle()
                            shuffle = later(250) { moveGap(target) }
                        }
                    }
                DragEvent.ACTION_DROP -> {
                    if (!drag.dragMoved || gap < 0) return@setOnDragListener false
                    drag.cancelEdgeFlip()
                    stopShuffle()
                    // Re-read the drop cell: a still finger held through a timer edge flip may drop without another
                    // LOCATION event on the new page.
                    val (x, y) = hostCell.cellAt(e.x, e.y)
                    val maxSlot = minOf(offset + pageSize - 1, order.size - 1)
                    target = (offset + y * cols + x).coerceIn(offset, maxOf(offset, maxSlot))
                    moveGap(target)
                    order[gap]?.alpha = 1f
                    val list = reorder(from, gap)
                    // Rebuilt (for the new positions' click handlers) once the slide has settled.
                    stopRefill()
                    refill =
                        later(260) {
                            refill = null
                            if (hostCell.isAttachedToWindow) fill(list)
                        }
                    root.tick()
                }
                // Only the view that took the drop hears ENDED.
                DragEvent.ACTION_DRAG_ENDED -> {
                    drag.cancelEdgeFlip()
                    stopShuffle()
                    stay()
                    // Released off the grid (on the name, say): the icons shuffled on the way go back to the saved
                    // order. Posted, as for DROP: refilling the pager while ENDED is still being dispatched to its
                    // pages
                    // throws ConcurrentModificationException (L4-01).
                    if (!e.result && gap >= 0 && gap != from) {
                        val list = reorder(from, from)
                        stopRefill()
                        refill = later {
                            refill = null
                            if (hostCell.isAttachedToWindow) fill(list)
                        }
                    }
                    gap = -1
                    drag.dragEnded()
                }
            }
            true
        }
    }
    val alive = lifetime.token()
    val folderPlaceholder = ShapePlaceholderDrawable(looks.str("shape"), (ink and 0xFFFFFF) or 0x1E000000)
    fun buildTile(i: Int, localIdx: Int, c: Item): IconView? {
        val plainApp = if (c.isApp && c.icon.isEmpty() && c.nightIcon.isEmpty()) repo.app(c) else null
        val cached = plainApp?.let { repo.cachedIcon(it) }
        val resolved =
            if (plainApp != null) (c.label.ifEmpty { repo.label(plainApp) } to (cached ?: folderPlaceholder))
            else resolve(c) ?: return null
        val (label, iconDrawable) = resolved
        val key =
            repo.badgeKey(c.pkg, c.user).let { base ->
                if (c.isShortcut && base.isNotEmpty()) "$base/${c.shortcutId}" else base
            }
        val view =
            IconView(this, label, iconDrawable, style, badgeStyle(), key)
                .also { order[i] = it }
                .apply {
                    layoutParams = CellLayout.CellParams(localIdx % cols, localIdx / cols, 1, 1)
                    if (looks.badgeMode().shows) badges.show(image, key)
                    // The flashlight keeps the folder open, so the same tap turns it off again (#103).
                    setOnClickListener { v ->
                        if (c.isAction && c.action == "torch") open(c, v)
                        else {
                            closeOverlay()
                            open(c, v)
                        }
                    }
                    onHold { v -> payload(i, c)?.let { drag.startDrag(v, it) } }
                    val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
                    val moveDirs =
                        if (locked || reorder == null) emptyMap()
                        else
                            LinkedHashMap<Int, () -> Boolean>().apply {
                                fun step(delta: Int): Boolean {
                                    val target = i + delta
                                    if (target !in 0 until order.size) return false
                                    val next = reorder(i, target)
                                    later { if (isAttachedToWindow) fill(next) }
                                    announceForAccessibility(getString(R.string.moved_to_slot, target + 1))
                                    return true
                                }
                                val leftDelta = if (rtl) 1 else -1
                                val rightDelta = if (rtl) -1 else 1
                                if (i + leftDelta in 0 until order.size) put(R.id.action_move_left) { step(leftDelta) }
                                if (i + rightDelta in 0 until order.size)
                                    put(R.id.action_move_right) { step(rightDelta) }
                                if (i - cols in 0 until order.size) put(R.id.action_move_up) { step(-cols) }
                                if (i + cols in 0 until order.size) put(R.id.action_move_down) { step(cols) }
                            }
                    dev.vulcanlauncher.icons.accessibleActions(
                        this,
                        { payload(i, c)?.let { homeMenus.showPopup(this, it) } },
                        moveDirs = moveDirs,
                    )
                    // Icon swipe actions (#285): container intercepts vertical swipes on folder children (beats
                    // ScrollView
                    // and cancels long-press/pressed state cleanly).
                    val hasUp = c.swipe.isNotEmpty() && c.swipe != "none"
                    val hasDown = c.swipeDown.isNotEmpty() && c.swipeDown != "none"
                    if (hasUp)
                        onSwipe = {
                            closeOverlay()
                            homeMenus.perform(c.swipe)
                        }
                    if (hasDown)
                        onSwipeDown = {
                            closeOverlay()
                            homeMenus.perform(c.swipeDown)
                        }
                }
        if (plainApp != null && cached == null) {
            val ref = java.lang.ref.WeakReference(view)
            val needed = { alive() && ref.get() != null }
            repo
                .iconLater(plainApp, stillNeeded = needed) { d ->
                    ref.get()?.takeIf { alive() }?.image?.revealIcon(d, animate = true)
                }
                ?.let { view.image.icon = it }
        }
        return view
    }
    fill = { list: List<Item> ->
        stopRefill()
        order = MutableList(list.size) { null }
        if (pager != null) {
            val saved = pager.current
            pager.removeAllViews()
            val chunks = list.chunks(perPage).ifEmpty { listOf(emptyList()) }
            val built = ArrayList<CellLayout>(chunks.size)
            chunks.forEachIndexed { pageIdx, chunk ->
                val offset = pageIdx * perPage
                val pageCell =
                    CellLayout(this, cols, visibleRows, 0).apply {
                        chunk.forEachIndexed { localIdx, c ->
                            buildTile(offset + localIdx, localIdx, c)?.let(::addView)
                        }
                    }
                attachReorder(pageCell, offset, chunk.size)
                pager.addView(pageCell)
                built += pageCell
            }
            pagerCells = built
            val nextPage = saved.coerceIn(0, maxOf(0, chunks.size - 1))
            pager.snapTo(nextPage, animate = false)
            folderIndicator?.count = chunks.size
            folderIndicator?.position = nextPage.toFloat()
        } else {
            val gridCell = cell!!
            gridCell.removeAllViews()
            list.forEachIndexed { i, c -> buildTile(i, i, c)?.let(gridCell::addView) }
        }
    }
    fill(children)
    if (cell != null) attachReorder(cell, 0, children.size)
    val titlePos =
        when (looks.str("folderNames")) {
            "off" -> "off"
            "top" -> "top"
            else -> "bottom"
        }
    val showTitle = titlePos != "off"
    val name: TextView =
        (if (onRename != null) EditText(this) else TextView(this)).apply {
            text = title
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(ink)
            if (folderFont != "system")
                typeface = android.graphics.Typeface.create(folderFont, android.graphics.Typeface.NORMAL)
            background = null
            setSingleLine()
            // A folder name: the keyboard starts capitalised, and unnamed folders show a subtle prompt (#186).
            if (this is EditText) {
                hint = getString(R.string.folder)
                setHintTextColor(ink and 0xFFFFFF or 0x73000000.toInt())
                inputType =
                    android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
            ellipsize = android.text.TextUtils.TruncateAt.END
            // Inset by the ⋮ button's width on both sides, so the name stays centred.
            val side = if (more != null) (48 * dp).toInt() else 0
            setPadding(side, (4 * dp).toInt(), side, (4 * dp).toInt())
            // Folder title None hides it here (#87), and its ⋮ with it (#93). Long-press Edit still renames.
            if (!showTitle) visibility = View.GONE
            if (onLockedTitle != null) setOnClickListener { onLockedTitle() }
        }
    // As Nova: the folder's own menu (⋮) sits at the end of its name, vertically aligned with the title.
    val footer =
        FrameLayout(this).apply {
            if (showTitle) minimumHeight = (48 * dp).toInt()
            addView(name, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
            if (more != null && showTitle)
                addView(
                    iconButton("more", getString(R.string.more_options), if (tinted) ink else m3.onSurfaceVariant) {
                        more(it)
                    },
                    FrameLayout.LayoutParams(
                        (48 * dp).toInt(),
                        (48 * dp).toInt(),
                        Gravity.END or Gravity.CENTER_VERTICAL,
                    ),
                )
        }
    lateinit var grid: View
    val card =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val alpha = looks.int("folderAlpha")
            // Opaque, a coloured window casts the raised face's shadow as the plain one does, its edge with no
            // hairline: a
            // see-through stroke leaves the background's outline transparent, and so no shadow. See-through, it stays
            // flat, since a shadow would show through.
            val casts = tinted && !full && alpha >= 100
            if (tinted)
                background =
                    when {
                        full -> panelBg(alpha, 0f, windowColor)
                        casts -> rounded(windowColor, looks.int("folderRadius") * dp)
                        else ->
                            rounded(windowColor.withAlpha(alpha), looks.int("folderRadius") * dp, frostEdge(), dp / 2)
                    }
            else if (full) background = panelBg(alpha, 0f, m3.surfaceHigh)
            else frost(this, looks.int("folderRadius") * dp, alpha)
            if (casts) elevation = 8 * dp
            isClickable = true
            // Full screen: name and icons centred, within reach of the thumb as in the pop-up; a long folder scrolls.
            if (full) gravity = Gravity.CENTER_VERTICAL
            val p = (pad * dp).toInt()
            setPadding(
                p + if (full) insets.left else 0,
                p + if (full) insets.top else 0,
                p + if (full) insets.right else 0,
                p + if (full) insets.bottom else 0,
            )
            if (titlePos == "top") addView(footer)
            // Container-level interception for folder-child vertical swipes (#285): runs ahead of ScrollView's own
            // intercept, uses PointerTrack, and lets Android dispatch ACTION_CANCEL to the child IconView so
            // CheckForLongPress and the 1.1x pressed scale reset cleanly.
            val swipeSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
            fun hitSwipeIcon(host: CellLayout, x: Float, y: Float): IconView? {
                for (i in host.childCount - 1 downTo 0) {
                    val v = host.getChildAt(i) as? IconView ?: continue
                    if (
                        v.visibility == View.VISIBLE &&
                            (v.onSwipe != null || v.onSwipeDown != null) &&
                            x >= v.left &&
                            x < v.right &&
                            y >= v.top &&
                            y < v.bottom
                    )
                        return v
                }
                return null
            }
            if (pager != null) {
                grid = pager
                val swipeWrap =
                    object : FrameLayout(context) {
                            private val ptr = PointerTrack()
                            private var downX = 0f
                            private var downY = 0f
                            private var swipeTarget: IconView? = null
                            private var claimed: String? = null

                            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                                ptr.onEvent(ev)
                                when (ev.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        downX = ptr.x
                                        downY = ptr.y
                                        claimed = null
                                        swipeTarget =
                                            if (drag.dragging) null else hitSwipeIcon(activeCell(), downX, downY)
                                    }
                                    MotionEvent.ACTION_MOVE -> {
                                        val t = swipeTarget
                                        if (!drag.dragging && t != null && claimed == null && ev.pointerCount == 1) {
                                            val dir =
                                                folderChildSwipeDir(
                                                    ptr.x - downX,
                                                    ptr.y - downY,
                                                    swipeSlop,
                                                    t.onSwipe != null,
                                                    t.onSwipeDown != null,
                                                )
                                            if (dir != null) {
                                                claimed = dir
                                                return true
                                            }
                                        }
                                    }
                                    MotionEvent.ACTION_UP,
                                    MotionEvent.ACTION_CANCEL -> {
                                        swipeTarget = null
                                        claimed = null
                                    }
                                }
                                return super.onInterceptTouchEvent(ev)
                            }

                            override fun onTouchEvent(ev: MotionEvent): Boolean {
                                val dir = claimed ?: return super.onTouchEvent(ev)
                                ptr.onEvent(ev)
                                when (ev.actionMasked) {
                                    MotionEvent.ACTION_UP -> {
                                        val dy = ptr.y - downY
                                        val t = swipeTarget
                                        claimed = null
                                        swipeTarget = null
                                        if ((dir == "up" && dy < -swipeSlop) || (dir == "down" && dy > swipeSlop)) {
                                            if (dir == "up") t?.onSwipe?.invoke() else t?.onSwipeDown?.invoke()
                                        }
                                    }
                                    MotionEvent.ACTION_CANCEL -> {
                                        claimed = null
                                        swipeTarget = null
                                    }
                                }
                                return true
                            }
                        }
                        .apply {
                            addView(pager, FrameLayout.LayoutParams(-1, -1))
                        }
                addView(
                    swipeWrap,
                    LinearLayout.LayoutParams(cols * cellW, visibleRows * cellH).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    },
                )
                folderIndicator?.let { ind ->
                    addView(
                        ind,
                        LinearLayout.LayoutParams(cols * cellW, (14 * dp).toInt()).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                            topMargin = (4 * dp).toInt()
                        },
                    )
                }
            } else {
                val scrollH =
                    if (full && shownRows == null && availGridH <= 0) -2
                    else folderScrollHeight(rows, shownRows, cellH, availGridH, full)
                addView(
                    object : ScrollView(context) {
                            private val ptr = PointerTrack()
                            private var downX = 0f
                            private var downY = 0f
                            private var swipeTarget: IconView? = null
                            private var claimed: String? = null

                            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                                ptr.onEvent(ev)
                                when (ev.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        downX = ptr.x
                                        downY = ptr.y
                                        claimed = null
                                        swipeTarget =
                                            if (drag.dragging) null else hitSwipeIcon(cell!!, downX, downY + scrollY)
                                    }
                                    MotionEvent.ACTION_MOVE -> {
                                        val t = swipeTarget
                                        if (!drag.dragging && t != null && claimed == null && ev.pointerCount == 1) {
                                            val dir =
                                                folderChildSwipeDir(
                                                    ptr.x - downX,
                                                    ptr.y - downY,
                                                    swipeSlop,
                                                    t.onSwipe != null,
                                                    t.onSwipeDown != null,
                                                )
                                            if (dir != null) {
                                                claimed = dir
                                                return true
                                            }
                                        }
                                    }
                                    MotionEvent.ACTION_UP,
                                    MotionEvent.ACTION_CANCEL -> {
                                        swipeTarget = null
                                        claimed = null
                                    }
                                }
                                return super.onInterceptTouchEvent(ev)
                            }

                            override fun onTouchEvent(ev: MotionEvent): Boolean {
                                val dir = claimed ?: return super.onTouchEvent(ev)
                                ptr.onEvent(ev)
                                when (ev.actionMasked) {
                                    MotionEvent.ACTION_UP -> {
                                        val dy = ptr.y - downY
                                        val t = swipeTarget
                                        claimed = null
                                        swipeTarget = null
                                        if ((dir == "up" && dy < -swipeSlop) || (dir == "down" && dy > swipeSlop)) {
                                            if (dir == "up") t?.onSwipe?.invoke() else t?.onSwipeDown?.invoke()
                                        }
                                    }
                                    MotionEvent.ACTION_CANCEL -> {
                                        claimed = null
                                        swipeTarget = null
                                    }
                                }
                                return true
                            }
                        }
                        .apply {
                            addView(cell!!, FrameLayout.LayoutParams(cols * cellW, rows * cellH))
                            grid = this
                        },
                    LinearLayout.LayoutParams(-2, scrollH).apply { gravity = Gravity.CENTER_HORIZONTAL },
                )
            }
            if (titlePos != "top") addView(footer)
        }
    val minPopupW = if (showTitle) (220 * dp).toInt() else cellW
    val maxPopupW = maxOf(cellW, right - left - 2 * margin)
    val w = (maxOf(cols * cellW, minPopupW) + 2 * (pad * dp).toInt()).coerceAtMost(maxPopupW)
    val spot =
        if (full || atBottom || anchor == null) null
        else {
            card.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            Point(
                spanAround(anchor.centerX(), w, left + margin, right - margin),
                spanAround(anchor.centerY(), card.measuredHeight, insets.top + margin, bottom - margin),
            )
        }
    // No scrim, as in Launcher3: home stays as it is behind the folder; a tap outside still closes it.
    val dim =
        FrameLayout(this).apply {
            setOnClickListener { closeOverlay() }
            // Off the folder (off the grid when full screen) for a moment, a reorderable icon leaves it for the home
            // screen.
            setOnDragListener { v, e ->
                drag.trackDrag(v, e, keepOverlay = reorder != null)
                if (reorder != null && drag.dragMoved && e.action == DragEvent.ACTION_DRAG_LOCATION) {
                    val at = homeMenus.screenRect(v)
                    stopShuffle()
                    if (
                        homeMenus
                            .screenRect(if (full) grid else card)
                            .contains(at.left + e.x.toInt(), at.top + e.y.toInt())
                    ) {
                        stay()
                        // On the window's edge beside its pages: as at the pages' own edge, the page turns.
                        pager?.let { p ->
                            val r = homeMenus.screenRect(p)
                            drag.edgeFlip(p, at.left + e.x - r.left, r.width())
                        }
                    } else {
                        drag.cancelEdgeFlip()
                        if (leave == null)
                            leave =
                                later(400) {
                                    leave = null
                                    drag.cancelEdgeFlip()
                                    closeOverlay()
                                    drawerOrNull?.hide(animate = false)
                                    drag.liftDrag()
                                }
                    }
                } else if (e.action == DragEvent.ACTION_DROP || e.action == DragEvent.ACTION_DRAG_ENDED) {
                    stay()
                    drag.cancelEdgeFlip()
                }
                e.action != DragEvent.ACTION_DROP
            }
            addView(
                card,
                when {
                    full -> FrameLayout.LayoutParams(-1, -1)
                    // Clear of horizontal bars/cutouts and the dock where it's a column on the right (landscape).
                    atBottom ->
                        FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                            leftMargin = left + margin
                            rightMargin = root.width - right + margin
                            bottomMargin = insets.bottom + margin
                        }
                    // LEFT, not START: x is measured from the left edge in right-to-left languages too.
                    spot != null ->
                        FrameLayout.LayoutParams(w, -2, Gravity.TOP or Gravity.LEFT).apply {
                            leftMargin = spot.x
                            topMargin = spot.y
                        }
                    else ->
                        FrameLayout.LayoutParams(w, -2, Gravity.CENTER).apply {
                            leftMargin = left + margin
                            rightMargin = root.width - right + margin
                        }
                },
            )
        }
    if (spot != null || atBottom) {
        // Renaming opens the keyboard, which raises the bottom inset: lift the card above it, and back down after.
        val lift =
            android.view.ViewTreeObserver.OnGlobalLayoutListener {
                val top = spot?.y ?: card.top
                val floor =
                    if (spot != null) minOf(bottom, root.height - insets.bottom) else root.height - insets.bottom
                card.translationY =
                    minOf(0, floor - margin - top - card.height).coerceAtLeast(insets.top - top).toFloat()
            }
        dim.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnGlobalLayoutListener(lift)

                override fun onViewDetachedFromWindow(v: View) = v.viewTreeObserver.removeOnGlobalLayoutListener(lift)
            },
        )
    }
    val corner = looks.int("folderRadius") * dp
    val iconCorner =
        anchor?.let { minOf(it.width(), it.height()) * if (looks.str("folderBg") == "square") 0.2f else 0.5f } ?: 0f
    // The spots the first icons hold in the folder icon's preview, so each flies out of (and back into) its own.
    // Reuse [order] populated by [fill] above instead of calling resolve() synchronously for each preview slot.
    // The same slots the icon draws ([folderDrawSlots]): clipped, the preview sits across the rim (#186).
    val slots =
        folderDrawSlots(
            looks.str("folderPreview"),
            order.take(MAX_FOLDER_PREVIEW).count { it != null },
            looks.on("folderFirstBig"),
            looks.str("folderClip"),
            looks.str("folderBg").let { if (it == "icon" || it == "border") "$it:" + looks.str("shape") else it },
        )
    // As Launcher3: the whole folder icon hides while open, its label too (it showed under the window).
    val tile = icon?.parent as? IconView ?: icon
    var hideToken = 0L
    fun hideTile() {
        if (anchorSpot != null) hideToken = folderFx.hideOpenFolder(anchorSpot) else tile?.alpha = 0f
    }
    fun showTile() {
        if (anchorSpot != null) folderFx.showOpenFolder(hideToken) else tile?.alpha = 1f
    }
    // Kept, so a close during the open stops it first: two animators on the same views fought, and the open's end
    // dropped the shrinking card's outline.
    var opening: ValueAnimator? = null
    var cancelOpenReveal: (() -> Unit)? = null
    var exiting = false
    // Dragging an icon out, Back, or a tap outside: the window shrinks back into its folder.
    val exit: ((() -> Unit) -> Unit)? =
        if (full || anchor == null) null
        else
            { done ->
                cancelOpenReveal?.invoke()
                cancelOpenReveal = null
                exiting = true
                val at =
                    opening
                        ?.takeIf { it.isRunning }
                        ?.let {
                            it.cancel()
                            it.animatedValue as Float
                        } ?: 1f
                val closeSlots = if (pager == null || pager.current == 0) slots else emptyList()
                reveal(card, activeCell(), footer, anchor, closeSlots, iconCorner, corner, open = false, at = at) {
                    showTile()
                    done()
                }
            }
    // A folder that's gone (or became a single app) closes; the grid keeps its size, so the last slots stay empty.
    // ponytail: not while an icon is being dragged in here (the rebuild would lose the gap); the drop refills it.
    val refresh = reload?.let { { gap >= 0 || it()?.also(fill) != null } }
    // A pending shuffle or leave dies with the window: Back during a drag out once left [leave] to hide the drawer 400
    // ms later.
    showOverlay(
        Overlay(OverlayKind.FOLDER, dim, exit, refresh, coversTop = full) {
            stay()
            stopShuffle()
            stopRefill()
            if (!exiting) {
                cancelOpenReveal?.invoke()
                cancelOpenReveal = null
                opening?.cancel()
                showTile()
            }
            if (name is EditText)
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    .hideSoftInputFromWindow(name.windowToken, 0)
            onRename?.invoke(name.text.toString().trim())
        },
    )
    if (!full && anchor != null) {
        hideTile()
        cancelOpenReveal =
            reveal(
                card,
                activeCell(),
                footer,
                anchor,
                slots,
                iconCorner,
                corner,
                open = true,
                started = { opening = it },
            )
    } else if (!full) {
        card.scaleX = 0.9f
        card.scaleY = 0.9f
        card.alpha = 0f
        card
            .animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(150)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }
}
