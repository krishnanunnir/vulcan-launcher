package dev.vulcanlauncher.icons

import org.junit.Assert.assertEquals
import org.junit.Test

class AlloyIconPackTest {
    @Test
    fun readAlloyMappingsParsesComponentsAndCalendars() {
        val json =
            """
            {
              "calendars": {
                "com.google.android.calendar/com.android.calendar.AllInOneActivity": "themed_icon_calendar_"
              },
              "components": {
                "com.instagram.android/com.instagram.mainactivity.MainActivity": ["instagram", "instagram_alt"],
                "com.empty/com.empty.Main": []
              },
              "rejected": ["bad"]
            }
            """
                .trimIndent()
        val (map, calendars) = readAlloyMappings(json)
        assertEquals(mapOf("com.instagram.android/com.instagram.mainactivity.MainActivity" to "instagram"), map)
        assertEquals(
            mapOf("com.google.android.calendar/com.android.calendar.AllInOneActivity" to "themed_icon_calendar_"),
            calendars,
        )
    }
}
