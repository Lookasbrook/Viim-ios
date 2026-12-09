package com.yamstack.viim.sensors

import com.yamstack.viim.core.LocationSample
import kotlin.math.*

data class ElevationProfile(val gainMeters: Double, val lossMeters: Double, val analyzedDistanceMeters: Double, val coverageRatio: Double)

object ElevationProfileAnalyzer {
    const val formulaVersion = "elevation-profile-v2-kalman-rts"
    const val minimumCoverageRatio = 0.5
    fun profile(samples: List<LocationSample>, referenceDistanceKm: Double): ElevationProfile? {
        if (!referenceDistanceKm.isFinite() || referenceDistanceKm <= 0) return null
        val points = samples.filter {
            val altitude = it.altitudeMeters
            it.latitude.isFinite() && it.latitude in -90.0..90.0 && it.longitude.isFinite() && it.longitude in -180.0..180.0 &&
                it.horizontalAccuracyMeters in 0f..100f && altitude != null && altitude.isFinite() &&
                it.verticalAccuracyMeters.isFinite() && it.verticalAccuracyMeters in 0.0..20.0
        }.sortedBy { it.timestampMs }
        if (points.size < 2) return null
        // Traces denses (>= 10 points) : filtre Kalman 1D + RTS indexé sur la distance.
        // Les très petites séquences (< 10 points) conservent le repli conservateur.
        if (points.size >= 10) {
            return KalmanTripFilter.filterElevation(points, referenceDistanceKm)
        }
        var start = points.first(); var previous = start
        var window = 0.0; var analyzed = 0.0; var gain = 0.0; var loss = 0.0
        points.drop(1).forEach { current ->
            val lat1 = Math.toRadians(previous.latitude); val lat2 = Math.toRadians(current.latitude)
            val dlat = lat2 - lat1; val dlon = Math.toRadians(current.longitude - previous.longitude)
            val a = sin(dlat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dlon / 2).pow(2)
            val distance = 6_371_000.0 * 2 * atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1 - a).coerceIn(0.0, 1.0)))
            previous = current
            if (!distance.isFinite() || distance <= 0 || distance > 500) { start = current; window = 0.0; return@forEach }
            window += distance
            if (window < 150) return@forEach
            val delta = current.altitudeMeters!! - start.altitudeMeters!!
            if (!(delta / window).isFinite() || abs(delta / window) > .25) { start = current; window = 0.0; return@forEach }
            val conservative = max(0.0, abs(delta) - max(start.verticalAccuracyMeters, current.verticalAccuracyMeters))
            if (delta > 0) gain += conservative else if (delta < 0) loss += conservative
            analyzed += window; start = current; window = 0.0
        }
        val coverage = min(1.0, analyzed / (referenceDistanceKm * 1000))
        if (analyzed < 300 || coverage < minimumCoverageRatio) return null
        return ElevationProfile(gain, loss, analyzed, coverage)
    }
}
