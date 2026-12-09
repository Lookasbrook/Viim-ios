import CoreData
import CoreLocation
import Foundation

struct TripRecord: Identifiable, Equatable {
    let id: UUID
    let startDate: Date
    let endDate: Date
    let distanceKm: Double
    let durationSec: Int
    let avgSpeedKmh: Double
    let maxSpeedKmh: Double
    let score: Int?
    let scoreVitesse: Int?
    let scoreFluidite: Int?
    let scoreVigilance: Int?
    let scoreEco: Int?
    var scoreFormulaVersion: String = "legacy"
    let fuelLiters: Double?
    let fuelLitersLowerBound: Double?
    let fuelLitersUpperBound: Double?
    let fuelBaselineLiters: Double?
    let fuelDynamicsMultiplier: Double?
    let fuelDynamicsCoverageRatio: Double?
    let fuelElevationMultiplier: Double?
    let fuelElevationCoverageRatio: Double?
    let fuelUncertaintyRatio: Double?
    let fuelReferenceResolution: VehicleFuelReferenceResolution?
    var fuelReferenceApplicationMode: FuelReferenceApplicationMode? = nil
    let fuelFCFA: Int?
    let fuelCostMinorUnits: Int?
    let fuelCostLowerBoundMinorUnits: Int?
    let fuelCostUpperBoundMinorUnits: Int?
    let fuelCurrency: SupportedCurrency?
    let fuelPricePerLiter: Double?
    let fuelPriceCapturedAt: Date?
    let fuelPriceSource: FuelPriceSource?
    let fuelPriceSourceIdentifier: String?
    let fuelPriceSourceURL: URL?
    let fuelPriceLocality: String?
    var fuelPriceCountryCode: String? = nil
    var fuelPriceRegionCode: String? = nil
    var fuelPriceRequestedLocality: String? = nil
    var fuelPriceLocationResolvedAt: Date? = nil
    var fuelPriceGeographyMatchVersion: String? = nil
    var fuelPriceGeographyMatchedAt: Date? = nil
    var fuelTripStartCountryCode: String? = nil
    var fuelTripStartRegionCode: String? = nil
    var fuelTripStartLocality: String? = nil
    var fuelTripEndCountryCode: String? = nil
    var fuelTripEndRegionCode: String? = nil
    var fuelTripEndLocality: String? = nil
    var fuelProfileFuelType: VehicleFuelType? = nil
    var fuelProfileCityLitersPer100Km: Double? = nil
    var fuelProfileHighwayLitersPer100Km: Double? = nil
    let fuelProfileName: String?
    let fuelProfileLitersPer100Km: Double?
    let fuelProfileSource: String?
    let fuelFormulaVersion: String
    let routePoints: [TripRoutePoint]
    let qualityScore: Int
    let qualityConfidence: TripQualityConfidence
    let qualityReasonCodes: [TripQualityReasonCode]
    let activeDurationSec: Int
    let stationaryTailSec: Int
    let gpsAccuracyAvg: Double
    let gpsAccuracyP95: Double
    let rejectedSegmentCount: Int
    let validSegmentCount: Int
    let maxSampleGapSec: Double
    let p95SampleGapSec: Double
    let coverageRatio: Double
    let burstCount: Int
    let motionAgreementRate: Double?
    let qualityFormulaVersion: String
    let isCalibration: Bool
    let vehicleType: VehicleType
    var role: TripRole = .conducteur
    let synced: Bool

    var isTrustedForDisplay: Bool {
        qualityConfidence == .reliable || qualityConfidence == .partial
    }
}

struct TripRoutePoint: Codable, Equatable, Identifiable {
    let timestamp: Date
    /// Heure a laquelle iOS a effectivement remis le point a l'app.
    /// Elle peut differer du timestamp GPS lors d'une relivraison en rafale.
    let receivedAt: Date
    let latitude: Double
    let longitude: Double
    let speedKmh: Double
    let horizontalAccuracy: CLLocationAccuracy
    let speedAccuracy: CLLocationSpeedAccuracy
    let altitudeMeters: CLLocationDistance?
    let verticalAccuracy: CLLocationAccuracy

    init(
        timestamp: Date,
        receivedAt: Date? = nil,
        latitude: Double,
        longitude: Double,
        speedKmh: Double,
        horizontalAccuracy: CLLocationAccuracy,
        speedAccuracy: CLLocationSpeedAccuracy = -1,
        altitudeMeters: CLLocationDistance? = nil,
        verticalAccuracy: CLLocationAccuracy = -1
    ) {
        self.timestamp = timestamp
        self.receivedAt = receivedAt ?? timestamp
        self.latitude = latitude
        self.longitude = longitude
        self.speedKmh = speedKmh
        self.horizontalAccuracy = horizontalAccuracy
        self.speedAccuracy = speedAccuracy
        self.altitudeMeters = altitudeMeters
        self.verticalAccuracy = verticalAccuracy
    }

    private enum CodingKeys: String, CodingKey {
        case timestamp
        case receivedAt
        case latitude
        case longitude
        case speedKmh
        case horizontalAccuracy
        case speedAccuracy
        case altitudeMeters
        case verticalAccuracy
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        timestamp = try container.decode(Date.self, forKey: .timestamp)
        receivedAt = try container.decodeIfPresent(Date.self, forKey: .receivedAt) ?? timestamp
        latitude = try container.decode(Double.self, forKey: .latitude)
        longitude = try container.decode(Double.self, forKey: .longitude)
        speedKmh = try container.decode(Double.self, forKey: .speedKmh)
        horizontalAccuracy = try container.decode(Double.self, forKey: .horizontalAccuracy)
        speedAccuracy = try container.decodeIfPresent(Double.self, forKey: .speedAccuracy) ?? -1
        altitudeMeters = try container.decodeIfPresent(Double.self, forKey: .altitudeMeters)
        verticalAccuracy = try container.decodeIfPresent(Double.self, forKey: .verticalAccuracy) ?? -1
    }

    var id: TimeInterval {
        timestamp.timeIntervalSinceReferenceDate
    }

    var coordinate: CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
    }
}

struct DrivingSummary: Equatable {
    static let aggregationFormulaVersion = "summary-v2"

    /// Nombre de trajets lus pour la periode, avant la porte de qualite.
    var candidateTripCount: Int
    /// Nombre de trajets retenus par la porte de qualite. Identique a `tripsCount`.
    var includedTripCount: Int
    var excludedTripCount: Int
    var tripsCount: Int
    var totalKm: Double
    var totalDurationSec: Int
    var avgScore: Int?
    var avgScoreVitesse: Int?
    var avgScoreFluidite: Int?
    var avgScoreEco: Int?
    var scoreEligibleTripCount: Int
    var completeScoreTripCount: Int
    var fuelLiters: Double?
    var fuelLitersLowerBound: Double?
    var fuelLitersUpperBound: Double?
    var fuelCostMinorUnits: Int?
    var fuelCostLowerBoundMinorUnits: Int?
    var fuelCostUpperBoundMinorUnits: Int?
    var fuelCurrency: SupportedCurrency?
    var fuelEligibleTripCount: Int
    var fuelCostEligibleTripCount: Int
    var fuelEligibleKm: Double = 0
    var fuelCostEligibleKm: Double = 0
    var nightDurationSec: Int = 0
    var nightTripCount: Int = 0
    // Champ historique conserve uniquement pour la compatibilite du modele.
    // Il n'alimente plus aucun affichage sans instantane prix/devise/source.
    var fuelFCFA: Int?
    var pendingSyncCount: Int

    var scoreCoverageRatio: Double? {
        Self.coverage(eligible: scoreEligibleTripCount, total: includedTripCount)
    }

    var fuelCoverageRatio: Double? {
        Self.coverage(eligible: fuelEligibleTripCount, total: includedTripCount)
    }

    var fuelCostCoverageRatio: Double? {
        Self.coverage(eligible: fuelCostEligibleTripCount, total: includedTripCount)
    }

    private static func coverage(eligible: Int, total: Int) -> Double? {
        guard total > 0 else { return nil }
        return min(max(Double(eligible) / Double(total), 0), 1)
    }

    static let empty = DrivingSummary(
        candidateTripCount: 0,
        includedTripCount: 0,
        excludedTripCount: 0,
        tripsCount: 0,
        totalKm: 0,
        totalDurationSec: 0,
        avgScore: nil,
        avgScoreVitesse: nil,
        avgScoreFluidite: nil,
        avgScoreEco: nil,
        scoreEligibleTripCount: 0,
        completeScoreTripCount: 0,
        fuelLiters: nil,
        fuelLitersLowerBound: nil,
        fuelLitersUpperBound: nil,
        fuelCostMinorUnits: nil,
        fuelCostLowerBoundMinorUnits: nil,
        fuelCostUpperBoundMinorUnits: nil,
        fuelCurrency: nil,
        fuelEligibleTripCount: 0,
        fuelCostEligibleTripCount: 0,
        fuelEligibleKm: 0,
        fuelCostEligibleKm: 0,
        nightDurationSec: 0,
        nightTripCount: 0,
        fuelFCFA: nil,
        pendingSyncCount: 0
    )
}

enum TripStoreError: Error {
    case unreliableTrip(MetricReasonCode)
    case rejectedTrip(TripQualityReasonCode)
}

struct TripStore {
    let context: NSManagedObjectContext
    private let calendar: Calendar
    private static let currentUnverifiableQualityReport = TripQualityReport(
        score: 0,
        confidence: .needsReview,
        reasonCodes: [.legacyUnverified],
        activeDurationSec: 0,
        stationaryTailSec: 0,
        gpsAccuracyAvg: -1,
        gpsAccuracyP95: -1,
        rejectedSegmentCount: 0,
        validSegmentCount: 0,
        maxSampleGapSec: 0,
        p95SampleGapSec: 0,
        coverageRatio: 0,
        burstCount: 0,
        motionAgreementRate: nil,
        formulaVersion: TripQualityEngine.formulaVersion
    )

    init(context: NSManagedObjectContext, calendar: Calendar = .current) {
        self.context = context
        self.calendar = calendar
    }

    func tripExists(id: UUID) -> Bool {
        context.performAndWait {
            Self.tripExists(id: id, in: context)
        }
    }

    func completedTripsCount() throws -> Int {
        try context.performAndWait {
            let request = NSFetchRequest<NSFetchRequestResult>(entityName: "Trip")
            request.resultType = .countResultType
            return try context.count(for: request)
        }
    }

    func fetchQualityTelemetryEvents(limit: Int = 50) throws -> [TripQualityTelemetryRecord] {
        try context.performAndWait {
            try Self.fetchQualityTelemetryEvents(limit: limit, in: context)
        }
    }

    func fetchQualityLearningProfile(limit: Int = 50) throws -> TripQualityLearningProfile {
        try context.performAndWait {
            let records = try Self.fetchQualityTelemetryEvents(limit: limit, in: context)
            return TripQualityLearningEngine.profile(from: records)
        }
    }

    func recordQualityDecision(
        tripId: UUID?,
        report qualityReport: TripQualityReport,
        vehicleType: VehicleType,
        sampleCount: Int,
        source: TripQualityDecisionSource,
        acceptedForStorage: Bool
    ) throws {
        try context.performAndWait {
            Self.insertQualityTelemetry(
                tripId: tripId,
                report: qualityReport,
                vehicleType: vehicleType,
                sampleCount: sampleCount,
                source: source,
                acceptedForStorage: acceptedForStorage,
                in: context
            )
            try context.save()
        }
    }

    func recalculateLegacyQualityReports() throws -> Int {
        try context.performAndWait {
            let request = NSFetchRequest<NSManagedObject>(entityName: "Trip")
            request.sortDescriptors = []
            request.predicate = NSPredicate(format: "qualityFormulaVersion != %@", TripQualityEngine.formulaVersion)

            let objects = try context.fetch(request)
            var updatedCount = 0

            for object in objects {
                guard let qualityReport = Self.recalculatedQualityReport(for: object) else {
                    Self.applyQualityReport(Self.currentUnverifiableQualityReport, to: object)
                    Self.insertQualityTelemetry(
                        tripId: object.value(forKey: "id") as? UUID,
                        report: Self.currentUnverifiableQualityReport,
                        vehicleType: Self.vehicleType(from: object) ?? .moto,
                        sampleCount: 0,
                        source: .historicalRecalculation,
                        acceptedForStorage: false,
                        in: context
                    )
                    object.setValue(false, forKey: "synced")
                    updatedCount += 1
                    continue
                }

                Self.applyQualityReport(qualityReport, to: object)
                let vehicleType = Self.vehicleType(from: object) ?? .moto
                let samples = Self.samples(from: Self.decodedPolyline(from: object.value(forKey: "polyline") as? Data))
                Self.insertQualityTelemetry(
                    tripId: object.value(forKey: "id") as? UUID,
                    report: qualityReport,
                    vehicleType: vehicleType,
                    sampleCount: samples.count,
                    source: .historicalRecalculation,
                    acceptedForStorage: qualityReport.shouldPersist,
                    in: context
                )

                if qualityReport.shouldPersist {
                    Self.applyRecalculatedTripMetrics(
                        samples: samples,
                        vehicleType: vehicleType,
                        durationSec: qualityReport.activeDurationSec,
                        to: object
                    )
                }

                object.setValue(false, forKey: "synced")
                updatedCount += 1
            }

            if context.hasChanges {
                try context.save()
            }

            return updatedCount
        }
    }

    func repairStoredMaxSpeedValues() throws -> Int {
        try context.performAndWait {
            let request = NSFetchRequest<NSManagedObject>(entityName: "Trip")
            request.sortDescriptors = []
            request.predicate = NSPredicate(format: "maxSpeedKmh == 0")

            let objects = try context.fetch(request)
            var updatedCount = 0

            for object in objects {
                guard let vehicleType = Self.vehicleType(from: object) else {
                    continue
                }

                let samples = Self.samples(from: Self.decodedPolyline(from: object.value(forKey: "polyline") as? Data))
                let repairedMaxSpeed = Self.maxSpeedForStorage(
                    samples: samples,
                    vehicleType: vehicleType,
                    existingValue: object.value(forKey: "maxSpeedKmh") as? Double
                )
                guard repairedMaxSpeed > 0 else {
                    continue
                }

                object.setValue(repairedMaxSpeed, forKey: "maxSpeedKmh")
                object.setValue(false, forKey: "synced")
                updatedCount += 1
            }

            if context.hasChanges {
                try context.save()
            }

            return updatedCount
        }
    }

    func insertCompletedTrip(
        _ completedTrip: CompletedDetectedTrip,
        samples: [LocationSample],
        vehicleType: VehicleType,
        isCalibration: Bool,
        scores: TripScores = .unavailable,
        fuelProfile: VehicleFuelProfile? = nil,
        fuelSettings: FuelSettings? = nil,
        qualityReport providedQualityReport: TripQualityReport? = nil
    ) throws {
        try context.performAndWait {
            if Self.tripExists(id: completedTrip.id, in: context) {
                return
            }

            let qualityReport = providedQualityReport ?? TripQualityEngine.report(
                completedTrip: completedTrip,
                samples: samples,
                vehicleType: vehicleType
            )
            guard qualityReport.shouldPersist else {
                Self.insertQualityTelemetry(
                    tripId: completedTrip.id,
                    report: qualityReport,
                    vehicleType: vehicleType,
                    sampleCount: samples.count,
                    source: .liveRejected,
                    acceptedForStorage: false,
                    in: context
                )
                try context.save()
                throw TripStoreError.rejectedTrip(
                    qualityReport.reasonCodes.first { $0 != .complete } ?? .legacyUnverified
                )
            }

            let distanceMetric = TripMetricsCalculator.distanceMetric(
                samples: samples,
                vehicleType: vehicleType
            )
            guard let distanceMeters = distanceMetric.value else {
                throw TripStoreError.unreliableTrip(distanceMetric.reasonCode)
            }

            let durationMetric = TripMetricsCalculator.durationMetric(completedTrip: completedTrip)
            guard let duration = durationMetric.value else {
                throw TripStoreError.unreliableTrip(durationMetric.reasonCode)
            }

            let distanceKm = distanceMeters / 1_000
            let durationSec = max(0, Int(duration.rounded()))
            let avgSpeedKmh = durationSec > 0 ? distanceKm / (Double(durationSec) / 3_600) : 0
            let maxSpeedKmh = Self.maxSpeedForStorage(
                samples: samples,
                vehicleType: vehicleType,
                existingValue: nil
            )
            let resolvedFuelProfile = fuelProfile.flatMap { profile in
                profile.vehicleType == vehicleType ? profile : nil
            } ?? Self.defaultFuelProfile(for: vehicleType)
            let fuelEstimate = VehicleFuelCatalog.estimateConsumption(
                distanceKm: distanceKm,
                fuelProfile: resolvedFuelProfile,
                dynamics: DrivingDynamicsAnalyzer.dynamics(
                    samples: samples,
                    vehicleType: vehicleType,
                    distanceKm: distanceKm
                ),
                tripDurationSec: duration,
                elevationProfile: ElevationProfileAnalyzer.profile(
                    samples: samples,
                    referenceDistanceKm: distanceKm
                )
            )

            let object = NSManagedObject(entity: TripStore.entity(named: "Trip", in: context), insertInto: context)
            object.setValue(completedTrip.id, forKey: "id")
            object.setValue(completedTrip.startedAt, forKey: "startDate")
            object.setValue(completedTrip.endedAt, forKey: "endDate")
            object.setValue(distanceKm, forKey: "distanceKm")
            object.setValue(Int64(durationSec), forKey: "durationSec")
            object.setValue(avgSpeedKmh, forKey: "avgSpeedKmh")
            object.setValue(maxSpeedKmh, forKey: "maxSpeedKmh")
            Self.setOptionalInt(scores.score, forKey: "score", on: object)
            Self.setOptionalInt(scores.scoreVitesse, forKey: "scoreVitesse", on: object)
            Self.setOptionalInt(scores.scoreFluidite, forKey: "scoreFluidite", on: object)
            Self.setOptionalInt(scores.scoreVigilance, forKey: "scoreVigilance", on: object)
            Self.setOptionalInt(scores.scoreEco, forKey: "scoreEco", on: object)
            object.setValue(ScoreEngine.version, forKey: "scoreFormulaVersion")
            if let fuelEstimate {
                object.setValue(fuelEstimate.liters, forKey: "fuelLiters")
                object.setValue(fuelEstimate.lowerBoundLiters, forKey: "fuelLitersLowerBound")
                object.setValue(fuelEstimate.upperBoundLiters, forKey: "fuelLitersUpperBound")
                object.setValue(fuelEstimate.baselineLiters, forKey: "fuelBaselineLiters")
                object.setValue(fuelEstimate.dynamicsMultiplier, forKey: "fuelDynamicsMultiplier")
                object.setValue(fuelEstimate.dynamicsCoverageRatio, forKey: "fuelDynamicsCoverageRatio")
                object.setValue(fuelEstimate.elevationMultiplier, forKey: "fuelElevationMultiplier")
                object.setValue(fuelEstimate.elevationCoverageRatio, forKey: "fuelElevationCoverageRatio")
                object.setValue(fuelEstimate.uncertaintyRatio, forKey: "fuelUncertaintyRatio")
                object.setValue(fuelEstimate.referenceResolution.rawValue, forKey: "fuelReferenceResolution")
                object.setValue(fuelEstimate.referenceApplicationMode.rawValue, forKey: "fuelReferenceApplicationMode")
                object.setValue(nil, forKey: "fuelFCFA")
                object.setValue(resolvedFuelProfile?.canonicalName, forKey: "fuelProfileName")
                object.setValue(
                    (resolvedFuelProfile?.fuelType ?? fuelSettings?.fuelType)?.rawValue,
                    forKey: "fuelProfileFuelType"
                )
                // Il s'agit de la reference effectivement appliquee : mixte,
                // interpolation ville/route, ou calibration par pleins.
                object.setValue(fuelEstimate.appliedReferenceLitersPer100Km, forKey: "fuelProfileLitersPer100Km")
                object.setValue(resolvedFuelProfile?.cityLitersPer100Km, forKey: "fuelProfileCityLitersPer100Km")
                object.setValue(resolvedFuelProfile?.highwayLitersPer100Km, forKey: "fuelProfileHighwayLitersPer100Km")
                object.setValue(resolvedFuelProfile?.sourceIdentifier, forKey: "fuelProfileSource")

                if vehicleType == .velo {
                    let currency = fuelSettings?.currency ?? .xof
                    object.setValue(Int64(0), forKey: "fuelCostMinorUnits")
                    object.setValue(Int64(0), forKey: "fuelCostLowerBoundMinorUnits")
                    object.setValue(Int64(0), forKey: "fuelCostUpperBoundMinorUnits")
                    object.setValue(currency.rawValue, forKey: "fuelCurrencyCode")
                    object.setValue(0.0, forKey: "fuelPricePerLiter")
                    object.setValue(completedTrip.endedAt, forKey: "fuelPriceCapturedAt")
                    object.setValue(FuelPriceSource.userProvided.rawValue, forKey: "fuelPriceSource")
                    object.setValue("bicycle_zero", forKey: "fuelPriceSourceIdentifier")
                    object.setValue(nil, forKey: "fuelPriceSourceURL")
                    object.setValue(nil, forKey: "fuelPriceLocality")
                } else if let fuelSettings,
                          fuelSettings.source != .officialPublicData,
                          fuelSettings.canSnapshotCost(at: completedTrip.endedAt),
                          (resolvedFuelProfile?.fuelType == nil ||
                            fuelSettings.fuelType == resolvedFuelProfile?.fuelType),
                          let cost = fuelSettings.costMinorUnits(for: fuelEstimate.liters) {
                    object.setValue(Int64(cost), forKey: "fuelCostMinorUnits")
                    Self.setOptionalInt(
                        fuelSettings.costMinorUnits(for: fuelEstimate.lowerBoundLiters),
                        forKey: "fuelCostLowerBoundMinorUnits",
                        on: object
                    )
                    Self.setOptionalInt(
                        fuelSettings.costMinorUnits(for: fuelEstimate.upperBoundLiters),
                        forKey: "fuelCostUpperBoundMinorUnits",
                        on: object
                    )
                    object.setValue(fuelSettings.currency.rawValue, forKey: "fuelCurrencyCode")
                    object.setValue(fuelSettings.pricePerLiter, forKey: "fuelPricePerLiter")
                    object.setValue(fuelSettings.capturedAt ?? completedTrip.endedAt, forKey: "fuelPriceCapturedAt")
                    object.setValue(fuelSettings.source?.rawValue, forKey: "fuelPriceSource")
                    object.setValue(fuelSettings.sourceIdentifier, forKey: "fuelPriceSourceIdentifier")
                    object.setValue(fuelSettings.sourceURL?.absoluteString, forKey: "fuelPriceSourceURL")
                    object.setValue(fuelSettings.locality, forKey: "fuelPriceLocality")
                } else {
                    object.setValue(nil, forKey: "fuelCostMinorUnits")
                    object.setValue(nil, forKey: "fuelCostLowerBoundMinorUnits")
                    object.setValue(nil, forKey: "fuelCostUpperBoundMinorUnits")
                    object.setValue(nil, forKey: "fuelCurrencyCode")
                    object.setValue(nil, forKey: "fuelPricePerLiter")
                    object.setValue(nil, forKey: "fuelPriceCapturedAt")
                    object.setValue(nil, forKey: "fuelPriceSource")
                    object.setValue(nil, forKey: "fuelPriceSourceIdentifier")
                    object.setValue(nil, forKey: "fuelPriceSourceURL")
                    object.setValue(nil, forKey: "fuelPriceLocality")
                }
            } else {
                object.setValue(nil, forKey: "fuelLiters")
                object.setValue(nil, forKey: "fuelLitersLowerBound")
                object.setValue(nil, forKey: "fuelLitersUpperBound")
                object.setValue(nil, forKey: "fuelBaselineLiters")
                object.setValue(nil, forKey: "fuelDynamicsMultiplier")
                object.setValue(nil, forKey: "fuelDynamicsCoverageRatio")
                object.setValue(nil, forKey: "fuelElevationMultiplier")
                object.setValue(nil, forKey: "fuelElevationCoverageRatio")
                object.setValue(nil, forKey: "fuelUncertaintyRatio")
                object.setValue(nil, forKey: "fuelReferenceResolution")
                object.setValue(nil, forKey: "fuelReferenceApplicationMode")
                object.setValue(nil, forKey: "fuelFCFA")
                object.setValue(nil, forKey: "fuelCostMinorUnits")
                object.setValue(nil, forKey: "fuelCostLowerBoundMinorUnits")
                object.setValue(nil, forKey: "fuelCostUpperBoundMinorUnits")
                object.setValue(nil, forKey: "fuelCurrencyCode")
                object.setValue(nil, forKey: "fuelPricePerLiter")
                object.setValue(nil, forKey: "fuelPriceCapturedAt")
                object.setValue(nil, forKey: "fuelPriceSource")
                object.setValue(nil, forKey: "fuelPriceSourceIdentifier")
                object.setValue(nil, forKey: "fuelPriceSourceURL")
                object.setValue(nil, forKey: "fuelPriceLocality")
                object.setValue(nil, forKey: "fuelProfileName")
                object.setValue(nil, forKey: "fuelProfileFuelType")
                object.setValue(nil, forKey: "fuelProfileLitersPer100Km")
                object.setValue(nil, forKey: "fuelProfileCityLitersPer100Km")
                object.setValue(nil, forKey: "fuelProfileHighwayLitersPer100Km")
                object.setValue(nil, forKey: "fuelProfileSource")
            }
            object.setValue(VehicleFuelCatalog.formulaVersion, forKey: "fuelFormulaVersion")
            object.setValue(Self.encodedPolyline(from: samples), forKey: "polyline")
            Self.applyQualityReport(qualityReport, to: object)
            object.setValue(isCalibration, forKey: "isCalibration")
            object.setValue(vehicleType.rawValue, forKey: "vehicleType")
            object.setValue("conducteur", forKey: "role")
            object.setValue(false, forKey: "synced")
            object.setValue(Date(), forKey: "createdAt")
            Self.insertQualityTelemetry(
                tripId: completedTrip.id,
                report: qualityReport,
                vehicleType: vehicleType,
                sampleCount: samples.count,
                source: .liveAccepted,
                acceptedForStorage: true,
                in: context
            )

            try context.save()
        }
    }

    /// Ajoute un cout public seulement apres persistance du trajet et verification
    /// de ses deux extremites. Un instantane existant n'est jamais reecrit.
    @discardableResult
    func applyVerifiedOfficialFuelCost(
        tripID: UUID,
        settings: FuelSettings,
        match: VerifiedFuelPriceGeographyMatch
    ) throws -> Bool {
        try context.performAndWait {
            guard settings.source == .officialPublicData,
                  settings.canSnapshotCost,
                  match.matches(tripID: tripID, settings: settings) else {
                return false
            }

            let request = NSFetchRequest<NSManagedObject>(entityName: "Trip")
            request.predicate = NSPredicate(format: "id == %@", tripID as CVarArg)
            request.fetchLimit = 1
            guard let object = try context.fetch(request).first,
                  object.value(forKey: "fuelCostMinorUnits") == nil,
                  let endDate = object.value(forKey: "endDate") as? Date,
                  settings.canSnapshotCost(at: endDate),
                  match.matchedAt.timeIntervalSince(endDate) >= -FuelSettings.maximumFutureClockSkew,
                  let settingsFuelType = settings.fuelType,
                  let storedFuelTypeRaw = object.value(forKey: "fuelProfileFuelType") as? String,
                  VehicleFuelType(rawValue: storedFuelTypeRaw) == settingsFuelType,
                  let liters = object.value(forKey: "fuelLiters") as? Double,
                  let cost = settings.costMinorUnits(for: liters) else {
                return false
            }

            let lowerLiters = object.value(forKey: "fuelLitersLowerBound") as? Double
            let upperLiters = object.value(forKey: "fuelLitersUpperBound") as? Double
            object.setValue(Int64(cost), forKey: "fuelCostMinorUnits")
            Self.setOptionalInt(
                settings.costMinorUnits(for: lowerLiters),
                forKey: "fuelCostLowerBoundMinorUnits",
                on: object
            )
            Self.setOptionalInt(
                settings.costMinorUnits(for: upperLiters),
                forKey: "fuelCostUpperBoundMinorUnits",
                on: object
            )
            object.setValue(settings.currency.rawValue, forKey: "fuelCurrencyCode")
            object.setValue(settings.pricePerLiter, forKey: "fuelPricePerLiter")
            object.setValue(settings.capturedAt, forKey: "fuelPriceCapturedAt")
            object.setValue(settings.source?.rawValue, forKey: "fuelPriceSource")
            object.setValue(settings.sourceIdentifier, forKey: "fuelPriceSourceIdentifier")
            object.setValue(settings.sourceURL?.absoluteString, forKey: "fuelPriceSourceURL")
            object.setValue(settings.locality, forKey: "fuelPriceLocality")
            object.setValue(match.priceCountryCode, forKey: "fuelPriceCountryCode")
            object.setValue(match.priceRegionCode, forKey: "fuelPriceRegionCode")
            object.setValue(match.priceRequestedLocality, forKey: "fuelPriceRequestedLocality")
            object.setValue(match.priceLocationResolvedAt, forKey: "fuelPriceLocationResolvedAt")
            object.setValue(match.version, forKey: "fuelPriceGeographyMatchVersion")
            object.setValue(match.matchedAt, forKey: "fuelPriceGeographyMatchedAt")
            object.setValue(match.start.countryCode, forKey: "fuelTripStartCountryCode")
            object.setValue(match.start.regionCode, forKey: "fuelTripStartRegionCode")
            object.setValue(match.start.locality, forKey: "fuelTripStartLocality")
            object.setValue(match.end.countryCode, forKey: "fuelTripEndCountryCode")
            object.setValue(match.end.regionCode, forKey: "fuelTripEndRegionCode")
            object.setValue(match.end.locality, forKey: "fuelTripEndLocality")
            object.setValue(false, forKey: "synced")
            try context.save()
            return true
        }
    }

    func fetchRecentTrips(limit: Int = 3, since startDate: Date? = nil) throws -> [TripRecord] {
        try fetchTripRecords(limit: limit, since: startDate)
    }

    func fetchTrips(since startDate: Date? = nil) throws -> [TripRecord] {
        try fetchTripRecords(limit: nil, since: startDate)
    }

    private func fetchTripRecords(limit: Int?, since startDate: Date?) throws -> [TripRecord] {
        try context.performAndWait {
            let request = NSFetchRequest<NSManagedObject>(entityName: "Trip")
            request.sortDescriptors = [NSSortDescriptor(key: "endDate", ascending: false)]
            if let limit {
                request.fetchLimit = limit
            }
            if let startDate {
                request.predicate = NSPredicate(format: "endDate >= %@", startDate as NSDate)
            }
            return try context.fetch(request).compactMap(Self.record(from:))
        }
    }

    func fetchSummary(since startDate: Date? = nil) throws -> DrivingSummary {
        try fetchSummary(from: startDate, to: nil)
    }

    func fetchSummary(from startDate: Date?, to endDate: Date?) throws -> DrivingSummary {
        try context.performAndWait {
            let request = NSFetchRequest<NSManagedObject>(entityName: "Trip")
            request.sortDescriptors = []
            var predicates: [NSPredicate] = []
            if let startDate {
                predicates.append(NSPredicate(format: "endDate >= %@", startDate as NSDate))
            }
            if let endDate {
                predicates.append(NSPredicate(format: "endDate < %@", endDate as NSDate))
            }
            if !predicates.isEmpty {
                request.predicate = NSCompoundPredicate(andPredicateWithSubpredicates: predicates)
            }

            let records = try context.fetch(request).compactMap(Self.record(from:))
            let eligibilityByTripID = try Self.summaryEligibilityByTripID(
                tripIDs: records.map(\.id),
                in: context
            )
            return Self.summary(
                from: records,
                eligibilityByTripID: eligibilityByTripID,
                calendar: calendar
            )
        }
    }

    @discardableResult
    func updateRole(_ role: TripRole, for tripID: UUID) throws -> Bool {
        try context.performAndWait {
            let request = NSFetchRequest<NSManagedObject>(entityName: "Trip")
            request.predicate = NSPredicate(format: "id == %@", tripID as CVarArg)
            request.fetchLimit = 1
            guard let object = try context.fetch(request).first else {
                return false
            }
            object.setValue(role.rawValue, forKey: "role")
            object.setValue(false, forKey: "synced")
            try context.save()
            return true
        }
    }

    func fetchTodaySummary() throws -> DrivingSummary {
        try fetchSummary(since: calendar.startOfDay(for: Date()))
    }

    func fetchLast30DaysSummary() throws -> DrivingSummary {
        let startDate = calendar.date(byAdding: .day, value: -30, to: Date()) ?? Date()
        return try fetchSummary(since: startDate)
    }

    private static func entity(named name: String, in context: NSManagedObjectContext) -> NSEntityDescription {
        guard let entity = NSEntityDescription.entity(forEntityName: name, in: context) else {
            preconditionFailure("Entite CoreData manquante: \(name)")
        }
        return entity
    }

    private static func tripExists(id: UUID, in context: NSManagedObjectContext) -> Bool {
        let request = NSFetchRequest<NSFetchRequestResult>(entityName: "Trip")
        request.resultType = .countResultType
        request.predicate = NSPredicate(format: "id == %@", id as CVarArg)
        request.fetchLimit = 1

        do {
            return (try context.count(for: request)) > 0
        } catch {
            return false
        }
    }

    private static func record(from object: NSManagedObject) -> TripRecord? {
        guard let id = object.value(forKey: "id") as? UUID,
              let startDate = object.value(forKey: "startDate") as? Date,
              let endDate = object.value(forKey: "endDate") as? Date,
              let vehicleType = vehicleType(from: object) else {
            return nil
        }

        let distanceKm = object.value(forKey: "distanceKm") as? Double ?? 0
        let fuelPriceSource = (object.value(forKey: "fuelPriceSource") as? String)
            .flatMap(FuelPriceSource.init(rawValue:))
        let officialCostIsAuditable = fuelPriceSource != .officialPublicData ||
            hasVerifiedOfficialCostGeography(object, tripID: id)
        // Les anciens calculs pouvaient attribuer 100 malgre des interruptions.
        // Masquer ces scores a la lecture, y compris dans les agregats, sans
        // modifier les donnees historiques ni inventer un nouveau resultat.
        let coverage = object.value(forKey: "coverageRatio") as? Double
        let scoreCoverageIsInsufficient = coverage.map {
            !$0.isFinite || $0 < ScoreEngine.minimumTemporalCoverageRatio
        } ?? false

        return TripRecord(
            id: id,
            startDate: startDate,
            endDate: endDate,
            distanceKm: distanceKm,
            durationSec: Int(object.value(forKey: "durationSec") as? Int64 ?? 0),
            avgSpeedKmh: object.value(forKey: "avgSpeedKmh") as? Double ?? 0,
            maxSpeedKmh: object.value(forKey: "maxSpeedKmh") as? Double ?? 0,
            score: scoreCoverageIsInsufficient ? nil : optionalInt(object.value(forKey: "score")),
            scoreVitesse: scoreCoverageIsInsufficient ? nil : optionalInt(object.value(forKey: "scoreVitesse")),
            scoreFluidite: scoreCoverageIsInsufficient ? nil : optionalInt(object.value(forKey: "scoreFluidite")),
            scoreVigilance: scoreCoverageIsInsufficient ? nil : optionalInt(object.value(forKey: "scoreVigilance")),
            scoreEco: scoreCoverageIsInsufficient ? nil : optionalInt(object.value(forKey: "scoreEco")),
            scoreFormulaVersion: object.value(forKey: "scoreFormulaVersion") as? String ?? "legacy",
            fuelLiters: object.value(forKey: "fuelLiters") as? Double,
            fuelLitersLowerBound: object.value(forKey: "fuelLitersLowerBound") as? Double,
            fuelLitersUpperBound: object.value(forKey: "fuelLitersUpperBound") as? Double,
            fuelBaselineLiters: object.value(forKey: "fuelBaselineLiters") as? Double,
            fuelDynamicsMultiplier: object.value(forKey: "fuelDynamicsMultiplier") as? Double,
            fuelDynamicsCoverageRatio: object.value(forKey: "fuelDynamicsCoverageRatio") as? Double,
            fuelElevationMultiplier: object.value(forKey: "fuelElevationMultiplier") as? Double,
            fuelElevationCoverageRatio: object.value(forKey: "fuelElevationCoverageRatio") as? Double,
            fuelUncertaintyRatio: object.value(forKey: "fuelUncertaintyRatio") as? Double,
            fuelReferenceResolution: (object.value(forKey: "fuelReferenceResolution") as? String)
                .flatMap(VehicleFuelReferenceResolution.init(rawValue:)),
            fuelReferenceApplicationMode: (object.value(forKey: "fuelReferenceApplicationMode") as? String)
                .flatMap(FuelReferenceApplicationMode.init(rawValue:)),
            fuelFCFA: optionalInt(object.value(forKey: "fuelFCFA")),
            fuelCostMinorUnits: officialCostIsAuditable
                ? optionalInt(object.value(forKey: "fuelCostMinorUnits")) : nil,
            fuelCostLowerBoundMinorUnits: officialCostIsAuditable
                ? optionalInt(object.value(forKey: "fuelCostLowerBoundMinorUnits")) : nil,
            fuelCostUpperBoundMinorUnits: officialCostIsAuditable
                ? optionalInt(object.value(forKey: "fuelCostUpperBoundMinorUnits")) : nil,
            fuelCurrency: officialCostIsAuditable
                ? (object.value(forKey: "fuelCurrencyCode") as? String)
                    .flatMap(SupportedCurrency.init(rawValue:))
                : nil,
            fuelPricePerLiter: object.value(forKey: "fuelPricePerLiter") as? Double,
            fuelPriceCapturedAt: object.value(forKey: "fuelPriceCapturedAt") as? Date,
            fuelPriceSource: fuelPriceSource,
            fuelPriceSourceIdentifier: object.value(forKey: "fuelPriceSourceIdentifier") as? String,
            fuelPriceSourceURL: (object.value(forKey: "fuelPriceSourceURL") as? String).flatMap(URL.init(string:)),
            fuelPriceLocality: object.value(forKey: "fuelPriceLocality") as? String,
            fuelPriceCountryCode: object.value(forKey: "fuelPriceCountryCode") as? String,
            fuelPriceRegionCode: object.value(forKey: "fuelPriceRegionCode") as? String,
            fuelPriceRequestedLocality: object.value(forKey: "fuelPriceRequestedLocality") as? String,
            fuelPriceLocationResolvedAt: object.value(forKey: "fuelPriceLocationResolvedAt") as? Date,
            fuelPriceGeographyMatchVersion: object.value(forKey: "fuelPriceGeographyMatchVersion") as? String,
            fuelPriceGeographyMatchedAt: object.value(forKey: "fuelPriceGeographyMatchedAt") as? Date,
            fuelTripStartCountryCode: object.value(forKey: "fuelTripStartCountryCode") as? String,
            fuelTripStartRegionCode: object.value(forKey: "fuelTripStartRegionCode") as? String,
            fuelTripStartLocality: object.value(forKey: "fuelTripStartLocality") as? String,
            fuelTripEndCountryCode: object.value(forKey: "fuelTripEndCountryCode") as? String,
            fuelTripEndRegionCode: object.value(forKey: "fuelTripEndRegionCode") as? String,
            fuelTripEndLocality: object.value(forKey: "fuelTripEndLocality") as? String,
            fuelProfileFuelType: (object.value(forKey: "fuelProfileFuelType") as? String)
                .flatMap(VehicleFuelType.init(rawValue:)),
            fuelProfileCityLitersPer100Km: object.value(forKey: "fuelProfileCityLitersPer100Km") as? Double,
            fuelProfileHighwayLitersPer100Km: object.value(forKey: "fuelProfileHighwayLitersPer100Km") as? Double,
            fuelProfileName: object.value(forKey: "fuelProfileName") as? String,
            fuelProfileLitersPer100Km: object.value(forKey: "fuelProfileLitersPer100Km") as? Double,
            fuelProfileSource: object.value(forKey: "fuelProfileSource") as? String,
            fuelFormulaVersion: object.value(forKey: "fuelFormulaVersion") as? String ?? "legacy",
            routePoints: decodedPolyline(from: object.value(forKey: "polyline") as? Data),
            qualityScore: optionalInt(object.value(forKey: "qualityScore")) ?? TripQualityReport.legacyUnverified.score,
            qualityConfidence: TripQualityConfidence(rawValue: object.value(forKey: "qualityConfidence") as? String ?? "") ?? .needsReview,
            qualityReasonCodes: decodedQualityReasonCodes(from: object.value(forKey: "qualityReasonCodes") as? String),
            activeDurationSec: optionalInt(object.value(forKey: "activeDurationSec")) ?? 0,
            stationaryTailSec: optionalInt(object.value(forKey: "stationaryTailSec")) ?? 0,
            gpsAccuracyAvg: object.value(forKey: "gpsAccuracyAvg") as? Double ?? -1,
            gpsAccuracyP95: object.value(forKey: "gpsAccuracyP95") as? Double ?? -1,
            rejectedSegmentCount: optionalInt(object.value(forKey: "rejectedSegmentCount")) ?? 0,
            validSegmentCount: optionalInt(object.value(forKey: "validSegmentCount")) ?? 0,
            maxSampleGapSec: object.value(forKey: "maxSampleGapSec") as? Double ?? 0,
            p95SampleGapSec: object.value(forKey: "p95SampleGapSec") as? Double ?? 0,
            coverageRatio: object.value(forKey: "coverageRatio") as? Double ?? 0,
            burstCount: optionalInt(object.value(forKey: "burstCount")) ?? 0,
            motionAgreementRate: object.value(forKey: "motionAgreementRate") as? Double,
            qualityFormulaVersion: object.value(forKey: "qualityFormulaVersion") as? String ?? TripQualityReport.legacyUnverified.formulaVersion,
            isCalibration: object.value(forKey: "isCalibration") as? Bool ?? true,
            vehicleType: vehicleType,
            role: (object.value(forKey: "role") as? String).flatMap(TripRole.init(persistedValue:)) ?? .conducteur,
            synced: object.value(forKey: "synced") as? Bool ?? false
        )
    }

    private static func hasVerifiedOfficialCostGeography(
        _ object: NSManagedObject,
        tripID: UUID
    ) -> Bool {
        guard object.value(forKey: "fuelPriceGeographyMatchVersion") as? String ==
                VerifiedFuelPriceGeographyMatch.version,
              let matchedAt = object.value(forKey: "fuelPriceGeographyMatchedAt") as? Date,
              let endDate = object.value(forKey: "endDate") as? Date,
              matchedAt.timeIntervalSince(endDate) >= -FuelSettings.maximumFutureClockSkew,
              let currencyRaw = object.value(forKey: "fuelCurrencyCode") as? String,
              let currency = SupportedCurrency(rawValue: currencyRaw),
              let pricePerLiter = object.value(forKey: "fuelPricePerLiter") as? Double,
              let capturedAt = object.value(forKey: "fuelPriceCapturedAt") as? Date,
              let fuelTypeRaw = object.value(forKey: "fuelProfileFuelType") as? String,
              let fuelType = VehicleFuelType(rawValue: fuelTypeRaw),
              let sourceIdentifier = object.value(forKey: "fuelPriceSourceIdentifier") as? String,
              let sourceURLRaw = object.value(forKey: "fuelPriceSourceURL") as? String,
              let sourceURL = URL(string: sourceURLRaw),
              let evidenceLocality = object.value(forKey: "fuelPriceLocality") as? String,
              let priceCountryCode = object.value(forKey: "fuelPriceCountryCode") as? String,
              let priceRegionCode = object.value(forKey: "fuelPriceRegionCode") as? String,
              let priceRequestedLocality = object.value(forKey: "fuelPriceRequestedLocality") as? String,
              let priceLocationResolvedAt = object.value(forKey: "fuelPriceLocationResolvedAt") as? Date,
              let startCountryCode = object.value(forKey: "fuelTripStartCountryCode") as? String,
              let startRegionCode = object.value(forKey: "fuelTripStartRegionCode") as? String,
              let startLocality = object.value(forKey: "fuelTripStartLocality") as? String,
              let endCountryCode = object.value(forKey: "fuelTripEndCountryCode") as? String,
              let endRegionCode = object.value(forKey: "fuelTripEndRegionCode") as? String,
              let endLocality = object.value(forKey: "fuelTripEndLocality") as? String else {
            return false
        }

        let settings = FuelSettings(
            currency: currency,
            pricePerLiter: pricePerLiter,
            source: .officialPublicData,
            capturedAt: capturedAt,
            fuelType: fuelType,
            sourceIdentifier: sourceIdentifier,
            sourceURL: sourceURL,
            locality: evidenceLocality,
            locationEvidence: FuelPriceLocationEvidence(
                countryCode: priceCountryCode,
                regionCode: priceRegionCode,
                locality: priceRequestedLocality,
                resolvedAt: priceLocationResolvedAt
            )
        )
        return FuelPriceGeographyMatcher.verifiedMatch(
            tripID: tripID,
            settings: settings,
            start: TripEndpointLocality(
                countryCode: startCountryCode,
                regionCode: startRegionCode,
                locality: startLocality
            ),
            end: TripEndpointLocality(
                countryCode: endCountryCode,
                regionCode: endRegionCode,
                locality: endLocality
            ),
            matchedAt: matchedAt
        ) != nil
    }

    private static func summary(
        from records: [TripRecord],
        eligibilityByTripID: [UUID: Bool] = [:],
        calendar: Calendar = .current
    ) -> DrivingSummary {
        let candidateTripCount = records.count
        let records = records.filter { record in
            eligibilityByTripID[record.id]
                ?? record.isReliableEnoughForSummary(learningProfile: .insufficientData)
        }
        // Les trajets en tant que passager restent comptes dans les trajets et km,
        // mais sont exclus des notes et de la consommation carburant.
        let driverRecords = records.filter { $0.role != .passagerTransport }
        let scoreEligibleTripCount = driverRecords.compactMap(\.score).count
        let completeScoreTripCount = driverRecords.filter {
            $0.score != nil && $0.scoreVitesse != nil && $0.scoreFluidite != nil && $0.scoreEco != nil
        }.count
        let fuelRecords = driverRecords.filter { $0.fuelLiters != nil }
        let fuelEligibleKm = fuelRecords.reduce(0.0) { $0 + $1.distanceKm }
        let totalFuelLiters = fuelRecords.isEmpty
            ? nil
            : fuelRecords.compactMap(\.fuelLiters).reduce(0, +)
        let fuelLowerBounds = fuelRecords.compactMap(\.fuelLitersLowerBound)
        let totalFuelLowerBound = !fuelRecords.isEmpty && fuelLowerBounds.count == fuelRecords.count
            ? fuelLowerBounds.reduce(0, +)
            : nil
        let fuelUpperBounds = fuelRecords.compactMap(\.fuelLitersUpperBound)
        let totalFuelUpperBound = !fuelRecords.isEmpty && fuelUpperBounds.count == fuelRecords.count
            ? fuelUpperBounds.reduce(0, +)
            : nil
        let costRecords = driverRecords.filter {
            $0.fuelCostMinorUnits != nil && $0.fuelCurrency != nil
        }
        let costSnapshots = costRecords.compactMap { record -> (amount: Int, lower: Int?, upper: Int?, currency: SupportedCurrency, distanceKm: Double)? in
            guard let amount = record.fuelCostMinorUnits,
                  let currency = record.fuelCurrency else {
                return nil
            }
            return (amount, record.fuelCostLowerBoundMinorUnits, record.fuelCostUpperBoundMinorUnits, currency, record.distanceKm)
        }
        let snapshotCurrencies = Set(costSnapshots.map(\.currency))
        let summaryCurrency = !costSnapshots.isEmpty && snapshotCurrencies.count == 1
            ? snapshotCurrencies.first
            : nil
        let snapshotCost = summaryCurrency == nil
            ? nil
            : costSnapshots.reduce(0) { $0 + $1.amount }
        let fuelCostEligibleKm = summaryCurrency == nil
            ? 0
            : costSnapshots.reduce(0.0) { $0 + $1.distanceKm }
        let lowerCostSnapshots = costSnapshots.compactMap(\.lower)
        let upperCostSnapshots = costSnapshots.compactMap(\.upper)
        let snapshotLowerCost = summaryCurrency != nil && lowerCostSnapshots.count == costSnapshots.count
            ? lowerCostSnapshots.reduce(0, +)
            : nil
        let snapshotUpperCost = summaryCurrency != nil && upperCostSnapshots.count == costSnapshots.count
            ? upperCostSnapshots.reduce(0, +)
            : nil

        var nightDurationSec = 0
        var nightTripCount = 0
        for record in records {
            let nightSec = nightOverlapSeconds(
                start: record.startDate,
                end: record.endDate,
                durationSec: record.durationSec,
                calendar: calendar
            )
            if nightSec > 0 {
                nightDurationSec += nightSec
                nightTripCount += 1
            }
        }

        return DrivingSummary(
            candidateTripCount: candidateTripCount,
            includedTripCount: records.count,
            excludedTripCount: candidateTripCount - records.count,
            tripsCount: records.count,
            totalKm: records.reduce(0) { $0 + $1.distanceKm },
            totalDurationSec: records.reduce(0) { $0 + $1.durationSec },
            avgScore: averageScore(driverRecords.compactMap(\.score)),
            avgScoreVitesse: averageScore(driverRecords.compactMap(\.scoreVitesse)),
            avgScoreFluidite: averageScore(driverRecords.compactMap(\.scoreFluidite)),
            avgScoreEco: averageScore(driverRecords.compactMap(\.scoreEco)),
            scoreEligibleTripCount: scoreEligibleTripCount,
            completeScoreTripCount: completeScoreTripCount,
            fuelLiters: totalFuelLiters,
            fuelLitersLowerBound: totalFuelLowerBound,
            fuelLitersUpperBound: totalFuelUpperBound,
            fuelCostMinorUnits: snapshotCost,
            fuelCostLowerBoundMinorUnits: snapshotLowerCost,
            fuelCostUpperBoundMinorUnits: snapshotUpperCost,
            fuelCurrency: summaryCurrency,
            fuelEligibleTripCount: fuelRecords.count,
            fuelCostEligibleTripCount: costSnapshots.count,
            fuelEligibleKm: fuelEligibleKm,
            fuelCostEligibleKm: fuelCostEligibleKm,
            nightDurationSec: nightDurationSec,
            nightTripCount: nightTripCount,
            fuelFCFA: nil,
            pendingSyncCount: records.filter { !$0.synced }.count
        )
    }

    static func nightOverlapSeconds(
        start: Date,
        end: Date,
        durationSec: Int,
        calendar: Calendar = .current
    ) -> Int {
        let startHour = calendar.component(.hour, from: start)
        let endHour = calendar.component(.hour, from: end)
        let isNightStart = startHour >= 19 || startHour < 6
        let isNightEnd = endHour >= 19 || endHour < 6
        if isNightStart && isNightEnd {
            return max(0, durationSec)
        }
        if isNightStart || isNightEnd {
            return max(0, durationSec / 2)
        }
        return 0
    }

    private static func averageScore(_ values: [Int]) -> Int? {
        guard !values.isEmpty else {
            return nil
        }
        return Int((Double(values.reduce(0, +)) / Double(values.count)).rounded())
    }

    /// La decision d'inclusion est figee au moment de la capture dans la
    /// telemetrie. Un profil de qualite degrade plus tard ne doit jamais
    /// reecrire silencieusement l'historique de l'utilisateur.
    private static func summaryEligibilityByTripID(
        tripIDs: [UUID],
        in context: NSManagedObjectContext
    ) throws -> [UUID: Bool] {
        guard !tripIDs.isEmpty else { return [:] }

        let request = NSFetchRequest<NSManagedObject>(entityName: "TripQualityTelemetry")
        request.predicate = NSPredicate(format: "tripId IN %@", tripIDs)
        request.sortDescriptors = [NSSortDescriptor(key: "createdAt", ascending: true)]

        return try context.fetch(request).reduce(into: [:]) { result, object in
            guard let tripID = object.value(forKey: "tripId") as? UUID else { return }
            result[tripID] = object.value(forKey: "includedInSummaryAtDecision") as? Bool ?? false
        }
    }

    private static func defaultFuelProfile(for vehicleType: VehicleType) -> VehicleFuelProfile? {
        guard vehicleType == .velo else {
            return nil
        }

        return VehicleFuelCatalog.profile(vehicleType: vehicleType, brand: "", model: "")
    }

    private static func optionalInt(_ value: Any?) -> Int? {
        if let value = value as? Int {
            return value
        }
        if let value = value as? Int64 {
            return Int(value)
        }
        if let value = value as? NSNumber {
            return value.intValue
        }
        return nil
    }

    private static func setOptionalInt(_ value: Int?, forKey key: String, on object: NSManagedObject) {
        if let value {
            object.setValue(Int64(value), forKey: key)
        } else {
            object.setValue(nil, forKey: key)
        }
    }

    private static func encodedPolyline(from samples: [LocationSample]) -> Data? {
        let points = TripMetricsCalculator.validRoutePoints(from: samples)
        return try? JSONEncoder().encode(points)
    }

    private static func decodedPolyline(from data: Data?) -> [TripRoutePoint] {
        guard let data else {
            return []
        }
        return (try? JSONDecoder().decode([TripRoutePoint].self, from: data)) ?? []
    }

    private static func encodedQualityReasonCodes(_ reasonCodes: [TripQualityReasonCode]) -> String {
        reasonCodes.map(\.rawValue).joined(separator: ",")
    }

    private static func decodedQualityReasonCodes(from rawValue: String?) -> [TripQualityReasonCode] {
        guard let rawValue, !rawValue.isEmpty else {
            return [.legacyUnverified]
        }

        let reasonCodes = rawValue
            .split(separator: ",")
            .compactMap { TripQualityReasonCode(rawValue: String($0)) }
        return reasonCodes.isEmpty ? [.legacyUnverified] : reasonCodes
    }

    private static func fetchQualityTelemetryEvents(
        limit: Int,
        in context: NSManagedObjectContext
    ) throws -> [TripQualityTelemetryRecord] {
        let request = NSFetchRequest<NSManagedObject>(entityName: "TripQualityTelemetry")
        request.sortDescriptors = [NSSortDescriptor(key: "createdAt", ascending: false)]
        if limit > 0 {
            request.fetchLimit = limit
        }
        return try context.fetch(request).compactMap(Self.qualityTelemetryRecord(from:))
    }

    private static func qualityTelemetryRecord(from object: NSManagedObject) -> TripQualityTelemetryRecord? {
        guard let id = object.value(forKey: "id") as? UUID,
              let createdAt = object.value(forKey: "createdAt") as? Date,
              let decisionSourceRaw = object.value(forKey: "decisionSource") as? String,
              let decisionSource = TripQualityDecisionSource(rawValue: decisionSourceRaw),
              let vehicleTypeRaw = object.value(forKey: "vehicleType") as? String,
              let vehicleType = VehicleType(rawValue: vehicleTypeRaw),
              let qualityConfidenceRaw = object.value(forKey: "qualityConfidence") as? String,
              let qualityConfidence = TripQualityConfidence(rawValue: qualityConfidenceRaw) else {
            return nil
        }

        return TripQualityTelemetryRecord(
            id: id,
            tripId: object.value(forKey: "tripId") as? UUID,
            createdAt: createdAt,
            decisionSource: decisionSource,
            vehicleType: vehicleType,
            qualityScore: optionalInt(object.value(forKey: "qualityScore")) ?? 0,
            qualityConfidence: qualityConfidence,
            qualityReasonCodes: decodedQualityReasonCodes(from: object.value(forKey: "qualityReasonCodes") as? String),
            acceptedForStorage: object.value(forKey: "acceptedForStorage") as? Bool ?? false,
            includedInSummaryAtDecision: object.value(forKey: "includedInSummaryAtDecision") as? Bool ?? false,
            sampleCount: optionalInt(object.value(forKey: "sampleCount")) ?? 0,
            gpsAccuracyAvg: object.value(forKey: "gpsAccuracyAvg") as? Double ?? -1,
            gpsAccuracyP95: object.value(forKey: "gpsAccuracyP95") as? Double ?? -1,
            rejectedSegmentCount: optionalInt(object.value(forKey: "rejectedSegmentCount")) ?? 0,
            validSegmentCount: optionalInt(object.value(forKey: "validSegmentCount")) ?? 0,
            maxSampleGapSec: object.value(forKey: "maxSampleGapSec") as? Double ?? 0,
            p95SampleGapSec: object.value(forKey: "p95SampleGapSec") as? Double ?? 0,
            coverageRatio: object.value(forKey: "coverageRatio") as? Double ?? 0,
            burstCount: optionalInt(object.value(forKey: "burstCount")) ?? 0,
            formulaVersion: object.value(forKey: "formulaVersion") as? String ?? "unknown",
            synced: object.value(forKey: "synced") as? Bool ?? false
        )
    }

    private static func insertQualityTelemetry(
        tripId: UUID?,
        report qualityReport: TripQualityReport,
        vehicleType: VehicleType,
        sampleCount: Int,
        source: TripQualityDecisionSource,
        acceptedForStorage: Bool,
        in context: NSManagedObjectContext
    ) {
        let object = NSManagedObject(entity: entity(named: "TripQualityTelemetry", in: context), insertInto: context)
        object.setValue(UUID(), forKey: "id")
        object.setValue(tripId, forKey: "tripId")
        object.setValue(Date(), forKey: "createdAt")
        object.setValue(source.rawValue, forKey: "decisionSource")
        object.setValue(vehicleType.rawValue, forKey: "vehicleType")
        object.setValue(Int64(qualityReport.score), forKey: "qualityScore")
        object.setValue(qualityReport.confidence.rawValue, forKey: "qualityConfidence")
        object.setValue(encodedQualityReasonCodes(qualityReport.reasonCodes), forKey: "qualityReasonCodes")
        object.setValue(acceptedForStorage, forKey: "acceptedForStorage")
        object.setValue(qualityReport.isReliableEnoughForSummary(learningProfile: .insufficientData), forKey: "includedInSummaryAtDecision")
        object.setValue(Int64(sampleCount), forKey: "sampleCount")
        object.setValue(qualityReport.gpsAccuracyAvg, forKey: "gpsAccuracyAvg")
        object.setValue(qualityReport.gpsAccuracyP95, forKey: "gpsAccuracyP95")
        object.setValue(Int64(qualityReport.rejectedSegmentCount), forKey: "rejectedSegmentCount")
        object.setValue(Int64(qualityReport.validSegmentCount), forKey: "validSegmentCount")
        object.setValue(qualityReport.maxSampleGapSec, forKey: "maxSampleGapSec")
        object.setValue(qualityReport.p95SampleGapSec, forKey: "p95SampleGapSec")
        object.setValue(qualityReport.coverageRatio, forKey: "coverageRatio")
        object.setValue(Int64(qualityReport.burstCount), forKey: "burstCount")
        object.setValue(qualityReport.formulaVersion, forKey: "formulaVersion")
        object.setValue(false, forKey: "synced")
    }

    private static func vehicleType(from object: NSManagedObject) -> VehicleType? {
        guard let vehicleTypeRaw = object.value(forKey: "vehicleType") as? String else {
            return nil
        }
        return VehicleType(rawValue: vehicleTypeRaw)
    }

    private static func recalculatedQualityReport(for object: NSManagedObject) -> TripQualityReport? {
        guard let id = object.value(forKey: "id") as? UUID,
              let startDate = object.value(forKey: "startDate") as? Date,
              let endDate = object.value(forKey: "endDate") as? Date,
              let vehicleType = vehicleType(from: object) else {
            return nil
        }

        let routePoints = decodedPolyline(from: object.value(forKey: "polyline") as? Data)
        guard !routePoints.isEmpty else {
            return nil
        }

        let samples = samples(from: routePoints)
        let distanceMeters = ((object.value(forKey: "distanceKm") as? Double) ?? 0) * 1_000
        let completedTrip = CompletedDetectedTrip(
            id: id,
            startedAt: startDate,
            endedAt: endDate,
            distanceMeters: distanceMeters,
            sampleCount: samples.count
        )
        return TripQualityEngine.report(
            completedTrip: completedTrip,
            samples: samples,
            vehicleType: vehicleType
        )
    }

    private static func applyRecalculatedTripMetrics(
        samples: [LocationSample],
        vehicleType: VehicleType,
        durationSec: Int,
        to object: NSManagedObject
    ) {
        guard let distanceMeters = TripMetricsCalculator.distanceMetric(samples: samples, vehicleType: vehicleType).value else {
            return
        }

        let distanceKm = distanceMeters / 1_000
        object.setValue(distanceKm, forKey: "distanceKm")
        object.setValue(Int64(max(0, durationSec)), forKey: "durationSec")
        object.setValue(durationSec > 0 ? distanceKm / (Double(durationSec) / 3_600) : 0, forKey: "avgSpeedKmh")
        object.setValue(
            maxSpeedForStorage(
                samples: samples,
                vehicleType: vehicleType,
                existingValue: object.value(forKey: "maxSpeedKmh") as? Double
            ),
            forKey: "maxSpeedKmh"
        )
    }

    private static func maxSpeedForStorage(
        samples: [LocationSample],
        vehicleType: VehicleType,
        existingValue: Double?
    ) -> Double {
        if let reliableMaxSpeed = TripMetricsCalculator.maxSpeedMetric(
            samples: samples,
            vehicleType: vehicleType
        ).value {
            return reliableMaxSpeed
        }

        if let legacyMaxSpeed = legacyDisplayMaxSpeed(samples: samples, vehicleType: vehicleType) {
            return legacyMaxSpeed
        }

        let fallback = existingValue ?? 0
        return fallback.isFinite && fallback > 0 ? fallback : 0
    }

    private static func legacyDisplayMaxSpeed(
        samples: [LocationSample],
        vehicleType: VehicleType
    ) -> Double? {
        let maximumReasonableSpeed = TripReliabilityRules.maximumReasonableSpeedKmh(for: vehicleType)
        let speeds = samples.compactMap { sample -> Double? in
            guard TripReliabilityRules.isValidSpeedAccuracy(sample.horizontalAccuracy),
                  sample.speedKmh.isFinite,
                  sample.speedKmh >= 0,
                  sample.speedKmh <= maximumReasonableSpeed else {
                return nil
            }
            return sample.speedKmh
        }

        return speeds.max()
    }

    private static func applyQualityReport(_ qualityReport: TripQualityReport, to object: NSManagedObject) {
        object.setValue(Int64(qualityReport.score), forKey: "qualityScore")
        object.setValue(qualityReport.confidence.rawValue, forKey: "qualityConfidence")
        object.setValue(encodedQualityReasonCodes(qualityReport.reasonCodes), forKey: "qualityReasonCodes")
        object.setValue(Int64(qualityReport.activeDurationSec), forKey: "activeDurationSec")
        object.setValue(Int64(qualityReport.stationaryTailSec), forKey: "stationaryTailSec")
        object.setValue(qualityReport.gpsAccuracyAvg, forKey: "gpsAccuracyAvg")
        object.setValue(qualityReport.gpsAccuracyP95, forKey: "gpsAccuracyP95")
        object.setValue(Int64(qualityReport.rejectedSegmentCount), forKey: "rejectedSegmentCount")
        object.setValue(Int64(qualityReport.validSegmentCount), forKey: "validSegmentCount")
        object.setValue(qualityReport.maxSampleGapSec, forKey: "maxSampleGapSec")
        object.setValue(qualityReport.p95SampleGapSec, forKey: "p95SampleGapSec")
        object.setValue(qualityReport.coverageRatio, forKey: "coverageRatio")
        object.setValue(Int64(qualityReport.burstCount), forKey: "burstCount")
        object.setValue(qualityReport.motionAgreementRate, forKey: "motionAgreementRate")
        object.setValue(qualityReport.formulaVersion, forKey: "qualityFormulaVersion")
    }

    private static func samples(from routePoints: [TripRoutePoint]) -> [LocationSample] {
        routePoints.map { point in
            LocationSample(
                timestamp: point.timestamp,
                latitude: point.latitude,
                longitude: point.longitude,
                speedKmh: point.speedKmh,
                horizontalAccuracy: point.horizontalAccuracy,
                speedAccuracy: point.speedAccuracy,
                altitudeMeters: point.altitudeMeters,
                verticalAccuracy: point.verticalAccuracy,
                receivedAt: point.receivedAt
            )
        }
    }
}

private extension TripRecord {
    func isReliableEnoughForSummary(learningProfile: TripQualityLearningProfile) -> Bool {
        TripQualityReport(
            score: qualityScore,
            confidence: qualityConfidence,
            reasonCodes: qualityReasonCodes,
            activeDurationSec: activeDurationSec,
            stationaryTailSec: stationaryTailSec,
            gpsAccuracyAvg: gpsAccuracyAvg,
            gpsAccuracyP95: gpsAccuracyP95,
            rejectedSegmentCount: rejectedSegmentCount,
            validSegmentCount: validSegmentCount,
            maxSampleGapSec: maxSampleGapSec,
            p95SampleGapSec: p95SampleGapSec,
            coverageRatio: coverageRatio,
            burstCount: burstCount,
            motionAgreementRate: motionAgreementRate,
            formulaVersion: qualityFormulaVersion
        ).isReliableEnoughForSummary(learningProfile: learningProfile)
    }
}

private extension TripQualityReport {
    func isReliableEnoughForSummary(learningProfile: TripQualityLearningProfile) -> Bool {
        switch confidence {
        case .reliable:
            return score >= learningProfile.minimumSummaryQualityScore
        case .partial:
            return score >= learningProfile.minimumSummaryQualityScore
        case .needsReview, .rejected:
            return false
        }
    }
}
