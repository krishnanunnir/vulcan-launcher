package dev.vulcanlauncher.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * Snapshot Mode offscreen renderer for offline HTML/CSS/SVG/JS Vulcan Cards.
 *
 * Keeps Home screen 120fps and lightweight by:
 * 1. Caching rendered bitmaps in memory (8 MB LRU) and `cacheDir/card-snaps/` on disk (0 ms cold start).
 * 2. Using a single lazy offscreen [WebView] with `LAYER_TYPE_SOFTWARE` (deterministic `draw(canvas)`), strict offline
 *    sandboxing (`blockNetworkLoads`, `allowFileAccess = false`, empty subresource interceptor, no JS interface), and
 *    auto-destroying the [WebView] after 8 s idle so Chromium never stays resident in RAM.
 */
object WebCardRenderer {
    private const val MAX_DIM_PX = 1200
    private const val RENDER_TIMEOUT_MS = 900L
    private const val IDLE_TEARDOWN_MS = 8_000L
    private const val MAX_DISK_FILES = 48

    private val main = Handler(Looper.getMainLooper())
    private val diskPool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "vulcan-card-snap").apply { isDaemon = true }
    }

    private val memCache =
        object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
        }

    private data class Job(
        val key: String,
        val html: String,
        val widthPx: Int,
        val heightPx: Int,
        val onReady: (Bitmap?) -> Unit,
    )

    private val queue = ArrayDeque<Job>()
    private val pendingCallbacks = HashMap<String, MutableList<(Bitmap?) -> Unit>>()
    private var active: Job? = null
    private var activeSeq = 0
    private var webView: WebView? = null
    private var teardownRunnable: Runnable? = null

    fun cacheKey(instanceKey: String, widthPx: Int, heightPx: Int, stateHash: String): String =
        "${instanceKey.replace(Regex("[^a-zA-Z0-9_-]"), "_")}_${widthPx}x${heightPx}_$stateHash"

    /** Instant synchronous lookup (memory first, then disk fallback if already rendered in an earlier session). */
    fun getCached(context: Context, key: String): Bitmap? {
        memCache.get(key)?.let { if (!it.isRecycled) return it }
        val file = snapFile(context.applicationContext, key)
        if (!file.isFile) return null
        val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull() ?: return null
        memCache.put(key, bmp)
        return bmp
    }

    /** Returns the most recent disk snapshot for [instancePrefix] so cold start never flashes blank while updating. */
    fun getStaleFallback(context: Context, instanceKey: String, widthPx: Int, heightPx: Int): Bitmap? {
        val prefix = "${instanceKey.replace(Regex("[^a-zA-Z0-9_-]"), "_")}_${widthPx}x${heightPx}_"
        // Check memory cache first.
        for ((k, bmp) in memCache.snapshot()) {
            if (k.startsWith(prefix) && !bmp.isRecycled) return bmp
        }
        val dir = File(context.applicationContext.cacheDir, "card-snaps")
        val latest =
            dir.listFiles { f -> f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".png") }
                ?.maxByOrNull { it.lastModified() } ?: return null
        return runCatching { BitmapFactory.decodeFile(latest.absolutePath) }
            .getOrNull()
            ?.also {
                memCache.put(latest.name.removeSuffix(".png"), it)
            }
    }

    /** Enqueues an offscreen snapshot render; invokes [onReady] on the main thread when the bitmap is ready. */
    fun render(
        context: Context,
        key: String,
        html: String,
        widthPx: Int,
        heightPx: Int,
        onReady: (Bitmap?) -> Unit,
    ) {
        val app = context.applicationContext
        val w = widthPx.coerceIn(64, MAX_DIM_PX)
        val h = heightPx.coerceIn(48, MAX_DIM_PX)
        getCached(app, key)?.let {
            onReady(it)
            return
        }
        main.post {
            getCached(app, key)?.let {
                onReady(it)
                return@post
            }
            val list = pendingCallbacks[key]
            if (list != null) {
                list += onReady
                return@post
            }
            pendingCallbacks[key] = mutableListOf(onReady)
            queue.addLast(Job(key, html, w, h, onReady))
            if (active == null) drainNext(app)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebView(app: Context): WebView? {
        webView?.let {
            return it
        }
        return runCatching {
            WebView(app).apply {
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                setBackgroundColor(Color.TRANSPARENT)
                isHorizontalScrollBarEnabled = false
                isVerticalScrollBarEnabled = false
                settings.apply {
                    javaScriptEnabled = true
                    blockNetworkLoads = true
                    blockNetworkImage = true
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = false
                    databaseEnabled = false
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    useWideViewPort = false
                    loadWithOverviewMode = false
                    mediaPlaybackRequiresUserGesture = true
                    setSupportZoom(false)
                }
            }
        }
            .getOrNull()
            ?.also { webView = it }
    }

    private fun drainNext(app: Context) {
        teardownRunnable?.let(main::removeCallbacks)
        teardownRunnable = null
        val job = queue.removeFirstOrNull()
        if (job == null) {
            active = null
            scheduleTeardown()
            return
        }
        active = job
        val seq = ++activeSeq
        val wv = ensureWebView(app)
        if (wv == null) {
            finishJob(app, job, seq, null)
            return
        }
        wv.measure(
            View.MeasureSpec.makeMeasureSpec(job.widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(job.heightPx, View.MeasureSpec.EXACTLY),
        )
        wv.layout(0, 0, job.widthPx, job.heightPx)

        val timeout = Runnable {
            if (activeSeq == seq) {
                runCatching { wv.stopLoading() }
                finishJob(app, job, seq, captureBitmap(wv, job.widthPx, job.heightPx))
            }
        }
        main.postDelayed(timeout, RENDER_TIMEOUT_MS)

        wv.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (activeSeq != seq || view == null) return
                    // Wait two animation frames so inline JS + SVG DOM mutations settle before capturing pixels.
                    view.evaluateJavascript(
                        "(function(){requestAnimationFrame(function(){requestAnimationFrame(function(){});});return 'ok';})()",
                    ) {
                        if (activeSeq != seq) return@evaluateJavascript
                        main.postDelayed(
                            {
                                if (activeSeq != seq) return@postDelayed
                                main.removeCallbacks(timeout)
                                finishJob(app, job, seq, captureBitmap(view, job.widthPx, job.heightPx))
                            },
                            60L,
                        )
                    }
                }
            }
        wv.loadDataWithBaseURL(null, job.html, "text/html", "utf-8", null)
    }

    private fun captureBitmap(wv: WebView, w: Int, h: Int): Bitmap? = runCatching {
        wv.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
        )
        wv.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        wv.draw(canvas)
        bmp
    }
        .getOrNull()

    private fun finishJob(app: Context, job: Job, seq: Int, bmp: Bitmap?) {
        if (activeSeq != seq) return
        if (bmp != null) {
            memCache.put(job.key, bmp)
            writeDisk(app, job.key, bmp)
        }
        val cbs = pendingCallbacks.remove(job.key).orEmpty()
        for (cb in cbs) runCatching { cb(bmp) }
        drainNext(app)
    }

    private fun scheduleTeardown() {
        teardownRunnable?.let(main::removeCallbacks)
        val r = Runnable {
            if (active == null && queue.isEmpty()) {
                webView?.let { wv ->
                    runCatching {
                        wv.stopLoading()
                        wv.loadUrl("about:blank")
                        wv.destroy()
                    }
                }
                webView = null
            }
        }
        teardownRunnable = r
        main.postDelayed(r, IDLE_TEARDOWN_MS)
    }

    private fun snapFile(app: Context, key: String): File =
        File(File(app.cacheDir, "card-snaps").apply { mkdirs() }, "$key.png")

    private fun writeDisk(app: Context, key: String, bmp: Bitmap) {
        diskPool.execute {
            runCatching {
                val dir = File(app.cacheDir, "card-snaps").apply { mkdirs() }
                val tmp = File(dir, "$key.tmp")
                FileOutputStream(tmp).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 95, out) }
                tmp.renameTo(File(dir, "$key.png"))
                // Evict oldest files beyond cap so cacheDir stays tiny.
                val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".png") } ?: return@execute
                if (files.size > MAX_DISK_FILES) {
                    files.sortedBy { it.lastModified() }.take(files.size - MAX_DISK_FILES).forEach { it.delete() }
                }
            }
        }
    }
}
