package com.yamstack.viim.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.yamstack.viim.safety.LocationReadiness

/**
 * Équivalent Android de `LocationCollectionReadiness` : « Toujours » = permission
 * d'arrière-plan, position précise = ACCESS_FINE_LOCATION. Android n'a pas
 * d'actualisation en arrière-plan séparée ; le service de premier plan la remplace.
 */
object LocationPermissionState {
    fun readiness(context: Context, askedBefore: Boolean): LocationReadiness {
        val fine = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return when {
            !fine && !coarse -> if (askedBefore) LocationReadiness.PERMISSION_DENIED else LocationReadiness.PERMISSION_NOT_DETERMINED
            !fine -> LocationReadiness.PRECISE_LOCATION_DISABLED
            !LocationTrackingService.hasBackgroundLocation(context) -> LocationReadiness.FOREGROUND_ONLY
            else -> LocationReadiness.READY
        }
    }
    private fun granted(context: Context, permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
