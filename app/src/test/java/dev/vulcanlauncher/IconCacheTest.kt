package dev.vulcanlauncher

import dev.vulcanlauncher.model.iconCacheCapacity
import org.junit.Assert.assertEquals
import org.junit.Test

class IconCacheTest {
    @Test
    fun capacityScalesWithTheHeapAndStaysBounded() {
        assertEquals(36, iconCacheCapacity(64L * 1024 * 1024)) // a forty-eighth is ~1.3 MB: floored
        assertEquals(37, iconCacheCapacity(256L * 1024 * 1024)) // ~5.3 MB of icons at ~144 kB each
        assertEquals(64, iconCacheCapacity(512L * 1024 * 1024)) // capped, however large the heap
        assertEquals(64, iconCacheCapacity(4L * 1024 * 1024 * 1024))
    }
}
