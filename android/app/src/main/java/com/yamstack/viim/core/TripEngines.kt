package com.yamstack.viim.core

import kotlin.math.*
import com.yamstack.viim.sensors.DrivingDynamicsAnalyzer

/** Règles volontairement identiques aux seuils définis dans TripReliability.swift. */
object TripQualityEngine {
    const val minimumDistanceMeters = 80.0
    const val minimumDurationSeconds = 60
    const val maximumRouteAccuracyMeters = 100f
    const val maximumSpeedAccuracyMeters = 50f
    const val maximumReportedSpeedAccuracy = 3f

    fun report(samples: List<LocationSample>, durationSeconds: Int, vehicle: VehicleType): TripQualityReport {
        if (durationSeconds < minimumDurationSeconds) return TripQualityReport(MetricConfidence.UNAVAILABLE, MetricReasonCode.TRIP_TOO_SHORT, false, null)
        val valid = TripDistanceCalculator.validSamples(samples)
        if (valid.size < 2) return TripQualityReport(MetricConfidence.UNAVAILABLE, MetricReasonCode.GPS_INSUFFICIENT, false, null)
        val analysis = TripDistanceCalculator.analyze(valid, vehicle)
        val distance = analysis.distanceMeters
        val rejected = analysis.rejectedSegments > 0
        if (distance < minimumDistanceMeters) {
            return TripQualityReport(if (rejected) MetricConfidence.NEEDS_REVIEW else MetricConfidence.UNAVAILABLE, if (rejected) MetricReasonCode.IMPOSSIBLE_SPEED else MetricReasonCode.TRIP_TOO_SHORT, false, null)
        }
        return TripQualityReport(MetricConfidence.RELIABLE, MetricReasonCode.COMPLETE, true, distance)
    }


}

/** Score iOS : couverture temporelle GPS préalable et critères issus de la dynamique. */
object ScoreEngine {
    const val version = "score-speed-fluidity-eco-v6-coverage"
    const val minimumTemporalCoverageRatio = 0.80

    fun scores(samples: List<LocationSample>, vehicle: VehicleType, startMs: Long, endMs: Long, distanceKm: Double): TripScores {
        val duration = (endMs.toDouble() - startMs.toDouble()) / 1000.0
        if (!duration.isFinite() || duration <= 0) return TripScores.unavailable
        val valid = samples.filter {
            it.timestampMs in startMs..endMs &&
                it.speedKmh.isFinite() && it.speedKmh >= 0 && it.speedKmh <= vehicle.maximumReasonableSpeedKmh &&
                it.horizontalAccuracyMeters in 0f..TripQualityEngine.maximumSpeedAccuracyMeters &&
                it.speedAccuracyMetersPerSecond != null && it.speedAccuracyMetersPerSecond in 0f..TripQualityEngine.maximumReportedSpeedAccuracy
        }.sortedBy { it.timestampMs }
        if (valid.size < 2) return TripScores.unavailable
        var analyzed = 0.0
        var overspeed = 0.0
        var excessIntegral = 0.0
        val threshold = (vehicle.speedLimitKmh ?: 35.0) + 5.0
        valid.zipWithNext().forEach { (previous, current) ->
            val interval = (current.timestampMs.toDouble() - previous.timestampMs.toDouble()) / 1000.0
            val receiptInterval = (current.receivedAtMs.toDouble() - previous.receivedAtMs.toDouble()) / 1000.0
            if (interval !in 0.4..30.0 || receiptInterval !in 0.0..30.0) return@forEach
            val averageSpeed = (previous.speedKmh + current.speedKmh) / 2
            analyzed += interval
            if (averageSpeed > threshold) {
                overspeed += interval
                excessIntegral += (averageSpeed - threshold) * interval
            }
        }
        if (analyzed / duration < minimumTemporalCoverageRatio) return TripScores.unavailable
        val meanExcess = if (overspeed > 0) excessIntegral / overspeed else 0.0
        val severity = (meanExcess / 12.0).coerceIn(0.6, 1.8)
        val speed = (100 - (overspeed / analyzed * 100 * severity).roundToInt()).coerceIn(0, 100)
        val bounded = samples.filter { it.timestampMs in startMs..endMs }
        val dynamics = DrivingDynamicsAnalyzer.dynamics(bounded, vehicle, distanceKm)
        val fluidity = dynamics?.abruptEventsPer10Km?.let { events ->
            val penalty = events * 8.0 + max(0.0, dynamics.accelerationRms - 0.4) * 22.0
            (100 - penalty.roundToInt()).coerceIn(0, 100)
        }
        val eco = dynamics?.let { (100 - (max(0.0, it.fuelConsumptionMultiplier - 1.0) * 120).roundToInt()).coerceIn(0, 100) }
        val components = listOfNotNull(speed, fluidity, eco)
        val global = components.average().roundToInt()
        return TripScores(global = global, speed = speed, fluidity = fluidity, vigilance = null, eco = eco)
    }
}
