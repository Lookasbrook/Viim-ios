import XCTest
@testable import Viim

final class DrivingIndicatorsTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_796_000_000)

    private func trip(
        daysAgo: Double,
        km: Double = 5,
        speed: Int? = 80,
        smooth: Int? = 80,
        liters: Double? = 0.2,
        role: TripRole = .conducteur,
        vehicle: VehicleType = .moto,
        confidence: TripQualityConfidence = .reliable,
        scoreVersion: String = "score-v3",
        fuelVersion: String = "fuel-v11"
    ) -> TripRecord {
        let end = now.addingTimeInterval(-daysAgo * 86_400)
        var record = TripRecord(
            id: UUID(), startDate: end.addingTimeInterval(-600), endDate: end, distanceKm: km, durationSec: 600,
            avgSpeedKmh: 30, maxSpeedKmh: 50, score: speed, scoreVitesse: speed, scoreFluidite: smooth,
            scoreVigilance: nil, scoreEco: nil, scoreFormulaVersion: scoreVersion,
            fuelLiters: liters, fuelLitersLowerBound: nil, fuelLitersUpperBound: nil, fuelBaselineLiters: nil,
            fuelDynamicsMultiplier: nil, fuelDynamicsCoverageRatio: nil, fuelElevationMultiplier: nil,
            fuelElevationCoverageRatio: nil, fuelUncertaintyRatio: nil, fuelReferenceResolution: nil, fuelFCFA: nil,
            fuelCostMinorUnits: nil, fuelCostLowerBoundMinorUnits: nil, fuelCostUpperBoundMinorUnits: nil,
            fuelCurrency: nil, fuelPricePerLiter: nil, fuelPriceCapturedAt: nil, fuelPriceSource: nil,
            fuelPriceSourceIdentifier: nil, fuelPriceSourceURL: nil, fuelPriceLocality: nil, fuelProfileName: nil,
            fuelProfileLitersPer100Km: nil, fuelProfileSource: nil, fuelFormulaVersion: fuelVersion, routePoints: [],
            qualityScore: 100, qualityConfidence: confidence, qualityReasonCodes: [.complete], activeDurationSec: 600,
            stationaryTailSec: 0, gpsAccuracyAvg: 5, gpsAccuracyP95: 5, rejectedSegmentCount: 0, validSegmentCount: 1,
            maxSampleGapSec: 5, p95SampleGapSec: 5, coverageRatio: 1, burstCount: 0, motionAgreementRate: nil,
            qualityFormulaVersion: TripQualityEngine.formulaVersion, isCalibration: false, vehicleType: vehicle, synced: false
        )
        record.role = role
        return record
    }

    func testCurrentValueFollowsContractWithoutMinimum() {
        let trips = [
            trip(daysAgo: 1, km: 10, speed: 90),
            trip(daysAgo: 2, km: 30, speed: 70),
            trip(daysAgo: 3, km: 50, speed: 10, vehicle: .voiture),
            trip(daysAgo: 4, km: 50, speed: 10, role: .passagerTransport),
            trip(daysAgo: 5, km: 50, speed: 10, scoreVersion: "score-v2"),
            trip(daysAgo: 40, km: 50, speed: 10)
        ]
        let value = DrivingIndicators.currentValue(.speed, trips: trips, vehicleType: .moto, now: now)
        XCTAssertEqual(value ?? 0, 75, accuracy: 0.001, "pondere par la distance, meme vehicule, meme formule, 30 jours")
        XCTAssertEqual(DrivingIndicators.comparison(.speed, trips: trips, vehicleType: .moto, now: now).outcome, .insufficientData)
        XCTAssertNil(DrivingIndicators.currentValue(.speed, trips: [], vehicleType: .moto, now: now))
    }

    func testInsufficientDataBelowFiveTripsOrTwentyKm() {
        let trips = (0..<4).map { trip(daysAgo: Double($0) + 1) } + (0..<5).map { trip(daysAgo: Double($0) + 35) }
        XCTAssertEqual(
            DrivingIndicators.comparison(.speed, trips: trips, vehicleType: .moto, now: now).outcome,
            .insufficientData
        )

        let shortTrips = (0..<6).map { trip(daysAgo: Double($0) + 1, km: 1) } + (0..<6).map { trip(daysAgo: Double($0) + 35) }
        XCTAssertEqual(
            DrivingIndicators.comparison(.speed, trips: shortTrips, vehicleType: .moto, now: now).outcome,
            .insufficientData
        )
    }

    func testScoreComparisonUsesPointsAndStableBand() {
        let better = (0..<5).map { trip(daysAgo: Double($0) + 1, speed: 90) } + (0..<5).map { trip(daysAgo: Double($0) + 35, speed: 80) }
        let result = DrivingIndicators.comparison(.speed, trips: better, vehicleType: .moto, now: now)
        XCTAssertEqual(result.outcome, .better)
        XCTAssertEqual(result.delta ?? 0, 10, accuracy: 0.001)

        let stable = (0..<5).map { trip(daysAgo: Double($0) + 1, speed: 82) } + (0..<5).map { trip(daysAgo: Double($0) + 35, speed: 80) }
        XCTAssertEqual(DrivingIndicators.comparison(.speed, trips: stable, vehicleType: .moto, now: now).outcome, .stable)
    }

    func testAverageIsWeightedByDistance() {
        let trips = [trip(daysAgo: 1, km: 40, speed: 100)] + (0..<4).map { trip(daysAgo: Double($0) + 2, km: 2.5, speed: 0) }
        XCTAssertEqual(DrivingIndicators.weightedAverage(.speed, trips: trips) ?? 0, 80, accuracy: 0.001)
    }

    func testConsumptionLowerIsBetterInPercent() {
        let trips = (0..<5).map { trip(daysAgo: Double($0) + 1, km: 10, liters: 0.3) }
            + (0..<5).map { trip(daysAgo: Double($0) + 35, km: 10, liters: 0.4) }
        let result = DrivingIndicators.comparison(.consumption, trips: trips, vehicleType: .moto, now: now)
        XCTAssertEqual(result.outcome, .better)
        XCTAssertEqual(result.delta ?? 0, -25, accuracy: 0.001)
    }

    func testPassengersOtherVehiclesAndOtherFormulaVersionsAreExcluded() {
        let current = (0..<5).map { trip(daysAgo: Double($0) + 1, speed: 90) }
        let previousOtherVersion = (0..<5).map { trip(daysAgo: Double($0) + 35, speed: 50, scoreVersion: "score-v2") }
        let passengers = (0..<5).map { trip(daysAgo: Double($0) + 35, speed: 50, role: .passagerTransport) }
        let cars = (0..<5).map { trip(daysAgo: Double($0) + 35, speed: 50, vehicle: .voiture) }
        let result = DrivingIndicators.comparison(
            .speed, trips: current + previousOtherVersion + passengers + cars, vehicleType: .moto, now: now
        )
        XCTAssertEqual(result.outcome, .insufficientData)
        XCTAssertNil(result.previous)
    }

    func testTripMarkers() {
        XCTAssertEqual(DrivingIndicators.marker(.speed, for: trip(daysAgo: 1, speed: 85)), .reached)
        XCTAssertEqual(DrivingIndicators.marker(.speed, for: trip(daysAgo: 1, speed: 60)), .notReached)
        XCTAssertEqual(DrivingIndicators.marker(.smoothness, for: trip(daysAgo: 1, smooth: nil)), .unavailable)
        XCTAssertEqual(DrivingIndicators.marker(.speed, for: trip(daysAgo: 1, role: .passagerTransport)), .unavailable)
        XCTAssertEqual(DrivingIndicators.marker(.consumption, for: trip(daysAgo: 1)), .unavailable)
        XCTAssertEqual(DrivingIndicators.marker(.speed, for: trip(daysAgo: 1, confidence: .needsReview)), .unavailable)
    }
}
