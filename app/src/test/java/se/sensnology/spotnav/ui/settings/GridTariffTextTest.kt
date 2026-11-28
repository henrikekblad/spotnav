package se.sensnology.spotnav.ui.settings

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.sensnology.spotnav.ha.dashboard.DashboardGridTariff
import se.sensnology.spotnav.ha.dashboard.HighLoadWindow
import se.sensnology.spotnav.testing.CardStringsXml
import se.sensnology.spotnav.ui.common.CardStrings
import java.util.Locale

/** The grid tariff's rows beside the grid fee, worded as the card's `grid-tariff.ts` words them. */
class GridTariffTextTest {
    private fun text(language: String = "sv") = GridTariffText(CardStringsXml.words(language), Locale.forLanguageTag(language))

    private fun block(percent: String, high: String, window: String?) = DashboardGridTariff.parse(JSONObject("""
        {"entry_id": "price_a", "write_revision": 3, "transfer_percent": $percent, "transfer_high": $high,
         "high_load_window": ${window ?: "null"}, "writable": true}
    """))!!

    private val off = """{"policy": "off", "explicit_value": null, "effective_value": null, "unit": "%"}"""
    private val percent = """{"policy": "manual", "explicit_value": 5.5, "effective_value": 5.5, "unit": "%"}"""
    private val high = """{"policy": "manual", "explicit_value": 53.0, "effective_value": 53.0, "unit": "öre/kWh"}"""
    private val highOff = """{"policy": "off", "explicit_value": 53.0, "effective_value": null, "unit": "öre/kWh"}"""
    private val included = """{"policy": "included", "explicit_value": null, "effective_value": null, "unit": "%"}"""
    private val window = """{"days": "weekdays", "from_month": 11, "to_month": 3, "from_hour": 7, "to_hour": 19}"""

    @Test fun everyCardKeyIsInEveryLanguage() {
        for (language in CardStringsXml.LANGUAGES) {
            val table = CardStringsXml.strings(language)
            for (key in CardStrings.IDS.keys) assertTrue("$language has no $key", !table[CardStrings.resourceName(key)].isNullOrBlank())
        }
    }

    @Test fun bothFeesAndTheirHours() {
        val rows = text().rows(block(percent, high, window))
        assertEquals(listOf("Nätavgift, % av spotpriset" to "5,5 %", "Nätavgift under höglasttid" to "53 öre/kWh", "Höglasttid" to "Vardagar 07–19, nov–mar"),
            rows.map { it.label to it.value })
        assertTrue(rows.none { it.included })
    }

    @Test fun theHoursAreLeftOutWhileTheFeeIsOffAndNoneAreStored() {
        val rows = text().rows(block(off, highOff, null))
        assertEquals(listOf("Av", "Av"), rows.map { it.value })
        assertEquals("Inte inställt", text().rows(block(off, high.replace("53.0, \"effective", "53.0, \"effective"), null)).last().value)
        // Stored hours are shown although the fee is off.
        assertEquals(3, text().rows(block(off, highOff, window)).size)
    }

    @Test fun aPriceThatIncludesTheGridFeeLocksTheRows() {
        val rows = text().rows(block(included, included.replace("%", "öre/kWh"), window))
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.included && it.value == "Ingår i priset" })
    }

    @Test fun theSuppliersFiguresAreRowsOnlyWhereHomeAssistantSendsThem() {
        assertTrue(text().supplierRows(block(off, highOff, null)).isEmpty())
        val json = JSONObject("""
            {"entry_id": "price_a", "write_revision": 3, "transfer_percent": $off, "transfer_high": $highOff,
             "high_load_window": null, "writable": true, "sells": false,
             "supplier_markup": {"policy": "manual", "explicit_value": 6.5, "effective_value": 6.5, "unit": "öre/kWh"},
             "sell_adjustment": {"policy": "off", "explicit_value": null, "effective_value": null, "unit": "öre/kWh"}}
        """)
        // Nothing is sold and no figure is stored: only the markup.
        assertEquals(listOf("Påslag från elhandlaren" to "6,5 öre/kWh"), text().supplierRows(DashboardGridTariff.parse(json)).map { it.label to it.value })
        json.put("sells", true)
        assertEquals(
            listOf("Supplier markup" to "6.5 öre/kWh", "Extra for sold power" to "Off"),
            text("en").supplierRows(DashboardGridTariff.parse(json)).map { it.label to it.value }
        )
    }

    @Test fun theFixedSellPriceIsAThirdSupplierRowAndTheFeeBandsAreReadOnlyRows() {
        val json = JSONObject("""
            {"entry_id": "price_a", "write_revision": 3, "transfer_percent": $off, "transfer_high": $high,
             "high_load_window": null, "writable": true, "sells": true,
             "supplier_markup": {"policy": "off", "explicit_value": null, "effective_value": null, "unit": "öre/kWh"},
             "sell_adjustment": {"policy": "off", "explicit_value": null, "effective_value": null, "unit": "öre/kWh"},
             "sell_fixed": {"policy": "manual", "explicit_value": 45.0, "effective_value": 45.0, "unit": "öre/kWh"},
             "fee_bands": [
               {"name": "HT", "days": "weekdays", "from_month": 10, "to_month": 3, "start": "17:00", "end": "20:45", "fee": 14.0},
               {"name": "", "days": "weekends", "from_month": 1, "to_month": 12, "start": "22:00", "end": "06:00", "fee": 3.5}]}
        """)
        val block = DashboardGridTariff.parse(json)!!
        val rows = text("en").supplierRows(block)
        assertEquals(listOf("Fixed price for sold power" to "45 öre/kWh"), rows.filter { it.key == GridTariffText.Supplier.SELL_FIXED }.map { it.label to it.value })
        assertTrue(rows.all { it.help.isNotEmpty() })
        assertEquals(
            listOf("Grid fee band HT" to "Weekdays 17:00–20:45, Oct–Mar: 14 öre/kWh", "Grid fee band" to "Weekends 22:00–06:00, all year: 3.5 öre/kWh"),
            text("en").feeBandRows(block)
        )
        // A body naming the fixed price turns it off with its figure kept, and leaves the other figures to Home Assistant.
        val body = block.bodyWithSellFixed(null)
        assertEquals(false, body.getJSONObject("sell_fixed").getBoolean("enabled"))
        assertEquals(45.0, body.getJSONObject("sell_fixed").getDouble("value"), 0.0)
        assertTrue(!body.has("fee_bands") && !body.has("supplier_markup"))
        assertEquals(12.5, block.bodyWithSellFixed(12.5).getJSONObject("sell_fixed").getDouble("value"), 0.0)
        // Nothing sold and no figure stored: the fixed price's row is left out as the sale figure's is.
        json.put("sells", false).put("sell_fixed", JSONObject("""{"policy": "off", "explicit_value": null, "effective_value": null, "unit": "öre/kWh"}"""))
        assertTrue(text("en").supplierRows(DashboardGridTariff.parse(json)).none { it.key == GridTariffText.Supplier.SELL_FIXED })
        // A band this app cannot read leaves no block at all, as the card's decoder does.
        json.getJSONArray("fee_bands").getJSONObject(0).put("start", "7:00")
        assertTrue(DashboardGridTariff.parse(json) == null)
        // A price that includes the grid fee shows no bands.
        assertTrue(text("en").feeBandRows(DashboardGridTariff.parse(JSONObject("""{"entry_id": "p", "write_revision": 1,
            "transfer_percent": $included, "transfer_high": ${included.replace("%", "öre/kWh")}, "high_load_window": null, "writable": true,
            "sell_fixed": {"policy": "off", "explicit_value": null, "effective_value": null, "unit": "öre/kWh"},
            "fee_bands": [{"name": "", "days": "all", "from_month": 1, "to_month": 12, "start": "00:00", "end": "24:00", "fee": 1.0}]}"""))).isEmpty())
    }

    @Test fun windowsAreWordedAsTheCardDoes() {
        assertEquals("Mon–Sat 22–06, all year", text("en").windowText(HighLoadWindow("mon_sat", 1, 12, 22, 6)))
        assertEquals("Alla dagar 06–22, jan", text().windowText(HighLoadWindow("all", 1, 1, 6, 22)))
    }
}
