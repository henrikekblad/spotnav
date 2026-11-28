package se.sensnology.spotnav.ui.settings

import se.sensnology.spotnav.app.noMinusZero
import se.sensnology.spotnav.ha.dashboard.DashboardGridTariff
import se.sensnology.spotnav.ha.dashboard.GridTariffFee
import se.sensnology.spotnav.ha.dashboard.HighLoadWindow
import se.sensnology.spotnav.ui.common.CardWords
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/**
 * The grid tariff's rows beside the grid fee, as the card's `grid-tariff.ts` words them: the percentage of spot, the fee
 * in high-load hours and, while that fee is on or hours are stored, the hours ("Vardagar 07–19, nov–mar"). [numbers]
 * is the reader's number locale.
 */
internal class GridTariffText(private val words: CardWords, private val numbers: Locale) {
    enum class Key { PERCENT, HIGH, WINDOW }

    /** One row: what it is, its label and value, and whether it is locked because the price includes the grid fee. */
    data class Row(val key: Key, val label: String, val value: String, val included: Boolean)

    private fun hour(value: Int) = value.toString().padStart(2, '0')

    private fun month(number: Int) = words.say("gridFee.window.month.$number")

    /** The days' words: every day, weekdays, Monday to Saturday. */
    fun daysText(days: String): String = words.say(DAY_KEYS[days] ?: DAY_KEYS.getValue("all"))

    /** The months: "nov–mar", one month on its own, or "hela året" when they take in all twelve. */
    fun monthsText(window: HighLoadWindow): String = when {
        window.allYear -> words.say("gridFee.window.allYear")
        window.fromMonth == window.toMonth -> month(window.fromMonth)
        else -> "${month(window.fromMonth)}–${month(window.toMonth)}"
    }

    /** The hours on one line: "Vardagar 07–19, nov–mar", "Mån–lör 22–06, hela året". */
    fun windowText(window: HighLoadWindow): String = words.say(
        "gridFee.window.line",
        "days" to daysText(window.days),
        "hours" to "${hour(window.fromHour)}–${hour(window.toHour)}",
        "months" to monthsText(window)
    )

    /** A figure to two decimals at most, as the card's `formatNumber` writes it. */
    fun figure(value: Double): String = NumberFormat.getNumberInstance(numbers).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = 2
        roundingMode = RoundingMode.HALF_UP
    }.format(noMinusZero(value, 2))

    /** A fee's value: included in the price, off, or its figure with its unit. */
    fun feeText(fee: GridTariffFee): String = when {
        fee.policy == "included" -> words.say("market.included")
        fee.policy == "off" || fee.effectiveValue == null -> words.say("settings.value.off")
        else -> listOfNotNull(figure(fee.effectiveValue), fee.unit).joinToString(" ")
    }

    /**
     * The rows: the percentage of spot and the high-load fee always, the high-load hours only while that fee is on or
     * hours are stored (and never while the price already includes the grid fee). No block: no rows.
     */
    fun rows(block: DashboardGridTariff?): List<Row> {
        if (block == null) return emptyList()
        val included = block.included
        val rows = mutableListOf(
            Row(Key.PERCENT, words.say("gridFee.percent"), feeText(block.transferPercent), included),
            Row(Key.HIGH, words.say("gridFee.high"), feeText(block.transferHigh), included)
        )
        val window = block.highLoadWindow
        if (!included && (block.transferHigh.policy == "manual" || window != null)) {
            rows += Row(Key.WINDOW, words.say("gridFee.window"), window?.let(::windowText) ?: words.say("settings.value.unset"), false)
        }
        return rows
    }

    /** One supplier figure's row: [key] says which, [help] is the one plain line the editor shows (how VAT is handled). */
    data class SupplierRow(val key: Supplier, val label: String, val value: String, val help: String)

    enum class Supplier { MARKUP, SELL_ADJUSTMENT, SELL_FIXED }

    /**
     * The electricity supplier's figures (Home Assistant 3.0), the card's `supplierRows`: the markup on each bought kWh,
     * what a sold kWh earns beyond spot and a fixed price for sold power (3.0.0b10), the last two where something is
     * sold or the figure is in use (see [DashboardGridTariff.sellAdjustmentShown]). No rows from an older Home Assistant.
     */
    fun supplierRows(block: DashboardGridTariff?): List<SupplierRow> = listOfNotNull(
        block?.supplierMarkup?.let { SupplierRow(Supplier.MARKUP, words.say("supplier.markup"), feeText(it), words.say("supplier.markup.help")) },
        block?.sellAdjustment?.takeIf { block.sellAdjustmentShown }
            ?.let { SupplierRow(Supplier.SELL_ADJUSTMENT, words.say("supplier.sell"), feeText(it), words.say("supplier.sell.help")) },
        block?.sellFixed?.takeIf { block.sellFixedShown }
            ?.let { SupplierRow(Supplier.SELL_FIXED, words.say("supplier.sellFixed"), feeText(it), words.say("supplier.sellFixed.help")) }
    )

    /**
     * The grid fee's time bands, one read-only row each ("HT · Every day 17:00–20:45, Oct–Mar: 14 cent/kWh"), in the
     * order they are tried; none while the price already includes the grid fee or there are no bands.
     */
    fun feeBandRows(block: DashboardGridTariff?): List<Pair<String, String>> {
        val bands = block?.feeBands ?: return emptyList()
        if (block.included) return emptyList()
        val unit = block.transferHigh.unit
        return bands.map { band ->
            val months = monthsText(HighLoadWindow("all", band.fromMonth, band.toMonth, 0, 24))
            val fee = figure(band.fee)
            val label = words.say("gridFee.band").let { if (band.name.isEmpty()) it else "$it ${band.name}" }
            label to words.say(
                "gridFee.band.line",
                "days" to daysText(band.days), "hours" to "${band.start}–${band.end}", "months" to months,
                "fee" to (if (unit == null) fee else "$fee $unit")
            )
        }
    }

    companion object {
        val DAY_KEYS: Map<String, String> = mapOf(
            "all" to "gridFee.window.everyDay",
            "weekdays" to "gridFee.window.weekdays",
            "mon_sat" to "gridFee.window.monSat",
            "weekends" to "gridFee.band.weekends",
            "saturday" to "gridFee.band.saturday",
            "sunday" to "gridFee.band.sunday"
        )
    }
}
