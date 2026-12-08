package com.yamstack.viim.trip

import com.yamstack.viim.core.*
import com.yamstack.viim.data.room.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/** Miroir de `TripRoutePoint` (TripStore.swift), sérialisé dans `trips.routeJson`. */
@Serializable
data class TripRoutePoint(
    val timestampMs: Long,
    val receivedAtMs: Long,
    val latitude: Double,
    val longitude: Double,
    val speedKmh: Double,
    val horizontalAccuracy: Float,
    val speedAccuracy: Float? = null,
    val altitudeMeters: Double? = null,
    val verticalAccuracy: Double = -1.0
) {
    fun toSample() = LocationSample(timestampMs, latitude, longitude, speedKmh, horizontalAccuracy, speedAccuracy, receivedAtMs, altitudeMeters, verticalAccuracy)
    companion object {
        fun from(s: LocationSample) = TripRoutePoint(s.timestampMs, s.receivedAtMs, s.latitude, s.longitude, s.speedKmh,
            s.horizontalAccuracyMeters, s.speedAccuracyMetersPerSecond, s.altitudeMeters, s.verticalAccuracyMeters)
    }
}

/** Vue d'affichage d'un trajet stocké. Les scores sont déjà filtrés par `TripScoreVisibility`. */
data class StoredTrip(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val distanceKm: Double,
    val durationSec: Long,
    val avgSpeedKmh: Double,
    val maxSpeedKmh: Double,
    val vehicleType: VehicleType,
    val confidence: QualityConfidence,
    val qualityScore: Int,
    val coverageRatio: Double?,
    val score: Int?, val speedScore: Int?, val fluidityScore: Int?, val ecoScore: Int?,
    val routePoints: List<TripRoutePoint>,
    val includedInSummary: Boolean,
    val fuelLiters: Double?,
    val synced: Boolean
) {
    /** Miroir de `TripRecord.isTrustedForDisplay`. */
    val isTrustedForDisplay get() = confidence == QualityConfidence.RELIABLE || confidence == QualityConfidence.PARTIAL
}

/** Miroir de `DrivingSummary` (champs effectivement affichés ; coût carburant exclu tant que non prouvé). */
data class DrivingSummary(
    val candidateTripCount: Int,
    val includedTripCount: Int,
    val totalKm: Double,
    val totalDurationSec: Long,
    val avgScore: Int?, val avgSpeedScore: Int?, val avgFluidityScore: Int?, val avgEcoScore: Int?,
    val scoreEligibleTripCount: Int,
    val fuelLiters: Double?,
    val pendingSyncCount: Int
) {
    val excludedTripCount get() = candidateTripCount - includedTripCount
    val scoreCoverageRatio: Double? get() = if (includedTripCount > 0) (scoreEligibleTripCount.toDouble() / includedTripCount).coerceIn(0.0, 1.0) else null
    companion object {
        const val aggregationFormulaVersion = "summary-v2"
        val empty = DrivingSummary(0, 0, 0.0, 0, null, null, null, null, 0, null, 0)
    }
}

/**
 * Portage de `TripStore.swift` sur Room. La décision d'inclusion dans les résumés est
 * figée à la capture (`includedInSummary`) : un profil dégradé plus tard ne réécrit jamais
 * l'historique. Les scores bruts restent stockés ; la lecture masque ceux à couverture
 * insuffisante.
 */
class TripStore(private val db: ViimDatabase, private val now: () -> Long = System::currentTimeMillis) {
    private val dao get() = db.tripDao()
    private val json = Json { ignoreUnknownKeys = true }

    fun tripExists(id: String) = dao.byId(id) != null
    fun completedTripsCount() = dao.count()

    fun recordQualityDecision(tripId: String, quality: QualityAssessment, vehicle: VehicleType, sampleCount: Int, source: String, accepted: Boolean) {
        dao.addDecision(TripQualityDecisionEntity(UUID.randomUUID().toString(), tripId, now(), quality.confidence.storageValue,
            quality.score, quality.reasons.joinToString(",") { it.name }, vehicle.storageValue, sampleCount, source, accepted,
            accepted && isReliableEnoughForSummary(quality.confidence, quality.score)))
    }

    fun qualityDecisions(limit: Int = 50) = dao.decisions(limit)

    fun insertCompletedTrip(trip: CompletedDetectedTrip, samples: List<LocationSample>, vehicle: VehicleType, role: TripRole,
                            quality: QualityAssessment, scores: TripScores, fuelLiters: Double?, fuelProfileName: String?) {
        if (tripExists(trip.id)) return
        val distanceKm = quality.distanceMeters / 1000
        val durationSec = max(0L, (trip.durationMs / 1000.0).roundToInt().toLong())
        val avg = if (durationSec > 0) distanceKm / (durationSec / 3600.0) else 0.0
        val included = isReliableEnoughForSummary(quality.confidence, quality.score)
        db.runInTransaction {
            dao.insert(TripEntity(trip.id, trip.startedAtMs, trip.endedAtMs, distanceKm, durationSec, vehicle.storageValue,
                role.storageValue, quality.confidence.storageValue, quality.coverageRatio, scores.global, scores.speed,
                scores.fluidity, scores.vigilance, scores.eco, ScoreEngine.version,
                json.encodeToString(samples.map(TripRoutePoint::from)), now(), false,
                avg, maxSpeedForStorage(samples, vehicle), quality.score, quality.reasons.joinToString(",") { it.name },
                quality.activeDurationSec, quality.maxGapSec, TripQualityV4.formulaVersion, included, fuelLiters, fuelProfileName))
            dao.addDecision(TripQualityDecisionEntity(UUID.randomUUID().toString(), trip.id, now(), quality.confidence.storageValue,
                quality.score, quality.reasons.joinToString(",") { it.name }, vehicle.storageValue, samples.size, "live", true, included))
        }
    }

    fun fetchTrips(sinceMs: Long? = null): List<StoredTrip> = (if (sinceMs == null) dao.all() else dao.since(sinceMs)).map(::record)
    fun fetchSummary(sinceMs: Long? = null): DrivingSummary = summary(fetchTrips(sinceMs))
    fun unsyncedTrips(): List<StoredTrip> = dao.unsynced().map(::record)
    fun markSynced(ids: List<String>) { if (ids.isNotEmpty()) dao.markSynced(ids) }

    private fun record(e: TripEntity): StoredTrip {
        val visible = TripScoreVisibility.scores(e)
        val points = e.routeJson?.let { runCatching { json.decodeFromString<List<TripRoutePoint>>(it) }.getOrNull() }.orEmpty()
        return StoredTrip(e.id, e.startedAtMs, e.endedAtMs, e.distanceKm, e.durationSec, e.avgSpeedKmh, e.maxSpeedKmh,
            VehicleType.entries.firstOrNull { it.storageValue == e.vehicleType } ?: VehicleType.MOTO,
            QualityConfidence.fromStorage(e.qualityConfidence), e.qualityScore, e.coverageRatio,
            visible[0], visible[1], visible[2], visible[4], points, e.includedInSummary, e.fuelLiters, e.synced)
    }

    companion object {
        const val baselineMinimumSummaryQualityScore = 65

        /** Miroir de `TripQualityReport.isReliableEnoughForSummary` avec le profil `insufficientData`. */
        fun isReliableEnoughForSummary(confidence: QualityConfidence, score: Int) = when (confidence) {
            QualityConfidence.RELIABLE, QualityConfidence.PARTIAL -> score >= baselineMinimumSummaryQualityScore
            else -> false
        }

        /** Portage de `TripStore.summary(from:)`. */
        fun summary(trips: List<StoredTrip>): DrivingSummary {
            val included = trips.filter { it.includedInSummary }
            fun avg(values: List<Int>) = if (values.isEmpty()) null else (values.sum().toDouble() / values.size).roundToInt()
            val fuel = included.mapNotNull { it.fuelLiters }
            return DrivingSummary(trips.size, included.size, included.sumOf { it.distanceKm }, included.sumOf { it.durationSec },
                avg(included.mapNotNull { it.score }), avg(included.mapNotNull { it.speedScore }),
                avg(included.mapNotNull { it.fluidityScore }), avg(included.mapNotNull { it.ecoScore }),
                included.count { it.score != null }, if (fuel.isEmpty()) null else fuel.sum(), included.count { !it.synced })
        }

        /** Portage de `maxSpeedForStorage` : vitesse fiable, sinon valeur d'affichage héritée. */
        fun maxSpeedForStorage(samples: List<LocationSample>, vehicle: VehicleType): Double {
            val limit = vehicle.maximumReasonableSpeedKmh
            val reliable = samples.filter {
                it.speedKmh.isFinite() && it.speedKmh in 0.0..limit && it.horizontalAccuracyMeters in 0f..50f &&
                    it.speedAccuracyMetersPerSecond != null && it.speedAccuracyMetersPerSecond in 0f..3f
            }.maxOfOrNull { it.speedKmh }
            if (reliable != null) return reliable
            return samples.filter { it.horizontalAccuracyMeters in 0f..50f && it.speedKmh.isFinite() && it.speedKmh in 0.0..limit }
                .maxOfOrNull { it.speedKmh } ?: 0.0
        }
    }
}

val QualityConfidence.storageValue: String get() = when (this) {
    QualityConfidence.RELIABLE -> "reliable"; QualityConfidence.PARTIAL -> "partial"
    QualityConfidence.NEEDS_REVIEW -> "needsReview"; QualityConfidence.REJECTED -> "rejected"
}

fun QualityConfidence.Companion.fromStorage(value: String) = when (value) {
    "reliable" -> QualityConfidence.RELIABLE; "partial" -> QualityConfidence.PARTIAL
    "rejected" -> QualityConfidence.REJECTED; else -> QualityConfidence.NEEDS_REVIEW
}
