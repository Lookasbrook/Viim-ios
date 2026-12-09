package com.yamstack.viim.sensors

import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.VehicleType
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class DrivingDynamics(
    val meanMovingSpeedKmh: Double,
    val idleRatio: Double,
    val hardAccelerationCount: Int,
    val hardBrakingCount: Int,
    val accelerationRms: Double,
    val analyzedDurationSec: Double,
    val distanceKm: Double,
    val vehicleType: VehicleType? = null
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
        /** Courbe baseline v12 préservée pour compatibilité avec les tests existants. */
        fun speedFuelConsumptionFactor(speed: Double): Double =
            interpolateAnchors(speed, ViimVNextModelBundle.DEFAULT_BASELINE_V12_ANCHORS)

        /** Courbe VSP différentiée Moto 125cc vs Voiture (Colab Viim V-Next). */
        fun speedFuelConsumptionFactor(
            speed: Double,
            vehicle: VehicleType,
            modelBundle: ViimVNextModelBundle = ViimVNextModelBundle.defaultFallback()
        ): Double = when (vehicle) {
            VehicleType.VELO -> 1.0
            VehicleType.MOTO, VehicleType.VOITURE -> interpolateAnchors(speed, modelBundle.vspAnchors(vehicle))
        }

        private fun interpolateAnchors(speed: Double, anchors: List<Pair<Double, Double>>): Double {
            if (!speed.isFinite() || anchors.isEmpty()) return 1.0
            if (speed <= anchors.first().first) return anchors.first().second
            if (speed >= anchors.last().first) return anchors.last().second
            return anchors.zipWithNext().first { (_, upper) -> speed <= upper.first }.let { (lower, upper) ->
                lower.second + (speed - lower.first) / (upper.first - lower.first) * (upper.second - lower.second)
            }
        }
    }
}

object DrivingDynamicsAnalyzer {
    const val formulaVersion = "driving-dynamics-v4-kalman-rts"
    fun dynamics(
        samples: List<LocationSample>,
        vehicle: VehicleType,
        distanceKm: Double,
        allowUnknownSpeedAccuracy: Boolean = false,
        modelBundle: ViimVNextModelBundle = ViimVNextModelBundle.defaultFallback()
    ): DrivingDynamics? {
        val points = samples.filter {
            val speedAccuracy = it.speedAccuracyMetersPerSecond
            it.horizontalAccuracyMeters in 0f..50f && speedAccuracy != null &&
                (speedAccuracy in 0f..3f || allowUnknownSpeedAccuracy && speedAccuracy < 0f) &&
                it.speedKmh.isFinite() && it.speedKmh in 0.0..vehicle.maximumReasonableSpeedKmh
        }.sortedBy { it.timestampMs }
        if (points.size < 2) return null

        val params = modelBundle.kalmanParams(vehicle)
        if (points.size >= 5 && points.last().timestampMs > points.first().timestampMs) {
            val filtered = KalmanTripFilter.filter1DSpeed(points, vehicle, params).filteredSpeeds
            return vnextDynamics(filtered, vehicle, distanceKm, params)
        }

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
                acceleration >= params.dynAccThresh -> { if (!accelerating) accelerations++; accelerating = true; braking = false }
                acceleration <= params.dynBrkThresh -> { if (!braking) brakes++; braking = true; accelerating = false }
                else -> { if (acceleration < 0.8) accelerating = false; if (acceleration > -0.8) braking = false }
            }
            if (acceleration > 0) { accelerationSquared += acceleration * acceleration * interval; accelerationDuration += interval }
        }
        if (analyzed < 60) return null
        return DrivingDynamics(if (movingDuration > 0) movingSum / movingDuration else 0.0, idle / analyzed, accelerations, brakes,
            if (accelerationDuration > 0) sqrt(accelerationSquared / accelerationDuration) else 0.0, analyzed, distanceKm, vehicle)
    }

    private fun vnextDynamics(
        filteredSpeeds: List<FilteredSpeedPoint>,
        vehicle: VehicleType,
        distanceKm: Double,
        params: VehicleKalmanParams
    ): DrivingDynamics? {
        if (filteredSpeeds.size < 2) return null
        var analyzed = 0.0
        var idle = 0.0
        var movingSum = 0.0
        var movingDuration = 0.0
        var posAccSq = 0.0
        var posAccDur = 0.0

        var hardAcc = 0
        var hardBrk = 0
        var accDurCur = 0.0
        var brkDurCur = 0.0
        var accCounted = false
        var brkCounted = false

        for (i in 0 until (filteredSpeeds.size - 1)) {
            val prev = filteredSpeeds[i]
            val cur = filteredSpeeds[i + 1]
            val dt = cur.tRelSec - prev.tRelSec
            if (dt < 0.4 || dt > 8.0) {
                accDurCur = 0.0; brkDurCur = 0.0
                accCounted = false; brkCounted = false
                continue
            }
            analyzed += dt
            val avgKmh = 0.5 * (prev.vMs + cur.vMs) * 3.6
            if (avgKmh < 4.0) {
                idle += dt
            } else {
                movingSum += avgKmh * dt
                movingDuration += dt
            }

            val dvMs = cur.vMs - prev.vMs
            val aSeg = dvMs / dt
            val sigASeg = sqrt(prev.vStdMs * prev.vStdMs + cur.vStdMs * cur.vStdMs) / dt
            val aEst = 0.5 * aSeg + 0.5 * cur.aMs2
            val sigA = min(sigASeg, max(0.25, cur.aStdMs2))

            val aLower = aEst - params.dynZUnc * sigA
            val aUpper = aEst + params.dynZUnc * sigA

            if (aLower >= params.dynAccThresh) {
                accDurCur += dt
                brkDurCur = 0.0
                brkCounted = false
                if (accDurCur >= params.dynMinSec && !accCounted) {
                    hardAcc++
                    accCounted = true
                }
            } else if (aUpper <= params.dynBrkThresh) {
                brkDurCur += dt
                accDurCur = 0.0
                accCounted = false
                if (brkDurCur >= params.dynMinSec && !brkCounted) {
                    hardBrk++
                    brkCounted = true
                }
            } else {
                if (aEst < 0.8) { accDurCur = 0.0; accCounted = false }
                if (aEst > -0.8) { brkDurCur = 0.0; brkCounted = false }
            }

            if (aEst > 0.0) {
                val netA2 = max(0.0, aEst * aEst - 0.5 * sigA * sigA)
                posAccSq += netA2 * dt
                posAccDur += dt
            }
        }
        if (analyzed < 60.0) return null
        return DrivingDynamics(
            meanMovingSpeedKmh = if (movingDuration > 0.0) movingSum / movingDuration else 0.0,
            idleRatio = idle / analyzed,
            hardAccelerationCount = hardAcc,
            hardBrakingCount = hardBrk,
            accelerationRms = if (posAccDur > 0.0) sqrt(posAccSq / posAccDur) else 0.0,
            analyzedDurationSec = analyzed,
            distanceKm = distanceKm,
            vehicleType = vehicle
        )
    }
}
