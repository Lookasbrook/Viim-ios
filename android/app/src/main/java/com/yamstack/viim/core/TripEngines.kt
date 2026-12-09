package com.yamstack.viim.core

import kotlin.math.*
import com.yamstack.viim.sensors.DrivingDynamicsAnalyzer
import com.yamstack.viim.sensors.KalmanTripFilter
import com.yamstack.viim.sensors.ViimVNextModelBundle

/** Règles volontairement identiques aux seuils définis dans TripReliability.swift. */
object TripQualityEngine {
    const val minimumDistanceMeters = 80.0
    const val minimumDurationSeconds = 60
    const val maximumRouteAccuracyMeters = 100f
    const val maximumSpeedAccuracyMeters = 50f
    const val maximumReportedSpeedAccuracy = 3f

    fun report(samples: List<LocationSample>, durationSeconds: Int, vehicle: VehicleType): TripQualityReport {
        val startedAt = samples.minOfOrNull { it.timestampMs } ?: 0L
        val quality = TripQualityV4.evaluate(startedAt, startedAt + durationSeconds.toLong() * 1000, samples, vehicle)
        val confidence = when (quality.confidence) {
            QualityConfidence.RELIABLE -> MetricConfidence.RELIABLE
            QualityConfidence.PARTIAL -> MetricConfidence.PARTIAL
            QualityConfidence.NEEDS_REVIEW -> MetricConfidence.NEEDS_REVIEW
            QualityConfidence.REJECTED -> MetricConfidence.UNAVAILABLE
        }
        val reason = when (quality.reasons.first()) {
            QualityReason.COMPLETE -> MetricReasonCode.COMPLETE
            QualityReason.TRIP_TOO_SHORT -> MetricReasonCode.TRIP_TOO_SHORT
            QualityReason.GPS_INSUFFICIENT -> MetricReasonCode.GPS_INSUFFICIENT
            QualityReason.GPS_ACCURACY_TOO_LOW -> MetricReasonCode.GPS_ACCURACY_TOO_LOW
            QualityReason.GPS_COVERAGE_INCOMPLETE -> MetricReasonCode.GPS_COVERAGE_INCOMPLETE
            QualityReason.IMPOSSIBLE_SPEED -> MetricReasonCode.IMPOSSIBLE_SPEED
            QualityReason.TOO_MANY_REJECTED_SEGMENTS -> MetricReasonCode.TOO_MANY_REJECTED_SEGMENTS
        }
        return TripQualityReport(confidence, reason, quality.shouldPersist, if (quality.shouldPersist) quality.distanceMeters else null)
    }

}

/** Score iOS : couverture temporelle GPS préalable et critères issus de la dynamique. */
object ScoreEngine {
    const val version = "score-speed-fluidity-eco-v6-coverage"
    const val minimumTemporalCoverageRatio = 0.80

    fun maxSpeed(samples: List<LocationSample>, vehicle: VehicleType): Double? {
        val accurate = samples.filter {
            it.speedKmh.isFinite() && it.speedKmh >= 0 &&
                it.horizontalAccuracyMeters in 0f..TripQualityEngine.maximumSpeedAccuracyMeters &&
                it.speedAccuracyMetersPerSecond != null &&
                it.speedAccuracyMetersPerSecond in 0f..TripQualityEngine.maximumReportedSpeedAccuracy
        }.sortedBy { it.timestampMs }
        if (accurate.isEmpty()) return null
        if (accurate.size >= 5 && accurate.last().timestampMs > accurate.first().timestampMs) {
            val filtered = KalmanTripFilter.filter1DSpeed(
                accurate,
                vehicle,
                ViimVNextModelBundle.defaultKalmanParams(vehicle)
            )
            if (filtered.maxSpeedKmh != null) return filtered.maxSpeedKmh
        }
        return accurate.filter { it.speedKmh <= vehicle.maximumReasonableSpeedKmh }.maxOfOrNull { it.speedKmh }
    }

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
        val smoothedByTs = if (valid.size >= 5 && valid.last().timestampMs > valid.first().timestampMs) {
            KalmanTripFilter.filter1DSpeed(valid, vehicle, ViimVNextModelBundle.defaultKalmanParams(vehicle))
                .filteredSpeeds.associate { it.timestampMs to it.vMs * 3.6 }
        } else emptyMap()
        var analyzed = 0.0
        var overspeed = 0.0
        var excessIntegral = 0.0
        val threshold = (vehicle.speedLimitKmh ?: 35.0) + 5.0
        valid.zipWithNext().forEach { (previous, current) ->
            val interval = (current.timestampMs.toDouble() - previous.timestampMs.toDouble()) / 1000.0
            val receiptInterval = (current.receivedAtMs.toDouble() - previous.receivedAtMs.toDouble()) / 1000.0
            if (interval !in 0.4..30.0 || receiptInterval !in 0.0..30.0) return@forEach
            val prevSpd = smoothedByTs[previous.timestampMs] ?: previous.speedKmh
            val curSpd = smoothedByTs[current.timestampMs] ?: current.speedKmh
            val averageSpeed = (prevSpd + curSpd) / 2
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
