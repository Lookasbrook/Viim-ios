package com.yamstack.viim.sensors

import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.MetricConfidence
import com.yamstack.viim.core.ScoreEngine
import com.yamstack.viim.core.TripDistanceCalculator
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.fuel.FuelCalibrationEvidence
import com.yamstack.viim.fuel.VehicleFuelCatalog
import com.yamstack.viim.fuel.VehicleFuelProfile
import com.yamstack.viim.fuel.VehicleFuelReferenceResolution
import com.yamstack.viim.fuel.VehicleFuelType
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class ViimVNextEngineTest {

    private fun loadModelBundle(): ViimVNextModelBundle {
        val candidates = listOf(
            File("shared-data/viim-vnext-models-v1.json"),
            File("../shared-data/viim-vnext-models-v1.json"),
            File("../../shared-data/viim-vnext-models-v1.json"),
            File("/Users/lookasbrook/05_Dev/apps/Viim-android-rewrite/shared-data/viim-vnext-models-v1.json")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("viim-vnext-models-v1.json introuvable depuis ${File(".").absolutePath}")
        return ViimVNextModelBundle.fromJson(file.readText(Charsets.UTF_8))
    }

    @Test
    fun pureJsonGbdtMatchesColabVerificationVectorsWithin1e6() {
        val bundle = loadModelBundle()
        val carModel = requireNotNull(bundle.carCollisionModel)
        val motoModel = requireNotNull(bundle.motoCollisionModel)
        val modeModel = requireNotNull(bundle.vehicleModeModel)

        val carVectors = listOf(
            0.9790815427839256 to doubleArrayOf(
                14.732492071398195, 14.730791713394895, 0.43567476235308533, 33.81144143818129,
                8.145293449788669, 8.112986657559773, 160.0, 100.0, 33.658623667665175, 29.266889902011897,
                11.582142153735424, 0.22714982231886544, 13.861773518028635, 0.0, 0.6126975658466687,
                2.9012080207045092, 0.8039839193233795, 0.0, 0.31392815325069684, 0.885166244642807,
                1.0366831881984966, 69.90483483204234, -1.0, -1.0, -1.0, 1.0
            ),
            0.9790815427839256 to doubleArrayOf(
                14.80690150339502, 14.806795812004806, 0.21473948055984315, 59.22718324801922,
                10.481431339260448, 10.47799376388124, 240.0, 140.0, 58.431844736947795, 58.2172186424389,
                20.056989009075853, 0.003040471596823191, 4.079225378900438, 0.0, 0.7881979182741353,
                5.788250497290282, 2.085889668930078, 8.537736462515939e-07, 0.0443020770458176, 0.13234410091735357,
                0.3202361936362313, 26.99811311093993, 3.208487929900527, 21.313054642089277, 0.8811588085168658, 0.0
            ),
            0.8537822249338167 to doubleArrayOf(
                2.9813168942626276, 2.979535799822401, 0.4563248970158039, 6.529417569165004,
                1.761298548189599, 1.7371265331642904, 60.0, 0.0, 6.375265013391341, 5.039952098492907,
                0.5563671083369425, 0.35050152726873823, 16.247865230696277, 0.0, 0.6776368328869722,
                2.970233824564816, 0.7060298733190151, 0.0, 0.38680983421630627, 0.34386623234342567,
                1.034521132229169, 71.37125720368523, 40.91618526442735, 25.27559402369411, 0.42671340161968374, 0.0
            )
        )
        carVectors.forEach { (expected, features) ->
            val p = ViimVNextModelBundle.evaluateBinaryGBDT(carModel.trees, features)
            assertTrue("car diff=${abs(p - expected)}", abs(p - expected) < 1e-6)
        }

        val motoVectors = listOf(
            0.9741017292624754 to doubleArrayOf(
                10.40295278946457, 5.099769428897676, 9.472814711528367, 0.5383584060491844,
                4.92698068722081, 2.3190457306138677, 180.0, 120.0, 13.228278120720548, 12.364104933864839,
                7.419990104611735, 0.2020968832955351, 21.29242280084187, 20.0, 0.2816831714805993,
                8.37079872313217, 4.664377775420097, 52.32436868074558, 0.0444750176762658, 0.14219040616213946,
                0.06360004321444562, 66.94812370542715, 0.0, 63.4864533627136, 1.0, 0.0
            ),
            0.979552830201514 to doubleArrayOf(
                13.69854224506392, 13.632390870483308, 3.893006947195699, 3.501763817889744,
                4.8748757324354965, 4.757048869419622, 160.0, 160.0, 25.397413565935647, 25.977800672591567,
                9.846908752665119, 0.5121011893984988, 15.256383020280264, 20.0, 0.2459814568041926,
                7.052005580821238, 2.7419189285750543, 91.91387029266991, 0.09904624268988595, 0.6502931625167195,
                0.09718649355655516, 65.03397774899234, 0.0, 61.359099952408194, 1.0, 0.0
            )
        )
        motoVectors.forEach { (expected, features) ->
            val p = ViimVNextModelBundle.evaluateBinaryGBDT(motoModel.trees, features)
            assertTrue("moto diff=${abs(p - expected)}", abs(p - expected) < 1e-6)
        }

        val modeVectors = listOf(
            doubleArrayOf(0.009108917381891759, 0.01008724580702499, 0.9716817057271054, 0.009122131083977799) to doubleArrayOf(
                28.93342336055951, 32.548324381703154, 3.332215995816831, 1.0, 0.33286830633129777,
                0.1493202500587166, 0.48218795691983374, 0.3565657399393882, 0.5646945938932372,
                0.9622918814330419, 2.9464381133847937, 0.8688302281047685, 10.680726256020847, 9.566666666666666
            ),
            doubleArrayOf(0.008531839614342675, 0.9745593517583443, 0.008370632047759027, 0.008538176579553922) to doubleArrayOf(
                58.373911579491924, 79.73202929446265, 14.935453809034223, 1.0, 0.38797583516796236,
                0.016495927287293984, 0.5741864788599818, 0.3947824564670754, 0.6684059179119078,
                0.4040254439300102, 1.4497953468084204, 0.9300243170121961, 7.683175763075689, 8.583333333333334
            ),
            doubleArrayOf(0.9739093918366589, 0.008813903397364254, 0.008549269995669396, 0.00872743477030732) to doubleArrayOf(
                11.377085802227935, 27.292608905718144, 10.711555180578383, 0.6, 0.27651097393477886,
                0.023384352486633696, 0.3261613139745429, 0.6271521517101454, 1.7939651821190046,
                0.5711487348255355, 3.944564551324826, 0.9925805659317471, 9.887596840510101, 14.333333333333334
            )
        )
        modeVectors.forEach { (expectedProbs, features) ->
            val probs = ViimVNextModelBundle.evaluateMulticlassGBDT(modeModel.treesByClass, features)
            assertEquals(expectedProbs.size, probs.size)
            for (i in expectedProbs.indices) {
                assertTrue("mode[$i] diff=${abs(probs[i] - expectedProbs[i])}", abs(probs[i] - expectedProbs[i]) < 1e-6)
            }
        }
    }

    @Test
    fun kalmanRtsRejectsIsolated186KmhSpikeAndPreservesDistanceAnd95KmhMax() {
        // Trajet dense à ~95 km/h (26.39 m/s) pendant 120 s avec un pic GPS isolé à 186.1 km/h à t=60s
        val t0 = 1_785_000_000_000L
        val samples = (0..120).map { sec ->
            val lat = 12.3714 + sec * (26.39 / 110_540.0)
            val speedKmh = if (sec == 60) 186.1 else 95.0
            LocationSample(
                timestampMs = t0 + sec * 1_000L,
                latitude = lat,
                longitude = -1.5197,
                speedKmh = speedKmh,
                horizontalAccuracyMeters = 5f,
                speedAccuracyMetersPerSecond = 0.8f
            )
        }

        val res = KalmanTripFilter.filterTrip(samples, VehicleType.VOITURE)
        assertEquals(1, res.rejectedSpeedOutliers)
        assertNotNull(res.maxSpeedKmh)
        assertEquals(95.0, res.maxSpeedKmh!!, 1.5)
        // Distance réelle ~ 120 * 26.39 = 3166.8 m
        assertEquals(3166.8, res.distanceMeters, 40.0)

        val distAnalysis = TripDistanceCalculator.analyze(samples, VehicleType.VOITURE)
        assertEquals(3166.8, distAnalysis.distanceMeters, 40.0)
        assertEquals(95.0, ScoreEngine.maxSpeed(samples, VehicleType.VOITURE)!!, 1.5)
    }

    @Test
    fun vspCurvesDifferBetweenMotoAndVoitureAndCalibratedModulationClamps() {
        val moto25 = DrivingDynamics.speedFuelConsumptionFactor(25.0, VehicleType.MOTO)
        val moto105 = DrivingDynamics.speedFuelConsumptionFactor(105.0, VehicleType.MOTO)
        val car72 = DrivingDynamics.speedFuelConsumptionFactor(72.5, VehicleType.VOITURE)
        val car105 = DrivingDynamics.speedFuelConsumptionFactor(105.0, VehicleType.VOITURE)

        assertEquals(1.003, moto25, 1e-4)
        assertEquals(3.560, moto105, 1e-4)
        assertEquals(1.049, car72, 1e-4)
        assertTrue(moto105 > car105 * 1.5)
        assertEquals(1.0, DrivingDynamics.speedFuelConsumptionFactor(25.0, VehicleType.VELO), 1e-6)

        // Modulation relative après calibration par pleins [0.75, 1.35]
        val calibratedProfile = VehicleFuelProfile(
            vehicleType = VehicleType.VOITURE,
            fuelType = VehicleFuelType.GASOLINE,
            canonicalName = "Toyota Corolla",
            litersPer100Km = 7.0,
            confidence = MetricConfidence.PARTIAL,
            sourceIdentifier = "ViimFullTank.v1#test",
            referenceResolution = VehicleFuelReferenceResolution.CALIBRATED_FULL_TANK,
            calibrationEvidence = FuelCalibrationEvidence(7.0, 3, 900.0, 1_785_000_000_000L, 0.20, "test", baselineDynamicsMultiplier = 1.15)
        )
        val calmDyn = DrivingDynamics(meanMovingSpeedKmh = 60.0, idleRatio = 0.0, hardAccelerationCount = 0, hardBrakingCount = 0, accelerationRms = 0.2, analyzedDurationSec = 600.0, distanceKm = 10.0)
        val estCalm = VehicleFuelCatalog.estimateConsumption(10.0, calibratedProfile, calmDyn, 600.0)!!
        assertTrue(estCalm.usedDynamics)
        assertTrue(estCalm.dynamicsMultiplier in 0.75..1.0)

        val aggressiveDyn = DrivingDynamics(meanMovingSpeedKmh = 120.0, idleRatio = 0.4, hardAccelerationCount = 8, hardBrakingCount = 6, accelerationRms = 1.4, analyzedDurationSec = 600.0, distanceKm = 10.0)
        val estAggressive = VehicleFuelCatalog.estimateConsumption(10.0, calibratedProfile, aggressiveDyn, 600.0)!!
        assertEquals(1.35, estAggressive.dynamicsMultiplier, 1e-6)
    }

    @Test
    fun collision6DofRejectsFreefallAndPotholeWhileDetectingCarCrashAndMotoLowsideWithGpsDropout() {
        val bundle = loadModelBundle()
        val extractor = Collision6DOFFeatureExtractor()
        val t0 = 1_785_000_000_000L

        // 1. Chute de téléphone (chute libre 260 ms avant rebond vertical à i=250) -> REJECTED
        val phoneDrop = (0 until 750).map { i ->
            val ua = if (i in 232 until 245) doubleArrayOf(0.0, 0.0, -0.95)
            else if (i in 249..251) doubleArrayOf(2.0, 1.5, 8.0)
            else doubleArrayOf(0.05, 0.05, 0.1)
            Collision6DOFSample(t0 + i * 20L, ua[0], ua[1], ua[2], 0.0, 0.0, 1.0, 0.1, 0.1, 0.1, 45.0, 2.0, t0 + i * 20L)
        }
        val dropCls = extractor.classify(VehicleType.VOITURE, bundle, phoneDrop)!!
        assertEquals(CollisionSeverityTier.REJECTED, dropCls.tier)
        assertTrue("drop prob=${dropCls.probability}", dropCls.probability < 0.18)

        // 2. Nid-de-poule + freinage fort (pic vertical + freinage progressif) -> REJECTED
        val pothole = (0 until 750).map { i ->
            val ua = when (i) {
                in 249..251 -> doubleArrayOf(0.3, 0.2, 4.5)
                in 260..380 -> doubleArrayOf(-0.45, 0.0, 0.05)
                else -> doubleArrayOf(0.05, 0.05, 0.08)
            }
            val spd = if (i < 260) 50.0 else maxOf(10.0, 50.0 - (i - 260) * 0.35)
            Collision6DOFSample(t0 + i * 20L, ua[0], ua[1], ua[2], 0.0, 0.0, 1.0, 0.1, 0.2, 0.1, spd, 2.0, t0 + i * 20L)
        }
        val potholeCls = extractor.classify(VehicleType.VOITURE, bundle, pothole)!!
        assertEquals(CollisionSeverityTier.REJECTED, potholeCls.tier)
        assertTrue("pothole prob=${potholeCls.probability}", potholeCls.probability < 0.18)

        // 3. Collision frontale voiture avec coupure GPS post-impact -> SUSPECTED_CRITICAL
        val carCrash = (0 until 750).map { i ->
            val ua = when {
                i in 246..258 -> doubleArrayOf(-11.5, 2.0, 1.2)
                i < 245 -> doubleArrayOf(0.1, 0.05, 0.08)
                i > 300 -> doubleArrayOf(0.02, 0.01, 0.02)
                else -> doubleArrayOf(0.0, 0.0, 0.0)
            }
            val gy = when {
                i < 245 -> doubleArrayOf(0.1, 0.1, 0.1)
                i > 300 -> doubleArrayOf(0.03, 0.02, 0.02)
                else -> doubleArrayOf(3.0, 1.0, 1.0)
            }
            val spd = if (i < 250) 65.0 else null
            val tsGps = if (i < 250) t0 + i * 20L else null
            Collision6DOFSample(t0 + i * 20L, ua[0], ua[1], ua[2], 0.0, 0.0, 1.0, gy[0], gy[1], gy[2], spd, if (spd != null) 2.0 else null, tsGps)
        }
        val crashCls = extractor.classify(VehicleType.VOITURE, bundle, carCrash)!!
        assertTrue(crashCls.gpsDropoutPost)
        assertEquals(CollisionSeverityTier.SUSPECTED_CRITICAL, crashCls.tier)
        assertTrue("crash prob=${crashCls.probability}", crashCls.probability >= 0.85)

        // 4. Glissade moto (lowside) avec bascule gravité ~85° et coupure GPS -> SUSPECTED_CRITICAL
        val motoLowside = (0 until 750).map { i ->
            val g = if (i < 255) doubleArrayOf(0.0, 0.0, 1.0) else doubleArrayOf(0.996, 0.0, 0.087)
            val ua = when {
                i in 248..256 -> doubleArrayOf(3.8, 2.2, 3.5)
                i in 265..360 -> doubleArrayOf(0.0, 0.9, 0.0)
                i < 245 -> doubleArrayOf(0.15, 0.1, 0.15)
                i > 425 -> doubleArrayOf(0.02, 0.01, 0.02)
                else -> doubleArrayOf(0.0, 0.0, 0.0)
            }
            val gy = when {
                i < 245 -> doubleArrayOf(0.2, 0.1, 0.1)
                i > 320 -> doubleArrayOf(0.02, 0.02, 0.02)
                else -> doubleArrayOf(6.5, 2.0, 1.5)
            }
            val spd = if (i < 250) 58.0 else null
            val tsGps = if (i < 250) t0 + i * 20L else null
            Collision6DOFSample(t0 + i * 20L, ua[0], ua[1], ua[2], g[0], g[1], g[2], gy[0], gy[1], gy[2], spd, if (spd != null) 2.0 else null, tsGps)
        }
        val lowsideCls = extractor.classify(VehicleType.MOTO, bundle, motoLowside)!!
        assertTrue(lowsideCls.gpsDropoutPost)
        assertTrue("tilt=${lowsideCls.gravityTiltChangeDeg}", lowsideCls.gravityTiltChangeDeg > 70.0)
        assertEquals(CollisionSeverityTier.SUSPECTED_CRITICAL, lowsideCls.tier)
        assertTrue("lowside prob=${lowsideCls.probability}", lowsideCls.probability >= 0.80)
    }

    @Test
    fun vehicleModeDetectorDistinguishesMotoVoiturePietonAndTriggersAfter3Mismatches() {
        val bundle = loadModelBundle()
        val detector = VehicleModeConsistencyDetector(bundle)
        detector.setDeclaredVehicle(VehicleType.MOTO)

        fun build60sWindow(mode: String): Pair<List<Collision6DOFSample>, List<Double>> {
            val n = 3000
            val fs = 50.0
            val t0 = 1_785_000_000_000L
            val gps = mutableListOf<Double>()
            val frames = (0 until n).map { i ->
                val t = i / fs
                val spd: Double
                val rollRad: Double
                val aLat: Double
                val aVert: Double
                val aLon: Double
                val gx: Double
                val gy: Double
                val gz: Double
                when (mode) {
                    "pieton" -> {
                        spd = 5.0 + 1.5 * sin(2.0 * PI * 0.05 * t)
                        val yaw = 0.05 * sin(2.0 * PI * 0.08 * t)
                        aLat = (spd / 3.6) * yaw / 9.81
                        rollRad = Math.toRadians(1.5 * cos(2.0 * PI * 1.1 * t))
                        aVert = 0.85 * sin(2.0 * PI * 2.0 * t) + 0.03 * sin(2.0 * PI * 5.0 * t)
                        aLon = 0.02 * cos(2.0 * PI * 0.05 * t)
                        gx = 0.0; gy = 0.0; gz = 0.8
                    }
                    "moto" -> {
                        spd = 52.0 + 10.0 * sin(2.0 * PI * 0.04 * t)
                        val yaw = 0.22 * sin(2.0 * PI * 0.08 * t)
                        aLat = (spd / 3.6) * yaw / 9.81
                        rollRad = atan(aLat)
                        aVert = 0.02 * sin(2.0 * PI * 1.2 * t) + 0.14 * sin(2.0 * PI * 5.5 * t) + 0.28 * sin(2.0 * PI * 15.0 * t)
                        aLon = 0.08 * cos(2.0 * PI * 0.04 * t)
                        gx = 0.0; gy = 0.2; gz = yaw
                    }
                    else -> { // voiture
                        spd = 65.0 + 12.0 * sin(2.0 * PI * 0.03 * t)
                        val yaw = 0.22 * sin(2.0 * PI * 0.08 * t)
                        aLat = (spd / 3.6) * yaw / 9.81
                        rollRad = -0.15 * atan(aLat)
                        aVert = 0.01 * sin(2.0 * PI * 1.0 * t) + 0.12 * sin(2.0 * PI * 5.5 * t) + 0.04 * sin(2.0 * PI * 15.0 * t)
                        aLon = 0.08 * cos(2.0 * PI * 0.03 * t)
                        gx = 0.0; gy = 0.05; gz = yaw
                    }
                }
                if (i % 50 == 0) gps += spd
                val gravX = sin(rollRad)
                val gravY = 0.0
                val gravZ = cos(rollRad)
                // Reconstruit userAccel3D de sorte que dot(ua, grav) == aVert et la composante latérale soit aLat
                val uaX = aLat * gravZ + aVert * gravX
                val uaY = aLon
                val uaZ = -aLat * gravX + aVert * gravZ
                Collision6DOFSample(t0 + i * 20L, uaX, uaY, uaZ, gravX, gravY, gravZ, gx, gy, gz, spd, 2.0, t0 + (i / 50) * 1000L)
            }
            return frames to gps
        }

        val (motoFrames, motoGps) = build60sWindow("moto")
        val motoPred = detector.evaluateWindow(motoFrames, motoGps)!!
        assertEquals("moto", motoPred.predictedMode)
        assertTrue("moto conf=${motoPred.confidence}", motoPred.confidence >= 0.85)
        assertNull(detector.mismatchAlert.value)

        val (pietonFrames, pietonGps) = build60sWindow("pieton")
        val pietonPred = detector.evaluateWindow(pietonFrames, pietonGps)!!
        assertEquals("pieton", pietonPred.predictedMode)
        assertTrue("pieton conf=${pietonPred.confidence}", pietonPred.confidence >= 0.85)

        // Réinitialisation avec profil Moto, puis 3 fenêtres Voiture consécutives -> alerte au 3e passage
        detector.reset()
        detector.setDeclaredVehicle(VehicleType.MOTO)
        val (carFrames, carGps) = build60sWindow("voiture")

        val p1 = detector.evaluateWindow(carFrames, carGps)!!
        assertEquals("voiture", p1.predictedMode)
        assertTrue("car conf=${p1.confidence}", p1.confidence >= 0.85)
        assertNull(detector.mismatchAlert.value)

        detector.evaluateWindow(carFrames, carGps)
        assertNull(detector.mismatchAlert.value)

        detector.evaluateWindow(carFrames, carGps)
        val alert = detector.mismatchAlert.value
        assertNotNull(alert)
        assertEquals(VehicleType.MOTO, alert!!.declaredVehicle)
        assertEquals("voiture", alert.detectedMode)
        assertEquals(VehicleType.VOITURE, alert.detectedVehicleType)
        assertEquals(3, alert.consecutiveWindows)

        detector.dismiss()
        assertNull(detector.mismatchAlert.value)
    }
}
