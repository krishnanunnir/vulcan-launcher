package dev.vulcanlauncher

import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.icons.ALLOY_PKG
import dev.vulcanlauncher.icons.IconPack
import dev.vulcanlauncher.icons.flatIcon
import dev.vulcanlauncher.icons.loadIconPack
import dev.vulcanlauncher.ui.iconButton
import dev.vulcanlauncher.ui.padForInsets
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded

/**
 * A full-screen grid of a pack's icons under a search bar. Icons load off the main thread, so scrolling stays smooth.
 */
class IconGridActivity : VulcanActivity() {
    override val home
        get() = checkNotNull(MainActivity.running?.get())

    /** It opens no other app's screen for an answer, so none is ever open. */
    override val handOffs = dev.vulcanlauncher.home.HandOffs(read = { null }, write = {}, ended = { _, _, _ -> })

    private val loader =
        java.util.concurrent
            .ThreadPoolExecutor(
                1,
                1,
                5L,
                java.util.concurrent.TimeUnit.SECONDS,
                java.util.concurrent.LinkedBlockingQueue(),
            ) { r ->
                Thread(r, "vulcan-icongrid").apply { isDaemon = true }
            }
            .apply { allowCoreThreadTimeOut(true) }
    /** Who asked for this pick; a later grid has its own token so an old finishing grid never clears it. */
    private var picked: ((String) -> Unit)? = null
    private var pickToken: Long = 0L
    private var userLeft = false
    private var filterText = ""

    override fun onResume() {
        super.onResume()
        userLeft = false
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        userLeft = true
    }

    override fun onStop() {
        super.onStop()
        if (userLeft && !isChangingConfigurations) finish()
    }

    override fun onSaveInstanceState(outState: android.os.Bundle) {
        outState.putString("filter", filterText)
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(state: android.os.Bundle?) {
        super.onCreate(state)
        val h = MainActivity.running?.get()
        val pkg = intent.getStringExtra("pack").orEmpty()
        pickToken = intent.getLongExtra("pickToken", 0L)
        picked = if (pickToken == activeToken) onPicked else null
        // Brought back alone after the process died: nobody is waiting for the pick.
        if (h == null || h.isDestroyed || picked == null) {
            finish()
            return
        }
        store = h.store
        looks = h.looks
        applyOrientation()
        recolor()
        val savedFilter = state?.getString("filter") ?: filterText
        val token = pickToken
        root = android.widget.FrameLayout(this)
        setContentView(root)
        loader.execute {
            val app = applicationContext
            val pack = loadIconPack(app, pkg)
            if (pack == null) {
                runOnUiThread { if (!isDestroyed && !isFinishing) finish() }
                return@execute
            }
            val all = runCatching {
                pack.names
            }
                .getOrDefault(emptyList())
                .filter { name ->
                    if (pkg == ALLOY_PKG) true
                    else
                        pack.res.getIdentifier(name, "drawable", pack.pkg) != 0 ||
                            pack.res.getIdentifier(name, "mipmap", pack.pkg) != 0
                }
            runOnUiThread {
                if (isDestroyed || isFinishing || pickToken != token) return@runOnUiThread
                buildGrid(pkg, pack, all, savedFilter)
            }
        }
    }

    private fun buildGrid(pkg: String, pack: IconPack, all: List<String>, savedFilter: String) {
        var shown = all
        val cell = (72 * dp).toInt()
        val pad = (10 * dp).toInt()
        // ponytail: ~150 icons kept (a few screens' worth, ~10 MB drawn at cell size); a pack's thousands are redrawn
        // as they scroll back in.
        val cache = android.util.LruCache<String, Drawable>(150)
        var adapter: BaseAdapter? = null
        val adapterImpl =
            object : BaseAdapter() {
                override fun getCount() = shown.size

                override fun getItem(p: Int) = shown[p]

                override fun getItemId(p: Int) = p.toLong()

                override fun getView(p: Int, convert: View?, parent: ViewGroup) =
                    ((convert as? ImageView)
                            ?: ImageView(this@IconGridActivity).apply {
                                layoutParams = android.widget.AbsListView.LayoutParams(-1, cell)
                                setPadding(pad, pad, pad, pad)
                                background = pressable(null, 16 * dp)
                            })
                        .apply {
                            val n = shown[p]
                            tag = n
                            contentDescription = n
                            setImageDrawable(cache.get(n))
                            if (cache.get(n) == null)
                                loader.execute {
                                    if (isDestroyed || isFinishing || tag != n) return@execute
                                    val d = runCatching {
                                        pack.drawable(n)?.let {
                                            flatIcon(applicationContext, it, cell - 2 * pad)
                                        }
                                    }
                                        .getOrNull()
                                    if (d == null) {
                                        // A missing drawable is removed rather than left as a blank cell forever.
                                        runOnUiThread {
                                            if (!isDestroyed && !isFinishing && n in shown) {
                                                shown = shown.filter { it != n }
                                                adapter?.notifyDataSetChanged()
                                            }
                                        }
                                        return@execute
                                    }
                                    cache.put(n, d)
                                    post { if (tag == n) setImageDrawable(d) }
                                }
                        }
            }
        adapter = adapterImpl
        val grid =
            GridView(this).apply {
                numColumns = GridView.AUTO_FIT
                columnWidth = cell
                this.adapter = adapterImpl
                val pad = (12 * dp).toInt()
                setPadding(pad, 0, pad, pad)
                clipToPadding = false
                setOnItemClickListener { _, _, p, _ ->
                    picked?.invoke("pack:$pkg:${shown[p]}")
                    finish()
                }
            }
        val filter =
            EditText(this).apply {
                hint = resources.getQuantityString(R.plurals.filter_icons, all.size, all.size)
                setSingleLine()
                textSize = 16f
                setTextColor(m3.onSurface)
                setHintTextColor(m3.onSurfaceVariant)
                background = null
                addTextChangedListener(
                    object : TextWatcher {
                        override fun afterTextChanged(s: Editable?) {
                            filterText = s?.toString().orEmpty()
                            shown = all.filter { it.contains(filterText, true) }
                            adapterImpl.notifyDataSetChanged()
                        }

                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    },
                )
            }
        if (savedFilter.isNotEmpty()) {
            filter.setText(savedFilter)
            filter.setSelection(filter.text.length)
        }
        val panel =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(m3.surface)
                // M3 search bar: back, then the filter.
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        background = rounded(m3.surfaceHighest, 28 * dp)
                        setPaddingRelative((4 * dp).toInt(), 0, (16 * dp).toInt(), 0)
                        addView(iconButton("back", getString(R.string.back), m3.onSurface) { finish() })
                        addView(filter, LinearLayout.LayoutParams(0, -1, 1f))
                    },
                    LinearLayout.LayoutParams(-1, (56 * dp).toInt()).apply {
                        setMargins((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
                    },
                )
                addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
                padForInsets()
            }
        root = android.widget.FrameLayout(this).apply { addView(panel) }
        setContentView(root)
        bars()
    }

    override fun onDestroy() {
        loader.shutdownNow()
        if (isFinishing && pickToken != 0L && activeToken == pickToken) onPicked = null
        super.onDestroy()
    }

    companion object {
        /** The waiting pick, handed over in memory: a result can't cross to another task. */
        var onPicked: ((String) -> Unit)? = null
        private var nextToken = 0L
        var activeToken = 0L
            private set

        fun setPick(cb: (String) -> Unit): Long {
            val token = ++nextToken
            activeToken = token
            onPicked = cb
            return token
        }
    }
}
