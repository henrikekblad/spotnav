package se.sensnology.spotnav.ui.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.sensnology.spotnav.ha.house.HouseHistory
import se.sensnology.spotnav.ha.house.HouseHistoryRead
import se.sensnology.spotnav.ha.house.SiteRead
import se.sensnology.spotnav.testing.CardStringsXml
import se.sensnology.spotnav.testing.HaFixtures
import java.util.Locale

/** The Intäkt box's figures and words on the integration's fixtures, as the card's `house-earnings` tests have them. */
class HouseEarnTest {
    private fun text(language: String = "sv") = SiteText(CardStringsXml.words(language), Locale.forLanguageTag(language))

    private fun history(name: String): HouseHistory =
        (HouseHistoryRead.decode(HaFixtures.json("house_history/$name")) as SiteRead.Read).value

    /** The same period as if SpotNav had controlled the battery: its own part becomes SpotNav's. */
    private fun controlled(answer: HouseHistory): HouseHistory {
        val own = answer.ownControl!!
        return answer.copy(
            ownControl = null,
            saving = answer.saving!!.copy(battery = own.earned, batteryDays = own.days, total = answer.saving!!.total + own.earned),
            buckets = answer.buckets.map { it.copy(savingBattery = it.ownBattery, ownBattery = null, wouldBattery = null) }
        )
    }

    private fun lanes(bar: Bar): List<Pair<List<String>, Int>> =
        bar.lanes.mapIndexed { i, lane -> lane.map { it.series } to (bar.slots?.get(i) ?: i) }

    private fun bars(h: HouseHistory, hidden: Set<String> = emptySet(), language: String = "sv") =
        HouseEarn.bars(text(language), Locale.forLanguageTag(language), h, hidden, h.money)

    @Test fun aPeriodHasOnlyItsPartsEachWithItsSumAndAHeadlineOfThePartsDrawn() {
        val month = history("villa_month.json")
        // The battery under its own control: its own part and the plan's would-be figure, no arbitrage of SpotNav's.
        assertEquals(listOf(EarnPart.OWN, EarnPart.HEAT, EarnPart.CAR, EarnPart.SUN, EarnPart.WOULD), HouseEarn.parts(month))
        assertEquals(5325.0, HouseEarn.partTotal(month, EarnPart.OWN)!!, 0.0)
        assertEquals(4920.0, HouseEarn.partTotal(month, EarnPart.WOULD)!!, 0.0)
        assertEquals(1960.0, HouseEarn.partTotal(month, EarnPart.CAR)!!, 0.0)
        assertEquals(120.0, HouseEarn.partTotal(month, EarnPart.HEAT)!!, 0.0)
        assertNull(HouseEarn.partTotal(month, EarnPart.BATTERY))
        // The headline never counts what the plan would have earned: nothing was done.
        assertEquals(5325.0 + 120 + 1960 + 9100, HouseEarn.total(month, emptySet())!!, 0.0)
        assertEquals(2080.0, HouseEarn.total(month, setOf("own", "sun"))!!, 0.0)
        assertNull(HouseEarn.total(month, setOf("own", "heat", "car", "sun")))
        assertFalse(HouseEarn.shown(month, setOf("own", "heat", "car", "sun")))
        // Today: the battery's hours are drawn but its sum is counted tonight. A part is still shown, so the headline
        // says the sum is not ready, not that no part is chosen.
        val today = month.copy(ownControl = null)
        assertNull(HouseEarn.total(today, setOf("heat", "car", "sun")))
        assertTrue(HouseEarn.shown(today, setOf("heat", "car", "sun")))
        val own = controlled(month)
        assertEquals(listOf(EarnPart.BATTERY, EarnPart.HEAT, EarnPart.CAR, EarnPart.SUN), HouseEarn.parts(own))
        assertEquals(7405.0, HouseEarn.total(own, setOf("sun"))!!, 0.0)
    }

    @Test fun anAnswerFromAHomeAssistantBeforeThePartsHasNothingToShowAndANonsenseOneIsRefused() {
        val raw = HaFixtures.json("house_history/villa_month.json")
        raw.remove("own_control")
        raw.remove("saving")
        val buckets = raw.getJSONArray("buckets")
        for (i in 0 until buckets.length()) {
            for (key in listOf("own_battery", "would_battery", "saving", "saving_battery", "saving_car", "saving_heat", "sun_gave")) buckets.getJSONObject(i).remove(key)
        }
        raw.getJSONObject("review").put("sun_gave", org.json.JSONObject.NULL)
        val old = (HouseHistoryRead.decode(raw) as SiteRead.Read).value
        assertNull(old.ownControl)
        assertTrue(old.buckets.all { it.ownBattery == null && it.wouldBattery == null })
        assertEquals(emptyList<EarnPart>(), HouseEarn.parts(old))
        val bad = HaFixtures.json("house_history/villa_month.json").put("own_control", org.json.JSONObject().put("earned", "much"))
        assertTrue(HouseHistoryRead.decode(bad) is SiteRead.Failed)
    }

    @Test fun aMonthStacksThePartsPerDayWithThePlansFigureBesideTheBatterysOwn() {
        val month = history("villa_month.json")
        val all = bars(month)!!
        assertEquals(30, all.size)
        // The 12th: the battery's own, the heat and the car in one stack (bottom up), the plan's figure beside it.
        val day = all.first { it.key == "2026-11-12" }
        assertEquals(listOf(listOf("own", "heat", "car", "sun") to 0, listOf("would") to 1), lanes(day))
        assertEquals(2, day.slotCount)
        assertTrue(day.words, day.words.startsWith("tors 12 nov"))
        assertTrue(day.words, day.words.contains("urladdat 5,0 kWh, värt 15 kr, minus 11 kr"))
        assertTrue(day.words, day.words.endsWith(" · Värme 0,60 kr · Bil 2,70 kr · Sol 7,00 kr · SpotNav skulle ha sparat 8,20 kr"))
        // Today (the 16th) is not reviewed yet: no would-be lane; a day before any figure says so.
        assertEquals(listOf(listOf("car")), lanes(all.first { it.key == "2026-11-16" }).map { it.first })
        assertEquals("sön 1 nov: ingen siffra", all[0].words)
        assertTrue(all[0].lanes.isEmpty())
        // A part hidden leaves the stack; with the plan's figure hidden the stack takes the bar's whole width.
        val fewer = bars(month, setOf("would", "heat"))!!.first { it.key == "2026-11-12" }
        assertEquals(listOf(listOf("own", "car", "sun") to 0), lanes(fewer))
        assertEquals(1, fewer.slotCount)
        // Under SpotNav's control: its arbitrage at the bottom of the stack, no lane beside it.
        val own = bars(controlled(month))!!.first { it.key == "2026-11-12" }
        assertEquals(listOf(listOf("battery", "heat", "car", "sun") to 0), lanes(own))
        // Nothing drawn: no bars.
        assertNull(bars(month, setOf("own", "heat", "car", "sun", "would")))
    }

    @Test fun aDaysPartsAreInTheirHoursAndALossIsBelowTheLine() {
        val day = history("villa_day.json")
        assertEquals(300.0, HouseEarn.bucketPart(day.buckets[22], EarnPart.CAR)!!, 0.0)
        val all = bars(day)!!
        assertEquals(24, all.size)
        assertEquals(listOf(listOf("car") to 0), lanes(all[22]))
        // A past day's hours have the sun's value too, 0 at night: said, not drawn.
        assertEquals("22:00: Bil 3,00 kr · Sol 0 kr", all[22].words)
        assertEquals(listOf(listOf("own") to 0), lanes(all[17]))
        // 07:00: the battery gave back below what it was stored at: a negative part, below the line.
        assertTrue(all[7].lanes.single().single().value < 0)
        val extent = BarsLayout.extent(all, emptySet())
        assertTrue(extent.bottom > 0 && extent.top > 0)
        // One hour with a gain and a loss: a stack each side of the line, in the same place.
        val mixed = day.copy(buckets = day.buckets.mapIndexed { i, b -> if (i == 22) b.copy(ownBattery = -40.0) else b })
        val both = bars(mixed)!![22]
        assertEquals(listOf(listOf("car") to 0, listOf("own") to 0), lanes(both))
        assertEquals(-40.0, both.lanes[1].single().value, 0.0)
        // A hatched series' rectangles are laid out like any other.
        val rects = BarsLayout.rects(listOf(both), emptySet(), 100f, 100f, 0f)
        assertEquals(2, rects.size)
        assertTrue(rects.first { it.series == "own" }.top > rects.first { it.series == "car" }.top)
    }

    @Test fun theLegendHasEachPartWithItsSumAndThePlansFigureHatched() {
        val month = history("villa_month.json")
        val legend = HouseEarn.legend(month, text(), month.money)
        assertEquals(
            listOf("Batteri, egen styrning 53 kr (6 d)", "Värme 1,20 kr", "Bil 20 kr", "Sol 91 kr", "SpotNav skulle ha sparat 49 kr"),
            legend.map { it.second }
        )
        assertEquals(EarnPart.WOULD, legend.last().first)
        // A day's hours have the plan's figure in words alone: no toggle for it.
        val day = history("villa_day.json")
        assertFalse(HouseEarn.legend(day, text(), day.money).any { it.first == EarnPart.WOULD })
        assertTrue(HouseEarn.notes(text(), day, emptySet(), day.money).any { it.startsWith("På batteriet skulle SpotNav ha sparat 8,20 kr") })
    }

    @Test fun theNotesSayWhatEachFigureCounts() {
        val month = history("villa_month.json")
        assertEquals(
            "Batteri, egen styrning är vad batteriet sparade mot inget batteri, med det som fanns kvar vid varje midnatt inräknat. Batteriet sparade räknar inte med det, så de två kan skilja sig. Bara granskade dagar räknas (6). SpotNavs siffra räknas med bästa möjliga inställningar för ditt batteri. " +
                "Bilens besparing räknas på dagen då laddningen startade. Värmens besparing är en uppskattning.",
            HouseEarn.notes(text(), month, setOf("sun"), month.money).joinToString(" ")
        )
        assertFalse(HouseEarn.notes(text(), month, setOf("car"), month.money).joinToString(" ").contains("Bilens"))
        val day = history("villa_day.json").let { it.copy(saving = it.saving!!.copy(heat = 60.0, heatDays = 1, total = 360.0)) }
        assertEquals(
            "Timmarna visar batteriets handel: vad energin det gav var värd, minus vad energin kostade. Förlusterna ingår i kostnaden, så en timme kan bli negativ. Dagens summa är vad batteriet sparade mot inget batteri, med det som fanns kvar vid midnatt inräknat, så timmarna behöver inte bli lika mycket. " +
                "På batteriet skulle SpotNav ha sparat 8,20 kr den här dagen. SpotNavs siffra räknas med bästa möjliga inställningar för ditt batteri. Bilens besparing ligger på timmen då laddningen startade. " +
                "Värmens besparing är en uppskattning för hela dagen och ritas inte per timme.",
            HouseEarn.notes(text(), day, setOf("sun"), day.money).joinToString(" ")
        )
        // The running day is reviewed tonight; a period with no day reviewed says it is not known.
        val running = day.copy(today = day.date, ownControl = null)
        assertEquals("Vad batteriet sparade i dag mot inget batteri, och vad SpotNav skulle ha sparat, räknas ut i natt.", HouseEarn.notes(text(), running, emptySet(), day.money)[1])
        val past = running.copy(today = day.date.plusDays(5))
        assertEquals("Dagen är inte granskad, så vad batteriet sparade mot inget batteri är inte känt.", HouseEarn.notes(text(), past, emptySet(), day.money)[1])
        // An older day: its hours are no longer kept, its sums are.
        val old = day.copy(buckets = day.buckets.map { it.copy(saving = null, savingCar = null, ownBattery = null, sunGave = null) }, today = day.date.plusDays(5))
        assertNull(bars(old))
        assertEquals(1285.0, HouseEarn.total(old, setOf("sun"))!!, 0.0)
        // The sun is a whole day's figure, like the heat: it does not make up for the hours.
        assertEquals(1285.0 + 700, HouseEarn.total(old, emptySet())!!, 0.0)
        assertTrue(HouseEarn.notes(text(), old, emptySet(), day.money)[0].startsWith("Den här dagen saknar timvärden (de sparas i 40 dagar)."))
    }

    @Test fun theSunHasAPartOfItsOwnAsTheCardsSolPart() {
        // A battery site's month: the sun's day figures in the days' bars, its period sum in the toggle and the headline.
        val month = history("villa_month.json")
        assertEquals(listOf(EarnPart.OWN, EarnPart.HEAT, EarnPart.CAR, EarnPart.SUN, EarnPart.WOULD), HouseEarn.parts(month))
        assertEquals(700.0, month.buckets.first { it.key == "2026-11-03" }.sunGave!!, 0.0)
        assertEquals(9100.0, HouseEarn.partTotal(month, EarnPart.SUN)!!, 0.0)
        assertEquals(5325.0 + 120 + 1960 + 9100, HouseEarn.total(month, emptySet())!!, 0.0)
        assertEquals(5325.0 + 120 + 1960, HouseEarn.total(month, setOf("sun"))!!, 0.0)
        assertTrue(HouseEarn.legend(month, text(), month.money).any { it.first == EarnPart.SUN && it.second == "Sol 91 kr" })
        val day12 = bars(month)!!.first { it.key == "2026-11-12" }
        assertEquals(listOf(listOf("own", "heat", "car", "sun") to 0, listOf("would") to 1), lanes(day12))
        assertTrue(day12.words, day12.words.contains(" · Sol 7,00 kr"))
        assertTrue(HouseEarn.notes(text(), month, emptySet(), month.money).last().startsWith("Solens del är solenergin huset använde"))
        assertFalse(HouseEarn.notes(text(), month, setOf("sun"), month.money).joinToString(" ").contains("Solens del"))
        // A battery site's past day: the sun in each hour's bar from the hour's meters, so no whole-day wording.
        val day = history("villa_day.json")
        assertTrue(EarnPart.SUN in HouseEarn.parts(day))
        assertEquals(4, bars(day)!!.count { bar -> bar.lanes.flatten().any { it.series == "sun" } })
        assertFalse(HouseEarn.notes(text(), day, emptySet(), day.money).last().endsWith("Den gäller hela dagen och ritas inte per timme."))
        // Without the hours' figures (an older Home Assistant), the whole day's wording.
        val whole = day.copy(buckets = day.buckets.map { it.copy(sunGave = null) })
        assertTrue(bars(whole)!!.none { bar -> bar.lanes.flatten().any { it.series == "sun" } })
        assertTrue(HouseEarn.notes(text(), whole, emptySet(), whole.money).last().endsWith("Den gäller hela dagen och ritas inte per timme."))
        // A site without a battery: the sun in each hour's bar, so no whole-day wording.
        val solar = history("solar_alone_day.json")
        assertEquals(listOf(EarnPart.SUN), HouseEarn.parts(solar))
        assertEquals(900.0, HouseEarn.total(solar, emptySet())!!, 0.0)
        assertTrue(bars(solar)!!.any { it.words.endsWith(": Sol 2,25 kr") })
        assertFalse(HouseEarn.notes(text(), solar, emptySet(), solar.money).joinToString(" ").contains("hela dagen"))
        // Days estimated from the hourly statistics are said.
        val estimated = history("solar_alone_month.json")
        assertEquals(13512.5, HouseEarn.partTotal(estimated, EarnPart.SUN)!!, 0.0)
        assertTrue(HouseEarn.notes(text(), estimated, emptySet(), estimated.money).last().startsWith("Dagar utan nattens kvartsgranskning"))
        // A site without sun (and so without its figures) has no Sol part.
        assertFalse(EarnPart.SUN in HouseEarn.parts(history("house_alone_year.json")))
    }

    @Test fun aHomeAssistantBeforeTheSunsBucketFigureHasNoSunInTheBars() {
        val raw = HaFixtures.json("house_history/villa_month.json")
        val buckets = raw.getJSONArray("buckets")
        for (i in 0 until buckets.length()) buckets.getJSONObject(i).remove("sun_gave")
        val old = (HouseHistoryRead.decode(raw) as SiteRead.Read).value
        assertTrue(old.buckets.all { it.sunGave == null })
        // The review's sum is still the toggle's and the headline's.
        assertEquals(9100.0, HouseEarn.partTotal(old, EarnPart.SUN)!!, 0.0)
        assertTrue(bars(old)!!.none { bar -> bar.lanes.flatten().any { it.series == "sun" } })
        raw.getJSONObject("review").put("sun_gave", org.json.JSONObject.NULL)
        val older = (HouseHistoryRead.decode(raw) as SiteRead.Read).value
        assertFalse(EarnPart.SUN in HouseEarn.parts(older))
    }

    @Test fun everyWordOfTheBoxIsInAllNineLanguages() {
        val month = history("villa_month.json")
        val day = history("villa_day.json")
        for (language in CardStringsXml.LANGUAGES) {
            val t = text(language)
            val said = buildList {
                add(t.words.say("house.tab.earn"))
                add(t.words.say("house.earn.total", "amount" to "1 kr"))
                add(t.words.say("house.earn.noneShown"))
                add(t.words.say("house.earn.noSum"))
                add(t.words.say("house.earn.label"))
                HouseEarn.legend(month, t, month.money).forEach { add(it.second) }
                bars(month, language = language)!!.forEach { add(it.words) }
                bars(day, language = language)!!.forEach { add(it.words) }
                add(HouseEarn.notes(t, month, emptySet(), month.money).joinToString(" "))
                add(HouseEarn.notes(t, day, emptySet(), day.money).joinToString(" "))
                val estimated = history("solar_alone_month.json")
                add(HouseEarn.notes(t, estimated, emptySet(), estimated.money).joinToString(" "))
            }
            // A missing key throws in CardStringsXml; an unfilled placeholder is a word left in braces.
            said.forEach { assertTrue("$language: $it", it.isNotBlank() && !it.contains("{")) }
        }
    }
}
