package com.yamstack.viim.trip

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yamstack.viim.core.*
import com.yamstack.viim.data.room.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** Portage de `TripRecorderTests.swift`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TripRecorderTests {
    private lateinit var db: ViimDatabase
    private lateinit var store: TripStore
    private lateinit var manager: TripManager
    private lateinit var journal: ActiveTripJournal
    private var now = System.currentTimeMillis()
    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ViimDatabase::class.java).allowMainThreadQueries().build()
        store = TripStore(db); manager = TripManager(store); journal = ActiveTripJournal(db)
    }
    @After fun close() = db.close()
    private fun recorder() = TripRecorder(journal, manager) { now }

    @Test fun recoverReliableCandidatePersistsAndCleansDraft() {
        val id = UUID.randomUUID().toString()
        journal.saveCandidate(id, VehicleType.MOTO, route(now - 600_000), 1_200.0)
        recorder().recoverActiveTrips()
        assertEquals(id, store.fetchTrips().firstOrNull()?.id)
        assertTrue(journal.activeDrafts().isEmpty())
    }

    @Test fun recoverStaleInsufficientCandidateRejectsAndCleansDraft() {
        journal.saveCandidate(UUID.randomUUID().toString(), VehicleType.MOTO, route(now - 16 * 60_000).take(1), 0.0)
        recorder().recoverActiveTrips()
        assertTrue(store.fetchTrips().isEmpty())
        assertTrue(journal.activeDrafts().isEmpty())
    }

    @Test fun recoverFreshInsufficientCandidateKeepsDraftForLiveCapture() {
        val id = UUID.randomUUID().toString()
        val sample = route(now - 60_000).first()
        journal.saveCandidate(id, VehicleType.MOTO, listOf(sample), 0.0)
        recorder().recoverActiveTrips()
        assertTrue(store.fetchTrips().isEmpty())
        assertEquals(listOf(id), journal.activeDrafts().map { it.id })
        assertEquals(listOf(sample.timestampMs), journal.samples(id).map { it.timestampMs })
    }

    @Test fun recoverActiveTripPersistsFromJournalAndCleansDraft() {
        val start = now - 600_000
        val samples = route(start)
        val id = UUID.randomUUID().toString()
        journal.startTrip(ActiveTripDraftEntity(id, start, start + 600_000, start + 600_000, 1_200.0, samples.size, "moto", start, "active"), samples)
        recorder().recoverActiveTrips()
        val saved = store.fetchTrips().first()
        assertEquals(id, saved.id)
        assertEquals(samples.size, saved.routePoints.size)
        assertEquals(List(samples.size) { 1f }, saved.routePoints.map { it.speedAccuracy })
        assertTrue(journal.activeDrafts().isEmpty())
        assertTrue(journal.samples(id).isEmpty())
        assertEquals(listOf(id), manager.state.value.todayTrips.map { it.id })
    }

    @Test fun recoverStaleActiveTripQuarantinesItAndPreservesRawSamples() {
        now = 1_800_000_000_000
        val start = now - 14 * 3_600_000L
        val samples = route(start)
        val id = UUID.randomUUID().toString()
        journal.startTrip(ActiveTripDraftEntity(id, start, start + 600_000, start + 600_000, 1_200.0, samples.size, "moto", start, "active"), samples)
        recorder().recoverActiveTrips()
        assertTrue(store.fetchTrips().isEmpty())
        assertTrue(journal.activeDrafts().isEmpty())
        assertEquals(samples.size, journal.samples(id).size)
        val outcome = journal.captureOutcomes().first()
        assertEquals("rejected", outcome.status); assertEquals("staleActiveTrip", outcome.reason); assertEquals("recovery", outcome.source)
    }

    @Test fun liveCompletedTripIsPersistedOnceAndJournalCleaned() {
        val start = now - 600_000
        val samples = route(start)
        journal.startTrip(ActiveTripDraftEntity("live", start, start + 600_000, start + 600_000, 1_200.0, samples.size, "moto", start, "active"), samples)
        val recorder = recorder().apply { vehicleType = VehicleType.MOTO }
        val trip = CompletedDetectedTrip("live", start, start + 600_000, 1_200.0, samples.size)
        recorder.persistCompletedTrip(trip); recorder.persistCompletedTrip(trip)
        assertEquals(1, store.completedTripsCount())
        assertEquals("persisted", journal.captureOutcomes().single().status)
    }

    private fun route(start: Long) = listOf(
        sample(12.3714, -1.5197, 0.0, start), sample(12.3734, -1.5177, 18.0, start + 150_000),
        sample(12.3754, -1.5157, 20.0, start + 300_000), sample(12.3774, -1.5137, 22.0, start + 450_000),
        sample(12.3794, -1.5117, 24.0, start + 600_000))
    private fun sample(lat: Double, lon: Double, kmh: Double, t: Long) = LocationSample(t, lat, lon, kmh, 5f, 1f)
}
