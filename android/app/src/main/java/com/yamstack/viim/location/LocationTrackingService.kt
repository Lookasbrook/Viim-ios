package com.yamstack.viim.location

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.yamstack.viim.R
import com.yamstack.viim.core.LocationSample
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Only started by an explicit user action. Collection is not trip recording yet. */
class LocationTrackingService : Service() {
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            if (ActivityCompat.checkSelfPermission(this@LocationTrackingService, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                stopSelf()
                return
            }
            val received = System.currentTimeMillis()
            result.locations.forEach { location ->
                if (!LocationValidity.isUsable(location.latitude, location.longitude,
                    if (location.hasAccuracy()) location.accuracy else null, location.time, received)) return@forEach
                val speed = if (location.hasSpeed() && location.speed.isFinite() && location.speed >= 0) location.speed * 3.6 else 0.0
                val sample = LocationSample(location.time, location.latitude, location.longitude, speed,
                    location.accuracy, if (location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond else null,
                    received, if (location.hasAltitude()) location.altitude else null,
                    if (location.hasVerticalAccuracy()) location.verticalAccuracyMeters.toDouble() else -1.0)
                synchronized(liveState) { liveState.ingest(sample); _latestLocation.value = liveState.latestLocation }
            }
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        createChannel()
        try {
            startForeground(1, NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(getString(R.string.tracking_notification_title))
                .setContentText(getString(R.string.tracking_notification_body))
                .setOngoing(true).build())
        } catch (_: SecurityException) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000)
            .setMinUpdateDistanceMeters(10f).build()
        try {
            fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
                .addOnFailureListener { stopSelf() }
        } catch (_: SecurityException) { stopSelf(startId) }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        fused.removeLocationUpdates(callback)
        synchronized(liveState) { liveState.clear(); _latestLocation.value = null }
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.tracking_channel), NotificationManager.IMPORTANCE_LOW))
    }
    companion object {
        private const val CHANNEL_ID = "viim_location_tracking"
        private val liveState = LiveLocationState()
        private val _latestLocation = MutableStateFlow<LocationSample?>(null)
        val latestLocation: StateFlow<LocationSample?> = _latestLocation
    }
}
