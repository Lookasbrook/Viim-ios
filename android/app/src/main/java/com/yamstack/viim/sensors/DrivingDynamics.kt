package com.yamstack.viim.sensors

import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.VehicleType
import kotlin.math.sqrt

data class DrivingDynamics(
    val meanMovingSpeedKmh: Double,
    val idleRatio: Double,
    val hardAccelerationCount: Int,
    val hardBrakingCount: Int,
    val accelerationRms: Double,
    val analyzedDurationSec: Double,
    val distanceKm: Double
) {
    val abruptEventsPer10Km: Double?
        get() = if (distanceKm > 0.2) (hardAccelerationCount + hardBrakingCount) / distanceKm * 10 else null
    val drivingBehaviorFuelConsumptionMultiplier: Double
        get() {
            val aggression = if (accelerationRms <= 0.5) 0.97 else (1.0 + (accelerationRms - 0.5) * 0.25).coerceAtMost(1.25)
            val idle = 1 + idleRatio.coerceAtMost(0.5) * 0.2
            val events = 1 + ((abruptEventsPer10Km ?: 0.0) * 0.01).coerceAtMost(0.10)
            return (aggression * idle * events).coerceIn(0.90, 1.35)
        }
    val fuelConsumptionMultiplier: Double
        get() = (speedFuelConsumptionFactor(meanMovingSpeedKmh) * drivingBehaviorFuelConsumptionMultiplier).coerceIn(0.85, 1.5)

    companion object {
        fun speedFuelConsumptionFactor(speed: Double): Double {
            val anchors = listOf(15.0 to 1.20, 27.5 to 1.12, 45.0 to 1.05, 72.5 to 1.00, 100.0 to 1.05, 120.0 to 1.12)
            if (!speed.isFinite()) return 1.0
            if (speed <= anchors.first().first) return anchors.first().second
            if (speed >= anchors.last().first) return anchors.last().second
            return anchors.zipWithNext().first { (_, upper) -> speed <= upper.first }.let { (lower, upper) ->
                lower.second + (speed - lower.first) / (upper.first - lower.first) * (upper.second - lower.second)
            }
        }
    }
}

object DrivingDynamicsAnalyzer {
    const val formulaVersion = "driving-dynamics-v3-interpolated"
    fun dynamics(samples: List<LocationSample>, vehicle: VehicleType, distanceKm: Double, allowUnknownSpeedAccuracy: Boolean = false): DrivingDynamics? {
        val points = samples.filter {
            val speedAccuracy = it.speedAccuracyMetersPerSecond
            it.horizontalAccuracyMeters in 0f..50f && speedAccuracy != null &&
                (speedAccuracy in 0f..3f || allowUnknownSpeedAccuracy && speedAccuracy < 0f) &&
                it.speedKmh.isFinite() && it.speedKmh in 0.0..vehicle.maximumReasonableSpeedKmh
        }.sortedBy { it.timestampMs }
        if (points.size < 2) return null
        var analyzed = 0.0; var idle = 0.0; var movingSum = 0.0; var movingDuration = 0.0
        var accelerations = 0; var brakes = 0; var accelerationSquared = 0.0; var accelerationDuration = 0.0
        var accelerating = false; var braking = false
        points.zipWithNext().forEach { (previous, current) ->
            val interval = (current.timestampMs.toDouble() - previous.timestampMs.toDouble()) / 1000
            if (interval !in 0.4..8.0) { accelerating = false; braking = false; return@forEach }
            analyzed += interval
            val average = (previous.speedKmh + current.speedKmh) / 2
            if (average < 4) idle += interval else { movingSum += average * interval; movingDuration += interval }
            val acceleration = (current.speedKmh - previous.speedKmh) / 3.6 / interval
            when {
                acceleration >= 2.5 -> { if (!accelerating) accelerations++; accelerating = true; braking = false }
                acceleration <= -3.0 -> { if (!braking) brakes++; braking = true; accelerating = false }
                else -> { if (acceleration < 1.0) accelerating = false; if (acceleration > -1.0) braking = false }
            }
            if (acceleration > 0) { accelerationSquared += acceleration * acceleration * interval; accelerationDuration += interval }
        }
        if (analyzed < 60) return null
        return DrivingDynamics(if (movingDuration > 0) movingSum / movingDuration else 0.0, idle / analyzed, accelerations, brakes,
            if (accelerationDuration > 0) sqrt(accelerationSquared / accelerationDuration) else 0.0, analyzed, distanceKm)
    }
}
