package com.yamstack.viim.trip

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yamstack.viim.core.*
import com.yamstack.viim.data.room.ViimDatabase
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** Portage de `TripManagerTests.swift`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TripManagerTests {
    private lateinit var db: ViimDatabase
    private lateinit var store: TripStore
    private lateinit var manager: TripManager
    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ViimDatabase::class.java).allowMainThreadQueries().build()
        store = TripStore(db); manager = TripManager(store)
    }
    @After fun close() = db.close()

    @Test fun persistedTripIsScoredImmediatelyAndNotLearningBlocked() {
        val start = System.currentTimeMillis() - 600_000
        val trip = CompletedDetectedTrip(UUID.randomUUID().toString(), start, System.currentTimeMillis(), 1_200.0, 5)
        val samples = (0..60).map { i -> sample(12.3714 + i * 0.008 / 60, -1.5197 + i * 0.008 / 60, 6.0, start + i * 10_000L) }
        val outcome = manager.persistCompletedTrip(trip, samples, VehicleType.MOTO)
        val saved = store.fetchTrips().first()
        assertEquals(listOf(trip.id), manager.state.value.todayTrips.map { it.id })
        assertNotNull(saved.score)
        assertEquals(saved.score, manager.state.value.todaySummary.avgScore)
        assertSame(TripPersistenceOutcome.Persisted, outcome)
    }

    @Test fun impossibleGpsJumpIsNotPersistedAndDoesNotIncrementTripCount() {
        val start = System.currentTimeMillis() - 600_000
        val trip = CompletedDetectedTrip(UUID.randomUUID().toString(), start, System.currentTimeMillis(), 12_000.0, 2)
        val outcome = manager.persistCompletedTrip(trip, listOf(sample(12.3714, -1.5197, 12.0, start), sample(12.4714, -1.5197, 12.0, start + 10_000)), VehicleType.MOTO)
        assertTrue(store.fetchTrips().isEmpty())
        assertEquals(0, manager.state.value.todaySummary.includedTripCount)
        assertEquals(0.0, manager.state.value.todaySummary.totalKm, 0.0)
        assertNull(manager.state.value.todaySummary.avgScore)
        assertTrue(outcome is TripPersistenceOutcome.Rejected)
    }

    @Test fun historicalTripIsAvailableInRecentTripsButNotTodayTrips() {
        val start = System.currentTimeMillis() - 2 * 86_400_000L - 600_000
        val trip = CompletedDetectedTrip(UUID.randomUUID().toString(), start, start + 600_000, 1_200.0, 5)
        assertSame(TripPersistenceOutcome.Persisted, manager.persistCompletedTrip(trip, route(start), VehicleType.MOTO))
        assertTrue(manager.state.value.todayTrips.isEmpty())
        assertEquals(listOf(trip.id), manager.state.value.recentTrips.map { it.id })
    }

    @Test fun retryableOutcomeNeverDeletesJournal() {
        assertFalse(TripPersistenceOutcome.FailedRetryable("test").shouldDeleteJournal)
        assertTrue(TripPersistenceOutcome.Persisted.shouldDeleteJournal)
    }

    @Test fun duplicateTripIsNotInsertedTwice() {
        val start = System.currentTimeMillis() - 600_000
        val trip = CompletedDetectedTrip("same", start, start + 600_000, 1_200.0, 5)
        manager.persistCompletedTrip(trip, route(start), VehicleType.MOTO)
        assertSame(TripPersistenceOutcome.Duplicate, manager.persistCompletedTrip(trip, route(start), VehicleType.MOTO))
        assertEquals(1, store.completedTripsCount())
    }

    @Test fun rejectedTripRecordsQualityDecisionExcludedFromSummary() {
        val start = System.currentTimeMillis() - 600_000
        manager.persistCompletedTrip(CompletedDetectedTrip("short", start, start + 20_000, 50.0, 2),
            listOf(sample(12.3714, -1.5197, 12.0, start), sample(12.3715, -1.5197, 12.0, start + 20_000)), VehicleType.MOTO)
        val decision = store.qualityDecisions().single()
        assertFalse(decision.acceptedForStorage); assertFalse(decision.includedInSummary)
    }

    private fun route(start: Long) = listOf(
        sample(12.3714, -1.5197, 0.0, start), sample(12.3734, -1.5177, 6.0, start + 150_000),
        sample(12.3754, -1.5157, 8.0, start + 300_000), sample(12.3774, -1.5137, 10.0, start + 450_000),
        sample(12.3794, -1.5117, 12.0, start + 600_000))
    private fun sample(lat: Double, lon: Double, speedMps: Double, t: Long) = LocationSample(t, lat, lon, speedMps * 3.6, 5f, 1f)
}
