package com.yamstack.viim.parity

import com.yamstack.viim.core.*
import org.junit.Assert.*
import org.junit.Test

class TripQualityV4Tests {
    private fun sample(ms: Long, lat: Double, lon: Double, speed: Double, accuracy: Float = 5f) = LocationSample(ms, lat, lon, speed * 3.6, accuracy, 1f)
    private fun route(accuracy: Float = 5f) = (0..4).map { i -> sample(i * 150_000L, 12.3714 + i * .002, -1.5197 + i * .002, listOf(0.0, 5.0, 6.0, 5.0, 4.0)[i], accuracy) }
    @Test fun reliableTripProducesAuditableQualityMetadata() {
        val r = TripQualityV4.evaluate(0, 600_000, route(), VehicleType.MOTO)
        assertEquals(100, r.score); assertEquals(QualityConfidence.RELIABLE, r.confidence)
        assertEquals(listOf(QualityReason.COMPLETE), r.reasons); assertEquals(600, r.activeDurationSec)
        assertEquals(5.0, r.gpsAccuracyAvg, .001); assertEquals(5.0, r.gpsAccuracyP95, .001)
        assertEquals(4, r.validSegments); assertEquals(0, r.rejectedSegments); assertEquals(150.0, r.maxGapSec, .001)
        assertEquals(1.0, r.coverageRatio, .001); assertTrue(r.shouldPersist)
    }
    @Test fun longGapsCannotScoreOneHundred() {
        val offsets = listOf(0, 20, 40, 60, 351, 371, 391, 411, 701, 721, 741, 761, 910)
        val samples = offsets.mapIndexed { i, offset -> sample(offset * 1000L, 46.8915 + i * .00035, -71.2137, 12.0) }
        val r = TripQualityV4.evaluate(0, 910_000, samples, VehicleType.VOITURE)
        assertEquals(QualityConfidence.PARTIAL, r.confidence); assertEquals(65, r.score)
        assertTrue(QualityReason.GPS_COVERAGE_INCOMPLETE in r.reasons); assertEquals(291.0, r.maxGapSec, .001)
        assertEquals(3, r.burstCount); assertTrue(r.coverageRatio < .8); assertTrue(r.shouldPersist)
    }
    @Test fun tooFewPointsAndPoorAccuracyAreRejected() {
        val few = TripQualityV4.evaluate(0, 600_000, route().take(3), VehicleType.MOTO)
        assertEquals(QualityConfidence.REJECTED, few.confidence); assertTrue(QualityReason.GPS_INSUFFICIENT in few.reasons)
        val inaccurate = TripQualityV4.evaluate(0, 600_000, route(150f), VehicleType.MOTO)
        assertEquals(QualityConfidence.REJECTED, inaccurate.confidence); assertTrue(QualityReason.GPS_ACCURACY_TOO_LOW in inaccurate.reasons)
        assertTrue(QualityReason.GPS_INSUFFICIENT in inaccurate.reasons)
    }
    @Test fun missingGpsAtStartReducesCoverage() {
        val offsets = listOf(240, 330, 420, 510, 600)
        val samples = offsets.mapIndexed { i, offset -> sample(offset * 1000L, 12.3714 + i * .001, -1.5197 + i * .001, 8.0) }
        val r = TripQualityV4.evaluate(0, 600_000, samples, VehicleType.MOTO)
        assertEquals(240.0, r.maxGapSec, .001); assertTrue(r.coverageRatio < 1); assertTrue(QualityReason.GPS_COVERAGE_INCOMPLETE in r.reasons)
        assertNotEquals(QualityConfidence.RELIABLE, r.confidence)
    }
    @Test fun stationaryTailIsExcluded() {
        val moving = route(); val last = moving.last()
        val r = TripQualityV4.evaluate(0, 10_800_000, moving + last.copy(timestampMs = 10_800_000, receivedAtMs = 10_800_000, speedKmh = 0.0), VehicleType.MOTO)
        assertEquals(600, r.activeDurationSec); assertEquals(10_200, r.stationaryTailSec); assertEquals(QualityConfidence.RELIABLE, r.confidence)
    }
    @Test fun impossibleGpsJumpAndRejectedRatioAreReported() {
        val samples = listOf(sample(0, 12.3714, -1.5197, 10.0), sample(120_000, 12.3724, -1.5187, 10.0),
            sample(130_000, 13.3724, -1.5187, 10.0), sample(240_000, 12.3734, -1.5177, 10.0),
            sample(250_000, 13.3744, -1.5167, 10.0), sample(360_000, 12.3744, -1.5157, 10.0))
        val result = TripQualityV4.evaluate(0, 600_000, samples, VehicleType.MOTO)
        assertEquals(2, result.rejectedSegments)
        assertTrue(QualityReason.IMPOSSIBLE_SPEED in result.reasons)
        assertTrue(QualityReason.TOO_MANY_REJECTED_SEGMENTS in result.reasons)
        assertFalse(result.shouldPersist)
    }
    @Test fun longTripWithFewRejectedSegmentsRemainsPersistable() {
        val prefix = (0..25).map { i -> sample(i * 60_000L, 12.3714 + i * .0001, -1.5197 + i * .0001, 10.0) }
        val glitch = sample(26 * 60_000L, 13.3714, -1.5197, 10.0)
        val suffix = (26..50).map { i -> sample((i + 1) * 60_000L, 12.3714 + i * .0001, -1.5197 + i * .0001, 10.0) }
        val result = TripQualityV4.evaluate(0, 3_600_000, prefix + glitch + suffix, VehicleType.MOTO)
        assertEquals(1, result.rejectedSegments)
        assertFalse(QualityReason.TOO_MANY_REJECTED_SEGMENTS in result.reasons)
        assertTrue(result.shouldPersist)
    }
}
