package se.sensnology.spotnav.ha.dashboard

import se.sensnology.spotnav.app.DistanceUnit
import se.sensnology.spotnav.app.MoneyText
import se.sensnology.spotnav.app.ShortDates
import se.sensnology.spotnav.prices.PriceMarkets
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** What the status words need to know about the reader and the market, and nothing else. */
internal data class StatusFormat(
    val language: String,
    val zone: ZoneId?,
    val currency: String?,
    val majorUnit: String?,
    /** The locale numbers and dates are written in: the same one the screen's own rows use. */
    val locale: Locale = Locale.forLanguageTag(language),
    /** Whether a distance is written in miles: the market is in Great Britain. */
    val miles: Boolean = false,
    /** Whether the own-mode button is shown under the line: it then stands in for the hint where to change the setting. */
    val ownModeButton: Boolean = false,
    /**
     * The charger's name, as the card puts it in every line's params: the hint on the charger's own current names the
     * site's page for it ("Wiring for {charger}").
     */
    val charger: String = ""
) {
    companion object {
        fun of(language: String, market: DashboardMarket, locale: Locale? = null, charger: String = "") = StatusFormat(
            language = language,
            charger = charger,
            zone = market.timezone?.let { runCatching { ZoneId.of(it) }.getOrNull() },
            currency = market.currency,
            majorUnit = market.majorUnit,
            locale = locale ?: Locale.forLanguageTag(language),
            miles = market.inGreatBritain || market.areaId?.let { PriceMarkets.find(it)?.inGreatBritain } == true
        )
    }
}

/** The charger's status line, worded from Home Assistant's own `status` block. */
internal object HaStatusText {
    /** The status as it is drawn: the headline line, and the notes that get a line of their own. */
    data class Parts(val headline: String?, val notes: List<String>)

    /** The code whose line is a note under the headline, never one of its joined facts. */
    private const val NOTE_CODE = "settings_suggested"

    /**
     * The headline (the block's lines but the note, joined), and the note lines, each worded
     * separately. The headline is `null` when the block has no other line.
     */
    fun parts(status: DashboardStatus, format: StatusFormat, now: Instant): Parts {
        val (notes, all) = status.lines.partition { it.code == NOTE_CODE }
        // A fact from a newer Home Assistant under a headline this app words says nothing: "see Home Assistant" joined
        // after a real headline would read as a fault. An unknown headline keeps that neutral sentence.
        val rest = all.filterIndexed { index, it -> index == 0 || it.code in HaStatusWording.CODE_KEYS }
        val words = rest.map { line(it, format, now, status.publicationAt) }
        // A sentence's own full stop would sit oddly before the joined facts ("06:00. · 20 kWh").
        val headline = words.mapIndexed { index, part ->
            if (index < words.lastIndex) part.replace(Regex("[.。]$"), "") else part
        }.joinToString(SEPARATOR).ifEmpty { null }
        return Parts(headline, notes.map { line(it, format, now) })
    }

    /**
     * The headline alone (the widget's compact line), or `null` when the block has nothing to say
     * beyond its notes.
     */
    fun render(status: DashboardStatus, format: StatusFormat, now: Instant): String? =
        parts(status, format, now).headline

    /** The planning states that wait on prices, in the order Home Assistant words them. */
    private val PRICE_WAIT_CODES = listOf("waiting_for_history", "waiting_for_publication", "buying_before_publication")

    /**
     * The line saying the plan waits on prices (tomorrow's, or the history that decides what to
     * leave for them), or `null` when the status says no such thing.
     */
    fun priceWait(status: DashboardStatus, format: StatusFormat, now: Instant): String? {
        val wait = PRICE_WAIT_CODES.firstNotNullOfOrNull { code -> status.lines.firstOrNull { it.code == code } }
            ?: return null
        return line(wait, format, now, status.publicationAt).replace(Regex("[.。]$"), "")
    }

    const val SEPARATOR = " · "

    /** The nominal voltage of one phase, as the card's `nominalPowerKw` uses it. */
    private const val ONE_PHASE_VOLTS = 230.0

    /** The `planning_unavailable` reasons the card words specifically (`status.ts`' `PLANNING_UNAVAILABLE_KEYS`). */
    private val PLANNING_UNAVAILABLE_KEYS = mapOf(
        "deadline_too_short" to "issue.planningUnavailable.deadlineTooShort",
        "no_published_prices" to "issue.planningUnavailable.noPublishedPrices",
        "missing_fx_rate" to "issue.planningUnavailable.missingFxRate",
        "unexpected_failure" to "issue.planningUnavailable.unexpectedFailure",
        "price_data_invalid" to "issue.priceInvalid",
        "insufficient_price_horizon" to "issue.priceHorizon",
        "solar_execution_unavailable" to "issue.solarUnavailable",
    )

    private val MISSING_FIELDS = mapOf(
        "area" to "status.missing.area",
        "phases" to "status.missing.phases",
        "amps" to "status.missing.amps",
        "vehicle" to "status.missing.vehicle",
        "target_percent" to "status.missing.target_percent",
        "capacity" to "status.missing.capacity",
    )

    /**
     * A person's Start or Stop pauses Auto for the plug-in session (`paused` with `choice` `manual`):
     * the card's key for what they did (`action`) and what ends it (`ends`: `unplug`, `next_plug_in`,
     * or `resume` on a charger that cannot say when a car is plugged in). A Start also ends when the
     * car is full; an action this build does not know reads as a Stop, as on the card.
     */
    internal fun manualPauseKey(action: Any?, ends: Any?): String = when {
        action == "start" ->
            if (ends == "resume") "control.pausedManualStartResume" else "control.pausedManualStart"
        ends == "next_plug_in" -> "control.pausedManualStopNextPlugIn"
        ends == "resume" -> "control.pausedManualStopResume"
        else -> "control.pausedManualStop"
    }

    /**
     * A name starts in lower case inside the sentence ("smart charging"), except in German, where a noun keeps its
     * capital, and for a name that starts with an abbreviation ("PV surplus") (the card's `inSentence`).
     */
    internal fun inSentence(language: String, name: String): String {
        val first = name.firstOrNull() ?: return name
        val second = name.getOrNull(1)
        val lowers = language != "de" && first != first.lowercaseChar() && second != null && second == second.lowercaseChar()
        return if (lowers) first.lowercaseChar() + name.substring(1) else name
    }

    /** One line's sentence or fact, with its params formatted here. */
    fun line(line: StatusLine, format: StatusFormat, now: Instant, publicationAt: String? = null): String {
        val language = format.language
        fun say(key: String, params: Map<String, String> = emptyMap()): String {
            var text = HaStatusWording.text(language, key) ?: return HaStatusWording.text(language, HaStatusWording.UNKNOWN_CODE).orEmpty()
            for ((name, value) in params) text = text.replace("{$name}", value)
            return text
        }
        val key = HaStatusWording.CODE_KEYS[line.code] ?: return say(HaStatusWording.UNKNOWN_CODE)
        val zone = format.zone
        val p = line.params
        fun clock(instant: Instant) = DateTimeFormatter.ofPattern("HH:mm").format(instant.atZone(zone!!))
        fun moment(instant: Instant): String {
            val zoned = instant.atZone(zone!!)
            if (zoned.toLocalDate() == now.atZone(zone).toLocalDate()) return clock(instant)
            val day = ShortDates.format("EEE d MMM", format.locale, zoned)
            return "$day ${clock(instant)}"
        }
        // An amount of money as the market writes it: its own major unit when the amount is in the market's currency,
        // else the code; the pound as the locale writes money ("£1.33"), every other unit after the number.
        fun money(params: Map<String, Any?>, decimals: Int): String {
            val major = (num(params["amount_minor"]) ?: 0.0) / 100.0
            val currency = params["currency"] as? String ?: ""
            val unit = if (currency == format.currency && format.majorUnit != null) format.majorUnit else currency
            return if (currency == "GBP") MoneyText.amount(major, currency, unit, format.locale)
            else "${number(format.locale, major, decimals)} $unit".trim()
        }
        return when (line.code) {
            "paused" -> {
                val until = instant(p["until"])
                when {
                    // A person's Start or Stop: what they did and what ends it, never a clock.
                    p["choice"] == "manual" -> say(manualPauseKey(p["action"], p["ends"]))
                    until == null -> say("control.pausedIndefinitely")
                    zone == null -> say("status.pausedShort")
                    else -> say("control.pausedUntil", mapOf("time" to moment(until)))
                }
            }
            "charging_now" -> {
                val until = instant(p["until"])
                if (until == null || zone == null) say("status.chargingNowOpen")
                else say("status.chargingNow", mapOf("time" to clock(until)))
            }
            "topping_off" -> {
                val until = instant(p["until"])
                if (until == null || zone == null) say("status.toppingOffOpen")
                else say("status.toppingOff", mapOf("time" to clock(until)))
            }
            "charging_after_departure" -> {
                // The target was missed and SpotNav charges on: the car's level of its target, else the energy.
                val until = instant(p["until"])
                val time = if (until == null || zone == null) null else clock(until)
                val shown = catchUpFigures(format.locale, p)
                when {
                    shown == null -> say("status.chargingAfterDepartureOpen")
                    shown.first -> say(
                        if (time == null) "status.chargingAfterDepartureKwhNoTime" else "status.chargingAfterDepartureKwh",
                        if (time == null) shown.second else shown.second + ("time" to time)
                    )
                    else -> say(
                        if (time == null) "status.chargingAfterDepartureNoTime" else "status.chargingAfterDeparture",
                        if (time == null) shown.second else shown.second + ("time" to time)
                    )
                }
            }
            "not_reached_after_departure" -> {
                val shown = catchUpFigures(format.locale, p)
                when {
                    shown == null -> say("status.notReachedAfterDepartureOpen")
                    shown.first -> say("status.notReachedAfterDepartureKwh", shown.second)
                    else -> say("status.notReachedAfterDeparture", shown.second)
                }
            }
            "waiting_for_publication" -> {
                val at = instant(p["publication_at"])
                if (at == null || zone == null) say("status.waitingForPublicationNoTime")
                else say("status.waitingForPublication", mapOf("time" to clock(at)))
            }
            "waiting_for_history" -> {
                // SpotNav waits for the prices of the weekday's hours, which have been cheaper over the last
                // weeks; without all three facts, only the plain fact. When they come is the planning record's
                // publication time, worded only while it is still ahead.
                val weekday = weekdaySingular(language, num(p["weekday"]))
                val percent = num(p["percent"])
                val weeks = num(p["weeks"])
                if (weekday == null || percent == null || weeks == null) say("status.waitingForHistoryNoDetail")
                else {
                    val detail = mapOf(
                        "weekday" to weekday,
                        "percent" to number(format.locale, percent, 0),
                        "weeks" to number(format.locale, weeks, 0)
                    )
                    val at = instant(publicationAt)?.takeIf { it.isAfter(now) && zone != null }
                    if (at == null) say(key, detail) else say("status.waitingForHistoryAt", detail + ("time" to clock(at)))
                }
            }
            "held_until_window" -> {
                val at = instant(p["time"])
                if (at == null || zone == null) say("status.scheduledNoTime")
                else say(key, mapOf("time" to clock(at)))
            }
            "buying_before_publication" ->
                say(key, mapOf("kwh" to number(format.locale, num(p["kwh"]) ?: 0.0, 1)))
            "auto_planned", "auto_installed" -> {
                val start = instant(p["start"])
                if (start == null || zone == null) say("status.scheduledNoTime")
                else say(key, mapOf("time" to clock(start)))
            }
            "plan_energy" -> say(key, mapOf("kwh" to number(format.locale, num(p["kwh"]) ?: 0.0, 1)))
            "plan_cost" -> say(key, mapOf("cost" to money(p, 2)))
            // "About": the comparison is an estimate, so one decimal is enough.
            "plan_saving" -> say(key, mapOf("amount" to money(p, 1)))
            "charger_own_mode" -> {
                // The charger's own mode as Home Assistant names it (`entity_name`, `state_name`), else as the
                // profile does (`label`, `state`); the hint says where the setting is changed. A mode read from a
                // sensor (a zappi's boost, from its status) is not a setting: its label names it, and no hint.
                val sensor = (p["entity"] as? String)?.startsWith("sensor.") == true
                val name = (p["entity_name"] as? String)?.takeIf { it.isNotBlank() && !sensor }
                val label = name?.let { inSentence(language, it) } ?: (p["label"] as? String).orEmpty()
                val state = (p["state_name"] as? String)?.takeIf { it.isNotBlank() } ?: (p["state"] as? String).orEmpty()
                val sentence = say(key, mapOf("label" to label, "state" to state))
                if (format.ownModeButton || sensor) sentence else sentence + " " + say("issue.ownMode.where")
            }
            "sun_past_target" -> {
                // 100 % is also a car whose limit cannot be read: the car ends the charge itself, so full, not a limit.
                val percent = num(p["percent"]) ?: 100.0
                if (percent >= 100.0) say("strategy.status.sunPastTargetFull")
                else say(key, mapOf("percent" to number(format.locale, percent, 0)))
            }
            "fuse_exceeded_lb_off" -> {
                // Every figure in amperes, as the card's `fuseExceededParams`.
                fun amps(value: Any?) = "${number(format.locale, num(value) ?: 0.0, 1)} A"
                say(key, mapOf("phase" to (p["phase"] as? String).orEmpty(), "peak" to amps(p["peak_a"]), "fuse" to amps(p["fuse_a"])))
            }
            "charger_unavailable" -> {
                // What is wrong with the charge control, as the card's `chargerProblemKey`; else the general sentence.
                val problem = when (p["problem"]) {
                    "control_missing" -> "issue.chargeControlMissing"
                    "control_unavailable" -> "issue.chargeControlUnavailable"
                    "control_disabled" -> "issue.chargeControlDisabled"
                    else -> null
                }
                if (problem == null) say(key) else say(problem, mapOf("entity" to (p["entity"] as? String).orEmpty()))
            }
            "guest_planned" -> {
                // A guest car's amount, by the departure when it has one: "Guest car · 10 kWh by 07:00".
                val kwh = number(format.locale, num(p["kwh"]) ?: 0.0, 1)
                val departure = instant(p["departure"])
                if (departure == null || zone == null) say("status.guestPlannedNoTime", mapOf("kwh" to kwh))
                else say(key, mapOf("kwh" to kwh, "time" to clock(departure)))
            }
            "solar_forecast" -> {
                // The sun the forecast promises for the rest of today, else tomorrow, with its hours.
                val start = instant(p["start"])
                val end = instant(p["end"])
                val kwh = number(format.locale, num(p["kwh"]) ?: 0.0, 1)
                if (start == null || end == null || zone == null) say("strategy.status.solar.forecastNoTime", mapOf("kwh" to kwh))
                else {
                    val today = start.atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate()
                    say(
                        if (today) key else "strategy.status.solar.forecastTomorrow",
                        mapOf("kwh" to kwh, "from" to clock(start), "to" to clock(end))
                    )
                }
            }
            "plan_distance" -> {
                // Home Assistant states mil; the unit follows the app's language (km elsewhere).
                val mil = num(p["mil"]) ?: 0.0
                say(key, mapOf("distance" to when {
                    format.miles -> "${number(format.locale, mil * 10 / DistanceUnit.KM_PER_MILE, 0)} mi"
                    DistanceUnit.usesMil(language) -> "${number(format.locale, mil, 1)} mil"
                    else -> "${number(format.locale, mil * 10, 0)} km"
                }))
            }
            "solar_car_stopped" -> {
                val at = instant(p["time"])
                if (at == null || zone == null) say("strategy.status.solar.carStoppedNoTime")
                else say(key, mapOf("time" to clock(at)))
            }
            "solar_no_car_surplus" -> {
                val kw = num(p["surplus_kw"])
                if (kw == null) say(key)
                else say("strategy.status.solar.noCarSurplusKw", mapOf("kw" to number(format.locale, kw, 1)))
            }
            "solar_charging" -> {
                val amps = num(p["requested_a"])
                if (amps == null) say("strategy.status.solar.chargingUnknown")
                else say(key, mapOf("amps" to number(format.locale, amps, 0)))
            }
            "solar_charging_one_phase" -> {
                // The sun switched the charge to one phase: the power is the current on that one phase (230 V).
                val amps = num(p["requested_a"])?.takeIf { it > 0 }
                if (amps == null) say("strategy.status.solar.chargingOnePhaseUnknown")
                else say(key, mapOf("kw" to number(format.locale, ONE_PHASE_VOLTS * amps / 1000.0, 1)))
            }
            "hybrid_grid" -> {
                val start = instant(p["window_start"])
                val end = instant(p["window_end"])
                val window = if (start != null && end != null && zone != null) " ${clock(start)}–${clock(end)}" else ""
                val grid = say(key, mapOf("grid" to number(format.locale, num(p["grid_kwh"]) ?: 0.0, 1), "window" to window))
                val credit = num(p["credit_kwh"])
                if (credit != null && credit > 0) {
                    val kwh = number(format.locale, credit, 1)
                    val sunStart = instant(p["sun_start"])
                    val sunEnd = instant(p["sun_end"])
                    if (sunStart != null && sunEnd != null && zone != null) {
                        grid + say(
                            "strategy.status.hybrid.creditSuffixWindow",
                            mapOf("credit" to kwh, "from" to clock(sunStart), "to" to clock(sunEnd))
                        )
                    } else grid + say("strategy.status.hybrid.creditSuffix", mapOf("credit" to kwh))
                } else grid
            }
            "balancing_paused" -> {
                // Load balancing paused the plan's charge: why (the house, or a home battery charging from the grid) and
                // when it is tried again, or that it is when there is room.
                val battery = p["cause"] == "battery_shares_fuse"
                val at = instant(p["retry_at"])
                if (at == null || zone == null) {
                    say(if (battery) "status.balancingPausedBatteryRoom" else "status.balancingPausedHouseRoom")
                } else {
                    say(if (battery) "status.balancingPausedBattery" else key, mapOf("time" to clock(at)))
                }
            }
            "import_target_held" -> {
                // The site's import target, not the fuse, holds the car: to what, the target, and the hour's mean so far;
                // above the target as set, the month's peak already paid for (the card's `monthPeak`).
                val limit = num(p["limit_a"])
                val peak = monthPeak(p)
                val kw = mapOf(
                    "target" to fixed(format.locale, num(p["target_kw"]) ?: 0.0, 1),
                    "hour" to fixed(format.locale, num(p["hour_kw"]) ?: 0.0, 1),
                    "set" to fixed(format.locale, num(p["set_kw"]) ?: 0.0, 1)
                )
                if (limit == null) say(if (peak) "status.importTargetHeldPeakNoLimit" else "status.importTargetHeldNoLimit", kw)
                else say(if (peak) "status.importTargetHeldPeak" else key, kw + ("limit" to number(format.locale, limit, 0)))
            }
            "import_target_paused" -> {
                // Paused to the next clock hour so the running one stays under the target; where the house alone is
                // over it, that is said in place of "so the hour stays under it".
                val params = mapOf(
                    "target" to fixed(format.locale, num(p["target_kw"]) ?: 0.0, 1),
                    "set" to fixed(format.locale, num(p["set_kw"]) ?: 0.0, 1)
                )
                val house = p["house_over"] == true
                val base = when {
                    house && monthPeak(p) -> "status.importTargetPausedHousePeak"
                    house -> "status.importTargetPausedHouse"
                    monthPeak(p) -> "status.importTargetPausedPeak"
                    else -> key
                }
                val until = instant(p["until"])
                if (until == null || zone == null) say("${base}NextHour", params)
                else say(base, params + ("time" to clock(until)))
            }
            "import_target_house_over" -> say(
                if (monthPeak(p)) "status.importTargetHouseOverPeak" else key,
                mapOf(
                    "target" to fixed(format.locale, num(p["target_kw"]) ?: 0.0, 1),
                    "set" to fixed(format.locale, num(p["set_kw"]) ?: 0.0, 1)
                )
            )
            "import_target_at_risk" -> {
                // Under the target the plan misses its departure: by how much, and when (the coming night's departure by
                // its time, one further ahead with its day).
                val peak = monthPeak(p)
                val params = mapOf(
                    "target" to fixed(format.locale, num(p["target_kw"]) ?: 0.0, 1),
                    "kwh" to number(format.locale, num(p["missing_kwh"]) ?: 0.0, 0),
                    "set" to fixed(format.locale, num(p["set_kw"]) ?: 0.0, 1)
                )
                val departure = instant(p["departure"])
                if (departure == null || zone == null) {
                    say(if (peak) "status.importTargetAtRiskPeakNoTime" else "status.importTargetAtRiskNoTime", params)
                } else {
                    val time = if (Duration.between(now, departure) < Duration.ofHours(24)) clock(departure) else moment(departure)
                    say(if (peak) "status.importTargetAtRiskPeak" else key, params + ("time" to time))
                }
            }
            "import_target_released" -> {
                // Set aside for this charge until its departure: by a person, or by the plan's own choice.
                val automatic = p["automatic"] == true
                val departure = instant(p["departure"])
                if (!automatic && p.containsKey("departure") && p["departure"] == null) {
                    // A person's release with no departure ahead (a Start): until the car is unplugged.
                    say("status.importTargetReleasedUnplug")
                } else if (departure == null || zone == null) {
                    say(if (automatic) "status.importTargetReleasedAutoNoTime" else "status.importTargetReleasedNoTime")
                } else {
                    say(if (automatic) "status.importTargetReleasedAuto" else key, mapOf("time" to moment(departure)))
                }
            }
            "charger_circuit_limited" -> say(key, mapOf("limit" to number(format.locale, num(p["limit_a"]) ?: 0.0, 0)))
            "load_balancing_limited" -> {
                val limit = num(p["limit_a"])
                // The cause names who shares the fuse; an unknown (or absent) cause is the plain sentence.
                val wording = when (p["cause"]) {
                    "battery_shares_fuse" -> "status.loadBalancingLimitedByBattery"
                    "house_consumption" -> "status.loadBalancingLimitedByHouse"
                    else -> key
                }
                if (limit == null) say("status.loadBalancingLimited")
                else say(wording, mapOf("limit" to number(format.locale, limit, 0)))
            }
            "proposal_pending" -> {
                // When the new plan takes over, if the current charging window decides it.
                val at = instant(p["installs_at"])
                if (at == null || zone == null) say(key)
                else say("status.proposalPendingAt", mapOf("time" to moment(at)))
            }
            "settings_incomplete" -> {
                // Setup, not a fault: name what is still needed when every field is a known word.
                val missing = (p["missing"] as? List<*>) ?: emptyList<Any?>()
                // A field this build has no words for is left out, as on the card.
                val names = missing.mapNotNull { (it as? String)?.let { field -> MISSING_FIELDS[field] } }
                when {
                    names.isEmpty() -> say(key)
                    names == listOf("status.missing.area") -> say("status.finishSetupArea")
                    else -> say("status.finishSetup", mapOf("fields" to names.joinToString(", ") { say(it) }))
                }
            }
            "car_refuses" -> {
                // The car takes no current the charger offers below its target, and SpotNav could not start the
                // charge in the car: its level and the target (capped by the car's own limit), whole percents.
                val soc = num(p["soc_percent"])
                val target = num(p["target"])
                if (soc == null || target == null) {
                    say("issue.carRefusesNoLevel")
                } else {
                    say(key, mapOf("soc" to number(format.locale, soc, 0), "target" to number(format.locale, target, 0)))
                }
            }
            "car_ended_waiting" -> {
                // The car ended the plan's charge short of the target: at the level it ended at, "~" and "estimated"
                // when that came from the delivered energy, and the plan waits for the car's own level.
                val soc = num(p["soc_percent"])
                when {
                    soc == null -> say("status.carEndedWaitingUnknown")
                    p["estimated"] == true ->
                        say("status.carEndedWaitingEstimate", mapOf("soc" to number(format.locale, soc, 0)))
                    else -> say(key, mapOf("soc" to number(format.locale, soc, 0)))
                }
            }
            "soc_unreadable" -> {
                // Why the car's level cannot be read, and what the target was planned from (the card's socUnreadableText).
                val integration = (p["integration"] as? String)?.takeIf { it.isNotEmpty() }
                val cause = when {
                    integration != null && p["problem"] == "reauth" ->
                        say("status.socUnreadable.reauth", mapOf("integration" to integration))
                    integration != null && p["problem"] == "setup_error" ->
                        say("status.socUnreadable.setupError", mapOf("integration" to integration))
                    else -> say("status.socUnreadable.cause")
                }
                val percent = num(p["soc_percent"])?.let { number(format.locale, it, 0) }
                val plain = say("status.socUnreadable.plain", mapOf("cause" to cause))
                when (p["basis"]) {
                    "estimate" ->
                        if (percent == null) plain
                        else say("status.socUnreadable.estimate", mapOf("cause" to cause, "soc" to percent))
                    "last_known" -> {
                        val readAt = instant(p["read_at"])
                        when {
                            percent == null -> plain
                            readAt == null || zone == null ->
                                say("status.socUnreadable.lastKnownNoTime", mapOf("cause" to cause, "soc" to percent))
                            else -> say(
                                "status.socUnreadable.lastKnown",
                                mapOf("cause" to cause, "soc" to percent, "time" to moment(readAt))
                            )
                        }
                    }
                    "full_charge" -> say("status.socUnreadable.fullCharge", mapOf("cause" to cause))
                    else -> plain
                }
            }
            "target_reached" -> {
                // The percent is shown rounded (the comparison that stopped the charge never was). Told with the
                // time of the stop; without one (an older Home Assistant) the age of the reading it was made on.
                val soc = number(format.locale, num(p["soc_percent"]) ?: 0.0, 0)
                val estimated = p["basis"] == "estimate"
                val stoppedAt = instant(p["stopped_at"])
                val ageS = num(p["reading_age_s"])
                val age = when {
                    ageS == null || ageS < 60 -> null
                    ageS < 3600 -> say("status.targetAgeMinutes", mapOf("n" to number(format.locale, Math.floor(ageS / 60), 0)))
                    else -> say("status.targetAgeHours", mapOf("n" to number(format.locale, Math.floor(ageS / 3600), 0)))
                }
                if (stoppedAt != null && zone != null) {
                    say(
                        if (estimated) "status.targetStoppedEstimateAt" else "status.targetStoppedAt",
                        mapOf("soc" to soc, "time" to moment(stoppedAt))
                    )
                } else if (age == null) {
                    when {
                        estimated -> say("status.targetStoppedEstimate", mapOf("soc" to soc))
                        ageS == null -> say("status.targetStopped", mapOf("soc" to soc))
                        else -> say("status.targetStoppedNow", mapOf("soc" to soc))
                    }
                } else {
                    say(
                        if (estimated) "status.targetStoppedEstimateAge" else "status.targetStoppedAge",
                        mapOf("soc" to soc, "age" to age)
                    )
                }
            }
            "site_measurement_problem" -> measurementText(
                format,
                strings(p["no_value_phases"]),
                strings(p["no_value_entities"]),
                strings(p["stale_phases"]),
                num(p["max_age_s"])
            )
            // The reason a plan could not be made: its own sentence where the card has one.
            "planning_unavailable" -> say(PLANNING_UNAVAILABLE_KEYS[p["reason"]] ?: key)
            // A plan that cannot meet the departure: the state of charge (whole percent down) or the energy.
            "departure_shortfall" -> {
                val at = instant(p["departure"])?.takeIf { zone != null }
                val kwh = num(p["kwh"])
                val soc = num(p["soc_percent"])
                val requested = num(p["requested_kwh"])
                val time = at?.let { clock(it) }
                fun withTime(base: String, params: Map<String, String>) =
                    if (time == null) say("${base}NoTime", params) else say(base, params + ("time" to time))
                val energy = number(format.locale, kwh ?: 0.0, 1)
                when {
                    soc != null -> withTime("status.departureShortfall.soc", mapOf(
                        "percent" to number(format.locale, Math.floor(soc), 0), "kwh" to energy))
                    requested != null && kwh != null -> withTime("status.departureShortfall.kwh", mapOf(
                        "kwh" to energy, "requested" to number(format.locale, requested, 1)))
                    else -> say(key)
                }
            }
            "duplicate_charger" -> say(key, mapOf("other" to (p["other"] as? String ?: "")))
            // Why solar has no full basis: the entity concerned where one is named (the card's `basisWording`).
            "solar_no_grid_power" -> entity(p)?.let { say("strategy.status.solar.noGridPowerEntity", mapOf("entity" to it)) }
                ?: say(key)
            "solar_battery_unreadable" -> say(key, mapOf("entity" to (entity(p) ?: "")))
            // Not set: the hint names the site's page for this charger, "Wiring for {charger}", as the card's does.
            "solar_charger_current_missing" ->
                entity(p)?.let { say("strategy.status.solar.chargerCurrentUnreadable", mapOf("entity" to it)) }
                    ?: ownCurrentSensors(p)?.let { say("strategy.status.solar.chargerCurrentNotSetOwn", it + ("charger" to format.charger)) }
                    ?: say(key, mapOf("charger" to format.charger))
            "solar_site_incomplete" -> say(key, mapOf("phases" to strings(p["phases"]).joinToString(", ")))
            // A charger that cannot say when a car is plugged in: only a Start or a plan window ends the Stop.
            "site_meter_unavailable" -> say(
                if (p["cause"] == "inverter_standby") "status.meterUnavailable.inverter" else key,
                mapOf("entities" to meterNames(p).joinToString(", "))
            )
            // A signed meter read as unsigned: the phases that read negative, and the setting that fixes it.
            "site_current_negative" -> say(key, mapOf("phases" to joinPhases(format.language, strings(p["phases"]))))
            "need_limited_by_room", "filling_to_limit", "fill_room_unknown" ->
                say(key, mapOf("kwh" to number(format.locale, num(p["kwh"]) ?: 0.0, 1)))
            // The battery size learned from charging, while nobody states one: whole kWh, as the card writes it.
            "battery_size_learned" -> say(key, mapOf("kwh" to number(format.locale, num(p["kwh"]) ?: 0.0, 0)))
            "charging_to_vehicle_limit" -> say(key, mapOf("percent" to number(format.locale, num(p["percent"]) ?: 100.0, 0)))
            "min_soc_charging" -> say(key, mapOf("percent" to number(format.locale, num(p["percent"]) ?: 0.0, 0)))
            "remaining_need_estimated" -> say(
                // Counted from the recorded charges, or kept from the meter's last reading.
                if (p["basis"] == "sessions") "issue.needFromSessions" else key,
                mapOf("kwh" to number(format.locale, num(p["kwh"]) ?: 0.0, 1))
            )
            else -> say(key)
        }
    }

    /**
     * The card's `measurementProblemText`: the phases with no value (and the entities they are read
     * from), then the phases older than the maximum age; the general sentence when there is neither.
     */
    internal fun measurementText(
        format: StatusFormat,
        noValuePhases: List<String>,
        noValueEntities: List<String>,
        stalePhases: List<String>,
        maxAgeS: Double?
    ): String {
        val language = format.language
        fun say(key: String, params: Map<String, String>): String {
            var text = HaStatusWording.text(language, key).orEmpty()
            for ((name, value) in params) text = text.replace("{$name}", value)
            return text
        }
        fun form(count: Int) = if (count == 1) "one" else "other"
        val parts = mutableListOf<String>()
        if (noValuePhases.isNotEmpty()) {
            val where = if (noValueEntities.isNotEmpty()) " (${noValueEntities.joinToString(", ")})" else ""
            parts += say(
                "status.siteMeasurement.noValue.${form(noValuePhases.size)}",
                mapOf("phases" to joinPhases(language, noValuePhases), "where" to where)
            )
        }
        if (stalePhases.isNotEmpty()) {
            parts += say(
                "status.siteMeasurement.stale.${form(stalePhases.size)}",
                mapOf(
                    "phases" to joinPhases(language, stalePhases),
                    "seconds" to number(format.locale, maxAgeS ?: 0.0, 0)
                )
            )
        }
        return if (parts.isEmpty()) say("issue.siteMeasurement", emptyMap()) else parts.joinToString(" ")
    }

    private fun strings(value: Any?): List<String> = (value as? List<*>)?.filterIsInstance<String>() ?: emptyList()

    /** The charger integration's own current sensors a line names, when it names both (the card's wording). */
    private fun ownCurrentSensors(params: Map<String, Any?>): Map<String, String>? {
        val integration = (params["integration"] as? String)?.takeIf { it.isNotEmpty() } ?: return null
        val sensors = (params["sensors"] as? String)?.takeIf { it.isNotEmpty() } ?: return null
        return mapOf("integration" to integration, "sensors" to sensors)
    }

    /** The entity a line names: its friendly name (`entity_name`) when given, else its id. */
    private fun entity(params: Map<String, Any?>): String? =
        (params["entity_name"] as? String)?.takeIf { it.isNotEmpty() }
            ?: (params["entity"] as? String)?.takeIf { it.isNotEmpty() }

    /** The meter's sensors by friendly name where `entity_names` runs parallel to `entities`. */
    private fun meterNames(params: Map<String, Any?>): List<String> {
        val ids = strings(params["entities"])
        val names = strings(params["entity_names"])
        return if (names.size == ids.size) names.mapIndexed { i, name -> name.ifEmpty { ids[i] } } else ids
    }

    /** The card's long "and" list (`Intl.ListFormat`): "L1 and L2", "L1, L2, and L3" (no serial comma outside English). */
    private fun joinPhases(language: String, items: List<String>): String {
        val and = when (language) {
            "sv" -> "och"
            "da", "nb" -> "og"
            "fi" -> "ja"
            "de" -> "und"
            "nl" -> "en"
            "es" -> "y"
            "fr" -> "et"
            else -> "and"
        }
        return when (items.size) {
            0 -> ""
            1 -> items[0]
            2 -> "${items[0]} $and ${items[1]}"
            else -> items.dropLast(1).joinToString(", ") + (if (language == "en") ", " else " ") + "$and ${items.last()}"
        }
    }

    /**
     * One weekday as the "prices for Thursday" sentence takes it (the card's `weekdaySingular`): the name in the
     * language's own case (`Thursday`, `torsdag`, `Donnerstag`, `jeudi`), and in Finnish the genitive the sentence
     * needs (`torstain`, `keskiviikon`); `null` for a number that is no ISO weekday.
     */
    internal fun weekdaySingular(language: String, isoWeekday: Double?): String? {
        val number = isoWeekday?.takeIf { it == Math.floor(it) && it >= 1 && it <= 7 }?.toInt() ?: return null
        val locale = if (language == "en") Locale.UK else Locale.forLanguageTag(language)
        val name = DayOfWeek.of(number).getDisplayName(TextStyle.FULL_STANDALONE, locale)
        if (language != "fi") return name
        // Every name takes -n; keskiviikko also loses a k (keskiviikon).
        val lower = name.lowercase(locale)
        return if (lower.endsWith("kko")) "${lower.dropLast(3)}kon" else "${lower}n"
    }

    /** [age] milliseconds as the card's own short age: minutes under an hour, whole hours after. */
    fun ageText(language: String, ageMs: Long): String {
        val minutes = Math.max(0L, ageMs / 60_000L)
        val (key, n) = if (minutes < 60) "status.targetAgeMinutes" to minutes else "status.targetAgeHours" to minutes / 60
        return (HaStatusWording.text(language, key) ?: "{n}").replace("{n}", n.toString())
    }

    /** The staleness note: "updated 45 min ago". */
    fun staleSuffix(language: String, ageMs: Long): String =
        (HaStatusWording.text(language, HaStatusWording.STALE_SUFFIX) ?: "").replace("{age}", ageText(language, ageMs))

    private fun instant(value: Any?): Instant? =
        (value as? String)?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

    /**
     * The figures of a charge after a missed departure: the car's level of its target (whole percent, rounded
     * down), else the energy delivered of the energy asked for; null when neither is known. `first` is true for kWh.
     */
    private fun catchUpFigures(locale: Locale, p: Map<String, Any?>): Pair<Boolean, Map<String, String>>? {
        val target = num(p["target"])
        val level = num(p["level"])
        if (target != null && level != null) {
            return false to mapOf(
                "level" to number(locale, Math.floor(level), 0), "target" to number(locale, target, 0)
            )
        }
        val kwh = num(p["kwh"])
        val requested = num(p["requested_kwh"])
        if (target == null && kwh != null && requested != null) {
            return true to mapOf("kwh" to number(locale, kwh, 1), "requested" to number(locale, requested, 1))
        }
        return null
    }

    private fun num(value: Any?): Double? = (value as? Double)?.takeIf { it.isFinite() }

    /** Whether a line's level is the month's peak (a demand charge's, already paid for) above the target as set. */
    private fun monthPeak(params: Map<String, Any?>): Boolean {
        val target = num(params["target_kw"]) ?: return false
        val set = num(params["set_kw"]) ?: return false
        return target > set + 1e-9
    }

    /** A number with exactly [digits] decimals, as the card's `formatFixed` writes it ("6,0"). */
    internal fun fixed(locale: Locale, value: Double, digits: Int): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = digits
            maximumFractionDigits = digits
            roundingMode = java.math.RoundingMode.HALF_UP
        }.format(value)

    internal fun number(locale: Locale, value: Double, digits: Int): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = 0
            maximumFractionDigits = digits
            // The card's (Intl) rounding: halves go up, so 17.25 is 17.3 here as there.
            roundingMode = java.math.RoundingMode.HALF_UP
        }.format(value)
}
