import CoreLocation
import Foundation
import simd

// MARK: - Pure JSON GBDT Model Bundle & Evaluator

indirect enum ViimVNextNode: Decodable, Equatable {
    case leaf(Double)
    case split(feature: Int, threshold: Double, left: ViimVNextNode, right: ViimVNextNode)

    private enum CodingKeys: String, CodingKey {
        case v, f, t, l, r
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        if let value = try container.decodeIfPresent(Double.self, forKey: .v) {
            self = .leaf(value)
        } else {
            let feature = try container.decode(Int.self, forKey: .f)
            let threshold = try container.decode(Double.self, forKey: .t)
            let left = try container.decode(ViimVNextNode.self, forKey: .l)
            let right = try container.decode(ViimVNextNode.self, forKey: .r)
            self = .split(feature: feature, threshold: threshold, left: left, right: right)
        }
    }

    func evaluate(features: [Double]) -> Double {
        var current = self
        while true {
            switch current {
            case .leaf(let value):
                return value
            case .split(let feature, let threshold, let left, let right):
                let x = (feature >= 0 && feature < features.count) ? features[feature] : 0.0
                current = x <= threshold ? left : right
            }
        }
    }
}

struct ViimBinaryGBDTModel: Decodable, Equatable {
    let featureNames: [String]
    let nTrees: Int
    let tReview: Double
    let tCritical: Double
    let trees: [ViimVNextNode]

    private enum CodingKeys: String, CodingKey {
        case featureNames = "feature_names"
        case nTrees = "n_trees"
        case tReview = "t_review"
        case tCritical = "t_critical"
        case trees
    }

    func predictProbability(features: [Double]) -> Double {
        var margin = 0.0
        for tree in trees {
            margin += tree.evaluate(features: features)
        }
        let clamped = min(30.0, max(-30.0, margin))
        return 1.0 / (1.0 + exp(-clamped))
    }
}

struct ViimVehicleModeModel: Decodable, Equatable {
    let classes: [String]
    let featureNames: [String]
    let highConfThreshold: Double
    let treesByClass: [[ViimVNextNode]]

    private enum CodingKeys: String, CodingKey {
        case classes
        case featureNames = "feature_names"
        case highConfThreshold = "high_conf_threshold"
        case treesByClass = "trees_by_class"
    }

    func predictProbabilities(features: [Double]) -> [Double] {
        guard !treesByClass.isEmpty else { return [] }
        var logits = [Double](repeating: 0.0, count: treesByClass.count)
        for (idx, classTrees) in treesByClass.enumerated() {
            var sum = 0.0
            for tree in classTrees {
                sum += tree.evaluate(features: features)
            }
            logits[idx] = sum
        }
        let maxLogit = logits.max() ?? 0.0
        var exps = logits.map { exp(min(30.0, max(-30.0, $0 - maxLogit))) }
        let total = exps.reduce(0, +)
        if total > 0 {
            for i in exps.indices {
                exps[i] /= total
            }
        }
        return exps
    }
}

struct ViimKalmanVehicleParams: Decodable, Equatable {
    let qAccel: Double
    let chi2PosGate: Double
    let qSpeedJerk: Double
    let chi2SpeedGate: Double
    let dynAccThresh: Double
    let dynBrkThresh: Double
    let dynZUnc: Double
    let dynMinSec: Double

    private enum CodingKeys: String, CodingKey {
        case qAccel = "q_accel"
        case chi2PosGate = "chi2_pos_gate"
        case qSpeedJerk = "q_speed_jerk"
        case chi2SpeedGate = "chi2_speed_gate"
        case dynAccThresh = "dyn_acc_thresh"
        case dynBrkThresh = "dyn_brk_thresh"
        case dynZUnc = "dyn_z_unc"
        case dynMinSec = "dyn_min_sec"
    }

    static func defaults(for vehicleType: VehicleType) -> ViimKalmanVehicleParams {
        switch vehicleType {
        case .moto:
            return ViimKalmanVehicleParams(
                qAccel: 0.5,
                chi2PosGate: 9.21,
                qSpeedJerk: 1.4,
                chi2SpeedGate: 9.0,
                dynAccThresh: 1.5,
                dynBrkThresh: -1.8,
                dynZUnc: 0.0,
                dynMinSec: 0.5
            )
        case .voiture:
            return ViimKalmanVehicleParams(
                qAccel: 0.9,
                chi2PosGate: 9.21,
                qSpeedJerk: 1.4,
                chi2SpeedGate: 9.0,
                dynAccThresh: 1.2,
                dynBrkThresh: -2.6,
                dynZUnc: 0.0,
                dynMinSec: 1.2
            )
        case .velo:
            return ViimKalmanVehicleParams(
                qAccel: 0.5,
                chi2PosGate: 9.21,
                qSpeedJerk: 1.4,
                chi2SpeedGate: 13.0,
                dynAccThresh: 1.1,
                dynBrkThresh: -1.8,
                dynZUnc: 0.0,
                dynMinSec: 0.5
            )
        }
    }
}

struct ViimVNextModelBundle: Decodable {
    let schemaVersion: String
    let sha256: String
    let kalmanAndDynamicsParams: [String: ViimKalmanVehicleParams]
    let carCollisionModel: ViimBinaryGBDTModel
    let motoCollisionModel: ViimBinaryGBDTModel
    let vehicleModeModel: ViimVehicleModeModel

    private enum CodingKeys: String, CodingKey {
        case schemaVersion = "schema_version"
        case sha256
        case kalmanAndDynamicsParams = "kalman_and_dynamics_params"
        case carCollisionModel = "car_collision_model"
        case motoCollisionModel = "moto_collision_model"
        case vehicleModeModel = "vehicle_mode_model"
    }

    static let shared: ViimVNextModelBundle? = loadFromBundle()

    static func load(from url: URL) throws -> ViimVNextModelBundle {
        let data = try Data(contentsOf: url)
        return try JSONDecoder().decode(ViimVNextModelBundle.self, from: data)
    }

    private static func loadFromBundle() -> ViimVNextModelBundle? {
        let candidates: [Bundle] = [Bundle.main, Bundle(for: BundleToken.self)]
        for bundle in candidates {
            if let url = bundle.url(forResource: "viim-vnext-models-v1", withExtension: "json"),
               let decoded = try? load(from: url) {
                return decoded
            }
        }
        return nil
    }

    func params(for vehicleType: VehicleType) -> ViimKalmanVehicleParams {
        kalmanAndDynamicsParams[vehicleType.rawValue] ?? ViimKalmanVehicleParams.defaults(for: vehicleType)
    }

    func collisionModel(for vehicleType: VehicleType) -> ViimBinaryGBDTModel? {
        switch vehicleType {
        case .voiture: return carCollisionModel
        case .moto: return motoCollisionModel
        case .velo: return nil
        }
    }

    private final class BundleToken {}
}

// MARK: - Kalman 2D/1D + RTS Backward Smoother + ZUPT + Elevation

struct KalmanSpeedSample: Equatable {
    let timestamp: Date
    let speedMs: Double
    let accelMs2: Double
    let speedStdMs: Double
    let accelStdMs2: Double
}

struct KalmanTripResult: Equatable {
    let distanceMeters: Double
    let maxSpeedKmh: Double?
    let validSegmentCount: Int
    let rejectedSegmentCount: Int
    let filteredSpeeds: [KalmanSpeedSample]
    let rejectedPositionOutliers: Int
    let rejectedSpeedOutliers: Int
}

enum KalmanTripFilter {
    static let minimumSamplesForKalman = 5
    private static let earthRadiusMeters = 6_371_000.0

    private struct FilterStep2x2 {
        let x0: Double
        let x1: Double
        let p00: Double
        let p01: Double
        let p11: Double
        let x0Pred: Double
        let x1Pred: Double
        let pp00: Double
        let pp01: Double
        let pp11: Double
        let dt: Double
        let decay: Double
    }

    private struct SmoothState2x2 {
        let x0: Double
        let x1: Double
        let p00: Double
        let p11: Double
    }

    private static func rtsBackward(_ steps: [FilterStep2x2], maxDt: Double = 15.0, minVar: Double = 1e-6) -> [SmoothState2x2] {
        let n = steps.count
        guard n > 0 else { return [] }
        var out = Array(repeating: SmoothState2x2(x0: 0, x1: 0, p00: 0, p11: 0), count: n)
        var xs0 = steps[n - 1].x0
        var xs1 = steps[n - 1].x1
        var ps00 = steps[n - 1].p00
        var ps01 = steps[n - 1].p01
        var ps11 = steps[n - 1].p11
        out[n - 1] = SmoothState2x2(x0: xs0, x1: xs1, p00: ps00, p11: ps11)

        guard n >= 2 else { return out }
        for k in stride(from: n - 2, through: 0, by: -1) {
            let cur = steps[k]
            let nxt = steps[k + 1]
            let dtN = nxt.dt
            let decN = nxt.decay
            if dtN <= 0 || dtN > maxDt {
                xs0 = cur.x0
                xs1 = cur.x1
                ps00 = cur.p00
                ps01 = cur.p01
                ps11 = cur.p11
                out[k] = SmoothState2x2(x0: xs0, x1: xs1, p00: ps00, p11: ps11)
                continue
            }

            let a00 = cur.p00 + cur.p01 * dtN
            let a01 = cur.p01 * decN
            let a10 = cur.p01 + cur.p11 * dtN
            let a11 = cur.p11 * decN

            let det = nxt.pp00 * nxt.pp11 - nxt.pp01 * nxt.pp01
            if abs(det) < 1e-12 {
                xs0 = cur.x0
                xs1 = cur.x1
                ps00 = cur.p00
                ps01 = cur.p01
                ps11 = cur.p11
                out[k] = SmoothState2x2(x0: xs0, x1: xs1, p00: ps00, p11: ps11)
                continue
            }

            let invDet = 1.0 / det
            let ip00 = nxt.pp11 * invDet
            let ip01 = -nxt.pp01 * invDet
            let ip11 = nxt.pp00 * invDet

            let c00 = a00 * ip00 + a01 * ip01
            let c01 = a00 * ip01 + a01 * ip11
            let c10 = a10 * ip00 + a11 * ip01
            let c11 = a10 * ip01 + a11 * ip11

            let dx0 = xs0 - nxt.x0Pred
            let dx1 = xs1 - nxt.x1Pred
            let xs0New = cur.x0 + c00 * dx0 + c01 * dx1
            let xs1New = cur.x1 + c10 * dx0 + c11 * dx1

            let dp00 = ps00 - nxt.pp00
            let dp01 = ps01 - nxt.pp01
            let dp11 = ps11 - nxt.pp11

            let m00 = c00 * dp00 + c01 * dp01
            let m01 = c00 * dp01 + c01 * dp11
            let m10 = c10 * dp00 + c11 * dp01
            let m11 = c10 * dp01 + c11 * dp11

            ps00 = max(minVar, cur.p00 + m00 * c00 + m01 * c01)
            ps01 = cur.p01 + m00 * c10 + m01 * c11
            ps11 = max(1e-6, cur.p11 + m10 * c10 + m11 * c11)
            xs0 = xs0New
            xs1 = xs1New
            out[k] = SmoothState2x2(x0: xs0, x1: xs1, p00: ps00, p11: ps11)
        }
        return out
    }

    static func filter(
        samples: [LocationSample],
        vehicleType: VehicleType,
        allowUnknownSpeedAccuracyForDynamics: Bool = false
    ) -> KalmanTripResult {
        let params = ViimVNextModelBundle.shared?.params(for: vehicleType)
            ?? ViimKalmanVehicleParams.defaults(for: vehicleType)
        let maxReasonableKmh = TripReliabilityRules.maximumReasonableSpeedKmh(for: vehicleType)

        let pts = samples
            .filter {
                TripReliabilityRules.isValidRouteAccuracy($0.horizontalAccuracy) &&
                    $0.latitude.isFinite && (-90...90).contains($0.latitude) &&
                    $0.longitude.isFinite && (-180...180).contains($0.longitude)
            }
            .sorted { $0.timestamp < $1.timestamp }

        guard pts.count >= 2 else {
            return KalmanTripResult(
                distanceMeters: 0,
                maxSpeedKmh: nil,
                validSegmentCount: 0,
                rejectedSegmentCount: 0,
                filteredSpeeds: [],
                rejectedPositionOutliers: 0,
                rejectedSpeedOutliers: 0
            )
        }

        // Local tangent ENU projection centered on first sample
        let lat0 = pts[0].latitude
        let lon0 = pts[0].longitude
        let cosLat0 = cos(lat0 * .pi / 180.0)
        func toENU(_ lat: Double, _ lon: Double) -> (x: Double, y: Double) {
            let dLat = (lat - lat0) * .pi / 180.0
            let dLon = (lon - lon0) * .pi / 180.0
            return (earthRadiusMeters * dLon * cosLat0, earthRadiusMeters * dLat)
        }

        let enu0 = toENU(pts[0].latitude, pts[0].longitude)
        var px = enu0.x
        var py = enu0.y
        var vx = 0.0
        var vy = 0.0
        let sig0 = max(3.0, pts[0].horizontalAccuracy / 1.4)
        var p00x = sig0 * sig0
        var p01x = 0.0
        var p11x = 100.0
        var p00y = sig0 * sig0
        var p01y = 0.0
        var p11y = 100.0
        var lastT = pts[0].timestamp
        var lastReceivedT = pts[0].receivedAt

        var stepsX = [FilterStep2x2(x0: px, x1: vx, p00: p00x, p01: p01x, p11: p11x, x0Pred: px, x1Pred: vx, pp00: p00x, pp01: p01x, pp11: p11x, dt: 0, decay: 1)]
        var stepsY = [FilterStep2x2(x0: py, x1: vy, p00: p00y, p01: p01y, p11: p11y, x0Pred: py, x1Pred: vy, pp00: p00y, pp01: p01y, pp11: p11y, dt: 0, decay: 1)]
        var posMeta: [(timestamp: Date, receivedAt: Date, hAcc: Double, speedKmh: Double, sAcc: Double)] = [
            (pts[0].timestamp, pts[0].receivedAt, pts[0].horizontalAccuracy, pts[0].speedKmh, pts[0].speedAccuracy)
        ]

        var rejectedPos = 0
        let q2 = params.qAccel * params.qAccel

        for cur in pts.dropFirst() {
            let gpsDt = cur.timestamp.timeIntervalSince(lastT)
            let recDt = cur.receivedAt.timeIntervalSince(lastReceivedT)
            let dt = max(gpsDt, recDt)
            guard dt > 0 else {
                rejectedPos += 1
                continue
            }

            let pxPred: Double
            let pyPred: Double
            let vxPred: Double
            let vyPred: Double
            let pp00x: Double
            let pp01x: Double
            let pp11x: Double
            let pp00y: Double
            let pp01y: Double
            let pp11y: Double

            if dt > 15.0 {
                vx = 0
                vy = 0
                let maxMove = (maxReasonableKmh / 3.6) * dt * 0.5
                let addVar = min(maxMove * maxMove, 1e8)
                pp00x = p00x + addVar
                pp01x = 0
                pp11x = 100
                pp00y = p00y + addVar
                pp01y = 0
                pp11y = 100
                pxPred = px
                pyPred = py
                vxPred = 0
                vyPred = 0
            } else {
                let dt2 = dt * dt
                let dt3 = 0.5 * dt2 * dt
                let dt4 = 0.25 * dt2 * dt2
                pxPred = px + vx * dt
                pyPred = py + vy * dt
                vxPred = vx
                vyPred = vy
                pp00x = p00x + 2.0 * dt * p01x + dt2 * p11x + q2 * dt4
                pp01x = p01x + dt * p11x + q2 * dt3
                pp11x = p11x + q2 * dt2
                pp00y = p00y + 2.0 * dt * p01y + dt2 * p11y + q2 * dt4
                pp01y = p01y + dt * p11y + q2 * dt3
                pp11y = p11y + q2 * dt2
            }

            let z = toENU(cur.latitude, cur.longitude)
            let sigM = max(2.5, cur.horizontalAccuracy / 1.4)
            let rm = sigM * sigM
            let yx = z.x - pxPred
            let yy = z.y - pyPred
            let sx = pp00x + rm
            let sy = pp00y + rm
            let maha2 = (yx * yx) / sx + (yy * yy) / sy

            let rawJumpSpd = hypot(z.x - px, z.y - py) / dt * 3.6
            if !rawJumpSpd.isFinite || rawJumpSpd > maxReasonableKmh || (dt <= 15.0 && maha2 > params.chi2PosGate) {
                rejectedPos += 1
                continue
            }

            let kx0 = pp00x / sx
            let kx1 = pp01x / sx
            px = pxPred + kx0 * yx
            vx = vxPred + kx1 * yx
            p11x = pp11x - kx1 * pp01x
            p01x = pp01x - kx0 * pp01x
            p00x = (1.0 - kx0) * pp00x

            let ky0 = pp00y / sy
            let ky1 = pp01y / sy
            py = pyPred + ky0 * yy
            vy = vyPred + ky1 * yy
            p11y = pp11y - ky1 * pp01y
            p01y = pp01y - ky0 * pp01y
            p00y = (1.0 - ky0) * pp00y

            lastT = cur.timestamp
            lastReceivedT = cur.receivedAt
            stepsX.append(FilterStep2x2(x0: px, x1: vx, p00: p00x, p01: p01x, p11: p11x, x0Pred: pxPred, x1Pred: vxPred, pp00: pp00x, pp01: pp01x, pp11: pp11x, dt: dt, decay: 1))
            stepsY.append(FilterStep2x2(x0: py, x1: vy, p00: p00y, p01: p01y, p11: p11y, x0Pred: pyPred, x1Pred: vyPred, pp00: pp00y, pp01: pp01y, pp11: pp11y, dt: dt, decay: 1))
            posMeta.append((cur.timestamp, cur.receivedAt, cur.horizontalAccuracy, cur.speedKmh, cur.speedAccuracy))
        }

        let rtsX = rtsBackward(stepsX)
        let rtsY = rtsBackward(stepsY)

        // Pass B: 1D Speed-Acceleration Kalman + RTS
        let speedPts = samples
            .filter { sample in
                TripReliabilityRules.isValidSpeedAccuracy(sample.horizontalAccuracy) &&
                    (TripReliabilityRules.isValidReportedSpeedAccuracy(sample.speedAccuracy) ||
                        (allowUnknownSpeedAccuracyForDynamics && sample.speedAccuracy < 0)) &&
                    sample.speedKmh.isFinite && sample.speedKmh >= 0 &&
                    sample.speedKmh <= maxReasonableKmh * 1.35
            }
            .sorted { $0.timestamp < $1.timestamp }

        var filteredSpeeds: [KalmanSpeedSample] = []
        var rejectedSpd = 0
        let qj2 = params.qSpeedJerk * params.qSpeedJerk

        if let sp0 = speedPts.first {
            var vs = min(sp0.speedKmh, maxReasonableKmh) / 3.6
            var aS = 0.0
            let sigV0 = max(0.5, sp0.speedAccuracy >= 0 ? sp0.speedAccuracy : max(1.0, sp0.horizontalAccuracy * 0.12))
            var s00 = sigV0 * sigV0
            var s01 = 0.0
            var s11 = 4.0
            var lastTs = sp0.timestamp
            var stepsSpd: [FilterStep2x2] = []
            var spdTimes: [Date] = []

            if sp0.speedKmh <= maxReasonableKmh {
                stepsSpd.append(FilterStep2x2(x0: vs, x1: aS, p00: s00, p01: s01, p11: s11, x0Pred: vs, x1Pred: aS, pp00: s00, pp01: s01, pp11: s11, dt: 0, decay: 1))
                spdTimes.append(sp0.timestamp)
            } else {
                rejectedSpd += 1
            }

            for cur in speedPts.dropFirst() {
                let dt = cur.timestamp.timeIntervalSince(lastTs)
                guard dt > 0 else { continue }
                if dt > 12.0 {
                    if cur.speedKmh > maxReasonableKmh {
                        rejectedSpd += 1
                        continue
                    }
                    let sigV = max(0.4, cur.speedAccuracy >= 0 ? cur.speedAccuracy : max(0.8, cur.horizontalAccuracy * 0.12))
                    vs = cur.speedKmh / 3.6
                    aS = 0
                    s00 = sigV * sigV
                    s01 = 0
                    s11 = 4.0
                    lastTs = cur.timestamp
                    stepsSpd.append(FilterStep2x2(x0: vs, x1: aS, p00: s00, p01: s01, p11: s11, x0Pred: vs, x1Pred: aS, pp00: s00, pp01: s01, pp11: s11, dt: dt, decay: 1))
                    spdTimes.append(cur.timestamp)
                    continue
                }

                let decay = pow(0.85, dt)
                let alphaDt = (1.0 - decay) / (-log(0.85))
                let vsPred = max(0.0, vs + aS * alphaDt)
                let asPred = aS * decay
                let s00p = s00 + 2.0 * dt * s01 + dt * dt * s11 + qj2 * pow(dt, 3) / 3.0
                let s01p = decay * (s01 + dt * s11) + qj2 * (dt * dt) * 0.5
                let s11p = decay * decay * s11 + qj2 * dt

                let zV = cur.speedKmh / 3.6
                let sigV = cur.speedAccuracy >= 0 ? max(0.35, cur.speedAccuracy) : max(0.8, cur.horizontalAccuracy * 0.15)
                let rv = sigV * sigV
                let innov = zV - vsPred
                let sv = s00p + rv
                let maha2v = (innov * innov) / sv

                let rawAccelAbs = abs(zV - vs) / dt
                if cur.speedKmh > maxReasonableKmh || (maha2v > params.chi2SpeedGate && rawAccelAbs > 6.5) {
                    rejectedSpd += 1
                    continue
                }

                let kv0 = s00p / sv
                let kv1 = s01p / sv
                vs = max(0.0, vsPred + kv0 * innov)
                aS = min(5.5, max(-6.5, asPred + kv1 * innov))
                s11 = s11p - kv1 * s01p
                s01 = s01p - kv0 * s01p
                s00 = (1.0 - kv0) * s00p
                lastTs = cur.timestamp
                stepsSpd.append(FilterStep2x2(x0: vs, x1: aS, p00: s00, p01: s01, p11: s11, x0Pred: vsPred, x1Pred: asPred, pp00: s00p, pp01: s01p, pp11: s11p, dt: dt, decay: decay))
                spdTimes.append(cur.timestamp)
            }

            let rtsSpd = rtsBackward(stepsSpd, maxDt: 12.0, minVar: 1e-4)
            filteredSpeeds.reserveCapacity(rtsSpd.count)
            for (tS, state) in zip(spdTimes, rtsSpd) {
                filteredSpeeds.append(KalmanSpeedSample(
                    timestamp: tS,
                    speedMs: max(0.0, state.x0),
                    accelMs2: state.x1,
                    speedStdMs: sqrt(max(1e-4, state.p00)),
                    accelStdMs2: sqrt(max(1e-4, state.p11))
                ))
            }
        }

        // Compute RTS distance with ZUPT + inverse-variance speed/position fusion
        var totalDistance = 0.0
        var validSegCount = 0
        if rtsX.count >= 2 {
            var spdIdx = 0
            for k in 1..<rtsX.count {
                let gpsDt = posMeta[k].timestamp.timeIntervalSince(posMeta[k - 1].timestamp)
                let recDt = posMeta[k].receivedAt.timeIntervalSince(posMeta[k - 1].receivedAt)
                let dt = max(gpsDt, recDt)
                guard dt > 0 else { continue }
                validSegCount += 1
                let dx = rtsX[k].x0 - rtsX[k - 1].x0
                let dy = rtsY[k].x0 - rtsY[k - 1].x0
                let dPos = hypot(dx, dy)
                let vPosAvg = 0.5 * (hypot(rtsX[k - 1].x1, rtsY[k - 1].x1) + hypot(rtsX[k].x1, rtsY[k].x1))

                var v1d: Double?
                var v1dStd = 3.0
                while spdIdx + 1 < filteredSpeeds.count && filteredSpeeds[spdIdx + 1].timestamp <= posMeta[k].timestamp {
                    spdIdx += 1
                }
                if !filteredSpeeds.isEmpty,
                   abs(filteredSpeeds[spdIdx].timestamp.timeIntervalSince(posMeta[k].timestamp)) <= 3.0,
                   spdIdx > 0 {
                    v1d = 0.5 * (filteredSpeeds[spdIdx - 1].speedMs + filteredSpeeds[spdIdx].speedMs)
                    v1dStd = max(0.3, filteredSpeeds[spdIdx].speedStdMs)
                }

                let vEff = v1d ?? vPosAvg
                let posUnc = sqrt(max(0.5, rtsX[k - 1].p00 + rtsY[k - 1].p00 + rtsX[k].p00 + rtsY[k].p00))
                if vEff < 0.75 && dPos < max(3.0, 1.15 * posUnc) {
                    continue
                }

                if dt <= 8.0, let v1d, posMeta[k].sAcc >= 0 {
                    let dSpd = max(0.0, v1d * dt)
                    let varPos = max(1.5, posUnc * posUnc)
                    let varSpd = max(0.5, pow(v1dStd * dt, 2) + 0.15 * dt)
                    let wPos = 1.0 / varPos
                    let wSpd = 1.0 / varSpd
                    totalDistance += (wPos * dPos + wSpd * dSpd) / (wPos + wSpd)
                } else {
                    totalDistance += dPos
                }
            }
        }

        let reliableMaxSpeeds = filteredSpeeds
            .filter { $0.speedStdMs <= 2.5 }
            .map { $0.speedMs * 3.6 }
        let maxSpeed = reliableMaxSpeeds.max()

        return KalmanTripResult(
            distanceMeters: totalDistance,
            maxSpeedKmh: maxSpeed,
            validSegmentCount: validSegCount,
            rejectedSegmentCount: rejectedPos,
            filteredSpeeds: filteredSpeeds,
            rejectedPositionOutliers: rejectedPos,
            rejectedSpeedOutliers: rejectedSpd
        )
    }

    static func elevationProfile(
        points: [(timestamp: Date, latitude: Double, longitude: Double, horizontalAccuracy: Double, altitudeMeters: Double?, verticalAccuracy: Double)],
        referenceDistanceKm: Double,
        qGrade: Double = 0.0035,
        deadbandMeters: Double = 2.8
    ) -> ElevationProfile? {
        guard referenceDistanceKm.isFinite, referenceDistanceKm > 0 else { return nil }
        let valid = points
            .compactMap { pt -> (timestamp: Date, location: CLLocation, altitude: Double, vAcc: Double)? in
                guard let alt = pt.altitudeMeters,
                      alt.isFinite,
                      pt.horizontalAccuracy.isFinite, (0...100).contains(pt.horizontalAccuracy),
                      pt.verticalAccuracy.isFinite, (0...ElevationProfileAnalyzer.maximumVerticalAccuracyMeters).contains(pt.verticalAccuracy) else {
                    return nil
                }
                let coord = CLLocationCoordinate2D(latitude: pt.latitude, longitude: pt.longitude)
                guard CLLocationCoordinate2DIsValid(coord) else { return nil }
                return (pt.timestamp, CLLocation(latitude: pt.latitude, longitude: pt.longitude), alt, pt.verticalAccuracy)
            }
            .sorted { $0.timestamp < $1.timestamp }

        guard valid.count >= 2 else { return nil }

        var xAlt = valid[0].altitude
        var grade = 0.0
        var p00 = max(4.0, valid[0].vAcc * valid[0].vAcc)
        var p01 = 0.0
        var p11 = 0.01
        var steps = [FilterStep2x2(x0: xAlt, x1: grade, p00: p00, p01: p01, p11: p11, x0Pred: xAlt, x1Pred: grade, pp00: p00, pp01: p01, pp11: p11, dt: 0, decay: 1)]
        var analyzedDistance = 0.0
        var prev = valid[0]
        let qg2 = qGrade * qGrade

        for cur in valid.dropFirst() {
            let segD = prev.location.distance(from: cur.location)
            prev = cur
            guard segD.isFinite, segD > 0.5, segD <= ElevationProfileAnalyzer.maximumSegmentDistanceMeters else {
                continue
            }
            let ds = min(segD, 100.0)
            let decay = pow(0.99, ds)
            let xPred = xAlt + grade * ds
            let gPred = grade * decay
            let pp00 = p00 + 2.0 * ds * p01 + ds * ds * p11 + qg2 * pow(ds, 3) / 3.0
            let pp01 = decay * (p01 + ds * p11) + qg2 * (ds * ds) * 0.5
            let pp11 = decay * decay * p11 + qg2 * ds

            let r = pow(max(2.0, cur.vAcc / 1.2), 2)
            let innov = cur.altitude - xPred
            let s = pp00 + r
            let k0 = pp00 / s
            let k1 = pp01 / s
            xAlt = xPred + k0 * innov
            grade = min(0.25, max(-0.25, gPred + k1 * innov))
            p11 = pp11 - k1 * pp01
            p01 = pp01 - k0 * pp01
            p00 = (1.0 - k0) * pp00
            analyzedDistance += segD
            steps.append(FilterStep2x2(x0: xAlt, x1: grade, p00: p00, p01: p01, p11: p11, x0Pred: xPred, x1Pred: gPred, pp00: pp00, pp01: pp01, pp11: pp11, dt: ds, decay: decay))
        }

        let smoothed = rtsBackward(steps, maxDt: 500.0, minVar: 0.25)
        guard !smoothed.isEmpty else { return nil }

        var lastExt = smoothed[0].x0
        var gain = 0.0
        var loss = 0.0
        for st in smoothed.dropFirst() {
            let stdS = sqrt(max(0.25, st.p00))
            let thresh = max(deadbandMeters, 1.5 * stdS)
            let diff = st.x0 - lastExt
            if diff >= thresh {
                gain += diff
                lastExt = st.x0
            } else if diff <= -thresh {
                loss += (-diff)
                lastExt = st.x0
            }
        }

        let coverageRatio = min(1.0, analyzedDistance / (referenceDistanceKm * 1_000.0))
        guard analyzedDistance >= ElevationProfileAnalyzer.minimumAnalyzedDistanceMeters,
              coverageRatio >= ElevationProfileAnalyzer.minimumCoverageRatio else {
            return nil
        }
        return ElevationProfile(
            gainMeters: gain,
            lossMeters: loss,
            analyzedDistanceMeters: analyzedDistance,
            coverageRatio: coverageRatio
        )
    }
}

// MARK: - 6-DOF Collision Feature Extractor & Ring Buffer (50 Hz x 15s)

struct Collision6DOFFrame: Equatable {
    let timestamp: Date
    let userAccelerationG: SIMD3<Double>
    let gravityUnit: SIMD3<Double>
    let rotationRateRadS: SIMD3<Double>
    let gpsSpeedKmh: Double?
    let gpsSpeedAccuracyKmh: Double?
    let gpsTimestamp: Date?
}

enum CollisionSeverityTier: String, Codable, Equatable {
    case ignored
    case review
    case critical
}

struct Collision6DOFPrediction: Equatable {
    let probability: Double
    let tier: CollisionSeverityTier
    let peakTimestamp: Date
    let peakUserAccelerationG: Double
    let peakRotationRate: Double
    let preImpactSpeedKmh: Double
    let postImpactSpeedKmh: Double
    let preImpactSpeedAccuracyKmh: Double?
    let postImpactSpeedAccuracyKmh: Double?
    let gpsDropoutPost: Bool
    let gravityTiltChangeDeg: Double
    let features: [Double]
}

final class Collision6DOFFeatureExtractor {
    static let samplingHz = 50.0
    static let windowFrames = 750 // 15s @ 50Hz
    static let featureOrder = [
        "peak_total_g", "peak_horiz_g", "peak_vert_g", "horiz_to_vert_ratio",
        "filtered_peak_total_g", "filtered_peak_horiz_g",
        "pulse_width_2g_ms", "pulse_width_3g_ms",
        "delta_v_imu_150ms", "delta_v_imu_300ms",
        "impact_energy_g2s", "slide_energy_g2s", "jerk_to_impulse_ratio",
        "pre_freefall_ms", "min_total_accel_pre_g",
        "peak_gyro_rads", "gyro_energy_1s", "gravity_tilt_change_deg",
        "post_stillness_acc_rms", "post_stillness_gyro_rms", "post_to_pre_motion_ratio",
        "pre_speed_kmh", "post_speed_kmh", "conservative_speed_loss_kmh",
        "speed_loss_ratio", "gps_dropout_post"
    ]

    private var buffer: [Collision6DOFFrame] = []

    func reset() {
        buffer.removeAll(keepingCapacity: true)
    }

    var count: Int { buffer.count }

    func append(_ frame: Collision6DOFFrame) {
        buffer.append(frame)
        if buffer.count > Self.windowFrames {
            buffer.removeFirst(buffer.count - Self.windowFrames)
        }
    }

    func extractAndClassify(
        vehicleType: VehicleType,
        frames overrideFrames: [Collision6DOFFrame]? = nil
    ) -> Collision6DOFPrediction? {
        let frames = overrideFrames ?? buffer
        let n = frames.count
        guard n >= 250 else { return nil } // need >= 5s context around peak
        guard let model = ViimVNextModelBundle.shared?.collisionModel(for: vehicleType) else {
            return nil
        }

        let alpha = vehicleType == .voiture ? 0.25 : 0.15
        var aTotalUser = [Double](repeating: 0, count: n)
        var aHoriz = [Double](repeating: 0, count: n)
        var aHorizVec = [SIMD3<Double>](repeating: .zero, count: n)
        var aVert = [Double](repeating: 0, count: n)
        var aTotalWithG = [Double](repeating: 0, count: n)
        var gyroMag = [Double](repeating: 0, count: n)
        var gUnits = [SIMD3<Double>](repeating: .zero, count: n)
        var fltTot = [Double](repeating: 0, count: n)
        var fltHor = [Double](repeating: 0, count: n)

        for i in 0..<n {
            let ua = frames[i].userAccelerationG
            let gRaw = frames[i].gravityUnit
            let gNorm = max(1e-6, simd_length(gRaw))
            let gUnit = gRaw / gNorm
            gUnits[i] = gUnit

            let vert = simd_dot(ua, gUnit)
            let horizVec = ua - vert * gUnit
            let horiz = simd_length(horizVec)
            let tot = simd_length(ua)

            aVert[i] = vert
            aHorizVec[i] = horizVec
            aHoriz[i] = horiz
            aTotalUser[i] = tot
            aTotalWithG[i] = simd_length(ua + gUnit)
            gyroMag[i] = simd_length(frames[i].rotationRateRadS)

            if i == 0 {
                fltTot[0] = tot
                fltHor[0] = horiz
            } else {
                fltTot[i] = alpha * tot + (1.0 - alpha) * fltTot[i - 1]
                fltHor[i] = alpha * horiz + (1.0 - alpha) * fltHor[i - 1]
            }
        }

        // Peak search in central window [min(100, n/5) .. max(n-150, n*2/3)]
        let searchStart = min(100, n / 5)
        let searchEnd = max(searchStart + 1, min(n - 125, n * 2 / 3))
        var peakIdx = searchStart
        var maxAcc = -1.0
        for i in searchStart..<searchEnd {
            if aTotalUser[i] > maxAcc {
                maxAcc = aTotalUser[i]
                peakIdx = i
            }
        }

        let wLo = max(0, peakIdx - 25)
        let wHi = min(n, peakIdx + 26)
        let peakTotalG = aTotalUser[wLo..<wHi].max() ?? 0
        let peakHorizG = aHoriz[wLo..<wHi].max() ?? 0
        let peakVertG = aVert[wLo..<wHi].map(abs).max() ?? 0
        let horizToVert = peakHorizG / max(0.25, peakVertG)
        let filteredPeakTotalG = fltTot[wLo..<wHi].max() ?? 0
        let filteredPeakHorizG = fltHor[wLo..<wHi].max() ?? 0

        let frameMs = 1000.0 / Self.samplingHz
        let pulseWidth2gMs = Double(aTotalUser[wLo..<wHi].filter { $0 >= 2.0 }.count) * frameMs
        let pulseWidth3gMs = Double(aTotalUser[wLo..<wHi].filter { $0 >= 3.0 }.count) * frameMs

        var dv150 = 0.0
        let lo150 = max(0, peakIdx - 4)
        let hi150 = min(n - 8, peakIdx + 3)
        if lo150 <= hi150 {
            for i0 in lo150...hi150 {
                var sumVec = SIMD3<Double>.zero
                for j in i0..<(i0 + 8) { sumVec += aHorizVec[j] }
                let dv = simd_length(sumVec) * (1.0 / Self.samplingHz) * 9.81 * 3.6
                if dv > dv150 { dv150 = dv }
            }
        }

        var dv300 = 0.0
        let lo300 = max(0, peakIdx - 8)
        let hi300 = min(n - 15, peakIdx + 5)
        if lo300 <= hi300 {
            for i0 in lo300...hi300 {
                var sumVec = SIMD3<Double>.zero
                for j in i0..<(i0 + 15) { sumVec += aHorizVec[j] }
                let dv = simd_length(sumVec) * (1.0 / Self.samplingHz) * 9.81 * 3.6
                if dv > dv300 { dv300 = dv }
            }
        }

        let eLo = max(0, peakIdx - 12)
        let eHi = min(n, peakIdx + 25)
        let impactEnergy = aTotalUser[eLo..<eHi].reduce(0.0) { $0 + $1 * $1 } / Self.samplingHz
        let sLo = min(n, peakIdx + 15)
        let sHi = min(n, peakIdx + 175)
        let slideEnergy = sHi > sLo ? (aHoriz[sLo..<sHi].reduce(0.0) { $0 + $1 * $1 } / Self.samplingHz) : 0.0

        var maxJerk = 0.0
        if wHi - wLo > 2 {
            for i in (wLo + 1)..<wHi {
                let j = simd_length(frames[i].userAccelerationG - frames[i - 1].userAccelerationG) * Self.samplingHz
                if j > maxJerk { maxJerk = j }
            }
        }
        let jerkToImp = maxJerk / max(0.5, dv300)

        let ffLo = max(0, peakIdx - 33)
        let ffHi = max(0, peakIdx - 2)
        let preFreefallMs: Double
        let minTotalPre: Double
        if ffHi > ffLo {
            preFreefallMs = Double(aTotalWithG[ffLo..<ffHi].filter { $0 < 0.35 }.count) * frameMs
            minTotalPre = aTotalWithG[ffLo..<ffHi].min() ?? 1.0
        } else {
            preFreefallMs = 0.0
            minTotalPre = 1.0
        }

        let gLo = max(0, peakIdx - 25)
        let gHi = min(n, peakIdx + 50)
        let peakGyro = gyroMag[gLo..<gHi].max() ?? 0
        let gyroEnergy = gyroMag[gLo..<gHi].reduce(0.0) { $0 + $1 * $1 } / Self.samplingHz

        let preGStart = max(0, peakIdx - 125)
        let preGEnd = max(preGStart + 1, peakIdx - 25)
        var preG = SIMD3<Double>.zero
        for i in preGStart..<preGEnd { preG += gUnits[i] }
        preG /= max(1e-6, simd_length(preG))

        let postGStart = min(n - 1, peakIdx + 125)
        let postGEnd = min(n, peakIdx + 275)
        var postG = SIMD3<Double>.zero
        if postGEnd > postGStart {
            for i in postGStart..<postGEnd { postG += gUnits[i] }
            postG /= max(1e-6, simd_length(postG))
        } else {
            postG = gUnits[n - 1]
        }
        let tiltDeg = acos(min(1.0, max(-1.0, simd_dot(preG, postG)))) * 180.0 / .pi

        let stLo = min(n - 1, peakIdx + 125)
        let stHi = min(n, peakIdx + 325)
        let preLo = max(0, peakIdx - 200)
        let preHi = max(preLo + 1, peakIdx - 50)
        let postAccRms = stHi > stLo ? sqrt(aTotalUser[stLo..<stHi].reduce(0.0) { $0 + $1 * $1 } / Double(stHi - stLo)) : 0.0
        let postGyroRms = stHi > stLo ? sqrt(gyroMag[stLo..<stHi].reduce(0.0) { $0 + $1 * $1 } / Double(stHi - stLo)) : 0.0
        let preAccRms = sqrt(aTotalUser[preLo..<preHi].reduce(0.0) { $0 + $1 * $1 } / Double(preHi - preLo))
        let postToPreRatio = postAccRms / max(0.05, preAccRms)

        let peakTime = frames[peakIdx].timestamp
        let preIdx = max(0, peakIdx - 25)
        let preFrame = frames[preIdx]
        let preAge = preFrame.gpsTimestamp.map { preFrame.timestamp.timeIntervalSince($0) } ?? 99.0
        let preSpd: Double
        let preSacc: Double?
        if let spd = preFrame.gpsSpeedKmh,
           let sacc = preFrame.gpsSpeedAccuracyKmh,
           spd.isFinite, spd >= 0,
           sacc.isFinite, (0...9.0).contains(sacc),
           (-0.5...3.0).contains(preAge) {
            preSpd = spd
            preSacc = sacc
        } else {
            preSpd = 0.0
            preSacc = nil
        }

        let postIdx = min(n - 1, peakIdx + 200)
        let postFrame = frames[postIdx]
        let postAge = postFrame.gpsTimestamp.map { postFrame.timestamp.timeIntervalSince($0) } ?? 99.0
        let postValid = postFrame.gpsSpeedKmh.map { $0.isFinite && $0 >= 0 } == true
            && postFrame.gpsSpeedAccuracyKmh.map { $0.isFinite && (0...9.0).contains($0) } == true
            && (-0.5...3.0).contains(postAge)
            && postFrame.gpsTimestamp.map { $0 > peakTime } == true

        let postSpdFeat: Double
        let postSpdOut: Double
        let postSaccOut: Double?
        let consLoss: Double
        let spdLossRatio: Double
        let dropoutFlag: Double
        if postValid, let pSpd = postFrame.gpsSpeedKmh, let pSacc = postFrame.gpsSpeedAccuracyKmh {
            postSpdFeat = pSpd
            postSpdOut = pSpd
            postSaccOut = pSacc
            let effPreSacc = preSacc ?? 9.0
            consLoss = max(0.0, (preSpd - effPreSacc) - (pSpd + pSacc))
            spdLossRatio = max(0.0, (preSpd - pSpd) / max(10.0, preSpd))
            dropoutFlag = 0.0
        } else {
            postSpdFeat = -1.0
            postSpdOut = 0.0
            postSaccOut = nil
            consLoss = -1.0
            spdLossRatio = -1.0
            dropoutFlag = 1.0
        }

        let features: [Double] = [
            peakTotalG, peakHorizG, peakVertG, horizToVert,
            filteredPeakTotalG, filteredPeakHorizG,
            pulseWidth2gMs, pulseWidth3gMs,
            dv150, dv300,
            impactEnergy, slideEnergy, jerkToImp,
            preFreefallMs, minTotalPre,
            peakGyro, gyroEnergy, tiltDeg,
            postAccRms, postGyroRms, postToPreRatio,
            preSpd, postSpdFeat, consLoss, spdLossRatio, dropoutFlag
        ]

        let prob = model.predictProbability(features: features)
        let tier: CollisionSeverityTier
        if prob >= model.tCritical {
            tier = .critical
        } else if prob >= model.tReview {
            tier = .review
        } else {
            tier = .ignored
        }

        return Collision6DOFPrediction(
            probability: prob,
            tier: tier,
            peakTimestamp: peakTime,
            peakUserAccelerationG: peakTotalG,
            peakRotationRate: peakGyro,
            preImpactSpeedKmh: preSpd,
            postImpactSpeedKmh: postSpdOut,
            preImpactSpeedAccuracyKmh: preSacc,
            postImpactSpeedAccuracyKmh: postSaccOut,
            gpsDropoutPost: !postValid,
            gravityTiltChangeDeg: tiltDeg,
            features: features
        )
    }
}

// MARK: - Vehicle Mode Consistency Detector (60s window)

enum DetectedTransportMode: String, Codable, Equatable {
    case moto
    case voiture
    case velo
    case pieton

    var asVehicleType: VehicleType? {
        switch self {
        case .moto: .moto
        case .voiture: .voiture
        case .velo: .velo
        case .pieton: nil
        }
    }

    var localizedTitleKey: String {
        switch self {
        case .moto: "vehicle.type.moto"
        case .voiture: "vehicle.type.voiture"
        case .velo: "vehicle.type.velo"
        case .pieton: "vehicle.mode.pedestrian"
        }
    }
}

struct VehicleModeMismatchAlert: Equatable {
    let declaredVehicle: VehicleType
    let detectedMode: DetectedTransportMode
    let confidence: Double
    let consecutiveWindows: Int
}

struct VehicleModeWindowSample: Equatable {
    let userAccelG: SIMD3<Double>
    let gravityUnit: SIMD3<Double>
    let gyroRadS: SIMD3<Double>
    let speedKmh: Double?
}

@MainActor
final class VehicleModeConsistencyDetector: ObservableObject {
    @Published private(set) var mismatchAlert: VehicleModeMismatchAlert?
    @Published private(set) var lastDetectedMode: DetectedTransportMode?
    @Published private(set) var lastConfidence: Double = 0

    static let windowFrames = 3_000 // 60s @ 50Hz
    private var samples: [VehicleModeWindowSample] = []
    private var declaredVehicle: VehicleType = .moto
    private var consecutiveMismatchCount = 0
    private var lastMismatchMode: DetectedTransportMode?
    private var isDismissedForCurrentSession = false

    func configure(declaredVehicle: VehicleType) {
        if self.declaredVehicle != declaredVehicle {
            self.declaredVehicle = declaredVehicle
            resetSession()
        }
    }

    func resetSession() {
        samples.removeAll(keepingCapacity: true)
        consecutiveMismatchCount = 0
        lastMismatchMode = nil
        mismatchAlert = nil
        isDismissedForCurrentSession = false
    }

    func dismissAlert() {
        isDismissedForCurrentSession = true
        mismatchAlert = nil
    }

    func ingest(sample: VehicleModeWindowSample) {
        samples.append(sample)
        if samples.count >= Self.windowFrames {
            let window = samples
            samples.removeAll(keepingCapacity: true)
            evaluateWindow(window)
        }
    }

    @discardableResult
    func evaluateWindow(_ window: [VehicleModeWindowSample]) -> (mode: DetectedTransportMode, confidence: Double)? {
        guard let model = ViimVNextModelBundle.shared?.vehicleModeModel,
              let features = Self.extractFeatures(from: window) else {
            return nil
        }
        let probs = model.predictProbabilities(features: features)
        guard probs.count == model.classes.count,
              let bestIdx = probs.indices.max(by: { probs[$0] < probs[$1] }),
              let detected = DetectedTransportMode(rawValue: model.classes[bestIdx]) else {
            return nil
        }

        let conf = probs[bestIdx]
        lastDetectedMode = detected
        lastConfidence = conf

        let matchesDeclared = detected.asVehicleType == declaredVehicle
        if !matchesDeclared && conf >= model.highConfThreshold {
            if lastMismatchMode == detected {
                consecutiveMismatchCount += 1
            } else {
                lastMismatchMode = detected
                consecutiveMismatchCount = 1
            }
            if consecutiveMismatchCount >= 3 && !isDismissedForCurrentSession {
                mismatchAlert = VehicleModeMismatchAlert(
                    declaredVehicle: declaredVehicle,
                    detectedMode: detected,
                    confidence: conf,
                    consecutiveWindows: consecutiveMismatchCount
                )
            }
        } else {
            consecutiveMismatchCount = 0
            lastMismatchMode = nil
        }
        return (detected, conf)
    }

    static func extractFeatures(from window: [VehicleModeWindowSample]) -> [Double]? {
        let n = window.count
        guard n >= 250 else { return nil }

        let fs = 50.0
        var speeds = [Double]()
        speeds.reserveCapacity(max(1, n / 50))
        var aVert = [Double](repeating: 0, count: n)
        var aTot = [Double](repeating: 0, count: n)
        var gyroMag = [Double](repeating: 0, count: n)
        var rollDeg = [Double](repeating: 0, count: n)
        var latAcc = [Double](repeating: 0, count: n)

        for i in 0..<n {
            let s = window[i]
            if i % 50 == 0, let spd = s.speedKmh, spd.isFinite, spd >= 0 {
                speeds.append(spd)
            }
            let gNorm = max(1e-6, simd_length(s.gravityUnit))
            let gUnit = s.gravityUnit / gNorm
            let vert = simd_dot(s.userAccelG, gUnit)
            let horizVec = s.userAccelG - vert * gUnit
            aVert[i] = vert
            aTot[i] = simd_length(s.userAccelG)
            gyroMag[i] = simd_length(s.gyroRadS)
            latAcc[i] = simd_length(horizVec)
            rollDeg[i] = atan2(gUnit.x, max(1e-4, abs(gUnit.z))) * 180.0 / .pi
        }

        if speeds.isEmpty { speeds = [0.0] }
        let sortedSpd = speeds.sorted()
        let spdMean = speeds.reduce(0, +) / Double(speeds.count)
        let p90Idx = min(sortedSpd.count - 1, max(0, Int(Double(sortedSpd.count - 1) * 0.90)))
        let spdP90 = sortedSpd[p90Idx]
        let spdVar = speeds.reduce(0.0) { $0 + ($1 - spdMean) * ($1 - spdMean) } / Double(speeds.count)
        let spdStd = sqrt(max(0, spdVar))
        let movingRatio = Double(speeds.filter { $0 > 4.0 }.count) / Double(speeds.count)

        let accRms = sqrt(aTot.reduce(0.0) { $0 + $1 * $1 } / Double(n))
        let gyroRms = sqrt(gyroMag.reduce(0.0) { $0 + $1 * $1 } / Double(n))

        let meanVert = aVert.reduce(0, +) / Double(n)
        let sigVert = aVert.map { $0 - meanVert }

        // Full 50 Hz spectral power in 1-3Hz, 3-8Hz, 8-22Hz using iterative radix-2 FFT (N=2048)
        let fftN = 2048
        var re = [Double](repeating: 0, count: fftN)
        var im = [Double](repeating: 0, count: fftN)
        let copyLen = min(n, fftN)
        for i in 0..<copyLen {
            re[i] = sigVert[n - copyLen + i]
        }
        // Bit-reversal permutation
        var j = 0
        for i in 1..<fftN {
            var bit = fftN >> 1
            while (j & bit) != 0 {
                j ^= bit
                bit >>= 1
            }
            j ^= bit
            if i < j {
                re.swapAt(i, j)
                im.swapAt(i, j)
            }
        }
        // Cooley-Tukey butterflies
        var len = 2
        while len <= fftN {
            let ang = -2.0 * .pi / Double(len)
            let wLenRe = cos(ang)
            let wLenIm = sin(ang)
            var i = 0
            while i < fftN {
                var wRe = 1.0
                var wIm = 0.0
                for k in 0..<(len / 2) {
                    let uRe = re[i + k]
                    let uIm = im[i + k]
                    let vRe = re[i + k + len / 2] * wRe - im[i + k + len / 2] * wIm
                    let vIm = re[i + k + len / 2] * wIm + im[i + k + len / 2] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + len / 2] = uRe - vRe
                    im[i + k + len / 2] = uIm - vIm
                    let nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len <<= 1
        }

        var p13 = 0.0
        var p38 = 0.0
        var p822 = 0.0
        var pTot = 1e-9
        let df = fs / Double(fftN)
        for bin in 1...(fftN / 2) {
            let freq = Double(bin) * df
            if freq < 0.5 || freq > 24.0 { continue }
            let power = re[bin] * re[bin] + im[bin] * im[bin]
            pTot += power
            if freq >= 1.0 && freq < 3.0 { p13 += power }
            else if freq >= 3.0 && freq < 8.0 { p38 += power }
            else if freq >= 8.0 && freq <= 22.0 { p822 += power }
        }

        let r13 = p13 / pTot
        let r38 = p38 / pTot
        let r822 = p822 / pTot
        let hfToLf = (r822 + 1e-4) / (r13 + r38 + 1e-4)

        let meanRoll = rollDeg.reduce(0, +) / Double(n)
        let rollStd = sqrt(rollDeg.reduce(0.0) { $0 + ($1 - meanRoll) * ($1 - meanRoll) } / Double(n))
        let meanLat = latAcc.reduce(0, +) / Double(n)
        let latStd = sqrt(latAcc.reduce(0.0) { $0 + ($1 - meanLat) * ($1 - meanLat) } / Double(n))
        let turnLeanCorr: Double
        if rollStd > 0.1 && latStd > 0.01 {
            var cov = 0.0
            for i in 0..<n { cov += (rollDeg[i] - meanRoll) * (latAcc[i] - meanLat) }
            cov /= Double(n)
            turnLeanCorr = min(1.0, max(-1.0, cov / (rollStd * latStd)))
        } else {
            turnLeanCorr = 0.0
        }

        var jerkSq = 0.0
        for i in 1..<n {
            let j = (aTot[i] - aTot[i - 1]) * fs
            jerkSq += j * j
        }
        let jerkRms = sqrt(jerkSq / Double(max(1, n - 1)))

        var zc = 0
        for i in 1..<n {
            if sigVert[i - 1] * sigVert[i] < 0 { zc += 1 }
        }
        let zcrHz = Double(zc) / (2.0 * (Double(n) / fs))

        return [
            spdMean, spdP90, spdStd, movingRatio,
            accRms, r13, r38, r822, hfToLf,
            gyroRms, rollStd, turnLeanCorr,
            jerkRms, zcrHz
        ]
    }
}
