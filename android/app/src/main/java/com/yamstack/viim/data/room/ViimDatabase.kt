package com.yamstack.viim.data.room

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Draft and raw sample records are separate so a capture can be recovered after interruption. */
@Entity(tableName = "active_trip_drafts")
data class ActiveTripDraftEntity(
    @PrimaryKey val id: String,
    val startedAtMs: Long,
    val lastUpdatedAtMs: Long,
    val lastMovingAtMs: Long,
    val distanceMeters: Double,
    val sampleCount: Int,
    val vehicleType: String,
    val createdAtMs: Long,
    val phase: String
)

@Entity(tableName = "active_trip_samples", indices = [Index("tripId")])
data class ActiveTripSampleEntity(
    @PrimaryKey val id: String,
    val tripId: String,
    val timestampMs: Long,
    val receivedAtMs: Long,
    val latitude: Double,
    val longitude: Double,
    val speedKmh: Double,
    val horizontalAccuracyMeters: Double,
    val speedAccuracyMetersPerSecond: Double?,
    val altitudeMeters: Double?,
    val verticalAccuracyMeters: Double,
    val createdAtMs: Long
)

@Entity(tableName = "trip_capture_outcomes", indices = [Index("tripId")])
data class TripCaptureOutcomeEntity(
    @PrimaryKey val id: String,
    val tripId: String,
    val createdAtMs: Long,
    val status: String,
    val reason: String,
    val source: String,
    val sampleCount: Int
)

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `trip_capture_outcomes` (`id` TEXT NOT NULL, `tripId` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, `status` TEXT NOT NULL, `reason` TEXT NOT NULL, `source` TEXT NOT NULL, `sampleCount` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_trip_capture_outcomes_tripId` ON `trip_capture_outcomes` (`tripId`)")
    }
}

@Dao
interface ActiveTripDraftDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun saveDraft(draft: ActiveTripDraftEntity)
    @Insert(onConflict = OnConflictStrategy.ABORT) fun addSample(sample: ActiveTripSampleEntity)
    @Query("SELECT * FROM active_trip_drafts ORDER BY startedAtMs") fun drafts(): List<ActiveTripDraftEntity>
    @Query("SELECT * FROM active_trip_drafts WHERE id = :tripId LIMIT 1") fun draft(tripId: String): ActiveTripDraftEntity?
    @Query("SELECT * FROM active_trip_samples WHERE tripId = :tripId ORDER BY timestampMs, createdAtMs") fun samples(tripId: String): List<ActiveTripSampleEntity>
    @Query("DELETE FROM active_trip_drafts WHERE id = :tripId") fun deleteDraft(tripId: String)
    @Query("DELETE FROM active_trip_samples WHERE tripId = :tripId") fun deleteSamples(tripId: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun addOutcome(outcome: TripCaptureOutcomeEntity)
    @Query("SELECT * FROM trip_capture_outcomes WHERE tripId = :tripId") fun outcomes(tripId: String): List<TripCaptureOutcomeEntity>
    @Query("SELECT * FROM trip_capture_outcomes ORDER BY createdAtMs DESC") fun allOutcomes(): List<TripCaptureOutcomeEntity>
}

@Database(entities = [ActiveTripDraftEntity::class, ActiveTripSampleEntity::class, TripCaptureOutcomeEntity::class], version = 2, exportSchema = false)
abstract class ViimDatabase : RoomDatabase() {
    abstract fun activeTripDraftDao(): ActiveTripDraftDao

    companion object {
        fun open(context: Context): ViimDatabase =
            Room.databaseBuilder(context.applicationContext, ViimDatabase::class.java, "viim.db")
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
