package com.yamstack.viim.trip

import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.TripDistanceCalculator
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.data.room.ActiveTripDraftEntity
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.location.ActiveTripBounds
import com.yamstack.viim.location.TripDetectionRules
import java.util.UUID
import kotlin.math.max

/** Miroir de `CompletedDetectedTrip` (LocationService.swift). */
data class CompletedDetectedTrip(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceMeters: Double,
    val sampleCount: Int,
    val observedDurationMs: Long = max(0L, endedAtMs - startedAtMs)
) {
    val durationMs: Long get() = max(endedAtMs - startedAtMs, observedDurationMs)
}

enum class TripPhase { IDLE, STARTING, ACTIVE, STOPPING }

/** Opérations de journal utilisées par la détection (implémentées par `ActiveTripJournal`). */
interface TripDetectionJournal {
    fun saveCandidate(id: String, vehicle: VehicleType, samples: List<LocationSample>, distanceMeters: Double)
    fun startTrip(draft: ActiveTripDraftEntity, samples: List<LocationSample>)
    fun appendSample(draft: ActiveTripDraftEntity, sample: LocationSample)
    fun finalizeTrip(tripId: String, status: String, reason: String, source: String, sampleCount: Int)
    fun deleteTrip(id: String)
}

/**
 * Machine d'état de détection, portage de `LocationService.updateTripDetection`
 * et des fonctions associées. Pure (aucune API Android) pour être testée en JVM.
 * Les erreurs de journal ne bloquent jamais la détection : elles sont journalisées.
 */
class TripDetector(
    private val journal: TripDetectionJournal?,
    private val onCompleted: (CompletedDetectedTrip) -> Unit,
    private val idFactory: () -> String = { UUID.randomUUID().toString() }
) {
    object Constants {
        const val startSpeedThresholdKmh = 10.0
        const val stopSpeedThresholdKmh = 3.0
        const val stopSustainedDurationMs = 5 * 60_000L
        const val candidateWindowMs = 15 * 60_000L
        const val minimumDerivedSpeedIntervalMs = 2_000L
        const val maximumLocationAgeMs = 15 * 60_000L
        const val maximumReportedSpeedAccuracy = 3f
        const val maximumSpeedHorizontalAccuracy = 50f
    }

    var vehicleType: VehicleType = VehicleType.MOTO
        private set
    var phase: TripPhase = TripPhase.IDLE
        private set
    var activeTrip: ActiveTripDraftEntity? = null
        private set
    private var routeSamples = mutableListOf<LocationSample>()
    private var candidateSamples = mutableListOf<LocationSample>()
    private var candidateTripId: String? = null
    private var aboveStartSpeedSinceMs: Long? = null
    private var belowStopSpeedSinceMs: Long? = null
    private var lastAccepted: RawFix? = null

    /** Point brut tel que livré par le fournisseur de localisation. */
    data class RawFix(
        val timestampMs: Long,
        val receivedAtMs: Long,
        val latitude: Double,
        val longitude: Double,
        val horizontalAccuracyMeters: Float,
        val reportedSpeedMps: Float?,
        val speedAccuracyMps: Float?,
        val altitudeMeters: Double? = null,
        val verticalAccuracyMeters: Double = -1.0
    )

    fun configure(vehicle: VehicleType) { vehicleType = vehicle }

    /** Portage de `ingest(_:)`. Retourne l'échantillon accepté (pour l'affichage live). */
    fun ingest(fix: RawFix): LocationSample {
        val speed = resolvedSpeedKmh(fix, lastAccepted, vehicleType)
        val sample = LocationSample(fix.timestampMs, fix.latitude, fix.longitude, speed, fix.horizontalAccuracyMeters,
            fix.speedAccuracyMps, fix.receivedAtMs, fix.altitudeMeters, fix.verticalAccuracyMeters)
        activeTrip?.let { trip ->
            if (TripDetectionRules.shouldFinalizeBeforeIngest(trip.bounds(), sample)) {
                ViimDiagnostics.log("trip.finish.inactive distanceMeters=${trip.distanceMeters.toInt()} samples=${trip.sampleCount}")
                endTrip(TripDetectionRules.endDateForStationaryFinalization(trip.bounds()))
            }
        }
        updateTripDetection(sample)
        lastAccepted = fix
        return sample
    }

    /** Portage de `finishInactiveActiveTripIfNeeded` (minuteur de sécurité). */
    fun finishInactiveTripIfNeeded(nowMs: Long) {
        val trip = activeTrip ?: return
        if (!TripDetectionRules.shouldFinalizeInactiveTrip(trip.bounds(), nowMs)) return
        ViimDiagnostics.log("trip.finish.inactive distanceMeters=${trip.distanceMeters.toInt()} samples=${trip.sampleCount}")
        endTrip(TripDetectionRules.endDateForStationaryFinalization(trip.bounds()))
    }

    /** Portage de `finishActiveTripAfterStationaryMotion` (capteur d'activité immobile). */
    fun finishActiveTripAfterStationaryMotion() {
        val trip = activeTrip ?: return
        if (TripDetectionRules.shouldPersistAfterStationaryMotion(trip.distanceMeters, trip.lastMovingAtMs - trip.startedAtMs)) {
            endTrip(trip.lastMovingAtMs)
        }
    }

    /** Portage de `resetDetectionState` : arrêt du suivi. */
    fun reset() {
        activeTrip = null
        routeSamples.clear()
        resetStartCandidate(outcomeReason = "monitoringStopped")
        belowStopSpeedSinceMs = null
        phase = TripPhase.IDLE
    }

    private fun updateTripDetection(sample: LocationSample) {
        if (activeTrip != null) {
            appendActiveSample(sample)
            updateStopDetection(sample)
            return
        }
        if (sample.speedKmh < Constants.startSpeedThresholdKmh) {
            if (candidateTripId == null) { phase = TripPhase.IDLE; return }
            // Un point lent isolé (feu rouge) n'efface pas une tentative déjà prouvée.
            candidateSamples.add(sample)
            trimCandidates(sample.timestampMs)
            journalCandidate()
            evaluateStartCandidate(sample)
            if (activeTrip == null) phase = TripPhase.STARTING
            return
        }
        if (aboveStartSpeedSinceMs == null) {
            aboveStartSpeedSinceMs = sample.timestampMs
            candidateSamples = mutableListOf(sample)
            candidateTripId = idFactory()
            journalCandidate()
            ViimDiagnostics.log("trip.capture.start id=$candidateTripId source=location")
            phase = TripPhase.STARTING
            return
        }
        candidateSamples.add(sample)
        trimCandidates(sample.timestampMs)
        journalCandidate()
        evaluateStartCandidate(sample)
        if (activeTrip == null) phase = TripPhase.STARTING
    }

    private fun evaluateStartCandidate(sample: LocationSample) {
        val start = aboveStartSpeedSinceMs ?: return
        if (!TripDetectionRules.shouldBegin(candidateSamples, vehicleType)) {
            if (sample.timestampMs - start < Constants.candidateWindowMs) return
            ViimDiagnostics.log("trip.begin.candidateRejected samples=${candidateSamples.size}")
            resetStartCandidate(outcomeReason = "candidateRejected")
            phase = TripPhase.IDLE
            return
        }
        beginTrip(start, sample)
    }

    private fun beginTrip(startedAtMs: Long, current: LocationSample) {
        val trip = ActiveTripDraftEntity(candidateTripId ?: idFactory(), startedAtMs, current.timestampMs, current.timestampMs,
            distance(candidateSamples), candidateSamples.size, vehicleType.storageValue, current.receivedAtMs, "active")
        routeSamples = candidateSamples.toMutableList()
        activeTrip = trip
        safely("trip.journal.start.failed") { journal?.startTrip(trip, routeSamples) }
        resetStartCandidate(deleteJournal = false)
        belowStopSpeedSinceMs = null
        phase = TripPhase.ACTIVE
        ViimDiagnostics.log("trip.begin samples=${trip.sampleCount} distanceMeters=${trip.distanceMeters.toInt()}")
    }

    private fun appendActiveSample(sample: LocationSample) {
        routeSamples.add(sample)
        val trip = activeTrip ?: return
        val updated = trip.copy(
            distanceMeters = distance(routeSamples),
            lastUpdatedAtMs = sample.timestampMs,
            lastMovingAtMs = if (sample.speedKmh > Constants.stopSpeedThresholdKmh) sample.timestampMs else trip.lastMovingAtMs,
            sampleCount = routeSamples.size
        )
        activeTrip = updated
        safely("trip.journal.append.failed") { journal?.appendSample(updated, sample) }
    }

    private fun updateStopDetection(sample: LocationSample) {
        if (sample.speedKmh > Constants.stopSpeedThresholdKmh) { belowStopSpeedSinceMs = null; phase = TripPhase.ACTIVE; return }
        val since = belowStopSpeedSinceMs
        if (since == null) { belowStopSpeedSinceMs = sample.timestampMs; phase = TripPhase.STOPPING; return }
        if (sample.timestampMs - since >= Constants.stopSustainedDurationMs) endTrip(activeTrip?.lastMovingAtMs ?: return)
        else phase = TripPhase.STOPPING
    }

    private fun endTrip(endedAtMs: Long) {
        val trip = activeTrip ?: return
        val completed = CompletedDetectedTrip(trip.id, trip.startedAtMs, endedAtMs, trip.distanceMeters, trip.sampleCount,
            observedMovementDurationMs(routeSamples))
        ViimDiagnostics.log("trip.end distanceMeters=${trip.distanceMeters.toInt()} samples=${trip.sampleCount}")
        activeTrip = null
        routeSamples.clear()
        belowStopSpeedSinceMs = null
        phase = TripPhase.IDLE
        onCompleted(completed)
    }

    private fun trimCandidates(nowMs: Long) { candidateSamples.removeAll { nowMs - it.timestampMs > Constants.candidateWindowMs } }

    private fun resetStartCandidate(deleteJournal: Boolean = true, outcomeReason: String? = null) {
        val abandoned = candidateTripId
        val count = candidateSamples.size
        aboveStartSpeedSinceMs = null
        candidateSamples = mutableListOf()
        candidateTripId = null
        if (!deleteJournal || abandoned == null) return
        if (outcomeReason != null) {
            ViimDiagnostics.log("trip.capture.outcome id=$abandoned status=rejected reason=$outcomeReason samples=$count")
            safely("trip.journal.candidate.cleanup.failed") { journal?.finalizeTrip(abandoned, "rejected", outcomeReason, "location", count) }
        } else {
            safely("trip.journal.candidate.cleanup.failed") { journal?.deleteTrip(abandoned) }
        }
    }

    private fun journalCandidate() {
        val id = candidateTripId ?: return
        safely("trip.journal.candidate.failed") { journal?.saveCandidate(id, vehicleType, candidateSamples.toList(), distance(candidateSamples)) }
    }

    private fun distance(samples: List<LocationSample>) = TripDistanceCalculator.analyze(samples, vehicleType).distanceMeters

    private inline fun safely(failure: String, block: () -> Unit) {
        try { block() } catch (e: Exception) { ViimDiagnostics.log(failure) }
    }

    companion object {
        /** Portage de `resolvedSpeedKmh(for:previousLocation:vehicleType:)`. */
        fun resolvedSpeedKmh(fix: RawFix, previous: RawFix?, vehicle: VehicleType): Double {
            val reported = fix.reportedSpeedMps
            val reliableReported = reported != null && reported >= 0 &&
                fix.horizontalAccuracyMeters in 0f..Constants.maximumSpeedHorizontalAccuracy &&
                fix.speedAccuracyMps != null && fix.speedAccuracyMps in 0f..Constants.maximumReportedSpeedAccuracy
            if (reliableReported) {
                val kmh = reported!! * 3.6
                return if (kmh.isFinite() && kmh <= vehicle.maximumReasonableSpeedKmh) kmh else 0.0
            }
            previous ?: return 0.0
            val elapsedMs = fix.timestampMs - previous.timestampMs
            if (elapsedMs < Constants.minimumDerivedSpeedIntervalMs || elapsedMs > Constants.maximumLocationAgeMs) return 0.0
            val a = LocationSample(previous.timestampMs, previous.latitude, previous.longitude, 0.0, previous.horizontalAccuracyMeters, null)
            val b = LocationSample(fix.timestampMs, fix.latitude, fix.longitude, 0.0, fix.horizontalAccuracyMeters, null)
            val displacement = haversine(a, b)
            val uncertainty = max(0f, previous.horizontalAccuracyMeters) + max(0f, fix.horizontalAccuracyMeters)
            if (displacement <= uncertainty) return 0.0
            val derived = displacement / (elapsedMs / 1000.0) * 3.6
            return if (derived.isFinite() && derived <= vehicle.maximumReasonableSpeedKmh) max(0.0, derived) else 0.0
        }

        /** Portage de `observedMovementDuration(samples:)`. */
        fun observedMovementDurationMs(samples: List<LocationSample>): Long {
            val first = samples.firstOrNull() ?: return 0
            val lastMoving = samples.lastOrNull { it.speedKmh > Constants.stopSpeedThresholdKmh } ?: samples.last()
            return max(0L, max(lastMoving.timestampMs - first.timestampMs, lastMoving.receivedAtMs - first.receivedAtMs))
        }

        fun haversine(a: LocationSample, b: LocationSample): Double {
            val lat1 = Math.toRadians(a.latitude); val lat2 = Math.toRadians(b.latitude)
            val dLat = lat2 - lat1; val dLon = Math.toRadians(b.longitude - a.longitude)
            val h = Math.sin(dLat / 2).let { it * it } + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLon / 2).let { it * it }
            return 6_371_000.0 * 2 * Math.atan2(Math.sqrt(h.coerceIn(0.0, 1.0)), Math.sqrt((1 - h).coerceIn(0.0, 1.0)))
        }
    }
}

internal fun ActiveTripDraftEntity.bounds() = ActiveTripBounds(startedAtMs, lastUpdatedAtMs, lastMovingAtMs)
