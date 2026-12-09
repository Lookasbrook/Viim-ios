package com.yamstack.viim.core

import com.yamstack.viim.sensors.KalmanTripFilter
import kotlin.math.*

data class TripDistanceAnalysis(val distanceMeters: Double, val validSegments: Int, val rejectedSegments: Int)

object TripDistanceCalculator {
    fun validSamples(samples: List<LocationSample>): List<LocationSample> = samples.filter {
        it.horizontalAccuracyMeters in 0f..100f && it.latitude.isFinite() && it.latitude in -90.0..90.0 &&
            it.longitude.isFinite() && it.longitude in -180.0..180.0
    }.sortedBy { it.timestampMs }

    fun analyze(samples: List<LocationSample>, vehicle: VehicleType): TripDistanceAnalysis {
        val valid = validSamples(samples)
        if (valid.size >= 5 && valid.last().timestampMs > valid.first().timestampMs) {
            val filtered = KalmanTripFilter.filterTrip(valid, vehicle)
            return TripDistanceAnalysis(
                distanceMeters = filtered.distanceMeters,
                validSegments = filtered.acceptedPositionSegments,
                rejectedSegments = filtered.rejectedPositionOutliers
            )
        }
        var anchor = valid.firstOrNull() ?: return TripDistanceAnalysis(0.0, 0, 0)
        var distance = 0.0; var accepted = 0; var rejected = 0
        valid.drop(1).forEach { current ->
            val segment = segmentDistance(anchor, current, vehicle)
            if (segment == null) { rejected++; return@forEach }
            distance += segment; accepted++
            if (segment > 0) anchor = current
        }
        return TripDistanceAnalysis(distance, accepted, rejected)
    }

    fun segmentDistance(previous: LocationSample, current: LocationSample, vehicle: VehicleType): Double? {
        if (validSamples(listOf(previous, current)).size != 2) return null
        val elapsed = max(current.timestampMs.toDouble() - previous.timestampMs.toDouble(), current.receivedAtMs.toDouble() - previous.receivedAtMs.toDouble()) / 1000
        if (elapsed <= 0) return null
        val lat1 = Math.toRadians(previous.latitude); val lat2 = Math.toRadians(current.latitude)
        val dlat = lat2 - lat1; val dlon = Math.toRadians(current.longitude - previous.longitude)
        val a = sin(dlat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dlon / 2).pow(2)
        val distance = 6_371_000.0 * 2 * atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1 - a).coerceIn(0.0, 1.0)))
        val speed = distance / elapsed * 3.6
        if (!speed.isFinite() || speed > vehicle.maximumReasonableSpeedKmh) return null
        if (!hasMovement(previous) && !hasMovement(current) && distance <= previous.horizontalAccuracyMeters + current.horizontalAccuracyMeters) return 0.0
        return distance
    }
    private fun hasMovement(sample: LocationSample): Boolean = sample.speedKmh.isFinite() && sample.speedKmh > 3 &&
        sample.horizontalAccuracyMeters in 0f..50f && sample.speedAccuracyMetersPerSecond != null && sample.speedAccuracyMetersPerSecond in 0f..3f
}
