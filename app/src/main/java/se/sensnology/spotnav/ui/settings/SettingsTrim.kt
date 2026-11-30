package se.sensnology.spotnav.ui.settings

import android.content.Intent
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import se.sensnology.spotnav.R
import se.sensnology.spotnav.ha.dashboard.DashboardGridTariff
import se.sensnology.spotnav.ha.dashboard.DemandBlock
import se.sensnology.spotnav.ha.dashboard.GridTariffFee
import se.sensnology.spotnav.ha.heat.HeatWaterHeater
import se.sensnology.spotnav.ha.heat.HeatZone
import se.sensnology.spotnav.ha.site.HeatWaterHeaterSetting
import se.sensnology.spotnav.ha.site.SitePriority
import se.sensnology.spotnav.ui.common.ViewScope
import se.sensnology.spotnav.ui.common.cardWords
import se.sensnology.spotnav.ui.common.settingRow
import se.sensnology.spotnav.ui.common.fold
import se.sensnology.spotnav.ui.site.SitePreferences
import se.sensnology.spotnav.vehicles.VehicleIdentification

/**
 * What the paired Settings show above a fold, behind it, or not at all, so the page stays short: the setup Home
 * Assistant holds is one line saying so, a niche row waits under "Visa mer", and the price's unset fees under "Fler
 * avgifter" as the card has them. A row that says something is wrong always stays in view. Pure.
 */
internal object SettingsTrim {
    // ---- the price: the card's "More fees" (`price-section.ts`)

    /** A fee counts as set while it is held in the area's price or on with a figure; off or unset, it is folded. */
    fun feeSet(fee: GridTariffFee?): Boolean =
        fee == null || fee.policy == "included" || (fee.policy != "off" && fee.effectiveValue != null)

    /** The percentage of spot by its own fee; the high-load fee and its hours by the high-load fee. */
    fun tariffRowShown(block: DashboardGridTariff, key: GridTariffText.Key): Boolean =
        feeSet(if (key == GridTariffText.Key.PERCENT) block.transferPercent else block.transferHigh)

    fun supplierRowShown(block: DashboardGridTariff, key: GridTariffText.Supplier): Boolean = feeSet(
        when (key) {
            GridTariffText.Supplier.MARKUP -> block.supplierMarkup
            GridTariffText.Supplier.SELL_ADJUSTMENT -> block.sellAdjustment
            GridTariffText.Supplier.SELL_FIXED -> block.sellFixed
        }
    )

    /** The demand charge's rows while it has a part or a power level; adding a power level is always folded. */
    fun demandRowShown(demand: DemandBlock?, power: DemandText.Row.Power): Boolean =
        power != DemandText.Row.Power.ADD && demand != null && (demand.components.isNotEmpty() || demand.powerLevel != null)

    // ---- setup rows: only while something is wrong

    /** A car's plug or location sensor is Home Assistant's setup: shown only while it is missing or must be chosen. */
    fun sourceShown(text: VehicleIdentification.SourceText): Boolean =
        text == VehicleIdentification.SourceText.NotFound || text == VehicleIdentification.SourceText.Choose

    /** A zone SpotNav sets is shown only while it waits on something (an automation, a missing reading). */
    fun zoneShown(zone: HeatZone?): Boolean {
        val control = zone?.control ?: return false
        return control.enabled && control.state !in QUIET_STATES
    }

    /** The water heater SpotNav switches is shown only while it waits on something or its meter has no reading. */
    fun waterHeaterShown(setting: HeatWaterHeaterSetting?, status: HeatWaterHeater?): Boolean {
        if (setting?.control != true || status == null) return false
        return status.meterWaiting || status.state !in QUIET_STATES
    }

    private val QUIET_STATES = setOf("off", "verifying", "running")

    // ---- the priority list, in the cards of its loads

    /** The list's kinds each card shows its place for; a charger's is matched by its own name. */
    val PRIORITY_KINDS: Map<String, Set<String>> = mapOf(
        "heat" to setOf("heat", "cooling", "water_heater"),
        "pool" to setOf("pool_circulation", "pool_heat"),
        "spa" to setOf("spa", "spa_idle"),
        "sauna" to setOf("sauna"),
        "battery" to setOf("battery")
    )

    /** One place in the list: [row] and its number from the top ([place], 1 first) of [total]. */
    data class Place(val row: SitePriority.Row, val place: Int, val total: Int)

    /** The places of [kinds] in [list], in the list's order; none without a list. */
    fun places(list: SitePriority?, kinds: Set<String>): List<Place> {
        val rows = list?.rows.orEmpty()
        return rows.mapIndexedNotNull { index, row -> if (row.kind in kinds) Place(row, index + 1, rows.size) else null }
    }

    /**
     * The charger's place: the row by the charger's name, or the only charger row when the list has one; `null`
     * where neither finds it.
     */
    fun chargerPlace(list: SitePriority?, name: String?): Place? {
        val chargers = places(list, setOf("charger"))
        val wanted = name?.trim()?.takeIf { it.isNotEmpty() }
        return chargers.firstOrNull { wanted != null && it.row.name?.trim() == wanted } ?: chargers.singleOrNull()
    }

    // ---- where Home Assistant is opened

    /** The SpotNav integration's page in the paired Home Assistant at [base]; `null` without an http(s) address. */
    fun homeAssistantPage(base: String?): String? {
        val address = base?.trim()?.trimEnd('/') ?: return null
        if (!address.startsWith("http://") && !address.startsWith("https://")) return null
        return "$address$INTEGRATION_PATH"
    }

    const val INTEGRATION_PATH = "/config/integrations/integration/spotnav"
}

/**
 * The one line that stands for the setup Home Assistant holds: "Ändras i Home Assistant", and where the app is paired
 * "Öppna Home Assistant" after it, which opens the SpotNav integration there (the Companion app takes the link when
 * it is installed).
 */
internal fun ViewScope.changedInHomeAssistant(parent: LinearLayout, base: String?) {
    val said = t(R.string.settings_changed_in_home_assistant)
    val page = SettingsTrim.homeAssistantPage(base)
    val view = TextView(context).apply { textSize = 13f; setTextColor(muted); setPadding(0, dp(6), 0, dp(2)) }
    if (page == null) {
        view.text = said
    } else {
        val link = t(R.string.ha_price_open_home_assistant)
        view.text = SpannableString("$said $link").apply {
            setSpan(object : ClickableSpan() {
                override fun onClick(widget: View) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }
                }
            }, said.length + 1, said.length + 1 + link.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        view.movementMethod = LinkMovementMethod.getInstance()
    }
    parent.addView(view)
}

/** A fold in the settings whose open state this phone remembers by [key]; it starts closed. */
internal fun ViewScope.settingsFold(parent: LinearLayout, key: String, title: String, body: LinearLayout) {
    val preferences = SitePreferences.of(context)
    val open = runCatching { preferences.flag(FOLD_SCOPE, key, false) }.getOrDefault(false)
    fold(parent, title, body, open) { shown -> runCatching { preferences.setFlag(FOLD_SCOPE, key, shown) } }
}

/** A "Visa mer" fold under a card's rows, holding its niche rows. */
internal fun ViewScope.showMoreFold(parent: LinearLayout, key: String, body: LinearLayout) =
    settingsFold(parent, "more.$key", t(R.string.settings_show_more), body)

/** A detached column the rows of a fold are drawn into before it is placed. */
internal fun ViewScope.foldBody() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

private const val FOLD_SCOPE = "settings"

/**
 * "No export at negative prices", read only as the card shows it to someone who is no administrator: on or off with
 * what it does, while off what exporting at a negative price cost lately, the beta note for an untested brand and at
 * most one line the person can act on (always in view).
 */
internal fun ViewScope.exportRows(body: LinearLayout, block: se.sensnology.spotnav.ha.site.ExportCurtail, text: SiteSettingsText) {
    val words = cardWords()
    settingRow(
        body, words.say("exportCurtail.title"), words.say(if (block.enabled) "settings.value.on" else "settings.value.off"),
        words.say("exportCurtail.help")
    )
    listOfNotNull(text.exportSaving(block), text.exportBeta(block), text.exportNeed(block)).forEach {
        body.addView(TextView(context).apply { this.text = it; textSize = 13f; setTextColor(muted); setPadding(0, dp(4), 0, dp(4)) })
    }
}

/** A load's places in the site's priority list: "Prioritet 2 av 7", named by the load where a card has several. */
internal fun ViewScope.priorityRows(body: LinearLayout, places: List<SettingsTrim.Place>) {
    val words = cardWords()
    val title = words.say("site.priority.title")
    for (place in places) {
        val label = if (places.size == 1) title else "$title · ${SitePriorityText.label(words, place.row)}"
        settingRow(body, label, t(R.string.priority_place, place.place, place.total))
    }
}
