package com.yamstack.viim.parity

import com.yamstack.viim.core.*
import org.junit.Assert.*
import org.junit.Test

class TripDistancePartialTests {
    private fun sample(time: Long, lat: Double, lon: Double, speed: Double = 12.0, speedAccuracy: Float = 1f) = LocationSample(time, lat, lon, speed, 5f, speedAccuracy)
    @Test fun impossibleGpsJumpIsRejected() {
        val a = sample(0, 12.3714, -1.5197); val b = sample(10_000, 12.4714, -1.5197)
        val result = TripDistanceCalculator.analyze(listOf(a, b), VehicleType.MOTO)
        assertEquals(0.0, result.distanceMeters, .001); assertEquals(1, result.rejectedSegments)
    }
    @Test fun slowMovementAccumulatesBeyondUncertainty() {
        val samples = (0..20).map { sample(it * 1000L, 46.9064, -71.2117 + it * .000072, 20.0, -1f) }
        val distance = TripDistanceCalculator.analyze(samples, VehicleType.VOITURE).distanceMeters
        assertTrue(distance > 80); assertTrue(distance < 130)
    }
    @Test fun isolatedImpossibleSegmentsDoNotDiscardTheTrip() {
        val samples = listOf(sample(0, 12.3714, -1.5197), sample(120_000, 12.3724, -1.5187),
            sample(130_000, 12.4724, -1.5187), sample(240_000, 12.3734, -1.5177), sample(360_000, 12.3744, -1.5167))
        val result = TripDistanceCalculator.analyze(samples, VehicleType.MOTO)
        assertEquals(3, result.validSegments); assertEquals(1, result.rejectedSegments); assertTrue(result.distanceMeters > 80)
    }
}
