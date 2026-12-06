package se.sensnology.spotnav.ha.dashboard

import org.json.JSONArray
import org.json.JSONObject

/**
 * The hours a high-load fee or a demand-charge part counts, on the area's clock (the card's `HighLoadWindow`): on
 * [days] (`all`, `weekdays` Monday to Friday, `mon_sat`), from [fromMonth] to [toMonth] (1-12, both included, wrapping
 * over the new year), whole hours [fromHour] 0-23 to [toHour] 1-24, wrapping over midnight when [fromHour] is after
 * [toHour] (never equal).
 */
internal data class HighLoadWindow(val days: String, val fromMonth: Int, val toMonth: Int, val fromHour: Int, val toHour: Int) {
    /** All twelve months, however the range is written. */
    val allYear: Boolean get() = toMonth % 12 + 1 == fromMonth

    fun toJson(): JSONObject = JSONObject()
        .put("days", days).put("from_month", fromMonth).put("to_month", toMonth)
        .put("from_hour", fromHour).put("to_hour", toHour)

    companion object {
        val DAYS: List<String> = listOf("all", "weekdays", "mon_sat")

        /** The window the editor offers when none is stored (the card's `SUGGESTED_WINDOW`). */
        val SUGGESTED = HighLoadWindow("weekdays", 11, 3, 7, 19)

        fun parse(raw: Any?): HighLoadWindow {
            val json = raw as? JSONObject ?: bad()
            exactKeys(json, "days", "from_month", "to_month", "from_hour", "to_hour")
            val days = (json.opt("days") as? String)?.takeIf { it in DAYS } ?: bad()
            val from = whole(json.opt("from_hour"), 0, 23)
            val to = whole(json.opt("to_hour"), 1, 24)
            if (from == to) bad()
            return HighLoadWindow(days, whole(json.opt("from_month"), 1, 12), whole(json.opt("to_month"), 1, 12), from, to)
        }
    }
}

/**
 * One band of the grid fee by time of day (the card's `FeeBand`, read-only): its [name] (may be empty), the [days] it
 * counts on (`all`, `weekdays`, `mon_sat`, `weekends`, `saturday`, `sunday`; a public holiday counts as a Sunday), the
 * months [fromMonth] to [toMonth] (1-12, wrapping over the new year), [start] and [end] as quarter hours "HH:MM" on the
 * area's clock (an [end] up to "24:00"; one before the start wraps over midnight) and the [fee] in the band (the
 * area's minor unit per kWh, before VAT).
 */
internal data class FeeBand(
    val name: String,
    val days: String,
    val fromMonth: Int,
    val toMonth: Int,
    val start: String,
    val end: String,
    val fee: Double
) {
    /** All twelve months, however the range is written. */
    val allYear: Boolean get() = toMonth % 12 + 1 == fromMonth

    companion object {
        val DAYS: List<String> = listOf("all", "weekdays", "mon_sat", "weekends", "saturday", "sunday")
        private val CLOCK = Regex("^([01][0-9]|2[0-4]):[0-5][0-9]$")

        fun parse(raw: Any?): FeeBand {
            val json = raw as? JSONObject ?: bad()
            exactKeys(json, "name", "days", "from_month", "to_month", "start", "end", "fee")
            val start = text(json.opt("start")).takeIf { CLOCK.matches(it) } ?: bad()
            val end = text(json.opt("end")).takeIf { CLOCK.matches(it) } ?: bad()
            return FeeBand(
                name = text(json.opt("name")),
                days = text(json.opt("days")).takeIf { it in DAYS } ?: bad(),
                fromMonth = whole(json.opt("from_month"), 1, 12), toMonth = whole(json.opt("to_month"), 1, 12),
                start = start, end = end, fee = number(json.opt("fee"))
            )
        }
    }
}

/**
 * One part of a demand charge, as a write states it (the card's `DemandComponent`): the mean of the month's [topN]
 * highest hourly means on different days, counted in all hours ([window] `null`) or only in its own window; the price
 * per kW in winter (November to March) and summer, each `null` while unknown.
 */
internal data class DemandComponent(val window: HighLoadWindow?, val topN: Int, val winter: Double?, val summer: Double?) {
    fun toJson(): JSONObject = JSONObject()
        .put("window", window?.toJson() ?: JSONObject.NULL)
        .put("top_n", topN)
        .put("price_per_kw", JSONObject().put("winter", winter ?: JSONObject.NULL).put("summer", summer ?: JSONObject.NULL))

    companion object {
        val TOP_N: List<Int> = listOf(1, 3, 5)

        /** The most parts a demand charge may have. */
        const val MAX = 3

        fun parse(raw: Any?): DemandComponent {
            val json = raw as? JSONObject ?: bad()
            exactKeys(json, "window", "top_n", "price_per_kw")
            val topN = (json.opt("top_n") as? Number)?.toDouble()?.takeIf { it == Math.floor(it) }?.toInt()
                ?.takeIf { it in TOP_N } ?: bad()
            val prices = json.opt("price_per_kw") as? JSONObject ?: bad()
            exactKeys(prices, "winter", "summer")
            val window = json.opt("window").let { if (it == JSONObject.NULL) null else HighLoadWindow.parse(it) }
            return DemandComponent(window, topN, nonNegativeOrNull(prices.opt("winter")), nonNegativeOrNull(prices.opt("summer")))
        }
    }
}

/**
 * The price entry's power level (the card's `PowerLevel`): the hourly mean [levelKw] not to be exceeded in its hours,
 * which are all hours ([window] `null`), the hours of [window] or, with [outside], the hours it does not count.
 */
internal data class PowerLevel(val levelKw: Double, val window: HighLoadWindow?, val outside: Boolean) {
    fun toJson(): JSONObject = JSONObject()
        .put("level_kw", levelKw)
        .put("window", window?.toJson() ?: JSONObject.NULL)
        .put("outside", outside)

    companion object {
        /** The most a level may be (the card's `parseLevel`). */
        const val MAX_KW = 1000.0

        fun parse(raw: Any?): PowerLevel {
            val json = raw as? JSONObject ?: bad()
            exactKeys(json, "level_kw", "window", "outside")
            val kw = number(json.opt("level_kw")).takeIf { it > 0 && it <= MAX_KW } ?: bad()
            val window = json.opt("window").let { if (it == JSONObject.NULL) null else HighLoadWindow.parse(it) }
            val outside = json.opt("outside") as? Boolean ?: bad()
            if (outside && window == null) bad()
            return PowerLevel(kw, window, outside)
        }
    }
}

/**
 * What the site measured of its [PowerLevel] (the card's `LevelCount`): the complete hours over the level in its hours in
 * the rolling 12 months ([used], their starts in [exceeded]), how many are [allowed], whether the level holds in the
 * running hour ([countsNow]) and the start of the next hour it holds in ([nextCountedStart], `null` for none).
 */
internal data class LevelCount(
    val used: Int,
    val allowed: Int,
    val exceeded: List<String>,
    val countsNow: Boolean,
    val nextCountedStart: String?
) {
    companion object {
        fun parse(raw: Any?): LevelCount {
            val json = raw as? JSONObject ?: bad()
            exactKeys(json, "used", "allowed", "counts_now", "next_counted_start")
            return LevelCount(
                used = whole(json.opt("used"), 0, Int.MAX_VALUE),
                allowed = whole(json.opt("allowed"), 0, Int.MAX_VALUE),
                exceeded = if (json.has("exceeded")) list(json.opt("exceeded")).map(::text) else emptyList(),
                countsNow = json.opt("counts_now") as? Boolean ?: bad(),
                nextCountedStart = textOrNull(json.opt("next_counted_start"))
            )
        }
    }
}

/** A day's highest counted hour: the day it counts under, the hour's start and its mean import. */
internal data class DemandPeak(val date: String, val start: String, val kw: Double)

/** What one part bills so far this month, on the site's meter. */
internal data class DemandMonth(
    val barKw: Double?,
    val freeKw: Double?,
    val pricePerKw: Double?,
    val daysCounted: Int,
    val peaks: List<DemandPeak>
)

/** The clock hour running now: its start, the mean import over the time measured so far, and the energy so far. */
internal data class DemandHour(val start: String, val kwSoFar: Double, val kwhSoFar: Double)

/** The `grid_tariff.demand` block (since 2.4): the parts, what the site measured for them, and the import target. */
internal data class DemandBlock(
    val components: List<DemandComponent>,
    val available: Boolean,
    /** Why the site cannot measure: `no_site`, `needs_total_grid_power`; `null` while it can. */
    val reason: String?,
    /** The area's major unit per kW ("kr/kW"); `null` while the area is not listed. */
    val priceUnit: String?,
    /** Aligned with [components] while the site measures, else empty. */
    val perComponent: List<DemandMonth>,
    val hour: DemandHour?,
    val importTargetKw: Double?,
    /**
     * The level the running hour is held under (`effective_target_kw`, asked for with the `reads` value
     * `effective_target`): the import target lifted to the month's peak where a part counts the hour, else the target;
     * `null` without a target, where the site cannot measure, or from a Home Assistant that does not send it.
     */
    val effectiveTargetKw: Double? = null,
    /**
     * The price entry's power level (`power_level`, asked for with the `reads` value `power_level`); `null` for none, and
     * from a Home Assistant that does not send it.
     */
    val powerLevel: PowerLevel? = null,
    /** What the site measured of [powerLevel] (`level_count`); `null` without a level or where the site cannot measure. */
    val levelCount: LevelCount? = null,
    /**
     * What the plans do with the demand charge (`plans`, asked for with the `reads` value `demand_plans`); `null` where
     * the site cannot measure, and from a Home Assistant that does not send it.
     */
    val plans: DemandPlans? = null
)

/**
 * The demand block's `plans` (Home Assistant 3.1): whether the plans keep the month's peaks low ([acting]) or only
 * show the figures, why ([reason]: `no_ceiling`, `top_one`, `new_price`, `learning`, or a newer word), from when they
 * act at the earliest ([actsFrom], an instant), and per part the level its counted hours are kept under this month
 * ([keepUnderKw], aligned with the parts as Home Assistant read them; `null` where a part is not priced now).
 */
internal data class DemandPlans(val acting: Boolean, val reason: String?, val actsFrom: String?, val keepUnderKw: List<Double?>) {
    companion object {
        /** The block, or `null` when it cannot be read: the rows then show no plans' line rather than no tariff. */
        fun parse(raw: Any?): DemandPlans? {
            val json = raw as? JSONObject ?: return null
            val acting = when (json.opt("state")) {
                "acting" -> true
                "shadow" -> false
                else -> return null
            }
            val keep = json.opt("keep_under_kw") as? JSONArray ?: return null
            val levels = (0 until keep.length()).map { index ->
                when (val entry = keep.opt(index)) {
                    JSONObject.NULL -> null
                    is Number -> entry.toDouble().takeIf { it.isFinite() && it >= 0 } ?: return null
                    else -> return null
                }
            }
            return DemandPlans(acting, json.opt("reason") as? String, json.opt("acts_from") as? String, levels)
        }
    }
}

/** One fee of the grid tariff: `off`, `manual` or `included` (the area's price already holds the grid fee). */
internal data class GridTariffFee(val policy: String, val explicitValue: Double?, val effectiveValue: Double?, val unit: String?) {
    /** The fee as a write states it, unchanged. */
    fun toJson(): JSONObject = JSONObject()
        .put("enabled", policy == "manual")
        .put("value", explicitValue ?: JSONObject.NULL)
}

/**
 * The dashboard's `grid_tariff` block (asked for with the `reads` value `grid_tariff`): the electricity price's grid
 * tariff (a percentage of spot, a high-load fee and its hours) and, since 2.4, its demand charge with the site's import
 * target. Read strictly, as the card does: a block this
 * app cannot read is no block at all.
 */
internal data class DashboardGridTariff(
    val entryId: String,
    /** The electricity price's write counter, which a write names. */
    val writeRevision: Int,
    val transferPercent: GridTariffFee,
    val transferHigh: GridTariffFee,
    val highLoadWindow: HighLoadWindow?,
    /** `null` from a Home Assistant before the demand charge: the tariff is then written without it. */
    val demand: DemandBlock?,
    val writable: Boolean,
    /**
     * The electricity supplier's markup on each bought kWh, before VAT (`supplier_markup`, asked for with the `reads`
     * value `supplier_fees`); `null` from a Home Assistant before 3.0. Read only here: a write leaves it out, and Home
     * Assistant then keeps the stored figure.
     */
    val supplierMarkup: GridTariffFee? = null,
    /** What a sold kWh earns beyond the spot price, as it is paid out (`sell_adjustment`, may be negative); `null` as [supplierMarkup]. */
    val sellAdjustment: GridTariffFee? = null,
    /** Whether anything is sold on this price (`sells`); `null` where Home Assistant does not say. */
    val sells: Boolean? = null,
    /**
     * A fixed price for each sold kWh, a feed-in tariff, without VAT (`sell_fixed`, asked for with the `reads` value
     * `fee_bands`): while it is on a sold kWh earns it in place of spot and [sellAdjustment]; `null` from a Home
     * Assistant before 3.0.0b10. Written like the supplier's figures: the other figures are kept as stored.
     */
    val sellFixed: GridTariffFee? = null,
    /** The grid fee by time of day (`fee_bands`, same `reads` value), shown and never edited here; `null` for none. */
    val feeBands: List<FeeBand>? = null
) {
    /** Whether the fixed price's row is shown, as the card decides it (the same rule as [sellAdjustmentShown]). */
    val sellFixedShown: Boolean
        get() = sellFixed != null && (sells != false || sellFixed.policy != "off" || sellFixed.explicitValue != null)

    /**
     * Whether the row for sold power is shown, as the card decides it: where something is sold, where the figure is on
     * or has a stored value (a figure in use is never hidden), and where Home Assistant does not say what is sold.
     */
    val sellAdjustmentShown: Boolean
        get() = sellAdjustment != null &&
            (sells != false || sellAdjustment.policy == "manual" || sellAdjustment.explicitValue != null)

    /** Whether the area's published price already holds the grid fee: the tariff's rows are then locked. */
    val included: Boolean get() = transferPercent.policy == "included" || transferHigh.policy == "included"

    /**
     * The body of `update_grid_tariff` with the tariff as stored (the card's `storedBody`): a write replaces the three
     * parts in full, so every change is made on the block held when it is sent. The demand charge's parts go only to a
     * Home Assistant that states them (an older one refuses the key, and keeps its parts without it).
     */
    fun storedBody(): JSONObject = JSONObject()
        .put("transfer_percent", transferPercent.toJson())
        .put("transfer_high", transferHigh.toJson())
        .put("high_load_window", highLoadWindow?.toJson() ?: JSONObject.NULL)
        .also { body -> demand?.let { body.put("demand_components", JSONArray(it.components.map { part -> part.toJson() })) } }
        // The power level as stored, so a write names it (absent, Home Assistant keeps it all the same).
        .also { body -> demand?.powerLevel?.let { body.put("power_level", it.toJson()) } }

    /** The power level set (`null` removes it), the rest as stored (the card's `withPowerLevel`). */
    fun bodyWithLevel(level: PowerLevel?): JSONObject = storedBody().put("power_level", level?.toJson() ?: JSONObject.NULL)

    /** A fee turned on with [value], or off (`null`) keeping its stored figure, so turning it on again is one step. */
    private fun feeChange(fee: GridTariffFee, value: Double?): JSONObject =
        if (value == null) JSONObject().put("enabled", false).put("value", fee.explicitValue ?: JSONObject.NULL)
        else JSONObject().put("enabled", true).put("value", value)

    /** The supplier's markup set (`null` is off, its figure kept), the rest as stored (the card's `withMarkup`). */
    fun bodyWithMarkup(value: Double?): JSONObject = storedBody().put("supplier_markup", feeChange(supplierMarkup ?: OFF_FEE, value))

    /** What a sold kWh earns beyond spot set (`null` is off, its figure kept), the rest as stored. */
    fun bodyWithSellAdjustment(value: Double?): JSONObject = storedBody().put("sell_adjustment", feeChange(sellAdjustment ?: OFF_FEE, value))

    /** The fixed price for each sold kWh set (`null` is off, its figure kept), the rest as stored (the card's `withSellFixed`). */
    fun bodyWithSellFixed(value: Double?): JSONObject = storedBody().put("sell_fixed", feeChange(sellFixed ?: OFF_FEE, value))

    /** The percentage of spot set (`null` is off), the rest as stored (the card's `withPercent`). */
    fun bodyWithPercent(value: Double?): JSONObject = storedBody().put("transfer_percent", feeChange(transferPercent, value))

    /** The high-load fee on with [value] over [window], the rest as stored: the one dialog's Save (the card's `withHighLoad`). */
    fun bodyWithHighLoad(value: Double, window: HighLoadWindow): JSONObject = storedBody()
        .put("transfer_high", JSONObject().put("enabled", true).put("value", value))
        .put("high_load_window", window.toJson())

    /**
     * The high-load fee off (its figure kept, as any fee turned off) and the hours cleared: the dialog's Remove (the
     * card's `withoutHighLoad`).
     */
    fun bodyWithoutHighLoad(): JSONObject = storedBody()
        .put("transfer_high", feeChange(transferHigh, null))
        .put("high_load_window", JSONObject.NULL)

    /**
     * The body of `update_grid_tariff` with the demand charge's parts set to [components] and the rest as stored (the
     * card's `withComponents`): a write replaces the three fees in full, so they are sent as read.
     */
    fun bodyWith(components: List<DemandComponent>): JSONObject = storedBody()
        .put("demand_components", JSONArray(components.map { it.toJson() }))

    /** The part at [index] replaced (`null` removes it; an index past the end adds one), the rest as stored. */
    fun bodyWith(index: Int, component: DemandComponent?): JSONObject {
        val parts = demand?.components.orEmpty().toMutableList()
        when {
            component == null -> if (index in parts.indices) parts.removeAt(index)
            index >= parts.size -> parts.add(component)
            else -> parts[index] = component
        }
        return bodyWith(parts)
    }

    companion object {
        private val POLICIES = listOf("off", "manual", "included")
        private val OFF_FEE = GridTariffFee("off", null, null, null)

        /** The most a supplier figure may be, either way (the card's `SUPPLIER_MAX`; the area's minor unit per kWh). */
        const val SUPPLIER_MAX = 10000.0

        /** The block, or `null` when it is absent or cannot be read (the price section then shows no tariff rows). */
        fun parse(raw: Any?): DashboardGridTariff? {
            if (raw !is JSONObject) return null
            return try {
                decode(raw)
            } catch (malformed: Malformed) {
                null
            }
        }

        fun decode(json: JSONObject): DashboardGridTariff {
            val keys = arrayOf("entry_id", "write_revision", "transfer_percent", "transfer_high", "high_load_window", "writable")
            // `demand` (2.4) and the supplier's figures (3.0, sent only to an app that reads them) are additive.
            exactKeys(json, *keys)
            val entryId = (json.opt("entry_id") as? String)?.takeIf { it.isNotEmpty() } ?: bad()
            return DashboardGridTariff(
                entryId = entryId,
                writeRevision = whole(json.opt("write_revision"), 0, Int.MAX_VALUE),
                transferPercent = fee(json.opt("transfer_percent")),
                transferHigh = fee(json.opt("transfer_high")),
                highLoadWindow = json.opt("high_load_window").let { if (it == JSONObject.NULL) null else HighLoadWindow.parse(it) },
                demand = if (json.has("demand")) demand(json.opt("demand")) else null,
                writable = json.opt("writable") as? Boolean ?: bad(),
                supplierMarkup = if (json.has("supplier_markup")) fee(json.opt("supplier_markup")) else null,
                sellAdjustment = if (json.has("sell_adjustment")) fee(json.opt("sell_adjustment")) else null,
                sells = if (json.has("sells")) json.opt("sells") as? Boolean ?: bad() else null,
                // The fixed sell price and the fee bands come together, from a Home Assistant that has them.
                sellFixed = if (json.has("sell_fixed")) fee(json.opt("sell_fixed")) else null,
                feeBands = json.opt("fee_bands").let { if (it == null || it == JSONObject.NULL) null else list(it).map(FeeBand::parse) }
            )
        }

        private fun fee(raw: Any?): GridTariffFee {
            val json = raw as? JSONObject ?: bad()
            exactKeys(json, "policy", "explicit_value", "effective_value", "unit")
            val policy = (json.opt("policy") as? String)?.takeIf { it in POLICIES } ?: bad()
            val effective = numberOrNull(json.opt("effective_value"))
            if ((policy == "manual") != (effective != null)) bad()
            return GridTariffFee(policy, numberOrNull(json.opt("explicit_value")), effective, textOrNull(json.opt("unit")))
        }

        private fun demand(raw: Any?): DemandBlock {
            val json = raw as? JSONObject ?: bad()
            val keys = arrayOf("components", "available", "reason", "price_unit", "per_component", "hour", "import_target_kw")
            // `effective_target_kw`, `power_level`, `level_count` and `plans` are additive: sent only to an app that reads them.
            exactKeys(json, *keys)
            val components = list(json.opt("components")).map(DemandComponent::parse)
            if (components.size > DemandComponent.MAX) bad()
            val months = list(json.opt("per_component")).map(::month)
            if (months.isNotEmpty() && months.size != components.size) bad()
            val hour = json.opt("hour").let { value ->
                if (value == JSONObject.NULL) null else {
                    val item = value as? JSONObject ?: bad()
                    exactKeys(item, "start", "kw_so_far", "kwh_so_far")
                    DemandHour(text(item.opt("start")), number(item.opt("kw_so_far")), number(item.opt("kwh_so_far")))
                }
            }
            return DemandBlock(
                components = components,
                available = json.opt("available") as? Boolean ?: bad(),
                reason = textOrNull(json.opt("reason")),
                priceUnit = textOrNull(json.opt("price_unit")),
                perComponent = months,
                hour = hour,
                importTargetKw = nonNegativeOrNull(json.opt("import_target_kw")),
                effectiveTargetKw = if (json.has("effective_target_kw")) nonNegativeOrNull(json.opt("effective_target_kw")) else null,
                powerLevel = json.opt("power_level").let { if (it == null || it == JSONObject.NULL) null else PowerLevel.parse(it) },
                levelCount = json.opt("level_count").let { if (it == null || it == JSONObject.NULL) null else LevelCount.parse(it) },
                plans = DemandPlans.parse(json.opt("plans"))
            )
        }

        private fun month(raw: Any?): DemandMonth {
            val json = raw as? JSONObject ?: bad()
            exactKeys(json, "bar_kw", "free_kw", "price_per_kw", "days_counted", "peaks")
            return DemandMonth(
                barKw = nonNegativeOrNull(json.opt("bar_kw")),
                freeKw = nonNegativeOrNull(json.opt("free_kw")),
                pricePerKw = nonNegativeOrNull(json.opt("price_per_kw")),
                daysCounted = whole(json.opt("days_counted"), 0, 31),
                peaks = list(json.opt("peaks")).map { entry ->
                    val peak = entry as? JSONObject ?: bad()
                    exactKeys(peak, "date", "start", "kw")
                    val kw = number(peak.opt("kw")).takeIf { it >= 0 } ?: bad()
                    DemandPeak(text(peak.opt("date")), text(peak.opt("start")), kw)
                }
            )
        }
    }
}

/** A block this app cannot read: the reader then has none. */
internal class Malformed : RuntimeException()

private fun bad(): Nothing = throw Malformed()

private fun exactKeys(json: JSONObject, vararg keys: String) {
    // Every key the reader needs must be there; a key it does not know is not looked at.
    if (keys.any { !json.has(it) }) bad()
}

private fun whole(value: Any?, min: Int, max: Int): Int {
    val number = (value as? Number)?.toDouble() ?: bad()
    if (number != Math.floor(number) || number < min || number > max) bad()
    return number.toInt()
}

private fun number(value: Any?): Double = (value as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: bad()

private fun numberOrNull(value: Any?): Double? = if (value == JSONObject.NULL) null else number(value)

private fun nonNegativeOrNull(value: Any?): Double? = numberOrNull(value)?.also { if (it < 0) bad() }

private fun text(value: Any?): String = value as? String ?: bad()

private fun textOrNull(value: Any?): String? = if (value == JSONObject.NULL) null else text(value)

private fun list(value: Any?): List<Any?> {
    val array = value as? JSONArray ?: bad()
    return (0 until array.length()).map { array.opt(it) }
}
