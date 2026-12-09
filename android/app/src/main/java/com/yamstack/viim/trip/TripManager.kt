package com.yamstack.viim.trip

import com.yamstack.viim.core.*
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.fuel.*
import com.yamstack.viim.profile.UserProfile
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
    val last7DaysSummary: DrivingSummary = DrivingSummary.empty,
    val previous7DaysSummary: DrivingSummary = DrivingSummary.empty,
    val hasPersistenceError: Boolean = false
)


/**
 * Portage de `TripManager.swift`. Ordre des portes identique à iOS : doublon,
 * persistabilité (durée puis distance), qualité, puis score et insertion.
 */
class TripManager(
    private val store: TripStore,
    private val fillUps: FuelFillUpStore? = null,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val now: () -> Long = System::currentTimeMillis
) : TripFuelCostPersisting {
    private val _state = MutableStateFlow(TripManagerState())
    val state: StateFlow<TripManagerState> = _state
    var lastPersistenceOutcome: TripPersistenceOutcome? = null
        private set

    init { refresh() }

    fun refresh() {
        _state.value = try {
            val nowMs = now()
            val z = zone()
            val today = LocalDate.now(z).atStartOfDay(z).toInstant().toEpochMilli()
            val thirtyDays = nowMs - 30L * 24 * 3600 * 1000
            val sevenDays = nowMs - 7L * 24 * 3600 * 1000
            val fourteenDays = nowMs - 14L * 24 * 3600 * 1000
            val todayTrips = store.fetchTrips(today)
            TripManagerState(
                todayTrips = todayTrips,
                recentTrips = store.fetchTrips(),
                todaySummary = TripStore.summary(todayTrips, z),
                last30DaysSummary = store.fetchSummary(thirtyDays, z),
                last7DaysSummary = store.summaryBetween(sevenDays, nowMs + 1, z),
                previous7DaysSummary = store.summaryBetween(fourteenDays, sevenDays, z)
            )
        } catch (e: Exception) {
            _state.value.copy(hasPersistenceError = true)
        }
    }

    fun updateTripRole(tripId: String, role: TripRole): Boolean {
        val updated = store.updateTripRole(tripId, role)
        if (updated) {
            ViimDiagnostics.log("trip.role.updated id=$tripId role=${role.storageValue}")
            refresh()
        }
        return updated
    }

    /** Miroir de `TripManager.calibratedFuelProfile` : la calibration par pleins prime sur la référence. */
    fun calibratedFuelProfile(profile: UserProfile): VehicleFuelProfile? {
        val base = VehicleFuelCatalog.profile(profile) ?: return null
        val calibration = runCatching { fillUps?.calibration(profile, base) }.getOrNull() ?: return base
        return VehicleFuelProfile(base.vehicleType, profile.vehicleFuelType ?: base.fuelType, base.canonicalName, calibration.litersPer100Km,
            confidence = MetricConfidence.PARTIAL, sourceIdentifier = calibration.sourceIdentifier,
            referenceResolution = VehicleFuelReferenceResolution.CALIBRATED_FULL_TANK, calibrationEvidence = calibration)
    }

    /** Miroir de `persistVerifiedOfficialFuelCost`. */
    override fun persistVerifiedOfficialFuelCost(tripID: String, settings: FuelSettings, match: VerifiedFuelPriceGeographyMatch): Boolean {
        val updated = store.applyVerifiedOfficialFuelCost(tripID, settings, match)
        if (updated) { ViimDiagnostics.log("trip.fuelCost.enriched id=$tripID version=${match.version}"); refresh() }
        return updated
    }

    fun fuelCalibration(profile: UserProfile): FuelCalibrationEvidence? =
        runCatching { fillUps?.calibration(profile, VehicleFuelCatalog.profile(profile)) }.getOrNull()

    fun fuelFillUps(profile: UserProfile, limit: Int = 20): List<FuelFillUpRecord> = fillUps?.records(profile, limit).orEmpty()

    fun recordFullTankFillUp(profile: UserProfile, odometerKm: Double, liters: Double, fullTankConfirmed: Boolean,
                             occurredAtMs: Long = now()): FuelFillUpRecord {
        val store = fillUps ?: throw IllegalStateException("fuelFillUps unavailable")
        val record = store.recordFullTank(profile, odometerKm, liters, fullTankConfirmed, occurredAtMs, now())
        ViimDiagnostics.log("fuel.fillUp.saved odometerKm=${record.odometerKm.toInt()} liters=${String.format(java.util.Locale.US, "%.2f", record.liters)}")
        return record
    }

    fun deleteLatestFullTankFillUp(profile: UserProfile): FuelFillUpRecord? =
        fillUps?.deleteLatestRecord(profile)?.also { ViimDiagnostics.log("fuel.fillUp.deleted odometerKm=${it.odometerKm.toInt()}") }

    fun persistCompletedTrip(trip: CompletedDetectedTrip, samples: List<LocationSample>, vehicle: VehicleType,
                             role: TripRole = TripRole.CONDUCTEUR, fuelProfile: VehicleFuelProfile? = null,
                             fuelSettings: FuelSettings? = null): TripPersistenceOutcome {
        val outcome = try {
            persist(trip, samples, vehicle, role, fuelProfile, fuelSettings)
        } catch (e: Exception) {
            ViimDiagnostics.log("trip.persist.failed")
            _state.value = _state.value.copy(hasPersistenceError = true)
            TripPersistenceOutcome.FailedRetryable("roomSave")
        }
        lastPersistenceOutcome = outcome
        return outcome
    }

    private fun persist(trip: CompletedDetectedTrip, samples: List<LocationSample>, vehicle: VehicleType, role: TripRole,
                        fuelProfile: VehicleFuelProfile?, fuelSettings: FuelSettings?): TripPersistenceOutcome {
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
        store.insertCompletedTrip(trip, samples, vehicle, role, quality, scores, fuelProfile, fuelSettings)
        ViimDiagnostics.log("trip.persisted distanceMeters=${trip.distanceMeters.toInt()} samples=${trip.sampleCount} score=${scores.global ?: -1} quality=${quality.score}")
        refresh()
        return TripPersistenceOutcome.Persisted
    }

    companion object {
        const val minimumPersistedTripDurationMs = 60_000L
        const val minimumPersistedTripDistanceMeters = 80.0
        const val minimumValidRoutePoints = 2

        /** Portage de `TripMetricsCalculator.persistabilityMetric` : null si persistable, sinon le code. */
        fun persistabilityReason(trip: CompletedDetectedTrip, samples: List<LocationSample>, vehicle: VehicleType): String? =
            TripMetricsCalculator.persistabilityMetric(trip, samples, vehicle).takeIf { it.value != true }?.reasonCode?.key
    }
}
