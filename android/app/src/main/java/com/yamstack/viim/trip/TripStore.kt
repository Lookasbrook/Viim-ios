package com.yamstack.viim.trip

import com.yamstack.viim.core.*
import com.yamstack.viim.data.room.*
import com.yamstack.viim.fuel.*
import com.yamstack.viim.sensors.DrivingDynamicsAnalyzer
import com.yamstack.viim.sensors.ElevationProfileAnalyzer
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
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
    val synced: Boolean,
    val fuelProfileName: String? = null,
    val fuel: TripFuelSnapshot? = null,
    val gpsAccuracyAvg: Double? = null,
    val gpsAccuracyP95: Double? = null,
    val maxSampleGapSec: Double? = null,
    val p95SampleGapSec: Double? = null,
    val validSegmentCount: Int? = null,
    val rejectedSegmentCount: Int? = null,
    val qualityFormulaVersion: String? = null,
    val scoreFormulaVersion: String? = null,
    val role: TripRole = TripRole.CONDUCTEUR
) {
    val fuelCurrency get() = fuel?.fuelCurrencyCode?.let(SupportedCurrency::fromCode)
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
    val pendingSyncCount: Int,
    val fuelLitersLowerBound: Double? = null,
    val fuelLitersUpperBound: Double? = null,
    val fuelCostMinorUnits: Long? = null,
    val fuelCostLowerBoundMinorUnits: Long? = null,
    val fuelCostUpperBoundMinorUnits: Long? = null,
    val fuelCurrency: SupportedCurrency? = null,
    val fuelEligibleTripCount: Int = 0,
    val fuelCostEligibleTripCount: Int = 0,
    val completeScoreTripCount: Int = 0,
    val fuelEligibleKm: Double = 0.0,
    val fuelCostEligibleKm: Double = 0.0,
    val nightDurationSec: Int = 0,
    val nightTripCount: Int = 0
) {
    val fuelCoverageRatio: Double? get() = if (includedTripCount > 0) (fuelEligibleTripCount.toDouble() / includedTripCount).coerceIn(0.0, 1.0) else null
    val fuelCostCoverageRatio: Double? get() = if (includedTripCount > 0) (fuelCostEligibleTripCount.toDouble() / includedTripCount).coerceIn(0.0, 1.0) else null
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
                            quality: QualityAssessment, scores: TripScores, fuelProfile: VehicleFuelProfile? = null,
                            fuelSettings: FuelSettings? = null) {
        if (tripExists(trip.id)) return
        val distanceKm = quality.distanceMeters / 1000
        val durationSec = max(0L, (trip.durationMs / 1000.0).roundToInt().toLong())
        val avg = if (durationSec > 0) distanceKm / (durationSec / 3600.0) else 0.0
        val included = isReliableEnoughForSummary(quality.confidence, quality.score)
        val resolved = fuelProfile?.takeIf { it.vehicleType == vehicle } ?: defaultFuelProfile(vehicle)
        val estimate = VehicleFuelCatalog.estimateConsumption(distanceKm, resolved,
            DrivingDynamicsAnalyzer.dynamics(samples, vehicle, distanceKm), trip.durationMs / 1000.0,
            ElevationProfileAnalyzer.profile(samples, distanceKm))
        val snapshot = estimate?.let { fuelSnapshot(it, resolved, fuelSettings, vehicle, trip.endedAtMs) }
        db.runInTransaction {
            dao.insert(TripEntity(trip.id, trip.startedAtMs, trip.endedAtMs, distanceKm, durationSec, vehicle.storageValue,
                role.storageValue, quality.confidence.storageValue, quality.coverageRatio, scores.global, scores.speed,
                scores.fluidity, scores.vigilance, scores.eco, ScoreEngine.version,
                json.encodeToString(samples.map(TripRoutePoint::from)), now(), false,
                avg, maxSpeedForStorage(samples, vehicle), quality.score, quality.reasons.joinToString(",") { it.name },
                quality.activeDurationSec, quality.maxGapSec, TripQualityV4.formulaVersion, included, estimate?.liters,
                if (estimate != null) resolved?.canonicalName else null,
                gpsAccuracyAvg = quality.gpsAccuracyAvg, gpsAccuracyP95 = quality.gpsAccuracyP95, p95SampleGapSec = quality.p95GapSec,
                validSegmentCount = quality.validSegments.toLong(), rejectedSegmentCount = quality.rejectedSegments.toLong(),
                burstCount = quality.burstCount.toLong(), stationaryTailSec = quality.stationaryTailSec.toLong(), fuel = snapshot))
            dao.addDecision(TripQualityDecisionEntity(UUID.randomUUID().toString(), trip.id, now(), quality.confidence.storageValue,
                quality.score, quality.reasons.joinToString(",") { it.name }, vehicle.storageValue, samples.size, "live", true, included))
        }
    }

    /** Portage de `applyVerifiedOfficialFuelCost` : n'écrit qu'un coût absent, avec sa preuve géographique. */
    fun applyVerifiedOfficialFuelCost(tripID: String, settings: FuelSettings, match: VerifiedFuelPriceGeographyMatch): Boolean {
        if (settings.priceSource != FuelPriceSource.OFFICIAL_PUBLIC_DATA || !settings.canSnapshotCost || !match.matches(tripID, settings)) return false
        var applied = false
        db.runInTransaction {
            val e = dao.byId(tripID) ?: return@runInTransaction
            val f = e.fuel ?: TripFuelSnapshot()
            val liters = e.fuelLiters ?: return@runInTransaction
            if (f.fuelCostMinorUnits != null || !settings.canSnapshotCost(e.endedAtMs) ||
                match.matchedAtMs - e.endedAtMs < -FuelSettings.MAXIMUM_FUTURE_CLOCK_SKEW_MS ||
                settings.fuelType == null || f.fuelProfileFuelType != settings.fuelType) return@runInTransaction
            val cost = settings.costMinorUnits(liters) ?: return@runInTransaction
            dao.update(e.copy(synced = false, fuel = f.copy(fuelCostMinorUnits = cost.toLong(),
                fuelCostLowerBoundMinorUnits = settings.costMinorUnits(f.fuelLitersLowerBound)?.toLong(),
                fuelCostUpperBoundMinorUnits = settings.costMinorUnits(f.fuelLitersUpperBound)?.toLong(),
                fuelCurrencyCode = settings.currency, fuelPricePerLiter = settings.pricePerLiter, fuelPriceCapturedAtMs = settings.capturedAtMs,
                fuelPriceSource = settings.source, fuelPriceSourceIdentifier = settings.sourceIdentifier, fuelPriceSourceURL = settings.sourceURL,
                fuelPriceLocality = settings.locality, fuelPriceCountryCode = match.priceCountryCode, fuelPriceRegionCode = match.priceRegionCode,
                fuelPriceRequestedLocality = match.priceRequestedLocality, fuelPriceLocationResolvedAtMs = match.priceLocationResolvedAtMs,
                fuelPriceGeographyMatchVersion = match.version, fuelPriceGeographyMatchedAtMs = match.matchedAtMs,
                fuelTripStartCountryCode = match.start.countryCode, fuelTripStartRegionCode = match.start.regionCode, fuelTripStartLocality = match.start.locality,
                fuelTripEndCountryCode = match.end.countryCode, fuelTripEndRegionCode = match.end.regionCode, fuelTripEndLocality = match.end.locality)))
            applied = true
        }
        return applied
    }

    fun fetchTrips(sinceMs: Long? = null): List<StoredTrip> = (if (sinceMs == null) dao.all() else dao.since(sinceMs)).map(::record)
    fun fetchTripsBetween(startMs: Long, endMs: Long): List<StoredTrip> = dao.between(startMs, endMs).map(::record)
    fun fetchSummary(sinceMs: Long? = null, zoneId: ZoneId = ZoneId.systemDefault()): DrivingSummary = summary(fetchTrips(sinceMs), zoneId)
    fun summaryBetween(startMs: Long, endMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): DrivingSummary = summary(fetchTripsBetween(startMs, endMs), zoneId)
    fun updateTripRole(tripId: String, role: TripRole): Boolean = dao.updateRole(tripId, role.storageValue) > 0
    fun unsyncedTrips(): List<StoredTrip> = dao.unsynced().map(::record)
    fun markSynced(ids: List<String>) { if (ids.isNotEmpty()) dao.markSynced(ids) }

    private fun record(e: TripEntity): StoredTrip {
        val visible = TripScoreVisibility.scores(e)
        val points = e.routeJson?.let { runCatching { json.decodeFromString<List<TripRoutePoint>>(it) }.getOrNull() }.orEmpty()
        return StoredTrip(e.id, e.startedAtMs, e.endedAtMs, e.distanceKm, e.durationSec, e.avgSpeedKmh, e.maxSpeedKmh,
            VehicleType.entries.firstOrNull { it.storageValue == e.vehicleType } ?: VehicleType.MOTO,
            QualityConfidence.fromStorage(e.qualityConfidence), e.qualityScore, e.coverageRatio,
            visible[0], visible[1], visible[2], visible[4], points, e.includedInSummary, e.fuelLiters, e.synced,
            e.fuelProfileName, e.fuel, e.gpsAccuracyAvg, e.gpsAccuracyP95, e.maxSampleGapSec, e.p95SampleGapSec,
            e.validSegmentCount?.toInt(), e.rejectedSegmentCount?.toInt(), e.qualityFormulaVersion, e.scoreFormulaVersion,
            TripRole.fromStorage(e.role) ?: TripRole.CONDUCTEUR)
    }

    companion object {
        const val baselineMinimumSummaryQualityScore = 65

        /** Miroir de `TripQualityReport.isReliableEnoughForSummary` avec le profil `insufficientData`. */
        fun isReliableEnoughForSummary(confidence: QualityConfidence, score: Int) = when (confidence) {
            QualityConfidence.RELIABLE, QualityConfidence.PARTIAL -> score >= baselineMinimumSummaryQualityScore
            else -> false
        }

        internal fun nightOverlapSeconds(startMs: Long, endMs: Long, durationSec: Long, zoneId: ZoneId): Int {
            if (durationSec <= 0L) return 0
            if (endMs <= startMs) {
                val h = Instant.ofEpochMilli(startMs).atZone(zoneId).hour
                return if (h >= 19 || h < 6) durationSec.toInt() else 0
            }
            val startZdt = Instant.ofEpochMilli(startMs).atZone(zoneId)
            val endZdt = Instant.ofEpochMilli(endMs).atZone(zoneId)
            var day = startZdt.toLocalDate().minusDays(1)
            val endDate = endZdt.toLocalDate().plusDays(1)
            var nightOverlapMs = 0L
            while (!day.isAfter(endDate)) {
                val eveningStart = day.atTime(19, 0).atZone(zoneId).toInstant().toEpochMilli()
                val morningEnd = day.plusDays(1).atTime(6, 0).atZone(zoneId).toInstant().toEpochMilli()
                val lo = maxOf(startMs, eveningStart)
                val hi = minOf(endMs, morningEnd)
                if (hi > lo) nightOverlapMs += (hi - lo)
                day = day.plusDays(1)
            }
            val spanMs = (endMs - startMs).coerceAtLeast(1L)
            val ratio = (nightOverlapMs.toDouble() / spanMs).coerceIn(0.0, 1.0)
            return (ratio * durationSec).roundToInt().coerceIn(0, durationSec.toInt())
        }

        /**
         * Portage de `TripStore.summary(from:)` : coûts additionnés seulement dans une devise unique.
         * Les trajets marqués `PASSAGER_TRANSPORT` sont exclus des notes et du carburant/coût,
         * tout en conservant le total des kilomètres et du nombre de trajets.
         */
        fun summary(trips: List<StoredTrip>, zoneId: ZoneId = ZoneId.systemDefault()): DrivingSummary {
            val included = trips.filter { it.includedInSummary }
            val driverIncluded = included.filter { it.role != TripRole.PASSAGER_TRANSPORT }
            fun avg(values: List<Int>) = if (values.isEmpty()) null else (values.sum().toDouble() / values.size).roundToInt()
            val fuelTrips = driverIncluded.filter { it.fuelLiters != null }
            val lower = fuelTrips.mapNotNull { it.fuel?.fuelLitersLowerBound }; val upper = fuelTrips.mapNotNull { it.fuel?.fuelLitersUpperBound }
            data class CostEntry(val minor: Long, val fuel: TripFuelSnapshot?, val currency: SupportedCurrency, val km: Double)
            val costs = driverIncluded.mapNotNull { t ->
                val a = t.fuel?.fuelCostMinorUnits; val c = t.fuelCurrency
                if (a != null && c != null) CostEntry(a, t.fuel, c, t.distanceKm) else null
            }
            val currency = costs.map { it.currency }.toSet().singleOrNull()
            val lowerCosts = costs.mapNotNull { it.fuel?.fuelCostLowerBoundMinorUnits }; val upperCosts = costs.mapNotNull { it.fuel?.fuelCostUpperBoundMinorUnits }
            val nightDurations = included.map { nightOverlapSeconds(it.startMs, it.endMs, it.durationSec, zoneId) }
            return DrivingSummary(
                trips.size, included.size, included.sumOf { it.distanceKm }, included.sumOf { it.durationSec },
                avg(driverIncluded.mapNotNull { it.score }), avg(driverIncluded.mapNotNull { it.speedScore }),
                avg(driverIncluded.mapNotNull { it.fluidityScore }), avg(driverIncluded.mapNotNull { it.ecoScore }),
                driverIncluded.count { it.score != null }, if (fuelTrips.isEmpty()) null else fuelTrips.sumOf { it.fuelLiters!! },
                included.count { !it.synced },
                fuelLitersLowerBound = if (fuelTrips.isNotEmpty() && lower.size == fuelTrips.size) lower.sum() else null,
                fuelLitersUpperBound = if (fuelTrips.isNotEmpty() && upper.size == fuelTrips.size) upper.sum() else null,
                fuelCostMinorUnits = currency?.let { costs.sumOf { it.minor } },
                fuelCostLowerBoundMinorUnits = if (currency != null && lowerCosts.size == costs.size) lowerCosts.sum() else null,
                fuelCostUpperBoundMinorUnits = if (currency != null && upperCosts.size == costs.size) upperCosts.sum() else null,
                fuelCurrency = currency, fuelEligibleTripCount = fuelTrips.size, fuelCostEligibleTripCount = costs.size,
                completeScoreTripCount = driverIncluded.count { it.score != null && it.speedScore != null && it.fluidityScore != null && it.ecoScore != null },
                fuelEligibleKm = fuelTrips.sumOf { it.distanceKm },
                fuelCostEligibleKm = if (currency != null) costs.sumOf { it.km } else 0.0,
                nightDurationSec = nightDurations.sum(),
                nightTripCount = nightDurations.count { it > 0 }
            )
        }

        /** Seul le vélo a un profil par défaut (zéro carburant), comme iOS. */
        fun defaultFuelProfile(vehicle: VehicleType) = if (vehicle == VehicleType.VELO) VehicleFuelCatalog.profile(vehicle, "", "") else null

        /** Portage du bloc carburant de `insertCompletedTrip` : le coût n'est figé qu'avec un prix confirmé et compatible. */
        fun fuelSnapshot(e: FuelConsumptionEstimate, profile: VehicleFuelProfile?, settings: FuelSettings?, vehicle: VehicleType, endedAtMs: Long): TripFuelSnapshot {
            val base = TripFuelSnapshot(
                fuelLitersLowerBound = e.lowerBoundLiters, fuelLitersUpperBound = e.upperBoundLiters, fuelBaselineLiters = e.baselineLiters,
                fuelDynamicsMultiplier = e.dynamicsMultiplier, fuelDynamicsCoverageRatio = e.dynamicsCoverageRatio,
                fuelElevationMultiplier = e.elevationMultiplier, fuelElevationCoverageRatio = e.elevationCoverageRatio,
                fuelUncertaintyRatio = e.uncertaintyRatio, fuelReferenceResolution = e.referenceResolution.storage,
                fuelReferenceApplicationMode = e.referenceApplicationMode.storage, fuelFormulaVersion = e.formulaVersion,
                fuelProfileFuelType = (profile?.fuelType ?: settings?.vehicleFuelType)?.storage,
                fuelProfileLitersPer100Km = e.appliedReferenceLitersPer100Km, fuelProfileCityLitersPer100Km = profile?.cityLitersPer100Km,
                fuelProfileHighwayLitersPer100Km = profile?.highwayLitersPer100Km, fuelProfileSource = profile?.sourceIdentifier)
            if (vehicle == VehicleType.VELO) return base.copy(fuelCostMinorUnits = 0, fuelCostLowerBoundMinorUnits = 0, fuelCostUpperBoundMinorUnits = 0,
                fuelCurrencyCode = (settings?.supportedCurrency ?: SupportedCurrency.XOF).code, fuelPricePerLiter = 0.0, fuelPriceCapturedAtMs = endedAtMs,
                fuelPriceSource = FuelPriceSource.USER_PROVIDED.storage, fuelPriceSourceIdentifier = "bicycle_zero")
            if (settings == null || settings.priceSource == FuelPriceSource.OFFICIAL_PUBLIC_DATA || !settings.canSnapshotCost(endedAtMs) ||
                (profile?.fuelType != null && settings.vehicleFuelType != profile.fuelType)) return base
            val cost = settings.costMinorUnits(e.liters) ?: return base
            return base.copy(fuelCostMinorUnits = cost.toLong(), fuelCostLowerBoundMinorUnits = settings.costMinorUnits(e.lowerBoundLiters)?.toLong(),
                fuelCostUpperBoundMinorUnits = settings.costMinorUnits(e.upperBoundLiters)?.toLong(), fuelCurrencyCode = settings.supportedCurrency.code,
                fuelPricePerLiter = settings.pricePerLiter, fuelPriceCapturedAtMs = settings.capturedAtMs ?: endedAtMs,
                fuelPriceSource = settings.source, fuelPriceSourceIdentifier = settings.sourceIdentifier, fuelPriceSourceURL = settings.sourceURL,
                fuelPriceLocality = settings.locality)
        }

        /** Portage de `maxSpeedForStorage` : vitesse filtrée Kalman sur traces denses, sinon valeur d'affichage héritée. */
        fun maxSpeedForStorage(samples: List<LocationSample>, vehicle: VehicleType): Double {
            val limit = vehicle.maximumReasonableSpeedKmh
            val kalmanMax = ScoreEngine.maxSpeed(samples, vehicle)
            if (kalmanMax != null) return kalmanMax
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
