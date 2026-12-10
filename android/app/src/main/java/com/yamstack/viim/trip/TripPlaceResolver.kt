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
    private val geocoder = Geocoder(context.applicationContext, Locale.getDefault())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val inFlight = mutableSetOf<String>()
    private val lastAttempt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private companion object { const val RETRY_MS = 10 * 60_000L }
    private val _places = MutableStateFlow(load())
    val places: StateFlow<Map<String, Places>> = _places

    fun request(trip: StoredTrip) {
        val points = trip.routePoints.filter { p ->
            p.latitude in -90.0..90.0 && p.longitude in -180.0..180.0 && !(p.latitude == 0.0 && p.longitude == 0.0)
        }
        if (!Geocoder.isPresent() || !trip.isTrustedForDisplay || points.size < 2) return
        val known = _places.value[trip.id]
        if (known?.start != null && known.end != null) return
        val now = System.currentTimeMillis()
        // Une extrémité en échec est retentée au plus toutes les 10 minutes.
        if (lastAttempt[trip.id]?.let { now - it < RETRY_MS } == true) return
        if (!synchronized(inFlight) { inFlight.add(trip.id) }) return
        lastAttempt[trip.id] = now
        scope.launch {
            try { mutex.withLock {
                val start = known?.start ?: name(points.first().latitude, points.first().longitude)
                val end = known?.end ?: name(points.last().latitude, points.last().longitude)
                synchronized(inFlight) { inFlight.remove(trip.id) }
                if ((start != null || end != null) && Places(start, end) != known) {
                    _places.value = _places.value + (trip.id to Places(start, end))
                    prefs.edit().putString(trip.id, JSONObject().apply { put("s", start ?: ""); put("e", end ?: "") }.toString()).apply()
                }
            } } finally { synchronized(inFlight) { inFlight.remove(trip.id) } }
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
