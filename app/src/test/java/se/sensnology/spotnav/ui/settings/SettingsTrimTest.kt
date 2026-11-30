package se.sensnology.spotnav.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.sensnology.spotnav.ha.dashboard.DashboardGridTariff
import se.sensnology.spotnav.ha.dashboard.DemandBlock
import se.sensnology.spotnav.ha.dashboard.DemandComponent
import se.sensnology.spotnav.ha.dashboard.GridTariffFee
import se.sensnology.spotnav.ha.dashboard.HighLoadWindow
import se.sensnology.spotnav.ha.dashboard.PowerLevel
import se.sensnology.spotnav.ha.heat.HeatWaterHeater
import se.sensnology.spotnav.ha.heat.HeatZone
import se.sensnology.spotnav.ha.heat.HeatZoneControl
import se.sensnology.spotnav.ha.site.HeatWaterHeaterSetting
import se.sensnology.spotnav.ha.site.SitePriority
import se.sensnology.spotnav.vehicles.VehicleIdentification.SourceText

/**
 * What the shortened settings keep in view, fold or leave to Home Assistant: the price's "Fler avgifter" by the card's
 * rule (`price-section.ts`), the setup rows that stay only while something is wrong, the priority list's places in the
 * cards of its loads, and the address the "Ändras i Home Assistant" line opens.
 */
class SettingsTrimTest {
    private fun fee(policy: String, value: Double?) = GridTariffFee(policy, value, value, "öre/kWh")

    private fun block(
        percent: GridTariffFee = fee("off", null),
        high: GridTariffFee = fee("off", null),
        markup: GridTariffFee? = null,
        sellFixed: GridTariffFee? = null
    ) = DashboardGridTariff(
        entryId = "e", writeRevision = 1, transferPercent = percent, transferHigh = high, highLoadWindow = null,
        demand = null, writable = true, supplierMarkup = markup, sellFixed = sellFixed
    )

    private fun demand(parts: Int = 0, level: Boolean = false) = DemandBlock(
        components = List(parts) { DemandComponent(null, 3, 50.0, 30.0) }, available = true, reason = null, priceUnit = "kr/kW",
        perComponent = emptyList(), hour = null, importTargetKw = null,
        powerLevel = if (level) PowerLevel(10.0, HighLoadWindow("weekdays", 11, 3, 7, 19), true) else null
    )

    // ---- the price's fold

    @Test fun aFeeThatIsSetStaysAndOneOffOrUnsetIsFolded() {
        assertTrue(SettingsTrim.feeSet(fee("manual", 12.0)))
        assertTrue(SettingsTrim.feeSet(fee("included", null)))
        assertFalse(SettingsTrim.feeSet(fee("off", 12.0)))
        // On without a figure is not set.
        assertFalse(SettingsTrim.feeSet(fee("manual", null)))
        // A fee Home Assistant does not send stays in view, as on the card.
        assertTrue(SettingsTrim.feeSet(null))
    }

    @Test fun theHighLoadHoursFollowTheHighLoadFee() {
        val on = block(high = fee("manual", 20.0))
        assertTrue(SettingsTrim.tariffRowShown(on, GridTariffText.Key.HIGH))
        assertTrue(SettingsTrim.tariffRowShown(on, GridTariffText.Key.WINDOW))
        assertFalse(SettingsTrim.tariffRowShown(on, GridTariffText.Key.PERCENT))
        val percent = block(percent = fee("manual", 5.0))
        assertTrue(SettingsTrim.tariffRowShown(percent, GridTariffText.Key.PERCENT))
        assertFalse(SettingsTrim.tariffRowShown(percent, GridTariffText.Key.WINDOW))
    }

    @Test fun theSuppliersFiguresAreFoldedWhileOff() {
        val tariff = block(markup = fee("manual", 4.0), sellFixed = fee("off", null))
        assertTrue(SettingsTrim.supplierRowShown(tariff, GridTariffText.Supplier.MARKUP))
        assertFalse(SettingsTrim.supplierRowShown(tariff, GridTariffText.Supplier.SELL_FIXED))
    }

    @Test fun theDemandChargeIsFoldedUntilItHasAPartOrALevelAndAddingALevelAlwaysIs() {
        val none = DemandText.Row.Power.NO
        assertFalse(SettingsTrim.demandRowShown(demand(), none))
        assertTrue(SettingsTrim.demandRowShown(demand(parts = 1), none))
        assertTrue(SettingsTrim.demandRowShown(demand(level = true), DemandText.Row.Power.LEVEL))
        assertFalse(SettingsTrim.demandRowShown(demand(parts = 2), DemandText.Row.Power.ADD))
        assertFalse(SettingsTrim.demandRowShown(null, none))
    }

    // ---- setup rows: in view only while something is wrong

    @Test fun aCarsSensorShowsOnlyWhileMissingOrToBeChosen() {
        assertTrue(SettingsTrim.sourceShown(SourceText.NotFound))
        assertTrue(SettingsTrim.sourceShown(SourceText.Choose))
        assertFalse(SettingsTrim.sourceShown(SourceText.Named("Plug")))
        assertFalse(SettingsTrim.sourceShown(SourceText.None))
    }

    private fun zone(enabled: Boolean, state: String) =
        HeatZone("climate.a", "A", "floor", HeatZoneControl(enabled, state, "automation", null, null, null, "Night"))

    @Test fun aZoneShowsOnlyWhileItWaits() {
        assertTrue(SettingsTrim.zoneShown(zone(true, "waiting")))
        for (state in listOf("off", "verifying", "running")) assertFalse(state, SettingsTrim.zoneShown(zone(true, state)))
        assertFalse(SettingsTrim.zoneShown(zone(false, "waiting")))
        assertFalse(SettingsTrim.zoneShown(HeatZone("climate.a", "A", "floor", null)))
        assertFalse(SettingsTrim.zoneShown(null))
    }

    private fun heater(state: String, meterWaiting: Boolean = false) = HeatWaterHeater(
        "switch.vvb", "VVB", true, "metered", state, null, null, null, emptyList(), true, null, meterWaiting
    )

    @Test fun theWaterHeaterShowsOnlyWhileItWaitsOrItsMeterHasNoReading() {
        val controlled = HeatWaterHeaterSetting("switch.vvb", control = true, tankSensor = null)
        assertTrue(SettingsTrim.waterHeaterShown(controlled, heater("waiting")))
        assertTrue(SettingsTrim.waterHeaterShown(controlled, heater("running", meterWaiting = true)))
        assertFalse(SettingsTrim.waterHeaterShown(controlled, heater("running")))
        // Only watched: nothing SpotNav does can wait.
        assertFalse(SettingsTrim.waterHeaterShown(controlled.copy(control = false), heater("waiting")))
        assertFalse(SettingsTrim.waterHeaterShown(controlled, null))
    }

    // ---- the priority list in the cards of its loads

    private val list = SitePriority(
        listOf(
            SitePriority.Row("heat", "heat", null),
            SitePriority.Row("charger:a", "charger", "Garage"),
            SitePriority.Row("battery", "battery", null),
            SitePriority.Row("pool_heat", "pool_heat", null),
            SitePriority.Row("water_heater", "water_heater", null)
        )
    )

    @Test fun eachCardShowsTheWholeListsPlacesOfItsLoads() {
        val heat = SettingsTrim.places(list, SettingsTrim.PRIORITY_KINDS.getValue("heat"))
        assertEquals(listOf(1 to 5, 5 to 5), heat.map { it.place to it.total })
        assertEquals(listOf(3), SettingsTrim.places(list, SettingsTrim.PRIORITY_KINDS.getValue("battery")).map { it.place })
        assertEquals(listOf(4), SettingsTrim.places(list, SettingsTrim.PRIORITY_KINDS.getValue("pool")).map { it.place })
        assertEquals(emptyList<SettingsTrim.Place>(), SettingsTrim.places(null, SettingsTrim.PRIORITY_KINDS.getValue("heat")))
    }

    @Test fun everyKindOfTheListHasACard() {
        val placed = SettingsTrim.PRIORITY_KINDS.values.flatten().toSet() + "charger"
        assertEquals(SitePriority.KINDS.toSet(), placed)
    }

    @Test fun theChargerIsFoundByItsNameOrAsTheOnlyOne() {
        assertEquals(2, SettingsTrim.chargerPlace(list, "Garage")?.place)
        // The only charger in the list, whatever the app calls it.
        assertEquals(2, SettingsTrim.chargerPlace(list, "Laddboxen")?.place)
        val two = SitePriority(list.rows + SitePriority.Row("charger:b", "charger", "Uppfart"))
        assertEquals(6, SettingsTrim.chargerPlace(two, "Uppfart")?.place)
        assertNull(SettingsTrim.chargerPlace(two, "Okänd"))
        assertNull(SettingsTrim.chargerPlace(null, "Garage"))
    }

    // ---- where Home Assistant is opened

    @Test fun theLineOpensTheIntegrationInThePairedHomeAssistant() {
        assertEquals(
            "http://homeassistant.local:8123/config/integrations/integration/spotnav",
            SettingsTrim.homeAssistantPage(" http://homeassistant.local:8123/ ")
        )
        assertEquals("https://ha.example/config/integrations/integration/spotnav", SettingsTrim.homeAssistantPage("https://ha.example"))
        // Not paired, or no web address: the line without a link.
        assertNull(SettingsTrim.homeAssistantPage(null))
        assertNull(SettingsTrim.homeAssistantPage(""))
        assertNull(SettingsTrim.homeAssistantPage("homeassistant.local"))
    }
}
