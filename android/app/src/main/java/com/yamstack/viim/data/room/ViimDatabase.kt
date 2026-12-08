package com.yamstack.viim.data.room

import androidx.room.*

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

@Dao
interface ActiveTripDraftDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun saveDraft(draft: ActiveTripDraftEntity)
    @Insert(onConflict = OnConflictStrategy.ABORT) fun addSample(sample: ActiveTripSampleEntity)
    @Query("SELECT * FROM active_trip_drafts ORDER BY startedAtMs") fun drafts(): List<ActiveTripDraftEntity>
    @Query("SELECT * FROM active_trip_samples WHERE tripId = :tripId ORDER BY timestampMs, createdAtMs") fun samples(tripId: String): List<ActiveTripSampleEntity>
    @Query("DELETE FROM active_trip_drafts WHERE id = :tripId") fun deleteDraft(tripId: String)
}

@Database(entities = [ActiveTripDraftEntity::class, ActiveTripSampleEntity::class], version = 1, exportSchema = false)
abstract class ViimDatabase : RoomDatabase() {
    abstract fun activeTripDraftDao(): ActiveTripDraftDao
}
