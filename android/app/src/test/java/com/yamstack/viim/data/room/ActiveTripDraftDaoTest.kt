package com.yamstack.viim.data.room

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ActiveTripDraftDaoTest {
    private lateinit var db: ViimDatabase
    @Before fun setup() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ViimDatabase::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }
    @Test fun draftsAndSamplesRoundTripWithEvidence() {
        val dao = db.activeTripDraftDao()
        val draft = ActiveTripDraftEntity("draft", 1, 2, 2, 100.0, 1, "voiture", 1, "candidate")
        val sample = ActiveTripSampleEntity("point", "draft", 1, 2, 12.3, -1.5, 50.0, 5.0, 1.0, 300.0, 3.0, 2)
        dao.saveDraft(draft)
        dao.addSample(sample)
        assertEquals(listOf(draft), dao.drafts())
        assertEquals(listOf(sample), dao.samples("draft"))
        dao.deleteDraft("draft")
        assertTrue(dao.drafts().isEmpty())
        assertEquals(listOf(sample), dao.samples("draft"))
    }
    @Test fun migrationFromVersionOnePreservesDraftAndSample() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-test.db"
        context.deleteDatabase(name)
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
            old.execSQL("CREATE TABLE IF NOT EXISTS `active_trip_drafts` (`id` TEXT NOT NULL, `startedAtMs` INTEGER NOT NULL, `lastUpdatedAtMs` INTEGER NOT NULL, `lastMovingAtMs` INTEGER NOT NULL, `distanceMeters` REAL NOT NULL, `sampleCount` INTEGER NOT NULL, `vehicleType` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, `phase` TEXT NOT NULL, PRIMARY KEY(`id`))")
            old.execSQL("CREATE TABLE IF NOT EXISTS `active_trip_samples` (`id` TEXT NOT NULL, `tripId` TEXT NOT NULL, `timestampMs` INTEGER NOT NULL, `receivedAtMs` INTEGER NOT NULL, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `speedKmh` REAL NOT NULL, `horizontalAccuracyMeters` REAL NOT NULL, `speedAccuracyMetersPerSecond` REAL, `altitudeMeters` REAL, `verticalAccuracyMeters` REAL NOT NULL, `createdAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            old.execSQL("CREATE INDEX IF NOT EXISTS `index_active_trip_samples_tripId` ON `active_trip_samples` (`tripId`)")
            old.execSQL("INSERT INTO active_trip_drafts VALUES ('draft', 1, 2, 2, 100.0, 1, 'voiture', 1, 'candidate')")
            old.execSQL("INSERT INTO active_trip_samples VALUES ('point', 'draft', 1, 2, 12.3, -1.5, 50.0, 5.0, 1.0, 300.0, 3.0, 2)")
            old.version = 1
        }
        val migrated = Room.databaseBuilder(context, ViimDatabase::class.java, name).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).allowMainThreadQueries().build()
        try {
            val dao = migrated.activeTripDraftDao()
            assertEquals("draft", dao.drafts().single().id)
            assertEquals(300.0, dao.samples("draft").single().altitudeMeters!!, .001)
            val outcome = TripCaptureOutcomeEntity("result", "draft", 3, "rejected", "gps", "recovery", 1)
            dao.addOutcome(outcome)
            assertEquals(listOf(outcome), dao.outcomes("draft"))
            assertEquals(0, migrated.tripDao().count())
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }
    @Test fun insufficientCoverageHidesScoreWithoutChangingStoredRecord() {
        val trip = TripEntity("trip", 0, 100_000, 1.2, 100, "voiture", "conducteur", "partial", .79, 92, 90, 94, null, 92, "score-speed-fluidity-eco-v6-coverage", null, 100_000, false)
        db.tripDao().insert(trip)
        val stored = db.tripDao().byId("trip")!!
        assertTrue(TripScoreVisibility.scores(stored).all { it == null })
        assertEquals(92, db.tripDao().byId("trip")!!.score)
    }
}
