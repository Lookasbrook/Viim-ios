package com.yamstack.viim.core

/** Contrats miroir de `shared-data/carburant-contract-v1.json` et d’iOS. */
enum class FuelCostState(val wireValue: String) { PENDING("pending"), UNAVAILABLE("unavailable"), ESTIMATED("estimated"), CONFIRMED("confirmed") }
enum class FuelPriceEvidenceKind(val wireValue: String) { ADMINISTERED_EXACT("administered_exact"), OFFICIAL_AVERAGE("official_average"), CACHED_STALE("cached_stale") }

enum class TripRole(val storageValue: String) {
    CONDUCTEUR("conducteur"),
    PASSAGER_TRANSPORT("passager_transport"),
    INCONNU("inconnu");

    companion object {
        fun fromStorage(value: String?): TripRole? = when (value) {
            "conducteur" -> CONDUCTEUR
            "passager_transport", "passager", "bus" -> PASSAGER_TRANSPORT
            "inconnu" -> INCONNU
            else -> null
        }
    }
}

enum class VehicleType(val storageValue: String, val speedLimitKmh: Double?, val lowPassAlpha: Double) {
    MOTO("moto", 80.0, 0.15), VOITURE("voiture", 100.0, 0.25), VELO("velo", null, 0.20);

    val maximumReasonableSpeedKmh: Double
        get() = when (this) { MOTO -> 160.0; VOITURE -> 220.0; VELO -> 70.0 }
}

enum class MetricConfidence { RELIABLE, PARTIAL, NEEDS_INPUT, UNAVAILABLE, NEEDS_REVIEW }
enum class MetricReasonCode { COMPLETE, GPS_INSUFFICIENT, GPS_ACCURACY_TOO_LOW, GPS_COVERAGE_INCOMPLETE, TOO_MANY_REJECTED_SEGMENTS, IMPOSSIBLE_SPEED, TRIP_TOO_SHORT, FUEL_ESTIMATED, FUEL_INPUT_MISSING, SCORE_UNAVAILABLE }

data class LocationSample(
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val speedKmh: Double,
    val horizontalAccuracyMeters: Float,
    val speedAccuracyMetersPerSecond: Float?,
    val receivedAtMs: Long = timestampMs,
    val altitudeMeters: Double? = null,
    val verticalAccuracyMeters: Double = -1.0
)

data class TripScores(
    val global: Int?, val speed: Int?, val fluidity: Int?, val vigilance: Int?, val eco: Int?
) { companion object { val unavailable = TripScores(null, null, null, null, null) } }

data class TripQualityReport(
    val confidence: MetricConfidence,
    val reason: MetricReasonCode,
    val shouldPersist: Boolean,
    val distanceMeters: Double?
)

data class TripRecord(
    val id: String,
    val startDateMs: Long,
    val endDateMs: Long,
    val distanceKm: Double,
    val durationSeconds: Int,
    val maxSpeedKmh: Double,
    val vehicleType: VehicleType,
    val role: TripRole = TripRole.INCONNU,
    val scores: TripScores = TripScores.unavailable,
    val quality: TripQualityReport,
    val fuelLiters: Double? = null,
    val fuelCostState: FuelCostState = FuelCostState.UNAVAILABLE
)

data class CarburantFeatureFlags(
    val gpsSessionSplit: Boolean = false,
    val physicalFuelModel: Boolean = false,
    val transitClassifier: Boolean = false
) {
    val diagnosticSummary: String
        get() = "gpsSessionSplit=$gpsSessionSplit physicalFuelModel=$physicalFuelModel transitClassifier=$transitClassifier"

    companion object {
        const val gpsSessionSplitArgument = "-viimFeature:gpsSessionSplit"
        const val physicalFuelModelArgument = "-viimFeature:physicalFuelModel"
        const val transitClassifierArgument = "-viimFeature:transitClassifier"
        const val gpsSessionSplitDefaultsKey = "viim.feature.gpsSessionSplit"
        const val physicalFuelModelDefaultsKey = "viim.feature.physicalFuelModel"
        const val transitClassifierDefaultsKey = "viim.feature.transitClassifier"
        val disabled = CarburantFeatureFlags()

        fun resolved(arguments: List<String>, isDebug: Boolean): CarburantFeatureFlags =
            if (!isDebug) disabled else CarburantFeatureFlags(
                gpsSessionSplitArgument in arguments,
                physicalFuelModelArgument in arguments,
                transitClassifierArgument in arguments
            )

        fun clearPersistedDebugOverrides(remove: (String) -> Unit) {
            listOf(gpsSessionSplitDefaultsKey, physicalFuelModelDefaultsKey, transitClassifierDefaultsKey)
                .forEach { key -> remove(key); remove("$key.activatedAt") }
        }
    }
}
