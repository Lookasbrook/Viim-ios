import CoreLocation
import XCTest
@testable import Viim

@MainActor
final class RoadConditionsEngineTests: XCTestCase {
    private var pack: RoadConditionsPack {
        let testBundle = Bundle(for: RoadConditionsEngineTests.self)
        if let loaded = RoadConditionsPack.loadFromBundle(testBundle) {
            return loaded
        }
        return RoadConditionsPack.loadFromBundle(.main)!
    }

    func testOuagadougouJanuaryHarmattanMotoDoesNotShowRain() {
        let snapshot = WeatherSnapshot(
            observedAt: Date(),
            tempC: 29,
            feelsLikeC: 28,
            precipMmH: 0,
            precipProb1h: 0,
            snowCmH: 0,
            thunder: false,
            visibilityM: 700,
            dustUgM3: 240,
            windKmh: 22,
            gustKmh: 30,
            isDaylight: true,
            weatherCode: 5
        )
        let eval = RoadConditionsEngine.evaluate(
            pack: pack,
            snapshot: snapshot,
            region: .burkina,
            vehicleType: .moto
        )
        XCTAssertEqual(eval.primary?.id, "harmattan_dust_bf")
        XCTAssertEqual(eval.primary?.severity, .high)
        XCTAssertFalse(eval.title.localizedCaseInsensitiveContains("pluie"))
        XCTAssertTrue(eval.advice.localizedCaseInsensitiveContains("visière") || eval.advice.localizedCaseInsensitiveContains("feu"))
    }

    func testOuagadougouAugustWithoutRainShowsClearNotRain() {
        let snapshot = WeatherSnapshot(
            observedAt: Date(),
            tempC: 31,
            feelsLikeC: 34,
            precipMmH: 0,
            precipProb1h: 10,
            snowCmH: 0,
            thunder: false,
            visibilityM: 10_000,
            dustUgM3: 10,
            windKmh: 12,
            gustKmh: 18,
            isDaylight: true,
            weatherCode: 2
        )
        let eval = RoadConditionsEngine.evaluate(
            pack: pack,
            snapshot: snapshot,
            region: .burkina,
            vehicleType: .voiture
        )
        XCTAssertNil(eval.primary)
        XCTAssertEqual(eval.title, "Conditions favorables")
    }

    func testMontrealApril12DegreesSunnyShowsNoWinterAdvice() {
        let snapshot = WeatherSnapshot(
            observedAt: Date(),
            tempC: 12,
            feelsLikeC: 12,
            precipMmH: 0,
            precipProb1h: 0,
            snowCmH: 0,
            thunder: false,
            visibilityM: 10_000,
            dustUgM3: nil,
            windKmh: 14,
            gustKmh: 20,
            isDaylight: true,
            weatherCode: 1
        )
        let eval = RoadConditionsEngine.evaluate(
            pack: pack,
            snapshot: snapshot,
            region: .canada,
            vehicleType: .voiture
        )
        XCTAssertNil(eval.primary)
        XCTAssertEqual(eval.title, "Conditions favorables")
    }

    func testQuebecMinusTwoWithLightRainTriggersFreezingRainCriticalAlert() {
        let snapshot = WeatherSnapshot(
            observedAt: Date(),
            tempC: -2,
            feelsLikeC: -6,
            precipMmH: 1.2,
            precipProb1h: 85,
            snowCmH: 0,
            thunder: false,
            visibilityM: 4_000,
            dustUgM3: nil,
            windKmh: 20,
            gustKmh: 35,
            isDaylight: true,
            weatherCode: 66
        )
        let eval = RoadConditionsEngine.evaluate(
            pack: pack,
            snapshot: snapshot,
            region: .canada,
            vehicleType: .voiture
        )
        XCTAssertEqual(eval.primary?.id, "freezing_rain_ice")
        XCTAssertEqual(eval.primary?.severity, .critical)
        XCTAssertTrue(eval.title.contains("Verglas"))
    }

    func testOfflineFallbackInBurkinaAugustDoesNotClaimCurrentRain() {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 0)!
        let augustDate = cal.date(from: DateComponents(year: 2026, month: 8, day: 15, hour: 12))!
        let eval = RoadConditionsEngine.evaluate(
            pack: pack,
            snapshot: nil,
            region: .burkina,
            vehicleType: .moto,
            now: augustDate,
            calendar: cal
        )
        XCTAssertTrue(eval.isOfflineFallback)
        XCTAssertEqual(eval.title, "Saison des pluies")
        XCTAssertTrue(eval.advice.contains("en cas d'averse"))
    }

    func testBurkinaRegulatedFuelClientReturnsOfficialSonabhyTariffs() async throws {
        let client = BurkinaRegulatedFuelPriceClient.shared
        let gasoline = try await client.fetchCurrentPrice(
            countryCode: "BF",
            regionCode: "Kadiogo",
            locality: "Ouagadougou",
            fuelType: .gasoline
        )
        XCTAssertEqual(gasoline.pricePerLiter, 850)
        XCTAssertEqual(gasoline.currency, .xof)
        XCTAssertEqual(gasoline.locality, "Ouagadougou")
        XCTAssertEqual(gasoline.source, OfficialFuelPriceEvidenceContract.burkinaIdentifier)

        let boboDiesel = try await client.fetchCurrentPrice(
            countryCode: "BF",
            regionCode: "Hauts-Bassins",
            locality: "Bobo-Dioulasso",
            fuelType: .diesel
        )
        XCTAssertEqual(boboDiesel.pricePerLiter, 750)
        XCTAssertEqual(boboDiesel.locality, "Bobo-Dioulasso")
        XCTAssertEqual(boboDiesel.currency, .xof)

        let boboGasoline = try await client.fetchCurrentPrice(
            countryCode: "BF",
            regionCode: "Hauts-Bassins",
            locality: "Bobo Dioulasso",
            fuelType: .gasoline
        )
        XCTAssertEqual(boboGasoline.pricePerLiter, 850)
    }

    func testLikelyRainDistinguishedFromWetRoadAndNilVisibilityDoesNotTriggerFog() {
        let likelyRainSnapshot = WeatherSnapshot(
            observedAt: Date(),
            tempC: 30,
            feelsLikeC: 33,
            precipMmH: 0,
            precipProb1h: 70,
            snowCmH: 0,
            thunder: false,
            visibilityM: nil,
            dustUgM3: 10,
            windKmh: 12,
            gustKmh: 16,
            isDaylight: true,
            weatherCode: 3
        )
        let eval = RoadConditionsEngine.evaluate(
            pack: pack,
            snapshot: likelyRainSnapshot,
            region: .burkina,
            vehicleType: .moto
        )
        XCTAssertEqual(eval.primary?.id, "likely_rain")
        XCTAssertEqual(eval.title, "Pluie probable")
        XCTAssertNotEqual(eval.primary?.id, "fog_low_visibility")
    }

    func testOpenMeteoHourlyProbabilityMatchesCurrentLocalHourIndex() {
        let prob = OpenMeteoWeatherClient.currentHourPrecipitationProbability(
            currentTime: "2026-08-15T14:15",
            hourlyTimes: [
                "2026-08-15T00:00",
                "2026-08-15T13:00",
                "2026-08-15T14:00",
                "2026-08-15T15:00"
            ],
            probabilities: [5, 20, 75, 40]
        )
        XCTAssertEqual(prob, 75)
    }

    func testBurkinaNationalTariffMatchesCrossCityBurkinaTrip() async throws {
        let now = Date()
        let quote = try await OfficialFuelPriceLookupCoordinator.shared.fetchCurrentPrice(
            countryCode: "BF",
            regionCode: "Kadiogo",
            locality: "Ouagadougou",
            fuelType: .gasoline,
            now: now
        )
        let settings = FuelSettings(
            currency: quote.currency,
            pricePerLiter: quote.pricePerLiter,
            source: .officialPublicData,
            capturedAt: quote.observedAt,
            fuelType: quote.fuelType,
            sourceIdentifier: quote.source,
            sourceURL: quote.sourceURL,
            locality: quote.locality,
            locationEvidence: FuelPriceLocationEvidence(
                countryCode: "BF",
                regionCode: "Kadiogo",
                locality: "Ouagadougou",
                resolvedAt: now
            )
        )
        XCTAssertTrue(settings.canSnapshotCost(at: now))
        let match = FuelPriceGeographyMatcher.verifiedMatch(
            tripID: UUID(),
            settings: settings,
            start: TripEndpointLocality(countryCode: "BF", regionCode: "Kadiogo", locality: "Ouagadougou"),
            end: TripEndpointLocality(countryCode: "BF", regionCode: "Hauts-Bassins", locality: "Bobo-Dioulasso"),
            matchedAt: now
        )
        XCTAssertNotNil(match)
    }

    func testCoordinateRoundingIsCoarse005Degrees() {
        XCTAssertEqual(OpenMeteoWeatherClient.roundCoordinate(12.3714), 12.35, accuracy: 0.001)
        XCTAssertEqual(OpenMeteoWeatherClient.roundCoordinate(-1.5197), -1.50, accuracy: 0.001)
    }
}
