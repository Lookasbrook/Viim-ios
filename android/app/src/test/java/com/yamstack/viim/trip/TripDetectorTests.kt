package com.yamstack.viim.trip

import com.yamstack.viim.core.VehicleType
import org.junit.Assert.*
import org.junit.Test

/** Machine d'état de détection (miroir de `LocationService.updateTripDetection`). */
class TripDetectorTests {
    private val completed = mutableListOf<CompletedDetectedTrip>()
    private var nextId = 0
    private fun detector() = TripDetector(null, { completed += it }) { "trip-${nextId++}" }.apply { configure(VehicleType.VOITURE) }
    private fun fix(t: Long, lat: Double, speedMps: Float?) = TripDetector.RawFix(t, t, lat, -1.5197, 5f, speedMps, 1f)

    @Test fun drivingThenStoppingFiveMinutesEndsTripAtLastMovingSample() {
        val d = detector()
        var lat = 12.3714
        for (i in 0..30) { d.ingest(fix(i * 10_000L, lat, 10f)); lat += 0.0009 }
        assertEquals(TripPhase.ACTIVE, d.phase)
        val lastMoving = 300_000L
        for (i in 1..32) d.ingest(fix(lastMoving + i * 10_000L, lat, 0f))
        assertEquals(1, completed.size)
        assertEquals(lastMoving, completed.single().endedAtMs)
        assertEquals("trip-0", completed.single().id)
        assertEquals(TripPhase.IDLE, d.phase)
    }

    @Test fun slowSamplesAloneNeverStartCandidate() {
        val d = detector()
        repeat(10) { d.ingest(fix(it * 10_000L, 12.3714, 1f)) }
        assertEquals(TripPhase.IDLE, d.phase); assertTrue(completed.isEmpty())
    }

    @Test fun isolatedSlowSampleDoesNotEraseCandidate() {
        val d = detector()
        d.ingest(fix(0, 12.3714, 10f))
        d.ingest(fix(2_000, 12.37145, 0f))
        assertEquals(TripPhase.STARTING, d.phase)
    }

    @Test fun candidateRejectedAfterWindowWithoutEnoughDistance() {
        val d = detector()
        d.ingest(fix(0, 12.3714, 10f))
        d.ingest(fix(16 * 60_000L, 12.3714, 10f))
        assertEquals(TripPhase.STARTING, d.phase) // nouvelle tentative ouverte par le point rapide
        assertTrue(completed.isEmpty())
    }

    @Test fun longGapFinalizesTripBeforeIngestingNextSample() {
        val d = detector()
        var lat = 12.3714
        for (i in 0..12) { d.ingest(fix(i * 10_000L, lat, 10f)); lat += 0.0009 }
        assertEquals(TripPhase.ACTIVE, d.phase)
        d.ingest(fix(120_000L + 31 * 60_000L, lat + 0.5, 10f))
        assertEquals(1, completed.size); assertEquals(120_000L, completed.single().endedAtMs)
    }

    @Test fun inactivityFailsafeFinalizesAfterFiveMinutes() {
        val d = detector()
        var lat = 12.3714
        for (i in 0..12) { d.ingest(fix(i * 10_000L, lat, 10f)); lat += 0.0009 }
        d.finishInactiveTripIfNeeded(120_000L + 299_000L); assertTrue(completed.isEmpty())
        d.finishInactiveTripIfNeeded(120_000L + 300_000L); assertEquals(1, completed.size)
    }

    @Test fun reportedSpeedUsedOnlyWhenAccurate() {
        val good = TripDetector.RawFix(0, 0, 12.0, -1.0, 5f, 10f, 1f)
        assertEquals(36.0, TripDetector.resolvedSpeedKmh(good, null, VehicleType.VOITURE), 1e-9)
        val inaccurate = good.copy(speedAccuracyMps = 5f)
        assertEquals(0.0, TripDetector.resolvedSpeedKmh(inaccurate, null, VehicleType.VOITURE), 0.0)
        val impossible = good.copy(reportedSpeedMps = 100f)
        assertEquals(0.0, TripDetector.resolvedSpeedKmh(impossible, null, VehicleType.VELO), 0.0)
    }

    @Test fun derivedSpeedRequiresDisplacementBeyondUncertainty() {
        val prev = TripDetector.RawFix(0, 0, 12.0, -1.0, 5f, null, null)
        val near = prev.copy(timestampMs = 10_000, latitude = 12.00005)
        assertEquals(0.0, TripDetector.resolvedSpeedKmh(near, prev, VehicleType.VOITURE), 0.0)
        val far = prev.copy(timestampMs = 10_000, latitude = 12.001)
        assertEquals(40.0, TripDetector.resolvedSpeedKmh(far, prev, VehicleType.VOITURE), 0.5)
        val tooSoon = far.copy(timestampMs = 1_000)
        assertEquals(0.0, TripDetector.resolvedSpeedKmh(tooSoon, prev, VehicleType.VOITURE), 0.0)
    }
}
