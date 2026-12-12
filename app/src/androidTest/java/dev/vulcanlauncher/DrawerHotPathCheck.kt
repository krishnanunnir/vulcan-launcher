package dev.vulcanlauncher

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import dev.vulcanlauncher.drawer.Drawer
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType

/** Bind a cold drawer folder and verify both the immediate and deferred results without timing the UI thread. */
internal fun DeviceCheck.drawerHotPathCheck(a: MainActivity) {
    val log = StringBuilder()
    var passed = true
    lateinit var view: IconView
    lateinit var placeholder: Any
    runOnMainSync {
        val drawer = a.drawer
        drawer.refresh()
        val lists = field(drawer, "cachedLists")
        drawer.closed()
        drawer.refresh()
        val reused = lists != null && lists === field(drawer, "cachedLists")
        log.append("drawer reuse=$reused\n")
        if (!reused) passed = false
        val keys = a.repo.apps.keys.take(6)
        val group = Group("Cold", GroupType.FOLDER, keys)
        val bind = Drawer::class.java.declaredMethods.single { it.name == "entryView" }.apply { isAccessible = true }
        // A cold worker needs the repo lock to publish. A synchronous decode would re-enter it on this thread.
        synchronized(a.repo) {
            a.repo.evictAllIcons()
            view =
                bind.invoke(drawer, Drawer.Entry.FolderE(group), null, field(drawer, "iconStyle"), null, false)
                    as IconView
            placeholder = field(drawer, "placeholder")!!
            val slots = field(view.image.icon, "icons") as List<*>
            val cold = slots.isNotEmpty() && slots.all { it === placeholder }
            log.append("cold slots=${slots.size} deferred=$cold\n")
            if (!cold) passed = false
        }
    }
    var loaded = false
    val end = SystemClock.uptimeMillis() + 5000
    while (!loaded && SystemClock.uptimeMillis() < end) {
        SystemClock.sleep(50)
        runOnMainSync { loaded = (field(view.image.icon, "icons") as List<*>).none { it === placeholder } }
    }
    log.append("previews loaded=$loaded\n")
    finish(
        if (passed && loaded) Activity.RESULT_OK else Activity.RESULT_CANCELED,
        Bundle().apply { putString("stream", log.toString()) },
    )
}
