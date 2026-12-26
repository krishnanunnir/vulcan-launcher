package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    @Test
    fun searchKeepsTheDrawersOrderBetweenEqualMatches() {
        // Given in the drawer's order (here Z–A): the best match first, then equal matches as the drawer has them.
        val drawer = listOf("Maps Go", "Maps", "Gmail", "Google Maps")
        assertEquals(
            listOf("Maps Go", "Maps", "Google Maps"),
            searchOrderNormalized(drawer, ::searchForm, searchForm("maps")),
        )
        assertEquals(
            listOf("Maps", "Maps Go", "Google Maps"),
            searchOrderNormalized(drawer.reversed(), ::searchForm, searchForm("maps")),
        )
        assertEquals(emptyList<String>(), searchOrderNormalized(drawer, ::searchForm, searchForm("zzz")))
        // Launch-count tie-breaker ranks frequently used apps first inside the same tier, never jumping tiers.
        val counts = mapOf("Maps Go" to 2, "Maps" to 10, "Google Maps" to 50)
        assertEquals(
            listOf("Maps", "Maps Go", "Google Maps"),
            searchOrderNormalized(drawer, ::searchForm, searchForm("maps")) { counts[it] ?: 0 },
        )
    }

    @Test
    fun searchFindsFoldersBeforeTabsAndNeedsAWordMatch() {
        val groups =
            listOf(
                Group("Games tab", GroupType.TAB, emptyList()),
                Group("Games", GroupType.FOLDER, emptyList()),
                Group("Endgames", GroupType.FOLDER, emptyList()),
            )
        // "Endgames" only holds "games" inside a word: too weak a match to list a whole folder.
        assertEquals(listOf("Games", "Games tab"), searchGroups(groups, "games").map { it.name })
    }

    @Test
    fun searchFindsHomeFoldersInPageOrderDockLast() {
        val items =
            listOf(
                Item(-1, 0, 0, folder = true, label = "Photos dock"),
                Item(1, 0, 0, folder = true, label = "Photos & video"),
                Item(0, 3, 2, folder = true, label = "Photos"),
                Item(0, 0, 0, pkg = "photos", label = "Photos"),
                Item(0, 1, 0, folder = true, label = "Telephoto"),
            )
        assertEquals(
            listOf("Photos", "Photos & video", "Photos dock"),
            searchHomeFolders(items, "pho").map { it.label },
        )
        assertEquals(emptyList<Item>(), searchHomeFolders(items, " "))
    }

    @Test
    fun matching() {
        assertEquals(5, matchScore("Google Maps", "goo"))
        assertEquals(4, matchScore("Google Maps", "map"))
        assertEquals(3, matchScore("Google Maps", "ogl"))
        assertEquals(2, matchScore("Google Maps", "gm"))
        assertEquals(2, matchScore("Google Maps", "gma")) // multi-char acronym run across words
        assertEquals(2, matchScore("Pro Launcher", "pla"))
        assertEquals(2, matchScore("YouTube Music", "ymu"))
        assertEquals(1, matchScore("WhatsApp", "whtsapp")) // a letter missed
        assertEquals(1, matchScore("WhatsApp", "wahtsapp")) // two letters swapped
        assertEquals(1, matchScore("Spotify", "spotfy"))
        assertEquals(5, matchScore("Wi-Fi", "wifi"))
        assertEquals(5, matchScore("Café", "cafe"))
        assertEquals(0, matchScore("Camera", "xyzw"))
        assertEquals(0, matchScore("Camera", "cmr")) // too short to guess at
        assertEquals(5, matchScore("Google Maps", "google m")) // multi-word prefix
        assertEquals(3, matchScore("My Google Maps", "google m")) // multi-word substring, not single-word prefix
        assertEquals(0, matchScore("Google Maps", "g m")) // initials match only single-token queries
        assertEquals(1, matchScore("WhatsApp", "whats app")) // stray space in one-word app name
        assertEquals(1, matchScore("YouTube", "you tube"))
        assertEquals("\uD801\uDC28", searchForm("\uD801\uDC00")) // supplementary-plane Unicode letter
        // Consecutive spaces and NBSP collapse to a single space so queries still match.
        assertEquals("google maps", searchForm("google  maps"))
        assertEquals("google maps", searchForm("google\u00A0maps"))
        assertEquals(5, matchScore("Google Maps", "google  maps"))
        assertEquals(5, matchScore("Google Maps", "google\u00A0maps"))
        assertTrue(matchScore("Calendar", "cal") > matchScore("Local", "cal"))
    }

    @Test
    fun calculator() {
        assertEquals(7.0, calc("1+2*3")!!, 0.0)
        assertEquals(9.0, calc("(1+2)*3")!!, 0.0)
        assertEquals(512.0, calc("2^3^2")!!, 0.0)
        assertEquals(1.5, calc("3 ÷ 2")!!, 0.0)
        assertEquals(-4.0, calc("-2*2")!!, 0.0)
        assertEquals(30.0, calc("50%*60")!!, 1e-9)
        assertEquals(1.0, calc("7%3")!!, 0.0)
        assertEquals(1.0, calc("(50+50)%")!!, 1e-9)
        assertEquals(1.0, calc("50% + 50%")!!, 1e-9)
        assertEquals(94.8, calc("100 - 20% - 5")!!, 1e-9)
        assertEquals(3.0, calc("+1+2")!!, 0.0)
        assertEquals(2.5, calc("1,5+1")!!, 0.0)
        assertEquals(1500.0, calc("1,000 + 500")!!, 0.0)
        assertEquals(1235.5, calc("1,234.5 + 1")!!, 0.0)
        assertEquals(1235.5, calc("1.234,5 + 1")!!, 0.0)
        assertEquals(500000.0, calc("1,000,000 / 2")!!, 0.0)
        assertEquals(100500.0, calc("1,00,000 + 500")!!, 0.0)
        assertEquals(1.125, calc("0,125 + 1")!!, 1e-9)
        assertNull(calc("(1+2"))
        assertNull(calc("42")) // a number alone isn't a sum
        assertNull(calc("2048 game"))
        assertNull(calc("1/0"))
        assertNull(calc("1+"))
        assertNull(calc("+"))
        assertEquals("0.3333333333", calcText(1 / 3.0))
        assertEquals("12", calcText(12.0))
        assertEquals("0.3", calcText(0.1 + 0.2))
    }

    @Test
    fun commands() {
        assertEquals(Command.Timer(300), command("timer 5m"))
        assertEquals(Command.Timer(300), command("timer 5"))
        assertEquals(Command.Timer(5400), command("Timer 1h 30m"))
        assertEquals(Command.Timer(90), command("timer 90 sec"))
        // A number too long for an Int (a pasted phone number) is no timer, not a crash.
        assertEquals(null, command("timer 3000000000"))
        // A leading minus binds looser than a power.
        assertEquals(-4.0, calc("-2^2")!!, 1e-9)
        assertEquals(-18.0, calc("2*-3^2")!!, 1e-9)
        assertEquals(4.0, calc("(-2)^2")!!, 1e-9)
        assertEquals(0.125, calc("2^-3")!!, 1e-9)
        assertEquals(null, command("timer 99999999999999999999999"))
        assertEquals(null, command("timer 2000000 h"))
        assertEquals(Command.Alarm(7, 0), command("alarm 7"))
        assertEquals(Command.Alarm(19, 30), command("alarm 7:30 pm"))
        assertEquals(Command.Alarm(0, 15), command("alarm 12.15am"))
        assertEquals(Command.Alarm(19, 30), command("alarm 19:30"))
        assertNull(command("alarm 25"))
        assertNull(command("alarm 13pm"))
        assertNull(command("timer soon"))
        assertNull(command("timer 0"))
        assertNull(command("alarms"))
    }

    @Test
    fun conversions() {
        assertEquals("5 km = 3.107 mi", convert("5 km in mi"))
        assertEquals("70 f = 21.11 c", convert("70 F to C"))
        assertEquals("100 c = 212 fahrenheit", convert("100 c in fahrenheit"))
        assertEquals("0 k = -273.2 c", convert("0 k in c"))
        assertEquals("2 cups = 473.2 ml", convert("2 cups in ml"))
        assertEquals("1 lb = 453.6 g", convert("1 lb to g"))
        assertEquals("100 kmh = 62.14 mph", convert("100 kmh in mph"))
        assertEquals("12345 km = 12345000 m", convert("12345 km in m"))
        assertEquals("1000 m = 1 km", convert("1,000 m in km"))
        assertEquals("1 gb = 1000 mb", convert("1 gb in mb"))
        assertEquals("2 tb = 2000 gb", convert("2 TB as GB"))
        assertEquals("90 min = 1.5 h", convert("90 min in h"))
        assertEquals("2 d = 48 h", convert("2 d to h"))
        assertEquals("1 wk = 7 d", convert("1 wk as d"))
        assertEquals("500 ms = 0.5 s", convert("500 ms to s"))
        assertEquals("500 mg = 0.5 g", convert("500 mg in g"))
        assertEquals("2 t = 2000 kg", convert("2 t to kg"))
        assertNull(convert("5 km in kg")) // not the same kind
        assertNull(convert("5 km in km"))
        assertNull(convert("km in mi"))
        assertNull(convert("timer 5m"))
        assertNull(convert("9".repeat(309) + " m in cm"))
        assertNull(convert("1" + "0".repeat(306) + " km in mm"))
    }

    @Test
    fun numbersAndLinks() {
        assertEquals("+91 98765 43210", phoneNumber("+91 98765 43210"))
        assertEquals("(555) 123-4567", phoneNumber("(555) 123-4567"))
        assertNull(phoneNumber("123456")) // too short: a search for an app with a number in its name
        assertNull(phoneNumber("12*3"))
        assertNull(phoneNumber("1000000 - 500000"))
        assertNull(phoneNumber("((---1234567---))"))
        // Drawer search tries phoneNumber before calc, so these stay calls rather than sums.
        assertEquals("555-123-4567", phoneNumber("555-123-4567"))
        assertEquals("+1 555 123 4567", phoneNumber("+1 555 123 4567"))
        assertEquals("https://example.com", webLink("example.com"))
        assertEquals("http://x.org/a?b=1", webLink("http://x.org/a?b=1"))
        assertEquals("https://news.bbc.co.uk", webLink("news.bbc.co.uk"))
        assertNull(webLink("12.5"))
        assertNull(webLink("google maps"))
        assertNull(webLink("wifi"))
    }
}
