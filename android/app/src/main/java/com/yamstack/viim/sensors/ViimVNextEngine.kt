package com.yamstack.viim.sensors

import android.content.res.AssetManager
import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.VehicleType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Paramètres Kalman + dynamique par type de véhicule calibrés sur Colab (`viim-vnext-models-v1.json`).
 */
data class VehicleKalmanParams(
    val qAccel: Double,
    val chi2PosGate: Double,
    val qSpeedJerk: Double,
    val chi2SpeedGate: Double,
    val dynAccThresh: Double,
    val dynBrkThresh: Double,
    val dynZUnc: Double,
    val dynMinSec: Double
)

/** Nœud d'arbre GBDT minimal sans dépendance ML externe. */
sealed class GBDTTreeNode {
    data class Leaf(val value: Double) : GBDTTreeNode()
    data class Split(
        val featureIndex: Int,
        val threshold: Double,
        val left: GBDTTreeNode,
        val right: GBDTTreeNode
    ) : GBDTTreeNode()
}

data class BinaryGBDTModel(
    val featureNames: List<String>,
    val tReview: Double,
    val tCritical: Double,
    val trees: List<GBDTTreeNode>
) {
    fun evaluate(features: DoubleArray): Double = ViimVNextModelBundle.evaluateBinaryGBDT(trees, features)
}

data class MulticlassGBDTModel(
    val classes: List<String>,
    val featureNames: List<String>,
    val highConfThreshold: Double,
    val treesByClass: List<List<GBDTTreeNode>>
) {
    fun evaluate(features: DoubleArray): DoubleArray = ViimVNextModelBundle.evaluateMulticlassGBDT(treesByClass, features)
}

/**
 * Charge et évalue les modèles V-Next embarqués (`shared-data/viim-vnext-models-v1.json`).
 * Fournit un repli déterministe sans `Context` Android pour les tests unitaires JVM.
 */
class ViimVNextModelBundle(
    val schemaVersion: String,
    val sha256: String,
    val kalmanParamsByVehicle: Map<VehicleType, VehicleKalmanParams>,
    val motoVspAnchors: List<Pair<Double, Double>>,
    val voitureVspAnchors: List<Pair<Double, Double>>,
    val baselineVspAnchors: List<Pair<Double, Double>>,
    val calibratedClampMin: Double = 0.75,
    val calibratedClampMax: Double = 1.35,
    val carCollisionModel: BinaryGBDTModel? = null,
    val motoCollisionModel: BinaryGBDTModel? = null,
    val vehicleModeModel: MulticlassGBDTModel? = null
) {
    fun kalmanParams(vehicle: VehicleType): VehicleKalmanParams =
        kalmanParamsByVehicle[vehicle] ?: defaultKalmanParams(vehicle)

    fun vspAnchors(vehicle: VehicleType): List<Pair<Double, Double>> = when (vehicle) {
        VehicleType.MOTO -> motoVspAnchors
        VehicleType.VOITURE -> voitureVspAnchors
        VehicleType.VELO -> baselineVspAnchors
    }

    companion object {
        const val ASSET_FILE_NAME = "viim-vnext-models-v1.json"

        val DEFAULT_MOTO_VSP_ANCHORS = listOf(
            15.0 to 1.217, 25.0 to 1.003, 35.0 to 1.034, 48.0 to 1.236,
            65.0 to 1.670, 85.0 to 2.427, 105.0 to 3.560
        )
        val DEFAULT_VOITURE_VSP_ANCHORS = listOf(
            15.0 to 1.873, 27.5 to 1.255, 45.0 to 1.024, 72.5 to 1.049,
            95.0 to 1.257, 120.0 to 1.724
        )
        val DEFAULT_BASELINE_V12_ANCHORS = listOf(
            15.0 to 1.20, 27.5 to 1.12, 45.0 to 1.05, 72.5 to 1.00,
            100.0 to 1.05, 120.0 to 1.12
        )

        fun defaultKalmanParams(vehicle: VehicleType): VehicleKalmanParams = when (vehicle) {
            VehicleType.MOTO -> VehicleKalmanParams(0.5, 9.21, 1.4, 9.0, 1.5, -1.8, 0.0, 0.5)
            VehicleType.VOITURE -> VehicleKalmanParams(0.9, 9.21, 1.4, 9.0, 1.2, -2.6, 0.0, 1.2)
            VehicleType.VELO -> VehicleKalmanParams(0.5, 9.21, 1.4, 13.0, 1.1, -1.8, 0.0, 0.5)
        }

        fun defaultFallback(): ViimVNextModelBundle = ViimVNextModelBundle(
            schemaVersion = "viim-vnext-v1",
            sha256 = "fallback-default",
            kalmanParamsByVehicle = mapOf(
                VehicleType.MOTO to defaultKalmanParams(VehicleType.MOTO),
                VehicleType.VOITURE to defaultKalmanParams(VehicleType.VOITURE),
                VehicleType.VELO to defaultKalmanParams(VehicleType.VELO)
            ),
            motoVspAnchors = DEFAULT_MOTO_VSP_ANCHORS,
            voitureVspAnchors = DEFAULT_VOITURE_VSP_ANCHORS,
            baselineVspAnchors = DEFAULT_BASELINE_V12_ANCHORS
        )

        fun loadFromAssets(assets: AssetManager, fileName: String = ASSET_FILE_NAME): ViimVNextModelBundle =
            runCatching {
                assets.open(fileName).bufferedReader(Charsets.UTF_8).use { fromJson(it.readText()) }
            }.getOrElse { defaultFallback() }

        fun fromJson(rawJson: String): ViimVNextModelBundle {
            val root = Json.parseToJsonElement(rawJson).jsonObject
            val schemaVersion = root["schema_version"]?.jsonPrimitive?.content ?: "viim-vnext-v1"
            val sha256 = root["sha256"]?.jsonPrimitive?.content ?: ""

            val kdRoot = root["kalman_and_dynamics_params"]?.jsonObject
            val kalmanMap = VehicleType.entries.associateWith { vt ->
                val o = kdRoot?.get(vt.storageValue)?.jsonObject
                if (o == null) defaultKalmanParams(vt)
                else VehicleKalmanParams(
                    qAccel = o["q_accel"]!!.jsonPrimitive.double,
                    chi2PosGate = o["chi2_pos_gate"]!!.jsonPrimitive.double,
                    qSpeedJerk = o["q_speed_jerk"]!!.jsonPrimitive.double,
                    chi2SpeedGate = o["chi2_speed_gate"]!!.jsonPrimitive.double,
                    dynAccThresh = o["dyn_acc_thresh"]!!.jsonPrimitive.double,
                    dynBrkThresh = o["dyn_brk_thresh"]!!.jsonPrimitive.double,
                    dynZUnc = o["dyn_z_unc"]!!.jsonPrimitive.double,
                    dynMinSec = o["dyn_min_sec"]!!.jsonPrimitive.double
                )
            }

            val vspObj = root["vsp_fuel_anchors"]?.jsonObject
            fun parseAnchors(key: String, fallback: List<Pair<Double, Double>>): List<Pair<Double, Double>> =
                vspObj?.get(key)?.jsonArray?.map { pair ->
                    val arr = pair.jsonArray
                    arr[0].jsonPrimitive.double to arr[1].jsonPrimitive.double
                } ?: fallback

            val clampArr = vspObj?.get("calibrated_relative_modulation_clamp")?.jsonArray
            val clampMin = clampArr?.getOrNull(0)?.jsonPrimitive?.double ?: 0.75
            val clampMax = clampArr?.getOrNull(1)?.jsonPrimitive?.double ?: 1.35

            val carModel = root["car_collision_model"]?.jsonObject?.let(::parseBinaryModel)
            val motoModel = root["moto_collision_model"]?.jsonObject?.let(::parseBinaryModel)
            val modeModel = root["vehicle_mode_model"]?.jsonObject?.let(::parseMulticlassModel)

            return ViimVNextModelBundle(
                schemaVersion = schemaVersion,
                sha256 = sha256,
                kalmanParamsByVehicle = kalmanMap,
                motoVspAnchors = parseAnchors("moto", DEFAULT_MOTO_VSP_ANCHORS),
                voitureVspAnchors = parseAnchors("voiture", DEFAULT_VOITURE_VSP_ANCHORS),
                baselineVspAnchors = parseAnchors("baseline_v12", DEFAULT_BASELINE_V12_ANCHORS),
                calibratedClampMin = clampMin,
                calibratedClampMax = clampMax,
                carCollisionModel = carModel,
                motoCollisionModel = motoModel,
                vehicleModeModel = modeModel
            )
        }

        private fun parseTree(node: JsonObject): GBDTTreeNode {
            val leaf = node["v"]
            if (leaf != null) return GBDTTreeNode.Leaf(leaf.jsonPrimitive.double)
            return GBDTTreeNode.Split(
                featureIndex = node["f"]!!.jsonPrimitive.int,
                threshold = node["t"]!!.jsonPrimitive.double,
                left = parseTree(node["l"]!!.jsonObject),
                right = parseTree(node["r"]!!.jsonObject)
            )
        }

        private fun parseBinaryModel(obj: JsonObject): BinaryGBDTModel = BinaryGBDTModel(
            featureNames = obj["feature_names"]!!.jsonArray.map { it.jsonPrimitive.content },
            tReview = obj["t_review"]!!.jsonPrimitive.double,
            tCritical = obj["t_critical"]!!.jsonPrimitive.double,
            trees = obj["trees"]!!.jsonArray.map { parseTree(it.jsonObject) }
        )

        private fun parseMulticlassModel(obj: JsonObject): MulticlassGBDTModel = MulticlassGBDTModel(
            classes = obj["classes"]!!.jsonArray.map { it.jsonPrimitive.content },
            featureNames = obj["feature_names"]!!.jsonArray.map { it.jsonPrimitive.content },
            highConfThreshold = obj["high_conf_threshold"]!!.jsonPrimitive.double,
            treesByClass = obj["trees_by_class"]!!.jsonArray.map { clsTrees ->
                clsTrees.jsonArray.map { parseTree(it.jsonObject) }
            }
        )

        fun evalTree(node: GBDTTreeNode, features: DoubleArray): Double {
            var cur = node
            while (cur is GBDTTreeNode.Split) {
                cur = if (features[cur.featureIndex] <= cur.threshold) cur.left else cur.right
            }
            return (cur as GBDTTreeNode.Leaf).value
        }

        fun evaluateBinaryGBDT(trees: List<GBDTTreeNode>, features: DoubleArray): Double {
            var margin = 0.0
            for (i in trees.indices) {
                margin += evalTree(trees[i], features)
            }
            val clipped = margin.coerceIn(-30.0, 30.0)
            return 1.0 / (1.0 + exp(-clipped))
        }

        fun evaluateBinaryGBDT(trees: List<GBDTTreeNode>, features: List<Double>): Double =
            evaluateBinaryGBDT(trees, features.toDoubleArray())

        fun evaluateMulticlassGBDT(treesByClass: List<List<GBDTTreeNode>>, features: DoubleArray): DoubleArray {
            if (treesByClass.isEmpty()) return DoubleArray(0)
            val logits = DoubleArray(treesByClass.size)
            var maxLogit = Double.NEGATIVE_INFINITY
            for (c in treesByClass.indices) {
                var sum = 0.0
                val classTrees = treesByClass[c]
                for (t in classTrees.indices) {
                    sum += evalTree(classTrees[t], features)
                }
                logits[c] = sum
                if (sum > maxLogit) maxLogit = sum
            }
            val probs = DoubleArray(logits.size)
            var tot = 0.0
            for (c in logits.indices) {
                val e = exp(logits[c] - maxLogit)
                probs[c] = e
                tot += e
            }
            if (tot > 0.0) {
                for (c in probs.indices) probs[c] /= tot
            }
            return probs
        }

        fun evaluateMulticlassGBDT(treesByClass: List<List<GBDTTreeNode>>, features: List<Double>): DoubleArray =
            evaluateMulticlassGBDT(treesByClass, features.toDoubleArray())
    }
}

/** Point de vitesse/accélération filtré par Kalman 1D + RTS. */
data class FilteredSpeedPoint(
    val timestampMs: Long,
    val tRelSec: Double,
    val vMs: Double,
    val aMs2: Double,
    val vStdMs: Double,
    val aStdMs2: Double
)

data class FilteredSpeedResult(
    val filteredSpeeds: List<FilteredSpeedPoint>,
    val rejectedSpeedOutliers: Int,
    val maxSpeedKmh: Double?
)

data class FilteredTripResult(
    val distanceMeters: Double,
    val maxSpeedKmh: Double?,
    val filteredSpeeds: List<FilteredSpeedPoint>,
    val acceptedPositionSegments: Int,
    val rejectedPositionOutliers: Int,
    val rejectedSpeedOutliers: Int
)

/**
 * Filtre Kalman 2D (position-vitesse) + Kalman 1D (vitesse-accélération) + lissage RTS rétroactif,
 * gating Mahalanobis chi2, ZUPT (Zero-Velocity Update) et fusion vitesse/position.
 */
object KalmanTripFilter {
    private data class RtsStep(
        val x0: Double, val x1: Double, val p00: Double, val p01: Double, val p11: Double,
        val x0p: Double, val x1p: Double, val pp00: Double, val pp01: Double, val pp11: Double,
        val dt: Double, val decay: Double
    )

    private data class RtsSmoothed(val x0: Double, val x1: Double, val p00: Double, val p11: Double)

    private data class PosMeta(
        val tRelSec: Double,
        val hAcc: Double,
        val speedKmh: Double,
        val sAccMs: Double
    )

    private fun rts2x2Backward(steps: List<RtsStep>, maxStepDt: Double = 15.0, minP00: Double = 1e-6): List<RtsSmoothed> {
        val n = steps.size
        if (n == 0) return emptyList()
        val out = MutableList(n) { RtsSmoothed(0.0, 0.0, 0.0, 0.0) }
        var xs0 = steps.last().x0
        var xs1 = steps.last().x1
        var ps00 = steps.last().p00
        var ps01 = steps.last().p01
        var ps11 = steps.last().p11
        out[n - 1] = RtsSmoothed(xs0, xs1, ps00, ps11)

        for (k in n - 2 downTo 0) {
            val f = steps[k]
            val nxt = steps[k + 1]
            val dtN = nxt.dt
            val decayN = nxt.decay
            if (dtN <= 0.0 || dtN > maxStepDt) {
                xs0 = f.x0; xs1 = f.x1; ps00 = f.p00; ps01 = f.p01; ps11 = f.p11
                out[k] = RtsSmoothed(xs0, xs1, ps00, ps11)
                continue
            }
            val a00 = f.p00 + f.p01 * dtN
            val a01 = f.p01 * decayN
            val a10 = f.p01 + f.p11 * dtN
            val a11 = f.p11 * decayN
            val det = nxt.pp00 * nxt.pp11 - nxt.pp01 * nxt.pp01
            if (abs(det) < 1e-12) {
                xs0 = f.x0; xs1 = f.x1; ps00 = f.p00; ps01 = f.p01; ps11 = f.p11
                out[k] = RtsSmoothed(xs0, xs1, ps00, ps11)
                continue
            }
            val invDet = 1.0 / det
            val ip00 = nxt.pp11 * invDet
            val ip01 = -nxt.pp01 * invDet
            val ip11 = nxt.pp00 * invDet
            val c00 = a00 * ip00 + a01 * ip01
            val c01 = a00 * ip01 + a01 * ip11
            val c10 = a10 * ip00 + a11 * ip01
            val c11 = a10 * ip01 + a11 * ip11

            val dx0 = xs0 - nxt.x0p
            val dx1 = xs1 - nxt.x1p
            val xs0New = f.x0 + c00 * dx0 + c01 * dx1
            val xs1New = f.x1 + c10 * dx0 + c11 * dx1

            val dp00 = ps00 - nxt.pp00
            val dp01 = ps01 - nxt.pp01
            val dp11 = ps11 - nxt.pp11
            val m00 = c00 * dp00 + c01 * dp01
            val m01 = c00 * dp01 + c01 * dp11
            val m10 = c10 * dp00 + c11 * dp01
            val m11 = c10 * dp01 + c11 * dp11

            ps00 = max(minP00, f.p00 + m00 * c00 + m01 * c01)
            ps01 = f.p01 + m00 * c10 + m01 * c11
            ps11 = max(1e-6, f.p11 + m10 * c10 + m11 * c11)
            xs0 = xs0New
            xs1 = xs1New
            out[k] = RtsSmoothed(xs0, xs1, ps00, ps11)
        }
        return out
    }

    fun filterTrip(
        samples: List<LocationSample>,
        vehicle: VehicleType,
        modelBundle: ViimVNextModelBundle = ViimVNextModelBundle.defaultFallback()
    ): FilteredTripResult {
        val params = modelBundle.kalmanParams(vehicle)
        val maxReasonable = vehicle.maximumReasonableSpeedKmh
        val pts = samples.filter {
            it.horizontalAccuracyMeters in 0f..100f &&
                it.latitude.isFinite() && it.latitude in -90.0..90.0 &&
                it.longitude.isFinite() && it.longitude in -180.0..180.0
        }.sortedBy { it.timestampMs }

        if (pts.size < 2) {
            return FilteredTripResult(0.0, null, emptyList(), 0, 0, 0)
        }

        val lat0 = pts.first().latitude
        val lon0 = pts.first().longitude
        val cosLat = cos(Math.toRadians(lat0))
        val t0Ms = pts.first().timestampMs

        fun xMeters(s: LocationSample) = (s.longitude - lon0) * 111_320.0 * cosLat
        fun yMeters(s: LocationSample) = (s.latitude - lat0) * 110_540.0
        fun tRel(s: LocationSample) = (s.timestampMs - t0Ms) / 1000.0

        // --- Passe A : Kalman 2D Position-Vitesse + RTS ---
        val p0 = pts.first()
        var px = xMeters(p0)
        var py = yMeters(p0)
        var vx = 0.0
        var vy = 0.0
        val sig0 = max(3.0, p0.horizontalAccuracyMeters / 1.4)
        var p00x = sig0 * sig0
        var p01x = 0.0
        var p11x = 100.0
        var p00y = sig0 * sig0
        var p01y = 0.0
        var p11y = 100.0
        var lastT = tRel(p0)

        val stepsX = mutableListOf(RtsStep(px, vx, p00x, p01x, p11x, px, vx, p00x, p01x, p11x, 0.0, 1.0))
        val stepsY = mutableListOf(RtsStep(py, vy, p00y, p01y, p11y, py, vy, p00y, p01y, p11y, 0.0, 1.0))
        val posMeta = mutableListOf(
            PosMeta(lastT, p0.horizontalAccuracyMeters.toDouble(), p0.speedKmh, p0.speedAccuracyMetersPerSecond?.toDouble() ?: -1.0)
        )
        var rejectedPos = 0
        val q2 = params.qAccel * params.qAccel

        for (i in 1 until pts.size) {
            val cur = pts[i]
            val tCur = tRel(cur)
            val dt = tCur - lastT
            if (dt <= 0.0) continue

            val pxPred: Double
            val pyPred: Double
            val vxPred: Double
            val vyPred: Double
            val pp00x: Double
            val pp01x: Double
            val pp11x: Double
            val pp00y: Double
            val pp01y: Double
            val pp11y: Double

            if (dt > 15.0) {
                vx = 0.0; vy = 0.0
                val maxMove = (maxReasonable / 3.6) * dt * 0.5
                val addVar = min(maxMove * maxMove, 1e8)
                pp00x = p00x + addVar; pp01x = 0.0; pp11x = 100.0
                pp00y = p00y + addVar; pp01y = 0.0; pp11y = 100.0
                pxPred = px; pyPred = py; vxPred = 0.0; vyPred = 0.0
            } else {
                val dt2 = dt * dt
                val dt3 = 0.5 * dt2 * dt
                val dt4 = 0.25 * dt2 * dt2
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

            val zx = xMeters(cur)
            val zy = yMeters(cur)
            val sigM = max(2.5, cur.horizontalAccuracyMeters / 1.4)
            val rm = sigM * sigM
            val yx = zx - pxPred
            val yy = zy - pyPred
            val sx = pp00x + rm
            val sy = pp00y + rm
            val maha2 = (yx * yx) / sx + (yy * yy) / sy

            val rawJumpSpd = hypot(zx - px, zy - py) / dt * 3.6
            if (rawJumpSpd > maxReasonable * 1.15 || (dt <= 15.0 && maha2 > params.chi2PosGate)) {
                rejectedPos++
                continue
            }

            val kx0 = pp00x / sx
            val kx1 = pp01x / sx
            px = pxPred + kx0 * yx
            vx = vxPred + kx1 * yx
            p11x = pp11x - kx1 * pp01x
            p01x = pp01x - kx0 * pp01x
            p00x = (1.0 - kx0) * pp00x

            val ky0 = pp00y / sy
            val ky1 = pp01y / sy
            py = pyPred + ky0 * yy
            vy = vyPred + ky1 * yy
            p11y = pp11y - ky1 * pp01y
            p01y = pp01y - ky0 * pp01y
            p00y = (1.0 - ky0) * pp00y

            lastT = tCur
            stepsX += RtsStep(px, vx, p00x, p01x, p11x, pxPred, vxPred, pp00x, pp01x, pp11x, dt, 1.0)
            stepsY += RtsStep(py, vy, p00y, p01y, p11y, pyPred, vyPred, pp00y, pp01y, pp11y, dt, 1.0)
            posMeta += PosMeta(
                tCur,
                cur.horizontalAccuracyMeters.toDouble(),
                cur.speedKmh,
                cur.speedAccuracyMetersPerSecond?.toDouble() ?: -1.0
            )
        }

        val rtsX = rts2x2Backward(stepsX)
        val rtsY = rts2x2Backward(stepsY)

        // --- Passe B : Kalman 1D Vitesse-Accélération + RTS ---
        val speedRes = filter1DSpeed(samples, vehicle, params, t0Ms)
        val filteredSpeeds = speedRes.filteredSpeeds

        // --- Distance RTS avec ZUPT + fusion variance inverse vitesse/position ---
        var totalDist = 0.0
        if (rtsX.size >= 2) {
            var spdIdx = 0
            for (k in 1 until rtsX.size) {
                val tPrev = posMeta[k - 1].tRelSec
                val tCur = posMeta[k].tRelSec
                val dt = tCur - tPrev
                if (dt <= 0.0) continue

                val dx = rtsX[k].x0 - rtsX[k - 1].x0
                val dy = rtsY[k].x0 - rtsY[k - 1].x0
                val dPos = hypot(dx, dy)
                val vPosAvg = 0.5 * (hypot(rtsX[k - 1].x1, rtsY[k - 1].x1) + hypot(rtsX[k].x1, rtsY[k].x1))

                while (spdIdx + 1 < filteredSpeeds.size && filteredSpeeds[spdIdx + 1].tRelSec <= tCur) {
                    spdIdx++
                }
                val v1d: Double?
                val v1dStd: Double
                if (filteredSpeeds.isNotEmpty() && abs(filteredSpeeds[spdIdx].tRelSec - tCur) <= 3.0 && spdIdx > 0) {
                    v1d = 0.5 * (filteredSpeeds[spdIdx - 1].vMs + filteredSpeeds[spdIdx].vMs)
                    v1dStd = max(0.3, filteredSpeeds[spdIdx].vStdMs)
                } else {
                    v1d = null
                    v1dStd = 3.0
                }

                val vEff = v1d ?: vPosAvg
                val posUnc = sqrt(max(0.5, rtsX[k - 1].p00 + rtsY[k - 1].p00 + rtsX[k].p00 + rtsY[k].p00))
                // ZUPT : immobilisation quand vitesse effective < 0.70 m/s et déplacement dans l'incertitude
                if (vEff < 0.70 && dPos < max(2.5, 1.15 * posUnc)) {
                    continue
                }

                val segD = if (dt <= 8.0 && v1d != null && posMeta[k].sAccMs >= 0.0) {
                    val dSpd = max(0.0, v1d * dt)
                    val varPos = max(1.5, posUnc * posUnc)
                    val varSpd = max(0.5, (v1dStd * dt).pow(2) + 0.15 * dt)
                    val wPos = 1.0 / varPos
                    val wSpd = 1.0 / varSpd
                    (wPos * dPos + wSpd * dSpd) / (wPos + wSpd)
                } else {
                    dPos
                }
                totalDist += segD
            }
        }

        val acceptedPosSegments = max(0, rtsX.size - 1)
        return FilteredTripResult(
            distanceMeters = totalDist,
            maxSpeedKmh = speedRes.maxSpeedKmh,
            filteredSpeeds = filteredSpeeds,
            acceptedPositionSegments = acceptedPosSegments,
            rejectedPositionOutliers = rejectedPos,
            rejectedSpeedOutliers = speedRes.rejectedSpeedOutliers
        )
    }

    fun filter1DSpeed(
        samples: List<LocationSample>,
        vehicle: VehicleType,
        params: VehicleKalmanParams = ViimVNextModelBundle.defaultKalmanParams(vehicle),
        originTimestampMs: Long? = null
    ): FilteredSpeedResult {
        val maxReasonable = vehicle.maximumReasonableSpeedKmh
        val speedPts = samples.filter {
            it.horizontalAccuracyMeters in 0f..60f &&
                it.speedKmh.isFinite() && it.speedKmh in 0.0..(maxReasonable * 1.35)
        }.sortedBy { it.timestampMs }

        if (speedPts.isEmpty()) return FilteredSpeedResult(emptyList(), 0, null)

        val t0Ms = originTimestampMs ?: speedPts.first().timestampMs
        fun tRel(s: LocationSample) = (s.timestampMs - t0Ms) / 1000.0

        val qj2 = params.qSpeedJerk * params.qSpeedJerk
        val sp0 = speedPts.first()
        var vs = min(sp0.speedKmh, maxReasonable) / 3.6
        var aS = 0.0
        val sAcc0 = sp0.speedAccuracyMetersPerSecond?.toDouble() ?: -1.0
        val sigV0 = max(0.5, if (sAcc0 > 0.0) sAcc0 else max(1.0, sp0.horizontalAccuracyMeters * 0.12))
        var s00 = sigV0 * sigV0
        var s01 = 0.0
        var s11 = 4.0
        var lastTs = tRel(sp0)

        val stepsSpd = mutableListOf<RtsStep>()
        val spdMeta = mutableListOf<Pair<Long, Double>>()
        if (vs * 3.6 <= maxReasonable) {
            stepsSpd += RtsStep(vs, aS, s00, s01, s11, vs, aS, s00, s01, s11, 0.0, 1.0)
            spdMeta += sp0.timestampMs to lastTs
        }

        var rejectedSpd = 0
        for (i in 1 until speedPts.size) {
            val cur = speedPts[i]
            val tCur = tRel(cur)
            val dt = tCur - lastTs
            if (dt <= 0.0) continue

            val curSAcc = cur.speedAccuracyMetersPerSecond?.toDouble() ?: -1.0
            if (dt > 12.0) {
                if (cur.speedKmh > maxReasonable) {
                    rejectedSpd++
                    continue
                }
                val vRaw = cur.speedKmh / 3.6
                val sigV = max(0.4, if (curSAcc > 0.0) curSAcc else max(0.8, cur.horizontalAccuracyMeters * 0.12))
                vs = vRaw; aS = 0.0
                s00 = sigV * sigV; s01 = 0.0; s11 = 4.0
                lastTs = tCur
                stepsSpd += RtsStep(vs, aS, s00, s01, s11, vs, aS, s00, s01, s11, dt, 1.0)
                spdMeta += cur.timestampMs to tCur
                continue
            }

            val decay = 0.85.pow(dt)
            val vsPred = vs + aS * dt
            val asPred = aS * decay
            val s00p = s00 + 2.0 * dt * s01 + dt * dt * s11 + qj2 * dt.pow(3) / 3.0
            val s01p = decay * (s01 + dt * s11) + qj2 * (dt * dt) * 0.5
            val s11p = decay * decay * s11 + qj2 * dt

            val zV = cur.speedKmh / 3.6
            val sigV = if (curSAcc >= 0.0) max(0.35, curSAcc) else max(0.8, cur.horizontalAccuracyMeters * 0.15)
            val rV = sigV * sigV
            val innov = zV - vsPred
            val sV = s00p + rV
            val maha2V = (innov * innov) / sV

            if (cur.speedKmh > maxReasonable || maha2V > params.chi2SpeedGate) {
                rejectedSpd++
                continue
            }

            val kv0 = s00p / sV
            val kv1 = s01p / sV
            vs = max(0.0, vsPred + kv0 * innov)
            aS = asPred + kv1 * innov
            s11 = s11p - kv1 * s01p
            s01 = s01p - kv0 * s01p
            s00 = (1.0 - kv0) * s00p
            lastTs = tCur

            stepsSpd += RtsStep(vs, aS, s00, s01, s11, vsPred, asPred, s00p, s01p, s11p, dt, decay)
            spdMeta += cur.timestampMs to tCur
        }

        val rtsSpd = rts2x2Backward(stepsSpd, maxStepDt = 12.0)
        val filtered = rtsSpd.mapIndexed { idx, r ->
            val (tsMs, tRelSec) = spdMeta[idx]
            FilteredSpeedPoint(
                timestampMs = tsMs,
                tRelSec = tRelSec,
                vMs = max(0.0, r.x0),
                aMs2 = r.x1,
                vStdMs = sqrt(max(1e-4, r.p00)),
                aStdMs2 = sqrt(max(1e-4, r.p11))
            )
        }
        val maxSpeedKmh = filtered.filter { it.vStdMs <= 2.5 }.maxOfOrNull { it.vMs * 3.6 }
        return FilteredSpeedResult(filtered, rejectedSpd, maxSpeedKmh)
    }

    /** Filtre Kalman 1D + RTS indexé sur la distance `ds` pour l'altitude et le dénivelé. */
    fun filterElevation(
        samples: List<LocationSample>,
        referenceDistanceKm: Double,
        qGrade: Double = 0.0035,
        deadbandMeters: Double = 2.8
    ): ElevationProfile? {
        if (!referenceDistanceKm.isFinite() || referenceDistanceKm <= 0.0) return null
        val pts = samples.filter {
            val alt = it.altitudeMeters
            it.latitude.isFinite() && it.latitude in -90.0..90.0 &&
                it.longitude.isFinite() && it.longitude in -180.0..180.0 &&
                it.horizontalAccuracyMeters in 0f..100f &&
                alt != null && alt.isFinite() &&
                it.verticalAccuracyMeters.isFinite() && it.verticalAccuracyMeters in 0.0..20.0
        }.sortedBy { it.timestampMs }
        if (pts.size < 2) return null

        val lat0 = pts.first().latitude
        val lon0 = pts.first().longitude
        val cosLat = cos(Math.toRadians(lat0))
        fun xM(s: LocationSample) = (s.longitude - lon0) * 111_320.0 * cosLat
        fun yM(s: LocationSample) = (s.latitude - lat0) * 110_540.0

        var xAlt = pts.first().altitudeMeters!!
        var grade = 0.0
        var p00 = max(4.0, pts.first().verticalAccuracyMeters.pow(2))
        var p01 = 0.0
        var p11 = 0.01
        val steps = mutableListOf(RtsStep(xAlt, grade, p00, p01, p11, xAlt, grade, p00, p01, p11, 0.0, 1.0))
        var analyzedDist = 0.0
        var prev = pts.first()
        val qg2 = qGrade * qGrade

        for (i in 1 until pts.size) {
            val cur = pts[i]
            val segD = hypot(xM(cur) - xM(prev), yM(cur) - yM(prev))
            prev = cur
            if (!segD.isFinite() || segD <= 0.5 || segD > 500.0) continue

            val ds = min(segD, 100.0)
            val decay = 0.99.pow(ds)
            val xPred = xAlt + grade * ds
            val gPred = grade * decay
            val pp00 = p00 + 2.0 * ds * p01 + ds * ds * p11 + qg2 * ds.pow(3) / 3.0
            val pp01 = decay * (p01 + ds * p11) + qg2 * (ds * ds) * 0.5
            val pp11 = decay * decay * p11 + qg2 * ds

            val r = max(2.0, cur.verticalAccuracyMeters / 1.2).pow(2)
            val innov = cur.altitudeMeters!! - xPred
            val s = pp00 + r
            val k0 = pp00 / s
            val k1 = pp01 / s
            xAlt = xPred + k0 * innov
            grade = (gPred + k1 * innov).coerceIn(-0.25, 0.25)
            p11 = pp11 - k1 * pp01
            p01 = pp01 - k0 * pp01
            p00 = (1.0 - k0) * pp00
            analyzedDist += segD
            steps += RtsStep(xAlt, grade, p00, p01, p11, xPred, gPred, pp00, pp01, pp11, ds, decay)
        }

        val smoothed = rts2x2Backward(steps, maxStepDt = 100.0, minP00 = 0.25)
        var lastExt = smoothed.first().x0
        var gain = 0.0
        var loss = 0.0
        for (i in 1 until smoothed.size) {
            val altS = smoothed[i].x0
            val stdS = sqrt(max(0.25, smoothed[i].p00))
            val thresh = max(deadbandMeters, 1.5 * stdS)
            val diff = altS - lastExt
            if (diff >= thresh) {
                gain += diff
                lastExt = altS
            } else if (diff <= -thresh) {
                loss += -diff
                lastExt = altS
            }
        }

        val coverage = min(1.0, analyzedDist / (referenceDistanceKm * 1000.0))
        if (analyzedDist < 300.0 || coverage < ElevationProfileAnalyzer.minimumCoverageRatio) return null
        return ElevationProfile(gain, loss, analyzedDist, coverage)
    }
}

/** Échantillon IMU 6-DOF + GPS à 50 Hz (accélérations en G, gyro en rad/s). */
data class Collision6DOFSample(
    val timestampMs: Long,
    val userAccelX: Double,
    val userAccelY: Double,
    val userAccelZ: Double,
    val gravityX: Double,
    val gravityY: Double,
    val gravityZ: Double,
    val gyroX: Double,
    val gyroY: Double,
    val gyroZ: Double,
    val gpsSpeedKmh: Double? = null,
    val gpsSpeedAccuracyKmh: Double? = null,
    val gpsTimestampMs: Long? = null
)

enum class CollisionSeverityTier { REJECTED, REVIEW, SUSPECTED_CRITICAL }

data class Collision6DOFClassification(
    val probability: Double,
    val tier: CollisionSeverityTier,
    val features: DoubleArray,
    val gpsDropoutPost: Boolean,
    val gravityTiltChangeDeg: Double,
    val peakTotalG: Double,
    val preSpeedKmh: Double,
    val postSpeedKmh: Double,
    val conservativeSpeedLossKmh: Double
)

/**
 * Buffer circulaire 15 s @ 50 Hz (750 frames) et extracteur des 26 features physiques 6-DOF
 * pour `car_collision_model` et `moto_collision_model`.
 * Mode observation / shadow uniquement : aucune alerte ni appel réseau.
 */
class Collision6DOFFeatureExtractor(private val capacity: Int = WINDOW_FRAMES) {
    private val buffer = ArrayDeque<Collision6DOFSample>(capacity + 1)

    val size: Int get() = buffer.size

    fun clear() {
        buffer.clear()
    }

    fun push(sample: Collision6DOFSample) {
        if (buffer.size >= capacity) buffer.removeFirst()
        buffer.addLast(sample)
    }

    fun snapshot(): List<Collision6DOFSample> = buffer.toList()

    fun hasPreTrigger(sample: Collision6DOFSample): Boolean {
        val accTotal = hypot3(sample.userAccelX, sample.userAccelY, sample.userAccelZ)
        val gyroMag = hypot3(sample.gyroX, sample.gyroY, sample.gyroZ)
        return accTotal >= PRE_TRIGGER_ACCEL_G || gyroMag > PRE_TRIGGER_GYRO_RADS
    }

    fun extractFeatures(
        frames: List<Collision6DOFSample> = snapshot(),
        vehicleType: VehicleType
    ): DoubleArray? {
        val n = frames.size
        if (n < 50) return null

        val alpha = if (vehicleType == VehicleType.VOITURE) 0.25 else 0.15

        val uaX = DoubleArray(n)
        val uaY = DoubleArray(n)
        val uaZ = DoubleArray(n)
        val gUnitX = DoubleArray(n)
        val gUnitY = DoubleArray(n)
        val gUnitZ = DoubleArray(n)
        val aVert = DoubleArray(n)
        val aHorizX = DoubleArray(n)
        val aHorizY = DoubleArray(n)
        val aHorizZ = DoubleArray(n)
        val aHoriz = DoubleArray(n)
        val aTotalUser = DoubleArray(n)
        val aTotalWithG = DoubleArray(n)
        val gyroMag = DoubleArray(n)
        val fltTot = DoubleArray(n)
        val fltHor = DoubleArray(n)

        for (i in 0 until n) {
            val f = frames[i]
            uaX[i] = f.userAccelX; uaY[i] = f.userAccelY; uaZ[i] = f.userAccelZ
            val gNorm = max(1e-6, hypot3(f.gravityX, f.gravityY, f.gravityZ))
            val gx = f.gravityX / gNorm
            val gy = f.gravityY / gNorm
            val gz = f.gravityZ / gNorm
            gUnitX[i] = gx; gUnitY[i] = gy; gUnitZ[i] = gz

            val av = uaX[i] * gx + uaY[i] * gy + uaZ[i] * gz
            aVert[i] = av
            val hx = uaX[i] - av * gx
            val hy = uaY[i] - av * gy
            val hz = uaZ[i] - av * gz
            aHorizX[i] = hx; aHorizY[i] = hy; aHorizZ[i] = hz
            aHoriz[i] = hypot3(hx, hy, hz)
            aTotalUser[i] = hypot3(uaX[i], uaY[i], uaZ[i])
            aTotalWithG[i] = hypot3(uaX[i] + gx, uaY[i] + gy, uaZ[i] + gz)
            gyroMag[i] = hypot3(f.gyroX, f.gyroY, f.gyroZ)

            if (i == 0) {
                fltTot[0] = aTotalUser[0]
                fltHor[0] = aHoriz[0]
            } else {
                fltTot[i] = alpha * aTotalUser[i] + (1.0 - alpha) * fltTot[i - 1]
                fltHor[i] = alpha * aHoriz[i] + (1.0 - alpha) * fltHor[i - 1]
            }
        }

        // Recherche du pic candidat dans la région centrale [2s, 10s] (ou proportionnelle si < 750 frames)
        val searchStart = min(100, n / 4)
        val searchEnd = min(500, n).coerceAtLeast(searchStart + 1)
        var peakIdx = searchStart
        var bestPeak = aTotalUser[searchStart]
        for (i in (searchStart + 1) until searchEnd) {
            if (aTotalUser[i] > bestPeak) {
                bestPeak = aTotalUser[i]
                peakIdx = i
            }
        }

        val wLo = max(0, peakIdx - 25)
        val wHi = min(n, peakIdx + 26)
        var peakTotalG = 0.0
        var peakHorizG = 0.0
        var peakVertG = 0.0
        var fltPeakTot = 0.0
        var fltPeakHor = 0.0
        var pw2 = 0
        var pw3 = 0
        for (i in wLo until wHi) {
            if (aTotalUser[i] > peakTotalG) peakTotalG = aTotalUser[i]
            if (aHoriz[i] > peakHorizG) peakHorizG = aHoriz[i]
            val avAbs = abs(aVert[i])
            if (avAbs > peakVertG) peakVertG = avAbs
            if (fltTot[i] > fltPeakTot) fltPeakTot = fltTot[i]
            if (fltHor[i] > fltPeakHor) fltPeakHor = fltHor[i]
            if (aTotalUser[i] >= 2.0) pw2++
            if (aTotalUser[i] >= 3.0) pw3++
        }
        val horizToVert = peakHorizG / max(0.25, peakVertG)
        val pulseWidth2gMs = pw2 * (1000.0 / FS)
        val pulseWidth3gMs = pw3 * (1000.0 / FS)

        // IMU delta-V autour du pic (fenêtres 150 ms et 300 ms)
        var dv150 = 0.0
        val dv150Start = max(0, peakIdx - 4)
        val dv150End = min(n - 8, peakIdx + 3)
        for (i0 in dv150Start until dv150End) {
            var sx = 0.0; var sy = 0.0; var sz = 0.0
            for (j in i0 until (i0 + 8)) { sx += aHorizX[j]; sy += aHorizY[j]; sz += aHorizZ[j] }
            val dv = hypot3(sx, sy, sz) * (1.0 / FS) * 9.81 * 3.6
            if (dv > dv150) dv150 = dv
        }
        var dv300 = 0.0
        val dv300Start = max(0, peakIdx - 8)
        val dv300End = min(n - 15, peakIdx + 5)
        for (i0 in dv300Start until dv300End) {
            var sx = 0.0; var sy = 0.0; var sz = 0.0
            for (j in i0 until (i0 + 15)) { sx += aHorizX[j]; sy += aHorizY[j]; sz += aHorizZ[j] }
            val dv = hypot3(sx, sy, sz) * (1.0 / FS) * 9.81 * 3.6
            if (dv > dv300) dv300 = dv
        }

        // Énergie d'impact (-0.25s..+0.5s) et énergie de glissade (+0.3s..+3.5s)
        val eLo = max(0, peakIdx - 12)
        val eHi = min(n, peakIdx + 25)
        var impactEnergy = 0.0
        for (i in eLo until eHi) impactEnergy += aTotalUser[i] * aTotalUser[i]
        impactEnergy /= FS

        val sLo = min(n, peakIdx + 15)
        val sHi = min(n, peakIdx + 175)
        var slideEnergy = 0.0
        for (i in sLo until sHi) slideEnergy += aHoriz[i] * aHoriz[i]
        slideEnergy /= FS

        // Jerk-to-impulse ratio
        var maxJerk = 0.0
        if (wHi - wLo > 2) {
            for (i in wLo until (wHi - 1)) {
                val j = hypot3(uaX[i + 1] - uaX[i], uaY[i + 1] - uaY[i], uaZ[i + 1] - uaZ[i]) * FS
                if (j > maxJerk) maxJerk = j
            }
        }
        val jerkToImp = maxJerk / max(0.5, dv300)

        // Détecteur de chute libre pré-impact (-0.65s..-0.04s)
        val ffLo = max(0, peakIdx - 33)
        val ffHi = max(0, peakIdx - 2)
        var preFreefallMs = 0.0
        var minTotalPre = 1.0
        if (ffHi > ffLo) {
            var ffCount = 0
            minTotalPre = Double.POSITIVE_INFINITY
            for (i in ffLo until ffHi) {
                val v = aTotalWithG[i]
                if (v < 0.35) ffCount++
                if (v < minTotalPre) minTotalPre = v
            }
            preFreefallMs = ffCount * (1000.0 / FS)
        }

        // Gyroscope & bascule du vecteur gravité
        val gLo = max(0, peakIdx - 25)
        val gHi = min(n, peakIdx + 50)
        var peakGyro = 0.0
        var gyroEnergy = 0.0
        for (i in gLo until gHi) {
            val gm = gyroMag[i]
            if (gm > peakGyro) peakGyro = gm
            gyroEnergy += gm * gm
        }
        gyroEnergy /= FS

        val preG = meanUnit3(gUnitX, gUnitY, gUnitZ, max(0, peakIdx - 125), max(1, peakIdx - 25))
        val postG = meanUnit3(gUnitX, gUnitY, gUnitZ, min(n - 1, peakIdx + 125), min(n, peakIdx + 275))
        val dotG = (preG[0] * postG[0] + preG[1] * postG[1] + preG[2] * postG[2]).coerceIn(-1.0, 1.0)
        val tiltDeg = Math.toDegrees(acos(dotG))

        // Immobilité post-impact (+2.5s..+6.5s) vs mouvement pré-impact (-4.0s..-1.0s)
        val stLo = min(n - 1, peakIdx + 125)
        val stHi = min(n, peakIdx + 325)
        val preLo = max(0, peakIdx - 200)
        val preHi = max(1, peakIdx - 50)
        val postAccRms = rmsSlice(aTotalUser, stLo, stHi, 0.0)
        val postGyroRms = rmsSlice(gyroMag, stLo, stHi, 0.0)
        val preAccRms = rmsSlice(aTotalUser, preLo, preHi, 0.1)
        val postToPreRatio = postAccRms / max(0.05, preAccRms)

        // Vitesse GPS pré/post et détection coupure GPS
        val preIdx = max(0, peakIdx - 25)
        val preFrame = frames[preIdx]
        val preSpd: Double
        val preSacc: Double
        val preAgeSec = preFrame.gpsTimestampMs?.let { (preFrame.timestampMs - it) / 1000.0 }
        if (preFrame.gpsSpeedKmh != null && preFrame.gpsSpeedKmh.isFinite() &&
            preFrame.gpsSpeedAccuracyKmh != null && preFrame.gpsSpeedAccuracyKmh in 0.0..9.0 &&
            preAgeSec != null && preAgeSec in -0.5..3.0
        ) {
            preSpd = preFrame.gpsSpeedKmh
            preSacc = preFrame.gpsSpeedAccuracyKmh
        } else {
            preSpd = 0.0
            preSacc = 9.0
        }

        val postCheckIdx = min(n - 1, peakIdx + 200)
        val postFrame = frames[postCheckIdx]
        val peakTsMs = frames[peakIdx].timestampMs
        val postAgeSec = postFrame.gpsTimestampMs?.let { (postFrame.timestampMs - it) / 1000.0 }
        val postValid = postFrame.gpsSpeedKmh != null && postFrame.gpsSpeedKmh.isFinite() &&
            postFrame.gpsSpeedAccuracyKmh != null && postFrame.gpsSpeedAccuracyKmh in 0.0..9.0 &&
            postAgeSec != null && postAgeSec in -0.5..3.0 &&
            postFrame.gpsTimestampMs!! > peakTsMs

        val postSpd: Double
        val consLoss: Double
        val spdLossRatio: Double
        val dropoutFlag: Double
        if (postValid) {
            postSpd = postFrame.gpsSpeedKmh!!
            val postSacc = postFrame.gpsSpeedAccuracyKmh!!
            consLoss = max(0.0, (preSpd - preSacc) - (postSpd + postSacc))
            spdLossRatio = max(0.0, (preSpd - postSpd) / max(10.0, preSpd))
            dropoutFlag = 0.0
        } else {
            postSpd = -1.0
            consLoss = -1.0
            spdLossRatio = -1.0
            dropoutFlag = 1.0
        }

        return doubleArrayOf(
            peakTotalG,
            peakHorizG,
            peakVertG,
            horizToVert,
            fltPeakTot,
            fltPeakHor,
            pulseWidth2gMs,
            pulseWidth3gMs,
            dv150,
            dv300,
            impactEnergy,
            slideEnergy,
            jerkToImp,
            preFreefallMs,
            minTotalPre,
            peakGyro,
            gyroEnergy,
            tiltDeg,
            postAccRms,
            postGyroRms,
            postToPreRatio,
            preSpd,
            postSpd,
            consLoss,
            spdLossRatio,
            dropoutFlag
        )
    }

    fun classify(
        vehicleType: VehicleType,
        modelBundle: ViimVNextModelBundle,
        frames: List<Collision6DOFSample> = snapshot()
    ): Collision6DOFClassification? {
        val model = when (vehicleType) {
            VehicleType.VOITURE -> modelBundle.carCollisionModel
            VehicleType.MOTO -> modelBundle.motoCollisionModel
            VehicleType.VELO -> null
        } ?: return null

        val features = extractFeatures(frames, vehicleType) ?: return null
        val prob = model.evaluate(features)
        val tier = when {
            prob >= model.tCritical -> CollisionSeverityTier.SUSPECTED_CRITICAL
            prob >= model.tReview -> CollisionSeverityTier.REVIEW
            else -> CollisionSeverityTier.REJECTED
        }
        return Collision6DOFClassification(
            probability = prob,
            tier = tier,
            features = features,
            gpsDropoutPost = features[25] > 0.5,
            gravityTiltChangeDeg = features[17],
            peakTotalG = features[0],
            preSpeedKmh = features[21],
            postSpeedKmh = features[22],
            conservativeSpeedLossKmh = features[23]
        )
    }

    private fun meanUnit3(x: DoubleArray, y: DoubleArray, z: DoubleArray, lo: Int, hi: Int): DoubleArray {
        if (hi <= lo) return doubleArrayOf(0.0, 0.0, 1.0)
        var sx = 0.0; var sy = 0.0; var sz = 0.0
        for (i in lo until hi) { sx += x[i]; sy += y[i]; sz += z[i] }
        val count = (hi - lo).toDouble()
        sx /= count; sy /= count; sz /= count
        val norm = max(1e-6, hypot3(sx, sy, sz))
        return doubleArrayOf(sx / norm, sy / norm, sz / norm)
    }

    private fun rmsSlice(arr: DoubleArray, lo: Int, hi: Int, fallback: Double): Double {
        if (hi <= lo) return fallback
        var sumSq = 0.0
        for (i in lo until hi) sumSq += arr[i] * arr[i]
        return sqrt(sumSq / (hi - lo))
    }

    companion object {
        const val FS = 50.0
        const val WINDOW_FRAMES = 750
        const val FEATURE_COUNT = 26
        const val PRE_TRIGGER_ACCEL_G = 2.2
        const val PRE_TRIGGER_GYRO_RADS = 2.5
        const val T_REVIEW = 0.18
        const val T_CRITICAL = 0.30

        private fun hypot3(x: Double, y: Double, z: Double) = sqrt(x * x + y * y + z * z)
    }
}

data class VehicleModePrediction(
    val predictedMode: String,
    val confidence: Double,
    val probabilitiesByClass: Map<String, Double>
) {
    val vehicleType: VehicleType? get() = VehicleType.entries.firstOrNull { it.storageValue == predictedMode }
}

data class VehicleModeMismatchAlert(
    val declaredVehicle: VehicleType,
    val detectedMode: String,
    val detectedVehicleType: VehicleType?,
    val confidence: Double,
    val consecutiveWindows: Int
)

/**
 * Détecteur d'incohérence de mode véhicule (60 s @ 50 Hz = 3000 frames + GPS 1 Hz).
 * Émet `VehicleModeMismatchAlert` après 3 fenêtres consécutives haute confiance (`>= 0.85`)
 * contredisant le véhicule déclaré dans le profil.
 */
class VehicleModeConsistencyDetector(
    private var modelBundle: ViimVNextModelBundle = ViimVNextModelBundle.defaultFallback()
) {
    private val frames = ArrayDeque<Collision6DOFSample>(WINDOW_FRAMES + 1)
    private val gpsSpeeds = ArrayDeque<Double>(GPS_WINDOW_SECONDS + 1)
    private var lastGpsTimestampMs: Long? = null

    private var declaredVehicle: VehicleType? = null
    private var consecutiveMismatches = 0
    private var lastMismatchMode: String? = null
    private var dismissedMode: String? = null

    private val _mismatchAlert = MutableStateFlow<VehicleModeMismatchAlert?>(null)
    val mismatchAlert: StateFlow<VehicleModeMismatchAlert?> = _mismatchAlert.asStateFlow()

    fun updateModelBundle(bundle: ViimVNextModelBundle) {
        modelBundle = bundle
    }

    fun setDeclaredVehicle(vehicle: VehicleType?) {
        if (declaredVehicle != vehicle) {
            declaredVehicle = vehicle
            consecutiveMismatches = 0
            lastMismatchMode = null
            dismissedMode = null
            _mismatchAlert.value = null
        }
    }

    fun dismiss() {
        dismissedMode = _mismatchAlert.value?.detectedMode ?: lastMismatchMode
        consecutiveMismatches = 0
        _mismatchAlert.value = null
    }

    fun reset() {
        frames.clear()
        gpsSpeeds.clear()
        lastGpsTimestampMs = null
        consecutiveMismatches = 0
        lastMismatchMode = null
        dismissedMode = null
        _mismatchAlert.value = null
    }

    /**
     * Enregistre une frame IMU 50 Hz (et un éventuel échantillon vitesse GPS 1 Hz) et retourne
     * une prédiction dès qu'une fenêtre complète de 60 s (3000 frames) est prête.
     */
    fun pushSample(sample: Collision6DOFSample): VehicleModePrediction? {
        frames.addLast(sample)
        val spd = sample.gpsSpeedKmh
        val ts = sample.gpsTimestampMs
        if (spd != null && spd.isFinite() && spd >= 0.0 && ts != null && ts != lastGpsTimestampMs) {
            lastGpsTimestampMs = ts
            if (gpsSpeeds.size >= GPS_WINDOW_SECONDS) gpsSpeeds.removeFirst()
            gpsSpeeds.addLast(spd)
        }
        if (frames.size < WINDOW_FRAMES) return null

        val windowFrames = frames.toList()
        val windowGps = if (gpsSpeeds.isNotEmpty()) gpsSpeeds.toList()
        else windowFrames.mapNotNull { it.gpsSpeedKmh?.takeIf { s -> s.isFinite() && s >= 0.0 } }
            .ifEmpty { listOf(0.0) }

        val pred = evaluateWindow(windowFrames, windowGps)
        // Fenêtre non chevauchante de 60 s pour éviter 3000 évaluations à la seconde
        frames.clear()
        gpsSpeeds.clear()
        return pred
    }

    fun evaluateWindow(
        windowFrames: List<Collision6DOFSample>,
        gpsSpeedsKmh: List<Double>
    ): VehicleModePrediction? {
        val model = modelBundle.vehicleModeModel ?: return null
        if (windowFrames.size < 100 || gpsSpeedsKmh.isEmpty()) return null

        val features = extractFeatures(windowFrames, gpsSpeedsKmh)
        val probs = model.evaluate(features)
        if (probs.size != model.classes.size) return null

        var bestIdx = 0
        for (i in 1 until probs.size) {
            if (probs[i] > probs[bestIdx]) bestIdx = i
        }
        val predictedMode = model.classes[bestIdx]
        val confidence = probs[bestIdx]
        val probMap = model.classes.indices.associate { model.classes[it] to probs[it] }
        val prediction = VehicleModePrediction(predictedMode, confidence, probMap)

        updateMismatchState(prediction, model.highConfThreshold)
        return prediction
    }

    private fun updateMismatchState(prediction: VehicleModePrediction, threshold: Double) {
        val declared = declaredVehicle ?: return
        if (prediction.confidence < threshold) {
            consecutiveMismatches = 0
            lastMismatchMode = null
            return
        }
        if (prediction.predictedMode == declared.storageValue) {
            consecutiveMismatches = 0
            lastMismatchMode = null
            dismissedMode = null
            _mismatchAlert.value = null
            return
        }
        if (prediction.predictedMode == dismissedMode) return

        if (prediction.predictedMode == lastMismatchMode) {
            consecutiveMismatches++
        } else {
            lastMismatchMode = prediction.predictedMode
            consecutiveMismatches = 1
        }
        if (consecutiveMismatches >= REQUIRED_CONSECUTIVE_WINDOWS) {
            _mismatchAlert.value = VehicleModeMismatchAlert(
                declaredVehicle = declared,
                detectedMode = prediction.predictedMode,
                detectedVehicleType = prediction.vehicleType,
                confidence = prediction.confidence,
                consecutiveWindows = consecutiveMismatches
            )
        }
    }

    /** Extrait les 14 features spectrales et cinématiques sur une fenêtre de 60 s. */
    fun extractFeatures(windowFrames: List<Collision6DOFSample>, gpsSpeedsKmh: List<Double>): DoubleArray {
        val n = windowFrames.size
        val windowSec = n / FS

        // 1. Statistiques vitesse GPS (1 Hz)
        val nGps = gpsSpeedsKmh.size
        val spdMean = gpsSpeedsKmh.sum() / nGps
        val sortedSpd = gpsSpeedsKmh.sorted()
        val p90Pos = 0.90 * (nGps - 1)
        val loIdx = p90Pos.toInt()
        val hiIdx = min(nGps - 1, loIdx + 1)
        val frac = p90Pos - loIdx
        val spdP90 = sortedSpd[loIdx] * (1.0 - frac) + sortedSpd[hiIdx] * frac
        var varSpd = 0.0
        var movingCount = 0
        for (s in gpsSpeedsKmh) {
            val d = s - spdMean
            varSpd += d * d
            if (s > 4.0) movingCount++
        }
        val spdStd = sqrt(varSpd / nGps)
        val movingRatio = movingCount.toDouble() / nGps

        // 2. Décomposition IMU (gravité, accélération verticale, roulis, accélération totale, gyro, jerk)
        val aVert = DoubleArray(n)
        val rollDeg = DoubleArray(n)
        val aLat = DoubleArray(n)
        val aTot = DoubleArray(n)
        val gyroMag = DoubleArray(n)

        var sumTot2 = 0.0
        var sumGyro2 = 0.0
        var sumVert = 0.0

        for (i in 0 until n) {
            val f = windowFrames[i]
            val gNorm = max(1e-6, sqrt(f.gravityX * f.gravityX + f.gravityY * f.gravityY + f.gravityZ * f.gravityZ))
            val gx = f.gravityX / gNorm
            val gy = f.gravityY / gNorm
            val gz = f.gravityZ / gNorm

            val av = f.userAccelX * gx + f.userAccelY * gy + f.userAccelZ * gz
            aVert[i] = av
            sumVert += av

            val hx = f.userAccelX - av * gx
            val hy = f.userAccelY - av * gy
            val hz = f.userAccelZ - av * gz
            val uaMag2 = f.userAccelX * f.userAccelX + f.userAccelY * f.userAccelY + f.userAccelZ * f.userAccelZ
            sumTot2 += uaMag2
            aTot[i] = sqrt(uaMag2)

            val gm2 = f.gyroX * f.gyroX + f.gyroY * f.gyroY + f.gyroZ * f.gyroZ
            sumGyro2 += gm2
            gyroMag[i] = sqrt(gm2)

            // Roulis instantané du vecteur gravité & accélération latérale signée dans le plan horizontal
            rollDeg[i] = Math.toDegrees(atan2(gx, sqrt(gy * gy + gz * gz)))
            aLat[i] = hx * gz - hz * gx + hy * 0.0
            if (abs(aLat[i]) < 1e-6) aLat[i] = hypot(hx, hy)
        }

        val accRmsTotal = sqrt(sumTot2 / n)
        val gyroRms = sqrt(sumGyro2 / n)

        var jerkSumSq = 0.0
        for (i in 0 until (n - 1)) {
            val j = (aTot[i + 1] - aTot[i]) * FS
            jerkSumSq += j * j
        }
        val jerkRms = if (n > 1) sqrt(jerkSumSq / (n - 1)) else 0.0

        // Détrend du signal vertical + taux de passage par zéro (Hz)
        val meanVert = sumVert / n
        val sig = DoubleArray(n) { aVert[it] - meanVert }
        var zcCount = 0
        for (i in 0 until (n - 1)) {
            if (sig[i] * sig[i + 1] < 0.0) zcCount++
        }
        val zcr = zcCount / (2.0 * windowSec)

        // 3. Bandes spectrales via Radix-2 FFT (1-3 Hz, 3-8 Hz, 8-22 Hz)
        val nFft = nextPowerOfTwo(n)
        val re = DoubleArray(nFft)
        val im = DoubleArray(nFft)
        for (i in 0 until n) re[i] = sig[i]
        fftInPlace(re, im)

        var totPow = 1e-9
        var p13 = 0.0
        var p38 = 0.0
        var p822 = 0.0
        for (k in 1..(nFft / 2)) {
            val freq = k * FS / nFft
            if (freq in 0.5..24.0) {
                val psd = re[k] * re[k] + im[k] * im[k]
                totPow += psd
                when {
                    freq >= 1.0 && freq < 3.0 -> p13 += psd
                    freq >= 3.0 && freq < 8.0 -> p38 += psd
                    freq in 8.0..22.0 -> p822 += psd
                }
            }
        }
        val band13Ratio = p13 / totPow
        val band38Ratio = p38 / totPow
        val band822Ratio = p822 / totPow
        val hfToLfRatio = (band822Ratio + 1e-4) / (band13Ratio + band38Ratio + 1e-4)

        // 4. Écart-type du roulis et corrélation virage/inclinaison (turn_lean_correlation)
        val rollMean = rollDeg.average()
        val aLatMean = aLat.average()
        var varRoll = 0.0
        var varLat = 0.0
        var cov = 0.0
        for (i in 0 until n) {
            val dr = rollDeg[i] - rollMean
            val dl = aLat[i] - aLatMean
            varRoll += dr * dr
            varLat += dl * dl
            cov += dr * dl
        }
        val tiltStdDeg = sqrt(varRoll / n)
        val latStd = sqrt(varLat / n)
        val turnLeanCorr = if (latStd > 0.01 && tiltStdDeg > 0.1) {
            (cov / (n * latStd * tiltStdDeg)).coerceIn(-1.0, 1.0)
        } else 0.0

        return doubleArrayOf(
            spdMean,
            spdP90,
            spdStd,
            movingRatio,
            accRmsTotal,
            band13Ratio,
            band38Ratio,
            band822Ratio,
            hfToLfRatio,
            gyroRms,
            tiltStdDeg,
            turnLeanCorr,
            jerkRms,
            zcr
        )
    }

    private fun nextPowerOfTwo(v: Int): Int {
        var p = 1
        while (p < v) p = p shl 1
        return p
    }

    private fun fftInPlace(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val ang = -2.0 * PI / len
            val wLenRe = cos(ang)
            val wLenIm = sin(ang)
            var i = 0
            while (i < n) {
                var wRe = 1.0
                var wIm = 0.0
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val tRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val tIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + tRe
                    im[i + k] = uIm + tIm
                    re[i + k + half] = uRe - tRe
                    im[i + k + half] = uIm - tIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    companion object {
        const val FS = 50.0
        const val WINDOW_SECONDS = 60
        const val WINDOW_FRAMES = 3000
        const val GPS_WINDOW_SECONDS = 60
        const val REQUIRED_CONSECUTIVE_WINDOWS = 3
    }
}
