package com.yamstack.viim.trip

import com.yamstack.viim.core.*
import com.yamstack.viim.diagnostics.ViimDiagnostics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate
import java.time.ZoneId

/** Miroir de `TripPersistenceOutcome`. */
sealed class TripPersistenceOutcome(val status: String, val reason: String) {
    object Persisted : TripPersistenceOutcome("persisted", "none")
    object Duplicate : TripPersistenceOutcome("duplicate", "none")
    class Rejected(reason: String) : TripPersistenceOutcome("rejected", reason)
    class FailedRetryable(reason: String) : TripPersistenceOutcome("failedRetryable", reason)
    val shouldDeleteJournal get() = this !is FailedRetryable
}

data class TripManagerState(
    val todayTrips: List<StoredTrip> = emptyList(),
    val recentTrips: List<StoredTrip> = emptyList(),
    val todaySummary: DrivingSummary = DrivingSummary.empty,
    val last30DaysSummary: DrivingSummary = DrivingSummary.empty,
    val hasPersistenceError: Boolean = false
)

/** Calcul de carburant injecté (le catalogue refuse les modèles inconnus : null = indisponible). */
fun interface FuelEstimator { fun litersFor(distanceKm: Double, vehicle: VehicleType): Pair<Double, String>? }

/**
 * Portage de `TripManager.swift`. Ordre des portes identique à iOS : doublon,
 * persistabilité (durée puis distance), qualité, puis score et insertion.
 */
class TripManager(
    private val store: TripStore,
    private val fuel: FuelEstimator = FuelEstimator { _, _ -> null },
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val _state = MutableStateFlow(TripManagerState())
    val state: StateFlow<TripManagerState> = _state
    var lastPersistenceOutcome: TripPersistenceOutcome? = null
        private set

    init { refresh() }

    fun refresh() {
        _state.value = try {
            val today = LocalDate.now(zone()).atStartOfDay(zone()).toInstant().toEpochMilli()
            val thirtyDays = now() - 30L * 24 * 3600 * 1000
            val todayTrips = store.fetchTrips(today)
            TripManagerState(todayTrips, store.fetchTrips(), TripStore.summary(todayTrips), store.fetchSummary(thirtyDays))
        } catch (e: Exception) {
            _state.value.copy(hasPersistenceError = true)
        }
    }

    fun persistCompletedTrip(trip: CompletedDetectedTrip, samples: List<LocationSample>, vehicle: VehicleType,
                             role: TripRole = TripRole.CONDUCTEUR): TripPersistenceOutcome {
        val outcome = try {
            persist(trip, samples, vehicle, role)
        } catch (e: Exception) {
            ViimDiagnostics.log("trip.persist.failed")
            _state.value = _state.value.copy(hasPersistenceError = true)
            TripPersistenceOutcome.FailedRetryable("roomSave")
        }
        lastPersistenceOutcome = outcome
        return outcome
    }

    private fun persist(trip: CompletedDetectedTrip, samples: List<LocationSample>, vehicle: VehicleType, role: TripRole): TripPersistenceOutcome {
        if (store.tripExists(trip.id)) { refresh(); return TripPersistenceOutcome.Duplicate }
        val quality = TripQualityV4.evaluate(trip.startedAtMs, trip.startedAtMs + trip.durationMs, samples, vehicle)
        val persistability = persistabilityReason(trip, samples, vehicle)
        if (persistability != null) {
            ViimDiagnostics.log("trip.persist.skipped reason=$persistability")
            store.recordQualityDecision(trip.id, quality, vehicle, samples.size, "liveRejected", false)
            refresh(); return TripPersistenceOutcome.Rejected(persistability)
        }
        if (!quality.shouldPersist) {
            val reasons = quality.reasons.joinToString(",") { it.name }
            ViimDiagnostics.log("trip.persist.skipped quality=${quality.confidence.storageValue} reasons=$reasons")
            store.recordQualityDecision(trip.id, quality, vehicle, samples.size, "liveRejected", false)
            refresh(); return TripPersistenceOutcome.Rejected(reasons)
        }
        val scores = ScoreEngine.scores(samples, vehicle, trip.startedAtMs, trip.endedAtMs, quality.distanceMeters / 1000)
        val fuelEstimate = fuel.litersFor(quality.distanceMeters / 1000, vehicle)
        store.insertCompletedTrip(trip, samples, vehicle, role, quality, scores, fuelEstimate?.first, fuelEstimate?.second)
        ViimDiagnostics.log("trip.persisted distanceMeters=${trip.distanceMeters.toInt()} samples=${trip.sampleCount} score=${scores.global ?: -1} quality=${quality.score}")
        refresh()
        return TripPersistenceOutcome.Persisted
    }

    companion object {
        const val minimumPersistedTripDurationMs = 60_000L
        const val minimumPersistedTripDistanceMeters = 80.0
        const val minimumValidRoutePoints = 2

        /** Portage de `TripMetricsCalculator.persistabilityMetric` : null si persistable, sinon le code. */
        fun persistabilityReason(trip: CompletedDetectedTrip, samples: List<LocationSample>, vehicle: VehicleType): String? {
            if (trip.durationMs < minimumPersistedTripDurationMs) return "tripTooShort"
            val valid = TripDistanceCalculator.validSamples(samples)
            if (valid.size < minimumValidRoutePoints) return "gpsInsufficient"
            val analysis = TripDistanceCalculator.analyze(valid, vehicle)
            if (analysis.validSegments == 0) return if (analysis.rejectedSegments > 0) "impossibleSpeed" else "gpsInsufficient"
            if (analysis.distanceMeters < minimumPersistedTripDistanceMeters) return "tripTooShort"
            return null
        }
    }
}
