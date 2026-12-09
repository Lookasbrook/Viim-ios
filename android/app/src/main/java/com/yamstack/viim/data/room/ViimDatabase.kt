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

/** Instantané carburant d'un trajet (mêmes champs que l'entité Core Data `Trip`). */
data class TripFuelSnapshot(
    val fuelLitersLowerBound: Double? = null,
    val fuelLitersUpperBound: Double? = null,
    val fuelBaselineLiters: Double? = null,
    val fuelDynamicsMultiplier: Double? = null,
    val fuelDynamicsCoverageRatio: Double? = null,
    val fuelElevationMultiplier: Double? = null,
    val fuelElevationCoverageRatio: Double? = null,
    val fuelUncertaintyRatio: Double? = null,
    val fuelReferenceResolution: String? = null,
    val fuelReferenceApplicationMode: String? = null,
    val fuelFormulaVersion: String? = null,
    val fuelProfileFuelType: String? = null,
    val fuelProfileLitersPer100Km: Double? = null,
    val fuelProfileCityLitersPer100Km: Double? = null,
    val fuelProfileHighwayLitersPer100Km: Double? = null,
    val fuelProfileSource: String? = null,
    val fuelCostMinorUnits: Long? = null,
    val fuelCostLowerBoundMinorUnits: Long? = null,
    val fuelCostUpperBoundMinorUnits: Long? = null,
    val fuelCurrencyCode: String? = null,
    val fuelPricePerLiter: Double? = null,
    val fuelPriceCapturedAtMs: Long? = null,
    val fuelPriceSource: String? = null,
    val fuelPriceSourceIdentifier: String? = null,
    val fuelPriceSourceURL: String? = null,
    val fuelPriceLocality: String? = null,
    val fuelPriceCountryCode: String? = null,
    val fuelPriceRegionCode: String? = null,
    val fuelPriceRequestedLocality: String? = null,
    val fuelPriceGeographyMatchVersion: String? = null,
    val fuelPriceGeographyMatchedAtMs: Long? = null,
    val fuelPriceLocationResolvedAtMs: Long? = null,
    val fuelTripStartCountryCode: String? = null,
    val fuelTripStartRegionCode: String? = null,
    val fuelTripStartLocality: String? = null,
    val fuelTripEndCountryCode: String? = null,
    val fuelTripEndRegionCode: String? = null,
    val fuelTripEndLocality: String? = null
)

@Entity(tableName = "trips", indices = [Index("startedAtMs")])
data class TripEntity(
    @PrimaryKey val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceKm: Double,
    val durationSec: Long,
    val vehicleType: String,
    val role: String,
    val qualityConfidence: String,
    val coverageRatio: Double?,
    val score: Int?,
    val speedScore: Int?,
    val fluidityScore: Int?,
    val vigilanceScore: Int?,
    val ecoScore: Int?,
    val scoreFormulaVersion: String,
    val routeJson: String?,
    val createdAtMs: Long,
    val synced: Boolean,
    val avgSpeedKmh: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val qualityScore: Int = 0,
    val qualityReasons: String = "",
    val activeDurationSec: Int = 0,
    val maxSampleGapSec: Double = 0.0,
    val qualityFormulaVersion: String = "legacy",
    val includedInSummary: Boolean = false,
    val fuelLiters: Double? = null,
    val fuelProfileName: String? = null,
    val gpsAccuracyAvg: Double? = null,
    val gpsAccuracyP95: Double? = null,
    val p95SampleGapSec: Double? = null,
    val validSegmentCount: Long? = null,
    val rejectedSegmentCount: Long? = null,
    val burstCount: Long? = null,
    val stationaryTailSec: Long? = null,
    val motionAgreementRate: Double? = null,
    val isCalibration: Boolean = false,
    @Embedded val fuel: TripFuelSnapshot? = null
)


/** Entité `FuelFillUp` : pleins complets confirmés, servant à la calibration. */
@Entity(tableName = "fuel_fill_ups", indices = [Index("vehicleIdentity")])
data class FuelFillUpEntity(
    @PrimaryKey val id: String,
    val vehicleIdentity: String,
    val vehicleDisplayName: String,
    val fuelType: String,
    val odometerKm: Double,
    val liters: Double,
    val isFullTank: Boolean,
    val occurredAtMs: Long,
    val createdAtMs: Long,
    val synced: Boolean
)

@Dao
interface FuelFillUpDao {
    @Insert fun insert(entity: FuelFillUpEntity)
    @Query("SELECT * FROM fuel_fill_ups WHERE vehicleIdentity = :identity AND isFullTank = 1 ORDER BY occurredAtMs DESC LIMIT :limit")
    fun latest(identity: String, limit: Int): List<FuelFillUpEntity>
    @Query("DELETE FROM fuel_fill_ups WHERE id = :id") fun delete(id: String)
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf(
            "fuelLitersLowerBound REAL",
            "fuelLitersUpperBound REAL",
            "fuelBaselineLiters REAL",
            "fuelDynamicsMultiplier REAL",
            "fuelDynamicsCoverageRatio REAL",
            "fuelElevationMultiplier REAL",
            "fuelElevationCoverageRatio REAL",
            "fuelUncertaintyRatio REAL",
            "fuelReferenceResolution TEXT",
            "fuelReferenceApplicationMode TEXT",
            "fuelFormulaVersion TEXT",
            "fuelProfileFuelType TEXT",
            "fuelProfileLitersPer100Km REAL",
            "fuelProfileCityLitersPer100Km REAL",
            "fuelProfileHighwayLitersPer100Km REAL",
            "fuelProfileSource TEXT",
            "fuelCostMinorUnits INTEGER",
            "fuelCostLowerBoundMinorUnits INTEGER",
            "fuelCostUpperBoundMinorUnits INTEGER",
            "fuelCurrencyCode TEXT",
            "fuelPricePerLiter REAL",
            "fuelPriceCapturedAtMs INTEGER",
            "fuelPriceSource TEXT",
            "fuelPriceSourceIdentifier TEXT",
            "fuelPriceSourceURL TEXT",
            "fuelPriceLocality TEXT",
            "fuelPriceCountryCode TEXT",
            "fuelPriceRegionCode TEXT",
            "fuelPriceRequestedLocality TEXT",
            "fuelPriceGeographyMatchVersion TEXT",
            "fuelPriceGeographyMatchedAtMs INTEGER",
            "fuelPriceLocationResolvedAtMs INTEGER",
            "fuelTripStartCountryCode TEXT",
            "fuelTripStartRegionCode TEXT",
            "fuelTripStartLocality TEXT",
            "fuelTripEndCountryCode TEXT",
            "fuelTripEndRegionCode TEXT",
            "fuelTripEndLocality TEXT",
            "gpsAccuracyAvg REAL",
            "gpsAccuracyP95 REAL",
            "p95SampleGapSec REAL",
            "validSegmentCount INTEGER",
            "rejectedSegmentCount INTEGER",
            "burstCount INTEGER",
            "stationaryTailSec INTEGER",
            "motionAgreementRate REAL",
            "isCalibration INTEGER NOT NULL DEFAULT 0"
        ).forEach { db.execSQL("ALTER TABLE `trips` ADD COLUMN $it") }
        db.execSQL("CREATE TABLE IF NOT EXISTS `fuel_fill_ups` (`id` TEXT NOT NULL, `vehicleIdentity` TEXT NOT NULL, `vehicleDisplayName` TEXT NOT NULL, `fuelType` TEXT NOT NULL, `odometerKm` REAL NOT NULL, `liters` REAL NOT NULL, `isFullTank` INTEGER NOT NULL, `occurredAtMs` INTEGER NOT NULL, `createdAtMs` INTEGER NOT NULL, `synced` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_fuel_fill_ups_vehicleIdentity` ON `fuel_fill_ups` (`vehicleIdentity`)")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf(
            "avgSpeedKmh REAL NOT NULL DEFAULT 0", "maxSpeedKmh REAL NOT NULL DEFAULT 0",
            "qualityScore INTEGER NOT NULL DEFAULT 0", "qualityReasons TEXT NOT NULL DEFAULT ''",
            "activeDurationSec INTEGER NOT NULL DEFAULT 0", "maxSampleGapSec REAL NOT NULL DEFAULT 0",
            "qualityFormulaVersion TEXT NOT NULL DEFAULT 'legacy'", "includedInSummary INTEGER NOT NULL DEFAULT 0",
            "fuelLiters REAL", "fuelProfileName TEXT"
        ).forEach { db.execSQL("ALTER TABLE `trips` ADD COLUMN $it") }
        db.execSQL("CREATE TABLE IF NOT EXISTS `trip_quality_decisions` (`id` TEXT NOT NULL, `tripId` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, `confidence` TEXT NOT NULL, `score` INTEGER NOT NULL, `reasons` TEXT NOT NULL, `vehicleType` TEXT NOT NULL, `sampleCount` INTEGER NOT NULL, `source` TEXT NOT NULL, `acceptedForStorage` INTEGER NOT NULL, `includedInSummary` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_trip_quality_decisions_tripId` ON `trip_quality_decisions` (`tripId`)")
    }
}

/** Équivalent de l'entité Core Data `TripQualityTelemetry` : décision figée à la capture. */
@Entity(tableName = "trip_quality_decisions", indices = [Index("tripId")])
data class TripQualityDecisionEntity(
    @PrimaryKey val id: String,
    val tripId: String,
    val createdAtMs: Long,
    val confidence: String,
    val score: Int,
    val reasons: String,
    val vehicleType: String,
    val sampleCount: Int,
    val source: String,
    val acceptedForStorage: Boolean,
    val includedInSummary: Boolean
)

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `trips` (`id` TEXT NOT NULL, `startedAtMs` INTEGER NOT NULL, `endedAtMs` INTEGER NOT NULL, `distanceKm` REAL NOT NULL, `durationSec` INTEGER NOT NULL, `vehicleType` TEXT NOT NULL, `role` TEXT NOT NULL, `qualityConfidence` TEXT NOT NULL, `coverageRatio` REAL, `score` INTEGER, `speedScore` INTEGER, `fluidityScore` INTEGER, `vigilanceScore` INTEGER, `ecoScore` INTEGER, `scoreFormulaVersion` TEXT NOT NULL, `routeJson` TEXT, `createdAtMs` INTEGER NOT NULL, `synced` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_trips_startedAtMs` ON `trips` (`startedAtMs`)")
    }
}

@Dao
interface TripDao {
    @Update fun update(entity: TripEntity)
    @Insert(onConflict = OnConflictStrategy.ABORT) fun insert(trip: TripEntity)
    @Query("SELECT * FROM trips WHERE id = :id LIMIT 1") fun byId(id: String): TripEntity?
    @Query("SELECT * FROM trips WHERE startedAtMs >= :since ORDER BY startedAtMs DESC") fun since(since: Long): List<TripEntity>
    @Query("SELECT * FROM trips WHERE startedAtMs >= :startMs AND startedAtMs < :endMs ORDER BY startedAtMs DESC") fun between(startMs: Long, endMs: Long): List<TripEntity>
    @Query("SELECT * FROM trips ORDER BY startedAtMs DESC") fun all(): List<TripEntity>
    @Query("SELECT COUNT(*) FROM trips") fun count(): Int
    @Query("UPDATE trips SET role = :role WHERE id = :id") fun updateRole(id: String, role: String): Int
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun addDecision(decision: TripQualityDecisionEntity)
    @Query("SELECT * FROM trip_quality_decisions ORDER BY createdAtMs DESC LIMIT :limit") fun decisions(limit: Int): List<TripQualityDecisionEntity>
    @Query("SELECT * FROM trips WHERE synced = 0 ORDER BY startedAtMs") fun unsynced(): List<TripEntity>
    @Query("UPDATE trips SET synced = 1 WHERE id IN (:ids)") fun markSynced(ids: List<String>)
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

@Database(entities = [ActiveTripDraftEntity::class, ActiveTripSampleEntity::class, TripCaptureOutcomeEntity::class, TripEntity::class, TripQualityDecisionEntity::class, FuelFillUpEntity::class], version = 5, exportSchema = false)
abstract class ViimDatabase : RoomDatabase() {
    abstract fun activeTripDraftDao(): ActiveTripDraftDao
    abstract fun tripDao(): TripDao
    abstract fun fuelFillUpDao(): FuelFillUpDao

    companion object {
        fun open(context: Context): ViimDatabase =
            Room.databaseBuilder(context.applicationContext, ViimDatabase::class.java, "viim.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()
    }
}
