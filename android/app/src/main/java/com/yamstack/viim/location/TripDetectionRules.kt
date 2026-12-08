package com.yamstack.viim.location

import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.TripDistanceCalculator
import com.yamstack.viim.core.VehicleType

data class ActiveTripBounds(val startedAtMs: Long, val lastUpdatedAtMs: Long, val lastMovingAtMs: Long)

object TripDetectionRules {
    fun shouldPersistAfterStationaryMotion(distanceMeters: Double, durationMs: Long): Boolean = distanceMeters >= 80 && durationMs >= 60_000
    fun endDateForStationaryFinalization(trip: ActiveTripBounds): Long = trip.lastMovingAtMs
    fun shouldFinalizeInactiveTrip(trip: ActiveTripBounds, nowMs: Long): Boolean = nowMs - trip.lastUpdatedAtMs >= 300_000
    fun shouldFinalizeDespiteMotionMovement(hasActiveTrip: Boolean, speedKmh: Double, lastMovementMs: Long?, nowMs: Long): Boolean =
        hasActiveTrip && speedKmh <= 3 && lastMovementMs != null && nowMs - lastMovementMs >= 300_000
    fun shouldFinalizeBeforeIngest(trip: ActiveTripBounds, sample: LocationSample): Boolean {
        val gap = sample.timestampMs - trip.lastUpdatedAtMs
        return gap >= 1_800_000 || gap >= 300_000 && sample.speedKmh <= 3
    }
    fun shouldBegin(samples: List<LocationSample>, vehicle: VehicleType): Boolean {
        val valid = TripDistanceCalculator.validSamples(samples)
        if (valid.size < 2) return false
        val elapsed = valid.last().timestampMs - valid.first().timestampMs
        val distance = TripDistanceCalculator.analyze(valid, vehicle).distanceMeters
        val reliableSpeedCount = valid.count { it.speedKmh.isFinite() && it.speedKmh >= 10 &&
            it.horizontalAccuracyMeters in 0f..50f && it.speedAccuracyMetersPerSecond != null && it.speedAccuracyMetersPerSecond in 0f..3f }
        if (valid.size >= 3 && elapsed >= 5_000 && distance >= 60 && reliableSpeedCount >= 2) return true
        if (valid.size >= 3 && elapsed >= 30_000 && distance >= 60) return true
        return elapsed >= 60_000 && distance >= 250
    }
}
