package com.yamstack.viim.parity

import com.yamstack.viim.core.*
import com.yamstack.viim.location.*
import org.junit.Assert.*
import org.junit.Test

class TripDetectionRulesTest {
    private fun sample(ms: Long, lat: Double, lon: Double, speed: Double = 18.0, accuracy: Float = 1f) = LocationSample(ms, lat, lon, speed, 5f, accuracy)
    @Test fun stationaryFinalizationRequiresBothDistanceAndDuration() {
        assertFalse(TripDetectionRules.shouldPersistAfterStationaryMotion(40.0, 30_000))
        assertFalse(TripDetectionRules.shouldPersistAfterStationaryMotion(90.0, 30_000))
        assertFalse(TripDetectionRules.shouldPersistAfterStationaryMotion(40.0, 70_000))
        assertTrue(TripDetectionRules.shouldPersistAfterStationaryMotion(90.0, 70_000))
    }
    @Test fun inactiveTripEndsAtLastMovingTimeAndRespectsGaps() {
        val trip = ActiveTripBounds(0, 120_000, 100_000)
        assertEquals(100_000, TripDetectionRules.endDateForStationaryFinalization(trip))
        assertFalse(TripDetectionRules.shouldFinalizeInactiveTrip(trip, 240_000))
        assertTrue(TripDetectionRules.shouldFinalizeInactiveTrip(trip, 421_000))
        assertFalse(TripDetectionRules.shouldFinalizeBeforeIngest(trip, sample(500_000, 12.0, -1.0)))
        assertTrue(TripDetectionRules.shouldFinalizeBeforeIngest(trip, sample(500_000, 12.0, -1.0, 0.0)))
        assertTrue(TripDetectionRules.shouldFinalizeBeforeIngest(trip, sample(7_200_000, 12.0, -1.0, 45.0)))
    }
    @Test fun sparseCandidatesRequireDistanceAndTime() {
        val a = sample(0, 12.3714, -1.5197)
        assertFalse(TripDetectionRules.shouldBegin(listOf(a, sample(35_000, 12.3734, -1.5177)), VehicleType.MOTO))
        assertTrue(TripDetectionRules.shouldBegin(listOf(a, sample(300_000, 12.3754, -1.5157)), VehicleType.MOTO))
        assertFalse(TripDetectionRules.shouldBegin(listOf(a, sample(300_000, 12.3716, -1.5195)), VehicleType.MOTO))
    }
    @Test fun rejectsSpeedSpikeAndImpossibleJump() {
        assertFalse(TripDetectionRules.shouldBegin(listOf(sample(0, 12.3714, -1.5197), sample(20_000, 12.3714, -1.5197), sample(40_000, 12.3714, -1.5197)), VehicleType.MOTO))
        assertFalse(TripDetectionRules.shouldBegin(listOf(sample(0, 12.3714, -1.5197), sample(10_000, 12.4714, -1.5197), sample(40_000, 12.4724, -1.5187)), VehicleType.MOTO))
    }
    @Test fun coherentMovementStartsAndUnreliableBurstDoesNot() {
        assertTrue(TripDetectionRules.shouldBegin(listOf(sample(0, 12.3714, -1.5197), sample(20_000, 12.3720, -1.5191), sample(40_000, 12.3726, -1.5185)), VehicleType.MOTO))
        val reliable = (0..3).map { sample(it * 3000L, 46.89150 + it * .00025, -71.21370, 34.0) }
        assertTrue(TripDetectionRules.shouldBegin(reliable, VehicleType.VOITURE))
        val unreliable = reliable.map { it.copy(speedKmh = 4388.0, speedAccuracyMetersPerSecond = -1f) }
        assertFalse(TripDetectionRules.shouldBegin(unreliable, VehicleType.VOITURE))
    }
}
