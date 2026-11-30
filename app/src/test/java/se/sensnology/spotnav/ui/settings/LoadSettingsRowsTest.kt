package se.sensnology.spotnav.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.sensnology.spotnav.ha.house.SiteRead
import se.sensnology.spotnav.ha.site.HeatLoadSettings
import se.sensnology.spotnav.ha.site.HeatSettings
import se.sensnology.spotnav.ha.site.HeatSettingsRead
import se.sensnology.spotnav.testing.CardStringsXml
import se.sensnology.spotnav.testing.HaFixtures
import java.util.Locale

/** The Pool, Spa and Bastu settings sections, read only, from `get_heat`'s `config` as the card lists them. */
class LoadSettingsRowsTest {
    private fun read(path: String): HeatSettings = (HeatSettingsRead.decode(HaFixtures.json(path)) as SiteRead.Read).value

    private val sv = LoadSettingsRows(CardStringsXml.words("sv"), Locale.forLanguageTag("sv"))

    @Test fun theStoredBlocksDecode() {
        val settings = read("heat_card/controlled.json")
        assertEquals(
            HeatLoadSettings.Pool("climate.poolpump", "switch.pool_cirkulation", "sensor.pool_vatten", null, 1.6, null, controlHeatPump = false, controlCirculation = true),
            settings.pool
        )
        assertEquals(HeatLoadSettings.Spa("climate.spa", "balboa", 30.0, 3.0, false), settings.spa)
        assertEquals(HeatLoadSettings.Sauna("switch.bastu", "relay", 9.0, safetyDeclared = false, control = false), settings.sauna)
        assertTrue(settings.spaStatus != null && settings.poolStatus != null)
        // The webhook's answer of a site without them: no sections.
        val plain = read("webhook/get_heat_success.json")
        assertNull(plain.pool)
        assertEquals(emptyList<LoadSettingsRows.Section>(), sv.sections(plain))
    }

    @Test fun eachSetUpLoadShowsOneStatusRowAndItsPlanLine() {
        val sections = sv.sections(read("heat_card/controlled.json")).associateBy { it.kind }
        assertEquals(listOf("pool", "spa", "sauna"), sections.keys.toList())
        // The pool's circulation is SpotNav's: controlled. The spa and the sauna are only watched.
        assertEquals(LoadSettingsRows.Row("Pool", "Styrs"), sections.getValue("pool").status)
        assertEquals("Bevakas", sections.getValue("spa").status.value)
        assertEquals("Bevakas", sections.getValue("sauna").status.value)
        // The setup rows are gone: no warnings for the pool and the spa, and each keeps the line on what SpotNav would do.
        assertEquals(emptyList<LoadSettingsRows.Row>(), sections.getValue("pool").warnings)
        assertEquals(emptyList<LoadSettingsRows.Row>(), sections.getValue("spa").warnings)
        assertTrue(sections.getValue("pool").help != null && sections.getValue("spa").help != null)
    }

    @Test fun aRelaySaunaWithoutItsSafetyMeasureStaysInView() {
        val sauna = sv.sections(read("heat_card/controlled.json")).first { it.kind == "sauna" }
        assertEquals(listOf(LoadSettingsRows.Row("Aggregatets eget säkerhetsskydd", "Nej, eller vet inte")), sauna.warnings)
        // Declared: nothing to warn about.
        val declared = read("heat_card/controlled.json").let { it.copy(sauna = it.sauna!!.copy(safetyDeclared = true)) }
        assertEquals(emptyList<LoadSettingsRows.Row>(), sv.sections(declared).first { it.kind == "sauna" }.warnings)
    }
}
