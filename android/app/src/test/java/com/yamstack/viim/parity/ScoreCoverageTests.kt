package com.yamstack.viim.parity

import com.yamstack.viim.core.*
import org.junit.Assert.*
import org.junit.Test

class ScoreCoverageTests {
    private fun sample(ms: Long, speed: Double = 50.0, received: Long = ms) =
        LocationSample(ms, 45.0, -73.0, speed, 5f, 1f, received)
    private fun score(samples: List<LocationSample>, durationMs: Long) =
        ScoreEngine.scores(samples, VehicleType.VOITURE, 0, durationMs, 1.2)

    @Test fun receiptClockCannotInflateSparseGpsCoverage() {
        val samples = (0..10).map { sample(it * 1_000L, received = it * 10_000L) }
        assertEquals(TripScores.unavailable, score(samples, 100_000))
    }
    @Test fun coverageBoundaryAndInvalidSpeedsDoNotCreateFalseScore() {
        val samples = (0..10).map { sample(it * 10_000L) }
        assertNotNull(score(samples.take(9), 100_000).global)
        assertNull(score(samples.take(8), 100_000).global)
        listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0).forEach { speed ->
            assertEquals(TripScores.unavailable, score((0..10).map { sample(it * 10_000L, speed) }, 100_000))
        }
    }
    @Test fun sparseSamplesAndBriefBurstCannotScore() {
        assertEquals(TripScores.unavailable, score(listOf(sample(0, 130.0), sample(300_000, 132.0), sample(600_000, 80.0)), 600_000))
        assertEquals(TripScores.unavailable, score(listOf(sample(0), sample(5_000), sample(300_000), sample(600_000)), 600_000))
    }
    @Test fun spikeAndSustainedOverspeed() {
        val spike = listOf(sample(0, 60.0), sample(5_000, 130.0), sample(6_000, 80.0), sample(16_000, 70.0))
        assertEquals(100, score(spike, 16_000).speed)
        val sustained = listOf(sample(0, 60.0), sample(5_000, 130.0), sample(12_000, 132.0), sample(16_000, 128.0))
        assertTrue(score(sustained, 16_000).speed!! < 100)
    }
    @Test fun partialOverspeedProducesIntermediateScore() {
        val samples = (0..20).map { sample(it * 5_000L, 95.0) } + (1..20).map { sample(100_000L + it * 5_000L, 118.0) }
        assertTrue(score(samples, 200_000).speed!! in 31..99)
    }
    @Test fun dynamicCriteriaAreAvailableForContinuousDriving() {
        val samples = (0..300).map { sample(it * 2_000L, 60.0) }
        val result = ScoreEngine.scores(samples, VehicleType.VOITURE, 0, 600_000, 10.0)
        assertEquals(100, result.speed)
        assertEquals(100, result.fluidity)
        assertEquals(100, result.eco)
        assertEquals(100, result.global)
        assertNull(result.vigilance)
    }
}
