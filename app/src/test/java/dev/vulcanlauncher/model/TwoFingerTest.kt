package dev.vulcanlauncher.model

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [twoFingerGesture] on gestures as a hand makes them (#160): the gap drifting, one finger behind, a pinch that
 * travels. Every row is also replayed scaled, with the fingers swapped, upside down and part-way through.
 */
class TwoFingerTest {
    /**
     * Two fingers [gap] apart, on a line at [angle]° (0: side by side, A on the left; 90: A above B), A moving by
     * ([ax], [ay]) and B by ([bx], [by]). All in dp, y down. [steady]: it reads as [want] or as nothing wherever the
     * fingers lift on the way.
     */
    private class Case(
        val name: String,
        val gap: Float,
        val angle: Float,
        val ax: Float,
        val ay: Float,
        val bx: Float,
        val by: Float,
        val want: String?,
        val steady: Boolean,
    )

    private val cases = ArrayList<Case>()

    private fun move(
        name: String,
        gap: Float,
        angle: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        want: String?,
        steady: Boolean = true,
    ) {
        cases += Case(name, gap, angle, ax, ay, bx, by, want, steady)
    }

    private fun rad(deg: Float) = Math.toRadians(deg.toDouble())

    /**
     * Both fingers turn about the point between them by [deg] (positive: clockwise on screen), the gap ending at
     * [endGap], the hand drifting [drift] down.
     */
    private fun turn(
        name: String,
        gap: Float,
        deg: Float,
        want: String?,
        endGap: Float = gap,
        drift: Float = 0f,
        steady: Boolean = true,
    ) {
        val x = (endGap / 2 * cos(rad(deg))).toFloat()
        val y = (endGap / 2 * sin(rad(deg))).toFloat()
        move(name, gap, 0f, gap / 2 - x, -y + drift, x - gap / 2, y + drift, want, steady)
    }

    /** Finger A stays; B turns about it by [deg]. */
    private fun pivot(name: String, gap: Float, deg: Float, want: String?) =
        move(name, gap, 0f, 0f, 0f, (gap * cos(rad(deg))).toFloat() - gap, (gap * sin(rad(deg))).toFloat(), want)

    init {
        // --- Swipes ---
        for (gap in listOf(50f, 90f, 160f, 300f)) move("up, gap $gap", gap, 0f, 0f, -200f, 0f, -200f, "swipeUp2")
        move("down, gap 90", 90f, 0f, 0f, 200f, 0f, 200f, "swipeDown2")
        move("#160: gap 46 closing to 30 over 190 up", 46f, 0f, 8f, -190f, -8f, -190f, "swipeUp2")
        move("gap 60 closing 40%", 60f, 0f, 12f, -150f, -12f, -150f, "swipeUp2")
        move("gap 100 closing 40%", 100f, 0f, 20f, -150f, -20f, -150f, "swipeUp2")
        move("gap 100 closing 50%", 100f, 0f, 25f, -150f, -25f, -150f, "swipeUp2")
        move("gap 300 closing 35% over 120", 300f, 0f, 52f, -120f, -52f, -120f, "swipeUp2")
        move("gap 80 spreading 60%, down", 80f, 0f, -24f, 180f, 24f, 180f, "swipeDown2")
        move("uneven, 100 against 60", 90f, 0f, 0f, -100f, 0f, -60f, "swipeUp2")
        move("side by side, one finger 60 behind", 80f, 0f, 0f, -200f, 0f, -260f, "swipeUp2")
        move("one above the other, the gap closing 150 to 90", 150f, 90f, 0f, -200f, 0f, -260f, "swipeUp2")
        move("tilted line, closing", 90f, 25f, 10f, -160f, -14f, -190f, "swipeUp2")
        move("30 degrees off vertical", 90f, 0f, 100f, -175f, 85f, -165f, "swipeUp2")
        move("a 40 dp flick", 70f, 0f, 8f, -40f, -7f, -42f, "swipeUp2")
        move("down, curling in 45%", 110f, 10f, 22f, 170f, -26f, 200f, "swipeDown2")
        move("fingers together, 110 against 60", 35f, 0f, 0f, -110f, 0f, -60f, "swipeUp2")
        // The limit: one finger moving more than twice the other is no swipe. At a small gap it turns the pair, as
        // it did before.
        move("uneven, 100 against 52", 50f, 0f, 0f, -100f, 0f, -52f, "swipeUp2")
        move("uneven past 2:1, 100 against 45", 50f, 0f, 0f, -100f, 0f, -45f, "rotateCw")

        // --- Pinches ---
        move("pinch in, 250 to 100", 250f, 0f, 75f, 0f, -75f, 0f, "pinchIn")
        move("pinch out, 80 to 200", 80f, 0f, -60f, 0f, 60f, 0f, "pinchOut")
        move("pinch in, one finger still, on a diagonal", 220f, -50f, 0f, 0f, -80f, 95f, "pinchIn")
        move("pinch out, one finger still, one above the other", 90f, 90f, 0f, 0f, 0f, 120f, "pinchOut")
        move("pinch in, the hand drifting 40 up", 250f, 0f, 75f, -40f, -75f, -40f, "pinchIn")
        move("pinch in, the hand drifting 60 down", 250f, 0f, 80f, 60f, -80f, 60f, "pinchIn")
        move("pinch in 250 to 150, drifting 60", 250f, 0f, 50f, -60f, -50f, -60f, "pinchIn")
        move("pinch in 200 to 120, drifting 60", 200f, 0f, 40f, -60f, -40f, -60f, "pinchIn")
        move("pinch out 200 to 300, drifting 50", 200f, 0f, -50f, -50f, 50f, -50f, "pinchOut")
        move("thumb and index on a diagonal", 230f, -45f, 60f, -55f, -55f, 60f, "pinchIn")
        move("one above the other, both moving in", 220f, 90f, 0f, 60f, 0f, -70f, "pinchIn")
        move("pinch out, one finger three times the other", 90f, 0f, -30f, -20f, 90f, -25f, "pinchOut")
        move("one above the other, both down, 120 against 40", 200f, 90f, 0f, 120f, 0f, 40f, "pinchIn")
        move("pinch in ending close and off the line", 150f, 0f, 57.5f, -13f, -57.5f, 13f, "pinchIn")
        turn("pinch in 250 to 100 while turning 40 degrees", 250f, 40f, "pinchIn", endGap = 100f)
        // Too shallow for a pinch, and the fingers moved against each other further than together: nothing.
        move("shallow pinch 250 to 180, drifting 35", 250f, 0f, 35f, -35f, -35f, -35f, null)
        move("shallow spread 250 to 330, drifting 35", 250f, 0f, -40f, -35f, 40f, -35f, null)

        // --- Rotations ---
        turn("45 degrees clockwise", 200f, 45f, "rotateCw")
        turn("45 degrees anticlockwise", 200f, -45f, "rotateCcw")
        turn("90 degrees clockwise", 200f, 90f, "rotateCw")
        pivot("one finger still, clockwise", 180f, 45f, "rotateCw")
        pivot("one finger still, anticlockwise", 180f, -45f, "rotateCcw")
        turn("50 degrees, drifting 30 up", 200f, 50f, "rotateCw", drift = -30f)
        turn("45 degrees, the gap closing 15%", 200f, 45f, "rotateCw", endGap = 170f)
        turn("60 degrees, the gap closing 40%", 200f, 60f, "rotateCw", endGap = 120f)
        turn("36 degrees at a 60 dp gap", 60f, 36f, "rotateCw")
        move("fingers together, 13 dp each way", 36f, 0f, 0f, -13f, 0f, 13f, null)

        // --- Sideways, and nothing ---
        move("jitter", 90f, 0f, 4f, 5f, -3f, 6f, null)
        move("a two-finger tap", 90f, 0f, 0f, 0f, 0f, 0f, null)
        move("sideways", 90f, 0f, 200f, 10f, 200f, 12f, null)
        move("sideways, the gap closing 100 to 60", 100f, 0f, 200f, 0f, 160f, 0f, null)
        move("sideways, the gap spreading 80 to 128", 80f, 0f, 156f, 0f, 204f, 0f, null)
        move("sideways, one above the other, one 60 behind", 100f, 90f, 180f, 0f, 120f, 0f, null)
        move("across more than up, the gap closing", 100f, 0f, 170f, -150f, 130f, -150f, null)
        move("mostly sideways", 90f, 0f, 200f, -120f, 190f, -110f, null)
        move("a 22 dp spread", 50f, 0f, -11f, 0f, 11f, 0f, null)
        move("20 up", 90f, 0f, 0f, -20f, 0f, -22f, null)

        // --- Each threshold, just under and just over ---
        move("31 up", 90f, 0f, 0f, -31f, 0f, -31f, null)
        move("33 up", 90f, 0f, 0f, -33f, 0f, -33f, "swipeUp2")
        move("gap 200 to 142", 200f, 0f, 29f, 0f, -29f, 0f, null)
        move("gap 200 to 138", 200f, 0f, 31f, 0f, -31f, 0f, "pinchIn")
        move("gap 200 to 278", 200f, 0f, -39f, 0f, 39f, 0f, null)
        move("gap 200 to 282", 200f, 0f, -41f, 0f, 41f, 0f, "pinchOut")
        move("gap 80 to 49: 31 dp is no pinch", 80f, 0f, 15.5f, 0f, -15.5f, 0f, null)
        move("gap 80 to 47", 80f, 0f, 16.5f, 0f, -16.5f, 0f, "pinchIn")
        move("gap 60 to 91: 31 dp is no pinch", 60f, 0f, -15.5f, 0f, 15.5f, 0f, null)
        move("gap 60 to 93", 60f, 0f, -16.5f, 0f, 16.5f, 0f, "pinchOut")
        turn("34 degrees", 200f, 34f, null)
        turn("36 degrees", 200f, 36f, "rotateCw")
        turn("36 degrees at a 50 dp gap turns 31 dp", 50f, 36f, null)
        turn("39 degrees at a 50 dp gap", 50f, 39f, "rotateCw")
        move("together 100, apart 96", 300f, 0f, 48f, -100f, -48f, -100f, "swipeUp2")
        move("together 100, apart 110", 300f, 0f, 55f, -100f, -55f, -100f, "pinchIn")
        turn("turning 40 degrees, the gap changing a little more", 200f, 40f, "pinchIn", endGap = 100f)
        // Not [Case.steady]: the fingers run straight to where they end, so three quarters of the way the pair has
        // turned 28° with the gap already down a third, which is a pinch.
        turn("turning 40 degrees, the gap changing a little less", 200f, 40f, "rotateCw", endGap = 108f, steady = false)
    }

    /**
     * [c] as the classifier sees it: [part] of the way through, in px at [scale], optionally with the fingers swapped
     * or the screen upside down.
     */
    private fun run(
        c: Case,
        scale: Float = 1f,
        part: Float = 1f,
        swap: Boolean = false,
        flip: Boolean = false,
    ): String? {
        val rx = c.gap / 2 * cos(rad(c.angle)).toFloat()
        val ry = c.gap / 2 * sin(rad(c.angle)).toFloat()
        val a = floatArrayOf(200 - rx, 400 - ry, 200 - rx + c.ax * part, 400 - ry + c.ay * part)
        val b = floatArrayOf(200 + rx, 400 + ry, 200 + rx + c.bx * part, 400 + ry + c.by * part)
        for (f in listOf(a, b)) for (i in f.indices) {
            if (flip && i % 2 == 1) f[i] = 800 - f[i]
            f[i] *= scale
        }
        val (p, q) = if (swap) b to a else a to b
        return twoFingerGesture(p[0], p[1], q[0], q[1], p[2], p[3], q[2], q[3], TWO_FINGER_MOVE_DP * scale)
    }

    private val flipped =
        mapOf(
            "swipeUp2" to "swipeDown2",
            "swipeDown2" to "swipeUp2",
            "rotateCw" to "rotateCcw",
            "rotateCcw" to "rotateCw",
        )

    @Test
    fun sloppyGestures() {
        val wrong = cases.mapNotNull { c -> run(c).let { if (it == c.want) null else "${c.name}: $it, not ${c.want}" } }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun theAnswerDoesNotDependOnDensityFingerOrderOrDirection() {
        val wrong = ArrayList<String>()
        for (c in cases) {
            for (s in listOf(1.5f, 2.625f)) if (run(c, scale = s) != c.want) wrong += "${c.name} at $s"
            if (run(c, swap = true) != c.want) wrong += "${c.name}, fingers swapped"
            if (run(c, flip = true) != (flipped[c.want] ?: c.want)) wrong += "${c.name}, upside down"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** Lifting early gives the same gesture or none, never another one. */
    @Test
    fun partWayThroughIsTheSameGestureOrNone() {
        val wrong = ArrayList<String>()
        for (c in cases.filter { it.steady }) for (part in listOf(0.25f, 0.5f, 0.75f)) {
            val got = run(c, part = part)
            if (got != null && got != c.want) wrong += "${c.name} at $part: $got"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun idealGestures() {
        val m = 40f
        // fingers 200px apart horizontally, centred at (300, 500)
        assertEquals("pinchIn", twoFingerGesture(200f, 500f, 400f, 500f, 260f, 500f, 340f, 500f, m))
        assertEquals("pinchOut", twoFingerGesture(260f, 500f, 340f, 500f, 150f, 500f, 450f, 500f, m))
        assertEquals("swipeUp2", twoFingerGesture(200f, 500f, 400f, 500f, 200f, 300f, 400f, 300f, m))
        assertEquals("swipeDown2", twoFingerGesture(200f, 500f, 400f, 500f, 200f, 700f, 400f, 700f, m))
        // right finger moves down, left finger up: clockwise on screen
        assertEquals("rotateCw", twoFingerGesture(200f, 500f, 400f, 500f, 220f, 420f, 380f, 580f, m))
        assertEquals("rotateCcw", twoFingerGesture(200f, 500f, 400f, 500f, 220f, 580f, 380f, 420f, m))
        assertNull(twoFingerGesture(200f, 500f, 400f, 500f, 205f, 505f, 405f, 505f, m))
    }
}
