package com.yamstack.viim.safety

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.sensors.Collision6DOFFeatureExtractor
import com.yamstack.viim.sensors.Collision6DOFSample
import com.yamstack.viim.sensors.CollisionSeverityTier
import com.yamstack.viim.sensors.VehicleModeConsistencyDetector
import com.yamstack.viim.sensors.ViimVNextModelBundle
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Portage de `CollisionShadowMonitor` : collecte locale de calibration pendant un trajet motorisé actif.
 * Aucune alerte, aucun envoi : il observe des candidats. Équivalent Android de CMDeviceMotion :
 * accélération linéaire (sans gravité) + gravité 3D + gyroscope, 50 Hz.
 */
class CollisionShadowMonitor(
    context: Context,
    private val journal: CollisionShadowJournal,
    private val coverageJournal: CollisionShadowCoverageJournal,
    private val modelBundle: ViimVNextModelBundle = ViimVNextModelBundle.defaultFallback(),
    private val modeDetector: VehicleModeConsistencyDetector? = null
) : SensorEventListener {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val linear: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val gravitySensor: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val gyro: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val thread = HandlerThread("viim-collision-shadow").apply { start() }
    private val handler = Handler(thread.looper)

    private val engine = CollisionDetectionEngine()
    private val extractor6Dof = Collision6DOFFeatureExtractor()
    private var preTriggerArmedAtMs: Long? = null
    private var last6DofCandidateAtMs: Long? = null
    private var vehicleType: VehicleType? = null
    private var activeTrip: CollisionShadowTripContext? = null
    private var locationActive = false
    private var monitoring = false
    private var latestLocation: LocationSample? = null
    private var latestRotation = 0.0
    private var latestGyro = DoubleArray(3)
    private var latestGravity = doubleArrayOf(0.0, 0.0, 1.0)
    private var clockOffsetMs: Long? = null
    private var lastEventNanos: Long? = null
    private val pendingCandidates = ArrayDeque<CollisionShadowCandidate>()
    private var lastPersistenceRetryAtMs: Long? = null
    private var accumulator: CollisionShadowCoverageAccumulator? = null
    private val pendingCoverage = mutableListOf<CollisionShadowCoverageRecord>()
    private var lastCoverageCheckpointAtMs: Long? = null
    private var lastCoverageRetryAtMs: Long? = null

    private val deviceMotionAvailable get() = linear != null && gyro != null

    fun configure(vehicle: VehicleType) = handler.post {
        if (shouldResetMonitoringContext(activeTrip?.id, activeTrip?.id, vehicleType, vehicle) && monitoring) stopMonitoring(CollisionShadowSessionEndReason.VEHICLE_CHANGED)
        vehicleType = vehicle
        modeDetector?.setDeclaredVehicle(vehicle)
        reconcile()
    }

    fun setActiveTrip(context: CollisionShadowTripContext?) = handler.post {
        // Un impact en attente ne doit jamais traverser deux trajets.
        if (shouldResetMonitoringContext(activeTrip?.id, context?.id, vehicleType, vehicleType) && monitoring)
            stopMonitoring(if (context == null) CollisionShadowSessionEndReason.TRIP_ENDED else CollisionShadowSessionEndReason.TRIP_CHANGED)
        activeTrip = context; reconcile()
    }

    fun setLocationCollectionActive(active: Boolean) = handler.post { locationActive = active; reconcile() }
    fun updateLocation(location: LocationSample?) = handler.post { latestLocation = location }
    fun stop() = handler.post { if (monitoring) stopMonitoring(CollisionShadowSessionEndReason.COORDINATOR_STOPPED); activeTrip = null; reconcile() }

    private fun reconcile() {
        val should = shouldMonitor(activeTrip != null, vehicleType, locationActive, deviceMotionAvailable)
        when {
            should && !monitoring -> startMonitoring()
            !should && monitoring -> stopMonitoring(stopReason())
            activeTrip != null && !deviceMotionAvailable -> ViimDiagnostics.log("collision.shadow.unavailable reason=deviceMotion")
            activeTrip != null && vehicleType == null -> ViimDiagnostics.log("collision.shadow.unavailable reason=vehicleProfile")
            activeTrip != null && !locationActive -> ViimDiagnostics.log("collision.shadow.unavailable reason=locationCollection")
        }
    }

    private fun stopReason(): CollisionShadowSessionEndReason = when {
        activeTrip == null -> CollisionShadowSessionEndReason.TRIP_ENDED
        vehicleType == null || vehicleType == VehicleType.VELO -> CollisionShadowSessionEndReason.UNSUPPORTED_VEHICLE
        !locationActive -> CollisionShadowSessionEndReason.LOCATION_COLLECTION_STOPPED
        !deviceMotionAvailable -> CollisionShadowSessionEndReason.DEVICE_MOTION_UNAVAILABLE
        else -> CollisionShadowSessionEndReason.COORDINATOR_STOPPED
    }

    private fun startMonitoring() {
        val trip = activeTrip ?: return; val vehicle = vehicleType ?: return
        engine.reset(); extractor6Dof.clear(); preTriggerArmedAtMs = null
        clockOffsetMs = null; lastEventNanos = null; latestRotation = 0.0
        latestGyro = DoubleArray(3); latestGravity = doubleArrayOf(0.0, 0.0, 1.0)
        val startedAt = max(System.currentTimeMillis(), trip.startedAtMs)
        accumulator = CollisionShadowCoverageAccumulator(trip, vehicle, startedAt)
        checkpointCoverage(startedAt, force = true)
        val okLin = sensors.registerListener(this, linear, SAMPLING_US, handler)
        val okGyr = sensors.registerListener(this, gyro, SAMPLING_US, handler)
        gravitySensor?.let { sensors.registerListener(this, it, SAMPLING_US, handler) }
        val ok = okLin && okGyr
        monitoring = true
        if (!ok) {
            val now = System.currentTimeMillis()
            accumulator?.noteMotionError(now); checkpointCoverage(now, force = true)
            ViimDiagnostics.log("collision.shadow.motionError code=registerFailed")
        }
        ViimDiagnostics.log("collision.shadow.start algorithm=${CollisionDetectionEngine.ALGORITHM_VERSION} alerts=false network=false")
    }

    private fun stopMonitoring(reason: CollisionShadowSessionEndReason) {
        val now = System.currentTimeMillis()
        flushCandidates(now, force = true)
        accumulator?.finish(now, reason)
        checkpointCoverage(now, force = true)
        sensors.unregisterListener(this)
        monitoring = false; engine.reset(); extractor6Dof.clear(); preTriggerArmedAtMs = null
        latestLocation = null; clockOffsetMs = null; lastEventNanos = null
        accumulator = null; lastCoverageCheckpointAtMs = null
        ViimDiagnostics.log("collision.shadow.stop reason=${reason.name}")
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        if (!monitoring) return
        val v = event.values
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                latestGyro = doubleArrayOf(v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
                latestRotation = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2].toDouble())
                return
            }
            Sensor.TYPE_GRAVITY -> {
                val g = SensorManager.GRAVITY_EARTH.toDouble()
                latestGravity = doubleArrayOf(v[0] / g, v[1] / g, v[2] / g)
                return
            }
            else -> {
                val g = SensorManager.GRAVITY_EARTH.toDouble()
                val ax = v[0] / g
                val ay = v[1] / g
                val az = v[2] / g
                val magnitudeG = sqrt(ax * ax + ay * ay + az * az)
                process(event.timestamp, magnitudeG, ax, ay, az)
            }
        }
    }

    private fun process(eventNanos: Long, accelerationG: Double, ax: Double, ay: Double, az: Double) {
        lastEventNanos?.let {
            if (eventNanos - it > 1_000_000_000L) {
                engine.reset(); extractor6Dof.clear(); preTriggerArmedAtMs = null
                ViimDiagnostics.log("collision.shadow.gap reset=true")
            }
        }
        lastEventNanos = eventNanos
        val offset = clockOffsetMs ?: (System.currentTimeMillis() - SystemClock.elapsedRealtimeNanos() / 1_000_000).also { clockOffsetMs = it }
        val ts = offset + eventNanos / 1_000_000
        flushCandidates(ts)

        val loc = latestLocation
        val hasSpeed = loc?.speedAccuracyMetersPerSecond?.let { it >= 0 } == true && loc.speedKmh >= 0
        val gpsSpeedKmh = if (hasSpeed) loc!!.speedKmh else null
        val gpsAccKmh = if (hasSpeed) loc!!.speedAccuracyMetersPerSecond!! * 3.6 else null
        val gpsTsMs = if (hasSpeed) loc!!.timestampMs else null

        val sample6Dof = Collision6DOFSample(
            timestampMs = ts,
            userAccelX = ax, userAccelY = ay, userAccelZ = az,
            gravityX = latestGravity[0], gravityY = latestGravity[1], gravityZ = latestGravity[2],
            gyroX = latestGyro[0], gyroY = latestGyro[1], gyroZ = latestGyro[2],
            gpsSpeedKmh = gpsSpeedKmh, gpsSpeedAccuracyKmh = gpsAccKmh, gpsTimestampMs = gpsTsMs
        )
        extractor6Dof.push(sample6Dof)
        modeDetector?.pushSample(sample6Dof)

        val frame = CollisionSensorFrame(
            ts, accelerationG, latestRotation, gpsSpeedKmh, gpsAccKmh, gpsTsMs,
            ax, ay, az, latestGravity[0], latestGravity[1], latestGravity[2],
            latestGyro[0], latestGyro[1], latestGyro[2]
        )
        val qualified = CollisionDetectionPolicy.SHADOW_V2.qualifiedSpeed(frame) != null
        val gap = accumulator?.ingest(frame, qualified) ?: false
        checkpointCoverage(ts, force = gap)

        val tripId = activeTrip?.id ?: return; val vehicle = vehicleType ?: return

        // Pipeline 6-DOF V-Next (observation seule : alerts=false, network=false)
        if (preTriggerArmedAtMs == null && extractor6Dof.hasPreTrigger(sample6Dof)) {
            val cooldownOk = last6DofCandidateAtMs == null || (ts - last6DofCandidateAtMs!! >= 60_000L)
            if (cooldownOk) preTriggerArmedAtMs = ts
        }
        preTriggerArmedAtMs?.let { armedAt ->
            if (ts - armedAt >= 7_500L) {
                preTriggerArmedAtMs = null
                val classification = extractor6Dof.classify(vehicle, modelBundle)
                if (classification != null && classification.tier != CollisionSeverityTier.REJECTED) {
                    last6DofCandidateAtMs = ts
                    val preSpd = classification.preSpeedKmh.coerceIn(0.0, 600.0)
                    val postSpd = if (classification.gpsDropoutPost || classification.postSpeedKmh < 0.0) preSpd else classification.postSpeedKmh.coerceIn(0.0, preSpd)
                    val loss = (preSpd - postSpd).coerceAtLeast(0.0)
                    val cand6Dof = CollisionShadowCandidate(
                        id = UUID.randomUUID().toString(),
                        algorithmVersion = CollisionDetectionEngine.ALGORITHM_VERSION,
                        impactAtMs = armedAt,
                        confirmedAtMs = ts,
                        peakUserAccelerationG = classification.peakTotalG.coerceIn(0.0, 100.0),
                        peakRotationRate = latestRotation.coerceIn(0.0, 1000.0),
                        preImpactSpeedKmh = preSpd,
                        postImpactSpeedKmh = postSpd,
                        speedLossKmh = loss,
                        tripID = tripId,
                        vehicleType = vehicle,
                        predictedProbability = classification.probability,
                        severityTier = classification.tier.name,
                        gpsDropoutPost = classification.gpsDropoutPost,
                        gravityTiltChangeDeg = classification.gravityTiltChangeDeg
                    )
                    enqueueCandidate(cand6Dof, ts)
                }
            }
        }

        val raw = engine.ingest(frame) ?: return
        val cls = extractor6Dof.classify(vehicle, modelBundle)
        val candidate = raw.contextualized(tripId, vehicle).copy(
            predictedProbability = cls?.probability,
            severityTier = cls?.tier?.name,
            gpsDropoutPost = cls?.gpsDropoutPost,
            gravityTiltChangeDeg = cls?.gravityTiltChangeDeg
        )
        enqueueCandidate(candidate, ts)
    }

    private fun enqueueCandidate(candidate: CollisionShadowCandidate, ts: Long) {
        accumulator?.noteCandidate(ts); checkpointCoverage(ts, force = true)
        if (pendingCandidates.size >= MAX_PENDING) { ViimDiagnostics.log("collision.shadow.persistenceQueue.full candidateDropped=true alerts=false"); return }
        pendingCandidates.addLast(candidate)
        flushCandidates(ts, force = true)
    }

    private fun flushCandidates(atMs: Long, force: Boolean = false) {
        if (pendingCandidates.isEmpty()) { lastPersistenceRetryAtMs = null; return }
        if (!force && lastPersistenceRetryAtMs?.let { atMs - it < RETRY_INTERVAL_MS } == true) return
        lastPersistenceRetryAtMs = atMs
        while (pendingCandidates.isNotEmpty()) {
            val c = pendingCandidates.first()
            try {
                journal.append(c); pendingCandidates.removeFirst()
                ViimDiagnostics.log(String.format(Locale.ROOT, "collision.shadow.candidate algorithm=%s peakG=%.2f speedLossKmh=%.1f persisted=true alerts=false",
                    c.algorithmVersion, c.peakUserAccelerationG, c.speedLossKmh))
            } catch (e: Exception) {
                ViimDiagnostics.log("collision.shadow.candidate persisted=false queued=true error=${e.javaClass.simpleName} alerts=false"); return
            }
        }
        lastPersistenceRetryAtMs = null
    }

    private fun checkpointCoverage(atMs: Long, force: Boolean = false) {
        val acc = accumulator ?: return flushCoverage(atMs, force)
        val due = lastCoverageCheckpointAtMs?.let { atMs - it >= CHECKPOINT_INTERVAL_MS } ?: true
        if (!force && !due) return flushCoverage(atMs)
        acc.checkpoint(atMs)
        val r = acc.record
        val i = pendingCoverage.indexOfFirst { it.id == r.id }
        if (i >= 0) pendingCoverage[i] = r
        else if (pendingCoverage.size < MAX_PENDING) pendingCoverage.add(r)
        else ViimDiagnostics.log("collision.shadow.coverageQueue.full sessionDropped=true alerts=false")
        lastCoverageCheckpointAtMs = atMs
        flushCoverage(atMs, force)
    }

    private fun flushCoverage(atMs: Long, force: Boolean = false) {
        if (pendingCoverage.isEmpty()) { lastCoverageRetryAtMs = null; return }
        if (!force && lastCoverageRetryAtMs?.let { atMs - it < RETRY_INTERVAL_MS } == true) return
        lastCoverageRetryAtMs = atMs
        while (pendingCoverage.isNotEmpty()) {
            val r = pendingCoverage.first()
            try {
                coverageJournal.upsert(r); pendingCoverage.removeAt(0)
                ViimDiagnostics.log("collision.shadow.coverage checkpoint=true frames=${r.frameCount} gpsFrames=${r.qualifiedGPSFrameCount} gaps=${r.gapCount} ended=${r.endedAtMs != null} alerts=false")
            } catch (e: Exception) {
                ViimDiagnostics.log("collision.shadow.coverage persisted=false queued=true error=${e.javaClass.simpleName} alerts=false"); return
            }
        }
        lastCoverageRetryAtMs = null
    }

    companion object {
        private const val ALGORITHM_VERSION_VNEXT_6DOF = "collision-shadow-v3-6dof-gbdt"
        private const val SAMPLING_US = 20_000
        private const val RETRY_INTERVAL_MS = 5_000L
        private const val CHECKPOINT_INTERVAL_MS = 30_000L
        private const val MAX_PENDING = 10

        fun shouldMonitor(tripActive: Boolean, vehicleType: VehicleType?, locationCollectionActive: Boolean, deviceMotionAvailable: Boolean) =
            tripActive && locationCollectionActive && vehicleType != null && vehicleType != VehicleType.VELO && deviceMotionAvailable

        fun shouldResetMonitoringContext(currentTripID: String?, nextTripID: String?, currentVehicle: VehicleType?, nextVehicle: VehicleType?) =
            currentTripID != nextTripID || currentVehicle != nextVehicle
    }
}
