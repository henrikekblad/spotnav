package se.sensnology.spotnav.vehicles

import se.sensnology.spotnav.ha.dashboard.Dashboard
import se.sensnology.spotnav.ha.dashboard.DashboardSoc
import se.sensnology.spotnav.ha.dashboard.DashboardVehicle
import se.sensnology.spotnav.ha.dashboard.DashboardVehicleRef
import se.sensnology.spotnav.planning.ChargeNeed
import kotlin.math.floor

/** The energy a target state of charge needs, computed with Home Assistant's own formula. */
internal object TargetNeed {
    /** Python's `round()` on a float: half goes to the even neighbour, so 80.5 is 80 and 81.5 is 82. */
    fun pythonRound(value: Double): Int {
        val down = floor(value)
        val diff = value - down
        val whole = down.toInt()
        return when {
            diff < 0.5 -> whole
            diff > 0.5 -> whole + 1
            whole % 2 == 0 -> whole
            else -> whole + 1
        }
    }

    /** The highest percentage a charge may aim for: the vehicle's own limit (whole percent) or 100. */
    fun chargeCeiling(maxPercent: Double?): Int =
        if (maxPercent == null || !maxPercent.isFinite()) 100 else floor(maxPercent).toInt().coerceIn(0, 100)

    /** The target the charger will really aim for: the one set, whole, and no higher than the limit. */
    fun effectiveTarget(targetPercent: Double, maxPercent: Double?): Int =
        minOf(pythonRound(targetPercent), chargeCeiling(maxPercent))

    /** Whether the target, as the charger will take it, lies above the vehicle's own limit. */
    fun roundedAbove(targetPercent: Double, maxPercent: Double?): Boolean =
        maxPercent != null && pythonRound(targetPercent) > chargeCeiling(maxPercent)

    /**
     * The limit [targetPercent] is planned to, as Home Assistant works it out (`vehicle_limit_raise.ceiling_for`):
     * the car's own, or, for a target above it SpotNav raises it to, the target up to [raiseMaxPercent].
     */
    fun targetCeiling(targetPercent: Double, maxPercent: Double?, raiseMaxPercent: Double?): Double? {
        if (raiseMaxPercent == null || maxPercent == null || !roundedAbove(targetPercent, maxPercent)) return maxPercent
        return maxOf(maxPercent, minOf(pythonRound(targetPercent).toDouble(), raiseMaxPercent))
    }

    /**
     * The wall energy the target needs, in kWh, or `null` when it cannot be said (no battery size,
     * no reading, no efficiency). Zero when the target is at or below the current level.
     */
    fun needKwh(
        soc: Double?,
        capacityKwh: Double?,
        targetPercent: Double,
        maxPercent: Double?,
        efficiency: Double?,
        raiseMaxPercent: Double? = null
    ): Double? {
        if (soc == null || capacityKwh == null || !(capacityKwh > 0.0) || !targetPercent.isFinite()) return null
        if (efficiency == null || !(efficiency > 0.0)) return null
        val ceiling = targetCeiling(targetPercent, maxPercent, raiseMaxPercent)
        val needed = maxOf(0.0, (effectiveTarget(targetPercent, ceiling) - soc) / 100.0 * capacityKwh)
        return if (needed == 0.0) 0.0 else needed / efficiency
    }
}

/** What the sentence under the target slider says, if anything. */
internal enum class TargetVerdict {
    NONE, NO_NEED, TO_LIMIT,
    /** Above the car's own limit, which SpotNav raises for this charge. */
    RAISE,
    /** Above the car's own limit, which SpotNav cannot write: the limit caps the target. */
    CAPPED
}

/**
 * The facts a paired target editor states for one vehicle: the charge now, the vehicle's own limit,
 * the battery size and Home Assistant's efficiency -- either the resolved vehicle's (from the `soc`
 * block) or, for a vehicle picked but not yet saved, only what `vehicles` states about it (its
 * charge is not read, so its need is unknown and never the other vehicle's number).
 */
internal data class PairedTargetFacts(
    val now: Double?,
    val limit: Double?,
    val capacityKwh: Double?,
    val efficiency: Double?,
    /** The percent and need Home Assistant itself stated for the saved target, for the exact case. */
    val statedTarget: Double?,
    val statedNeedKwh: Double?,
    /** True when the picked vehicle is not the one the `soc` block resolved. */
    val other: Boolean,
    /** Whether [now] is Home Assistant's estimate between readings ("≈"). */
    val estimated: Boolean = false,
    /** The picked car's own minimum charge level, `null` when it is off or not stated. */
    val minPercent: Int? = null,
    /** The highest SpotNav raises [limit] to for a target above it; `null` when it cannot write it. */
    val raiseMax: Double? = null
)

/** The paired plan editor's rules, from the dashboard, as the card's settings editor states them. */
internal object PairedTarget {
    /** The slider's whole scale: nothing is floored at the current charge (a target below it is "no need"). */
    val RANGE: ChargeNeed.TargetRange = ChargeNeed.pairedRange

    /**
     * Whether a target state of charge can be planned for this charger: a charge-level source
     * resolves (the `soc` block is present). The card's own switch rule.
     */
    fun available(dashboard: Dashboard): Boolean = dashboard.soc != null

    fun facts(soc: DashboardSoc, vehicles: List<DashboardVehicle>, pickedVehicleId: String?): PairedTargetFacts {
        val picked = pickedVehicleId?.takeIf { it.isNotEmpty() }
        val other = picked != null && picked != (soc.vehicleId ?: "")
        val own = if (other) vehicles.firstOrNull { it.id == picked } else null
        return PairedTargetFacts(
            now = if (other) null else soc.value,
            limit = if (other) own?.maxPercent else soc.vehicleMaxPercent,
            capacityKwh = if (other) own?.capacityKwh else soc.capacityKwh,
            efficiency = soc.efficiency,
            statedTarget = soc.targetPercent,
            statedNeedKwh = soc.needKwh,
            other = other,
            estimated = !other && soc.value != null && soc.estimated,
            minPercent = (own ?: vehicles.firstOrNull { it.id == soc.vehicleId })?.minPercent,
            raiseMax = if (other) own?.chargeLimitRange?.max else soc.raiseMaxPercent
        )
    }

    /** The level now as a mark on the 0..100 track, as a fraction of it; `null` when not known. */
    fun nowMark(facts: PairedTargetFacts): Float? =
        facts.now?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) }

    /**
     * The car's own limit as a mark on the 0..100 track, at the whole percent it stops at, and only below
     * 100 %: at 100 % the track's end says it, and no limit stated is no mark.
     */
    fun limitMark(facts: PairedTargetFacts): Float? {
        val limit = facts.limit ?: return null
        val ceiling = TargetNeed.chargeCeiling(limit)
        return if (ceiling < 100) (ceiling / 100.0).toFloat().coerceIn(0f, 1f) else null
    }

    /** Whether the energy the target needs is said under the verdict: not when no charging is needed. */
    fun showsNeed(verdict: TargetVerdict): Boolean = verdict != TargetVerdict.NO_NEED

    fun verdict(facts: PairedTargetFacts, target: Double): TargetVerdict {
        val now = facts.now
        val ceiling = TargetNeed.targetCeiling(target, facts.limit, facts.raiseMax)
        return when {
            now != null && TargetNeed.effectiveTarget(target, ceiling) <= now -> TargetVerdict.NO_NEED
            // Above the car's own limit: SpotNav raises it for this charge, or the limit caps the target.
            facts.limit != null && TargetNeed.roundedAbove(target, facts.limit) ->
                if (facts.raiseMax != null) TargetVerdict.RAISE else TargetVerdict.CAPPED
            // At or above the car's own limit the charge ends there: said once, as the limit line.
            facts.limit != null && TargetNeed.effectiveTarget(target, facts.limit) == TargetNeed.chargeCeiling(facts.limit) ->
                TargetVerdict.TO_LIMIT
            else -> TargetVerdict.NONE
        }
    }

    /**
     * The energy the slider's target needs, live. Home Assistant's own stated figure is used
     * exactly when the target is the saved one it was computed for; otherwise the formula. Unknown
     * for another vehicle.
     */
    fun needKwh(facts: PairedTargetFacts, target: Double): Double? {
        if (facts.other) return null
        val stated = facts.statedNeedKwh
        if (stated != null && facts.statedTarget != null && facts.statedTarget == target) return stated
        return TargetNeed.needKwh(facts.now, facts.capacityKwh, target, facts.limit, facts.efficiency, facts.raiseMax)
    }

    /** The vehicles the picker offers: only when there is a choice to make. */
    fun choices(soc: DashboardSoc?): List<DashboardVehicleRef> =
        soc?.vehicles?.takeIf { it.size > 1 }.orEmpty()

    /** The resolved vehicle's name, when there is one. */
    fun vehicleName(soc: DashboardSoc): String? =
        soc.vehicleName?.takeIf { it.isNotBlank() }
            ?: soc.vehicles.firstOrNull { it.id == soc.vehicleId }?.name

    /** The amperage range the charger's slider spans, from `current_range`. */
    fun ampsRange(dashboard: Dashboard): IntRange = dashboard.currentRange.minA..dashboard.currentRange.maxA
}
