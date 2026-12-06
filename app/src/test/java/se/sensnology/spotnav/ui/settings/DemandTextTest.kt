package se.sensnology.spotnav.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.sensnology.spotnav.ha.dashboard.DashboardGridTariff
import se.sensnology.spotnav.ha.dashboard.DemandComponent
import se.sensnology.spotnav.ha.dashboard.HighLoadWindow
import se.sensnology.spotnav.ha.dashboard.LevelCount
import se.sensnology.spotnav.ha.dashboard.PowerLevel
import se.sensnology.spotnav.testing.CardStringsXml
import se.sensnology.spotnav.testing.HaFixtures
import se.sensnology.spotnav.ui.common.CardStrings
import java.time.ZoneId
import java.util.Locale

/** The demand charge's rows and the import target's hour, worded as the card's `demand-charge.ts` words them. */
class DemandTextTest {
    private val sv = Locale.forLanguageTag("sv")
    private fun text(language: String = "sv") = DemandText(
        CardStringsXml.words(language), Locale.forLanguageTag(language),
        DemandText.dateLocale(Locale.forLanguageTag(language)), ZoneId.of("Europe/Stockholm")
    )
    private val pilot get() = DashboardGridTariff.parse(HaFixtures.json("grid_tariff/pilot_demand.json"))!!.demand!!

    @Test fun everyCardKeyIsInEveryLanguage() {
        for (language in CardStringsXml.LANGUAGES) {
            val table = CardStringsXml.strings(language)
            for (key in CardStrings.IDS.keys) {
                assertTrue("$language has no $key", !table[CardStrings.resourceName(key)].isNullOrBlank())
            }
        }
    }

    @Test fun thePilotsTwoPartsAreRowsWithTheirPricesAndMonthAndARowToAddAThird() {
        val rows = text().rows(pilot)
        // The row adding a power level comes last.
        assertEquals(4, rows.size)
        assertEquals(DemandText.Row.Power.ADD, rows[3].power)
        assertEquals("Effektavgift 1", rows[0].label)
        assertEquals("Högsta timmen, Alla dagar 06–23, hela året", rows[0].value)
        assertEquals("45 / 23 kr/kW (vinter / sommar)", rows[0].lines[0])
        assertTrue(rows[0].lines[1], rows[0].lines[1].startsWith("Den här månaden: 7,0 kW – "))
        assertTrue(rows[0].lines[1], rows[0].lines[1].endsWith("09:00 · 7,0 kW"))
        assertEquals("Ingen topp än den här månaden", rows[1].lines[1])
        assertEquals(null, rows[2].index)
        assertEquals("Lägg till", rows[2].value)
    }

    @Test fun noPartIsOneRowAndThreeHaveNoAddRow() {
        val none = text().rows(pilot.copy(components = emptyList(), perComponent = emptyList()))
        assertEquals(listOf(DemandText.Row(null, "Effektavgift", "Inget", emptyList())), none.filter { it.power == DemandText.Row.Power.NO })
        val one = DemandComponent(null, 3, null, null)
        val three = text().rows(pilot.copy(components = listOf(one, one, one), perComponent = emptyList()))
        assertEquals(3, three.filter { it.power == DemandText.Row.Power.NO }.size)
        assertEquals("Snitt av de 3 högsta dagarna, Alla timmar", three[0].value)
        assertEquals(emptyList<String>(), three[0].lines)
        assertNull(text().rows(null).firstOrNull())
    }

    @Test fun aSiteThatCannotMeasureSaysWhyUnderTheLastPart() {
        val rows = text().rows(pilot.copy(available = false, reason = "needs_total_grid_power", perComponent = emptyList(), plans = null))
        assertEquals("Mäts när anläggningen har nätets totala effekt.", rows[1].lines.last())
    }

    @Test fun underTheLastPartThePlansSayWhyTheyOnlyShowTheFiguresAsTheCardDoes() {
        // The pilot's plans only show: its parts bill one peak a month.
        assertEquals("shadow, top_one", pilot.plans!!.let { "${if (it.acting) "acting" else "shadow"}, ${it.reason}" })
        val rows = text().rows(pilot)
        assertEquals("Visas bara: med en enda topp i månaden styr planerna inte efter den", rows[1].lines.last())
        assertTrue(rows[0].lines.none { it.startsWith("Planerna") || it.startsWith("Visas") })
        val shadow = pilot.plans!!
        fun last(plans: se.sensnology.spotnav.ha.dashboard.DemandPlans?, language: String = "sv") =
            text(language).rows(pilot.copy(plans = plans))[1].lines.last()
        assertEquals("Planerna håller toppen låg från tis 6 okt.", last(shadow.copy(reason = "new_price")))
        assertEquals("The plans keep the peak low from Tue 6 Oct", last(shadow.copy(reason = "new_price"), "en"))
        assertEquals("Planerna håller toppen låg när två veckor är mätta", last(shadow.copy(reason = "learning")))
        // Nothing priced now while the parts have prices (a season without one), a reason the app has no words for, or
        // no date to name: nothing more than the month.
        val month = "Ingen topp än den här månaden"
        assertEquals(month, last(shadow.copy(reason = "no_ceiling")))
        assertEquals(month, last(shadow.copy(reason = "from_the_future")))
        assertEquals(month, last(shadow.copy(reason = "new_price", actsFrom = null)))
        assertEquals(month, last(null))
        // Without any price per kW, the hint to add one.
        val unpriced = pilot.copy(components = pilot.components.map { it.copy(winter = null, summer = null) }, plans = shadow.copy(reason = "no_ceiling"))
        assertEquals("Lägg till priset per kW så håller planerna toppen låg", text().rows(unpriced)[1].lines.last())
    }

    @Test fun whileThePlansActEachPricedPartSaysTheLevelItIsKeptUnder() {
        val acting = pilot.plans!!.copy(acting = true, reason = null, keepUnderKw = listOf(6.975, 0.0))
        val rows = text().rows(pilot.copy(plans = acting))
        assertEquals("Planerna håller toppen under 7,0 kW", rows[0].lines.last())
        // A level of 0 or none (not priced now), and a part past the figures (a write in between), say nothing.
        assertEquals("Ingen topp än den här månaden", rows[1].lines.last())
        assertEquals("The plans keep the peak under 7.0 kW", text("en").rows(pilot.copy(plans = acting))[0].lines.last())
        val short = text().rows(pilot.copy(plans = acting.copy(keepUnderKw = listOf(null))))
        assertTrue(short.flatMap { it.lines }.none { it.startsWith("Planerna") })
        // The level is said only while acting.
        val shadow = text().rows(pilot.copy(plans = acting.copy(acting = false, reason = "learning")))
        assertTrue(shadow[0].lines.none { it.startsWith("Planerna håller toppen under") })
    }

    @Test fun theHourAgainstTheImportTarget() {
        assertEquals("Den här timmen: 3,1 av 7,0 kW – månadens topp (effektmål 6,0 kW)", text().hourLine(pilot))
        assertEquals("Den här timmen: 3,1 av 6,0 kW", text().hourLine(pilot.copy(effectiveTargetKw = 6.0)))
        val pilot = pilot.copy(effectiveTargetKw = null)
        assertEquals("Den här timmen: 3,1 av 6,0 kW", text().hourLine(pilot))
        assertEquals("This hour: 3.1 of 6.0 kW", text("en").hourLine(pilot))
        assertEquals("Den här timmen: inte uppmätt än", text().hourLine(pilot.copy(hour = null)))
        assertNull(text().hourLine(pilot.copy(importTargetKw = null)))
        assertEquals("6,0 kW", text().targetText(pilot))
        assertEquals("Av", text().targetText(pilot.copy(importTargetKw = null)))
    }

    @Test fun windowsAndMonthsAreWordedAsTheCardDoes() {
        assertEquals("Vardagar 07–19, nov–mar", text().windowText(HighLoadWindow.SUGGESTED))
        assertEquals("Mon–Sat 22–06, Jan", text("en").windowText(HighLoadWindow("mon_sat", 1, 1, 22, 6)))
    }

    @Test fun aPriceAsTyped() {
        assertNull(DemandText.parsePrice(" "))
        assertEquals(45.5, DemandText.parsePrice("45,5")!!, 0.0)
        assertTrue(DemandText.parsePrice("-1")!!.isNaN())
        assertTrue(DemandText.parsePrice("x")!!.isNaN())
    }

    private val level = PowerLevel(10.0, HighLoadWindow("weekdays", 11, 3, 7, 19), true)
    private val count = LevelCount(2, 3, emptyList(), false, null)

    @Test fun thePowerLevelIsARowWithItsExceedancesBeneathAndARowToAddOneWhenThereIsNone() {
        val withLevel = text("en").rows(pilot.copy(powerLevel = level, levelCount = count))
        // The parts, the level, the row adding a part.
        assertEquals(listOf(DemandText.Row.Power.NO, DemandText.Row.Power.NO, DemandText.Row.Power.LEVEL, DemandText.Row.Power.NO), withLevel.map { it.power })
        val row = withLevel[2]
        assertEquals("Power level", row.label)
        assertEquals("10.0 kW · Outside weekdays 07–19, Nov–Mar", row.value)
        assertEquals(listOf("Exceedances: 2 of 3 in the last 12 months"), row.lines)
        val without = text("en").rows(pilot)
        assertEquals(DemandText.Row.Power.ADD, without.last().power)
        assertEquals("Power level", without.last().label)
        assertEquals("Add", without.last().value)
        assertEquals(DemandText.Row.Power.NO, without[without.size - 2].power)
    }

    @Test fun aLevelWithoutACountSaysWhyOrThatItIsCountedFromTheMeter() {
        assertEquals(listOf("Exceedances are counted from the site's meter."), text("en").rows(pilot.copy(powerLevel = level))[2].lines)
        val unavailable = text("en").rows(pilot.copy(powerLevel = level, available = false, reason = "needs_total_grid_power"))
        assertEquals("Measured once the site has its total grid power.", unavailable.first { it.power == DemandText.Row.Power.LEVEL }.lines.single())
        // No part: the level follows the "None" row.
        val none = text("en").rows(pilot.copy(components = emptyList(), perComponent = emptyList(), powerLevel = level))
        assertEquals(listOf(DemandText.Row.Power.NO, DemandText.Row.Power.LEVEL), none.map { it.power })
        assertEquals("All hours", text("en").levelHoursText(level.copy(window = null, outside = false)))
        assertEquals("Weekdays 07–19, Nov–Mar", text("en").levelHoursText(level.copy(outside = false)))
    }

    @Test fun aLevelIsAFigureAbove0AndAtMost1000() {
        assertEquals(6.5, DemandText.parseLevel(" 6,5 "), 0.0)
        assertTrue(DemandText.parseLevel("0").isNaN())
        assertTrue(DemandText.parseLevel("1000,1").isNaN())
        assertTrue(DemandText.parseLevel("abc").isNaN())
        assertTrue(DemandText.parseLevel("").isNaN())
    }

    @Test fun theHourIsHeldAgainstTheLevelWhereItIsBelowTheTarget() {
        val held = pilot.copy(importTargetKw = 8.0, effectiveTargetKw = 6.0, hour = pilot.hour ?: se.sensnology.spotnav.ha.dashboard.DemandHour("2026-09-22T08:00:00+00:00", 3.1, 1.0))
        assertEquals("This hour: 3.1 of 6.0 kW – the power level (import target 8.0 kW)", text("en").hourLine(held))
    }
}
