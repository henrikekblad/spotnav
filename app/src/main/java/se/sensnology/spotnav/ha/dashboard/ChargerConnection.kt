package se.sensnology.spotnav.ha.dashboard

import org.json.JSONObject
import se.sensnology.spotnav.app.strictText
import kotlin.math.floor
import kotlin.math.min

/** The charger's connection state as Home Assistant 1.6 publishes it. */
internal enum class ConnectionState(val wire: String) {
    DISCONNECTED("disconnected"),
    CONNECTED("connected"),
    CHARGING("charging"),
    PAUSED("paused"),
    FINISHED("finished"),
    ERROR("error"),

    /** Only ever the shown state: a finished session SpotNav holds for the plan while the car is not done. */
    WAITING("waiting")
}

/** The dashboard's optional `connection: {state, source, shown}` block. */
internal object ChargerConnectionContract {
    /** The charger's own state: what every rule besides the displayed word reads, as the card does. */
    fun of(json: JSONObject?): ConnectionState? {
        val state = json?.strictText("state") ?: return null
        return ConnectionState.entries.firstOrNull { it.wire == state && it != ConnectionState.WAITING }
    }

    /**
     * The word to show: `shown` (waiting, or connected for a finished that is not the car's), else the charger's
     * own state -- for an older Home Assistant or a `shown` this app does not know.
     */
    fun shown(json: JSONObject?): ConnectionState? {
        val shown = json?.strictText("shown")?.let { wire -> ConnectionState.entries.firstOrNull { it.wire == wire } }
        return shown ?: of(json)
    }
}

/** When the `vehicle_not_requesting_current` advisory is not a fault, as the card judges it. */
internal object FullCarRule {
    private const val NEED_MET_LINE = "hybrid_satisfied"
    private const val SUN_PAST_LINE = "sun_past_target"

    /** A charge to the car's own limit (Home Assistant 1.9): a car that stops taking current there is full. */
    private const val CAR_ENDS_LINE = "charging_to_vehicle_limit"

    /** The car finishing that charge past the plan's last window (Home Assistant 1.9). */
    private const val TOP_OFF_LINE = "topping_off"

    /** The car ended that charge full by itself and the charger is left on for what it draws on its own (Home Assistant 3.1). */
    private const val LEFT_ON_LINE = "left_on_full"

    /** Whether the car needs no charge: its charge is at its target or maximum, or the need is 0 kWh. */
    fun carNeedsNoCharge(soc: DashboardSoc?): Boolean {
        val value = soc?.value ?: return false
        if (soc.needKwh != null && soc.needKwh <= 0.0) return true
        // The limit the target is planned to: the car's own, or the target SpotNav raises it to.
        val ceiling = soc.targetMaxPercent?.takeIf { it.isFinite() }
            ?.let { floor(it).toInt().coerceIn(0, 100) } ?: 100
        // Python's round (half to even), as the integration and the card read the target.
        val target = soc.targetPercent?.takeIf { it.isFinite() }?.let { min(Math.rint(it).toInt(), ceiling) }
        val stop = target ?: ceiling
        return value >= min(stop, ceiling)
    }

    fun needAlreadyMet(status: DashboardStatus): Boolean =
        status.lines.any { it.code == NEED_MET_LINE || it.code == SUN_PAST_LINE || it.code == CAR_ENDS_LINE || it.code == TOP_OFF_LINE || it.code == LEFT_ON_LINE }

    /** Whether this dashboard puts the advisory on screen. */
    fun advisory(dashboard: Dashboard?): Boolean =
        dashboard != null &&
            ChargeProgressContract.advisory(dashboard.chargeProgress) &&
            !carNeedsNoCharge(dashboard.soc) &&
            !needAlreadyMet(dashboard.status)
}
