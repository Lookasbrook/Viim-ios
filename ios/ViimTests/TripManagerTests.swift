import CoreLocation
import XCTest
@testable import Viim

@MainActor
final class TripManagerTests: XCTestCase {
    func testPersistedTripIsScoredImmediatelyAndNotLearningBlocked() throws {
        let persistenceController = PersistenceController(inMemory: true)
        let store = TripStore(context: persistenceController.container.viewContext)
        let manager = TripManager(store: store)
        let start = Date().addingTimeInterval(-600)
        let trip = CompletedDetectedTrip(
            id: UUID(),
            startedAt: start,
            endedAt: Date(),
            distanceMeters: 1_200,
            sampleCount: 5
        )

        let outcome = manager.persistCompletedTrip(
            trip,
            samples: (0...60).map { index in
                sample(
                    latitude: 12.3714 + Double(index) * 0.008 / 60,
                    longitude: -1.5197 + Double(index) * 0.008 / 60,
                    speed: 6,
                    timestamp: start.addingTimeInterval(Double(index) * 10)
                )
            },
            vehicleType: .moto
        )

        let savedTrip = try XCTUnwrap(store.fetchRecentTrips(limit: 1).first)

        XCTAssertEqual(manager.todayTrips.map(\.id), [trip.id])
        XCTAssertFalse(savedTrip.isCalibration)
        XCTAssertNotNil(savedTrip.score)
        XCTAssertEqual(manager.todaySummary.avgScore, savedTrip.score)
        XCTAssertEqual(outcome, .persisted)
    }

    func testImpossibleGpsJumpIsNotPersistedAndDoesNotIncrementTripCount() throws {
        let persistenceController = PersistenceController(inMemory: true)
        let store = TripStore(context: persistenceController.container.viewContext)
        let manager = TripManager(store: store)
        let start = Date().addingTimeInterval(-600)
        let trip = CompletedDetectedTrip(
            id: UUID(),
            startedAt: start,
            endedAt: Date(),
            distanceMeters: 12_000,
            sampleCount: 2
        )

        let outcome = manager.persistCompletedTrip(
            trip,
            samples: impossibleJumpSamples(start: start),
            vehicleType: .moto
        )

        XCTAssertTrue(try store.fetchRecentTrips(limit: 1).isEmpty)
        XCTAssertEqual(manager.todaySummary.tripsCount, 0)
        XCTAssertEqual(manager.todaySummary.totalKm, 0)
        XCTAssertNil(manager.todaySummary.avgScore)
        guard case .rejected = outcome else {
            return XCTFail("Expected an explicit rejection outcome")
        }
    }

    func testHistoricalTripIsAvailableInRecentTripsButNotTodayTrips() throws {
        let persistenceController = PersistenceController(inMemory: true)
        let store = TripStore(context: persistenceController.container.viewContext)
        let manager = TripManager(store: store)
        let start = Calendar.current.date(byAdding: .day, value: -2, to: Date())!.addingTimeInterval(-600)
        let trip = CompletedDetectedTrip(
            id: UUID(),
            startedAt: start,
            endedAt: start.addingTimeInterval(600),
            distanceMeters: 1_200,
            sampleCount: 5
        )

        XCTAssertEqual(
            manager.persistCompletedTrip(
                trip,
                samples: samples(start: start),
                vehicleType: .moto
            ),
            .persisted
        )

        XCTAssertTrue(manager.todayTrips.isEmpty)
        XCTAssertEqual(manager.recentTrips.map(\.id), [trip.id])
    }

    func testRetryableOutcomeNeverDeletesJournal() {
        XCTAssertFalse(TripPersistenceOutcome.failedRetryable("test").shouldDeleteJournal)
        XCTAssertTrue(TripPersistenceOutcome.persisted.shouldDeleteJournal)
    }

    func testPassengerRoleExcludesTripFromScoreAndFuelWhileKeepingDistance() throws {
        let persistenceController = PersistenceController(inMemory: true)
        let store = TripStore(context: persistenceController.container.viewContext)
        let manager = TripManager(store: store)
        let start = Date().addingTimeInterval(-600)
        let trip = CompletedDetectedTrip(
            id: UUID(),
            startedAt: start,
            endedAt: Date(),
            distanceMeters: 2_000,
            sampleCount: 61
        )
        let fuelProfile = VehicleFuelCatalog.profile(vehicleType: .moto, brand: "Yamaha", model: "Crypton")
        let fuelSettings = FuelSettings(
            currency: .xof,
            pricePerLiter: 850,
            source: .userProvided,
            capturedAt: Date(),
            fuelType: .gasoline,
            sourceIdentifier: nil,
            sourceURL: nil,
            locality: "Ouagadougou",
            locationEvidence: nil
        )

        let outcome = manager.persistCompletedTrip(
            trip,
            samples: (0...60).map { index in
                sample(
                    latitude: 12.3714 + Double(index) * 0.012 / 60,
                    longitude: -1.5197 + Double(index) * 0.012 / 60,
                    speed: 6,
                    timestamp: start.addingTimeInterval(Double(index) * 10)
                )
            },
            vehicleType: .moto,
            fuelProfile: fuelProfile,
            fuelSettings: fuelSettings
        )
        XCTAssertEqual(outcome, .persisted)
        XCTAssertNotNil(manager.last30DaysSummary.avgScore)
        XCTAssertNotNil(manager.last30DaysSummary.fuelLiters)

        XCTAssertTrue(manager.updateTripRole(.passagerTransport, for: trip.id))
        XCTAssertEqual(manager.last30DaysSummary.tripsCount, 1)
        XCTAssertGreaterThan(manager.last30DaysSummary.totalKm, 0)
        XCTAssertNil(manager.last30DaysSummary.avgScore)
        XCTAssertNil(manager.last30DaysSummary.fuelLiters)
        XCTAssertNil(manager.last30DaysSummary.fuelCostMinorUnits)
        XCTAssertEqual(manager.last30DaysSummary.fuelEligibleKm, 0)
    }

    func testDrivingInsightsComputesLitersPer100CostNightShareAndDynamicAdvice() {
        var summary = DrivingSummary.empty
        summary.tripsCount = 4
        summary.includedTripCount = 4
        summary.totalKm = 100
        summary.totalDurationSec = 7_200
        summary.nightDurationSec = 3_600
        summary.nightTripCount = 2
        summary.avgScore = 76
        summary.avgScoreVitesse = 84
        summary.avgScoreFluidite = 62
        summary.avgScoreEco = 81
        summary.fuelLiters = 3.2
        summary.fuelEligibleKm = 80
        summary.fuelEligibleTripCount = 3
        summary.fuelCostMinorUnits = 2_720
        summary.fuelCostEligibleKm = 80
        summary.fuelCostEligibleTripCount = 3
        summary.fuelCurrency = .xof

        XCTAssertEqual(DrivingInsights.litersPer100Km(summary: summary) ?? -1, 4.0, accuracy: 0.001)
        XCTAssertEqual(DrivingInsights.averageCostPerTripMinorUnits(summary: summary), 907)
        XCTAssertEqual(DrivingInsights.averageCostPer100KmMinorUnits(summary: summary), 3_400)
        XCTAssertEqual(DrivingInsights.averageSpeedKmh(summary: summary) ?? -1, 50.0, accuracy: 0.001)
        XCTAssertEqual(DrivingInsights.averageDistanceKm(summary: summary) ?? -1, 25.0, accuracy: 0.001)
        XCTAssertEqual(DrivingInsights.nightSharePercent(summary: summary), 50)

        let advice = DrivingInsights.dynamicAdvice(summary: summary, speedScore: 84, vehicleType: .moto)
        XCTAssertEqual(advice.highlightedCriterion, .smoothness)
        XCTAssertTrue(advice.message.contains("frein"))
    }

    func testWeeklyComparisonRequiresAtLeastThreeTripsPerWeek() {
        var current = DrivingSummary.empty
        current.tripsCount = 3
        current.totalKm = 45
        current.avgScore = 82
        current.fuelCostMinorUnits = 2_500
        current.fuelCurrency = .xof

        var previous = DrivingSummary.empty
        previous.tripsCount = 2
        previous.totalKm = 30
        previous.avgScore = 78

        XCTAssertNil(DrivingInsights.weeklyComparison(current7Days: current, previous7Days: previous))

        previous.tripsCount = 3
        previous.fuelCostMinorUnits = 3_000
        previous.fuelCurrency = .xof
        let comparison = DrivingInsights.weeklyComparison(current7Days: current, previous7Days: previous)
        XCTAssertEqual(comparison?.tripsDelta, 0)
        XCTAssertEqual(comparison?.kmDelta, 15)
        XCTAssertEqual(comparison?.scoreDelta, 4)
        XCTAssertEqual(comparison?.costDeltaMinorUnits, -500)
    }

    func testSponsoredContentServiceRespectsRemoteKillSwitchAnd30DayHide() {
        let suite = "SponsoredTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let service = SponsoredContentService(userDefaults: defaults)
        let now = Date(timeIntervalSince1970: 1_785_000_000)

        // Sans configuration serveur : aucune offre (jamais d'annonceur inventé)
        XCTAssertNil(service.offer(for: "prevention", region: .burkina, now: now))

        let remoteOffer = SponsoredOffer(
            id: "remote-0", region: "BF", placement: "prevention", title: "Offre", body: "Detail",
            partner: "Partenaire", ctaLabel: nil, ctaUrl: nil, validUntil: nil
        )
        service.applyConfigForTesting(AppConfigPayload(sponsored: .init(enabled: true, placements: ["prevention"], items: [remoteOffer])))
        let defaultOffer = service.offer(for: "prevention", region: .burkina, now: now)
        XCTAssertNotNil(defaultOffer)

        // Masquage 30 jours
        if let id = defaultOffer?.id {
            service.hideOfferFor30Days(id: id, now: now)
            XCTAssertNil(service.offer(for: "prevention", region: .burkina, now: now))
        }

        // Opt-out utilisateur
        service.isUserEnabled = false
        XCTAssertNil(service.offer(for: "conduite", region: .burkina, now: now))
        service.isUserEnabled = true

        // Kill-switch serveur
        let killPayload = AppConfigPayload(
            sponsored: .init(
                enabled: false,
                placements: ["prevention", "conduite"],
                items: [
                    SponsoredOffer(
                        id: "remote-1",
                        region: "BF",
                        placement: "prevention",
                        title: "Offre",
                        body: "Detail",
                        partner: "Partenaire",
                        ctaLabel: nil,
                        ctaUrl: nil,
                        validUntil: nil
                    )
                ]
            )
        )
        service.applyConfigForTesting(killPayload)
        XCTAssertNil(service.offer(for: "prevention", region: .burkina, now: now))
    }

    private func samples(start: Date) -> [LocationSample] {
        [
            sample(latitude: 12.3714, longitude: -1.5197, speed: 0, timestamp: start),
            sample(latitude: 12.3734, longitude: -1.5177, speed: 6, timestamp: start.addingTimeInterval(150)),
            sample(latitude: 12.3754, longitude: -1.5157, speed: 8, timestamp: start.addingTimeInterval(300)),
            sample(latitude: 12.3774, longitude: -1.5137, speed: 10, timestamp: start.addingTimeInterval(450)),
            sample(latitude: 12.3794, longitude: -1.5117, speed: 12, timestamp: start.addingTimeInterval(600))
        ]
    }

    private func impossibleJumpSamples(start: Date) -> [LocationSample] {
        [
            sample(latitude: 12.3714, longitude: -1.5197, speed: 12, timestamp: start),
            sample(latitude: 12.4714, longitude: -1.5197, speed: 12, timestamp: start.addingTimeInterval(10))
        ]
    }

    private func sample(latitude: Double, longitude: Double, speed: CLLocationSpeed, timestamp: Date) -> LocationSample {
        LocationSample(
            timestamp: timestamp,
            latitude: latitude,
            longitude: longitude,
            speedKmh: speed * 3.6,
            horizontalAccuracy: 5,
            speedAccuracy: 1
        )
    }
}
