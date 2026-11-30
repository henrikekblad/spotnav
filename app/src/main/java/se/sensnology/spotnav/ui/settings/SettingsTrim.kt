package se.sensnology.spotnav.ui.settings

import android.widget.LinearLayout
import se.sensnology.spotnav.R
import se.sensnology.spotnav.ha.dashboard.DashboardGridTariff
import se.sensnology.spotnav.ha.dashboard.DemandBlock
import se.sensnology.spotnav.ha.dashboard.GridTariffFee
import se.sensnology.spotnav.ha.heat.HeatWaterHeater
import se.sensnology.spotnav.ha.heat.HeatZone
import se.sensnology.spotnav.ha.site.HeatWaterHeaterSetting
import se.sensnology.spotnav.ui.common.ViewScope
import se.sensnology.spotnav.ui.common.fold
import se.sensnology.spotnav.ui.site.SitePreferences
import se.sensnology.spotnav.vehicles.VehicleIdentification

/**
 * What the paired Settings show above a fold, behind it, or not at all, so the page stays short: a niche row waits under "Visa mer", and the
 * price's unset fees under "Fler avgifter" as the card has them. A row that says something is wrong always stays in view. Pure.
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
