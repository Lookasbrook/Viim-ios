package com.yamstack.viim.ui.profile

import android.annotation.SuppressLint
import android.content.Context
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.fuel.*
import com.yamstack.viim.location.LocationTrackingService
import com.yamstack.viim.profile.UserProfile
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Portage de `loadOfficialLocalPrice` (ProfilView.swift) : position fraîche → localité grossière
 * (le fournisseur de prix ne reçoit jamais de coordonnées) → source officielle qualifiée → preuve enregistrée.
 * Retourne le message à afficher et s'il s'agit d'une erreur.
 */
object OfficialFuelPriceLookup {
    private val coordinator = OfficialFuelPriceLookupCoordinator()

    suspend fun run(context: Context, profile: UserProfile, settingsAtStart: FuelSettings, fuelType: VehicleFuelType): Pair<Int, Boolean> {
        val graph = context.viim
        if (!fuelType.supportsLiquidFuelEstimate) return R.string.profile_fuelType_required to true
        val requestedAt = System.currentTimeMillis()
        // Autorisation accordée mais pas de position (intérieur) : ne pas renvoyer l'utilisateur vers les réglages.
        val location = freshLocation(context, requestedAt) ?: return (if (com.yamstack.viim.location.LocationTrackingService.hasFineLocation(context))
            R.string.profile_fuel_official_noFix else R.string.profile_fuel_official_locationUnavailable) to true
        var country: String? = null; var region: String? = null; var locality: String? = null
        return try {
            val endpoint = AndroidTripEndpointLocalityResolver(context).resolve(location.first, location.second)
            country = endpoint.countryCode; region = endpoint.regionCode; locality = endpoint.locality
            val quote = coordinator.fetchCurrentPrice(endpoint.countryCode, endpoint.regionCode, endpoint.locality, fuelType)
            // La saisie a pu changer pendant la requête : ne jamais écraser un état plus récent.
            if (graph.profiles.profile.value != profile || graph.profiles.fuelSettings.value != settingsAtStart || quote.fuelType != fuelType)
                throw FuelPriceException.InvalidResponse()
            val evidence = FuelPriceLocationEvidence.of(endpoint.countryCode, endpoint.regionCode, endpoint.locality, System.currentTimeMillis())
            graph.profiles.updateFuelConfiguration(fuelType, quote.toSettings(evidence))
            R.string.profile_fuel_official_loaded to false
        } catch (e: FuelPriceException) {
            when {
                FuelPriceLookupPolicy.canReuseCachedOfficialPrice(graph.profiles.fuelSettings.value, fuelType, country, region, locality, System.currentTimeMillis()) ->
                    R.string.profile_fuel_official_cached to true
                e is FuelPriceException.Unavailable -> R.string.profile_fuel_official_unavailable to true
                else -> R.string.profile_fuel_official_failed to true
            }
        } catch (e: Exception) { R.string.profile_fuel_official_failed to true }
    }

    /** Position ≤ 1 000 m de précision et datant de moins d'une minute avant la demande (5 s au plus). */
    @SuppressLint("MissingPermission")
    private suspend fun freshLocation(context: Context, requestedAt: Long): Pair<Double, Double>? {
        LocationTrackingService.latestLocation.value?.takeIf { it.horizontalAccuracyMeters in 0.1f..1000f && it.timestampMs >= requestedAt - 60_000 }
            ?.let { return it.latitude to it.longitude }
        if (!LocationTrackingService.hasFineLocation(context)) return null
        return withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine { cont ->
                val cts = CancellationTokenSource()
                cont.invokeOnCancellation { cts.cancel() }
                LocationServices.getFusedLocationProviderClient(context).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                    .addOnSuccessListener { l -> cont.resume(l?.takeIf { it.accuracy > 0 && it.accuracy <= 1000 }?.let { it.latitude to it.longitude }) }
                    .addOnFailureListener { cont.resume(null) }
            }
        }
    }
}
