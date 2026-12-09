import XCTest
import simd
@testable import Viim

final class ViimVNextEngineTests: XCTestCase {

    func testBundleLoadsAndMatchesColabParityVectors() throws {
        let bundle = try XCTUnwrap(ViimVNextModelBundle.shared, "viim-vnext-models-v1.json should load from app/test bundle")
        XCTAssertEqual(bundle.schemaVersion, "viim-vnext-2026-colab-v1")
        XCTAssertTrue(bundle.sha256.hasPrefix("d0588e84f8fad32d"))
        XCTAssertEqual(bundle.carCollisionModel.featureNames.count, 26)
        XCTAssertEqual(bundle.motoCollisionModel.featureNames.count, 26)
        XCTAssertEqual(bundle.vehicleModeModel.featureNames.count, 14)

        let carVec0: [Double] = [
            14.732492071398195, 14.730791713394895, 0.43567476235308533, 33.81144143818129,
            8.145293449788669, 8.112986657559773, 160.0, 100.0, 33.658623667665175,
            29.266889902011897, 11.582142153735424, 0.22714982231886544, 13.861773518028635,
            0.0, 0.6126975658466687, 2.9012080207045092, 0.8039839193233795, 0.0,
            0.31392815325069684, 0.885166244642807, 1.0366831881984966, 69.90483483204234,
            -1.0, -1.0, -1.0, 1.0
        ]
        XCTAssertEqual(
            bundle.carCollisionModel.predictProbability(features: carVec0),
            0.9790815427839256,
            accuracy: 1e-6
        )

        let carVec2: [Double] = [
            2.9813168942626276, 2.979535799822401, 0.4563248970158039, 6.529417569165004,
            1.761298548189599, 1.7371265331642904, 60.0, 0.0, 6.375265013391341,
            5.039952098492907, 0.5563671083369425, 0.35050152726873823, 16.247865230696277,
            0.0, 0.6776368328869722, 2.970233824564816, 0.7060298733190151, 0.0,
            0.38680983421630627, 0.34386623234342567, 1.034521132229169, 71.37125720368523,
            40.91618526442735, 25.27559402369411, 0.42671340161968374, 0.0
        ]
        XCTAssertEqual(
            bundle.carCollisionModel.predictProbability(features: carVec2),
            0.8537822249338167,
            accuracy: 1e-6
        )

        let motoVec0: [Double] = [
            10.40295278946457, 5.099769428897676, 9.472814711528367, 0.5383584060491844,
            4.92698068722081, 2.3190457306138677, 180.0, 120.0, 13.228278120720548,
            12.364104933864839, 7.419990104611735, 0.2020968832955351, 21.29242280084187,
            20.0, 0.2816831714805993, 8.37079872313217, 4.664377775420097, 52.32436868074558,
            0.0444750176762658, 0.14219040616213946, 0.06360004321444562, 66.94812370542715,
            0.0, 63.4864533627136, 1.0, 0.0
        ]
        XCTAssertEqual(
            bundle.motoCollisionModel.predictProbability(features: motoVec0),
            0.9741017292624754,
            accuracy: 1e-6
        )

        let motoVec1: [Double] = [
            13.69854224506392, 13.632390870483308, 3.893006947195699, 3.501763817889744,
            4.8748757324354965, 4.757048869419622, 160.0, 160.0, 25.397413565935647,
            25.977800672591567, 9.846908752665119, 0.5121011893984988, 15.256383020280264,
            20.0, 0.2459814568041926, 7.052005580821238, 2.7419189285750543, 91.91387029266991,
            0.09904624268988595, 0.6502931625167195, 0.09718649355655516, 65.03397774899234,
            0.0, 61.359099952408194, 1.0, 0.0
        ]
        XCTAssertEqual(
            bundle.motoCollisionModel.predictProbability(features: motoVec1),
            0.979552830201514,
            accuracy: 1e-6
        )

        let modeVec0: [Double] = [
            28.93342336055951, 32.548324381703154, 3.332215995816831, 1.0,
            0.33286830633129777, 0.1493202500587166, 0.48218795691983374, 0.3565657399393882,
            0.5646945938932372, 0.9622918814330419, 2.9464381133847937, 0.8688302281047685,
            10.680726256020847, 9.566666666666666
        ]
        let expectedMode0 = [0.009108917381891759, 0.01008724580702499, 0.9716817057271054, 0.009122131083977799]
        let probs0 = bundle.vehicleModeModel.predictProbabilities(features: modeVec0)
        XCTAssertEqual(probs0.count, 4)
        for (actual, expected) in zip(probs0, expectedMode0) {
            XCTAssertEqual(actual, expected, accuracy: 1e-6)
        }

        let modeVec2: [Double] = [
            58.373911579491924, 79.73202929446265, 14.935453809034223, 1.0,
            0.38797583516796236, 0.016495927287293984, 0.5741864788599818, 0.3947824564670754,
            0.6684059179119078, 0.4040254439300102, 1.4497953468084204, 0.9300243170121961,
            7.683175763075689, 8.583333333333334
        ]
        let expectedMode2 = [0.008531839614342675, 0.9745593517583443, 0.008370632047759027, 0.008538176579553922]
        let probs2 = bundle.vehicleModeModel.predictProbabilities(features: modeVec2)
        XCTAssertEqual(probs2.count, 4)
        for (actual, expected) in zip(probs2, expectedMode2) {
            XCTAssertEqual(actual, expected, accuracy: 1e-6)
        }
    }

    func testKalmanSuppressesIsolated186KmhGpsOutlier() {
        let baseDate = Date(timeIntervalSince1970: 1_785_000_000)
        let speedMs = 12.5 // 45 km/h
        var samples: [LocationSample] = []

        for i in 0..<25 {
            let t = Double(i) * 2.0
            let isOutlier = (i == 12)
            let latOffset = (Double(i) * 2.0 * speedMs) / 111_132.0
            let lonJump = isOutlier ? 0.00095 : 0.0 // isolated ~103 m lateral glitch in 2s -> ~186 km/h
            samples.append(
                LocationSample(
                    timestamp: baseDate.addingTimeInterval(t),
                    latitude: 12.3700 + latOffset,
                    longitude: -1.5200 + lonJump,
                    speedKmh: isOutlier ? 186.0 : 45.0,
                    horizontalAccuracy: isOutlier ? 24.0 : 6.0,
                    speedAccuracy: isOutlier ? 6.0 : 0.5
                )
            )
        }

        let distance = TripMetricsCalculator.distanceAnalysis(samples: samples, vehicleType: .voiture)
        let maxSpeed = TripMetricsCalculator.maxSpeedMetric(samples: samples, vehicleType: .voiture)

        // Expected true distance = 24 * 2s * 12.5 m/s = 600 m
        XCTAssertGreaterThan(distance.distanceMeters, 500.0)
        XCTAssertLessThan(distance.distanceMeters, 720.0)

        if let peakKmh = maxSpeed.value {
            XCTAssertLessThan(peakKmh, 70.0, "Isolated 186 km/h spike should be rejected by Kalman RTS")
            XCTAssertGreaterThan(peakKmh, 38.0)
        } else {
            XCTFail("Expected measured maxSpeed after Kalman smoothing")
        }
    }

    func testVspFuelCurvesDifferentiateVehicles() {
        let carCruise = DrivingDynamics.speedFuelConsumptionFactor(forMeanMovingSpeedKmh: 60.0, vehicleType: .voiture)
        let motoFast = DrivingDynamics.speedFuelConsumptionFactor(forMeanMovingSpeedKmh: 90.0, vehicleType: .moto)
        let carFast = DrivingDynamics.speedFuelConsumptionFactor(forMeanMovingSpeedKmh: 90.0, vehicleType: .voiture)
        let veloSteady = DrivingDynamics.speedFuelConsumptionFactor(forMeanMovingSpeedKmh: 20.0, vehicleType: .velo)

        XCTAssertLessThan(carCruise, 1.0, "Optimal car cruise ~60 km/h should remain < 1.0")
        XCTAssertGreaterThan(motoFast, carFast, "Motorcycle aerodynamic drag penalty at 90 km/h should exceed car")
        XCTAssertEqual(veloSteady, 1.0, accuracy: 1e-6)
    }

    func testCollision6DOFFilterRejectsDropAndPotholeButDetectsCrashes() {
        let extractor = Collision6DOFFeatureExtractor()
        let t0 = Date(timeIntervalSince1970: 1_785_100_000)

        // 1. Phone drop from pocket/hand while stationary (freefall -> sharp short Z impact -> picked up)
        var dropFrames: [Collision6DOFFrame] = []
        for i in 0..<500 {
            let t = t0.addingTimeInterval(Double(i) * 0.02)
            var userAcc = SIMD3<Double>(0.01, -0.01, 0.02)
            var gyro = SIMD3<Double>(0.2, 0.1, 0.3)
            let grav = SIMD3<Double>(0.0, 0.0, -1.0)
            if i >= 235 && i < 245 {
                // Freefall: userAcc opposes gravity -> total acceleration ~ 0.05g
                userAcc = SIMD3<Double>(0.0, 0.0, 0.94)
                gyro = SIMD3<Double>(4.5, 3.0, 2.0)
            } else if i == 246 || i == 247 {
                // Brief 5.5g vertical spike (<40ms)
                userAcc = SIMD3<Double>(0.4, -0.3, -5.4)
            }
            dropFrames.append(Collision6DOFFrame(
                timestamp: t,
                userAccelerationG: userAcc,
                gravityUnit: grav,
                rotationRateRadS: gyro,
                gpsSpeedKmh: 0.0,
                gpsSpeedAccuracyKmh: 1.0,
                gpsTimestamp: t
            ))
        }
        let dropPred = extractor.extractAndClassify(vehicleType: .voiture, frames: dropFrames)
        XCTAssertNotNil(dropPred)
        XCTAssertNotEqual(dropPred?.tier, .critical, "Stationary phone drop must not trigger critical tier")

        // 2. Car pothole at 55 km/h continuing smoothly at 55 km/h
        var potholeFrames: [Collision6DOFFrame] = []
        for i in 0..<500 {
            let t = t0.addingTimeInterval(Double(i) * 0.02)
            var userAcc = SIMD3<Double>(0.04, 0.03, 0.12 * sin(Double(i) * 0.25))
            if i == 248 {
                userAcc = SIMD3<Double>(0.15, 0.10, -4.2) // Pure vertical jolt
            }
            potholeFrames.append(Collision6DOFFrame(
                timestamp: t,
                userAccelerationG: userAcc,
                gravityUnit: SIMD3<Double>(0, 0, -1),
                rotationRateRadS: SIMD3<Double>(0.05, 0.05, 0.04),
                gpsSpeedKmh: 55.0,
                gpsSpeedAccuracyKmh: 0.8,
                gpsTimestamp: t
            ))
        }
        let potholePred = extractor.extractAndClassify(vehicleType: .voiture, frames: potholeFrames)
        XCTAssertNotNil(potholePred)
        XCTAssertNotEqual(potholePred?.tier, .critical, "Highway pothole without speed loss must not be critical")

        // 3. Severe car frontal crash (68 km/h -> 0 + 140ms >4g horiz pulse + GPS dropout)
        var carCrashFrames: [Collision6DOFFrame] = []
        for i in 0..<600 {
            let t = t0.addingTimeInterval(Double(i) * 0.02)
            let isImpact = (i >= 245 && i <= 253) // 180 ms pulse
            let isPost = i > 253
            let userAcc: SIMD3<Double> = isImpact
                ? SIMD3<Double>(-12.5, 2.2, 0.4)
                : (isPost ? SIMD3<Double>(0.02, 0.01, 0.01) : SIMD3<Double>(0.05, -0.02, 0.06))
            let grav: SIMD3<Double> = isPost ? SIMD3<Double>(0.25, 0.0, -0.968) : SIMD3<Double>(0, 0, -1)
            let gyro: SIMD3<Double> = isImpact ? SIMD3<Double>(0.4, 2.8, 0.5) : SIMD3<Double>(0.02, 0.01, 0.01)
            // GPS drops after impact
            let gpsSpeed: Double? = isPost ? nil : 68.0
            let gpsTime: Date? = isPost ? nil : t
            carCrashFrames.append(Collision6DOFFrame(
                timestamp: t,
                userAccelerationG: userAcc,
                gravityUnit: grav,
                rotationRateRadS: gyro,
                gpsSpeedKmh: gpsSpeed,
                gpsSpeedAccuracyKmh: gpsSpeed == nil ? nil : 0.8,
                gpsTimestamp: gpsTime
            ))
        }
        let carCrashPred = extractor.extractAndClassify(vehicleType: .voiture, frames: carCrashFrames)
        XCTAssertNotNil(carCrashPred)
        XCTAssertEqual(carCrashPred?.tier, .critical, "High-G frontal impact with GPS dropout should reach critical tier")
        XCTAssertTrue(carCrashPred?.gpsDropoutPost ?? false)

        // 4. Moto lowside crash (65 km/h -> 0, slide energy, 68 deg tilt change, post stillness)
        var motoCrashFrames: [Collision6DOFFrame] = []
        for i in 0..<600 {
            let t = t0.addingTimeInterval(Double(i) * 0.02)
            let isImpact = (i >= 244 && i <= 252)
            let isSlide = (i >= 253 && i <= 310)
            let isStill = i > 310
            let userAcc: SIMD3<Double>
            let gyro: SIMD3<Double>
            let grav: SIMD3<Double>
            let speed: Double
            if isImpact {
                userAcc = SIMD3<Double>(-10.5, 4.2, -3.5)
                gyro = SIMD3<Double>(6.5, 2.2, 1.5)
                grav = SIMD3<Double>(0.35, 0.1, -0.93)
                speed = 42.0
            } else if isSlide {
                userAcc = SIMD3<Double>(-1.35, 0.65, 0.45)
                gyro = SIMD3<Double>(0.6, 0.4, 0.3)
                grav = SIMD3<Double>(0.93, 0.1, -0.35)
                speed = max(0.0, 40.0 * (1.0 - Double(i - 253) / 57.0))
            } else if isStill {
                userAcc = SIMD3<Double>(0.01, 0.01, 0.01)
                gyro = SIMD3<Double>(0.02, 0.01, 0.01)
                grav = SIMD3<Double>(0.93, 0.1, -0.35)
                speed = 0.0
            } else {
                userAcc = SIMD3<Double>(0.08, 0.04, 0.15)
                gyro = SIMD3<Double>(0.25, 0.15, 0.1)
                grav = SIMD3<Double>(0, 0, -1)
                speed = 65.0
            }
            motoCrashFrames.append(Collision6DOFFrame(
                timestamp: t,
                userAccelerationG: userAcc,
                gravityUnit: grav,
                rotationRateRadS: gyro,
                gpsSpeedKmh: speed,
                gpsSpeedAccuracyKmh: 0.9,
                gpsTimestamp: t
            ))
        }
        let motoCrashPred = extractor.extractAndClassify(vehicleType: .moto, frames: motoCrashFrames)
        XCTAssertNotNil(motoCrashPred)
        XCTAssertEqual(motoCrashPred?.tier, .critical, "Moto lowside + slide + tilt + stillness should reach critical tier")
        XCTAssertGreaterThan(motoCrashPred?.gravityTiltChangeDeg ?? 0.0, 45.0)
    }

    @MainActor
    func testVehicleModeDetectorTriggersAfterThreeMismatchWindows() {
        let detector = VehicleModeConsistencyDetector()
        detector.configure(declaredVehicle: .moto)

        // Generate a physically realistic 60s car window (3000 frames @ 50Hz)
        let fs = 50.0
        var carWindow: [VehicleModeWindowSample] = []
        carWindow.reserveCapacity(3000)
        for i in 0..<3000 {
            let t = Double(i) / fs
            let spd = 65.0 + 12.0 * sin(2.0 * .pi * 0.03 * t)
            let yaw = 0.22 * sin(2.0 * .pi * 0.08 * t)
            let aLat = (spd / 3.6) * yaw / 9.81
            let rollRad = -0.15 * atan(aLat)
            let aVert = 0.01 * sin(2.0 * .pi * 1.0 * t)
                + 0.12 * sin(2.0 * .pi * 5.5 * t)
                + 0.04 * sin(2.0 * .pi * 15.0 * t)
            let aLon = 0.08 * cos(2.0 * .pi * 0.03 * t)
            let grav = SIMD3<Double>(sin(rollRad), 0.0, cos(rollRad))
            let ua = SIMD3<Double>(aLat * grav.z + aVert * grav.x, aLon, -aLat * grav.x + aVert * grav.z)
            let gyro = SIMD3<Double>(0.0, 0.05, yaw)
            carWindow.append(VehicleModeWindowSample(
                userAccelG: ua,
                gravityUnit: grav,
                gyroRadS: gyro,
                speedKmh: spd
            ))
        }

        // First two mismatch windows should NOT pop alert yet
        let res1 = detector.evaluateWindow(carWindow)
        XCTAssertNotNil(res1)
        XCTAssertEqual(res1?.mode, .voiture)
        XCTAssertGreaterThanOrEqual(res1?.confidence ?? 0, 0.85)
        XCTAssertNil(detector.mismatchAlert)

        _ = detector.evaluateWindow(carWindow)
        XCTAssertNil(detector.mismatchAlert)

        _ = detector.evaluateWindow(carWindow)
        XCTAssertNotNil(detector.mismatchAlert)
        XCTAssertEqual(detector.mismatchAlert?.detectedMode, .voiture)
        XCTAssertEqual(detector.mismatchAlert?.declaredVehicle, .moto)
        detector.dismissAlert()
        XCTAssertNil(detector.mismatchAlert)
    }
}
