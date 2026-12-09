package com.yamstack.viim.location

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import com.yamstack.viim.MainActivity
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.trip.TripDetector
import com.yamstack.viim.trip.TripPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Collecte GPS en service de premier plan (équivalent du mode `location` en arrière-plan
 * et de `CLServiceSession` sur iOS). Chaque point accepté alimente `TripDetector`, dont
 * les écritures Room passent par l'exécuteur série du graphe. Un minuteur de sécurité
 * ferme un trajet resté sans point depuis cinq minutes (`finishInactiveActiveTripIfNeeded`).
 */
class LocationTrackingService : Service() {
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val handler = Handler(Looper.getMainLooper())
    /** Mode de la demande active ; null si aucune demande n'est enregistrée auprès de Fused. */
    private var requestedEconomy: Boolean? = null
    private val failsafe = object : Runnable {
        override fun run() {
            val graph = viim
            graph.io.execute { graph.detector.finishInactiveTripIfNeeded(System.currentTimeMillis()); publishPhase() }
            handler.postDelayed(this, FAILSAFE_INTERVAL_MS)
        }
    }
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            if (!hasFineLocation(this@LocationTrackingService)) { ViimDiagnostics.log("location.permission.revoked"); stopSelf(); return }
            val received = System.currentTimeMillis()
            val graph = viim
            graph.io.execute { graph.health.record(com.yamstack.viim.diagnostics.CollectionHealthEventKind.LOCATION_BATCH_RECEIVED, received) }
            result.locations.sortedBy { it.time }.forEach { location ->
                if (!LocationValidity.isUsable(location.latitude, location.longitude,
                        if (location.hasAccuracy()) location.accuracy else null, location.time, received)) return@forEach
                val fix = TripDetector.RawFix(location.time, received, location.latitude, location.longitude, location.accuracy,
                    if (location.hasSpeed()) location.speed else null,
                    if (Build.VERSION.SDK_INT >= 26 && location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond else null,
                    if (location.hasAltitude()) location.altitude else null,
                    if (Build.VERSION.SDK_INT >= 26 && location.hasVerticalAccuracy()) location.verticalAccuracyMeters.toDouble() else -1.0)
                graph.io.execute {
                    val wasActive = graph.detector.phase == com.yamstack.viim.trip.TripPhase.ACTIVE
                    val sample = graph.detector.ingest(fix)
                    graph.health.record(com.yamstack.viim.diagnostics.CollectionHealthEventKind.ACCEPTED_SAMPLE, received)
                    if (!wasActive && graph.detector.phase == com.yamstack.viim.trip.TripPhase.ACTIVE)
                        graph.health.record(com.yamstack.viim.diagnostics.CollectionHealthEventKind.TRIP_STARTED, received)
                    synchronized(liveState) { liveState.ingest(sample); _latestLocation.value = liveState.latestLocation }
                    graph.collisionShadowMonitor.updateLocation(sample)
                    publishPhase()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!hasFineLocation(this)) { stopSelf(startId); return START_NOT_STICKY }
        createChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.tracking_notification_title))
            .setContentText(getString(R.string.tracking_notification_body))
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true).build()
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification,
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        } catch (e: Exception) {
            ViimDiagnostics.log("location.foreground.start.failed type=${e.javaClass.simpleName}")
            stopSelf(startId); return START_NOT_STICKY
        }
        val graph = viim
        graph.profiles.profile.value?.let { profile -> graph.io.execute { graph.detector.configure(profile.vehicle); graph.recorder.vehicleType = profile.vehicle }; graph.collisionShadowMonitor.configure(profile.vehicle) }
        val economy = graph.profiles.batterySavingMode
        // Mêmes réglages que iOS : 10 m / précision maximale, ou 25 m en mode économie.
        val request = LocationRequest.Builder(if (economy) Priority.PRIORITY_BALANCED_POWER_ACCURACY else Priority.PRIORITY_HIGH_ACCURACY, 1_000)
            .setMinUpdateDistanceMeters(if (economy) 25f else 10f)
            .setMaxUpdateDelayMillis(0)
            .setWaitForAccurateLocation(false).build()
        // Chaque démarrage du service (permission, ouverture, réveil) rappelle onStartCommand :
        // une seule demande Fused doit rester active, sinon chaque point est livré plusieurs fois.
        if (requestedEconomy != economy) try {
            if (requestedEconomy != null) fused.removeLocationUpdates(callback)
            fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
                .addOnFailureListener { requestedEconomy = null; ViimDiagnostics.log("location.updates.failed"); stopSelf() }
            requestedEconomy = economy
            ViimDiagnostics.log("location.monitoring.start economy=$economy source=${intent?.getStringExtra(EXTRA_SOURCE) ?: "unknown"}")
        } catch (_: SecurityException) { stopSelf(startId); return START_NOT_STICKY }
        else ViimDiagnostics.log("location.monitoring.alreadyActive economy=$economy source=${intent?.getStringExtra(EXTRA_SOURCE) ?: "unknown"}")
        handler.removeCallbacks(failsafe)
        handler.postDelayed(failsafe, FAILSAFE_INTERVAL_MS)
        _running.value = true
        viim.collisionShadowMonitor.setLocationCollectionActive(true)
        // START_STICKY : Android relance le service s'il est tué, comme la reprise GPS iOS.
        return START_STICKY
    }

    override fun onDestroy() {
        fused.removeLocationUpdates(callback)
        requestedEconomy = null
        handler.removeCallbacks(failsafe)
        _running.value = false
        viim.collisionShadowMonitor.setLocationCollectionActive(false)
        viim.collisionShadowMonitor.setActiveTrip(null)
        synchronized(liveState) { liveState.clear(); _latestLocation.value = null }
        ViimDiagnostics.log("location.monitoring.stop")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun publishPhase() {
        val graph = viim
        _phase.value = graph.detector.phase
        _activeTripSnapshot.value = graph.detector.activeTrip?.let {
            ActiveTripSnapshot(it.startedAtMs, it.distanceMeters)
        }
        graph.collisionShadowMonitor.setActiveTrip(graph.detector.activeTrip?.let { com.yamstack.viim.safety.CollisionShadowTripContext(it.id, it.startedAtMs) })
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.tracking_channel), NotificationManager.IMPORTANCE_LOW))
    }

    data class ActiveTripSnapshot(val startedAtMs: Long, val distanceMeters: Double)

    companion object {
        private const val CHANNEL_ID = "viim_location_tracking"
        private const val NOTIFICATION_ID = 1
        private const val FAILSAFE_INTERVAL_MS = 60_000L
        const val EXTRA_SOURCE = "source"
        private val liveState = LiveLocationState()
        private val _latestLocation = MutableStateFlow<LocationSample?>(null)
        val latestLocation: StateFlow<LocationSample?> = _latestLocation
        private val _phase = MutableStateFlow(TripPhase.IDLE)
        val phase: StateFlow<TripPhase> = _phase
        private val _activeTripSnapshot = MutableStateFlow<ActiveTripSnapshot?>(null)
        val activeTripSnapshot: StateFlow<ActiveTripSnapshot?> = _activeTripSnapshot
        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        fun currentSpeedKmh(nowMs: Long): Double? = synchronized(liveState) { liveState.currentSpeedKmh(nowMs) }

        fun hasFineLocation(context: Context) =
            ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

        fun hasBackgroundLocation(context: Context) = Build.VERSION.SDK_INT < 29 ||
            ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

        /** Démarre le suivi si la permission le permet. Retourne false sans rien lancer sinon. */
        fun start(context: Context, source: String): Boolean {
            if (!hasFineLocation(context)) return false
            return try {
                ContextCompat.startForegroundService(context, Intent(context, LocationTrackingService::class.java).putExtra(EXTRA_SOURCE, source))
                true
            } catch (e: Exception) {
                ViimDiagnostics.log("location.service.start.failed source=$source type=${e.javaClass.simpleName}"); false
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocationTrackingService::class.java))
            val graph = context.viim
            graph.io.execute { graph.detector.reset() }
        }
    }
}

/** Reprise après redémarrage du téléphone ou mise à jour de l'app, seulement avec « Toujours ». */
class TrackingRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!context.viim.profiles.isOnboardingComplete || !LocationTrackingService.hasBackgroundLocation(context)) {
            ViimDiagnostics.log("location.restart.skipped reason=permissionOrOnboarding"); return
        }
        LocationTrackingService.start(context, if (intent.action == Intent.ACTION_BOOT_COMPLETED) "boot" else "packageReplaced")
    }
}
