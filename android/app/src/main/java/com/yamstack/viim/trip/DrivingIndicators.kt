package com.yamstack.viim.trip

import com.yamstack.viim.core.TripRole
import com.yamstack.viim.core.VehicleType
import kotlin.math.abs

/** Miroir de `DrivingIndicators.swift` : contrat des données de « Votre conduite ». */
enum class DrivingIndicator {
    /** Score vitesse estimé /100 : durée et ampleur au-dessus du seuil Viim (jamais une limite légale). */
    SPEED,
    /** Score estimé des variations de vitesse. */
    SMOOTHNESS,
    /** Consommation estimée L/100 km (modèle, pas une mesure à la pompe). */
    CONSUMPTION;

    val higherIsBetter get() = this != CONSUMPTION
}

enum class TripMarkerState { REACHED, NOT_REACHED, UNAVAILABLE }

data class IndicatorComparison(
    val current: Double?,
    val previous: Double?,
    /** Écart signé courant − précédent : points (scores) ou % (consommation). */
    val delta: Double?,
    val outcome: Outcome
) {
    enum class Outcome { INSUFFICIENT_DATA, STABLE, BETTER, WORSE }
}

object DrivingIndicators {
    const val WINDOW_DAYS = 30
    const val MINIMUM_TRIPS = 5
    const val MINIMUM_KM = 20.0
    const val STABLE_POINTS = 3.0
    const val STABLE_PERCENT = 5.0
    const val MARKER_THRESHOLD = 80
    private const val DAY_MS = 86_400_000L

    fun eligibleTrips(trips: List<StoredTrip>, vehicle: VehicleType): List<StoredTrip> =
        trips.filter { it.role == TripRole.CONDUCTEUR && it.isTrustedForDisplay && it.vehicleType == vehicle }

    fun value(indicator: DrivingIndicator, trip: StoredTrip): Double? = when (indicator) {
        DrivingIndicator.SPEED -> trip.speedScore?.toDouble()
        DrivingIndicator.SMOOTHNESS -> trip.fluidityScore?.toDouble()
        DrivingIndicator.CONSUMPTION -> trip.fuelLiters?.takeIf { it > 0 && trip.distanceKm > 0 }?.let { it / trip.distanceKm * 100 }
    }

    fun formulaVersion(indicator: DrivingIndicator, trip: StoredTrip): String =
        if (indicator == DrivingIndicator.CONSUMPTION) trip.fuel?.fuelFormulaVersion.orEmpty() else trip.scoreFormulaVersion.orEmpty()

    /** Moyenne pondérée par la distance, ou null sous les seuils minimaux. */
    fun weightedAverage(indicator: DrivingIndicator, trips: List<StoredTrip>, requireMinimum: Boolean = true): Double? {
        val valued = trips.mapNotNull { t -> value(indicator, t)?.takeIf { t.distanceKm > 0 }?.let { it to t.distanceKm } }
        val km = valued.sumOf { it.second }
        if (valued.isEmpty() || km <= 0) return null
        if (requireMinimum && (valued.size < MINIMUM_TRIPS || km < MINIMUM_KM)) return null
        return valued.sumOf { it.first * it.second } / km
    }

    /** Valeur affichée : même contrat que la comparaison, sans seuil minimal. */
    fun currentValue(indicator: DrivingIndicator, trips: List<StoredTrip>, vehicle: VehicleType, nowMs: Long): Double? {
        val startA = nowMs - WINDOW_DAYS * DAY_MS
        val windowA = eligibleTrips(trips, vehicle).filter { it.endMs in startA until nowMs }
        val version = windowA.filter { value(indicator, it) != null }.maxByOrNull { it.endMs }?.let { formulaVersion(indicator, it) } ?: return null
        return weightedAverage(indicator, windowA.filter { formulaVersion(indicator, it) == version }, requireMinimum = false)
    }

    fun comparison(indicator: DrivingIndicator, trips: List<StoredTrip>, vehicle: VehicleType, nowMs: Long): IndicatorComparison {
        val eligible = eligibleTrips(trips, vehicle)
        val startA = nowMs - WINDOW_DAYS * DAY_MS
        val startB = nowMs - 2 * WINDOW_DAYS * DAY_MS
        val windowA = eligible.filter { it.endMs in startA until nowMs }
        val latestVersion = windowA.filter { value(indicator, it) != null }.maxByOrNull { it.endMs }?.let { formulaVersion(indicator, it) }
            ?: return IndicatorComparison(null, null, null, IndicatorComparison.Outcome.INSUFFICIENT_DATA)
        val same = { t: StoredTrip -> formulaVersion(indicator, t) == latestVersion }
        val current = weightedAverage(indicator, windowA.filter(same))
        val previous = weightedAverage(indicator, eligible.filter { it.endMs in startB until startA && same(it) })
        if (current == null || previous == null) {
            return IndicatorComparison(current, previous, null, IndicatorComparison.Outcome.INSUFFICIENT_DATA)
        }
        val delta: Double
        val stable: Boolean
        if (indicator == DrivingIndicator.CONSUMPTION) {
            if (previous <= 0) return IndicatorComparison(current, previous, null, IndicatorComparison.Outcome.INSUFFICIENT_DATA)
            delta = (current - previous) / previous * 100
            stable = abs(delta) < STABLE_PERCENT
        } else {
            delta = current - previous
            stable = abs(delta) < STABLE_POINTS
        }
        val outcome = when {
            stable -> IndicatorComparison.Outcome.STABLE
            (delta > 0) == indicator.higherIsBetter -> IndicatorComparison.Outcome.BETTER
            else -> IndicatorComparison.Outcome.WORSE
        }
        return IndicatorComparison(current, previous, delta, outcome)
    }

    fun marker(indicator: DrivingIndicator, trip: StoredTrip): TripMarkerState {
        if (indicator == DrivingIndicator.CONSUMPTION || trip.role != TripRole.CONDUCTEUR || !trip.isTrustedForDisplay) {
            return TripMarkerState.UNAVAILABLE
        }
        val v = value(indicator, trip) ?: return TripMarkerState.UNAVAILABLE
        return if (v >= MARKER_THRESHOLD) TripMarkerState.REACHED else TripMarkerState.NOT_REACHED
    }
}
