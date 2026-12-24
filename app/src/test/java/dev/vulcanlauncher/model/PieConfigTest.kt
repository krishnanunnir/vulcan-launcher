package dev.vulcanlauncher.model

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PieConfigTest {
    @Test
    fun encodeAndDecodeRoundTripAndClampCorruptInput() {
        val original = PieConfig(slotCount = 8, slots = listOf("app:a/A/0", "search", "", "torch"))
        val decoded = decodePieConfig(encodePieConfig(original))
        assertEquals(8, decoded.slotCount)
        assertEquals(listOf("app:a/A/0", "search", "", "torch", "", "", "", ""), decoded.slots)

        // Malformed or invalid slot counts safely normalize.
        assertEquals(PieConfig(), decodePieConfig(null))
        assertEquals(PieConfig(), decodePieConfig("{broken"))
        assertEquals(4, decodePieConfig("""{"slots":2,"items":["search"]}""").slotCount)
        assertEquals(8, decodePieConfig("""{"slots":99,"items":["search"]}""").slotCount)
        assertEquals(6, decodePieConfig("""{"slots":6,"items":[123,null,"torch"]}""").slots.size)
        assertEquals("", decodePieConfig("""{"slots":6,"items":[123,null,"torch"]}""").slots[0])
        assertEquals("torch", decodePieConfig("""{"slots":6,"items":[123,null,"torch"]}""").slots[2])
    }

    @Test
    fun resolvesEmptySlotsFromFrequentAppsWithoutDuplicates() {
        val cfg = PieConfig(slotCount = 4, slots = listOf("app:b/B/0", "", "search", ""))
        val resolved = resolvePieSlots(cfg, listOf("a/A/0", "b/B/0", "c/C/0", "d/D/0"))
        assertEquals(listOf("app:b/B/0", "app:a/A/0", "search", "app:c/C/0"), resolved)
    }

    @Test
    fun clampsPieCenterWithinViewportAndInsets() {
        val (x1, y1) =
            pieCenter(
                touchX = 10f,
                touchY = 20f,
                width = 1080f,
                height = 2400f,
                outerRadius = 200f,
                margin = 20f,
                topInset = 80f,
                bottomInset = 120f,
            )
        assertEquals(220f, x1, 0.01f)
        assertEquals(300f, y1, 0.01f)

        val (x2, y2) =
            pieCenter(
                touchX = 1070f,
                touchY = 2390f,
                width = 1080f,
                height = 2400f,
                outerRadius = 200f,
                margin = 20f,
                topInset = 80f,
                bottomInset = 120f,
            )
        assertEquals(860f, x2, 0.01f)
        assertEquals(2060f, y2, 0.01f)
    }

    @Test
    fun placesSlotZeroAtTwelveOClockAndHitsEverySector() {
        val (x0, y0) = pieSlotCenter(500f, 500f, 100f, index = 0, count = 4)
        assertEquals(500f, x0, 0.01f)
        assertEquals(400f, y0, 0.01f)

        for (count in PIE_SLOT_COUNTS) {
            // Center deadzone returns -1
            assertEquals(-1, pieHitSlot(0f, 0f, deadzoneRadius = 30f, maxRadius = 150f, count = count))
            assertEquals(-1, pieHitSlot(10f, -10f, deadzoneRadius = 30f, maxRadius = 150f, count = count))
            // Past outer radius returns -1
            assertEquals(-1, pieHitSlot(0f, -200f, deadzoneRadius = 30f, maxRadius = 150f, count = count))
            // Every slot center maps cleanly back to its own index
            for (i in 0 until count) {
                val (sx, sy) = pieSlotCenter(0f, 0f, 90f, i, count)
                assertTrue(hypot(sx, sy) in 89f..91f)
                assertEquals(i, pieHitSlot(sx, sy, deadzoneRadius = 30f, maxRadius = 150f, count = count))
            }
        }
    }
}
