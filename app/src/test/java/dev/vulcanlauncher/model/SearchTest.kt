package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    @Test
    fun rankedSearchReadsUsageOncePerHitAndKeepsTiesStable() {
        val apps = listOf("maps", "mail", "music", "camera", "memo")
        var reads = 0
        fun rank(boost: Boolean) =
            searchOrderRanked(
                apps,
                SearchRanker(
                    normalizedLabel = { it },
                    signals =
                        RankingSignals(
                            launches = {
                                reads++
                                1
                            },
                            recencyRank = {
                                reads++
                                if (it == "music") 2 else 0
                            },
                        ),
                ),
                "m",
                boost,
            )
        assertEquals(listOf("music", "maps", "mail", "memo", "camera"), rank(true))
        assertEquals(10, reads)
        reads = 0
        assertEquals(listOf("maps", "mail", "music", "memo", "camera"), rank(false))
        assertEquals(0, reads)
    }

    @Test
    fun fuzzyScansMatchIndependentScoresAfterEarlyExitsAndTranspositions() {
        val apps = listOf("xxxxxxxxxx", "calculator", "calendar", "zzzzzzzz", "calculus", "calcuator", "my calculator")
        for (q in listOf("clac", "calclator", "calendat", "calcu", "caclulator")) {
            val expected = apps.filter { matchScore(it, q) > 0 }.sortedByDescending { matchScore(it, q) }
            assertEquals(expected, searchOrderNormalized(apps, { it }, q))
            assertEquals(expected, searchOrderRanked(apps, SearchRanker(normalizedLabel = { it }), q))
        }
    }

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
    fun camelCaseInitials() {
        assertEquals("yt", camelAcronym("YouTube"))
        assertEquals("ytm", camelAcronym("YouTube Music"))
        assertEquals("gh", camelAcronym("GitHub"))
        assertEquals("sc", camelAcronym("SoundCloud"))
        assertEquals("pp", camelAcronym("PayPal"))
        assertEquals("wa", camelAcronym("WhatsApp"))
        assertEquals("pr", camelAcronym("PDFReader"))
        assertEquals("", camelAcronym("Google Maps"))
        assertEquals("", camelAcronym("SMS"))
        assertEquals("", camelAcronym("A"))
        assertEquals(2, matchScore("YouTube", "yt"))
        assertEquals(2, matchScore("YouTube Music", "ytm"))
        assertEquals(2, matchScore("YouTube Music", "ymu"))
        assertEquals(2, matchScore("GitHub", "gh"))
        assertEquals(2, matchScore("SoundCloud", "sc"))
        assertEquals(2, matchScore("PayPal", "pp"))
        assertEquals(2, matchScore("WhatsApp", "wa"))
        assertEquals(2, matchScore("PDFReader", "pr"))
        assertEquals(1, matchScore("WhatsApp", "whats app"))
        assertEquals(1, matchScore("YouTube", "you tube"))
        assertEquals(0, matchScore("Camera", "cmr"))
    }

    @Test
    fun multiWordTokenMatchingIsOrderIndependent() {
        assertEquals(2, matchScore("Google Maps", "map goo"))
        assertEquals(3, matchScore("Google Play Music", "play mus")) // contiguous substring
        assertEquals(2, matchScore("Google Play Music", "mus play"))
        assertEquals(2, matchScore("Google Play Music", "goo mus"))
        assertEquals(2, matchScore("Google Maps", "g map"))
        assertEquals(2, matchScore("Google Calendar", "cal g"))
        assertEquals(2, matchScore("Google Go", "go goo"))
        assertEquals(0, matchScore("Google Maps", "g m"))
        assertEquals(5, matchScore("Google Maps", "google m"))
        assertEquals(0, matchScore("Camera", "cam cal"))
        assertEquals(0, matchScore("Google Maps", "map map"))
    }

    @Test
    fun packageFallbackStripsBoilerplateAndRanksLast() {
        assertEquals("google gm", packageSearchForm("com.google.android.gm"))
        assertEquals("fossify phone", packageSearchForm("org.fossify.phone"))
        assertEquals("whatsapp", packageSearchForm("com.whatsapp"))
        assertEquals("chrome", packageSearchForm("com.android.chrome"))
        assertEquals("", packageSearchForm("com.org.android"))
        assertEquals("github foo bar", packageSearchForm("io.github.foo_bar"))

        val apps =
            drawerSearchables(
                listOf(
                    "com.google.android.gm/cls/0" to "Gmail",
                    "com.google.android.apps.maps/cls/0" to "Google Maps",
                    "com.google.android.youtube/cls/0" to "YouTube",
                    "org.fossify.phone/cls/0" to "Phone",
                ),
                listOf(Item(0, 0, 0, label = "Google Note") to "Google Note"),
            )
        var usageReads = 0
        fun search(q: String, boost: Boolean = false) =
            searchOrderRanked(
                    apps,
                    SearchRanker(
                        normalizedLabel = { it.form },
                        camelForm = { it.camel },
                        pkgForm = { it.pkgForm },
                        signals =
                            RankingSignals(
                                launches = {
                                    usageReads++
                                    0
                                },
                                recencyRank = {
                                    usageReads++
                                    0
                                },
                            ),
                    ),
                    searchForm(q),
                    boostUsage = boost,
                )
                .map { it.label }

        // Label prefix matches rank ahead of package-name fallback (score 1).
        assertEquals(listOf("Google Maps", "Google Note", "Gmail", "YouTube"), search("google"))
        assertEquals(0, usageReads)
        assertEquals(listOf("YouTube"), search("yt"))
        assertEquals(listOf("Phone"), search("fos"))
        assertEquals(listOf("Phone"), search("fossify"))
        // Boilerplate segments and < 3-char queries produce no package fallback hits.
        assertEquals(emptyList<String>(), search("com"))
        assertEquals(emptyList<String>(), search("android"))
        assertEquals(emptyList<String>(), search("org"))
        // 2-char queries do not trigger package fallback ("go" misses Gmail/YouTube; "fo" misses Phone).
        assertEquals(listOf("Google Maps", "Google Note"), search("go"))
        assertEquals(emptyList<String>(), search("fo"))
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
        assertEquals(1500.0, calc("1,000 + 500", ',')!!, 0.0)
        assertEquals(1235.5, calc("1,234.5 + 1")!!, 0.0)
        assertEquals(1235.5, calc("1.234,5 + 1")!!, 0.0)
        assertEquals(500000.0, calc("1,000,000 / 2", ',')!!, 0.0)
        assertEquals(100500.0, calc("1,00,000 + 500")!!, 0.0)
        assertEquals(1.125, calc("0,125 + 1")!!, 1e-9)
        assertNull(calc("(1+2"))
        assertNull(calc("42")) // a number alone isn't a sum
        assertNull(calc("2048 game"))
        assertNull(calc("1/0"))
        assertNull(calc("tan(90)"))
        assertNull(calc("tan(270)"))
        assertNull(calc("tan(-90)"))
        assertEquals(1.0, calc("tan(45)")!!, 1e-9)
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
        assertEquals("1000 m = 1 km", convert("1,000 m in km", ','))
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

    @Test
    fun advancedCalculator() {
        assertEquals(12.0, calc("sqrt(144)")!!, 1e-9)
        assertEquals(14.0, calc("2(3+4)")!!, 1e-9)
        assertEquals(45.0, calc("(2+3)(4+5)")!!, 1e-9)
        assertEquals(2 * Math.PI, calc("2pi")!!, 1e-9)
        assertEquals(0.5, calc("sin(30)")!!, 1e-9)
        assertEquals(1.0, calc("cos(0)")!!, 1e-9)
        assertEquals(2.0, calc("log(100)")!!, 1e-9)
        assertEquals(5.0, calc("abs(-5)")!!, 1e-9)
        assertEquals(3500.0, calc("1,000 + 2,500", ',')!!, 1e-9)
        assertEquals(2.5, calc("1,5+1")!!, 1e-9)
        // Bare words must not trigger calculator so app search works cleanly.
        assertNull(calc("e"))
        assertNull(calc("pi"))
        assertNull(calc("sin"))
        assertNull(calc("log"))
    }

    @Test
    fun expandedUnits() {
        assertEquals("1 gb = 1000 mb", convert("1 gb in mb"))
        assertEquals("1 gib = 1024 mib", convert("1 gib to mib"))
        assertEquals("2 h = 120 min", convert("2 h in min"))
        assertEquals("1 ha = 10000 m2", convert("1 ha in m2"))
        assertEquals("180 deg = 3.142 rad", convert("180 deg in rad"))
        assertEquals("1 kwh = 3600 kj", convert("1 kwh to kj"))
        assertEquals("1 atm = 101.3 kpa", convert("1 atm in kpa"))
        assertEquals("2.4 ghz = 2400 mhz", convert("2.4 ghz in mhz"))
        assertEquals("100 w = 0.1 kw", convert("100 w -> kw"))
        assertEquals("5 lbs = 2.268 kgs", convert("5 lbs in kgs"))
    }

    @Test
    fun bareTimerAndAlarmCommands() {
        assertEquals(Command.Timer(900), bareCommand("15 min"))
        assertEquals(Command.Timer(5400), bareCommand("1h 30m"))
        assertEquals(Command.Timer(90), bareCommand("90 sec"))
        assertEquals(Command.Alarm(14, 45), bareCommand("2:45pm"))
        assertEquals(Command.Alarm(7, 0), bareCommand("7am"))
        assertEquals(Command.Alarm(19, 30), bareCommand("19:30"))
        assertNull(bareCommand("42"))
        assertNull(bareCommand("2048"))
        assertNull(bareCommand("25:00"))
        assertNull(bareCommand("13pm"))
    }

    @Test
    fun dateAndTimeCalculator() {
        val now = java.time.ZonedDateTime.of(2026, 3, 5, 10, 0, 0, 0, java.time.ZoneOffset.UTC)
        assertEquals("Fri, Jun 5, 2026", dateCalc("in 3 months", now)!!.headline)
        assertEquals("Mon, Mar 2, 2026", dateCalc("3 days ago", now)!!.headline)
        assertEquals("8:00 PM", dateCalc("3 hours after 5pm", now)!!.headline)
        assertEquals("8:45 AM", dateCalc("45 min before 9:30am", now)!!.headline)
        assertEquals("8 hours", dateCalc("9am to 5pm", now)!!.headline)
        assertEquals("8 hours", dateCalc("10pm to 6am", now)!!.headline)
        assertEquals("15 days", dateCalc("March 5 to March 20", now)!!.headline)
        assertEquals("295 days", dateCalc("days until Dec 25", now)!!.headline)
        assertNull(dateCalc("hello world", now))
    }

    @Test
    fun offlineWorldClock() {
        val instant = java.time.Instant.parse("2026-06-15T12:00:00Z")
        val utc = java.time.ZoneId.of("UTC")
        val tokyo = worldClock("time in tokyo", instant, utc)!!
        assertEquals("Asia/Tokyo", tokyo.zoneId)
        assertEquals("9:00 PM", tokyo.timeText)
        assertEquals("Europe/London", worldClock("london time", instant, utc)!!.zoneId)
        assertEquals("America/New_York", worldClock("nyc", instant, utc, force = true)!!.zoneId)
        assertNull(worldClock("tokyo", instant, utc, force = false))
    }

    @Test
    fun colorVisualizer() {
        val c1 = colorQuery("#E8721C")!!
        assertEquals("#E8721C", c1.hex)
        assertEquals("rgb(232, 114, 28)", c1.rgbText)
        assertEquals(0xFFE8721C.toInt(), c1.argb)
        val c2 = colorQuery("#f0a")!!
        assertEquals("#FF00AA", c2.hex)
        val c3 = colorQuery("rgb(255, 0, 0)")!!
        assertEquals("#FF0000", c3.hex)
        assertEquals("hsl(0, 100%, 50%)", c3.hslText)
        val c4 = colorQuery("hsl(120, 100%, 50%)")!!
        assertEquals("#00FF00", c4.hex)
        assertNull(colorQuery("#12345"))
        assertNull(colorQuery("rgb(300, 0, 0)"))
    }

    @Test
    fun rankedAppSearchBoostsUsageAndMatchesNicknames() {
        val apps = listOf("Calendar", "Calculator", "Camera", "BankingApp")
        val launches = mapOf("Camera" to 40, "Calculator" to 10, "Calendar" to 2)
        val nicks = mapOf("BankingApp" to listOf("pay", "wallet"))
        val res =
            searchOrderRanked(
                apps,
                SearchRanker(
                    normalizedLabel = ::searchForm,
                    nicknames = { nicks[it].orEmpty() },
                    signals =
                        RankingSignals(
                            launches = { launches[it] ?: 0 },
                            recencyRank = { if (it == "Calculator") 5 else 0 },
                        ),
                ),
                searchForm("ca"),
                boostUsage = true,
            )
        // Recency wins first, then launch count, then drawer order — all within equal score bucket 5.
        assertEquals(listOf("Calculator", "Camera", "Calendar"), res)
        val nickHit =
            searchOrderRanked(
                apps,
                SearchRanker(normalizedLabel = ::searchForm, nicknames = { nicks[it].orEmpty() }),
                searchForm("wallet"),
                boostUsage = true,
            )
        assertEquals(listOf("BankingApp"), nickHit)
    }

    @Test
    fun frecencyAndCrossTierHabitsRankCorrectly() {
        val dayMs = 86_400_000L
        val now = 60L * dayMs
        val apps = listOf("Maps", "Google Maps", "Mail", "Music")
        val counts = mapOf("Maps" to 5, "Mail" to 20, "Music" to 8, "Google Maps" to 1)
        val times =
            mapOf(
                "Maps" to now - dayMs, // ~4.76 frecency
                "Mail" to now - 42L * dayMs, // 20 * 0.125 = 2.5 frecency (stale!)
                "Music" to now, // 8.0 frecency
                "Google Maps" to now,
            )
        val byFrecency =
            searchOrderRanked(
                apps,
                SearchRanker(
                    normalizedLabel = ::searchForm,
                    signals =
                        RankingSignals(
                            launches = { counts[it] ?: 0 },
                            lastOpenedMs = { times[it] ?: 0L },
                            nowMs = now,
                        ),
                ),
                "m",
                boostUsage = true,
            )
        assertEquals(listOf("Music", "Maps", "Mail", "Google Maps"), byFrecency)

        // Cross-tier habit: "Google Maps" (word-prefix score 4) picked 2+ times for "map" beats "Maps" (prefix 5).
        val habits = mapOf("Google Maps" to 2)
        val withHabit =
            searchOrderRanked(
                listOf("Maps", "Google Maps"),
                SearchRanker(
                    normalizedLabel = ::searchForm,
                    signals = RankingSignals(habitCount = { habits[it] ?: 0 }),
                ),
                "map",
                boostUsage = false,
                boostHabits = true,
            )
        assertEquals(listOf("Google Maps", "Maps"), withHabit)

        // Single pick (below HABIT_MIN_COUNT = 2) does not override higher tier.
        val weakHabit = mapOf("Google Maps" to 1)
        val withoutPromo =
            searchOrderRanked(
                listOf("Maps", "Google Maps"),
                SearchRanker(
                    normalizedLabel = ::searchForm,
                    signals = RankingSignals(habitCount = { weakHabit[it] ?: 0 }),
                ),
                "map",
                boostUsage = false,
                boostHabits = true,
            )
        assertEquals(listOf("Maps", "Google Maps"), withoutPromo)
    }

    @Test
    fun aCommaGroupsThousandsOnlyWhereTheLocaleSaysSo() {
        assertEquals(1501.0, calc("1,500+1", ',')!!, 1e-9)
        assertEquals(2.5, calc("1,500+1", '.')!!, 1e-9)
        assertEquals(1.0, calc("0,125*8", ',')!!, 1e-9)
        assertEquals("1000 m = 1 km", convert("1,000 m in km", ','))
        assertEquals("1 m = 0.001 km", convert("1,000 m in km", '.'))
        assertEquals("1 ton = 907.2 kg", convert("1 ton in kg"))
    }

    @Test
    fun contactPhotoSubsamplingBoundsAvatarDecode() {
        assertEquals(0, dev.vulcanlauncher.drawer.contactPhotoSampleSize(0, 120, 120))
        assertEquals(0, dev.vulcanlauncher.drawer.contactPhotoSampleSize(120, -1, 120))
        assertEquals(1, dev.vulcanlauncher.drawer.contactPhotoSampleSize(96, 96, 120))
        assertEquals(4, dev.vulcanlauncher.drawer.contactPhotoSampleSize(512, 512, 120))
        assertEquals(16, dev.vulcanlauncher.drawer.contactPhotoSampleSize(2400, 3200, 120))
    }

    @Test
    fun matchWordAcronymAvoidsExponentialBacktracking() {
        val label = "aaaa ".repeat(16).trim()
        val query = "a".repeat(31) + "b"
        assertEquals(0, matchScore(label, query))
        assertEquals(2, matchScore("alpha beta gamma", "abg"))
        assertEquals(2, matchScore("aaaa ".repeat(16).trim(), "a".repeat(32)))
    }

    @Test
    fun turkishLocaleKeepsAsciiSearchCommandsAndConversionsWorking() {
        val prev = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
            assertEquals(Command.Timer(300), command("TIMER 5m"))
            assertEquals("5 in = 12.7 cm", convert("5 IN to cm"))
            assertEquals("instagram cafe", searchForm("Instagram Café"))
            assertTrue(matchScore("Instagram Café", "insta") >= 4)
        } finally {
            java.util.Locale.setDefault(prev)
        }
    }

    @Test
    fun colorQueryRejectsMalformedAlpha() {
        assertNull(colorQuery("rgba(255, 0, 0, 1.2.3)"))
        assertNull(colorQuery("rgba(255, 0, 0, .2.3)"))
        assertEquals(0x80FF0000.toInt(), colorQuery("rgba(255, 0, 0, 0.5)")?.argb)
        assertEquals(0x80FF0000.toInt(), colorQuery("rgba(255, 0, 0, .5)")?.argb)
        assertEquals(0xFFFF0000.toInt(), colorQuery("rgb(255, 0, 0)")?.argb)
    }

    @Test
    fun urlActionValidatesBracketedIpv6() {
        assertNull(urlAction("url:http://[::1"))
        assertNull(urlAction("url:http://[]"))
        assertNull(urlAction("url:http://[::1]extra"))
        assertNull(urlAction("url:http://[::1]:"))
        assertEquals("http://[::1]", urlAction("url:http://[::1]"))
        assertEquals("http://[::1]:8080/path", urlAction("url:http://[::1]:8080/path"))
    }

    @Test
    fun primaryCollatorCloneIsSafeAcrossThreads() {
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val threads =
            (0 until 4).map {
                Thread {
                    runCatching {
                            repeat(200) {
                                val c = primaryCollator(java.util.Locale.ENGLISH)
                                c.compare("alpha", "beta")
                            }
                        }
                        .onFailure(errors::add)
                }
            }
        threads.forEach(Thread::start)
        threads.forEach(Thread::join)
        assertTrue("Unexpected collator errors: $errors", errors.isEmpty())
    }
}
