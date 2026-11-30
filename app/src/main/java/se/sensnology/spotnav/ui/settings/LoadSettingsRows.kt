package se.sensnology.spotnav.ui.settings

import se.sensnology.spotnav.ha.heat.HeatLoads
import se.sensnology.spotnav.ha.site.HeatLoadSettings
import se.sensnology.spotnav.ha.site.HeatSettings
import se.sensnology.spotnav.ui.common.CardWords
import se.sensnology.spotnav.ui.site.HeatLoadsText
import se.sensnology.spotnav.ui.site.SiteText
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * The Pool, Spa and Bastu sections of the settings, from what the card's `loadSettingsSections` (`heat-view.ts`) lists:
 * each only where the load is set up, with one row saying whether SpotNav controls it or only watches it, the line
 * under it on what SpotNav would do, and a relay sauna's missing safety measure, which always stays in view. The rest
 * (entities, filtering, powers, "Mellan baden", the control opt-ins) is an administrator's in Home Assistant, said
 * there in one line. Pure.
 */
internal class LoadSettingsRows(private val words: CardWords, private val locale: Locale) {
    data class Row(val label: String, val value: String)

    /**
     * One section: [kind] `pool`, `spa` or `sauna`, its title, its [status] row, the [warnings] that stay in view and
     * the line under them (or `null`).
     */
    data class Section(val kind: String, val title: String, val status: Row, val warnings: List<Row>, val help: String?)

    private fun controlled(title: String, on: Boolean) =
        Row(title, words.say(if (on) "heat.settings.zoneControlled" else "heat.settings.zoneWatched"))

    fun sections(settings: HeatSettings): List<Section> {
        val said = HeatLoadsText(SiteText(words, locale), settings.now ?: Instant.now(), settings.zone ?: ZoneId.systemDefault())
        return listOfNotNull(
            settings.pool?.let { pool(it, settings.poolStatus, said) },
            settings.spa?.let { spa(it, settings.spaStatus, said) },
            settings.sauna?.let { sauna(it, settings.saunaStatus, said) }
        )
    }

    private fun pool(pool: HeatLoadSettings.Pool, status: HeatLoads.Pool?, said: HeatLoadsText): Section {
        val title = words.say("heat.settings.section.pool")
        // The heat pump is only ever SpotNav's with a circulation pump chosen.
        val on = pool.circulation != null && (pool.controlCirculation || (pool.heatPump != null && pool.controlHeatPump))
        val help = status?.let { said.poolWouldShown(it, withStatus = false) ?: said.poolStatus(it) }
        return Section("pool", title, controlled(title, on), emptyList(), help)
    }

    private fun spa(spa: HeatLoadSettings.Spa, status: HeatLoads.Deadline?, said: HeatLoadsText): Section {
        val title = words.say("heat.settings.section.spa")
        val on = spa.family in HeatLoadSettings.SPA_CONTROLLABLE && spa.control
        return Section("spa", title, controlled(title, on), emptyList(), status?.let { said.deadlineWouldShown(it, withStatus = false) })
    }

    private fun sauna(sauna: HeatLoadSettings.Sauna, status: HeatLoads.Deadline?, said: HeatLoadsText): Section {
        val title = words.say("heat.settings.section.sauna")
        val on = HeatLoadSettings.saunaControllable(sauna) && sauna.control
        // A relay sauna without its declared safety measure is a safety matter: it stays in view.
        val warnings = if (sauna.family == "relay" && !sauna.safetyDeclared) {
            listOf(Row(words.say("heat.settings.saunaSafety"), words.say("heat.settings.saunaSafetyNo")))
        } else emptyList()
        return Section("sauna", title, controlled(title, on), warnings, status?.let { said.deadlineWouldShown(it, withStatus = false) })
    }
}
