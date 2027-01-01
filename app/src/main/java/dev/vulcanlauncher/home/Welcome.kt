package dev.vulcanlauncher.home

import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.ReviewRow
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.applyImport
import dev.vulcanlauncher.icons.Symbol
import dev.vulcanlauncher.icons.iconPacks
import dev.vulcanlauncher.importNote
import dev.vulcanlauncher.importer.ImportedBackup
import dev.vulcanlauncher.importer.ImportedLayout
import dev.vulcanlauncher.importer.RESTORING_WIDGETS
import dev.vulcanlauncher.importer.installedOnly
import dev.vulcanlauncher.importer.readLauncherBackup
import dev.vulcanlauncher.importer.withLaunchers
import dev.vulcanlauncher.importer.withoutMissingApps
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.SortKey
import dev.vulcanlauncher.model.drawerList
import dev.vulcanlauncher.model.drawerOrdering
import dev.vulcanlauncher.model.drawerRanks
import dev.vulcanlauncher.model.folderOrderKey
import dev.vulcanlauncher.model.folderSortKey
import dev.vulcanlauncher.model.groupsFromJson
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.model.mergedGroups
import dev.vulcanlauncher.model.name
import dev.vulcanlauncher.model.spots
import dev.vulcanlauncher.restoreBackup
import dev.vulcanlauncher.settings.groupIcon
import dev.vulcanlauncher.settings.radioAccessibility
import dev.vulcanlauncher.ui.SIGNAL
import dev.vulcanlauncher.ui.confirm
import dev.vulcanlauncher.ui.systemInsets
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.withAlpha
import kotlin.math.pow
import kotlin.math.roundToInt

// First run: a short guided flow on the brand's charcoal. The sun rises, then one idea per step: hello, make Vulcan
// the home app (only when it isn't), and bring a layout over or start fresh. Shown once, on a fresh install.

/** In Store.data: true from a fresh install until the user picks how to begin. */
const val WELCOME = "welcome"
/** In Store.data: the step on screen, so a restart (becoming the home app relaunches Vulcan) resumes there. */
private const val WELCOME_STEP = "welcomeStep"

private const val CHARCOAL = 0xFF2A2A28.toInt()
private const val WARM_WHITE = 0xFFE9E7E2.toInt()
private const val QUIET = 0xFFA9A69F.toInt()
private const val EDGE = 0xFF4A4945.toInt()
private const val HAIR = 0xFF45443F.toInt()
/** Material's emphasized decelerate: things arrive fast and settle slowly. */
private val ARRIVE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)

/** Before the first build: a fresh install gets the welcome. Installs from before it existed never do. */
fun MainActivity.markWelcome() {
    if (store.isNew && !store.data.contains(WELCOME)) store.edit { data.putBoolean(WELCOME, true) }
}

val MainActivity.welcome
    get() = root.findViewWithTag<WelcomeView>(WELCOME)
val MainActivity.welcoming
    get() = welcome != null

fun MainActivity.isDefaultHome() =
    packageManager
        .resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        ?.activityInfo
        ?.packageName == packageName

/** In Store.data: the welcome is only the import's review and widget steps (an import started from Settings). */
const val WELCOME_IMPORT = "welcomeImport"

/** Over home, at the end of build(): home is already laid out under it, so finishing just lifts this away. */
fun MainActivity.showWelcome() {
    if (!store.data.getBoolean(WELCOME, false)) return
    // If Welcome was on the widgets step and every widget has already been restored (or skipped), finish cleanly
    // instead of falling back to the setup step (#160).
    if (
        store.data.getString(WELCOME_STEP, null) == "widgets" &&
            (!store.data.getBoolean(RESTORING_WIDGETS, false) || items.none { it.spots.isNotEmpty() })
    ) {
        store.edit(sync = true) {
            data.putBoolean(WELCOME, false).remove(WELCOME_STEP).remove(WELCOME_IMPORT).remove(WELCOME_PICKS)
        }
        return
    }
    addWelcome(WelcomeView(this))
}

/** [WELCOME_STEP] of Quick start: stored as the first run's step is, so a recreate (rotation, dark mode) keeps it. */
private const val QUICK_START = "quickStart"
/** In Store.data: Make it yours' picks not applied yet, as JSON, kept across a recreate. */
private const val WELCOME_PICKS = "welcomePicks"

/** Quick start from Settings › Backup & restore: the first run's Make it yours step, over home. */
fun MainActivity.showQuickStart() {
    root.findViewWithTag<View>(WELCOME)?.let(root::removeView)
    if (drawerOrNull?.visible == true) drawerOrNull?.hide(animate = false)
    store.edit(sync = true) {
        data.putBoolean(WELCOME, true).putString(WELCOME_STEP, QUICK_START).remove(WELCOME_PICKS)
    }
    addWelcome(WelcomeView(this))
}

/**
 * Make it yours: a setting, its legend, and the values offered with their names. The three that change the whole look
 * at once, as Nova's quick start; each starts on the current value, so Continue alone changes nothing.
 */
private class QuickPick(val key: String, val legend: Int, val values: List<String>, val names: List<Int>)

// Android 12+ separates "System colors" ("system") from "Wallpaper" ("wallpaper"); below 12, "system" is wallpaper.
private val WALLPAPER_ACCENT = if (android.os.Build.VERSION.SDK_INT >= 31) "wallpaper" else "system"

private val QUICK_PICKS =
    listOf(
        QuickPick(
            "accent",
            R.string.quick_colors,
            listOf("appliance", WALLPAPER_ACCENT, "amoled"),
            listOf(R.string.app_name, R.string.quick_wallpaper, R.string.quick_black),
        ),
        QuickPick(
            "nightMode",
            R.string.quick_mode,
            listOf("off", "on", "system"),
            listOf(R.string.quick_light, R.string.quick_dark, R.string.quick_system),
        ),
        QuickPick(
            "drawerStyle",
            R.string.group_drawer,
            listOf("grid", "list", "pages"),
            listOf(R.string.sheet_tab_grid, R.string.drawerStyle_list, R.string.quick_pages),
        ),
    )

/** An import from Settings: the same review and widget steps as the first run, over home. */
fun MainActivity.showImport(picked: ImportedBackup) {
    root.findViewWithTag<View>(WELCOME)?.let(root::removeView)
    // An open drawer under the review would take its search's keyboard back over it.
    if (drawerOrNull?.visible == true) drawerOrNull?.hide(animate = false)
    addWelcome(WelcomeView(this, picked))
}

private fun MainActivity.addWelcome(v: WelcomeView) {
    content.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    content.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    content.clearFocus()
    root.addView(v, FrameLayout.LayoutParams(-1, -1))
    // HomeRoot's inset listener consumes insets for home's own parts; push the current bars straight into WelcomeView.
    v.applyInsets(insets.top, insets.bottom)
    v.requestApplyInsets()
    depth.applySystemBarAppearance(force = true, welcoming = true)
}

internal val backupIoWorker: java.util.concurrent.ExecutorService =
    java.util.concurrent.Executors.newSingleThreadExecutor()

/**
 * Reads another launcher's backup off the UI thread (SAF stream + ZIP unpack + SQLite parse), then filters it against
 * installed apps/widgets on the UI thread and invokes [onResult] (null on error, with a toast already shown).
 */
fun MainActivity.readForReviewAsync(uri: android.net.Uri, onResult: (ImportedBackup?) -> Unit) {
    val app = applicationContext
    backupIoWorker.execute {
        val read = runCatching { readLauncherBackup(app, uri) to iconPacks(app).map { it.first } }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val pair =
                read.onFailure { toast(getString(R.string.import_failed, it.message)) }.getOrNull()
                    ?: return@runOnUiThread onResult(null)
            onResult(finishReview(pair.first, pair.second))
        }
    }
}

/**
 * Another launcher's backup, ready for the review: what this phone can't open (an app or a widget's app not installed
 * here) would vanish from home anyway, so it's left out of the preview and the counts and said not to come over. Null
 * (and said) when the file isn't one, or nothing in it can come over.
 */
fun MainActivity.readForReview(uri: android.net.Uri): ImportedBackup? {
    val b =
        runCatching { readLauncherBackup(this, uri) }
            .onFailure { toast(getString(R.string.import_failed, it.message)) }
            .getOrNull() ?: return null
    return finishReview(b, iconPacks(this).map { it.first })
}

private fun MainActivity.finishReview(b: ImportedBackup, packs: List<String>): ImportedBackup? {
    val layout = b.layout
    val (withPack, gone) = withoutMissingApps(b.settings, repo.apps.keys)
    // Another launcher's icon pack (and its icons) comes over only when it's installed here.
    val settings = withPack["iconPack"]?.let { if (it in packs) withPack else withPack - "iconPack" } ?: withPack
    var missing = 0
    var missingWidgets = layout.missingWidgets
    val kept =
        layout.items.mapNotNull {
            when {
                it.isWidgetSlot ->
                    it.takeIf { widgetFlow.slotProvider(it) != null }.also { k -> if (k == null) missingWidgets++ }
                it.folder -> {
                    val rest = it.children.filter { c -> resolve(c, orUnavailable = false) != null }
                    missing += it.children.size - rest.size
                    when {
                        rest.isEmpty() -> null
                        rest.size == 1 -> rest[0].copy(page = it.page, x = it.x, y = it.y, w = it.w, h = it.h)
                        else -> it.copy(children = rest)
                    }
                }
                else -> it.takeIf { resolve(it, orUnavailable = false) != null }.also { k -> if (k == null) missing++ }
            }
        }
    val problem =
        when {
            layout.items.isEmpty() && layout.skipped == 0 -> getString(R.string.import_no_layout, getString(b.name))
            kept.isEmpty() -> getString(R.string.import_nothing)
            else ->
                return ImportedBackup(
                    ImportedLayout(
                        kept,
                        layout.subgrid,
                        layout.skipped,
                        missing,
                        layout.shortcuts,
                        layout.noRoom,
                        missingWidgets,
                    ),
                    settings,
                    b.name,
                    b.newer,
                    b.drawer.installedOnly(repo.apps.keys, customised("label"), customised("icon"), packs),
                    b.gesturesLeft + gone,
                    b.wallpaper,
                    b.damaged,
                    b.settingsLeft,
                )
        }
    toast(getString(R.string.import_failed, problem))
    return null
}

/** The apps the user has given their own name ([field] "label") or icon ("icon") in Vulcan. */
private fun MainActivity.customised(field: String) =
    store.obj("custom").let { c ->
        c.keys().asSequence().filter { c.optJSONObject(it)?.optString(field).orEmpty().isNotEmpty() }.toSet()
    }

/** Back from Android's home prompt: move on once Vulcan is the home app. */
fun MainActivity.refreshWelcome() = welcome?.resumed()

fun MainActivity.welcomeBack() = welcome?.back()

/**
 * [import]: a Nova backup picked in Settings; the welcome is then just its review (and widget) steps. Quick start
 * ([showQuickStart]): just Make it yours.
 */
class WelcomeView(private val a: MainActivity, import: ImportedBackup? = null) : FrameLayout(a) {
    private val dp = a.dp

    private fun px(v: Float) = (v * dp).roundToInt()

    private val quickStart = import == null && a.store.data.getString(WELCOME_STEP, null) == QUICK_START

    /** Only the import's steps, without hello and setup: started from Settings, or its rebuild for the widget step. */
    private val importOnly = import != null || a.store.data.getBoolean(WELCOME_IMPORT, false)
    private val steps =
        (if (quickStart) ArrayList(listOf("style"))
            else if (importOnly) ArrayList()
            else
                ArrayList<String>().apply {
                    add("hello")
                    if (!a.isDefaultHome()) add("home")
                    add("setup")
                    add("style")
                })
            .apply {
                if (import != null) add("review")
                // Just imported, with widgets to bring back: Android's permission prompt comes from this step, not over
                // home.
                if (
                    import == null &&
                        a.store.data.getBoolean(RESTORING_WIDGETS, false) &&
                        a.items.any { it.spots.isNotEmpty() }
                )
                    add("widgets")
                if (
                    isEmpty() ||
                        (import == null &&
                            a.store.data.getString(WELCOME_STEP, null) == "widgets" &&
                            "widgets" !in this)
                )
                    add(
                        "widgets",
                    ) // ponytail: a welcome whose widgets finished meanwhile; resumed/init finishes cleanly (#160)
            }
    /** The launcher backup picked on "setup", shown on "review" before it replaces anything. */
    private var picked: ImportedBackup? = import
    internal val pendingImport: ImportedBackup?
        get() = picked

    // Becoming the home app relaunches Vulcan, and that step is gone from the list then; a review lost its file. Both
    // carry on from "setup".
    private var at =
        if (importOnly || quickStart) 0
        else
            a.store.data.getString(WELCOME_STEP, "")!!.let { saved ->
                steps.indexOf(saved).takeIf { it >= 0 } ?: if (saved.isEmpty()) 0 else steps.indexOf("setup")
            }
    private val widgetsAlreadyDone =
        steps[at] == "widgets" &&
            (!a.store.data.getBoolean(RESTORING_WIDGETS, false) || a.items.none { it.spots.isNotEmpty() })
    private val sunSize = px(300f)
    private val sun = SunriseView(a, risen = steps[at] != "hello")
    private val sunArea = View(a)
    private val stage = FrameLayout(a)
    private var topInset = 0
    private var area = 0
    private var areaAnim: ValueAnimator? = null
    private var pendingAdvance: Runnable? = null
    private var pendingFinish: Runnable? = null

    private fun cancelPending() {
        pendingAdvance?.let(::removeCallbacks)
        pendingAdvance = null
        pendingFinish?.let(::removeCallbacks)
        pendingFinish = null
    }

    override fun onDetachedFromWindow() {
        cancelPending()
        areaAnim?.cancel()
        areaAnim = null
        if (a.viewsReady && !a.welcoming) a.chrome.reconcile()
        super.onDetachedFromWindow()
    }

    /**
     * Make it yours: each pick's value, kept across Back and on again, and a recreate. Above init, whose build() reads
     * it.
     */
    private val picks =
        HashMap<String, String>().apply {
            val saved = runCatching { org.json.JSONObject(a.store.data.getString(WELCOME_PICKS, "{}")!!) }.getOrNull()
            for (q in QUICK_PICKS) saved?.optString(q.key)?.takeIf { it in q.values }?.let { put(q.key, it) }
        }

    internal fun applyInsets(top: Int, bottom: Int) {
        topInset = top
        stage.setPadding(px(28f), 0, px(28f), bottom + px(20f))
        post { place(animate = false) }
    }

    private fun savePicks() =
        a.store.edit { data.putString(WELCOME_PICKS, org.json.JSONObject(picks as Map<*, *>).toString()) }

    init {
        tag = WELCOME
        setBackgroundColor(CHARCOAL)
        isClickable = true // nothing reaches home under it
        stage.clipChildren = false
        stage.clipToPadding = false
        addView(sun, LayoutParams(sunSize, sunSize, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        addView(
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
                addView(sunArea, LinearLayout.LayoutParams(-1, 0))
                addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
            },
            LayoutParams(minOf(resources.displayMetrics.widthPixels, px(460f)), -1, Gravity.CENTER_HORIZONTAL),
        )
        setOnApplyWindowInsetsListener { v, ins ->
            val s = v.systemInsets(ins)
            applyInsets(s.top, s.bottom)
            ins
        }
        val first = build(steps[at])
        stage.addView(first)
        focusPrimary(first)
        // The hello waits for the sunrise; a later step (a restart midway, the import's rebuild) eases in.
        if (widgetsAlreadyDone) {
            post { if (tag != null) finish() }
        } else if (ValueAnimator.areAnimatorsEnabled()) {
            hide(first)
            if (steps[at] == "hello") sun.onRise = { reveal(first, 650) } else post { reveal(first, 60) }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        place(animate = false) // the sun's place, before its first frame
        post { place(animate = false) } // and the room under it: a size set during this layout pass would be dropped
    }

    /** The sun's room at the top: large for the hello, then small above each step's title. */
    private fun place(animate: Boolean) {
        if (height == 0) return
        val hello = steps[at] == "hello"
        val review = steps[at] == "review" || steps[at] == "widgets"
        val style = steps[at] == "style"
        val compact = height <= px(640f)
        val compactStyle = style && height < px(760f)
        val frac =
            when {
                hello && compact -> 0.24f
                hello -> 0.47f
                review || compactStyle -> 0.11f
                compact -> 0.14f
                style -> 0.18f
                else -> 0.25f
            }
        val target = topInset + (height * frac).roundToInt()
        val scale =
            when {
                hello && compact -> 0.55f
                hello -> 1f
                review || compactStyle -> 0.26f
                compact -> 0.3f
                style -> 0.34f
                else -> 0.4f
            }
        areaAnim?.cancel()
        fun set(v: Int) {
            area = v
            sunArea.layoutParams = sunArea.layoutParams.apply { height = v }
            sun.translationY = v * (if (hello) 0.6f else 0.62f) - sunSize / 2f + (if (hello) 0f else px(8f).toFloat())
        }
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            set(target)
            sun.scaleX = scale
            sun.scaleY = scale
            return
        }
        val from = area
        val fromScale = sun.scaleX
        areaAnim =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 640
                interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
                addUpdateListener {
                    val f = it.animatedValue as Float
                    set((from + (target - from) * f).roundToInt())
                    val s = fromScale + (scale - fromScale) * f
                    sun.scaleX = s
                    sun.scaleY = s
                }
                start()
            }
    }

    private fun build(step: String): LinearLayout =
        when (step) {
            "review" -> buildReview()
            "widgets" -> buildWidgets()
            "style" -> buildStyle()
            else -> buildStep(step)
        }

    /**
     * Before Android's own widget prompt (which no app can restyle): the new home in miniature with its widget spots,
     * what Android will ask, and the one box worth ticking so it asks once.
     */
    private fun buildWidgets() =
        LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val compact = resources.displayMetrics.heightPixels <= px(640f)
            val slots = a.items.sumOf { it.spots.size }
            addView(
                ScrollView(a).apply {
                    isFillViewport = true
                    isVerticalScrollBarEnabled = false
                    isVerticalFadingEdgeEnabled = true
                    setFadingEdgeLength(px(28f))
                    addView(
                        LinearLayout(a).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            addView(
                                title(
                                    a.resources.getQuantityString(R.plurals.widgets_title, slots, slots),
                                    if (compact) 24f else 30f,
                                ),
                            )
                            addView(
                                LayoutPreview(
                                    a,
                                    ImportedLayout(a.items.filter { it.page == 0 || it.page == -1 }, a.sub == 2, 0),
                                    a.looks.int("cols"),
                                    a.looks.int("rows"),
                                    a.looks.int("dockCols"),
                                ),
                                LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(if (compact) 10f else 20f) },
                            )
                            addView(
                                body(a.getString(R.string.widgets_body)).apply { textSize = 15f },
                                LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(if (compact) 10f else 18f) },
                            )
                            addView(
                                alwaysAllow(),
                                LinearLayout.LayoutParams(-2, px(40f)).apply {
                                    topMargin = px(if (compact) 8f else 14f)
                                    bottomMargin = px(if (compact) 10f else 16f)
                                },
                            )
                            addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
                            addView(
                                primary(R.string.widgets_continue) {
                                    if (
                                        !a.store.data.getBoolean(RESTORING_WIDGETS, false) ||
                                            a.items.none { it.spots.isNotEmpty() }
                                    )
                                        finish()
                                    else if (a.handOffs.current == null && !a.widgetFlow.settingUp)
                                        a.widgetFlow.restoreNextWidget()
                                },
                                keyParams(),
                            )
                            addView(quiet(R.string.widgets_skip) { skipWidgets() }, keyParams(gap = 8f))
                        },
                        FrameLayout.LayoutParams(-1, -2),
                    )
                },
                LinearLayout.LayoutParams(-1, 0, 1f),
            )
        }

    /** A picture of the box to tick in Android's prompt: a checked square and its words, in a quiet outlined pill. */
    private fun alwaysAllow() =
        LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(14f), 0, px(18f), 0)
            background =
                GradientDrawable().apply {
                    cornerRadius = 20 * dp
                    setStroke(dp.roundToInt(), EDGE)
                }
            addView(
                android.widget.ImageView(a).apply {
                    setImageDrawable(Symbol("check", CHARCOAL, px(16f)))
                    scaleType = android.widget.ImageView.ScaleType.CENTER
                    background =
                        GradientDrawable().apply {
                            cornerRadius = 4 * dp
                            setColor(WARM_WHITE)
                        }
                },
                LinearLayout.LayoutParams(px(20f), px(20f)).apply { marginEnd = px(10f) },
            )
            addView(
                TextView(a).apply {
                    text = a.getString(R.string.widgets_always)
                    textSize = 14f
                    setTextColor(WARM_WHITE)
                },
            )
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

    private fun buildStep(step: String) =
        LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val hello = step == "hello"
            val compact = resources.displayMetrics.heightPixels <= px(640f)
            // Scroll on short screens (phone landscape, giant insets, 200% font scale) so action buttons never clip.
            addView(
                ScrollView(a).apply {
                    isFillViewport = true
                    isVerticalScrollBarEnabled = false
                    isVerticalFadingEdgeEnabled = true
                    setFadingEdgeLength(px(28f))
                    addView(
                        LinearLayout(a).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            addView(
                                title(
                                    if (hello) a.getString(R.string.app_name)
                                    else
                                        a.getString(
                                            if (step == "home") R.string.welcome_home_title
                                            else R.string.welcome_setup_title,
                                        ),
                                    if (hello) (if (compact) 40f else 56f) else (if (compact) 26f else 32f),
                                ),
                            )
                            addView(
                                body(
                                    when (step) {
                                        "hello" -> a.getString(R.string.welcome_tagline)
                                        "home" -> a.getString(R.string.welcome_home_body)
                                        else -> a.withLaunchers(R.string.welcome_setup_body)
                                    },
                                ),
                                LinearLayout.LayoutParams(-2, -2).apply {
                                    topMargin = px(if (compact) 8f else if (hello) 12f else 16f)
                                    bottomMargin = px(if (compact) 12f else 16f)
                                },
                            )
                            addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
                            when (step) {
                                "hello" -> addView(primary(R.string.welcome_begin) { go(at + 1) }, keyParams())
                                "home" -> {
                                    addView(primary(R.string.welcome_home_set) { askHomeRole() }, keyParams())
                                    addView(
                                        quiet(R.string.welcome_not_now) { go(at + 1) },
                                        keyParams(gap = 8f),
                                    )
                                }
                                else -> {
                                    addView(primary(R.string.welcome_import) { pickBackup() }, keyParams())
                                    addView(
                                        secondary(R.string.welcome_restore) { pick("restore") },
                                        keyParams(gap = if (compact) 8f else 12f),
                                    )
                                    addView(
                                        quiet(R.string.welcome_fresh) { go(steps.indexOf("style")) },
                                        keyParams(gap = 8f),
                                    )
                                }
                            }
                        },
                        FrameLayout.LayoutParams(-1, -2),
                    )
                },
                LinearLayout.LayoutParams(-1, 0, 1f),
            )
        }

    private fun buildStyle() =
        LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val compact = resources.displayMetrics.heightPixels <= px(640f)
            // The picks scroll on a short screen (landscape, Large display size); Continue stays put.
            addView(
                ScrollView(a).apply {
                    isFillViewport = true
                    isVerticalScrollBarEnabled = false
                    isVerticalFadingEdgeEnabled = true // picks cut short fade out, so they read as more below
                    setFadingEdgeLength(px(28f))
                    addView(
                        LinearLayout(a).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            addView(title(a.getString(R.string.quick_start_title), if (compact) 26f else 32f))
                            addView(
                                body(a.getString(R.string.quick_start_body)),
                                LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(if (compact) 6f else 16f) },
                            )
                            addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
                            for (q in QUICK_PICKS) addView(
                                pickRow(q, compact),
                                LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(if (compact) 8f else 14f) },
                            )
                            addView(View(a), LinearLayout.LayoutParams(1, px(8f), 1f))
                        },
                        FrameLayout.LayoutParams(-1, -2),
                    )
                },
                LinearLayout.LayoutParams(-1, 0, 1f),
            )
            addView(primary(R.string.widgets_continue) { applyPicks() }, keyParams(gap = 12f))
        }

    /** A pick's legend in small tracked capitals, then a tile per value, the chosen one outlined in warm white. */
    private fun pickRow(q: QuickPick, compact: Boolean = false) =
        LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            picks.getOrPut(q.key) { a.looks.str(q.key) }
            addView(
                TextView(a).apply {
                    text = a.getString(q.legend).uppercase()
                    textSize = 11f
                    letterSpacing = 0.12f
                    setTextColor(QUIET)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                },
                LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(if (compact) 4f else 6f) },
            )
            val row = LinearLayout(a)
            fun mark() =
                q.values.forEachIndexed { i, value ->
                    val on = picks[q.key] == value
                    row.getChildAt(i).apply {
                        radioAccessibility(on)
                        val focused = isFocused
                        background =
                            GradientDrawable().apply {
                                cornerRadius = 14 * dp
                                if (on || focused) setColor(if (focused) 0x24FFFFFF else 0x14FFFFFF)
                                setStroke(
                                    px(if (on || focused) 2f else 1f),
                                    if (focused) SIGNAL else if (on) WARM_WHITE else EDGE,
                                )
                            }
                    }
                }
            q.values.forEachIndexed { i, value ->
                row.addView(
                    LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        isFocusable = true
                        // At least 76dp (60dp on short landscape/TV screens), taller when a large font wraps a name.
                        minimumHeight = px(if (compact) 60f else 76f)
                        setPadding(px(4f), px(if (compact) 6f else 8f), px(4f), px(if (compact) 6f else 8f))
                        addView(
                            mini(q.key, value),
                            LinearLayout.LayoutParams(px(if (compact) 38f else 44f), px(if (compact) 24f else 28f)),
                        )
                        addView(
                            TextView(a).apply {
                                text = a.getString(q.names[i])
                                // Cap effective scale past 1.3x so 3-up tile labels like "Wallpaper" don't split
                                // mid-word at 200% font scale.
                                val baseSp = if (compact) 12f else 13f
                                val scale = (resources.configuration.fontScale / 1.3f).coerceAtLeast(1f)
                                textSize = baseSp / scale
                                gravity = Gravity.CENTER
                                maxLines = 2
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                setTextColor(WARM_WHITE)
                            },
                            LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(if (compact) 4f else 6f) },
                        )
                        setOnFocusChangeListener { _, _ -> mark() }
                        setOnClickListener {
                            it.tick()
                            picks[q.key] = value
                            savePicks()
                            mark()
                        }
                    },
                    // Match the row's height: a tile whose name wraps makes all three as tall.
                    LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = px(8f) },
                )
            }
            mark()
            addView(row, LinearLayout.LayoutParams(-1, -2))
        }

    /** A small picture of a pick's value: its colours, light or dark, or the drawer's shape. */
    private fun mini(key: String, value: String) =
        android.widget.ImageView(a).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            scaleType = android.widget.ImageView.ScaleType.CENTER
            val light = 0xFFF4F2EE.toInt()
            val dark = 0xFF1C1B19.toInt()
            val colors =
                when ("$key:$value") {
                    "accent:system",
                    "accent:wallpaper" -> intArrayOf(0xFF5B7FA3.toInt(), 0xFF9DB89A.toInt())
                    "accent:amoled" -> intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt())
                    "nightMode:on" -> intArrayOf(dark, dark)
                    "nightMode:system" -> intArrayOf(light, dark)
                    else -> intArrayOf(light, light)
                }
            background =
                GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply {
                    cornerRadius = 6 * dp
                    setStroke(px(1f), EDGE)
                }
            val glyph =
                if (key == "drawerStyle") mapOf("grid" to "apps", "list" to "sort", "pages" to "carousel")[value]
                else null
            if (glyph != null) setImageDrawable(Symbol(glyph, CHARCOAL, px(18f)))
            // Vulcan's own signal orange; Black keeps the wallpaper's colour on black.
            else if (key == "accent" && value != "system" && value != "wallpaper")
                setImageDrawable(
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (value == "appliance") SIGNAL else 0xFF7FA3C8.toInt())
                        setSize(px(8f), px(8f))
                    },
                )
        }

    /** Continue: what changed is set and home starts again in it; with nothing changed, home is already right. */
    private fun applyPicks() {
        val changed = picks.filter { (k, v) -> a.looks.str(k) != v }
        changed.forEach { (k, v) -> a.looks[k] = v }
        if (changed.isEmpty()) finish() else begin()
    }

    /** The picked layout in miniature, what it holds, and what comes back differently: then Import, or another file. */
    private fun buildReview() =
        LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val backup = picked ?: return@apply
            val (layout, settings) = backup.layout to backup.settings
            addView(title(a.getString(R.string.review_title, a.getString(backup.name)), 30f))
            val home =
                LayoutPreview(
                    a,
                    layout,
                    settings["cols"]?.toIntOrNull() ?: a.looks.int("cols"),
                    settings["rows"]?.toIntOrNull() ?: a.looks.int("rows"),
                    settings["dockCols"]?.toIntOrNull() ?: a.looks.int("dockCols"),
                    widthDp = 128f,
                    showDock = settings["dock"] != "off",
                )
            val d = backup.drawer
            if ("drawerCols" !in settings && d.groups.isEmpty() && d.hidden.isEmpty() && d.labels.isEmpty())
                addView(home, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(14f) })
            else
                addView(
                    LinearLayout(a).apply { // the drawer beside home, as tall as it
                        fun captioned(v: View, label: Int) =
                            LinearLayout(a).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.CENTER_HORIZONTAL
                                addView(v, LinearLayout.LayoutParams(-2, 0, 1f))
                                addView(
                                    TextView(a).apply {
                                        text = a.getString(label)
                                        textSize = 11f
                                        setTextColor(QUIET)
                                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                    },
                                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(4f) },
                                )
                            }
                        addView(captioned(home, R.string.review_row_home), LinearLayout.LayoutParams(-2, -2))
                        addView(
                            captioned(DrawerPreview(a, backup, 128f), R.string.review_row_drawer),
                            LinearLayout.LayoutParams(-2, -1).apply { marginStart = px(12f) },
                        )
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(14f) },
                )
            val note = a.importNote(backup)
            // The lists scroll on a short screen; the preview and the keys stay put.
            addView(
                ScrollView(a).apply {
                    isVerticalScrollBarEnabled = false
                    isVerticalFadingEdgeEnabled = true // a list cut short fades out, so it reads as more below
                    setFadingEdgeLength(px(28f))
                    addView(
                        LinearLayout(a).apply {
                            orientation = LinearLayout.VERTICAL
                            note.warning?.let { w ->
                                addView(
                                    LinearLayout(a).apply {
                                        background =
                                            GradientDrawable().apply {
                                                cornerRadius = 6 * dp
                                                setColor(0xFF3A3936.toInt())
                                            }
                                        setPadding(px(12f), px(10f), px(12f), px(10f))
                                        addView(
                                            dot(SIGNAL, filled = true),
                                            LinearLayout.LayoutParams(px(6f), px(6f)).apply {
                                                topMargin = px(7f)
                                                marginEnd = px(10f)
                                            },
                                        )
                                        addView(
                                            TextView(a).apply {
                                                text = w
                                                textSize = 13f
                                                setTextColor(WARM_WHITE)
                                                setLineSpacing(0f, 1.15f)
                                            },
                                        )
                                    },
                                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(14f) },
                                )
                            }
                            rows(R.string.review_comes_over, note.comes, filled = true)
                            rows(R.string.review_stays_behind, note.stays, filled = false)
                            addView(
                                TextView(a).apply {
                                    text = note.kept
                                    textSize = 13f
                                    setTextColor(QUIET)
                                    setLineSpacing(0f, 1.15f)
                                },
                            )
                        },
                        FrameLayout.LayoutParams(-1, -2),
                    )
                },
                LinearLayout.LayoutParams(-1, 0, 1f).apply {
                    topMargin = px(16f)
                    bottomMargin = px(12f)
                },
            )
            addView(
                primary(R.string.import_) {
                    // Allowed already: home puts the widgets back on its own (onResume), with nothing to explain.
                    val bindable = layout.widgets > 0 && a.widgetFlow.mayBindWidgets(layout.items)
                    val needsWidgetsStep = layout.widgets > 0 && !bindable
                    val ok =
                        a.applyImport(
                            backup,
                            extraData =
                                if (needsWidgetsStep) {
                                    {
                                        putBoolean(WELCOME, true)
                                        putString(WELCOME_STEP, "widgets")
                                        putBoolean(WELCOME_IMPORT, importOnly)
                                    }
                                } else null,
                        )
                    if (!ok) return@primary // said why; the review stays
                    picked = null
                    if (!needsWidgetsStep) begin() else a.recreate()
                },
                keyParams(),
            )
            addView(quiet(R.string.review_another) { pickBackup() }, keyParams(gap = 8f))
        }

    /** A launcher backup from the file picker: read now, so a file that isn't one is said at once, then the review. */
    private fun pickBackup() = pick("nova") // the key stays "nova": a picker answer can come back to an older key

    /**
     * The document picker's answer for [key] (see [pick]). By key, not a callback: a launcher restarted while the
     * picker was open (rotation, the system reclaiming it) builds the welcome again, and the answer still lands.
     */
    fun picked(key: String, uri: android.net.Uri): Boolean {
        when (key) {
            "restore" -> a.restoreBackup(uri, ::begin)
            // A launcher backup: read off the UI thread, so a file that isn't one is said at once, then the review.
            "nova" ->
                a.readForReviewAsync(uri) { result ->
                    if (result == null || !isAttachedToWindow) return@readForReviewAsync
                    picked = result
                    // Right after setup, so Back from the review goes to it (not to Make it yours, set after it).
                    if ("review" !in steps) steps.add(steps.indexOf("setup") + 1, "review")
                    go(steps.indexOf("review"), again = true)
                }
            else -> return false
        }
        return true
    }

    /**
     * A legend in small tracked capitals, then one line per row with a hairline under each. Nothing to list, nothing
     * shown.
     */
    private fun LinearLayout.rows(legend: Int, rows: List<ReviewRow>, filled: Boolean) {
        if (rows.isEmpty()) return
        addView(
            TextView(a).apply {
                text = a.getString(legend).uppercase()
                textSize = 11f
                letterSpacing = 0.12f
                setTextColor(QUIET)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                isFocusable = true
            },
            LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(6f) },
        )
        addView(View(a).apply { setBackgroundColor(HAIR) }, LinearLayout.LayoutParams(-1, px(1f)))
        for (r in rows) {
            addView(
                LinearLayout(a).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, px(6f), 0, px(6f))
                    isFocusable = true // TalkBack reads the name and what it holds together
                    addView(
                        dot(if (r.signal) SIGNAL else WARM_WHITE, filled),
                        LinearLayout.LayoutParams(px(6f), px(6f)).apply { marginEnd = px(12f) },
                    )
                    addView(
                        TextView(a).apply {
                            text = r.label
                            textSize = 14f
                            setTextColor(WARM_WHITE)
                        },
                        LinearLayout.LayoutParams(px(96f), -2).apply { marginEnd = px(8f) },
                    )
                    addView(
                        TextView(a).apply {
                            text = r.value
                            textSize = 14f
                            setTextColor(QUIET)
                        },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                },
                LinearLayout.LayoutParams(-1, -2),
            )
            addView(View(a).apply { setBackgroundColor(HAIR) }, LinearLayout.LayoutParams(-1, px(1f)))
        }
        addView(View(a), LinearLayout.LayoutParams(1, px(14f)))
    }

    /** Filled: comes over. A ring: stays behind. */
    private fun dot(color: Int, filled: Boolean) =
        View(a).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (filled) setColor(color) else setStroke(px(1f), QUIET)
                }
        }

    private fun keyParams(gap: Float = 0f) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(gap) }

    private fun title(s: String, sp: Float) =
        TextView(a).apply {
            text = s
            textSize = sp
            setTextColor(WARM_WHITE)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            letterSpacing = -0.02f
            gravity = Gravity.CENTER
            isFocusable = true
        }

    private fun body(s: String) =
        TextView(a).apply {
            text = s
            textSize = 16f
            setTextColor(QUIET)
            gravity = Gravity.CENTER
            maxWidth = px(320f)
            setLineSpacing(0f, 1.2f)
        }

    private fun key(label: Int, fill: Int, ink: Int, stroke: Int, onClick: () -> Unit) =
        TextView(a).apply {
            text = a.getString(label)
            textSize = 16f
            setTextColor(ink)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            minHeight = px(56f)
            setPadding(px(20f), px(12f), px(20f), px(12f))
            isFocusable = true
            val shape =
                GradientDrawable().apply {
                    cornerRadius = 28 * dp
                    setColor(fill)
                    if (stroke != 0) setStroke(dp.roundToInt(), stroke)
                }
            setOnFocusChangeListener { _, focused ->
                if (focused) shape.setStroke(px(2f), SIGNAL)
                else if (stroke != 0) shape.setStroke(dp.roundToInt(), stroke) else shape.setStroke(0, 0)
            }
            background =
                RippleDrawable(
                    ColorStateList.valueOf(ink and 0xFFFFFF or 0x24000000),
                    shape,
                    GradientDrawable().apply {
                        cornerRadius = 28 * dp
                        setColor(-1)
                    },
                )
            setOnClickListener {
                it.confirm()
                onClick()
            }
        }

    /** Moves keyboard/D-pad focus onto the step's first actionable button so keys never fall through to home. */
    private fun focusPrimary(v: ViewGroup) {
        post {
            if (!isAttachedToWindow || !v.isAttachedToWindow || tag == null) return@post
            fun find(g: ViewGroup): View? {
                for (i in 0 until g.childCount) {
                    val c = g.getChildAt(i)
                    if (c.isClickable && c.isFocusable) return c
                    if (c is ViewGroup)
                        find(c)?.let {
                            return it
                        }
                }
                return null
            }
            find(v)?.requestFocus()
        }
    }

    private fun primary(label: Int, onClick: () -> Unit) = key(label, WARM_WHITE, CHARCOAL, 0, onClick)

    private fun secondary(label: Int, onClick: () -> Unit) = key(label, 0, WARM_WHITE, EDGE, onClick)

    private fun quiet(label: Int, onClick: () -> Unit) = key(label, 0, QUIET, 0, onClick).apply { textSize = 15f }

    private fun hide(v: ViewGroup) =
        (0 until v.childCount).forEach {
            v.getChildAt(it).apply {
                alpha = 0f
                translationY = 28 * dp
            }
        }

    /** Each line arrives in turn: title, words, then the keys. */
    private fun reveal(v: ViewGroup, delay: Long) {
        hide(v)
        (0 until v.childCount).forEach { i ->
            v.getChildAt(i)
                .animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(delay + i * 70L)
                .setDuration(620)
                .setInterpolator(ARRIVE)
                .start()
        }
    }

    /** [again]: rebuild even when [to] is the step on screen (another file picked on the review). */
    private fun go(to: Int, again: Boolean = false) {
        if (to !in steps.indices || to == at && !again) return
        cancelPending()
        val forward = to > at
        at = to
        a.store.edit { data.putString(WELCOME_STEP, steps[at]) }
        if (steps[at] != "review") {
            steps.remove("review")
            picked = null
        }
        stage.getChildAt(stage.childCount - 1)?.let { old ->
            old.animate()
                .alpha(0f)
                .translationY((if (forward) -20 else 20) * dp)
                .setStartDelay(0)
                .setDuration(200)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction { stage.removeView(old) }
                .start()
        }
        val next = build(steps[at])
        stage.addView(next)
        focusPrimary(next)
        if (ValueAnimator.areAnimatorsEnabled()) reveal(next, 160)
        place(animate = true)
    }

    // The import has happened by the widgets step: Back there is Skip, never back to choosing a file.
    fun back() = if (steps[at] == "widgets") skipWidgets() else if (at > 0) go(at - 1) else finish()

    /** The widgets stay "Tap to add" spots, and nothing asks for them later on its own. */
    private fun skipWidgets() {
        a.store.edit { data.remove(RESTORING_WIDGETS) }
        finish()
    }

    fun resumed() {
        if (steps[at] == "home" && a.isDefaultHome() && tag != null) {
            val expectedStep = steps[at]
            val target = at + 1
            pendingAdvance?.let(::removeCallbacks)
            pendingAdvance =
                Runnable {
                    pendingAdvance = null
                    if (tag != null && isAttachedToWindow && steps.getOrNull(at) == expectedStep) go(target)
                }
                    .also { postDelayed(it, 250) }
        }
        // Every widget is back (or the user stopped): lift away onto the finished home.
        // The stored flag, not memory: Android may have restarted Vulcan while a widget's setup screen was open.
        if (
            steps[at] == "widgets" &&
                (!a.store.data.getBoolean(RESTORING_WIDGETS, false) || a.items.none { it.spots.isNotEmpty() }) &&
                tag != null
        ) {
            pendingFinish?.let(::removeCallbacks)
            pendingFinish =
                Runnable {
                    pendingFinish = null
                    if (tag != null && isAttachedToWindow && steps.getOrNull(at) == "widgets") finish()
                }
                    .also { postDelayed(it, 300) }
        }
    }

    /** Android's own "use as home app" prompt (10+), or its default-apps page. */
    private fun askHomeRole() {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = a.getSystemService(android.app.role.RoleManager::class.java)
            if (
                roles != null &&
                    roles.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME) &&
                    a.handOffs.launch(
                        a,
                        REQ_HOME,
                        roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME),
                    )
            )
                return
        }
        runCatching { a.startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS)) }
    }

    private fun pick(key: String) = a.pickDocument(key)

    private fun done() {
        cancelPending()
        picked = null
        a.store.edit(sync = true) {
            data.putBoolean(WELCOME, false).remove(WELCOME_STEP).remove(WELCOME_IMPORT).remove(WELCOME_PICKS)
        }
    }

    /** An import or restore went through: home starts again from what was stored, without the welcome. */
    private fun begin() {
        done()
        a.recreate()
    }

    /** Start fresh: the words go, then the whole room opens onto the home already laid out under it. */
    fun finish() {
        done()
        tag = null
        isClickable = false
        stage.animate().alpha(0f).setDuration(180).start()
        sun.animate().alpha(0f).scaleX(sun.scaleX * 0.8f).scaleY(sun.scaleY * 0.8f).setDuration(260).start()
        animate()
            .alpha(0f)
            .scaleX(1.08f)
            .scaleY(1.08f)
            .setStartDelay(140)
            .setDuration(460)
            .setInterpolator(ARRIVE)
            .withEndAction { (parent as? ViewGroup)?.removeView(this) }
            .start()
        a.depth.applySystemBarAppearance(force = true, welcoming = false)
        a.chrome.reconcile()
    }
}

/**
 * The sunset logo drawn straight onto the charcoal, in its fixed brand colours, with the warm light it gives off. On
 * first show the horizon draws out from the middle and the sun rises from behind it, lighting the room. Geometry is the
 * launcher icon's (ic_launcher_foreground.xml).
 */
class SunriseView(private val a: VulcanActivity, risen: Boolean) : View(a) {
    private var p = if (risen || !ValueAnimator.areAnimatorsEnabled()) 1f else 0f
    private var played = p == 1f
    /** Runs as the sun starts to rise (the words follow it). */
    var onRise: (() -> Unit)? = null
    private val sun = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SIGNAL }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val horizon =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE9E7E2.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    // Once the window is in front: on a cold start Android's opening transition would otherwise hide the sunrise.
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (hasWindowFocus()) play()
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (focus) play()
    }

    private fun play() {
        if (played) return
        played = true
        onRise?.invoke()
        ValueAnimator.ofFloat(0f, 1f)
            .apply {
                duration = 2200
                startDelay = 150
                interpolator = null // linear: each part eases itself below
                addUpdateListener {
                    p = it.animatedValue as Float
                    invalidate()
                }
            }
            .start()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        // The icon's 108-unit canvas, its 72-unit visible circle across 54% of the view; the rest is room for the
        // light.
        val s = width * 0.54f / 72f
        fun y(v: Float) = cy + (v - 54f) * s
        val base = y(58.44f)
        val sr = 23.92f * s
        val t = ((p - 0.15f) / 0.85f).coerceIn(0f, 1f)
        val rise = 1 - (1 - t).pow(4) // a slow settle, not a pop

        // The light comes up with the sun.
        if (rise > 0f) {
            val r = width / 2f
            glow.shader =
                RadialGradient(
                    cx,
                    base,
                    r,
                    intArrayOf(
                        SIGNAL.withAlpha((26 * rise).roundToInt()),
                        SIGNAL.withAlpha((8 * rise).roundToInt()),
                        0,
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            c.drawCircle(cx, base, r, glow)
        }
        val drawn = 1 - (1 - (p / 0.4f).coerceIn(0f, 1f)).pow(3)
        if (drawn > 0.01f) {
            horizon.strokeWidth = 5.06f * s
            val half = 22.08f * s * drawn
            c.drawLine(cx - half, y(66.72f), cx + half, y(66.72f), horizon)
        }
        val sy = base + sr * 1.05f * (1 - rise)
        c.save()
        c.clipRect(0f, 0f, width.toFloat(), base)
        c.drawArc(cx - sr, sy - sr, cx + sr, sy + sr, 180f, 180f, true, sun)
        c.restore()
    }
}

/**
 * An imported layout in miniature: its first page and dock in their cells, with the apps' own icons, folder previews
 * and widget spots drawn dashed. The icons land one after another when it first shows.
 */
class LayoutPreview(
    private val a: MainActivity,
    layout: ImportedLayout,
    private val cols: Int,
    private val rows: Int,
    private val dockCols: Int,
    private val widthDp: Float = 196f,
    private val showDock: Boolean = true,
) : View(a) {
    private val dp = a.dp
    private val f = if (layout.subgrid) 2 else 1

    private class Tile(val item: Item, val icon: android.graphics.drawable.Drawable?)

    private val tiles =
        layout.items
            .filter { it.page == 0 || (showDock && it.page == -1) }
            .sortedWith(compareBy({ if (isDock(it.page)) 1 else 0 }, { it.y }, { it.x }))
            .map { Tile(it, iconOf(it)?.let { d -> d.constantState?.newDrawable(resources)?.mutate() ?: d }) }
    private var p = if (ValueAnimator.areAnimatorsEnabled()) 0f else 1f
    private var anim: ValueAnimator? = null
    private val frame =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = EDGE
            strokeWidth = dp
        }
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x0FFFFFFF }
    private val line =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x1FFFFFFF
            strokeWidth = dp
        }
    private val dash =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x8CFFFFFF.toInt()
            strokeWidth = dp
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(4 * dp, 3 * dp), 0f)
        }
    private val pad = 12 * dp
    private val gap = 14 * dp

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun iconOf(item: Item) =
        if (item.isWidgetSlot) a.repo.apps.values.firstOrNull { it.pkg == item.pkg }?.let(a.repo::icon)
        else a.resolve(item)?.second

    private val cellW
        get() = (width - 2 * pad) / cols

    private val cellH
        get() = cellW * 1.22f

    override fun onMeasure(w: Int, h: Int) {
        val width = (widthDp * dp).toInt()
        val cw = (width - 2 * pad) / cols
        val extra = if (showDock) cw * 1.22f + gap else 0f
        setMeasuredDimension(width, (2 * pad + cw * 1.22f * rows + extra).toInt())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (p == 1f) return
        anim?.cancel()
        anim =
            ValueAnimator.ofFloat(0f, 1f)
                .apply {
                    duration = 500L + tiles.size * 70L
                    startDelay = 380
                    interpolator = null
                    addUpdateListener {
                        p = it.animatedValue as Float
                        invalidate()
                    }
                }
                .also { it.start() }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val r = 24 * dp
        c.drawRoundRect(dp / 2, dp / 2, width - dp / 2, height - dp / 2, r, r, glass)
        c.drawRoundRect(dp / 2, dp / 2, width - dp / 2, height - dp / 2, r, r, frame)
        val dockTop = pad + cellH * rows + gap
        if (showDock) c.drawLine(pad + cellW, dockTop - gap / 2, width - pad - cellW, dockTop - gap / 2, line)
        val n = tiles.size.coerceAtLeast(1)
        tiles.forEachIndexed { i, t ->
            // Each lands in turn, slightly overshooting its size as it settles.
            val start = i / n.toFloat() * 0.6f
            val k = ((p - start) / 0.4f).coerceIn(0f, 1f)
            if (k <= 0f) return@forEachIndexed
            val q = k - 1
            val grow = 1 + 2.2f * q * q * q + 1.2f * q * q
            val it = t.item
            val left: Float
            val top: Float
            val w: Float
            val h: Float
            if (isDock(it.page)) {
                w = (width - 2 * pad) / dockCols
                h = cellH
                left = pad + it.x * w
                top = dockTop
            } else {
                left = pad + it.x * cellW / f
                top = pad + it.y * cellH / f
                w = it.w * cellW / f
                h = it.h * cellH / f
            }
            val cx = left + w / 2
            val cy = top + h / 2
            c.save()
            c.scale(grow, grow, cx, cy)
            val alpha = (255 * k).toInt()
            if (it.isWidgetSlot) {
                dash.alpha = (140 * k).toInt()
                c.drawRoundRect(left + 2 * dp, top + 2 * dp, left + w - 2 * dp, top + h - 2 * dp, 8 * dp, 8 * dp, dash)
            }
            t.icon?.let { d ->
                val s = minOf(w, h) * if (it.isWidgetSlot) 0.34f else 0.66f
                d.setBounds((cx - s / 2).toInt(), (cy - s / 2).toInt(), (cx + s / 2).toInt(), (cy + s / 2).toInt())
                d.alpha = alpha
                d.draw(c)
            }
            c.restore()
        }
    }
}

/**
 * The drawer an import leaves, in miniature beside [LayoutPreview]: the search bar, the tabs (in their colours), then
 * the folders and the apps that will show, in the imported columns, over a background as see-through as the import
 * sets. ponytail: icons keep the current shape and have no labels; the review's rows say the rest.
 */
class DrawerPreview(private val a: MainActivity, backup: ImportedBackup, private val widthDp: Float) : View(a) {
    private val dp = a.dp
    private val settings = backup.settings
    private val cols = settings["drawerCols"]?.toIntOrNull() ?: a.looks.int("drawerCols")
    private val groups = mergedGroups(groupsFromJson(a.store.data.getString("groups", "[]")!!), backup.drawer.groups)
    private val tabColors =
        listOf<Int?>(null) +
            groups
                .filter { it.type == GroupType.TAB }
                .map { g -> g.color?.let { runCatching { android.graphics.Color.parseColor(it) }.getOrNull() } }
    private val icons: List<android.graphics.drawable.Drawable> = run {
        val hidden = a.store.strings("hidden") + backup.drawer.hidden
        // In the drawer's own order (drawerList), with the imported names: never a second copy of the rule.
        val launches = a.launches()
        val ranks = drawerRanks(groups, "", a.store.strings("drawerOrder").toList())
        val facts =
            a.repo.apps.values.associate {
                it.key to
                    SortKey(
                        backup.drawer.labels[it.key] ?: a.repo.label(it),
                        it.info.firstInstallTime,
                        launches.optInt(it.key),
                        ranks[it.key] ?: Int.MAX_VALUE,
                    )
            }
        val apps = a.repo.apps.values.filter { it.key !in hidden }.map { it to facts.getValue(it.key) }
        val folders =
            groups
                .filter { it.type == GroupType.FOLDER }
                .map { g ->
                    g to
                        folderSortKey(
                            g.name,
                            g.apps.filter { it !in hidden }.mapNotNull { facts[it] },
                            ranks[folderOrderKey(g.name)] ?: Int.MAX_VALUE,
                        )
                }
        drawerList<Any>(apps, folders, a.looks.drawerOrdering()).take(cols * 12).map {
            when (it) {
                is Group -> a.groupIcon(it.apps)
                else -> a.repo.icon(it as App).let { d -> d.constantState?.newDrawable(resources)?.mutate() ?: d }
            }
        }
    }
    private val opacity = (settings["drawerAlpha"] ?: a.looks.str("drawerAlpha")).toIntOrNull() ?: 100
    private var p = if (ValueAnimator.areAnimatorsEnabled()) 0f else 1f
    private val frame =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = EDGE
            strokeWidth = dp
        }
    private val glass =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(10 + 40 * opacity / 100, 255, 255, 255)
        }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pad = 10 * dp

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = (widthDp * dp).toInt()
        val height =
            when (MeasureSpec.getMode(h)) {
                MeasureSpec.EXACTLY -> MeasureSpec.getSize(h)
                MeasureSpec.AT_MOST ->
                    minOf(suggestedMinimumHeight.coerceAtLeast((widthDp * 1.6f * dp).toInt()), MeasureSpec.getSize(h))
                else -> suggestedMinimumHeight.coerceAtLeast((widthDp * 1.6f * dp).toInt())
            }
        setMeasuredDimension(width, height)
    }

    private var anim: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (p == 1f || anim?.isRunning == true) return
        anim =
            ValueAnimator.ofFloat(0f, 1f)
                .apply {
                    duration = 600
                    startDelay = 380
                    addUpdateListener {
                        p = it.animatedValue as Float
                        invalidate()
                    }
                }
                .also { it.start() }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val r = 24 * dp
        c.drawRoundRect(dp / 2, dp / 2, width - dp / 2, height - dp / 2, r, r, glass)
        c.drawRoundRect(dp / 2, dp / 2, width - dp / 2, height - dp / 2, r, r, frame)
        val k = (255 * p).toInt()
        fill.color = 0xD6D3CC.toInt() or 0xFF000000.toInt()
        fill.alpha = k
        c.drawRoundRect(
            pad + 4 * dp,
            pad + 8 * dp,
            width - pad - 4 * dp,
            pad + 18 * dp,
            5 * dp,
            5 * dp,
            fill,
        ) // search bar
        val chipW = (width - 2 * pad - 8 * dp - 2 * 4 * dp) / 3
        tabColors.take(3).forEachIndexed { i, color -> // All apps, then the first tabs
            fill.color = color ?: if (i == 0) WARM_WHITE else EDGE
            fill.alpha = k
            val left = pad + 4 * dp + i * (chipW + 4 * dp)
            c.drawRoundRect(left, pad + 23 * dp, left + chipW, pad + 30 * dp, 4 * dp, 4 * dp, fill)
        }
        val safeCols = cols.coerceAtLeast(1)
        val cell = (width - 2 * pad) / safeCols
        if (cell <= 0f) return
        val top = pad + 36 * dp
        val rows = maxOf(0, ((height - top - pad) / cell).toInt())
        icons.take(rows * safeCols).forEachIndexed { i, d ->
            val s = cell * 0.7f
            val cx = pad + (i % safeCols + 0.5f) * cell
            val cy = top + (i / safeCols + 0.5f) * cell
            // Drawn at its own size and scaled: a folder tile's layers have fixed sizes and wouldn't shrink with its
            // bounds.
            val n = (d.intrinsicWidth.takeIf { it > 0 } ?: s.toInt()).coerceAtLeast(1)
            c.save()
            c.translate(cx - s / 2, cy - s / 2)
            c.scale(s / n, s / n)
            d.setBounds(0, 0, n, n)
            d.alpha = k
            d.draw(c)
            c.restore()
        }
    }
}
