package com.yamstack.viim.data.room

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yamstack.viim.core.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ActiveTripJournalTests {
    private lateinit var db: ViimDatabase
    private lateinit var journal: ActiveTripJournal
    @Before fun setup() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ViimDatabase::class.java).allowMainThreadQueries().build(); journal = ActiveTripJournal(db) { 999 } }
    @After fun close() = db.close()
    private fun sample(time: Long, speed: Double) = LocationSample(time, 12.3714, -1.5197, speed, 5f, 1f, altitudeMeters = 320.0, verticalAccuracyMeters = 4.0)
    private fun draft(count: Int = 2, distance: Double = 500.0) = ActiveTripDraftEntity("id", 0, 300_000, 300_000, distance, count, "voiture", 0, "active")
    @Test fun candidateIsPersistedFromFirstSampleAndPromotedWithoutChangingId() {
        val samples = listOf(sample(0, 18.0), sample(300_000, 20.0))
        journal.saveCandidate("id", VehicleType.VOITURE, samples.take(1), 0.0)
        assertEquals("candidate", journal.activeDrafts().single().phase); assertEquals(1, journal.samples("id").size)
        journal.startTrip(draft(), samples)
        assertEquals("id", journal.activeDrafts().single().id); assertEquals("active", journal.activeDrafts().single().phase)
        assertEquals(2, journal.samples("id").size)
    }
    @Test fun journalStoresDraftAndSamplesWithSpeedAndAltitudeAccuracy() {
        journal.startTrip(draft(), listOf(sample(0, 18.0), sample(60_000, 20.0)))
        journal.appendSample(draft(3, 240.0), sample(120_000, 22.0))
        assertEquals(3, journal.activeDrafts().single().sampleCount); assertEquals(240.0, journal.activeDrafts().single().distanceMeters, .001)
        assertEquals(listOf(1f, 1f, 1f), journal.samples("id").map { it.speedAccuracyMetersPerSecond })
        assertEquals(listOf(320.0, 320.0, 320.0), journal.samples("id").map { it.altitudeMeters })
        assertEquals(listOf(4.0, 4.0, 4.0), journal.samples("id").map { it.verticalAccuracyMeters })
        journal.deleteTrip("id"); assertTrue(journal.activeDrafts().isEmpty()); assertTrue(journal.samples("id").isEmpty())
    }
    @Test fun rejectedTerminalOutcomeKeepsSamplesForAuditAndRemovesDraft() {
        val samples = listOf(sample(0, 30.0), sample(9_000, 31.0))
        journal.saveCandidate("id", VehicleType.VOITURE, samples, 55.0)
        journal.finalizeTrip("id", "rejected", "staleCandidate", "recovery", 2)
        assertTrue(journal.activeDrafts().isEmpty()); assertEquals(samples, journal.samples("id"))
        val outcome = journal.captureOutcomes().single()
        assertEquals("id", outcome.tripId); assertEquals("rejected", outcome.status)
        assertEquals("staleCandidate", outcome.reason); assertEquals(2, outcome.sampleCount)
    }
}
