package se.sensnology.spotnav.ui.site

import se.sensnology.spotnav.app.ShortDates
import se.sensnology.spotnav.ha.house.House
import se.sensnology.spotnav.ha.house.HouseHistory
import se.sensnology.spotnav.ui.common.CardWords
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** The day chart's two views: the energy (Graf) and the price with the battery (Pris och batteri). */
internal enum class ChartView(val key: String) { ENERGY("house.graph"), PRICE("house.price") }

/** What a hour's bar is made of: its parts' keys (the legend's), as the card names them (`house-series.ts`). */
internal object Series {
    const val HOUSE = "house"
    const val HEAT = "heat"
    const val FORECAST = "forecast"
    const val SUN = "sun"
    const val CAR = "car"
    const val BATTERY = "battery"
    const val BUY = "buy"
    const val SELL_PRICE = "sellPrice"
    const val CHARGE = "charge"
    const val SELL = "sell"

    /** What a view starts with hidden: the car, which would otherwise crowd the house's bars. */
    fun hiddenByDefault(view: ChartView): Set<String> = if (view == ChartView.ENERGY) setOf(CAR) else emptySet()
}

/**
 * The Graf and Pris och batteri tabs' figures, as the Home Assistant card works them out (`house-chart.ts`,
 * `house-view.ts`, `house-period-view.ts`, `house-history.ts`): what an hour's bar shows, the words of a bar, the bars
 * of a month or a year. Pure: the views draw what this says.
 */
internal object HouseGraph {
    const val HOUR_MS = 3_600_000L

    /**
     * The house's figure drawn in an hour: the measured load in the past, else the forecast (the median, else the p75 of
     * a Home Assistant before the median).
     */
    fun houseShown(hour: House.Hour): Pair<Double?, Boolean> =
        if (hour.houseKw != null) hour.houseKw to true else (hour.houseMedianKw ?: hour.houseForecastKw) to false

    /** Whose forecast the chart draws: the heat's when the legend shows the heat without the house, else the house's. */
    enum class ForecastPart(val key: String) { HOUSE("house"), HEAT("heat") }

    /** The forecast drawn for an hour (kW) and its band; [low] and [high] are `null` while the band learns. */
    data class Forecast(val kw: Double?, val low: Double?, val high: Double?)

    fun forecastPart(hours: List<House.Hour>, hidden: Set<String>): ForecastPart =
        if (Series.HOUSE in hidden && Series.HEAT !in hidden && hours.any { heatShown(it) != null }) ForecastPart.HEAT else ForecastPart.HOUSE

    /** The house's median (else, from a Home Assistant before it, the p75) with its band, or the heat forecast with its. */
    fun forecastShown(hour: House.Hour, part: ForecastPart): Forecast {
        val (kw, low, high) = when {
            part == ForecastPart.HEAT -> Triple(hour.heatForecastKw, hour.heatBandLowKw, hour.heatBandHighKw)
            hour.houseMedianKw == null -> Triple(hour.houseForecastKw, null, null)
            else -> Triple(hour.houseMedianKw, hour.houseBandLowKw, hour.houseBandHighKw)
        }
        return if (kw == null || low == null || high == null) Forecast(kw, null, null) else Forecast(kw, low, high)
    }

    /** The heat pump's part of an hour's bar, never above the house's own figure; `null` without one. */
    fun heatShown(hour: House.Hour): Double? {
        val (house, measured) = houseShown(hour)
        val heat = if (measured) hour.heatKw else hour.heatForecastKw
        if (heat == null || house == null) return null
        return max(0.0, min(heat, house))
    }

    /** The sun's figure drawn in an hour: the production in the past, the corrected forecast ahead (else the raw). */
    fun sunShown(hour: House.Hour, nowMs: Long): Double? =
        if (hour.start.toEpochMilli() + HOUR_MS <= nowMs) hour.sunKwh else hour.sunCorrectedKwh ?: hour.sunForecastKwh

    /** What the car's bar stands on in an hour: the house's bar where it is drawn, else the heat's, else the axis. */
    fun carBase(hour: House.Hour, shown: (String) -> Boolean): Double {
        val house = houseShown(hour).first
        if (shown(Series.HOUSE) && house != null && house > 0) return house
        val heat = if (shown(Series.HEAT) && house != null && house > 0) heatShown(hour) else null
        return if (heat != null && heat > 0) heat else 0.0
    }

    /** The planned charge in an hour (kW): 0 where none is planned or known. */
    fun carPlanned(hour: House.Hour): Double = max(0.0, hour.carPlannedKw ?: 0.0)

    /** The tallest kW the energy view must reach with [hidden] parts left out (the scale follows what is shown). */
    fun energyTop(hours: List<House.Hour>, nowMs: Long, hidden: Set<String>): Double {
        val shown = { s: String -> s !in hidden }
        var top = 0.0
        val part = forecastPart(hours, hidden)
        for (h in hours) {
            val house = houseShown(h)
            if (shown(Series.HOUSE)) house.first?.let { top = max(top, it) }
            if (shown(Series.FORECAST)) {
                val forecast = forecastShown(h, part)
                if (h.houseKw != null) forecast.kw?.let { top = max(top, it) }
                forecast.high?.let { top = max(top, it) }
            }
            if (shown(Series.SUN)) {
                sunShown(h, nowMs)?.let { top = max(top, it) }
                h.sunForecastKwh?.let { top = max(top, it) }
            }
            if (shown(Series.HEAT)) heatShown(h)?.let { top = max(top, it) }
            // The planned charge stands on the measured part, which stands on the hour's bar.
            if (shown(Series.CAR) && (h.carKw != null || carPlanned(h) > 0)) top = max(top, carBase(h, shown) + (h.carKw ?: 0.0) + carPlanned(h))
        }
        return top
    }

    /** The tallest price (minor unit per kWh) of the price view, and the lowest below zero. */
    fun priceRange(hours: List<House.Hour>, hidden: Set<String>): Pair<Double, Double> {
        var low = 0.0
        var high = 1.0
        for (h in hours) {
            if (Series.BUY !in hidden) h.buy?.let { high = max(high, it); low = min(low, it) }
            if (Series.SELL_PRICE !in hidden) h.sell?.let { high = max(high, it); low = min(low, it) }
        }
        return low to high
    }

    /** A nice step (1, 2 or 5 times a power of ten) from [low] to [high], about [aim] steps (the card's `niceStep`). */
    fun niceStep(low: Double, high: Double, aim: Int): Double {
        val span = max(high - low, 1e-9)
        val magnitude = 10.0.pow(floor(log10(span / aim)))
        var best = magnitude
        var bestScore = Double.POSITIVE_INFINITY
        for (power in listOf(magnitude / 10, magnitude, magnitude * 10)) {
            for (factor in listOf(1.0, 2.0, 5.0)) {
                val step = power * factor
                val count = ceil(high / step - 1e-9).toInt() - ceil(low / step - 1e-9).toInt()
                if (count < aim - 1) continue
                val score = abs(count - aim).toDouble()
                if (score < bestScore || (score == bestScore && step > best)) {
                    best = step
                    bestScore = score
                }
            }
        }
        return best
    }

    /** The top of an axis from zero to [peak]: a whole step, at least one. */
    fun axisTop(peak: Double, aim: Int): Pair<Double, Double> {
        val high = max(1.0, peak)
        val step = niceStep(0.0, high, aim)
        return Math.round(ceil(high / step - 1e-9) * step * 1e9) / 1e9 to step
    }

    /** A past day's hours with the history's prices where the day's own answer has none. */
    fun withPrices(hours: List<House.Hour>, history: HouseHistory?): List<House.Hour> {
        if (history == null || history.period != HouseHistory.HistoryKind.DAY || hours.any { it.buy != null }) return hours
        val byStart = history.buckets.associateBy { bucketStart(it.key) }
        return hours.map { h -> byStart[h.start]?.let { h.copy(buy = it.buy, sell = it.sell) } ?: h }
    }

    /** The day's hourly figures of what the battery earned, on the chart's hours (`null` where the history has none). */
    fun earnedOnHours(hours: List<House.Hour>, history: HouseHistory?): List<Double?> {
        if (history == null || history.period != HouseHistory.HistoryKind.DAY) return hours.map { null }
        val byStart = history.buckets.associateBy({ bucketStart(it.key) }, { it.arbitrage })
        return hours.map { byStart[it.start] }
    }

    fun flowOnHours(hours: List<House.Hour>, history: HouseHistory?): List<HouseHistory.BatteryFlow?> {
        if (history == null || history.period != HouseHistory.HistoryKind.DAY) return hours.map { null }
        val byStart = history.buckets.associateBy({ bucketStart(it.key) }, { it.batteryFlow })
        return hours.map { byStart[it.start] }
    }

    private fun bucketStart(key: String): Instant? = runCatching { java.time.OffsetDateTime.parse(key).toInstant() }.getOrNull()

    // ------------------------------------------------------------------------------------------ words

    /** The local clock of an hour, "12:00". */
    private fun clock(at: Instant, zone: ZoneId) = DateTimeFormatter.ofPattern("HH:mm").format(at.atZone(zone))

    /** One hour's figures in words, for the readout and the hour's accessible name. */
    fun hourWords(
        text: SiteText,
        hour: House.Hour,
        zone: ZoneId,
        nowMs: Long,
        view: ChartView,
        hidden: Set<String>,
        /** The day's hours, to tell whose forecast is drawn (the heat's with the house hidden). */
        hours: List<House.Hour> = listOf(hour)
    ): String {
        val words = text.words
        val parts = mutableListOf("${clock(hour.start, zone)}–${clock(hour.start.plusMillis(HOUR_MS), zone)}")
        val (houseKw, measured) = houseShown(hour)
        val visible = { s: String -> s !in hidden }
        if (view == ChartView.PRICE) {
            // The sell price may be unknown (an all-in price) where the buy price is not.
            val buy = hour.buy?.takeIf { visible(Series.BUY) }?.let { text.fixed(it, 0) }
            val sell = hour.sell?.takeIf { visible(Series.SELL_PRICE) }?.let { text.fixed(it, 0) }
            when {
                buy != null && sell != null -> parts += words.say("house.readout.price", "buy" to buy, "sell" to sell)
                buy != null -> parts += words.say("house.readout.priceBuy", "buy" to buy)
                sell != null -> parts += words.say("house.readout.priceSell", "sell" to sell)
            }
        }
        // The forecast drawn: the house's median, or the heat's own with the house hidden, and its band where learnt.
        val part = forecastPart(hours, hidden)
        val drawn = forecastShown(hour, part)
        val forecast = drawn.kw != null && visible(Series.FORECAST)
        fun band() {
            if (forecast && drawn.low != null && drawn.high != null) {
                parts += words.say("house.readout.band", "low" to text.fixed(drawn.low, 1), "high" to text.kw(drawn.high))
            }
        }
        if (view == ChartView.ENERGY && houseKw != null && part == ForecastPart.HOUSE) {
            if (visible(Series.HOUSE) && measured && forecast) {
                parts += words.say("house.readout.houseBoth", "kw" to text.kw(houseKw), "forecast" to text.kw(drawn.kw!!))
            } else if (visible(Series.HOUSE)) {
                parts += words.say(if (measured) "house.readout.house" else "house.readout.houseForecast", "kw" to text.kw(houseKw))
            } else if (measured && forecast) {
                parts += words.say("house.readout.houseForecast", "kw" to text.kw(drawn.kw!!))
            }
            if (visible(Series.HOUSE) || measured) band()
        }
        val heat = heatShown(hour)
        if (view == ChartView.ENERGY && heat != null && visible(Series.HEAT)) {
            if (part == ForecastPart.HEAT && measured && forecast) {
                parts += words.say("house.readout.heatBoth", "kw" to text.kw(heat), "forecast" to text.kw(drawn.kw!!))
            } else {
                parts += words.say(if (measured) "house.readout.heat" else "house.readout.heatForecast", "kw" to text.kw(heat))
            }
            if (part == ForecastPart.HEAT) band()
        }
        if (view == ChartView.ENERGY && hour.carKw != null && hour.carKw > 0 && visible(Series.CAR)) {
            parts += words.say("house.readout.car", "kw" to text.kw(hour.carKw))
        }
        if (view == ChartView.ENERGY && carPlanned(hour) > 0 && visible(Series.CAR)) {
            parts += words.say("house.readout.carPlanned", "kw" to text.kw(carPlanned(hour)))
        }
        val sun = sunShown(hour, nowMs)
        val past = hour.start.toEpochMilli() + HOUR_MS <= nowMs
        if (view == ChartView.ENERGY && visible(Series.SUN) && sun != null && (sun > 0 || (hour.sunForecastKwh ?: 0.0) > 0)) {
            parts += words.say(if (past) "house.readout.sun" else "house.readout.sunForecast", "kwh" to text.kwh(sun))
        }
        if (view == ChartView.PRICE && visible(Series.BATTERY)) {
            if (hour.socPct != null) parts += words.say("house.readout.soc", "pct" to text.percent(hour.socPct))
            else if (!past && hour.socPlanPct != null) parts += words.say("house.readout.socPlan", "pct" to text.percent(hour.socPlanPct))
        }
        val tint = when (hour.batteryAction) { "grid_charge" -> Series.CHARGE; "export_discharge" -> Series.SELL; else -> null }
        if (hour.batteryAction != null && visible(Series.BATTERY) && (view == ChartView.ENERGY || tint == null || visible(tint))) {
            parts += words.say("house.readout.action.${hour.batteryAction}")
        }
        return parts.joinToString(" · ")
    }

    private const val MIN_FLOW_KWH = 0.05

    /**
     * What a bucket's battery earnings are made of, in words for a readout: "urladdat 3,5 kWh, värt 8,1 kr, minus 5,6 kr
     * som energin kostade att ladda = 2,5 kr", and what it charged; both where it did both; `null` where it moved nothing.
     */
    fun flowWords(text: SiteText, flow: HouseHistory.BatteryFlow, money: House.Money?): String? {
        val parts = mutableListOf<String>()
        if (flow.discharged >= MIN_FLOW_KWH) {
            parts += text.words.say(
                "house.flow.out",
                "kwh" to text.kwh(flow.discharged), "worth" to text.amount(flow.worth, money),
                "cost" to text.amount(flow.cost, money), "net" to text.amount(flow.worth - flow.cost, money)
            )
        }
        if (flow.charged >= MIN_FLOW_KWH) {
            parts += text.words.say("house.flow.in", "kwh" to text.kwh(flow.charged), "cost" to text.amount(flow.chargeCost, money))
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** A bucket's name in words and on the axis: an hour of a day, a day of a month, a month of a year. */
    fun bucketWords(locale: Locale, period: HouseHistory.HistoryKind, key: String, index: Int, total: Int): Pair<String, String> {
        when (period) {
            HouseHistory.HistoryKind.DAY -> {
                val clock = Regex("T(\\d{2}):(\\d{2})").find(key)
                val hour = clock?.groupValues?.get(1).orEmpty()
                return (if (clock == null) key else "$hour:${clock.groupValues[2]}") to
                    (if (hour.isNotEmpty() && hour.toInt() % 6 == 0) hour else "")
            }
            HouseHistory.HistoryKind.MONTH -> {
                val day = runCatching { LocalDate.parse(key) }.getOrNull()
                val label = day?.let { ShortDates.format("EEE d MMM", locale, it) } ?: key
                return label to (if (axisShown(index, total, 5)) (index + 1).toString() else "")
            }
            HouseHistory.HistoryKind.YEAR -> {
                val month = key.substring(5, 7).toInt()
                val first = LocalDate.of(2026, month, 15)
                return DateTimeFormatter.ofPattern("LLLL", locale).format(first) to
                    DateTimeFormatter.ofPattern("LLLLL", locale).format(first)
            }
        }
    }

    /** Whether the label of bar [index] of [count] is drawn on a bars' axis: the first, the last, and every [every]th. */
    fun axisShown(index: Int, count: Int, every: Int): Boolean {
        val number = index + 1
        return number == 1 || number == count || (number % every == 0 && count - number >= ceil(every / 2.0).toInt())
    }

    // ------------------------------------------------------------------------------------------ the period's money line

    /** The nightly review may lag: a part covers the period when at most this many of its days before today are missing. */
    private const val REVIEW_LAG_DAYS = 2

    private fun reviewed(days: Int, periodDays: Int) = days > 0 && days >= periodDays - REVIEW_LAG_DAYS

    /** A month or a year as the details name it ("November 2026", "2026"), for the line's spoken name. */
    fun periodName(locale: Locale, history: HouseHistory): String = when (history.period) {
        HouseHistory.HistoryKind.DAY -> history.date.toString()
        HouseHistory.HistoryKind.MONTH -> DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(history.date).let { it.replaceFirstChar { c -> c.titlecase(locale) } }
        HouseHistory.HistoryKind.YEAR -> history.date.year.toString()
    }

    /** Between the money line's parts. */
    const val MONEY_SEPARATOR = " · "

    /**
     * The parts of a month's or a year's money line under the Energy graph (the card's `periodMoneyLine`; the period
     * itself is shown above the chart): "electricity 1 234 kr", "without battery 1 500 kr", "the sun gave 300 kr". The
     * cost is `cost.net`, only where prices cover the whole period; without the battery is the cost plus what the battery
     * saved, and the sun's value is the nightly reviews' (or, without a battery, `sun`). A part that covers the period's
     * days before today (the last two may be missing: the nightly review lags) is said as above. A part that covers
     * fewer is said over the days it has, with their count: "the battery saved 465 kr (13 d)", "the sun gave 209 kr
     * (14 d)"; the battery's part is then its saving, not "without battery", since the cost is the whole period's and
     * the two would not add up over different days. A part the site lacks is left out; none for a day.
     */
    fun periodParts(text: SiteText, history: HouseHistory): List<String> {
        if (history.period == HouseHistory.HistoryKind.DAY) return emptyList()
        val words = text.words
        val parts = mutableListOf<String>()
        val cost = history.cost
        val review = history.review
        fun over(part: String, days: Int) = words.say("house.periodLine.days", "part" to part, "days" to days.toString())
        if (cost != null && cost.priced > 0 && cost.priced >= cost.periods) {
            parts += words.say("house.periodLine.cost", "amount" to text.tidy(cost.net, history.money))
            val saving = review?.batterySaving
            if (review != null && saving != null && review.batteryDays > 0) {
                if (reviewed(review.batteryDays, review.periodDays)) {
                    parts += words.say("house.periodLine.without", "amount" to text.tidy(cost.net + saving, history.money))
                } else if (saving > 0) {
                    parts += over(words.say("house.periodLine.saved", "amount" to text.tidy(saving, history.money)), review.batteryDays)
                }
            }
        }
        // The sun: the reviews' figure, or on a site without a battery its own; whole or over the days it has.
        val sun = when {
            review != null -> review.sunGave?.takeIf { review.sunDays > 0 }?.let { Triple(it, review.sunDays, reviewed(review.sunDays, review.periodDays)) }
            else -> history.sun?.takeIf { it.days > 0 }?.let { Triple(it.gave, it.days, reviewed(it.days, it.periodDays)) }
        }
        if (sun != null && sun.first > 0) {
            val said = words.say("house.periodLine.sun", "amount" to text.tidy(sun.first, history.money))
            parts += if (sun.third) said else over(said, sun.second)
        }
        return parts
    }

    /** The parts as one line, starting with a capital letter; `null` with none. */
    fun periodLine(text: SiteText, locale: Locale, history: HouseHistory): String? {
        val line = periodParts(text, history).joinToString(MONEY_SEPARATOR).ifEmpty { return null }
        return line.replaceFirstChar { it.titlecase(locale) }
    }

    /**
     * The line for a text view: it wraps between parts and never inside one (a part's spaces are non-breaking, and its
     * dot stays with it), so a figure keeps its words. Starts with a capital letter; `null` with no part.
     */
    fun periodWrapped(text: SiteText, locale: Locale, history: HouseHistory): String? {
        val parts = periodParts(text, history).ifEmpty { return null }
        val nbsp = '\u00A0'
        return parts.mapIndexed { i, part ->
            val joined = part.replace(' ', nbsp)
            val capital = if (i == 0) joined.replaceFirstChar { it.titlecase(locale) } else joined
            if (i == parts.size - 1) capital else "$capital${nbsp}·"
        }.joinToString(" ")
    }

    // ------------------------------------------------------------------------------------------ bars

    /** Which parts the energy chart of a period has: the heat, the car and the sun where any bucket has them. */
    class EnergySeries(val heat: Boolean, val car: Boolean, val sun: Boolean)

    fun energySeries(history: HouseHistory) = EnergySeries(
        heat = history.buckets.any { (it.heat ?: 0.0) > 0 },
        car = history.buckets.any { it.car > 0 },
        sun = history.buckets.any { it.solar != null }
    )

    /** Whether a period has any energy to draw: no buckets, or none measured, is nothing. */
    fun hasEnergy(history: HouseHistory): Boolean = history.buckets.isNotEmpty() && history.buckets.any { it.periods > 0 }

    /**
     * The energy bars of a month or a year, a bar a day or a month: the house, the heat and the car stacked (the view leaves out
     * what the legend hid); with the sun as the line over them. Words and axis as the card's.
     */
    fun energyBars(text: SiteText, locale: Locale, history: HouseHistory): EnergyBars {
        val series = energySeries(history)
        val n = history.buckets.size
        val bars = history.buckets.mapIndexed { index, b ->
            val (`when`, axis) = bucketWords(locale, history.period, b.key, index, n)
            val parts = buildList {
                add(BarPart(Series.HOUSE, b.house))
                if (series.heat) add(BarPart(Series.HEAT, b.heat ?: 0.0))
                if (series.car) add(BarPart(Series.CAR, b.car))
            }
            val words = if (b.periods == 0) {
                text.words.say("hist.house.barNone", "when" to `when`)
            } else {
                buildList {
                    add(`when`)
                    add("${text.words.say("house.legend.house")} ${text.kwh(b.house)}")
                    if (series.heat && b.heat != null) add("${text.words.say("house.legend.heat")} ${text.kwh(b.heat)}")
                    if (series.car && b.car > 0) add("${text.words.say("house.legend.car")} ${text.kwh(b.car)}")
                    if (series.sun && b.solar != null) add("${text.words.say("house.legend.sun")} ${text.kwh(b.solar)}")
                }.joinToString(" · ")
            }
            Bar(b.key, listOf(parts), words, axis)
        }
        val line = history.buckets.map { b -> if (series.sun && b.periods > 0) b.solar else null }
        return EnergyBars(series, bars, line)
    }

    class EnergyBars(val series: EnergySeries, val bars: List<Bar>, val sun: List<Double?>)
}
