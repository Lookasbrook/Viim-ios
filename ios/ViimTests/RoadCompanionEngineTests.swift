import CoreLocation
import XCTest
@testable import Viim

@MainActor
final class RoadCompanionEngineTests: XCTestCase {

    func testPackLoads40ZonesCoveringBurkinaAndCanadaWithHonestyFlags() throws {
        let pack = try XCTUnwrap(RoadSafetyPack.shared, "viim-prevention-pack-v1.json should load from app/test bundle")
        XCTAssertEqual(pack.schemaVersion, "viim-prevention-pack-v1")
        XCTAssertEqual(pack.sha256, "3eb31cf79938c1011efacc438e26f19a3b27947ee76d98324f42e53fdb945e84")
        XCTAssertEqual(pack.zones.count, 40)

        let bfZones = pack.zones.filter { $0.country == "BF" }
        let caZones = pack.zones.filter { $0.country == "CA" }
        XCTAssertEqual(bfZones.count, 18)
        XCTAssertEqual(caZones.count, 22)

        for zone in pack.zones {
            XCTAssertFalse(zone.isRealtime)
            XCTAssertFalse(zone.motoTip.isEmpty)
            XCTAssertFalse(zone.carTip.isEmpty)
            XCTAssertLessThanOrEqual(zone.voiceCueMoto.split(separator: " ").count, 12)
            XCTAssertLessThanOrEqual(zone.voiceCueCar.split(separator: " ").count, 12)
        }
    }

    func testApproachTriggersAlertAndVoiceCueWithinSpeedAdaptiveRadiusAndRespectsCooldown() throws {
        let pack = try XCTUnwrap(RoadSafetyPack.shared)
        let suiteName = "RoadCompanionEngineTests-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        var spoken: [String] = []
        let engine = RoadCompanionEngine(pack: pack, defaults: defaults) { text in
            spoken.append(text)
        }
        engine.isVoiceGuidanceEnabled = true

        // Target: Montreal cluster 1 (Sherbrooke / De La Montagne: 45.503722, -73.571993, r=280m)
        let target = try XCTUnwrap(pack.zones.first { $0.id == "ca_mtl_cluster_1" })
        let baseDate = Date(timeIntervalSince1970: 1_796_000_000)

        // Move straight North along -73.571993 toward target (~390m south -> ~340m south -> ~290m south) at 15 m/s (54 km/h)
        let bearing = RoadCompanionEngine.bearingDegrees(
            from: CLLocationCoordinate2D(latitude: 45.5002, longitude: target.longitude),
            to: target.coordinate
        )
        let loc1 = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 45.5002, longitude: target.longitude),
            altitude: 25,
            horizontalAccuracy: 12,
            verticalAccuracy: 5,
            course: bearing,
            speed: 15.0,
            timestamp: baseDate
        )
        let loc2 = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 45.5007, longitude: target.longitude),
            altitude: 25,
            horizontalAccuracy: 12,
            verticalAccuracy: 5,
            course: bearing,
            speed: 15.0,
            timestamp: baseDate.addingTimeInterval(3)
        )

        engine.evaluate(location: loc1, vehicleType: .moto, now: baseDate)
        // First sample establishes previous distance so it does not trigger prematurely
        XCTAssertNil(engine.activeApproachAlert)

        engine.evaluate(location: loc2, vehicleType: .moto, now: baseDate.addingTimeInterval(3))
        let alert = try XCTUnwrap(engine.activeApproachAlert)
        XCTAssertEqual(alert.zone.id, target.id)
        XCTAssertEqual(alert.tip, target.motoTip)
        XCTAssertEqual(spoken, [target.voiceCueMoto])

        // Moving away (southbound) or second approach within 20-min cooldown must NOT re-trigger
        let loc3 = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 45.5011, longitude: target.longitude),
            altitude: 25,
            horizontalAccuracy: 12,
            verticalAccuracy: 5,
            course: bearing,
            speed: 15.0,
            timestamp: baseDate.addingTimeInterval(6)
        )
        engine.dismissApproachAlert()
        engine.evaluate(location: loc3, vehicleType: .moto, now: baseDate.addingTimeInterval(6))
        XCTAssertNil(engine.activeApproachAlert)
        XCTAssertEqual(spoken.count, 1)
    }

    func testFailsClosedOnLowSpeedRecedingDirectionOrPoorHorizontalAccuracy() throws {
        let pack = try XCTUnwrap(RoadSafetyPack.shared)
        let suiteName = "RoadCompanionEngineTests-guard-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        var spoken: [String] = []
        let engine = RoadCompanionEngine(pack: pack, defaults: defaults) { spoken.append($0) }
        engine.isVoiceGuidanceEnabled = true

        // Target: bf_ouaga_echangeur_ouest (12.35108, -1.556937, radius 350m -> half radius 175m)
        let target = try XCTUnwrap(pack.zones.first { $0.id == "bf_ouaga_echangeur_ouest" })
        let baseDate = Date(timeIntervalSince1970: 1_796_100_000)

        // Poor GPS horizontalAccuracy (250m > 175m) must fail closed even when approaching
        let bearing = RoadCompanionEngine.bearingDegrees(
            from: CLLocationCoordinate2D(latitude: 12.3480, longitude: target.longitude),
            to: target.coordinate
        )
        let inaccurate1 = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 12.3480, longitude: target.longitude),
            altitude: 300,
            horizontalAccuracy: 250,
            verticalAccuracy: 10,
            course: bearing,
            speed: 14.0,
            timestamp: baseDate
        )
        let inaccurate2 = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 12.3486, longitude: target.longitude),
            altitude: 300,
            horizontalAccuracy: 250,
            verticalAccuracy: 10,
            course: bearing,
            speed: 14.0,
            timestamp: baseDate.addingTimeInterval(4)
        )
        engine.evaluate(location: inaccurate1, vehicleType: .voiture, now: baseDate)
        engine.evaluate(location: inaccurate2, vehicleType: .voiture, now: baseDate.addingTimeInterval(4))
        XCTAssertNil(engine.activeApproachAlert)
        XCTAssertTrue(spoken.isEmpty)

        // Receding from zone center (course 180 deg away and distance increasing) must NOT alert
        let accurateRecede1 = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 12.3490, longitude: target.longitude),
            altitude: 300,
            horizontalAccuracy: 10,
            verticalAccuracy: 5,
            course: 180,
            speed: 14.0,
            timestamp: baseDate.addingTimeInterval(10)
        )
        let accurateRecede2 = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 12.3484, longitude: target.longitude),
            altitude: 300,
            horizontalAccuracy: 10,
            verticalAccuracy: 5,
            course: 180,
            speed: 14.0,
            timestamp: baseDate.addingTimeInterval(14)
        )
        engine.evaluate(location: accurateRecede1, vehicleType: .voiture, now: baseDate.addingTimeInterval(10))
        engine.evaluate(location: accurateRecede2, vehicleType: .voiture, now: baseDate.addingTimeInterval(14))
        XCTAssertNil(engine.activeApproachAlert)
    }

    func testContextBriefingDifferentiatesBurkinaVsCanadaAndMotoVsVoiture() throws {
        let pack = try XCTUnwrap(RoadSafetyPack.shared)
        var utcCal = Calendar(identifier: .gregorian)
        utcCal.timeZone = try XCTUnwrap(TimeZone(secondsFromGMT: 0))

        // August in Burkina Faso @ 14:00 UTC -> rainy_bf
        var bfComps = DateComponents(year: 2026, month: 8, day: 15, hour: 14, minute: 0)
        let bfDate = try XCTUnwrap(utcCal.date(from: bfComps))
        let ouagaLoc = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 12.368, longitude: -1.527),
            altitude: 300, horizontalAccuracy: 10, verticalAccuracy: 5, course: 0, speed: 0, timestamp: bfDate
        )
        let bfMoto = RoadCompanionEngine.computeBriefing(pack: pack, region: PreventionRegion.classify(location: ouagaLoc, now: bfDate), vehicleType: .moto, now: bfDate, calendar: utcCal)
        let bfCar = RoadCompanionEngine.computeBriefing(pack: pack, region: PreventionRegion.classify(location: ouagaLoc, now: bfDate), vehicleType: .voiture, now: bfDate, calendar: utcCal)
        XCTAssertEqual(bfMoto.contextKey, "rainy_bf")
        XCTAssertNotEqual(bfMoto.advice, bfCar.advice)

        // January in Canada @ 14:00 -> winter_ca
        var caComps = DateComponents(year: 2026, month: 1, day: 15, hour: 14, minute: 0)
        let caDate = try XCTUnwrap(utcCal.date(from: caComps))
        let mtlLoc = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 45.504, longitude: -73.572),
            altitude: 30, horizontalAccuracy: 10, verticalAccuracy: 5, course: 0, speed: 0, timestamp: caDate
        )
        let caCar = RoadCompanionEngine.computeBriefing(pack: pack, region: PreventionRegion.classify(location: mtlLoc, now: caDate), vehicleType: .voiture, now: caDate, calendar: utcCal)
        XCTAssertEqual(caCar.contextKey, "winter_ca")

        // Night @ 22:00 -> night
        caComps.hour = 22
        let nightDate = try XCTUnwrap(utcCal.date(from: caComps))
        let nightLoc = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 45.504, longitude: -73.572),
            altitude: 30, horizontalAccuracy: 10, verticalAccuracy: 5, course: 0, speed: 0, timestamp: nightDate
        )
        let nightBrief = RoadCompanionEngine.computeBriefing(pack: pack, region: PreventionRegion.classify(location: nightLoc, now: nightDate), vehicleType: .moto, now: nightDate, calendar: utcCal)
        XCTAssertEqual(nightBrief.contextKey, "night")
        XCTAssertTrue(nightBrief.isElevatedWindow)
    }

    func testNearbyZonesFiltersStrictlyWithin50KmOfUserPosition() throws {
        let pack = try XCTUnwrap(RoadSafetyPack.shared)
        let engine = RoadCompanionEngine(pack: pack)

        // Position in Québec City -> ONLY the 4 Québec zones (never Montréal or Toronto)
        let quebecLoc = CLLocation(latitude: 46.8139, longitude: -71.2080)
        let quebecZones = engine.nearbyZones(near: quebecLoc, vehicleType: .voiture)
        XCTAssertEqual(quebecZones.count, 4)
        XCTAssertTrue(quebecZones.allSatisfy { $0.zone.city == "Québec" })

        // Position in Montréal -> ONLY the 10 Montréal zones (never Québec or Toronto)
        let montrealLoc = CLLocation(latitude: 45.5017, longitude: -73.5673)
        let montrealZones = engine.nearbyZones(near: montrealLoc, vehicleType: .moto)
        XCTAssertEqual(montrealZones.count, 10)
        XCTAssertTrue(montrealZones.allSatisfy { $0.zone.city == "Montréal" })

        // Position in Bobo-Dioulasso -> ONLY the 2 Bobo-Dioulasso zones (never Ouagadougou)
        let boboLoc = CLLocation(latitude: 11.1771, longitude: -4.2979)
        let boboZones = engine.nearbyZones(near: boboLoc, vehicleType: .moto)
        XCTAssertEqual(boboZones.count, 2)
        XCTAssertTrue(boboZones.allSatisfy { $0.zone.city == "Bobo-Dioulasso" })

        // Position in Sherbrooke (> 50 km from Québec and Montréal) -> empty
        let sherbrookeLoc = CLLocation(latitude: 45.4042, longitude: -71.8929)
        XCTAssertTrue(engine.nearbyZones(near: sherbrookeLoc, vehicleType: .voiture).isEmpty)

        // Missing location -> empty
        XCTAssertTrue(engine.nearbyZones(near: nil, vehicleType: .voiture).isEmpty)
    }
}
