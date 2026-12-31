package dev.vulcanlauncher.home

import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.os.Message
import android.os.UserHandle
import android.view.ViewGroup
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.model.Item

// Swiping home from an app: the system's recents (Launcher3 Quickstep's FallbackSwipeHandler, from Android 11 QPR1,
// gesture navigation only) puts a "gesture nav contract" on the HOME intent. Answering with the app's icon rectangle
// lets it shrink the app window into that icon; no answer keeps its default animation. The keys are Launcher3's
// GestureNavContract convention, not SDK constants.

private const val CONTRACT = "gesture_nav_contract_v1"
private const val ICON_POSITION = "gesture_nav_contract_icon_position"
private const val CALLBACK = "android.intent.extra.REMOTE_CALLBACK"

/** The app closing to home, and where to answer. */
class CloseContract(val component: ComponentName, val user: UserHandle, val callback: Message)

/** The contract on a HOME intent, taken off it so a recreate doesn't replay it; null when there's none or it's bad. */
@Suppress("DEPRECATION")
fun takeCloseContract(intent: Intent): CloseContract? {
    if (!intent.hasExtra(CONTRACT)) return null
    // Any app in front can send HOME with extras: a bad parcel throws when read.
    val contract = runCatching {
        val b = intent.getBundleExtra(CONTRACT) ?: return@runCatching null
        val component = b.getParcelable<ComponentName>(Intent.EXTRA_COMPONENT_NAME)
        val user = b.getParcelable<UserHandle>(Intent.EXTRA_USER)
        val callback = b.getParcelable<Message>(CALLBACK)
        if (component == null || user == null || callback?.replyTo == null) null
        else CloseContract(component, user, callback)
    }
        .getOrNull()
    intent.removeExtra(CONTRACT)
    return contract
}

/**
 * The icon an app closing to home shrinks into, on the [pages] about to show (the home page, then the dock's, as
 * [Item.page] values): that exact app ([pkg]/[cls] in profile [user]), else any icon of [pkg] there, else a folder
 * there holding one. Excludes widgets, widget slots, and clocks (#88), and prefers unobstructed icons over icons drawn
 * under another item (#89). Null when there's none.
 */
fun closeTarget(items: List<Item>, pkg: String, cls: String, user: Long, pages: List<Int>): Item? {
    val shown = pages.flatMap { p -> items.filter { it.page == p && !it.isBlock } }
    fun ofPkg(i: Item) = i.pkg == pkg && i.user == user && !i.folder && !i.isBlock
    fun pick(candidates: List<Item>) =
        candidates.firstOrNull { ofPkg(it) && it.cls == cls }
            ?: candidates.firstOrNull(::ofPkg)
            ?: candidates.firstOrNull { it.folder && it.children.any(::ofPkg) }
    val (covered, clear) = shown.partition { drawnUnder(items, it) == true }
    return pick(clear) ?: pick(covered)
}

/**
 * Answers [c] once with the screen rectangle of the closing app's icon on the visible home page or dock. No answer when
 * launches don't animate, while the welcome covers home, or when the icon isn't there.
 */
fun MainActivity.answerClose(c: CloseContract) {
    if (welcoming || looks.str("launchAnim") == "none") return
    val pages = listOfNotNull(workspace.current, if (chrome.dockShown) -1 - dock.current else null)
    val item =
        closeTarget(items, c.component.packageName, c.component.className, um.getSerialNumberForUser(c.user), pages)
            ?: return
    val image = (views[item] as? IconView)?.image ?: return
    afterLayout(image) {
        if (!image.isShown) return@afterLayout
        // Where the icon rests, not where it is now: a drawer closing under the swipe still scales home down (Depth),
        // and an offset that ignores transforms skips that.
        val decor = window.decorView as ViewGroup
        val r = Rect(0, 0, image.width, image.height).also { decor.offsetDescendantRectToMyCoords(image, it) }
        val at = IntArray(2).also(decor::getLocationOnScreen)
        val rect = RectF(r).apply { offset(at[0].toFloat(), at[1].toFloat()) }
        val reply =
            Message.obtain().apply {
                copyFrom(c.callback)
                data = Bundle().apply { putParcelable(ICON_POSITION, rect) }
            }
        runCatching { c.callback.replyTo.send(reply) }
    }
}
