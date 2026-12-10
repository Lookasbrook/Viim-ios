package com.yamstack.viim.trip

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Miroir de `TripPlaceResolver.swift` : lieux de départ/arrivée par géocodage inverse
 * des premier et dernier points du tracé (jamais la localité de prix). Cache local
 * uniquement ; échec ou hors ligne → « Lieu indisponible » et nouvel essai plus tard.
 */
class TripPlaceResolver(context: Context) {
    data class Places(val start: String?, val end: String?)

    private val prefs = context.applicationContext.getSharedPreferences("viim.tripPlaces.v1", Context.MODE_PRIVATE)
    private val geocoder = Geocoder(context.applicationContext, Locale.FRANCE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val inFlight = mutableSetOf<String>()
    private val _places = MutableStateFlow(load())
    val places: StateFlow<Map<String, Places>> = _places

    fun request(trip: StoredTrip) {
        if (!Geocoder.isPresent() || !trip.isTrustedForDisplay || trip.routePoints.size < 2) return
        if (_places.value.containsKey(trip.id) || !synchronized(inFlight) { inFlight.add(trip.id) }) return
        scope.launch {
            mutex.withLock {
                val start = name(trip.routePoints.first().latitude, trip.routePoints.first().longitude)
                val end = name(trip.routePoints.last().latitude, trip.routePoints.last().longitude)
                synchronized(inFlight) { inFlight.remove(trip.id) }
                if (start != null || end != null) {
                    _places.value = _places.value + (trip.id to Places(start, end))
                    prefs.edit().putString(trip.id, JSONObject().apply { put("s", start ?: ""); put("e", end ?: "") }.toString()).apply()
                }
            }
        }
    }

    private suspend fun name(lat: Double, lon: Double): String? = runCatching {
        val address: Address? = if (Build.VERSION.SDK_INT >= 33) {
            suspendCancellableCoroutine { cont ->
                geocoder.getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) { cont.resume(addresses.firstOrNull()) }
                    override fun onError(errorMessage: String?) { cont.resume(null) }
                })
            }
        } else {
            @Suppress("DEPRECATION") geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
        }
        address?.subLocality ?: address?.locality ?: address?.adminArea
    }.getOrNull()

    private fun load(): Map<String, Places> = prefs.all.mapNotNull { (k, v) ->
        runCatching { JSONObject(v as String).let { k to Places(it.optString("s").ifEmpty { null }, it.optString("e").ifEmpty { null }) } }.getOrNull()
    }.toMap()
}
