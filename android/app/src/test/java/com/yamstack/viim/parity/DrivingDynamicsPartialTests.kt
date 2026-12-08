package com.yamstack.viim.parity

import com.yamstack.viim.core.*
import com.yamstack.viim.sensors.*
import org.junit.Assert.*
import org.junit.Test

class DrivingDynamicsPartialTests {
    private fun sample(ms: Long, speed: Double, accuracy: Float = 5f, speedAccuracy: Float = 1f) = LocationSample(ms, 12.3714, -1.5197, speed, accuracy, speedAccuracy)
    @Test fun smoothCruiseYieldsCalmDynamics() {
        val d = DrivingDynamicsAnalyzer.dynamics((0..300).map { sample(it * 2000L, 60.0) }, VehicleType.VOITURE, 10.0)!!
        assertEquals(60.0, d.meanMovingSpeedKmh, .5); assertEquals(0.0, d.idleRatio, .001)
        assertEquals(0, d.hardAccelerationCount); assertEquals(0, d.hardBrakingCount)
        assertEquals(0.0, d.accelerationRms, .001); assertTrue(d.fuelConsumptionMultiplier < 1.0)
    }
    @Test fun insufficientCoverageAndInaccurateSamplesAreRejected() {
        assertNull(DrivingDynamicsAnalyzer.dynamics(listOf(sample(0, 40.0), sample(5000, 45.0)), VehicleType.VOITURE, .1))
        assertNull(DrivingDynamicsAnalyzer.dynamics((0..100).map { sample(it * 2000L, 60.0, 500f) }, VehicleType.VOITURE, 3.0))
    }
    @Test fun legacySpeedAccuracyRequiresExplicitLegacyMode() {
        val points = (0..120).map { sample(it * 2000L, 50.0, speedAccuracy = -1f) }
        assertNull(DrivingDynamicsAnalyzer.dynamics(points, VehicleType.VOITURE, 3.0))
        assertEquals(50.0, DrivingDynamicsAnalyzer.dynamics(points, VehicleType.VOITURE, 3.0, true)!!.meanMovingSpeedKmh, .5)
    }
    @Test fun speedConsumptionFactorsInterpolate() {
        assertEquals(1.20, DrivingDynamics.speedFuelConsumptionFactor(15.0), .000001)
        assertEquals(1.0, DrivingDynamics.speedFuelConsumptionFactor(72.5), .000001)
        assertEquals(1.025, DrivingDynamics.speedFuelConsumptionFactor(58.75), .000001)
    }
    @Test fun elevationKeepsOnlyConservativeClimbAndRejectsNoise() {
        fun points(noise: Boolean, accuracy: Double) = (0..6).map { index ->
            LocationSample(index * 20_000L, 12.3714 + index * .0018, -1.5197, 36.0, 5f, 1f,
                altitudeMeters = if (noise) 300.0 + index % 2 else 300.0 + index * 10, verticalAccuracyMeters = accuracy)
        }
        val climb = ElevationProfileAnalyzer.profile(points(false, 3.0), 1.2)!!
        assertTrue(climb.gainMeters > 38 && climb.gainMeters < 45)
        assertEquals(0.0, climb.lossMeters, .001)
        assertTrue(climb.coverageRatio > .9)
        val noise = ElevationProfileAnalyzer.profile(points(true, 5.0), 1.2)!!
        assertEquals(0.0, noise.gainMeters, .001)
        assertEquals(0.0, noise.lossMeters, .001)
        assertNull(ElevationProfileAnalyzer.profile(points(false, 30.0), 1.2))
    }
}
