package com.yamstack.viim.parity

import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.location.LiveLocationState
import com.yamstack.viim.location.LocationValidity
import org.junit.Assert.*
import org.junit.Test

class LiveLocationStateTest {
    private fun sample(time: Long, received: Long, speed: Double) = LocationSample(time, 45.0, -73.0, speed, 5f, 1f, received)
    @Test fun delayedGpsIsStoredButNeverPresentedAsLive() {
        val state = LiveLocationState(); val old = sample(0, 300_000, 43.2)
        state.ingest(old); assertEquals(old, state.latestLocation); assertNull(state.currentSpeedKmh(300_000))
    }
    @Test fun unorderedBatchKeepsNewestLivePosition() {
        val state = LiveLocationState(); val fresh = sample(300_000, 300_000, 18.0); val old = sample(0, 300_000, 72.0)
        state.ingest(fresh); state.ingest(old); assertEquals(fresh, state.latestLocation)
        assertEquals(18.0, state.currentSpeedKmh(300_000)!!, .01)
    }
    @Test fun freshnessExpiresAndRejectsFutureMeasurement() {
        assertTrue(LiveLocationState.isFresh(100_000, 100_000)); assertTrue(LiveLocationState.isFresh(100_000, 114_900))
        assertFalse(LiveLocationState.isFresh(100_000, 115_000)); assertFalse(LiveLocationState.isFresh(101_000, 100_000))
        assertFalse(LiveLocationState.isFresh(null, 100_000))
    }
    @Test fun clearRemovesPublishedEvidence() {
        val state = LiveLocationState(); state.ingest(sample(1_000, 1_000, 36.0)); state.clear()
        assertNull(state.latestLocation); assertNull(state.currentSpeedKmh(1_000))
    }
    @Test fun rejectsInvalidAccuracyCoordinatesAndTimestamp() {
        assertTrue(LocationValidity.isUsable(45.0, -73.0, 5f, 100_000, 100_000))
        assertFalse(LocationValidity.isUsable(45.0, -73.0, null, 100_000, 100_000))
        assertFalse(LocationValidity.isUsable(45.0, -73.0, 101f, 100_000, 100_000))
        assertFalse(LocationValidity.isUsable(Double.NaN, -73.0, 5f, 100_000, 100_000))
        assertFalse(LocationValidity.isUsable(45.0, -73.0, 5f, 0, 900_001))
        assertFalse(LocationValidity.isUsable(45.0, -73.0, 5f, 105_001, 100_000))
    }
}
