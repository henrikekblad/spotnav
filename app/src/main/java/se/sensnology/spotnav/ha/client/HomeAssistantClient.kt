package se.sensnology.spotnav.ha.client

import org.json.JSONArray
import org.json.JSONObject
import se.sensnology.spotnav.ha.dashboard.Dashboard
import se.sensnology.spotnav.ha.heat.Heat
import se.sensnology.spotnav.ha.heat.HeatBoostWrite
import se.sensnology.spotnav.ha.heat.HeatLoadPress
import se.sensnology.spotnav.ha.heat.HeatHistory
import se.sensnology.spotnav.ha.heat.HeatHistoryRead
import se.sensnology.spotnav.ha.heat.HeatRead
import se.sensnology.spotnav.ha.heat.HeatWrite
import se.sensnology.spotnav.ha.house.House
import se.sensnology.spotnav.ha.house.HouseHistory
import se.sensnology.spotnav.ha.house.HouseHistoryRead
import se.sensnology.spotnav.ha.house.HouseLoads
import se.sensnology.spotnav.ha.house.HouseLoadsRead
import se.sensnology.spotnav.ha.house.HouseNow
import se.sensnology.spotnav.ha.house.HouseNowRead
import se.sensnology.spotnav.ha.house.HouseRead
import se.sensnology.spotnav.ha.house.SiteRead
import se.sensnology.spotnav.ha.site.BatteryControlRead
import se.sensnology.spotnav.ha.site.HeatSettings
import se.sensnology.spotnav.ha.site.SiteView
import se.sensnology.spotnav.ha.site.SiteViewRead
import se.sensnology.spotnav.ha.site.HeatSettingsRead
import se.sensnology.spotnav.ha.pairing.HomeAssistantPairingClient
import se.sensnology.spotnav.ha.settings.HaPlanningSettings
import se.sensnology.spotnav.ha.settings.HaSettingsCodec
import se.sensnology.spotnav.ha.settings.SettingsUpdate
import se.sensnology.spotnav.vehicles.ChargeLimit
import se.sensnology.spotnav.vehicles.VehicleRefresh
import se.sensnology.spotnav.vehicles.VehicleStatus
import se.sensnology.spotnav.ha.sessions.SessionsCsv
import se.sensnology.spotnav.ha.sessions.SessionsMonth
import se.sensnology.spotnav.ha.yearreview.YearReviewRead
import se.sensnology.spotnav.ha.yearreview.YearReviewSeen
import java.net.HttpURLConnection
import java.time.YearMonth
import java.net.URL

data class HomeAssistantCommand(
    val action: String,
    val amps: Int? = null,
    val phases: Int? = null,
    /** `refresh_vehicle`'s subject and `set_charge_limit`'s: a [VehicleStatus.id], the HA device id. */
    val vehicleId: String? = null,
    /**
     * `set_charge_limit`'s value: the charge limit to write to the car, in whole percent (see
     * [ChargeLimit]).
     */
    val percent: Double? = null,
    /**
     * `settings`'s revision: the one this edit was built on, which the server's compare-and-set
     * checks. Written only for that action.
     */
    val expectedRevision: Int? = null,
    /**
     * `settings`'s complete replacement body, written through the contract's own encoder, so
     * nothing here can spell a field differently from the reader.
     */
    val settingsReplacement: HaPlanningSettings? = null,
    /** The typed pause choice a `stop` means, or `null` for a plain immediate stop. */
    val choice: String? = null
)

/** A webhook answer that was not 2xx, carrying what the caller needs to read it. */
/**
 * One dashboard read: the decoded [dashboard], and the [body] it was decoded from (the answer's
 * JSON text, which decodes to an equal dashboard again -- the widget stores it, and draws from it
 * later).
 */
internal class FetchedDashboard(val dashboard: Dashboard, val body: String)

internal class WebhookHttpStatusException(
    val status: Int,
    val bodyText: String
) : IllegalStateException("HTTP $status")

/**
 * The settings fields this app reads that Home Assistant withholds from an app that does not ask
 * (`docs/api.md`, "Withheld settings field"), `identification_status`, the status lines said while a car is
 * identified, `solar_no_car_status`, the solar lines of an empty charger, `min_soc`, the car's minimum charge level (its
 * status line and the vehicle rows' `min_percent`), `auto_periods`, a `max_periods` of `null` (automatic), and
 * `balancing_paused`, the status line while load balancing holds the plan's charge back, and `car_ended_waiting`, the
 * status line while the plan waits for the car's level after the car ended its charge, and `wake_for_reading`, a
 * vehicle row's choice to wake the car for a reading, and `solar_one_phase`, the status line of a solar charge the sun
 * switched to one phase, `price_source`, the dashboard's block naming the electricity price the charger uses,
 * `phase_switching`, the dashboard's block for phase switching for solar, and `price_provider`, the prices block's
 * `provider` (where the area's prices come from, and Home Assistant's notice when it has no source of its own),
 * `plan_facts`, the status lines for what a plan saves and the sun a forecast promises (and the sun hybrid counts on), and
 * `own_mode_status`, the status line while the charger's own mode works against SpotNav, `sun_past_target`, the status line while the sun tops a car up past its target, `setup`, the dashboard's "Get started" rows, and
 * `import_target_status`, the import target's own status lines in place of the load-balancing ones an older app reads,
 * `grid_tariff`, the dashboard's block with the demand charge and the site's import target, and `if_not_ready`, the plan's
 * choice when the import target would make it miss its departure, and `effective_target`, the demand block's level the running hour
 * is held under, and `guest`, the guest car: the dashboard's `guest` block, its status lines, the question at a one-car
 * charger and `"guest"` as the car planned for, and `stop_unplug_unseen`, the status line under a person's Stop that only
 * Start or Resume ends (nothing can see the car unplugged). Four more are Home Assistant 3.0's, and a 2.x one ignores
 * a name it does not know: `sun`, the dashboard's block with the sun for the price chart, `power_charger`, the
 * `current_range.kw_per_a` of a charger given a power, `supplier_fees`, the grid tariff's supplier markup and what sold
 * power earns, and `departure_calendar`, the dashboard's block for the calendar whose events are departures (with the
 * settings field of the same name, which the app never sends back, so Home Assistant keeps it). The last is
 * `plug_in_saving`, the saving against charging at once on plug-in that the charge history's summaries and sessions
 * carry (read from the `sessions` answer only). `power_level`, the demand block's power level and its count of exceedances,
 * is next, and `does_not_fit` (3.0.0b3), the dashboard's block for a planned charge that does not fit under the ceiling
 * by its departure, and `car_start` (3.0), the status lines of a car that takes no current the charger offers (SpotNav
 * started the charge in the car, or the person is to start it in the car's app), and `car_ended_done` (3.0.0b9), the
 * status line of a car that stopped the plan's charge by itself with no level to show room (in place of
 * `waiting_for_vehicle_update`), and `fee_bands` (3.0.0b10), the grid tariff's fixed price for sold power and its grid
 * fee by time of day, and `car_planned` (3.0.0b10), the house's hours' `car_planned_kw`, the cars' planned charge, and
 * `demand_plans` (3.1), the demand block's `plans`, what the plans do with the demand charge, the last. Every request
 * the app sends names them.
 */
internal object WebhookReads {
    val FIELDS: List<String> = listOf(
        "departure_date", "departure_weekdays", "fiscal_included", "notifications", "fill_to_limit", "vehicle_ids", "identify_mode",
        "identify_camera", "identification_status", "solar_no_car_status", "min_soc", "auto_periods", "balancing_paused",
        "car_ended_waiting", "wake_for_reading", "solar_one_phase", "price_source",
        "phase_switching", "price_provider", "plan_facts", "own_mode_status", "sun_past_target", "setup",
        "import_target_status", "grid_tariff", "if_not_ready", "effective_target", "guest", "stop_unplug_unseen",
        "sun", "power_charger", "supplier_fees", "departure_calendar", "plug_in_saving", "power_level", "does_not_fit",
        "charging_after_departure", "car_start", "car_ended_done", "fee_bands", "car_planned",
        "demand_plans", "own_solar_regulation", "stop_rests"
    )

    fun put(body: JSONObject): JSONObject = body.put("reads", JSONArray(FIELDS))
}

object HomeAssistantClient {
    internal fun payload(command: HomeAssistantCommand): String = JSONObject().apply {
        put("version", 1)
        WebhookReads.put(this)
        put("action", command.action)
        command.amps?.let { put("amps", it) }
        command.phases?.let { put("phases", it) }
        // `percent` is `set_charge_limit`'s own value, and only that action's.
        command.percent
            ?.takeIf { command.action == "set_charge_limit" }
            ?.let { put("percent", it) }
        // `choice` is a *kind of stop* and nothing else.
        command.choice
            ?.takeIf { command.action == "stop" }
            ?.let { put("choice", it) }
        // `vehicle_id` is the whole subject of the two actions that name a vehicle.
        command.vehicleId
            ?.takeIf { command.action == "refresh_vehicle" || command.action == "set_charge_limit" }
            ?.let { put("vehicle_id", it) }
        // `settings` is the one action whose body carries a body: the complete replacement, written
        // by the contract's encoder, and the revision it was built on.
        if (command.action == "settings") {
            command.expectedRevision?.let { put("expected_revision", it) }
            command.settingsReplacement?.let { replacement ->
                put("settings", HaSettingsCodec.encodeBody(replacement))
            }
        }
        // The dashboard is asked for by its own version.
        if (command.action == "dashboard") put("api_version", Dashboard.API_VERSION)
    }.toString()

    fun send(settings: HomeAssistantSettings, command: HomeAssistantCommand) {
        request(settings, command)
    }

    /** The charger's dashboard (webhook `dashboard`, `api_version` 1): */
    internal fun dashboard(
        settings: HomeAssistantSettings,
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 15_000
    ): Dashboard = dashboardRead(settings, connectTimeoutMs, readTimeoutMs).dashboard

    /**
     * The same read, with the answer's own text kept beside what was decoded from it: a widget that
     * draws from the last dashboard has to store *that answer*, and decoding it again later is the
     * only way to hold it whole (see [FetchedDashboard]).
     */
    internal fun dashboardRead(
        settings: HomeAssistantSettings,
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 15_000
    ): FetchedDashboard {
        val body = request(settings, HomeAssistantCommand("dashboard"), connectTimeoutMs, readTimeoutMs)
        return FetchedDashboard(Dashboard.parse(body), body.toString())
    }

    /**
     * Replace the charger's canonical settings through its own scoped webhook, and say what came
     * back.
     */
    fun updateSettings(
        settings: HomeAssistantSettings,
        expectedRevision: Int,
        replacement: HaPlanningSettings
    ): SettingsUpdate.Outcome {
        require(expectedRevision >= 0) { "expected_revision must not be negative" }
        return try {
            val response = request(
                settings,
                HomeAssistantCommand(
                    action = "settings",
                    expectedRevision = expectedRevision,
                    settingsReplacement = replacement
                )
            )
            SettingsUpdate.answer(200, response.toString())
        } catch (refused: WebhookHttpStatusException) {
            SettingsUpdate.answer(refused.status, refused.bodyText)
        } catch (failure: Exception) {
            // No HTTP answer at all: unreachable, refused, timed out, malformed.
            SettingsUpdate.answer(null, null)
        }
    }

    /** Ask the integration to re-read one vehicle's own entities, and say what came back. */
    fun refreshVehicle(settings: HomeAssistantSettings, vehicleId: String): VehicleRefresh.Answer =
        try {
            val response = request(settings, HomeAssistantCommand("refresh_vehicle", vehicleId = vehicleId))
            VehicleRefresh.answer(200, response.toString())
        } catch (refused: WebhookHttpStatusException) {
            VehicleRefresh.answer(refused.status, refused.bodyText)
        } catch (failure: Exception) {
            // No HTTP answer at all: unreachable, refused, timed out, malformed.
            VehicleRefresh.answer(null, null)
        }

    /** Write one vehicle's charge limit through the integration, and say what came back. */
    fun setChargeLimit(
        settings: HomeAssistantSettings,
        vehicleId: String,
        percent: Int
    ): ChargeLimit.Answer =
        try {
            val response = request(
                settings,
                HomeAssistantCommand(
                    "set_charge_limit",
                    vehicleId = vehicleId,
                    percent = percent.toDouble()
                )
            )
            ChargeLimit.answer(200, response.toString())
        } catch (refused: WebhookHttpStatusException) {
            ChargeLimit.answer(refused.status, refused.bodyText)
        } catch (failure: Exception) {
            // No HTTP answer at all: unreachable, refused, timed out, malformed.
            ChargeLimit.answer(null, null)
        }

    private fun request(
        settings: HomeAssistantSettings,
        command: HomeAssistantCommand,
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 15_000
    ): JSONObject {
        require(
            command.action in setOf(
                "dashboard", "start", "stop", "resume", "refresh_vehicle", "settings", "set_charge_limit"
            )
        ) { "Unsupported action" }
        return post(settings, payload(command), connectTimeoutMs, readTimeoutMs)
    }

    /**
     * One bounded write (`update_vehicle`, `choose_vehicle_soc`, `update_site_settings`): the pure
     * [body] posted to the charger's own webhook, and the (status, body) of whatever answered.
     */
    private fun write(settings: HomeAssistantSettings, body: JSONObject): Pair<Int?, String?> = try {
        Pair(200, post(settings, body.toString()).toString())
    } catch (refused: WebhookHttpStatusException) {
        Pair(refused.status, refused.bodyText)
    } catch (failure: Exception) {
        Pair(null, null)
    }

    /** Change one vehicle's capacity and/or consumption in one request (webhook `update_vehicle`). */
    internal fun updateVehicle(
        settings: HomeAssistantSettings,
        vehicleId: String,
        changes: List<VehicleUpdate.FieldChange>
    ): VehicleUpdate.Outcome {
        val (status, body) = write(settings, VehicleUpdate.payload(vehicleId, changes))
        return VehicleUpdate.answer(status, body)
    }

    /**
     * Change the charger's site: solar priority or the forecast sources (webhook
     * `update_site_settings`).
     */
    internal fun updateSiteSettings(settings: HomeAssistantSettings, request: SiteUpdate.Request): SiteUpdate.Outcome {
        val (status, body) = write(settings, request.payload())
        return SiteUpdate.answer(status, body)
    }

    /** Answer which car is plugged in, or correct it (webhook `identify_vehicle`). Never throws. */
    internal fun identifyVehicle(settings: HomeAssistantSettings, vehicleId: String): IdentifyVehicle.Outcome {
        val (status, body) = write(settings, IdentifyVehicle.payload(vehicleId))
        return IdentifyVehicle.answer(status, body)
    }

    /** One of the camera's actions (snapshot, frame, reference pictures). Never throws. */
    internal fun camera(settings: HomeAssistantSettings, request: CameraCommands.Request): CameraCommands.Outcome {
        val (status, body) = write(settings, request.payload())
        return CameraCommands.answer(request, status, body)
    }

    /** Change this charger's priority on its site (webhook `update_charger_priority`). */
    internal fun updateChargerPriority(settings: HomeAssistantSettings, expected: String, priority: String): ChargerPriorityUpdate.Outcome {
        val (status, body) = write(settings, ChargerPriorityUpdate.payload(expected, priority))
        return ChargerPriorityUpdate.answer(status, body)
    }

    /** Point this charger (or its site) at another electricity price entry (webhook `choose_price_source`). */
    internal fun choosePriceSource(settings: HomeAssistantSettings, priceEntryId: String): PriceSourceUpdate.Outcome {
        val (status, body) = write(settings, PriceSourceUpdate.choosePayload(priceEntryId))
        return PriceSourceUpdate.answer(status, body)
    }

    /** Answer the same-area question: keep [keepEntryId], or all of them (webhook `answer_price_duplicate`). */
    internal fun answerPriceDuplicate(settings: HomeAssistantSettings, areaId: String, keepEntryId: String?): PriceSourceUpdate.Outcome {
        val (status, body) = write(settings, PriceSourceUpdate.duplicatePayload(areaId, keepEntryId))
        return PriceSourceUpdate.answer(status, body)
    }

    /** Turn phase switching for solar on or off for this charger (webhook `update_phase_switching`). */
    internal fun updatePhaseSwitching(settings: HomeAssistantSettings, expected: Boolean, enabled: Boolean): PhaseSwitchingUpdate.Outcome {
        val (status, body) = write(settings, PhaseSwitchingUpdate.payload(expected, enabled))
        return PhaseSwitchingUpdate.answer(status, body)
    }

    /** What a Save of [replacement] would plan, with nothing saved (webhook `plan_preview`). Never throws. */
    internal fun planPreview(settings: HomeAssistantSettings, replacement: HaPlanningSettings): PlanPreview.Outcome {
        val (status, body) = write(settings, PlanPreview.payload(replacement))
        return PlanPreview.answer(status, body)
    }

    /** A "Get started" row answered "Not needed" (webhook `dismiss_setup_item`). Never throws. */
    internal fun dismissSetupItem(settings: HomeAssistantSettings, item: String): SetupDismiss.Outcome {
        val (status, body) = write(settings, SetupDismiss.payload(item))
        return SetupDismiss.answer(status, body)
    }

    /** The charger's own setting set back (webhook `fix_own_mode`). Never throws. */
    internal fun fixOwnMode(settings: HomeAssistantSettings, entityId: String, value: String): OwnModeFix.Outcome {
        val (status, body) = write(settings, OwnModeFix.payload(entityId, value))
        return OwnModeFix.answer(status, body)
    }

    /** The guest amount a guest car's plan starts from (webhook `update_guest`). Never throws. */
    internal fun updateGuest(settings: HomeAssistantSettings, amountKwh: Double): GuestUpdate.Outcome {
        val (status, body) = write(settings, GuestUpdate.payload(amountKwh))
        return GuestUpdate.answer(status, body)
    }

    /** The site's import target set aside for this charge until its departure (webhook `release_import_target`). Never throws. */
    internal fun releaseImportTarget(settings: HomeAssistantSettings): ReleaseImportTarget.Outcome {
        val (status, body) = write(settings, ReleaseImportTarget.payload())
        return ReleaseImportTarget.answer(status, body)
    }

    /** A "does not fit" choice for this departure ([action] `take_what_fits` or `later_departure`). Never throws. */
    internal fun doesNotFitChoice(settings: HomeAssistantSettings, action: String): DoesNotFitChoice.Outcome {
        val (status, body) = write(settings, DoesNotFitChoice.payload(action))
        return DoesNotFitChoice.answer(status, body)
    }

    /** The site's plan for every load on one time axis (webhook `get_plan`, Home Assistant 3.0.0b3). Never throws. */
    internal fun plan(settings: HomeAssistantSettings): SiteRead<se.sensnology.spotnav.ha.house.Plan> {
        val (status, body) = write(settings, se.sensnology.spotnav.ha.house.PlanRead.payload())
        return se.sensnology.spotnav.ha.house.PlanRead.answer(status, body)
    }

    /** The grid tariff written with [body] on [expectedRevision] (webhook `update_grid_tariff`). Never throws. */
    internal fun updateGridTariff(settings: HomeAssistantSettings, expectedRevision: Int, body: JSONObject): GridTariffUpdate.Outcome {
        val (status, body2) = write(settings, GridTariffUpdate.payload(expectedRevision, body))
        return GridTariffUpdate.answer(status, body2)
    }

    /** One month of the site's measured import (webhook `get_power_month`); `null` asks for the running month. Never throws. */
    internal fun powerMonth(settings: HomeAssistantSettings, month: YearMonth?): PowerMonthRead.Outcome {
        val (status, body) = write(settings, PowerMonthRead.payload(month))
        return PowerMonthRead.answer(status, body)
    }

    /**
     * The site's live flows (webhook `get_house_now`), small and made to be polled. Asked only where the dashboard
     * states `capabilities.get_house`. Never throws.
     */
    internal fun houseNow(settings: HomeAssistantSettings): SiteRead<HouseNow> {
        val (status, body) = write(settings, HouseNowRead.payload())
        return HouseNowRead.answer(status, body)
    }

    /** The site's house for today or [date] (webhook `get_house`), under the same capability. Never throws. */
    internal fun house(settings: HomeAssistantSettings, date: java.time.LocalDate? = null): SiteRead<House> {
        val (status, body) = write(settings, HouseRead.payload(date))
        return HouseRead.answer(status, body)
    }

    /** One day, month or year of the house (webhook `get_house_history`), under the same capability. Never throws. */
    internal fun houseHistory(settings: HomeAssistantSettings, period: HouseHistory.HistoryKind, date: java.time.LocalDate? = null): SiteRead<HouseHistory> {
        val (status, body) = write(settings, HouseHistoryRead.payload(period, date))
        return HouseHistoryRead.answer(status, body)
    }

    /** What the house or the heat ([kind]) used over a period, by device (webhook `get_house_loads`). Never throws. */
    internal fun houseLoads(settings: HomeAssistantSettings, kind: String, period: String, date: java.time.LocalDate?): SiteRead<HouseLoads> {
        val (status, body) = write(settings, HouseLoadsRead.payload(kind, period, date))
        return HouseLoadsRead.answer(status, body)
    }

    /** The site's heating (webhook `get_heat`), asked only where the dashboard states `capabilities.get_heat`. Never throws. */
    internal fun heat(settings: HomeAssistantSettings): SiteRead<Heat> {
        val (status, body) = write(settings, HeatRead.payload())
        return HeatRead.answer(status, body)
    }

    /** One day, month or year of the heating (webhook `get_heat_history`), under the same capability. Never throws. */
    internal fun heatHistory(settings: HomeAssistantSettings, period: HouseHistory.HistoryKind, date: java.time.LocalDate? = null): SiteRead<HeatHistory> {
        val (status, body) = write(settings, HeatHistoryRead.payload(period, date))
        return HeatHistoryRead.answer(status, body)
    }

    /** The dial, Home/Away, the night or an offset written (webhook `update_heat`). Never throws. */
    internal fun updateHeat(settings: HomeAssistantSettings, request: HeatWrite.Request): HeatWrite.Outcome {
        val (status, body) = write(settings, request.payload())
        return HeatWrite.answer(status, body)
    }

    /** The Boost button's "start" or "stop" (webhook `heat_boost`); 429 and 409 carry the refusal's envelope. Never throws. */
    internal fun heatBoost(settings: HomeAssistantSettings, action: String): HeatBoostWrite.Outcome {
        val (status, body) = write(settings, HeatBoostWrite.payload(action))
        return HeatBoostWrite.answer(status, body)
    }

    /** A press on the pool, the spa or the sauna (webhook `pool`, `spa`, `sauna`; [body] from [HeatLoadPress]). Never throws. */
    internal fun heatLoadPress(settings: HomeAssistantSettings, body: JSONObject): HeatLoadPress.Outcome {
        val (status, answer) = write(settings, body)
        return HeatLoadPress.answer(status, answer)
    }

    /** The site's battery control status (webhook `battery_control`); with [mode] it writes the battery mode first. Never throws. */
    internal fun batteryControl(settings: HomeAssistantSettings, mode: String?): BatteryControlRead.Outcome {
        val (status, body) = write(settings, BatteryControlRead.payload(mode))
        return BatteryControlRead.answer(status, body)
    }

    /** The site's priority list and export switch (webhook `get_site_settings_view`), shown read-only. Never throws. */
    internal fun siteView(settings: HomeAssistantSettings): SiteRead<SiteView> {
        val (status, body) = write(settings, SiteViewRead.payload())
        return SiteViewRead.answer(status, body)
    }

    /** The site's heat settings (webhook `get_heat`), as the Settings screen reads them. Never throws. */
    internal fun heatSettings(settings: HomeAssistantSettings): SiteRead<HeatSettings> {
        val (status, body) = write(settings, HeatSettingsRead.payload())
        return HeatSettingsRead.answer(status, body)
    }

    /** A suggested import target from Home Assistant's statistics (webhook `suggest_import_target`); `null` for none. Never throws. */
    internal fun suggestImportTarget(settings: HomeAssistantSettings): SuggestImportTarget.Suggestion? {
        val (status, body) = write(settings, SuggestImportTarget.payload())
        return SuggestImportTarget.answer(status, body)
    }

    /** One request whose answer is read whole: the status and body, or the failure (a gone webhook among them). */
    private fun ask(settings: HomeAssistantSettings, body: JSONObject): Triple<Int?, String?, Throwable?> = try {
        Triple(200, post(settings, body.toString()).toString(), null)
    } catch (refused: WebhookHttpStatusException) {
        Triple(refused.status, refused.bodyText, null)
    } catch (failure: Exception) {
        Triple(null, null, failure)
    }

    /** The home as its own webhook states it (`get_site`). Never throws. */
    internal fun getSite(settings: HomeAssistantSettings): SiteDoor.GetSite {
        val (status, body, failure) = ask(settings, SiteDoor.getSitePayload())
        return SiteDoor.getSite(status, body, failure)
    }

    /** The home's electricity price from its settings view (`get_site_settings_view`); `null` for none. Never throws. */
    internal fun homePrice(settings: HomeAssistantSettings): HomePrice? {
        val (status, body, _) = ask(settings, SiteDoor.settingsViewPayload())
        return SiteDoor.homePrice(status, body)
    }

    /** The charger's home and its webhook (`get_site_access`, asked on the charger's own webhook). Never throws. */
    internal fun getSiteAccess(settings: HomeAssistantSettings): SiteDoor.Access {
        val (status, body, failure) = ask(settings, SiteDoor.accessPayload())
        return SiteDoor.access(status, body, failure)
    }

    /** The card's words in [language] (webhook `get_strings`), unchanged when [knownHash] is still current. Never throws. */
    internal fun cardStrings(settings: HomeAssistantSettings, language: String, knownHash: String?): CardStringsRead.Outcome {
        val (status, body, failure) = ask(settings, CardStringsRead.payload(language, knownHash))
        return CardStringsRead.answer(status, body, failure)
    }

    /** The year's review for this phone (webhook `get_year_review`, SpotNav 3.0). Never throws. */
    internal fun yearReview(settings: HomeAssistantSettings, appId: String?): YearReviewRead.Outcome {
        val (status, body, failure) = ask(settings, YearReviewRead.payload(appId))
        return if (failure != null) YearReviewRead.Outcome.Later
        else YearReviewRead.answer(status, body)
    }

    /** This phone opened the year's review or closed its band (webhook `year_review_seen`). Never throws. */
    internal fun yearReviewSeen(
        settings: HomeAssistantSettings,
        appId: String,
        year: Int,
        seen: YearReviewSeen.Seen
    ): Boolean {
        val (status, body) = write(settings, YearReviewSeen.payload(appId, year, seen))
        return YearReviewSeen.accepted(status, body)
    }

    /**
     * This phone's own notification entry (webhook `phone_notifications`, SpotNav 3.0): read, or written by [body]'s
     * `set`. The body carries the app's secret id: never logged here or by the request. Never throws.
     */
    internal fun phoneNotifications(settings: HomeAssistantSettings, body: JSONObject): PhoneNotificationsCall.Outcome {
        val (status, answer) = write(settings, body)
        return PhoneNotificationsCall.answer(status, answer)
    }

    /** Hand Home Assistant this phone's push reference and chosen events (webhook `push_register`). */
    internal fun registerPush(settings: HomeAssistantSettings, pushRef: String?, events: List<String>): Boolean {
        val (status, body) = write(settings, PushRegister.payload(pushRef, events))
        return PushRegister.accepted(status, body)
    }

    /**
     * The charger's prices for today and tomorrow as Home Assistant holds them (webhook `price_days`),
     * timed as the dashboard is. Asked only where the last dashboard stated `capabilities.price_days`.
     * Never throws.
     */
    internal fun priceDays(settings: HomeAssistantSettings): PriceDaysAnswer {
        val (status, body) = write(settings, PriceDaysDecoder.payload())
        return PriceDaysDecoder.answer(status, body)
    }

    /** One month of charge history (webhook `sessions`); `null` asks for the current month. Never throws. */
    internal fun sessionsMonth(settings: HomeAssistantSettings, month: YearMonth?): SessionsOutcome<SessionsMonth> {
        val (status, body) = write(settings, SessionsRead.payload(month))
        return SessionsRead.month(status, body)
    }

    /** One month of charge history as a CSV text and the name to save it under. Never throws. */
    internal fun sessionsCsv(settings: HomeAssistantSettings, month: YearMonth): SessionsOutcome<SessionsCsv> {
        val (status, body) = write(settings, SessionsRead.payload(month, csv = true))
        return SessionsRead.csv(status, body)
    }

    /**
     * How long an empty answer waits before the webhook is asked again (see [WebhookGone]); the
     * tests shorten it.
     */
    internal var retryWaitMs: Long = WebhookGone.RETRY_WAIT_MS

    /**
     * Where the instance's pairing webhook is asked whether SpotNav runs there at all (see
     * [WebhookGone.confirm]); the tests answer it themselves.
     */
    internal var instanceAnswers: (baseUrl: String) -> Boolean = { HomeAssistantPairingClient.reachable(it) }

    private fun post(
        settings: HomeAssistantSettings,
        body: String,
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 15_000
    ): JSONObject {
        require(settings.configured) { "Home Assistant is not configured" }
        require(HomeAssistantSettings.isAllowedBaseUrl(settings.baseUrl)) { "HTTPS or a local HTTP address is required" }

        val (status, responseBody) = exchange(settings, body, connectTimeoutMs, readTimeoutMs)
        if (status !in 200..299) throw WebhookHttpStatusException(status, responseBody)
        if (responseBody.isBlank()) {
            // What Home Assistant answers for a webhook id it does not have: asked again with a read
            // that changes nothing, whatever the first request was, and checked against the instance.
            val gone = WebhookGone.confirm(
                retry = {
                    try {
                        val (again, againBody) = exchange(
                            settings, payload(HomeAssistantCommand("dashboard")), connectTimeoutMs, readTimeoutMs
                        )
                        if (again in 200..299 && againBody.isBlank()) WebhookGone.Answer.EMPTY else WebhookGone.Answer.ANSWERED
                    } catch (failure: java.io.IOException) {
                        WebhookGone.Answer.NO_ANSWER
                    }
                },
                probe = { runCatching { instanceAnswers(settings.baseUrl) }.getOrDefault(false) },
                wait = { Thread.sleep(retryWaitMs) }
            )
            throw if (gone) WebhookGoneException() else EmptyWebhookAnswerException()
        }
        return JSONObject(responseBody)
    }

    /** One POST to the charger's webhook: the status and the body, whatever they were. */
    private fun exchange(
        settings: HomeAssistantSettings,
        body: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): Pair<Int, String> {
        val sent = settings.addressed(body)
        val connection = URL(settings.webhookUrl()).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(sent.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            return status to responseBody
        } finally {
            connection.disconnect()
        }
    }
}
