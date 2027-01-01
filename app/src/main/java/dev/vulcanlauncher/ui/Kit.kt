package dev.vulcanlauncher.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.vulcanlauncher.S
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.icons.Symbol
import dev.vulcanlauncher.model.DrawerStyle
import dev.vulcanlauncher.model.drawerStyle
import kotlin.math.roundToInt

fun VulcanActivity.rounded(color: Int, radius: Float, stroke: Int = 0, strokeWidth: Float = dp) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (stroke != 0) setStroke(strokeWidth.roundToInt(), stroke)
    }

/**
 * M3 state layer: a ripple in the content colour + keyboard/D-pad focus highlight, over [bg] and clipped to [radius].
 */
fun VulcanActivity.pressable(bg: Drawable?, radius: Float = 0f, content: Int = m3.onSurface): Drawable {
    val strokeColor = if (content == m3.onSurface) m3.primary else content
    val focusedTint = rounded(content and 0xFFFFFF or 0x1A000000, radius, stroke = strokeColor, strokeWidth = 1.5f * dp)
    val focusOverlay =
        android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_enabled), focusedTint)
        }
    val contentLayer: Drawable =
        if (bg != null)
            android.graphics.drawable.LayerDrawable(arrayOf(bg, focusOverlay)).apply {
                paddingMode = android.graphics.drawable.LayerDrawable.PADDING_MODE_STACK
            }
        else focusOverlay
    return RippleDrawable(
        ColorStateList.valueOf(content and 0xFFFFFF or 0x1F000000),
        contentLayer,
        rounded(Color.WHITE, radius),
    )
}

fun VulcanActivity.text(s: CharSequence, sp: Float, color: Int = m3.onSurface, medium: Boolean = false) =
    TextView(this).apply {
        text = s
        textSize = sp
        setTextColor(color)
        textDirection = View.TEXT_DIRECTION_LOCALE
        if (medium) typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }

fun VulcanActivity.symbol(name: String, color: Int = m3.onSurfaceVariant, size: Float = 24f) =
    Symbol(name, color, (size * dp).roundToInt())

/** 48 dp round icon button; [label] is what TalkBack says. */
fun VulcanActivity.iconButton(name: String, label: String, color: Int = m3.onSurfaceVariant, onClick: (View) -> Unit) =
    ImageView(this).apply {
        setImageDrawable(symbol(name, color))
        contentDescription = label
        scaleType = ImageView.ScaleType.CENTER
        isFocusable = true
        background = pressable(null, 24 * dp)
        layoutParams = LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt())
        setOnClickListener(onClick)
    }

/** Filled tonal button. */
fun VulcanActivity.tonalButton(label: String, m3: Palette = this.m3, onClick: () -> Unit) =
    text(label, 14f, m3.onSecondaryContainer, medium = true).apply {
        gravity = Gravity.CENTER
        minHeight = (48 * dp).toInt()
        isFocusable = true
        setPadding((24 * dp).toInt(), 0, (24 * dp).toInt(), 0)
        background = pressable(rounded(m3.secondaryContainer, 24 * dp), 24 * dp, m3.onSecondaryContainer)
        setOnClickListener { onClick() }
    }

/**
 * M3 list item: leading icon, headline, optional supporting text and trailing view. [dense] is the 48 dp menu item.
 * [tonalIcon] puts the icon in a primary-container circle, as on a settings home page.
 */
fun VulcanActivity.listItem(
    icon: Drawable?,
    title: CharSequence,
    summary: CharSequence? = null,
    trailing: View? = null,
    dense: Boolean = false,
    tonalIcon: Boolean = false,
    appIcon: Boolean = false,
    summaryLines: Int = 10,
    onClick: ((View) -> Unit)?,
) =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = ((if (dense) 48 else if (summary == null) 56 else 72) * dp).toInt()
        val h = ((if (dense) 12 else 16) * dp).toInt()
        setPaddingRelative(h, (8 * dp).toInt(), if (dense) h else (24 * dp).toInt(), (8 * dp).toInt())
        if (onClick != null) {
            isFocusable = true
            background = pressable(null)
            setOnClickListener(onClick)
        }
        if (icon != null)
            addView(
                ImageView(context).apply {
                    setImageDrawable(icon)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    if (tonalIcon) {
                        scaleType = ImageView.ScaleType.CENTER
                        background =
                            if (m3.housing) well(20 * dp)
                            else
                                GradientDrawable().apply {
                                    shape = GradientDrawable.OVAL
                                    setColor(m3.primaryContainer)
                                }
                    }
                },
                LinearLayout.LayoutParams(
                        ((if (tonalIcon || appIcon) 40 else 24) * dp).toInt(),
                        ((if (tonalIcon || appIcon) 40 else 24) * dp).toInt(),
                    )
                    .apply {
                        marginEnd = ((if (dense) 12 else 16) * dp).toInt()
                    },
            )
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                // Short titles, explanations go in the summary; two lines so longer ones (and translations) aren't cut.
                addView(
                    text(title, if (dense) 14f else 16f).apply {
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    },
                )
                if (!summary.isNullOrEmpty())
                    addView(
                        text(summary, 14f, m3.onSurfaceVariant).apply {
                            maxLines = summaryLines
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        },
                    )
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        trailing?.let {
            addView(
                it,
                ((it.layoutParams as? LinearLayout.LayoutParams) ?: LinearLayout.LayoutParams(-2, -2)).apply {
                    marginStart = (16 * dp).toInt()
                },
            )
        }
    }

/**
 * A search field shaped as the drawer's: a 56 dp pill (a recessed well only in the housing drawer) with a leading
 * search glyph.
 */
fun VulcanActivity.searchField(hintText: String) =
    android.widget.EditText(this).apply {
        hint = hintText
        setSingleLine()
        textSize = 16f
        setTextColor(m3.onSurface)
        setHintTextColor(m3.onSurfaceVariant)
        minHeight = (56 * dp).toInt()
        setPaddingRelative((16 * dp).toInt(), 0, (16 * dp).toInt(), 0)
        compoundDrawablePadding = (12 * dp).toInt()
        setCompoundDrawablesRelative(
            symbol("search", m3.onSurfaceVariant).apply { setBounds(0, 0, intrinsicWidth, intrinsicHeight) },
            null,
            null,
            null,
        )
        // The drawer style, not the Appliance theme, decides the well: the grid drawer's pill is flat in every theme.
        val housing = looks.drawerStyle() == DrawerStyle.HOUSING
        background = if (housing) well(28 * dp) else rounded(m3.surfaceHighest, 28 * dp)
    }

/** M3 outlined text field: 56 dp tall, a 4 dp corner, the outline turning primary while focused. */
fun VulcanActivity.field(value: String, hintText: String) =
    android.widget.EditText(this).apply {
        setText(value)
        hint = hintText
        setSingleLine()
        // Names and labels, so the keyboard starts capitalised; callers that want another kind (a URL) set their own
        // after.
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        textSize = 16f
        setTextColor(m3.onSurface)
        setHintTextColor(m3.onSurfaceVariant)
        minHeight = (56 * dp).toInt()
        setPadding((16 * dp).toInt(), 0, (16 * dp).toInt(), 0)
        fun outline(f: Boolean) {
            background = rounded(0, 4 * dp, if (f) m3.primary else m3.outline, if (f) 2 * dp else dp)
        }
        outline(false)
        setOnFocusChangeListener { _, f -> outline(f) }
    }

/**
 * An M3 dialog list: a row per entry with its leading icon ([appIcon]: 40 dp app icons) and optional supporting text
 * ([summaries]). Picking one closes it. [search] adds a field under the title that narrows the rows by title or summary
 * (or hidden [keys], e.g. full class names), ignoring case; [onPick] still gets the index into [rows].
 */
fun VulcanActivity.pickList(
    title: CharSequence,
    rows: List<Pair<Drawable?, CharSequence>>,
    appIcon: Boolean = false,
    summaries: List<CharSequence>? = null,
    search: Boolean = false,
    keys: List<String>? = null,
    headerIcon: Drawable? = null,
    count: ((shown: Int) -> String)? = null,
    onPick: (Int) -> Unit,
) {
    var shown = rows.indices.toList()
    val adapter =
        object : android.widget.BaseAdapter() {
            override fun getCount() = shown.size

            override fun getItem(p: Int) = rows[shown[p]]

            override fun getItemId(p: Int) = shown[p].toLong()

            override fun getView(p: Int, convert: View?, parent: android.view.ViewGroup) =
                shown[p].let { i ->
                    listItem(
                            rows[i].first,
                            rows[i].second,
                            summaries?.get(i),
                            appIcon = appIcon,
                            dense = !appIcon,
                            onClick = null,
                        )
                        .apply { setPadding((24 * dp).toInt(), paddingTop, (24 * dp).toInt(), paddingBottom) }
                }
        }
    val b = sheet().setAdapter(adapter) { _, p -> onPick(shown[p]) }.setNegativeButton(S.s.cancel, null)
    if (!search) {
        b.setTitle(title).show()
        return
    }
    val header =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (24 * dp).toInt(), (24 * dp).toInt(), (8 * dp).toInt())
            val counter = count?.let { text(it(rows.size), 14f, m3.onSurfaceVariant) }
            // The title, with what it's a list of (an app's icon) leading and how many rows (and matches) under it.
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    headerIcon?.let {
                        addView(
                            ImageView(context).apply { setImageDrawable(it) },
                            LinearLayout.LayoutParams((40 * dp).toInt(), (40 * dp).toInt()).apply {
                                marginEnd = (16 * dp).toInt()
                            },
                        )
                    }
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(text(title, 24f))
                            counter?.let { addView(it) }
                        },
                    )
                },
            )
            // As the drawer's: an M3 search bar, a pill with the search glyph leading.
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = rounded(m3.surfaceHighest, 28 * dp)
                    setPadding((16 * dp).toInt(), 0, (16 * dp).toInt(), 0)
                    addView(
                        ImageView(context).apply { setImageDrawable(symbol("search")) },
                        LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt()),
                    )
                    addView(
                        android.widget.EditText(context).apply {
                            hint = getString(S.s.search_list)
                            setSingleLine()
                            textSize = 16f
                            setTextColor(m3.onSurface)
                            setHintTextColor(m3.onSurfaceVariant)
                            background = null
                            setPaddingRelative((12 * dp).toInt(), 0, 0, 0)
                            onTextChanged { raw ->
                                val q = raw.trim()
                                shown =
                                    rows.indices.filter {
                                        rows[it].second.contains(q, true) ||
                                            summaries?.get(it)?.contains(q, true) == true ||
                                            keys?.get(it)?.contains(q, true) == true
                                    }
                                adapter.notifyDataSetChanged()
                                counter?.text = count?.invoke(shown.size)
                            }
                        },
                        LinearLayout.LayoutParams(0, -1, 1f),
                    )
                },
                LinearLayout.LayoutParams(-1, (56 * dp).toInt()).apply { topMargin = (16 * dp).toInt() },
            )
        }
    // A list dialog blocks the keyboard (it has no custom view that takes text); the field in the title needs it.
    b.setCustomTitle(header)
        .show()
        .window
        ?.clearFlags(
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
        )
}

fun VulcanActivity.divider(color: Int = m3.outlineVariant) =
    View(this).apply {
        setBackgroundColor(color)
        layoutParams =
            LinearLayout.LayoutParams(-1, maxOf(1, dp.toInt())).apply {
                setMargins(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
            }
    }

/** A printed legend, Appliance style: small tracked capitals in the secondary ink. */
fun VulcanActivity.legend(s: String, sp: Float = 11f, color: Int = m3.onSurfaceVariant) =
    text(s.uppercase(java.util.Locale.getDefault()), sp, color, medium = true).apply {
        letterSpacing = 0.1f
    }

/**
 * A machined housing face in [color]: a 1 dp rim that catches light along the top and falls into shade along the
 * bottom, the way a moulded edge does.
 */
fun VulcanActivity.housingFace(color: Int, radius: Float, dark: Boolean = m3.dark): Drawable =
    android.graphics.drawable
        .LayerDrawable(
            arrayOf(
                GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(
                            blend(color, Color.WHITE, if (dark) 0.14f else 0.6f),
                            color,
                            blend(color, Color.BLACK, if (dark) 0.35f else 0.12f),
                        ),
                    )
                    .apply { cornerRadius = radius },
                rounded(color, maxOf(0f, radius - dp)),
            ),
        )
        .apply {
            val i = dp.roundToInt()
            setLayerInset(1, i, i, i, i)
        }

/** A settings panel's face (the panels and the nameplate): its corner radius and its resting elevation, in dp. */
const val PANEL_RADIUS = 24f
const val PANEL_REST = 2f

/** Raised housing (dock, menus, folder windows): a machined face and a soft shadow under it. */
fun VulcanActivity.housing(v: View, radius: Float, color: Int = m3.raised) {
    v.background = housingFace(color, radius)
    v.elevation = 8 * dp
    v.outlineProvider =
        object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, o: android.graphics.Outline) =
                o.setRoundRect(0, 0, view.width, view.height, minOf(radius, view.height / 2f))
        }
}

/**
 * A recessed well: darker than the housing, in shade under its top edge and catching light on its lower lip, as if
 * pressed into the face around it.
 */
fun VulcanActivity.well(radius: Float, color: Int = m3.well, dark: Boolean = m3.dark): Drawable =
    android.graphics.drawable
        .LayerDrawable(
            arrayOf(
                GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(
                            blend(color, Color.BLACK, if (dark) 0.45f else 0.18f),
                            color,
                            blend(color, Color.WHITE, if (dark) 0.08f else 0.5f),
                        ),
                    )
                    .apply { cornerRadius = radius },
                rounded(color, maxOf(0f, radius - dp)),
                GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(if (dark) 0x59000000 else 0x24000000, 0, 0),
                    )
                    .apply { cornerRadius = radius },
            ),
        )
        .apply {
            val i = dp.roundToInt()
            setLayerInset(1, i, i, i, i)
            setLayerInset(2, i, i, i, i)
        }

/**
 * Gestures & inputs › Haptic feedback, read as it's used: off quiets Vulcan's ticks and its holds' buzz. Android's
 * Touch feedback setting still wins. A view's own switch is skipped: [onHold] turns it off to buzz on its own terms.
 */
private fun View.buzz(constant: Int) =
    context.getSharedPreferences("looks", android.content.Context.MODE_PRIVATE).getString("haptics", null) != "off" &&
        performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)

/** A light haptic tick (page settled, drawer committed, item dropped). */
fun View.tick() = buzz(HapticFeedbackConstants.CLOCK_TICK)

/** A firmer confirmation (folder made, drop accepted). */
fun View.confirm() =
    buzz(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)

/** A long press's buzz, for a hold that Android doesn't buzz for itself. */
fun View.holdBuzz() = buzz(HapticFeedbackConstants.LONG_PRESS)

/** Runs [after] whenever the field's text changes, avoiding repeated anonymous [android.text.TextWatcher] classes. */
fun android.widget.EditText.onTextChanged(after: (String) -> Unit) {
    addTextChangedListener(
        object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, afterLen: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: android.text.Editable?) = after(s?.toString().orEmpty())
        },
    )
}

/** Runs [l] on a long press, with a buzz that follows Haptic feedback (Android's own ignores it). */
fun View.onHold(l: (View) -> Unit) {
    isHapticFeedbackEnabled = false
    setOnLongClickListener { v ->
        v.holdBuzz()
        l(v)
        true
    }
}

/**
 * Has TalkBack read this row, the tap target around [toggle], as a switch that is on or off (the Toggle is only drawn).
 */
fun View.readAsSwitch(toggle: Toggle) {
    accessibilityDelegate =
        object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: android.view.accessibility.AccessibilityNodeInfo,
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Switch::class.java.name
                info.isCheckable = true
                info.isChecked = toggle.checked
            }

            // The click event carries the new state, so TalkBack says "on" or "off" after a tap.
            override fun onInitializeAccessibilityEvent(
                host: View,
                event: android.view.accessibility.AccessibilityEvent,
            ) {
                super.onInitializeAccessibilityEvent(host, event)
                event.className = android.widget.Switch::class.java.name
                event.isChecked = toggle.checked
            }
        }
}

/** M3 switch: 52×32 dp track, thumb that grows when on. The row around it handles taps. */
@SuppressLint("ViewConstructor")
class Toggle(private val a: VulcanActivity, on: Boolean) : View(a) {
    private var pos = if (on) 1f else 0f
    private var anim: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = RectF()
    var checked = on
        set(v) {
            field = v
            anim?.cancel()
            anim =
                ValueAnimator.ofFloat(pos, if (v) 1f else 0f).apply {
                    duration = 180
                    addUpdateListener {
                        pos = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
        }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((52 * a.dp).toInt(), (32 * a.dp).toInt())

    override fun onDraw(canvas: Canvas) {
        val d = a.dp
        val p = a.m3
        val track = track.apply { set(d, d, width - d, height - d) }
        paint.style = Paint.Style.FILL
        paint.color = blend(p.surfaceHighest, p.on, pos)
        canvas.drawRoundRect(track, track.height() / 2, track.height() / 2, paint)
        val lowContrastOn = pos >= 1f && contrast(p.on, p.surfaceContainer) < 2.0
        if (pos < 1f || lowContrastOn) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (lowContrastOn) d else 2 * d
            paint.color = p.outline
            paint.alpha = if (lowContrastOn) 255 else ((1 - pos) * 255).toInt()
            canvas.drawRoundRect(track, track.height() / 2, track.height() / 2, paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = blend(p.outline, p.onPrimary, pos)
        val cx = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - (16 * d + 20 * d * pos) else 16 * d + 20 * d * pos
        canvas.drawCircle(cx, height / 2f, (8 + 4 * pos) * d, paint)
    }
}

/** An M3 snackbar with Undo, just above the navigation bar, for [millis]; [onTimeout] runs if it wasn't undone. */
@SuppressLint("SetTextI18n")
fun VulcanActivity.snackbar(message: String, millis: Long = 2500, onTimeout: () -> Unit = {}, onUndo: () -> Unit) {
    // Only one snackbar at a time: finish and dismiss any earlier bar so its Undo isn't buried under a second one.
    activeSnackbar?.invoke()
    val host = root
    // M3 snackbar: inverse surface with an inverse-primary action.
    val bar =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (48 * dp).toInt()
            val p = (16 * dp).toInt()
            setPadding(p, 0, p / 2, 0)
            background = rounded(m3.inverseSurface, 8 * dp)
            elevation = 6 * dp
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(text(message, 14f, m3.inverseOnSurface), LinearLayout.LayoutParams(0, -2, 1f))
            addView(
                text(getString(S.s.undo), 14f, m3.inversePrimary, medium = true).apply {
                    gravity = Gravity.CENTER
                    setPadding(p * 3 / 4, 0, p * 3 / 4, 0)
                    background = pressable(null, 24 * dp, m3.inversePrimary)
                },
                LinearLayout.LayoutParams(-2, (48 * dp).toInt()),
            )
        }
    var settled = false
    lateinit var dismissTimeout: () -> Unit
    val expire = Runnable { dismissTimeout() }
    dismissTimeout = {
        if (!settled) {
            settled = true
            if (activeSnackbar === dismissTimeout) activeSnackbar = null
            bar.removeCallbacks(expire)
            host.removeView(bar)
            if (!isDestroyed) onTimeout()
        }
    }
    activeSnackbar = dismissTimeout
    bar.getChildAt(1).setOnClickListener {
        if (settled) return@setOnClickListener
        settled = true
        if (activeSnackbar === dismissTimeout) activeSnackbar = null
        bar.removeCallbacks(expire)
        host.removeView(bar)
        onUndo()
    }
    val w =
        if (host.width <= 0) FrameLayout.LayoutParams.MATCH_PARENT
        else maxOf((120 * dp).toInt(), minOf(host.width - (32 * dp).toInt(), (560 * dp).toInt()))
    host.addView(
        bar,
        FrameLayout.LayoutParams(w, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            // Settings doesn't keep [insets]; the window's own say where the navigation bar is.
            bottomMargin = maxOf(insets.bottom, host.systemInsets().bottom) + (16 * dp).toInt()
        },
    )
    bar.translationY = 24 * dp
    bar.alpha = 0f
    bar.animate().translationY(0f).alpha(1f).setDuration(200).start()
    val timeout =
        if (Build.VERSION.SDK_INT >= 29)
            getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                .getRecommendedTimeoutMillis(
                    millis.toInt(),
                    android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or
                        android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS,
                )
                .toLong()
        else millis
    bar.postDelayed(expire, timeout)
}
