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
import java.util.Locale
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Portage de `CollisionShadowMonitor` : collecte locale de calibration pendant un trajet motorisé actif.
 * Aucune alerte, aucun envoi : il observe des candidats. Équivalent Android de CMDeviceMotion :
 * accélération linéaire (sans gravité) + gyroscope, 50 Hz.
 */
class CollisionShadowMonitor(
    context: Context,
    private val journal: CollisionShadowJournal,
    private val coverageJournal: CollisionShadowCoverageJournal
) : SensorEventListener {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val linear: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val gyro: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val thread = HandlerThread("viim-collision-shadow").apply { start() }
    private val handler = Handler(thread.looper)

    private val engine = CollisionDetectionEngine()
    private var vehicleType: VehicleType? = null
    private var activeTrip: CollisionShadowTripContext? = null
    private var locationActive = false
    private var monitoring = false
    private var latestLocation: LocationSample? = null
    private var latestRotation = 0.0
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
        vehicleType = vehicle; reconcile()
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
        engine.reset(); clockOffsetMs = null; lastEventNanos = null; latestRotation = 0.0
        val startedAt = max(System.currentTimeMillis(), trip.startedAtMs)
        accumulator = CollisionShadowCoverageAccumulator(trip, vehicle, startedAt)
        checkpointCoverage(startedAt, force = true)
        val ok = sensors.registerListener(this, linear, SAMPLING_US, handler) && sensors.registerListener(this, gyro, SAMPLING_US, handler)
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
        monitoring = false; engine.reset(); latestLocation = null; clockOffsetMs = null; lastEventNanos = null
        accumulator = null; lastCoverageCheckpointAtMs = null
        ViimDiagnostics.log("collision.shadow.stop reason=${reason.name}")
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        if (!monitoring) return
        val v = event.values
        val magnitude = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2].toDouble())
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) { latestRotation = magnitude; return }
        process(event.timestamp, magnitude / SensorManager.GRAVITY_EARTH)
    }

    private fun process(eventNanos: Long, accelerationG: Double) {
        lastEventNanos?.let { if (eventNanos - it > 1_000_000_000L) { engine.reset(); ViimDiagnostics.log("collision.shadow.gap reset=true") } }
        lastEventNanos = eventNanos
        val offset = clockOffsetMs ?: (System.currentTimeMillis() - SystemClock.elapsedRealtimeNanos() / 1_000_000).also { clockOffsetMs = it }
        val ts = offset + eventNanos / 1_000_000
        flushCandidates(ts)

        val loc = latestLocation
        val hasSpeed = loc?.speedAccuracyMetersPerSecond?.let { it >= 0 } == true && loc.speedKmh >= 0
        val frame = CollisionSensorFrame(ts, accelerationG, latestRotation,
            if (hasSpeed) loc!!.speedKmh else null, if (hasSpeed) loc!!.speedAccuracyMetersPerSecond!! * 3.6 else null, if (hasSpeed) loc!!.timestampMs else null)
        val qualified = CollisionDetectionPolicy.SHADOW_V2.qualifiedSpeed(frame) != null
        val gap = accumulator?.ingest(frame, qualified) ?: false
        checkpointCoverage(ts, force = gap)

        val raw = engine.ingest(frame) ?: return
        val tripId = activeTrip?.id ?: return; val vehicle = vehicleType ?: return
        val candidate = raw.contextualized(tripId, vehicle)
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
