package se.sensnology.spotnav.notify

import org.json.JSONObject
import se.sensnology.spotnav.ha.dashboard.ConnectionState
import se.sensnology.spotnav.ha.dashboard.Dashboard
import se.sensnology.spotnav.ha.dashboard.FullCarRule
import se.sensnology.spotnav.ha.settings.HaSettingsStrategy
import se.sensnology.spotnav.ha.settings.NotificationEvent
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * What one dashboard read says about the events a notification can be about, kept between two
 * background checks (see [NotificationRules]). Times are `HH:MM` in the market's zone already, so a
 * message needs nothing else.
 */
internal data class NotificationSnapshot(
    val at: Instant,
    /** The charge is on (`live.charging`, or the connection says charging). */
    val charging: Boolean,
    /** A car is plugged in: `true`, `false`, or `null` when the charger cannot say. */
    val connected: Boolean?,
    /** What identifies the installed plan (its windows); `null` with none. */
    val planKey: String?,
    /** When the installed plan's next or current window starts. */
    val planStart: String?,
    /** A window of the installed plan is open now, and when it ends. */
    val windowOpen: Boolean,
    val windowEnd: String?,
    /** A window of the installed plan ends after now. */
    val windowsLeft: Boolean,
    /**
     * Why a charge SpotNav expected is not running (`not_started`, `charger_unavailable`,
     * `held_by_charger`, `charger_disabled`, `vehicle_not_requesting`), or `null` when nothing is wrong.
     */
    val stopReason: String?,
    /** The departure cannot be met with the energy that remains. */
    val atRisk: Boolean,
    /** The departure's wall time, when one is set. */
    val departure: String?,
    /** The target state of charge was reached and the charge stopped there. */
    val targetReached: Boolean,
    val targetPercent: Double?,
    /** What remains of a manual need (Home Assistant 1.9), `null` where nothing counts it. */
    val remainingKwh: Double?,
    /** The energy of the plan the preview proposes. */
    val plannedKwh: Double?,
    /**
     * How many new plans Home Assistant told (`plan_notice.seq`): when it states it, a new plan is told when it
     * rises and [planKey] is not compared. `null` from an older Home Assistant.
     */
    val planNotice: Long? = null,
    /**
     * The car's level the target stop was told with (`target_reached`'s `soc_percent`) and how it is known (`basis`:
     * `reading` or `estimate`); `null` from a Home Assistant that does not say.
     */
    val targetLevel: Double? = null,
    val targetBasis: String? = null,
    /**
     * The estimated level the car ended the plan's charge at while the plan waits for the car's level
     * (`car_ended_waiting` with `estimated`), `null` otherwise: Home Assistant tells that end as a completion.
     */
    val carEndedEstimate: Double? = null,
    /** A person stopped or paused the charge (the status line `paused`): the plan's charge ending then is theirs, not done. */
    val personPaused: Boolean = false,
    /** The dashboard shows the charger not ready (`charger_unavailable`, or its connection in error): no baseline for the target. */
    val notReady: Boolean = false,
    /** A completion was told for this charge and the car has not been unplugged nor a new charge started since. */
    val completeTold: Boolean = false,
    /**
     * The car takes no current below its target and SpotNav could not start the charge in the car (`car_refuses`):
     * the car's level and the target it was told with, `null` when not known or not said.
     */
    val carRefusesLevel: Double? = null,
    val carRefusesTarget: Double? = null,
    /** When Home Assistant told it (`car_refuses`' `since`), the same across a Home Assistant restart. */
    val carRefusesSince: String? = null,
    /**
     * The `since` of the last notice this check actually posted, carried from check to check (also over a baseline
     * and a check without the line): the notice is told once per `since`, so a line that leaves and comes back after
     * a restart is not told again, while one held back (not chosen, the repeat limit, another reason first) still is.
     */
    val carRefusesTold: String? = null,
    /**
     * Whether a car is plugged in as last known: [connected], or while the charger cannot say (`null`) the reading
     * before, as Home Assistant keeps it. Filled by [NotificationRules.derive]; `null` until anything is known.
     */
    val knownConnected: Boolean? = null,
    /** A `plan_at_risk` was told and the departure has stayed at risk since: not told again on a new plug-in. */
    val atRiskTold: Boolean = false
) {
    /** The car is known to be away: no outcome of a charge that cannot happen is told (Home Assistant's rule). */
    val away: Boolean get() = (knownConnected ?: connected) == false

    fun toJson(): JSONObject = JSONObject().apply {
        put("at", at.toEpochMilli())
        put("charging", charging)
        put("connected", connected ?: JSONObject.NULL)
        put("plan_key", planKey ?: JSONObject.NULL)
        put("plan_start", planStart ?: JSONObject.NULL)
        put("window_open", windowOpen)
        put("window_end", windowEnd ?: JSONObject.NULL)
        put("windows_left", windowsLeft)
        put("stop_reason", stopReason ?: JSONObject.NULL)
        put("at_risk", atRisk)
        put("departure", departure ?: JSONObject.NULL)
        put("target_reached", targetReached)
        put("target_percent", targetPercent ?: JSONObject.NULL)
        put("target_level", targetLevel ?: JSONObject.NULL)
        put("target_basis", targetBasis ?: JSONObject.NULL)
        put("car_ended_estimate", carEndedEstimate ?: JSONObject.NULL)
        put("remaining_kwh", remainingKwh ?: JSONObject.NULL)
        put("planned_kwh", plannedKwh ?: JSONObject.NULL)
        put("plan_notice", planNotice ?: JSONObject.NULL)
        put("person_paused", personPaused)
        put("not_ready", notReady)
        put("complete_told", completeTold)
        put("car_refuses_level", carRefusesLevel ?: JSONObject.NULL)
        put("car_refuses_target", carRefusesTarget ?: JSONObject.NULL)
        put("car_refuses_since", carRefusesSince ?: JSONObject.NULL)
        put("car_refuses_told", carRefusesTold ?: JSONObject.NULL)
        put("known_connected", knownConnected ?: JSONObject.NULL)
        put("at_risk_told", atRiskTold)
    }

    companion object {
        /** A stored snapshot, or `null` when it is not one (then the next read is a baseline). */
        fun fromJson(json: JSONObject): NotificationSnapshot? = runCatching {
            fun text(key: String) = json.opt(key) as? String
            fun number(key: String) = (json.opt(key) as? Number)?.toDouble()
            fun flag(key: String) = json.opt(key) as? Boolean ?: error("$key")
            NotificationSnapshot(
                at = Instant.ofEpochMilli((json.opt("at") as Number).toLong()),
                charging = flag("charging"),
                connected = json.opt("connected") as? Boolean,
                planKey = text("plan_key"),
                planStart = text("plan_start"),
                windowOpen = flag("window_open"),
                windowEnd = text("window_end"),
                windowsLeft = flag("windows_left"),
                stopReason = text("stop_reason"),
                atRisk = flag("at_risk"),
                departure = text("departure"),
                targetReached = flag("target_reached"),
                targetPercent = number("target_percent"),
                targetLevel = number("target_level"),
                targetBasis = text("target_basis"),
                carEndedEstimate = number("car_ended_estimate"),
                remainingKwh = number("remaining_kwh"),
                plannedKwh = number("planned_kwh"),
                planNotice = (json.opt("plan_notice") as? Number)?.toLong(),
                personPaused = json.opt("person_paused") as? Boolean ?: false,
                notReady = json.opt("not_ready") as? Boolean ?: false,
                completeTold = json.opt("complete_told") as? Boolean ?: false,
                carRefusesLevel = number("car_refuses_level"),
                carRefusesTarget = number("car_refuses_target"),
                carRefusesSince = text("car_refuses_since"),
                carRefusesTold = text("car_refuses_told"),
                knownConnected = json.opt("known_connected") as? Boolean,
                atRiskTold = json.opt("at_risk_told") as? Boolean ?: false
            )
        }.getOrNull()
    }
}

/** One notification to post: the event and the facts its message is worded with. */
internal data class LocalEvent(
    val event: NotificationEvent,
    /** `plan_stopped`: why (`stopped`, `not_started`, ...); `charge_complete`: `target`, `energy` or `plan_done`. */
    val reason: String? = null,
    /** `HH:MM`: the departure, the window's end, or the new plan's start. */
    val time: String? = null,
    val percent: Double? = null,
    val kwh: Double? = null,
    /** `charge_complete` at the target: the car's level it was told with, and `reading` or `estimate`. */
    val level: Double? = null,
    val basis: String? = null
)

/** What one check decided: the events to post, and when each kind was last posted. */
internal data class Derivation(val events: List<LocalEvent>, val lastSent: Map<NotificationEvent, Instant>, val snapshot: NotificationSnapshot? = null)

/**
 * The phone's own background check, as rules: a dashboard becomes a [NotificationSnapshot], and two
 * successive snapshots become the events of `docs/notifications.md` in the Home Assistant
 * integration -- the same events Home Assistant sends through the Companion app, judged from what the
 * dashboard says rather than from inside Home Assistant. Pure, so every rule is tested.
 */
internal object NotificationRules {
    /** The same event for the same charger is not posted again within this long. */
    val QUIET: Duration = Duration.ofMinutes(15)

    /** A window must have been open this long before a charge that has not started is told about. */
    val GRACE: Duration = Duration.ofMinutes(3)

    /** A previous snapshot older than this is no baseline for a change: the next one starts afresh. */
    val STALE: Duration = Duration.ofHours(3)

    private const val NEED_MET_KWH = 0.05

    /** `plan_stopped`'s reason when the charger keeps charging under a person's Stop. */
    const val IGNORES_STOP = "charger_ignores_stop"

    /**
     * `plan_stopped`'s reason when the car takes no current the charger offers below its target and SpotNav could not
     * start the charge in the car (the status line `car_refuses`, until the car draws or is unplugged).
     */
    const val CAR_REFUSES = "car_refuses"

    /** The reasons told whatever the plan says, and when they begin, whatever reason stood before. */
    private val OWN_REASONS = setOf(IGNORES_STOP, CAR_REFUSES)

    /** Lines under which a charge that is not running is no fault (`docs/notifications.md`). */
    private val EXCUSED = setOf(
        "paused", "target_reached", "hybrid_satisfied", "nothing_to_charge", "waiting_for_vehicle_update",
        "car_ended_waiting", "load_balancing_limited", "balancing_paused", "sun_past_target",
        // The car stopped the plan's charge by itself and nothing shows it has room: no window starts it again.
        "car_ended_done",
        // The car ends a charge to its own limit itself: one that stops there is full, not a fault.
        "charging_to_vehicle_limit", "topping_off", "not_reached_after_departure",
        // The car ended that charge full and the charger is left on for what the car draws by itself.
        "left_on_full"
    )

    private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun snapshot(dashboard: Dashboard, now: Instant, fallbackZone: ZoneId = ZoneId.systemDefault()): NotificationSnapshot {
        val zone = dashboard.market.timezone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: fallbackZone
        fun clock(instant: Instant) = CLOCK.format(instant.atZone(zone))
        val periods = dashboard.plan.installed?.periods.orEmpty()
            .map { it.start.toInstant() to it.end.toInstant() }
            .sortedBy { it.first }
        val open = periods.firstOrNull { (start, end) -> !now.isBefore(start) && now.isBefore(end) }
        val next = periods.firstOrNull { (_, end) -> now.isBefore(end) }
        val connection = dashboard.connection
        val connected = when (connection) {
            ConnectionState.DISCONNECTED -> false
            ConnectionState.CONNECTED, ConnectionState.CHARGING, ConnectionState.PAUSED, ConnectionState.FINISHED, ConnectionState.WAITING -> true
            ConnectionState.ERROR, null -> null
        }
        val charging = dashboard.live.charging || connection == ConnectionState.CHARGING
        val codes = dashboard.status.lines.map { it.code }.toSet()
        val targetLine = dashboard.status.lines.firstOrNull { it.code == "target_reached" }?.params
        val carEnded = dashboard.status.lines.firstOrNull { it.code == "car_ended_waiting" }?.params
        val carRefuses = dashboard.status.lines.firstOrNull { it.code == "car_refuses" }?.params
        val remaining = dashboard.plan.remainingKwh
        val expected = open != null &&
            Duration.between(open.first, now) >= GRACE &&
            connected != false &&
            dashboard.settings?.strategy != HaSettingsStrategy.SOLAR &&
            codes.none { it in EXCUSED } &&
            (remaining == null || remaining > NEED_MET_KWH)
        val stopReason = when {
            // SpotNav gave up stopping a charger under a person's Stop: told whatever the plan says.
            "charger_ignores_stop" in codes -> IGNORES_STOP
            // The car refuses the offered current in any charge SpotNav runs: told whatever the plan says.
            carRefuses != null -> CAR_REFUSES
            !expected -> null
            "charger_unavailable" in codes -> "charger_unavailable"
            "held_by_charger" in codes -> "held_by_charger"
            "charger_disabled" in codes -> "charger_disabled"
            !charging -> "not_started"
            FullCarRule.advisory(dashboard) -> "vehicle_not_requesting"
            else -> null
        }
        val settings = dashboard.settings
        return NotificationSnapshot(
            at = now,
            charging = charging,
            connected = connected,
            planKey = periods.takeIf { it.isNotEmpty() }?.joinToString(";") { (start, end) -> "$start/$end" },
            planStart = next?.first?.let(::clock),
            windowOpen = open != null,
            windowEnd = open?.second?.let(::clock),
            windowsLeft = next != null,
            stopReason = stopReason,
            atRisk = dashboard.planningReason == "deadline_too_short",
            departure = settings?.takeIf { it.departureEnabled }?.departureTime,
            targetReached = "target_reached" in codes,
            targetPercent = dashboard.soc?.targetPercent ?: settings?.target?.targetPercent,
            targetLevel = targetLine?.get("soc_percent") as? Double,
            targetBasis = targetLine?.get("basis") as? String,
            carEndedEstimate = carEnded?.takeIf { it["estimated"] == true }?.get("soc_percent") as? Double,
            remainingKwh = remaining,
            plannedKwh = dashboard.plan.proposal?.plannedKwh,
            planNotice = dashboard.planNotice,
            personPaused = "paused" in codes,
            notReady = "charger_unavailable" in codes || connection == ConnectionState.ERROR,
            carRefusesLevel = carRefuses?.get("soc_percent") as? Double,
            carRefusesTarget = carRefuses?.get("target") as? Double,
            carRefusesSince = carRefuses?.get("since") as? String
        )
    }

    /**
     * The events between [previous] and [current] that are [chosen] and not quiet. Without a usable
     * [previous] (the first check, or one long ago) nothing is told: a check is not an event.
     */
    fun derive(
        previous: NotificationSnapshot?,
        current: NotificationSnapshot,
        chosen: Set<NotificationEvent>,
        lastSent: Map<NotificationEvent, Instant>
    ): Derivation {
        // A charger that cannot say (offline) keeps the last known reading, as Home Assistant does.
        val known = current.connected ?: previous?.let { it.knownConnected ?: it.connected }
        @Suppress("NAME_SHADOWING")
        val current = current.copy(knownConnected = known)
        if (previous == null || Duration.between(previous.at, current.at) > STALE || current.at.isBefore(previous.at)) {
            return Derivation(
                emptyList(),
                lastSent,
                current.copy(
                    completeTold = previous?.completeTold ?: false,
                    carRefusesTold = previous?.carRefusesTold,
                    atRiskTold = current.atRisk && previous?.atRiskTold == true
                )
            )
        }
        val found = changes(previous, current)
        val sent = lastSent.toMutableMap()
        // A completion is told once per charge: again only after the car was unplugged or a new charge started.
        var told = previous.completeTold && current.connected != false && !(current.charging && !previous.charging)
        var refusesTold = previous.carRefusesTold
        // A told `plan_at_risk` stands until the departure is no longer at risk: an unplug and a new plug-in do not
        // tell it again.
        var riskTold = previous.atRiskTold && current.atRisk
        val events = found.filter { event ->
            if (event.event == NotificationEvent.CHARGE_COMPLETE && told) return@filter false
            if (event.event == NotificationEvent.PLAN_AT_RISK && riskTold) return@filter false
            val last = sent[event.event]
            val quiet = last != null && Duration.between(last, current.at) < QUIET
            (event.event in chosen && !quiet).also {
                if (it) sent[event.event] = current.at
                if (it && event.event == NotificationEvent.CHARGE_COMPLETE) told = true
                if (it && event.event == NotificationEvent.PLAN_AT_RISK) riskTold = true
                if (it && event.event == NotificationEvent.PLAN_STOPPED && event.reason == CAR_REFUSES) {
                    refusesTold = current.carRefusesSince ?: refusesTold
                }
            }
        }
        return Derivation(
            events,
            sent,
            current.copy(completeTold = told, carRefusesTold = refusesTold, atRiskTold = riskTold)
        )
    }

    /** Every event the change from [before] to [now] is, chosen or not, in the contract's order. */
    private fun changes(before: NotificationSnapshot, now: NotificationSnapshot): List<LocalEvent> = buildList {
        // A window that does not start while the car is away is no fault (Home Assistant's rule).
        fun stop(snapshot: NotificationSnapshot) = snapshot.stopReason.takeUnless { it == "not_started" && snapshot.away }
        val stopNow = stop(now)
        val stopBefore = stop(before)
        // The car refusing is told once per `since` (Home Assistant keeps it across its restart); without one, when
        // the line comes.
        val since = now.carRefusesSince
        val refusesNew = if (since != null) since != before.carRefusesTold && since != before.carRefusesSince
            else stopBefore != CAR_REFUSES
        val own = if (stopNow == CAR_REFUSES) refusesNew
            else stopNow in OWN_REASONS && stopBefore != stopNow
        if (own || (stopNow != null && stopNow !in OWN_REASONS && stopBefore == null)) {
            val reason = if (stopNow == "not_started" && before.charging) "stopped" else stopNow
            if (reason == CAR_REFUSES) {
                add(
                    LocalEvent(
                        NotificationEvent.PLAN_STOPPED, reason = reason, level = now.carRefusesLevel, percent = now.carRefusesTarget
                    )
                )
            } else {
                add(LocalEvent(NotificationEvent.PLAN_STOPPED, reason = reason))
            }
        }
        // The plan is made while the car is away too (for the next plug-in): its departure at risk is told only with a
        // car there, so one that arose while it was away is told at the plug-in if it still stands then.
        if (now.atRisk && !now.away && !(before.atRisk && !before.away)) {
            add(LocalEvent(NotificationEvent.PLAN_AT_RISK, time = now.departure))
        }
        complete(before, now)?.let(::add)
        if (now.charging && !before.charging) add(LocalEvent(NotificationEvent.CHARGE_STARTED, time = now.windowEnd))
        if (now.connected == true && before.connected == false) add(LocalEvent(NotificationEvent.PLUGGED_IN))
        if (now.connected == false && before.connected == true) add(LocalEvent(NotificationEvent.UNPLUGGED))
        val newPlan = if (now.planNotice != null) {
            // Home Assistant decides what is a new plan (not while the car is away, once per burst, not the rest
            // of a told plan): told when its count rises. The first count after an update is a baseline.
            before.planNotice != null && now.planNotice != before.planNotice
        } else {
            now.planKey != null && now.planKey != before.planKey
        }
        if (newPlan && now.planStart != null) {
            add(LocalEvent(NotificationEvent.PLAN_INSTALLED, time = now.planStart, kwh = now.plannedKwh))
        }
    }

    private fun complete(before: NotificationSnapshot, now: NotificationSnapshot): LocalEvent? {
        val event = NotificationEvent.CHARGE_COMPLETE
        val was = before.remainingKwh
        val left = now.remainingKwh
        // A read while the charger was not ready lacks the status lines: no baseline for the target.
        val baseline = !before.notReady
        return when {
            baseline && now.targetReached && !before.targetReached -> LocalEvent(
                event, reason = "target", percent = now.targetPercent, level = now.targetLevel, basis = now.targetBasis
            )
            // The car ended the plan's charge short of the target on an estimate: told once, as Home Assistant does.
            baseline && now.carEndedEstimate != null && before.carEndedEstimate == null -> LocalEvent(
                event, reason = "target", percent = now.targetPercent, level = now.carEndedEstimate, basis = "estimate"
            )
            was != null && was > NEED_MET_KWH && left != null && left <= NEED_MET_KWH -> LocalEvent(event, reason = "energy")
            // A person's Stop clears the plan too: their stop, not a plan that is done.
            before.charging && before.windowOpen && !now.charging && !now.windowsLeft && !now.personPaused ->
                LocalEvent(event, reason = "plan_done")
            else -> null
        }
    }
}
