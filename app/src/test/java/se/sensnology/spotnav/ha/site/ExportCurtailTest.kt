package se.sensnology.spotnav.ha.site

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.sensnology.spotnav.ha.house.SiteRead
import se.sensnology.spotnav.testing.HaFixtures
import se.sensnology.spotnav.ui.settings.SiteSettingsText

/** "No export at negative prices" as `get_site_settings_view` states it (read, not shown in the app). */
class ExportCurtailTest {
    private fun view(name: String): SiteView = (SiteViewRead.answer(200, HaFixtures.json("webhook/$name").toString()) as SiteRead.Read).value

    private fun found(edit: JSONObject.() -> Unit = {}): ExportCurtail {
        val json = HaFixtures.json("webhook/site_webhook_get_site_settings_view.json")
        json.getJSONObject("export_curtail").apply { put("found", true); put("brand", "sigenergy"); put("state", "off") }.apply(edit)
        return (SiteViewRead.decode(json) as SiteRead.Read).value.exportCurtail!!
    }

    @Test fun everyVendoredViewHasTheBlockAndTheListBesideIt() {
        for (name in listOf("get_site_settings_view_success.json", "get_site_settings_view_priority.json", "site_webhook_get_site_settings_view.json")) {
            val block = view(name).exportCurtail!!
            assertFalse(name, block.found)
            assertEquals(name, "no_control", block.state)
            assertEquals(name, 30, block.saving.days)
        }
        assertEquals(7, view("get_site_settings_view_priority.json").priority!!.rows.size)
        assertNull(view("get_site_settings_view_priority.json").exportCurtail!!.saving.majorUnit)
        assertEquals("get_site_settings_view", SiteViewRead.payload().getString("action"))
    }

    @Test fun aHomeAssistantBeforeItHasNoBlockAndAMistypedOneIsNoView() {
        val old = HaFixtures.json("webhook/get_site_settings_view_success.json").apply { remove("export_curtail") }
        assertNull((SiteViewRead.decode(old) as SiteRead.Read).value.exportCurtail)
        val notRunning = HaFixtures.json("webhook/get_site_settings_view_success.json").put("export_curtail", JSONObject.NULL)
        assertNull((SiteViewRead.decode(notRunning) as SiteRead.Read).value.exportCurtail)
        fun broken(edit: JSONObject.() -> Unit) =
            SiteViewRead.decode(HaFixtures.json("webhook/get_site_settings_view_success.json").apply { getJSONObject("export_curtail").apply(edit) })
        assertTrue(broken { put("enabled", "yes") } is SiteRead.Failed)
        assertTrue(broken { remove("saving") } is SiteRead.Failed)
        assertTrue(broken { getJSONObject("saving").put("minor", "8") } is SiteRead.Failed)
        // An unknown key is not looked at.
        assertTrue(broken { put("schedule", "always") } is SiteRead.Read)
        assertEquals(SiteRead.Failed("spotnav_no_site"), SiteViewRead.answer(400, """{"ok": false, "error": "spotnav_no_site"}"""))
    }

    @Test fun brandsAreNamedAsTheCardNamesThem() {
        assertEquals("Deye / Sunsynk", SiteSettingsText.brandName("deye"))
        assertEquals("Victron", SiteSettingsText.brandName("victron"))
    }
}
