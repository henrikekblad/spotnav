package se.sensnology.spotnav.notify

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.sensnology.spotnav.ha.dashboard.Dashboard
import se.sensnology.spotnav.ha.settings.NotificationEvent
import se.sensnology.spotnav.ha.settings.NotificationEvent.CHARGE_COMPLETE
import se.sensnology.spotnav.ha.settings.NotificationEvent.CHARGE_STARTED
import se.sensnology.spotnav.ha.settings.NotificationEvent.PLAN_AT_RISK
import se.sensnology.spotnav.ha.settings.NotificationEvent.PLAN_INSTALLED
import se.sensnology.spotnav.ha.settings.NotificationEvent.PLAN_STOPPED
import se.sensnology.spotnav.ha.settings.NotificationEvent.PLUGGED_IN
import se.sensnology.spotnav.ha.settings.NotificationEvent.UNPLUGGED
import se.sensnology.spotnav.testing.FakeKeyValueStore
import se.sensnology.spotnav.testing.HaFixtures
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

class NotificationRulesTest {
    private val t0 = Instant.parse("2026-09-22T06:00:00Z")
    private val all = NotificationEvent.entries.toSet()

    /**
     * The idle charger's dashboard with its installed window stated here (06:45-15:30), not taken from how the
     * fixture's plan happens to fall (Home Assistant's automatic charge periods may split it).
     */
    private fun startIdle(): JSONObject = HaFixtures.json("dashboard/start_idle.json").apply {
        getJSONObject("plan").getJSONObject("installed").put("periods", org.json.JSONArray().put(
            JSONObject().put("start", "2026-09-22T06:45:00+00:00").put("end", "2026-09-22T15:30:00+00:00")
        ))
    }

    private fun snap(
        at: Instant = t0,
        charging: Boolean = false,
        connected: Boolean? = true,
        planKey: String? = null,
        planStart: String? = null,
        windowOpen: Boolean = false,
        windowEnd: String? = null,
        windowsLeft: Boolean = false,
        stopReason: String? = null,
        atRisk: Boolean = false,
        departure: String? = null,
        targetReached: Boolean = false,
        targetPercent: Double? = null,
        remainingKwh: Double? = null,
        plannedKwh: Double? = null,
        planNotice: Long? = null
    ) = NotificationSnapshot(
        at, charging, connected, planKey, planStart, windowOpen, windowEnd, windowsLeft, stopReason, atRisk,
        departure, targetReached, targetPercent, remainingKwh, plannedKwh, planNotice
    )

    private fun events(
        before: NotificationSnapshot?,
        now: NotificationSnapshot,
        chosen: Set<NotificationEvent> = all,
        lastSent: Map<NotificationEvent, Instant> = emptyMap()
    ) = NotificationRules.derive(before, now, chosen, lastSent).events

    private val later = t0.plus(Duration.ofMinutes(15))

    @Test fun theFirstCheckIsABaselineAndNeverAnEvent() {
        assertEquals(emptyList<LocalEvent>(), events(null, snap(charging = true, stopReason = "not_started", atRisk = true)))
    }

    @Test fun aCheckLongAfterTheLastStartsAfresh() {
        val stale = snap(at = t0.minus(Duration.ofHours(4)))
        assertEquals(emptyList<LocalEvent>(), events(stale, snap(connected = false)))
    }

    @Test fun aChargeThatStoppedInAWindowIsToldOnceWhileItLasts() {
        val running = snap(charging = true, windowOpen = true, windowsLeft = true)
        val stopped = snap(at = later, charging = false, windowOpen = true, windowsLeft = true, stopReason = "not_started")
        assertEquals(listOf(LocalEvent(PLAN_STOPPED, reason = "stopped")), events(running, stopped))
        // Still stopped at the next check: nothing new.
        assertEquals(emptyList<LocalEvent>(), events(stopped, stopped.copy(at = later.plus(Duration.ofMinutes(15)))))
        // Never started at all.
        val waiting = snap(windowOpen = true, windowsLeft = true)
        assertEquals(listOf(LocalEvent(PLAN_STOPPED, reason = "not_started")), events(waiting, stopped))
        // A named cause is told as such.
        assertEquals(
            listOf(LocalEvent(PLAN_STOPPED, reason = "held_by_charger")),
            events(waiting, stopped.copy(stopReason = "held_by_charger"))
        )
    }

    @Test fun anEventThatIsNotChosenIsNotTold() {
        val running = snap(charging = true, windowOpen = true, windowsLeft = true)
        val stopped = snap(at = later, windowOpen = true, windowsLeft = true, stopReason = "not_started")
        assertEquals(emptyList<LocalEvent>(), events(running, stopped, chosen = setOf(CHARGE_COMPLETE)))
    }

    @Test fun aPersonsStopInTheLastWindowIsNotAPlanThatIsDone() {
        // 1 November: a person stopped the charge in the plan's last window; the stop cleared the plan, which read
        // as the plan done ("the planned charge is complete") at the next check.
        val running = snap(charging = true, windowOpen = true, windowsLeft = true)
        val stopped = snap(at = later).copy(personPaused = true)
        assertEquals(emptyList<LocalEvent>(), events(running, stopped).filter { it.event == CHARGE_COMPLETE })
        assertEquals(
            listOf(LocalEvent(CHARGE_COMPLETE, reason = "plan_done")),
            events(running, snap(at = later)).filter { it.event == CHARGE_COMPLETE }
        )
    }

    @Test fun aPersonsPauseIsReadFromTheStatusLineAndKeptAcrossAStore() {
        val json = startIdle()
        json.getJSONObject("status").put("lines", org.json.JSONArray().put(
            JSONObject().put("code", "paused").put("params", JSONObject().put("choice", "manual").put("action", "stop"))
        ))
        val dashboard = Dashboard.parse(json)
        val snapshot = NotificationRules.snapshot(dashboard, t0, ZoneId.of("UTC"))
        assertTrue(snapshot.personPaused)
        assertTrue(NotificationSnapshot.fromJson(snapshot.toJson())!!.personPaused)
        assertFalse(NotificationSnapshot.fromJson(snap().toJson().apply { remove("person_paused") })!!.personPaused)
    }

    /** Runs the checks in order, as the phone keeps them, and answers each check's events. */
    private fun run(vararg checks: NotificationSnapshot): List<List<LocalEvent>> {
        var kept: NotificationSnapshot? = null
        var sent = emptyMap<NotificationEvent, Instant>()
        return checks.mapIndexed { index, check ->
            val d = NotificationRules.derive(kept, check.copy(at = t0.plus(Duration.ofMinutes(20L * index))), all, sent)
            kept = d.snapshot
            sent = d.lastSent
            d.events
        }
    }

    private fun risk(d: List<LocalEvent>) = d.filter { it.event == PLAN_AT_RISK }

    @Test fun aDepartureAtRiskIsNotToldWhileTheCarIsAway() {
        // 27 November: the plan made for the next plug-in said deadline_too_short with no car there.
        val away = snap(connected = false, departure = "07:30")
        assertEquals(emptyList<LocalEvent>(), run(away, away.copy(atRisk = true)).flatMap(::risk))
    }

    @Test fun aChargerThatCannotSayAfterAnUnplugKeepsTheCarAway() {
        val away = snap(connected = false, departure = "07:30")
        val offline = snap(connected = null, departure = "07:30", atRisk = true)
        assertEquals(emptyList<LocalEvent>(), run(away, offline, offline).flatMap(::risk))
        // Nor a window that does not start then.
        val waiting = offline.copy(windowOpen = true, windowsLeft = true, stopReason = "not_started")
        assertEquals(emptyList<LocalEvent>(), run(away, offline, waiting).flatten().filter { it.event == PLAN_STOPPED })
    }

    @Test fun aDepartureStillAtRiskAtThePlugInIsToldOnce() {
        val away = snap(connected = false, departure = "07:30", atRisk = true)
        val plugged = away.copy(connected = true)
        val told = listOf(LocalEvent(PLAN_AT_RISK, time = "07:30"))
        assertEquals(listOf(emptyList(), told, emptyList(), emptyList()), run(away, plugged, plugged, plugged.copy(connected = null)).map(::risk))
        // Unplugged and plugged in again while it stays at risk: not told again.
        assertEquals(emptyList<LocalEvent>(), run(away, plugged, away, plugged).drop(2).flatMap(::risk))
        // Once fine again, a new risk is told.
        assertEquals(told, run(away, plugged, plugged.copy(atRisk = false), plugged).drop(3).flatMap(::risk))
        // Fine by the plug-in: nothing.
        assertEquals(emptyList<LocalEvent>(), run(away, plugged.copy(atRisk = false)).flatMap(::risk))
    }

    @Test fun aPlugStateKnownBeforeIsKeptAcrossAStore() {
        val d = NotificationRules.derive(snap(connected = false), snap(at = later, connected = null), all, emptyMap())
        val kept = NotificationSnapshot.fromJson(d.snapshot!!.toJson())!!
        assertEquals(false, kept.knownConnected)
        assertTrue(kept.away)
    }

    @Test fun aDepartureAtRiskIsToldWithItsTime() {
        assertEquals(
            listOf(LocalEvent(PLAN_AT_RISK, time = "07:30")),
            events(snap(departure = "07:30"), snap(at = later, atRisk = true, departure = "07:30"))
        )
    }

    @Test fun aCompleteChargeIsToldByWhatCompletedIt() {
        assertEquals(
            listOf(LocalEvent(CHARGE_COMPLETE, reason = "target", percent = 80.0)),
            events(snap(charging = true), snap(at = later, targetReached = true, targetPercent = 80.0))
                .filter { it.event == CHARGE_COMPLETE }
        )
        assertEquals(
            listOf(LocalEvent(CHARGE_COMPLETE, reason = "energy")),
            events(snap(remainingKwh = 3.2), snap(at = later, remainingKwh = 0.0))
        )
        assertEquals(
            listOf(LocalEvent(CHARGE_COMPLETE, reason = "plan_done")),
            events(snap(charging = true, windowOpen = true, windowsLeft = true), snap(at = later))
        )
    }

    @Test fun startsPlugsAndNewPlansAreToldAsTheyChange() {
        assertEquals(
            listOf(LocalEvent(CHARGE_STARTED, time = "17:30")),
            events(snap(), snap(at = later, charging = true, windowOpen = true, windowEnd = "17:30", windowsLeft = true))
                .filter { it.event == CHARGE_STARTED }
        )
        assertEquals(listOf(LocalEvent(PLUGGED_IN)), events(snap(connected = false), snap(at = later, connected = true)))
        assertEquals(listOf(LocalEvent(UNPLUGGED)), events(snap(connected = true), snap(at = later, connected = false)))
        // A charger that cannot say whether a car is connected tells neither.
        assertEquals(emptyList<LocalEvent>(), events(snap(connected = null), snap(at = later, connected = false)))
        assertEquals(
            listOf(LocalEvent(PLAN_INSTALLED, time = "02:00", kwh = 12.5)),
            events(
                snap(planKey = "a"),
                snap(at = later, planKey = "b", planStart = "02:00", windowsLeft = true, plannedKwh = 12.5)
            )
        )
    }

    @Test fun theSameEventWithinFifteenMinutesIsQuietAndThenToldAgain() {
        val out = snap(connected = false)
        val inn = snap(at = later, connected = true)
        val first = NotificationRules.derive(out, inn, all, emptyMap())
        assertEquals(listOf(LocalEvent(PLUGGED_IN)), first.events)
        assertEquals(later, first.lastSent[PLUGGED_IN])
        // Unplugged and plugged in again within the quiet time: the second plug-in is not told.
        val again = NotificationRules.derive(
            out.copy(at = later.plusSeconds(60)), inn.copy(at = later.plusSeconds(600)), all, first.lastSent
        )
        assertEquals(emptyList<LocalEvent>(), again.events)
        assertEquals(later, again.lastSent[PLUGGED_IN])
        // After the quiet time it is.
        val afterwards = NotificationRules.derive(
            out.copy(at = later.plus(Duration.ofMinutes(20))), inn.copy(at = later.plus(Duration.ofMinutes(30))), all, first.lastSent
        )
        assertEquals(listOf(LocalEvent(PLUGGED_IN)), afterwards.events)
    }

    @Test fun aDashboardBecomesASnapshotInTheMarketsClock() {
        val dashboard = Dashboard.parse(startIdle())
        val zone = ZoneId.of("UTC")
        val before = NotificationRules.snapshot(dashboard, Instant.parse("2026-09-22T06:00:00Z"), zone)
        assertFalse(before.windowOpen)
        assertTrue(before.windowsLeft)
        assertEquals("08:45", before.planStart)
        assertNull(before.stopReason)
        assertNull(before.connected)
        // Inside the window but within the grace time: no fault yet.
        assertNull(NotificationRules.snapshot(dashboard, Instant.parse("2026-09-22T06:46:00Z"), zone).stopReason)
        // Inside the window, past the grace time, and not charging.
        val inWindow = NotificationRules.snapshot(dashboard, Instant.parse("2026-09-22T07:00:00Z"), zone)
        assertTrue(inWindow.windowOpen)
        assertEquals("17:30", inWindow.windowEnd)
        assertEquals("not_started", inWindow.stopReason)
        // Paused by a person: no fault.
        val paused = JSONObject(startIdle().toString())
        paused.getJSONObject("status").getJSONArray("lines").put(JSONObject().put("code", "paused").put("params", JSONObject()))
        assertNull(NotificationRules.snapshot(Dashboard.parse(paused), Instant.parse("2026-09-22T07:00:00Z"), zone).stopReason)
        // An unplugged car: no fault either.
        val unplugged = JSONObject(startIdle().toString())
        unplugged.put("connection", JSONObject().put("state", "disconnected").put("source", JSONObject.NULL))
        val out = NotificationRules.snapshot(Dashboard.parse(unplugged), Instant.parse("2026-09-22T07:00:00Z"), zone)
        assertEquals(false, out.connected)
        assertNull(out.stopReason)
    }

    private fun idleWith(code: String, params: JSONObject = JSONObject()): Dashboard {
        val json = startIdle()
        json.getJSONObject("status").getJSONArray("lines").put(JSONObject().put("code", code).put("params", params))
        return Dashboard.parse(json)
    }

    @Test fun aChargerThatIgnoresAPersonsStopIsToldOnceUnderPlanStopped() {
        val zone = ZoneId.of("UTC")
        val quiet = NotificationRules.snapshot(Dashboard.parse(startIdle()), Instant.parse("2026-09-22T06:00:00Z"), zone)
        // Even outside a window and inside the grace time: the Stop is the person's, the charging is the fault.
        val ignored = NotificationRules.snapshot(idleWith("charger_ignores_stop"), Instant.parse("2026-09-22T06:05:00Z"), zone)
        assertEquals("charger_ignores_stop", ignored.stopReason)
        assertEquals(
            listOf(LocalEvent(NotificationEvent.PLAN_STOPPED, reason = "charger_ignores_stop")),
            events(quiet, ignored)
        )
        // While it lasts nothing more is told, and a charge not started becomes this reason once.
        assertEquals(emptyList<LocalEvent>(), events(ignored, ignored.copy(at = later.plus(Duration.ofHours(1)))))
        val notStarted = ignored.copy(stopReason = "not_started")
        assertEquals(
            listOf(LocalEvent(NotificationEvent.PLAN_STOPPED, reason = "charger_ignores_stop")),
            events(notStarted, ignored)
        )
        assertEquals(emptyList<LocalEvent>(), events(quiet, ignored, chosen = setOf(NotificationEvent.CHARGE_STARTED)))
    }

    @Test fun aCarThatTakesNoCurrentIsToldOnceWithItsLevelAndTarget() {
        val zone = ZoneId.of("UTC")
        val quiet = NotificationRules.snapshot(Dashboard.parse(startIdle()), Instant.parse("2026-09-22T06:00:00Z"), zone)
        val refuses = NotificationRules.snapshot(
            idleWith("car_refuses", JSONObject().put("soc_percent", 65.0).put("target", 80.0)),
            Instant.parse("2026-09-22T06:05:00Z"),
            zone
        )
        assertEquals(NotificationRules.CAR_REFUSES, refuses.stopReason)
        val told = listOf(LocalEvent(NotificationEvent.PLAN_STOPPED, reason = "car_refuses", level = 65.0, percent = 80.0))
        assertEquals(told, events(quiet, refuses))
        // While it lasts nothing more is told; a plain stop reason before it does not hide it.
        assertEquals(emptyList<LocalEvent>(), events(refuses, refuses.copy(at = later.plus(Duration.ofHours(1)))))
        assertEquals(told, events(refuses.copy(stopReason = "vehicle_not_requesting"), refuses))
        // Kept across checks with its facts.
        val kept = NotificationSnapshot.fromJson(refuses.toJson())
        assertEquals(65.0, kept?.carRefusesLevel)
        assertEquals(80.0, kept?.carRefusesTarget)
        // Told once per `since`: after a Home Assistant restart the line may leave and come back, never told again.
        val first = NotificationRules.snapshot(
            idleWith("car_refuses", JSONObject().put("soc_percent", 65.0).put("target", 80.0).put("since", "2026-09-22T06:04:00+00:00")),
            Instant.parse("2026-09-22T06:05:00Z"),
            zone
        )
        val told1 = NotificationRules.derive(quiet, first, all, emptyMap())
        assertEquals(1, told1.events.size)
        val gone = NotificationRules.derive(told1.snapshot, quiet.copy(at = Instant.parse("2026-09-22T06:20:00Z")), all, emptyMap())
        assertEquals("2026-09-22T06:04:00+00:00", gone.snapshot?.carRefusesTold)
        val back = NotificationRules.derive(gone.snapshot, first.copy(at = Instant.parse("2026-09-22T06:40:00Z")), all, emptyMap())
        assertEquals(emptyList<LocalEvent>(), back.events)
        // Held back (the event not chosen): not marked told, so it is told when it comes back and is chosen.
        val unchosen = NotificationRules.derive(quiet, first, setOf(NotificationEvent.CHARGE_STARTED), emptyMap())
        assertNull(unchosen.snapshot?.carRefusesTold)
        // A new plug-in's notice has a new `since`.
        val next = first.copy(at = Instant.parse("2026-09-22T07:40:00Z"), carRefusesSince = "2026-09-22T07:39:00+00:00")
        assertEquals(1, NotificationRules.derive(back.snapshot, next, all, emptyMap()).events.size)
        // SpotNav starting the charge in the car is no notice.
        val started = NotificationRules.snapshot(idleWith("car_start_made"), Instant.parse("2026-09-22T06:05:00Z"), zone)
        assertTrue(started.stopReason != NotificationRules.CAR_REFUSES)
    }

    @Test fun aPersonsManualStopPauseIsNeverAStoppedUnexpectedly() {
        val json = startIdle()
        val manual = HaFixtures.json("dashboard/manual_stop.json")
        json.put("status", manual.getJSONObject("status"))
        json.put("control", manual.getJSONObject("control"))
        val snapshot = NotificationRules.snapshot(Dashboard.parse(json), Instant.parse("2026-09-22T07:00:00Z"), ZoneId.of("UTC"))
        assertTrue(snapshot.windowOpen)
        assertNull(snapshot.stopReason)
    }

    @Test fun aChargeTheCarEndsAtItsOwnLimitIsNoFaultWhenItStops() {
        val full = startIdle()
        full.getJSONObject("status").getJSONArray("lines")
            .put(JSONObject().put("code", "charging_to_vehicle_limit").put("params", JSONObject().put("percent", 100)))
        val snapshot = NotificationRules.snapshot(Dashboard.parse(full), Instant.parse("2026-09-22T07:00:00Z"), ZoneId.of("UTC"))
        assertNull(snapshot.stopReason)
    }

    @Test fun aChargeLoadBalancingPausedIsNoFault() {
        val paused = idleWith(
            "balancing_paused",
            JSONObject().put("retry_at", "2026-09-22T07:15:00+00:00").put("cause", "battery_shares_fuse")
        )
        val snapshot = NotificationRules.snapshot(paused, Instant.parse("2026-09-22T07:00:00Z"), ZoneId.of("UTC"))
        assertNull(snapshot.stopReason)
    }

    private fun complete(d: Derivation) = d.events.filter { it.event == CHARGE_COMPLETE }

    @Test fun aRestartFlickerOfTheTargetLineTellsTheCompletionOnce() {
        val m = Duration.ofMinutes(20)
        val done = snap(charging = true).copy(targetPercent = 80.0)
        val reached = snap(at = t0, targetReached = true, targetPercent = 80.0)
        val first = NotificationRules.derive(done, reached, all, emptyMap())
        assertEquals(1, complete(first).size)
        val gone = snap(at = t0.plus(m), targetPercent = 80.0)
        val second = NotificationRules.derive(first.snapshot, gone, all, first.lastSent)
        val back = reached.copy(at = t0.plus(m).plus(m))
        // Through the store, as a killed process would.
        val store = LocalNotificationStore(FakeKeyValueStore())
        store.remember("p", second.snapshot!!, second.lastSent)
        val third = NotificationRules.derive(store.snapshot("p"), back, all, store.lastSent("p"))
        assertEquals(emptyList<LocalEvent>(), complete(third))
    }

    @Test fun aCompletionIsToldAgainAfterAnUnplugOrANewCharge() {
        val m = Duration.ofMinutes(20)
        fun told(at: Instant) = snap(at = at, targetReached = true).copy(completeTold = true)
        val unplugged = NotificationRules.derive(told(t0), snap(at = t0.plus(m), connected = false), all, emptyMap())
        assertFalse(unplugged.snapshot!!.completeTold)
        val again = NotificationRules.derive(unplugged.snapshot, snap(at = t0.plus(m).plus(m), targetReached = true), all, emptyMap())
        assertEquals(1, complete(again).size)
        val started = NotificationRules.derive(told(t0), snap(at = t0.plus(m), charging = true), all, emptyMap())
        assertFalse(started.snapshot!!.completeTold)
    }

    @Test fun aReadWhileTheChargerWasNotReadyIsNoBaselineForTheTarget() {
        val m = Duration.ofMinutes(20)
        val unready = snap(at = t0).copy(notReady = true)
        assertEquals(emptyList<LocalEvent>(), complete(NotificationRules.derive(unready, snap(at = t0.plus(m), targetReached = true), all, emptyMap())))
        val estimate = snap(at = t0.plus(m)).copy(carEndedEstimate = 80.0)
        assertEquals(emptyList<LocalEvent>(), complete(NotificationRules.derive(unready, estimate, all, emptyMap())))
        val dashboard = idleWith("charger_unavailable")
        assertTrue(NotificationRules.snapshot(dashboard, t0, ZoneId.of("UTC")).notReady)
    }

    @Test fun aTargetStopIsToldWithTheLevelAndHowItIsKnown() {
        val stopped = Dashboard.parse(HaFixtures.json("dashboard/target_soc_stopped_on_estimate.json"))
        val snapshot = NotificationRules.snapshot(stopped, Instant.parse("2026-09-22T06:45:00Z"), ZoneId.of("UTC"))
        assertEquals(83.1, snapshot.targetLevel!!, 0.0)
        assertEquals("estimate", snapshot.targetBasis)
        assertEquals(
            listOf(LocalEvent(CHARGE_COMPLETE, reason = "target", percent = 80.0, level = 83.1, basis = "estimate")),
            events(snap(charging = true), snapshot.copy(at = later, charging = false))
                .filter { it.event == CHARGE_COMPLETE }
        )
        // The level and its basis survive the store.
        val back = NotificationSnapshot.fromJson(snapshot.toJson())!!
        assertEquals(snapshot, back)
    }

    @Test fun theCarEndingThePlansChargeOnAnEstimateIsToldOnceAndIsNoFault() {
        val waiting = idleWith("car_ended_waiting", JSONObject().put("soc_percent", 86.4).put("estimated", true))
        val snapshot = NotificationRules.snapshot(waiting, Instant.parse("2026-09-22T07:00:00Z"), ZoneId.of("UTC"))
        assertNull(snapshot.stopReason)
        assertEquals(86.4, snapshot.carEndedEstimate!!, 0.0)
        val before = snap(charging = true, targetPercent = 91.0)
        val now = snap(at = later, targetPercent = 91.0).copy(carEndedEstimate = 86.4)
        assertEquals(
            listOf(LocalEvent(CHARGE_COMPLETE, reason = "target", percent = 91.0, level = 86.4, basis = "estimate")),
            events(before, now).filter { it.event == CHARGE_COMPLETE }
        )
        assertEquals(emptyList<LocalEvent>(), events(now, now.copy(at = later.plus(Duration.ofMinutes(30)))))
        // On an older reading Home Assistant tells no completion: the reading after the end does.
        val read = idleWith("car_ended_waiting", JSONObject().put("soc_percent", 86.0).put("estimated", false))
        assertNull(NotificationRules.snapshot(read, Instant.parse("2026-09-22T07:00:00Z"), ZoneId.of("UTC")).carEndedEstimate)
    }

    @Test fun aCarThatStoppedThePlansChargeByItselfIsNoFaultInAnOpenWindow() {
        val at = Instant.parse("2026-09-22T07:00:00Z")
        val zone = ZoneId.of("UTC")
        assertEquals("not_started", NotificationRules.snapshot(Dashboard.parse(startIdle()), at, zone).stopReason)
        val done = idleWith("car_ended_done", JSONObject().put("until", "2026-09-22T22:00:00+00:00"))
        assertNull(NotificationRules.snapshot(done, at, zone).stopReason)
    }

    @Test fun aCarFinishingPastTheLastWindowIsNoFaultWhenItStops() {
        val finishing = startIdle()
        finishing.getJSONObject("status").getJSONArray("lines")
            .put(JSONObject().put("code", "topping_off").put("params", JSONObject().put("until", "2026-09-22T07:40:00+00:00")))
        val snapshot = NotificationRules.snapshot(Dashboard.parse(finishing), Instant.parse("2026-09-22T07:00:00Z"), ZoneId.of("UTC"))
        assertNull(snapshot.stopReason)
    }

    @Test fun aFullCarWhoseChargerIsLeftOnIsNoFaultAsATopOff() {
        val left = startIdle()
        left.getJSONObject("status").getJSONArray("lines").put(JSONObject().put("code", "left_on_full").put("params", JSONObject()))
        val snapshot = NotificationRules.snapshot(Dashboard.parse(left), Instant.parse("2026-09-22T07:00:00Z"), ZoneId.of("UTC"))
        assertNull(snapshot.stopReason)
    }

    @Test fun aDeadlineTooShortIsAtRiskAndAMetNeedIsNoFault() {
        val json = startIdle()
        json.getJSONObject("planning").put("reason", "deadline_too_short")
        json.getJSONObject("plan").put("remaining_kwh", 0.0).put("delivered_kwh", 20.0)
        val snapshot = NotificationRules.snapshot(Dashboard.parse(json), Instant.parse("2026-09-22T07:00:00Z"), ZoneId.of("UTC"))
        assertTrue(snapshot.atRisk)
        assertEquals(0.0, snapshot.remainingKwh!!, 0.0)
        assertNull(snapshot.stopReason)
    }

    @Test fun aSnapshotAndTheLastSentTimesSurviveTheStore() {
        val store = LocalNotificationStore(FakeKeyValueStore())
        assertFalse(store.enabled)
        assertEquals(NotificationEvent.LOCAL_DEFAULTS.toSet(), store.events)
        val snapshot = snap(
            planKey = "k", planStart = "02:00", windowsLeft = true, remainingKwh = 4.5, departure = "07:30", planNotice = 7
        )
        store.remember("p", snapshot, mapOf(PLUGGED_IN to later))
        assertEquals(snapshot, store.snapshot("p"))
        assertEquals(mapOf(PLUGGED_IN to later), store.lastSent("p"))
        store.events = setOf(PLUGGED_IN, PLAN_STOPPED)
        assertEquals(setOf(PLUGGED_IN, PLAN_STOPPED), store.events)
        store.forget("p")
        assertNull(store.snapshot("p"))
        assertEquals(emptyMap<NotificationEvent, Instant>(), store.lastSent("p"))
    }

    // ------------------------------------------------------------------ Home Assistant decides what a new plan is

    @Test fun aNewPlanIsToldWhenHomeAssistantsCountRisesAndOnlyThen() {
        val told = snap(planKey = "a", planNotice = 4)
        // Home Assistant told a new plan: so does the app, worded from the plan that stands.
        assertEquals(
            listOf(LocalEvent(PLAN_INSTALLED, time = "02:00", kwh = 12.5)),
            events(told, snap(at = later, planKey = "b", planStart = "02:00", windowsLeft = true, plannedKwh = 12.5, planNotice = 5))
        )
        // Other windows Home Assistant did not count (the car away, a burst, the rest of a told plan): nothing.
        assertEquals(
            emptyList<LocalEvent>(),
            events(told, snap(at = later, planKey = "c", planStart = "02:00", windowsLeft = true, planNotice = 4))
        )
        // The count rose with the same windows (the energy changed, or a plan told again after the car was back).
        assertEquals(
            listOf(LocalEvent(PLAN_INSTALLED, time = "02:00")),
            events(told, snap(at = later, planKey = "a", planStart = "02:00", windowsLeft = true, planNotice = 5))
        )
    }

    @Test fun theFirstCountAfterAnUpdateIsABaselineForNewPlans() {
        // A snapshot from an older Home Assistant (or this app before it read the count): no count to compare.
        assertEquals(
            emptyList<LocalEvent>(),
            events(snap(planKey = "a"), snap(at = later, planKey = "b", planStart = "02:00", windowsLeft = true, planNotice = 3))
        )
    }

    @Test fun anOlderHomeAssistantKeepsTheAppsOwnComparison() {
        assertEquals(
            listOf(LocalEvent(PLAN_INSTALLED, time = "02:00")),
            events(snap(planKey = "a", planNotice = 3), snap(at = later, planKey = "b", planStart = "02:00", windowsLeft = true))
        )
    }

    @Test fun theDashboardsCountBecomesTheSnapshots() {
        val zone = ZoneId.of("Europe/Stockholm")
        val json = startIdle()
        assertEquals(0L, NotificationRules.snapshot(Dashboard.parse(json), t0, zone).planNotice)
        json.put("plan_notice", JSONObject().put("seq", 12).put("at", "2026-09-22T05:00:00+00:00"))
        assertEquals(12L, Dashboard.parse(json).planNotice)
        assertEquals(12L, NotificationRules.snapshot(Dashboard.parse(json), t0, zone).planNotice)
        for (odd in listOf(JSONObject.NULL, "12", JSONObject().put("seq", -1), JSONObject().put("seq", 1.5), JSONObject())) {
            json.put("plan_notice", odd)
            assertNull(Dashboard.parse(json).planNotice)
        }
        json.remove("plan_notice")
        assertNull(NotificationRules.snapshot(Dashboard.parse(json), t0, zone).planNotice)
    }
}
