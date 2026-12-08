package com.yamstack.viim.trip

import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.MetricConfidence
import com.yamstack.viim.core.ScoreEngine
import com.yamstack.viim.core.TripDistanceCalculator
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.fuel.VehicleFuelCatalog
import kotlin.math.max

/* Portage de `TripReliability.swift` : chaque métrique affichée porte sa confiance, sa raison et sa preuve. */

enum class MetricNature { SENSOR_DERIVED, CALCULATED, ESTIMATED, PROXY, CATALOG_REFERENCE, UNKNOWN }
enum class MetricValidationStatus { UNVALIDATED, ALGORITHM_VALIDATED, FIELD_VALIDATED }
enum class MetricCoverageBasis { NONE, SAMPLES, SEGMENTS, DURATION, TRIPS }

data class MetricEvidence(
    val nature: MetricNature, val validationStatus: MetricValidationStatus, val sampleCount: Int?, val coverageRatio: Double?,
    val coverageBasis: MetricCoverageBasis, val uncertaintyRatio: Double?
) {
    companion object {
        val UNKNOWN = MetricEvidence(MetricNature.UNKNOWN, MetricValidationStatus.UNVALIDATED, null, null, MetricCoverageBasis.NONE, null)
        internal fun algorithm(nature: MetricNature, basis: MetricCoverageBasis, samples: Int? = null, coverage: Double? = null, uncertainty: Double? = null) =
            MetricEvidence(nature, MetricValidationStatus.ALGORITHM_VALIDATED, samples, coverage, basis, uncertainty)
    }
}

enum class MetricReasonCode(val key: String) {
    COMPLETE("complete"), PARTIAL_SPEED_ONLY("partialSpeedOnly"), FUEL_ESTIMATED("fuelEstimated"), FUEL_INPUT_MISSING("fuelInputMissing"),
    GPS_INSUFFICIENT("gpsInsufficient"), GPS_ACCURACY_TOO_LOW("gpsAccuracyTooLow"), IMPOSSIBLE_SPEED("impossibleSpeed"), TRIP_TOO_SHORT("tripTooShort"),
    TRIP_NEEDS_REVIEW("tripNeedsReview"), SCORE_UNAVAILABLE("scoreUnavailable"), SYNC_ENGINE_MISSING("syncEngineMissing");
    val shortLocalizationKey get() = "metric.reason.$key.short"
    val detailLocalizationKey get() = "metric.reason.$key.detail"
}

data class ReliableMetric<T>(
    val value: T?, val confidence: MetricConfidence, val reasonCode: MetricReasonCode, val source: String, val formulaVersion: String,
    val evidence: MetricEvidence = MetricEvidence.UNKNOWN
) {
    companion object {
        fun <T> reliable(value: T, source: String, formulaVersion: String, reasonCode: MetricReasonCode = MetricReasonCode.COMPLETE, evidence: MetricEvidence = MetricEvidence.UNKNOWN) =
            ReliableMetric(value, MetricConfidence.RELIABLE, reasonCode, source, formulaVersion, evidence)
        fun <T> missing(confidence: MetricConfidence, reasonCode: MetricReasonCode, source: String, formulaVersion: String, evidence: MetricEvidence = MetricEvidence.UNKNOWN) =
            ReliableMetric<T>(null, confidence, reasonCode, source, formulaVersion, evidence)
    }
}

object TripReliabilityRules {
    const val minimumPersistedTripDistanceMeters = 80.0
    const val minimumPersistedTripDurationMs = 60_000L
    const val minimumValidRoutePoints = 2
    const val maximumRouteHorizontalAccuracy = 100.0
    const val maximumSpeedHorizontalAccuracy = 50.0
    const val maximumReportedSpeedAccuracy = 3.0
    const val stationarySpeedThresholdKmh = 3.0

    fun isValidRouteAccuracy(a: Double) = a >= 0 && a <= maximumRouteHorizontalAccuracy
    fun isValidSpeedAccuracy(a: Double) = a >= 0 && a <= maximumSpeedHorizontalAccuracy
    /** Android : une précision de vitesse absente vaut l'invalide iOS (-1). */
    fun isValidReportedSpeedAccuracy(a: Double?) = a != null && a >= 0 && a <= maximumReportedSpeedAccuracy
    fun maximumReasonableSpeedKmh(v: VehicleType) = v.maximumReasonableSpeedKmh
}

data class TripDistanceEvidence(val distanceMeters: Double, val validSegmentCount: Int, val rejectedSegmentCount: Int) {
    val totalSegmentCount get() = validSegmentCount + rejectedSegmentCount
}

object TripMetricsCalculator {
    const val formulaVersion = "trip-metrics-v2"
    private const val LOCATION = "LocationService"

    fun persistabilityMetric(trip: CompletedDetectedTrip, samples: List<LocationSample>, vehicle: VehicleType): ReliableMetric<Boolean> {
        val duration = durationMetric(trip)
        if (duration.value == null) return ReliableMetric.missing(MetricConfidence.UNAVAILABLE, duration.reasonCode, LOCATION, formulaVersion)
        val distance = distanceMetric(samples, vehicle)
        if (distance.value == null) return ReliableMetric.missing(distance.confidence, distance.reasonCode, LOCATION, formulaVersion)
        return ReliableMetric.reliable(true, LOCATION, formulaVersion)
    }

    fun shouldPersist(trip: CompletedDetectedTrip, samples: List<LocationSample>, vehicle: VehicleType) = persistabilityMetric(trip, samples, vehicle).value == true

    /** Durée en secondes, comme `TimeInterval`. */
    fun durationMetric(trip: CompletedDetectedTrip): ReliableMetric<Double> {
        val src = "LocationService.completedTrip"
        if (trip.durationMs < TripReliabilityRules.minimumPersistedTripDurationMs)
            return ReliableMetric.missing(MetricConfidence.UNAVAILABLE, MetricReasonCode.TRIP_TOO_SHORT, src, formulaVersion)
        return ReliableMetric.reliable(trip.durationMs / 1000.0, src, formulaVersion, evidence = MetricEvidence.algorithm(MetricNature.CALCULATED, MetricCoverageBasis.DURATION))
    }

    fun distanceMetric(samples: List<LocationSample>, vehicle: VehicleType): ReliableMetric<Double> {
        val src = "LocationService.samples"
        val valid = validRouteSamples(samples)
        if (valid.size < TripReliabilityRules.minimumValidRoutePoints) return ReliableMetric.missing(MetricConfidence.UNAVAILABLE, MetricReasonCode.GPS_INSUFFICIENT, src, formulaVersion)
        val a = distanceAnalysis(valid, vehicle)
        if (a.validSegmentCount == 0) {
            val impossible = a.rejectedSegmentCount > 0
            return ReliableMetric.missing(if (impossible) MetricConfidence.NEEDS_REVIEW else MetricConfidence.UNAVAILABLE,
                if (impossible) MetricReasonCode.IMPOSSIBLE_SPEED else MetricReasonCode.GPS_INSUFFICIENT, src, formulaVersion)
        }
        if (a.distanceMeters < TripReliabilityRules.minimumPersistedTripDistanceMeters) return ReliableMetric.missing(MetricConfidence.UNAVAILABLE, MetricReasonCode.TRIP_TOO_SHORT, src, formulaVersion)
        return ReliableMetric.reliable(a.distanceMeters, src, formulaVersion, evidence = MetricEvidence.algorithm(MetricNature.SENSOR_DERIVED, MetricCoverageBasis.SEGMENTS,
            valid.size, a.validSegmentCount.toDouble() / a.totalSegmentCount))
    }

    fun validRouteSamples(samples: List<LocationSample>) = TripDistanceCalculator.validSamples(samples)
    fun validRoutePoints(samples: List<LocationSample>) = validRouteSamples(samples).map(TripRoutePoint::from)
    fun validRoutePointsOf(points: List<TripRoutePoint>) = points.filter { TripReliabilityRules.isValidRouteAccuracy(it.horizontalAccuracy.toDouble()) }

    fun segmentDistanceMeters(previous: LocationSample, current: LocationSample, vehicle: VehicleType) = TripDistanceCalculator.segmentDistance(previous, current, vehicle)

    fun distanceAnalysis(validSamples: List<LocationSample>, vehicle: VehicleType): TripDistanceEvidence {
        val a = TripDistanceCalculator.analyze(validSamples, vehicle)
        return TripDistanceEvidence(a.distanceMeters, a.validSegments, a.rejectedSegments)
    }

    fun routeMetric(points: List<TripRoutePoint>): ReliableMetric<Int> {
        val valid = validRoutePointsOf(points)
        if (valid.size < TripReliabilityRules.minimumValidRoutePoints) return ReliableMetric.missing(MetricConfidence.UNAVAILABLE, MetricReasonCode.GPS_INSUFFICIENT, "TripStore.polyline", formulaVersion)
        return ReliableMetric.reliable(valid.size, "TripStore.polyline", formulaVersion)
    }

    fun maxSpeedMetric(samples: List<LocationSample>, vehicle: VehicleType) =
        maxSpeed(samples.map { Triple(it.speedKmh, it.horizontalAccuracyMeters.toDouble(), it.speedAccuracyMetersPerSecond?.toDouble()) }, vehicle, "LocationService.samples")

    fun maxSpeedMetric(trip: StoredTrip): ReliableMetric<Double> {
        if (!trip.isTrustedForDisplay) return needsReview(trip)
        return maxSpeed(trip.routePoints.map { Triple(it.speedKmh, it.horizontalAccuracy.toDouble(), it.speedAccuracy?.toDouble()) }, trip.vehicleType, "TripStore.polyline")
    }

    fun scoreMetric(trip: StoredTrip): ReliableMetric<Int> {
        if (!trip.isTrustedForDisplay) return needsReview(trip)
        val version = trip.scoreFormulaVersion ?: ScoreEngine.version
        val score = trip.score ?: return ReliableMetric.missing(MetricConfidence.UNAVAILABLE, MetricReasonCode.SCORE_UNAVAILABLE, "ScoreEngine", version)
        if (listOf(trip.speedScore, trip.fluidityScore, trip.ecoScore).any { it == null })
            return ReliableMetric(score, MetricConfidence.PARTIAL, MetricReasonCode.PARTIAL_SPEED_ONLY, "ScoreEngine", version)
        return ReliableMetric.reliable(score, "ScoreEngine", version)
    }

    fun summaryScoreMetric(s: DrivingSummary): ReliableMetric<Int> {
        val src = "TripStore.summary"
        val score = s.avgScore ?: return ReliableMetric.missing(MetricConfidence.UNAVAILABLE, MetricReasonCode.SCORE_UNAVAILABLE, src, ScoreEngine.version)
        val evidence = MetricEvidence.algorithm(MetricNature.CALCULATED, MetricCoverageBasis.TRIPS, s.scoreEligibleTripCount, s.scoreCoverageRatio)
        val complete = listOfNotNull(s.avgSpeedScore, s.avgFluidityScore, s.avgEcoScore).size == 3 &&
            s.scoreEligibleTripCount == s.includedTripCount && s.completeScoreTripCount == s.includedTripCount
        return ReliableMetric(score, if (complete) MetricConfidence.RELIABLE else MetricConfidence.PARTIAL,
            if (complete) MetricReasonCode.COMPLETE else MetricReasonCode.PARTIAL_SPEED_ONLY, src, DrivingSummary.aggregationFormulaVersion, evidence)
    }

    fun summarySpeedScoreMetric(s: DrivingSummary): ReliableMetric<Int> {
        val src = "TripStore.summary.scoreVitesse"
        val score = s.avgSpeedScore ?: return ReliableMetric.missing(MetricConfidence.UNAVAILABLE, MetricReasonCode.SCORE_UNAVAILABLE, src, ScoreEngine.version)
        return ReliableMetric(score, MetricConfidence.PARTIAL, MetricReasonCode.PARTIAL_SPEED_ONLY, src, ScoreEngine.version)
    }

    fun fuelCostMetric(trip: StoredTrip): ReliableMetric<Long> {
        if (!trip.isTrustedForDisplay) return needsReview(trip)
        val src = "TripStore.fuelCostSnapshot"
        val fuelVersion = trip.fuel?.fuelFormulaVersion ?: VehicleFuelCatalog.formulaVersion
        val amount = trip.fuel?.fuelCostMinorUnits
        if (amount != null && trip.fuelCurrency != null) {
            if (trip.vehicleType == VehicleType.VELO) return ReliableMetric.reliable(amount, src, trip.qualityFormulaVersion ?: formulaVersion)
            return ReliableMetric(amount, MetricConfidence.PARTIAL, MetricReasonCode.FUEL_ESTIMATED, src, fuelVersion,
                MetricEvidence.algorithm(MetricNature.ESTIMATED, MetricCoverageBasis.DURATION, trip.routePoints.size, trip.coverageRatio, trip.fuel?.fuelUncertaintyRatio))
        }
        return ReliableMetric.missing(MetricConfidence.NEEDS_INPUT, MetricReasonCode.FUEL_INPUT_MISSING, src, fuelVersion)
    }

    fun summaryFuelCostMetric(s: DrivingSummary): ReliableMetric<Long> {
        val src = "TripStore.summary.fuelCostSnapshots"
        val amount = s.fuelCostMinorUnits
        if (amount == null || s.fuelCurrency == null) return ReliableMetric.missing(MetricConfidence.NEEDS_INPUT, MetricReasonCode.FUEL_INPUT_MISSING, src, VehicleFuelCatalog.formulaVersion)
        return ReliableMetric(amount, MetricConfidence.PARTIAL, MetricReasonCode.FUEL_ESTIMATED, src, DrivingSummary.aggregationFormulaVersion,
            MetricEvidence.algorithm(MetricNature.ESTIMATED, MetricCoverageBasis.TRIPS, s.fuelCostEligibleTripCount, s.fuelCostCoverageRatio))
    }

    private fun <T> needsReview(trip: StoredTrip) =
        ReliableMetric.missing<T>(MetricConfidence.NEEDS_REVIEW, MetricReasonCode.TRIP_NEEDS_REVIEW, "TripStore.quality", trip.qualityFormulaVersion ?: formulaVersion)

    private fun maxSpeed(speeds: List<Triple<Double, Double, Double?>>, vehicle: VehicleType, src: String): ReliableMetric<Double> {
        val accurate = speeds.filter { TripReliabilityRules.isValidSpeedAccuracy(it.second) && TripReliabilityRules.isValidReportedSpeedAccuracy(it.third) }
        if (accurate.isEmpty()) return ReliableMetric.missing(MetricConfidence.UNAVAILABLE, MetricReasonCode.GPS_ACCURACY_TOO_LOW, src, formulaVersion)
        val limit = TripReliabilityRules.maximumReasonableSpeedKmh(vehicle)
        if (accurate.any { !it.first.isFinite() || it.first < 0 || it.first > limit })
            return ReliableMetric.missing(MetricConfidence.NEEDS_REVIEW, MetricReasonCode.IMPOSSIBLE_SPEED, src, formulaVersion)
        return ReliableMetric.reliable(accurate.maxOf { it.first }, src, formulaVersion, evidence = MetricEvidence.algorithm(MetricNature.SENSOR_DERIVED,
            MetricCoverageBasis.SAMPLES, accurate.size, accurate.size.toDouble() / max(1, speeds.size)))
    }
}
