package dev.vulcanlauncher.home

import dev.vulcanlauncher.model.Item
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeFeaturesFixTest {
    @Test
    fun folderIndexInFindsExactAndCellMatchedFolder() {
        val app = Item(0, 0, 0, pkg = "com.example.a", cls = "Main")
        val other = Item(0, 2, 0, pkg = "com.example.b", cls = "Main")
        val folder = Item(0, 1, 0, folder = true, label = "Old", children = listOf(app))
        val renamed = folder.copy(label = "New")

        assertEquals(1, folderIndexIn(listOf(other, folder), folder))
        assertEquals(0, folderIndexIn(listOf(renamed, other), folder))
        assertEquals(-1, folderIndexIn(listOf(other), folder))
        assertEquals(-1, folderIndexIn(listOf(other.copy(x = 1)), folder))
    }
}
