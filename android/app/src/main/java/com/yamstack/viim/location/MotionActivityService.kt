package com.yamstack.viim.location

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityRecognitionResult
import com.google.android.gms.location.DetectedActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.yamstack.viim.app.viim

/** Passive activity recognition; it does not start location or send data itself. */
class MotionActivityService(private val context: Context) {
    private val client = ActivityRecognition.getClient(context)
    private val pendingIntent: PendingIntent
        get() = PendingIntent.getBroadcast(context, 0, Intent(context, MotionActivityReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
    fun start(onFailure: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 29 && ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            onFailure(); return
        }
        try {
            client.requestActivityUpdates(30_000L, pendingIntent).addOnFailureListener { onFailure() }
        } catch (_: SecurityException) { onFailure() }
    }
    fun stop() {
        try { client.removeActivityUpdates(pendingIntent) } catch (_: SecurityException) { }
        MotionActivityReceiver.clear()
    }
}

class MotionActivityReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!ActivityRecognitionResult.hasResult(intent)) return
        val activity = ActivityRecognitionResult.extractResult(intent)?.mostProbableActivity ?: return
        val snapshot = MotionActivityMapper.fromDetectedActivity(activity.type, activity.confidence)
        _latest.value = snapshot
        // Miroir de `recordStrongMovementEvidence` : preuve forte uniquement (confiance non faible, mode du véhicule).
        val vehicle = runCatching { context.viim.profiles.profile.value?.vehicle }.getOrNull() ?: return
        if (MotionActivityMapper.isStrongVehicleMovementEvidence(snapshot, vehicle))
            context.viim.health.record(com.yamstack.viim.diagnostics.CollectionHealthEventKind.MOTION_MOVEMENT_DETECTED)
    }
    companion object {
        private val _latest = MutableStateFlow<MotionActivitySnapshot?>(null)
        val latest: StateFlow<MotionActivitySnapshot?> = _latest
        internal fun clear() { _latest.value = null }
    }
}

/** Android has a percentage rather than CoreMotion's qualitative confidence levels. */
object MotionActivityMapper {
    fun isStrongVehicleMovementEvidence(s: MotionActivitySnapshot, vehicle: com.yamstack.viim.core.VehicleType): Boolean {
        if (s.confidence == MotionConfidence.LOW) return false
        return if (vehicle == com.yamstack.viim.core.VehicleType.VELO) s.isCycling else s.isAutomotive
    }
    fun fromDetectedActivity(type: Int, confidence: Int): MotionActivitySnapshot {
        val level = when { confidence < 50 -> MotionConfidence.LOW; confidence < 75 -> MotionConfidence.MEDIUM; else -> MotionConfidence.HIGH }
        return MotionActivitySnapshot(
            isAutomotive = type == DetectedActivity.IN_VEHICLE,
            isCycling = type == DetectedActivity.ON_BICYCLE,
            isWalking = type == DetectedActivity.WALKING || type == DetectedActivity.ON_FOOT,
            isRunning = type == DetectedActivity.RUNNING,
            isStationary = type == DetectedActivity.STILL,
            confidence = level
        )
    }
}
