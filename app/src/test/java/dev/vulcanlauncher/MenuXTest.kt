package dev.vulcanlauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class MenuXTest {
    @Test fun leftEdgeWhenItFits() = assertEquals(40, menuX(40, 180, 560, 1080, 20))

    @Test fun rightEdgeWhenLeftRunsOff() = assertEquals(1040 - 560, menuX(900, 1040, 560, 1080, 20))

    @Test fun keptOnScreen() = assertEquals(20, menuX(0, 100, 560, 1080, 20))

    @Test fun widerThanScreen() = assertEquals(20, menuX(300, 400, 2000, 1080, 20))

    @Test fun aboveWhenItFits() = assertEquals(1000 - 20 - 400 to 400, menuY(1000, 1100, 400, 100, 2300, 20))

    @Test fun belowWhenOnlyBelowFits() = assertEquals(320 to 400, menuY(200, 300, 400, 100, 2300, 20))

    // The search bar with the keyboard up: no room either side, so the menu scrolls above it rather than covering it.
    @Test fun cutToTheRoomierSide() = assertEquals(100 to 880, menuY(1000, 1150, 1300, 100, 1500, 20))

    @Test fun fullHeightAnchorCentersInBounds() = assertEquals(950 to 500, menuY(100, 2300, 500, 100, 2300, 20))

    @Test fun neverNegative() = assertEquals(100 to 0, menuY(100, 100, 500, 100, 100, 20))
}

class SpringScaleTest {
    @Test fun roomyKeepsDefault() = assertEquals(SPRING_SCALE, springScale(1000, 100f, 1500f), 0f)

    @Test fun tallPageShrinksToFit() = assertEquals(0.7f, springScale(2000, 100f, 1500f), 1e-6f)

    @Test fun neverBelowHalf() = assertEquals(0.5f, springScale(2000, 100f, 200f), 0f)

    @Test fun unmeasured() = assertEquals(SPRING_SCALE, springScale(0, 100f, 200f), 0f)
}
