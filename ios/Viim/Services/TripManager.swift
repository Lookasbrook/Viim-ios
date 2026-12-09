import Foundation

enum TripPersistenceOutcome: Equatable {
    case persisted
    case duplicate
    case rejected(String)
    case failedRetryable(String)

    var status: String {
        switch self {
        case .persisted: "persisted"
        case .duplicate: "duplicate"
        case .rejected: "rejected"
        case .failedRetryable: "failedRetryable"
        }
    }

    var reason: String {
        switch self {
        case .persisted, .duplicate: "none"
        case .rejected(let reason), .failedRetryable(let reason): reason
        }
    }

    var shouldDeleteJournal: Bool {
        switch self {
        case .persisted, .duplicate, .rejected: true
        case .failedRetryable: false
        }
    }
}

@MainActor
final class TripManager: ObservableObject, TripFuelCostPersisting {
    @Published private(set) var todayTrips: [TripRecord] = []
    @Published private(set) var recentTrips: [TripRecord] = []
    @Published private(set) var todaySummary: DrivingSummary = .empty
    @Published private(set) var last7DaysSummary: DrivingSummary = .empty
    @Published private(set) var previous7DaysSummary: DrivingSummary = .empty
    @Published private(set) var last30DaysSummary: DrivingSummary = .empty
    @Published private(set) var hasPersistenceError = false
    @Published private(set) var lastPersistenceOutcome: TripPersistenceOutcome?

    private let store: TripStore
    private let fuelFillUpStore: FuelFillUpStore

    init(store: TripStore, fuelFillUpStore: FuelFillUpStore? = nil) {
        self.store = store
        self.fuelFillUpStore = fuelFillUpStore ?? FuelFillUpStore(context: store.context)
        recalculateHistoricalQualityReports()
        repairStoredMaxSpeedValues()
        refresh()
    }

    func fuelCalibration(for profile: UserProfile?) -> FuelCalibrationEvidence? {
        guard let profile else { return nil }
        return try? fuelFillUpStore.calibration(
            for: profile,
            baseProfile: VehicleFuelCatalog.profile(for: profile)
        )
    }

    func fuelFillUps(for profile: UserProfile, limit: Int = 20) throws -> [FuelFillUpRecord] {
        try fuelFillUpStore.records(for: profile, limit: limit)
    }

    func calibratedFuelProfile(for profile: UserProfile) -> VehicleFuelProfile? {
        guard let baseProfile = VehicleFuelCatalog.profile(for: profile),
              let calibration = try? fuelFillUpStore.calibration(
                for: profile,
                baseProfile: baseProfile
              ) else {
            return VehicleFuelCatalog.profile(for: profile)
        }
        return VehicleFuelProfile(
            vehicleType: baseProfile.vehicleType,
            fuelType: profile.fuelType ?? baseProfile.fuelType,
            canonicalName: baseProfile.canonicalName,
            litersPer100Km: calibration.litersPer100Km,
            confidence: .partial,
            sourceIdentifier: calibration.sourceIdentifier,
            referenceResolution: .calibratedFullTank,
            calibrationEvidence: calibration
        )
    }

    @discardableResult
    func recordFullTankFillUp(
        profile: UserProfile,
        odometerKm: Double,
        liters: Double,
        fullTankConfirmed: Bool,
        occurredAt: Date = Date()
    ) throws -> FuelFillUpRecord {
        let record = try fuelFillUpStore.recordFullTank(
            profile: profile,
            odometerKm: odometerKm,
            liters: liters,
            fullTankConfirmed: fullTankConfirmed,
            occurredAt: occurredAt
        )
        ViimDiagnostics.log(
            "fuel.fillUp.saved vehicle=\(record.vehicleIdentity) odometerKm=\(Int(record.odometerKm)) liters=\(String(format: "%.2f", record.liters))"
        )
        return record
    }

    @discardableResult
    func deleteLatestFullTankFillUp(profile: UserProfile) throws -> FuelFillUpRecord? {
        let deleted = try fuelFillUpStore.deleteLatestRecord(for: profile)
        if let deleted {
            ViimDiagnostics.log(
                "fuel.fillUp.deleted vehicle=\(deleted.vehicleIdentity) odometerKm=\(Int(deleted.odometerKm))"
            )
        }
        return deleted
    }

    func refresh() {
        do {
            let now = Date()
            let calendar = Calendar.current
            let sevenDaysAgo = calendar.date(byAdding: .day, value: -7, to: now) ?? now
            let fourteenDaysAgo = calendar.date(byAdding: .day, value: -14, to: now) ?? now
            todayTrips = try store.fetchTrips(
                since: calendar.startOfDay(for: now)
            )
            recentTrips = try store.fetchTrips()
            todaySummary = try store.fetchTodaySummary()
            last7DaysSummary = try store.fetchSummary(from: sevenDaysAgo, to: now)
            previous7DaysSummary = try store.fetchSummary(from: fourteenDaysAgo, to: sevenDaysAgo)
            last30DaysSummary = try store.fetchLast30DaysSummary()
            hasPersistenceError = false
        } catch {
            hasPersistenceError = true
        }
    }

    @discardableResult
    func updateTripRole(_ role: TripRole, for tripID: UUID) -> Bool {
        do {
            let updated = try store.updateRole(role, for: tripID)
            if updated {
                ViimDiagnostics.log("trip.role.updated id=\(tripID.uuidString) role=\(role.rawValue)")
                refresh()
            }
            return updated
        } catch {
            hasPersistenceError = true
            return false
        }
    }

    private func recalculateHistoricalQualityReports() {
        do {
            let updatedCount = try store.recalculateLegacyQualityReports()
            if updatedCount > 0 {
                ViimDiagnostics.log("trip.quality.recalculated count=\(updatedCount)")
            }
        } catch {
            hasPersistenceError = true
            ViimDiagnostics.log("trip.quality.recalculation.failed")
        }
    }

    private func repairStoredMaxSpeedValues() {
        do {
            let updatedCount = try store.repairStoredMaxSpeedValues()
            if updatedCount > 0 {
                ViimDiagnostics.log("trip.maxSpeed.repaired count=\(updatedCount)")
            }
        } catch {
            hasPersistenceError = true
            ViimDiagnostics.log("trip.maxSpeed.repair.failed")
        }
    }

    /// Kilometrage courant du vehicule : base declaree a l'inscription (ou
    /// re-declaree dans le profil) + km des trajets valides depuis cette date.
    func currentOdometerKm(profile: UserProfile?) -> Double? {
        guard let profile, let baselineKm = profile.odometerBaselineKm else {
            return nil
        }

        let summary = try? store.fetchSummary(since: profile.odometerBaselineDate)
        return baselineKm + (summary?.totalKm ?? 0)
    }

    @discardableResult
    func persistVerifiedOfficialFuelCost(
        tripID: UUID,
        settings: FuelSettings,
        match: VerifiedFuelPriceGeographyMatch
    ) throws -> Bool {
        let updated = try store.applyVerifiedOfficialFuelCost(
            tripID: tripID,
            settings: settings,
            match: match
        )
        if updated {
            ViimDiagnostics.log(
                "trip.fuelCost.enriched id=\(tripID.uuidString) version=\(match.version)"
            )
            refresh()
        }
        return updated
    }

    @discardableResult
    func persistCompletedTrip(
        _ completedTrip: CompletedDetectedTrip,
        samples: [LocationSample],
        vehicleType: VehicleType,
        fuelProfile: VehicleFuelProfile? = nil,
        fuelSettings: FuelSettings? = nil
    ) -> TripPersistenceOutcome {
        do {
            guard !store.tripExists(id: completedTrip.id) else {
                refresh()
                lastPersistenceOutcome = .duplicate
                return .duplicate
            }

            let qualityReport = TripQualityEngine.report(
                completedTrip: completedTrip,
                samples: samples,
                vehicleType: vehicleType
            )

            let persistability = TripMetricsCalculator.persistabilityMetric(
                completedTrip: completedTrip,
                samples: samples,
                vehicleType: vehicleType
            )
            guard persistability.value == true else {
                ViimDiagnostics.log("trip.persist.skipped reason=\(persistability.reasonCode.rawValue)")
                try store.recordQualityDecision(
                    tripId: completedTrip.id,
                    report: qualityReport,
                    vehicleType: vehicleType,
                    sampleCount: samples.count,
                    source: .liveRejected,
                    acceptedForStorage: false
                )
                refresh()
                let outcome = TripPersistenceOutcome.rejected(persistability.reasonCode.rawValue)
                lastPersistenceOutcome = outcome
                return outcome
            }

            guard qualityReport.shouldPersist else {
                let reasonCodes = qualityReport.reasonCodes.map(\.rawValue).joined(separator: ",")
                ViimDiagnostics.log("trip.persist.skipped quality=\(qualityReport.confidence.rawValue) reasons=\(reasonCodes)")
                try store.recordQualityDecision(
                    tripId: completedTrip.id,
                    report: qualityReport,
                    vehicleType: vehicleType,
                    sampleCount: samples.count,
                    source: .liveRejected,
                    acceptedForStorage: false
                )
                refresh()
                let outcome = TripPersistenceOutcome.rejected(reasonCodes)
                lastPersistenceOutcome = outcome
                return outcome
            }

            let scores = ScoreEngine.scores(
                for: completedTrip,
                samples: samples,
                vehicleType: vehicleType
            )
            try store.insertCompletedTrip(
                completedTrip,
                samples: samples,
                vehicleType: vehicleType,
                isCalibration: false,
                scores: scores,
                fuelProfile: fuelProfile,
                fuelSettings: fuelSettings,
                qualityReport: qualityReport
            )
            ViimDiagnostics.log("trip.persisted distanceMeters=\(Int(completedTrip.distanceMeters)) samples=\(completedTrip.sampleCount) score=\(scores.score ?? -1) quality=\(qualityReport.score)")
            refresh()
            lastPersistenceOutcome = .persisted
            return .persisted
        } catch {
            hasPersistenceError = true
            ViimDiagnostics.log("trip.persist.failed")
            let outcome = TripPersistenceOutcome.failedRetryable("coreDataSave")
            lastPersistenceOutcome = outcome
            return outcome
        }
    }
}

enum DrivingValueFormatter {
    static func distanceText(kilometers: Double) -> String {
        String.localizedStringWithFormat(
            NSLocalizedString("format.distance.km", comment: ""),
            kilometers
        )
    }

    static func durationText(seconds: Int) -> String {
        if seconds >= 3_600 {
            let hours = seconds / 3_600
            let minutes = (seconds % 3_600) / 60
            return String.localizedStringWithFormat(
                NSLocalizedString("format.duration.hoursMinutes", comment: ""),
                hours,
                minutes
            )
        }

        return String.localizedStringWithFormat(
            NSLocalizedString("format.duration.minutes", comment: ""),
            max(0, seconds / 60)
        )
    }

    static func speedText(kmh: Double) -> String {
        String.localizedStringWithFormat(
            NSLocalizedString("format.speed.kmh", comment: ""),
            kmh
        )
    }

    static func speedText(_ metric: ReliableMetric<Double>) -> String {
        guard let value = metric.value else {
            return NSLocalizedString("format.score.empty", comment: "")
        }

        return speedText(kmh: value)
    }

    static func scoreText(_ score: Int?) -> String {
        score.map(String.init) ?? NSLocalizedString("format.score.empty", comment: "")
    }

    static func scoreText(_ metric: ReliableMetric<Int>) -> String {
        guard let value = metric.value else {
            return NSLocalizedString("format.score.empty", comment: "")
        }

        return String(value)
    }

    static func fcfaText(_ amount: Int?) -> String {
        guard let amount else {
            return NSLocalizedString("format.money.unavailable", comment: "")
        }

        let formattedAmount = amount.formatted(.number.grouping(.automatic).locale(Locale(identifier: "fr_BF")))
        return String.localizedStringWithFormat(
            NSLocalizedString("format.money.fcfa", comment: ""),
            formattedAmount
        )
    }

    static func fcfaText(_ metric: ReliableMetric<Int>) -> String {
        guard let amount = metric.value else {
            return NSLocalizedString("format.money.unavailable", comment: "")
        }

        return fcfaText(amount)
    }

    static func moneyText(
        _ metric: ReliableMetric<Int>,
        currency: SupportedCurrency,
        locale: Locale = .current
    ) -> String {
        guard let minorUnits = metric.value else {
            return NSLocalizedString("format.money.unavailable", comment: "")
        }

        return moneyText(minorUnits: minorUnits, currency: currency, locale: locale)
    }

    static func moneyRangeText(
        lowerMinorUnits: Int?,
        upperMinorUnits: Int?,
        currency: SupportedCurrency,
        locale: Locale = .current
    ) -> String? {
        guard let lowerMinorUnits,
              let upperMinorUnits,
              lowerMinorUnits >= 0,
              upperMinorUnits >= lowerMinorUnits else {
            return nil
        }
        return "\(moneyText(minorUnits: lowerMinorUnits, currency: currency, locale: locale))–\(moneyText(minorUnits: upperMinorUnits, currency: currency, locale: locale))"
    }

    static func moneyText(
        minorUnits: Int,
        currency: SupportedCurrency,
        locale: Locale = .current
    ) -> String {
        if currency == .xof {
            let formattedAmount = minorUnits.formatted(.number.grouping(.automatic).locale(Locale(identifier: "fr_BF")))
            return "\(formattedAmount) FCFA"
        }
        if currency == .cad {
            let majorUnits = Double(minorUnits) / currency.minorUnitScale
            let formatter = NumberFormatter()
            formatter.locale = locale
            formatter.numberStyle = .currency
            formatter.currencyCode = "CAD"
            formatter.currencySymbol = "$"
            formatter.minimumFractionDigits = 2
            formatter.maximumFractionDigits = 2
            return formatter.string(from: NSNumber(value: majorUnits)) ?? String(format: "%.2f $", majorUnits)
        }
        let majorUnits = Double(minorUnits) / currency.minorUnitScale
        let formatter = NumberFormatter()
        formatter.locale = locale
        formatter.numberStyle = .currencyISOCode
        formatter.currencyCode = currency.rawValue
        formatter.minimumFractionDigits = currency.fractionDigits
        formatter.maximumFractionDigits = currency.fractionDigits
        return formatter.string(from: NSNumber(value: majorUnits)) ?? "\(currency.rawValue) \(majorUnits)"
    }

    static func routePointsText(_ count: Int) -> String {
        String.localizedStringWithFormat(
            NSLocalizedString("format.route.points", comment: ""),
            count
        )
    }

    static func coordinatesText(latitude: Double, longitude: Double) -> String {
        String.localizedStringWithFormat(
            NSLocalizedString("format.coordinates", comment: ""),
            latitude,
            longitude
        )
    }

    static func elevationText(gainMeters: Double, lossMeters: Double) -> String {
        String.localizedStringWithFormat(
            NSLocalizedString("format.elevation", comment: ""),
            gainMeters,
            lossMeters
        )
    }

    static func tripDateText(_ date: Date) -> String {
        date.formatted(.dateTime.day().month(.wide).hour().minute().locale(.current))
    }
}

// MARK: - DrivingInsights (indicateurs & conseils dynamiques sans jargon)

enum DrivingCriterionKind: Equatable {
    case speed
    case smoothness
    case eco
}

struct DrivingWeeklyComparison: Equatable {
    let tripsDelta: Int
    let kmDelta: Int
    let scoreDelta: Int?
    let costDeltaMinorUnits: Int?
    let currency: SupportedCurrency?
}

struct DrivingAdviceResult: Equatable {
    let title: String
    let message: String
    let highlightedCriterion: DrivingCriterionKind?
}

enum DrivingInsights {
    static let minimumTripsPerWeekForTrend = 3

    static func litersPer100Km(summary: DrivingSummary) -> Double? {
        guard let liters = summary.fuelLiters,
              liters >= 0,
              summary.fuelEligibleKm >= 1.0 else {
            return nil
        }
        return (liters / summary.fuelEligibleKm) * 100.0
    }

    static func averageCostPerTripMinorUnits(summary: DrivingSummary) -> Int? {
        guard let cost = summary.fuelCostMinorUnits,
              summary.fuelCostEligibleTripCount > 0 else {
            return nil
        }
        return Int((Double(cost) / Double(summary.fuelCostEligibleTripCount)).rounded())
    }

    static func averageCostPer100KmMinorUnits(summary: DrivingSummary) -> Int? {
        guard let cost = summary.fuelCostMinorUnits,
              summary.fuelCostEligibleKm >= 1.0 else {
            return nil
        }
        return Int(((Double(cost) / summary.fuelCostEligibleKm) * 100.0).rounded())
    }

    static func averageSpeedKmh(summary: DrivingSummary) -> Double? {
        guard summary.totalKm > 0, summary.totalDurationSec >= 60 else {
            return nil
        }
        let hours = Double(summary.totalDurationSec) / 3_600.0
        guard hours > 0 else { return nil }
        return summary.totalKm / hours
    }

    static func averageDistanceKm(summary: DrivingSummary) -> Double? {
        guard summary.tripsCount > 0 else {
            return nil
        }
        return summary.totalKm / Double(summary.tripsCount)
    }

    static func nightSharePercent(summary: DrivingSummary) -> Int? {
        guard summary.totalDurationSec > 0 else {
            return nil
        }
        let ratio = min(max(Double(summary.nightDurationSec) / Double(summary.totalDurationSec), 0), 1)
        return Int((ratio * 100.0).rounded())
    }

    static func weeklyComparison(
        current7Days: DrivingSummary,
        previous7Days: DrivingSummary
    ) -> DrivingWeeklyComparison? {
        guard current7Days.tripsCount >= minimumTripsPerWeekForTrend,
              previous7Days.tripsCount >= minimumTripsPerWeekForTrend else {
            return nil
        }
        let scoreDelta: Int? = {
            guard let curr = current7Days.avgScore, let prev = previous7Days.avgScore else {
                return nil
            }
            return curr - prev
        }()
        let costDelta: Int?
        let currency: SupportedCurrency?
        if let currCost = current7Days.fuelCostMinorUnits,
           let prevCost = previous7Days.fuelCostMinorUnits,
           let currCurr = current7Days.fuelCurrency,
           currCurr == previous7Days.fuelCurrency {
            costDelta = currCost - prevCost
            currency = currCurr
        } else {
            costDelta = nil
            currency = nil
        }
        return DrivingWeeklyComparison(
            tripsDelta: current7Days.tripsCount - previous7Days.tripsCount,
            kmDelta: Int((current7Days.totalKm - previous7Days.totalKm).rounded()),
            scoreDelta: scoreDelta,
            costDeltaMinorUnits: costDelta,
            currency: currency
        )
    }

    static func weakestCriterion(
        speedScore: Int?,
        smoothnessScore: Int?,
        ecoScore: Int?
    ) -> DrivingCriterionKind? {
        let candidates: [(DrivingCriterionKind, Int)] = [
            speedScore.map { (.speed, $0) },
            smoothnessScore.map { (.smoothness, $0) },
            ecoScore.map { (.eco, $0) }
        ].compactMap { $0 }
        guard let lowest = candidates.min(by: { $0.1 < $1.1 }), lowest.1 < 85 else {
            return nil
        }
        return lowest.0
    }

    static func dynamicAdvice(
        summary: DrivingSummary,
        speedScore: Int?,
        vehicleType: VehicleType?
    ) -> DrivingAdviceResult {
        let weakest = weakestCriterion(
            speedScore: speedScore,
            smoothnessScore: summary.avgScoreFluidite,
            ecoScore: summary.avgScoreEco
        )
        let nightPct = nightSharePercent(summary: summary) ?? 0
        let litersPer100 = litersPer100Km(summary: summary)
        let isMoto = vehicleType == .moto || vehicleType == .velo

        switch weakest {
        case .speed:
            return DrivingAdviceResult(
                title: "Conseil du moment",
                message: isMoto
                    ? "Modérez votre allure aux carrefours pour garder plus de marge."
                    : "Lissez votre vitesse sur les grands axes pour gagner en sérénité.",
                highlightedCriterion: .speed
            )
        case .smoothness:
            return DrivingAdviceResult(
                title: "Conseil du moment",
                message: isMoto
                    ? "Anticipez les arrêts et freinez plus tôt en douceur."
                    : "Relâchez l'accélérateur tôt avant les feux pour éviter les à-coups.",
                highlightedCriterion: .smoothness
            )
        case .eco:
            return DrivingAdviceResult(
                title: "Conseil du moment",
                message: "Accélérez progressivement au démarrage pour économiser du carburant.",
                highlightedCriterion: .eco
            )
        case nil:
            if nightPct >= 30 {
                return DrivingAdviceResult(
                    title: "Trajets de nuit fréquents",
                    message: isMoto
                        ? "Vérifiez vos feux et portez des bandes visibles entre 19 h et 6 h."
                        : "Gardez vos distances entre 19 h et 6 h face aux deux-roues peu éclairés.",
                    highlightedCriterion: nil
                )
            }
            if let litersPer100, (isMoto && litersPer100 >= 4.0) || (!isMoto && litersPer100 >= 10.5) {
                return DrivingAdviceResult(
                    title: "Budget carburant",
                    message: "Vérifiez la pression des pneus pour réduire votre consommation.",
                    highlightedCriterion: nil
                )
            }
            if summary.tripsCount == 0 {
                return DrivingAdviceResult(
                    title: "Prêt pour vos trajets",
                    message: "Roulez normalement : vos chiffres et conseils apparaissent dès les premiers trajets.",
                    highlightedCriterion: nil
                )
            }
            return DrivingAdviceResult(
                title: "Belle régularité",
                message: "Gardez cette allure régulière et continuez à anticiper aux intersections.",
                highlightedCriterion: nil
            )
        }
    }
}
