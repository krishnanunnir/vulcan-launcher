package dev.vulcanlauncher.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How a paused space's apps draw (#336, #337): a paused (or suspended) app greys out, and a greyed face is only reused
 * for the exact icon it was made from, so a re-bind keeps the icon's identity and its shadow and colour stay cached.
 */
class GreyedFaceTest {
    @Test
    fun aPausedSpaceGreysOut() {
        assertTrue(iconGreyed(SpaceState.OFF, suspended = false))
        assertFalse(iconGreyed(SpaceState.ON, suspended = false))
        // A space switching on, its storage not open yet, is not paused: its apps draw as usual, not greyed.
        assertFalse(iconGreyed(SpaceState.CHANGING, suspended = false))
    }

    @Test
    fun aSuspendedAppGreysOutInAnyState() {
        assertTrue(iconGreyed(SpaceState.ON, suspended = true))
        assertTrue(iconGreyed(SpaceState.CHANGING, suspended = true))
        assertTrue(iconGreyed(SpaceState.OFF, suspended = true))
    }

    @Test
    fun aGreyedFaceIsReusedOnlyForTheSameIcon() {
        val icon = Any()
        val face = Any()
        assertTrue(greyedFaceReusable(icon, icon))
        // A restyle, a night switch or a fresh decode hands out another drawable: the face made for the old one goes.
        assertFalse(greyedFaceReusable(face, icon))
        // Equal-looking drawables that aren't the same instance are different icons all the same.
        assertFalse(greyedFaceReusable(String(charArrayOf('a')), String(charArrayOf('a'))))
        assertFalse(greyedFaceReusable(null, icon))
        assertFalse(greyedFaceReusable(icon, null))
    }
}
