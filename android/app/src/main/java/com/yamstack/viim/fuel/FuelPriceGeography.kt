package com.yamstack.viim.fuel

import android.content.Context
import android.location.Geocoder
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.trip.TripRoutePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.Locale

/** Miroir de `TripEndpointLocality` : aucune coordonnée supplémentaire n'est conservée. */
data class TripEndpointLocality(val countryCode: String, val regionCode: String, val locality: String) {
    val isStructurallyValid get() = FuelPriceLocationEvidence.of(countryCode, regionCode, locality, 0).isStructurallyValid
    companion object { fun of(c: String, r: String, l: String) = TripEndpointLocality(c.trim().uppercase(), r.trim(), l.trim()) }
}

/** Miroir de `VerifiedFuelPriceGeographyMatch`. */
data class VerifiedFuelPriceGeographyMatch internal constructor(
    val tripID: String, val start: TripEndpointLocality, val end: TripEndpointLocality, val matchedAtMs: Long,
    val priceCountryCode: String, val priceRegionCode: String, val priceRequestedLocality: String, val priceLocationResolvedAtMs: Long,
    val priceEvidenceLocality: String, val priceSourceIdentifier: String, val version: String = VERSION
) {
    fun matches(tripID: String, settings: FuelSettings): Boolean {
        val a = settings.locationEvidence ?: return false
        return this.tripID == tripID && version == VERSION && priceLocationResolvedAtMs == a.resolvedAtMs &&
            matchedAtMs - a.resolvedAtMs >= -FuelSettings.MAXIMUM_FUTURE_CLOCK_SKEW_MS && priceCountryCode == a.countryCode &&
            priceRegionCode == a.regionCode && priceRequestedLocality == a.locality && priceEvidenceLocality == settings.locality &&
            priceSourceIdentifier == settings.sourceIdentifier
    }
    companion object { const val VERSION = "fuel-price-geography-v1-start-end" }
}

/** Portage de `FuelPriceGeographyMatcher` : un prix officiel ne s'applique qu'aux trajets dans son marché. */
object FuelPriceGeographyMatcher {
    fun acquisitionMatchesPrice(s: FuelSettings): Boolean {
        val id = s.sourceIdentifier ?: return false; val evidence = s.locality ?: return false; val a = s.locationEvidence ?: return false
        if (s.priceSource != FuelPriceSource.OFFICIAL_PUBLIC_DATA || !a.isStructurallyValid) return false
        val expected = canonical(id, a.countryCode, a.regionCode, a.locality) ?: return false
        return FuelText.alnum(expected) == FuelText.alnum(evidence)
    }

    fun verifiedMatch(tripID: String, s: FuelSettings, start: TripEndpointLocality, end: TripEndpointLocality, matchedAtMs: Long): VerifiedFuelPriceGeographyMatch? {
        val a = s.locationEvidence ?: return null; val loc = s.locality ?: return null; val id = s.sourceIdentifier ?: return null
        if (s.priceSource != FuelPriceSource.OFFICIAL_PUBLIC_DATA || !s.canSnapshotCost || !start.isStructurallyValid || !end.isStructurallyValid ||
            !acquisitionMatchesPrice(s) || !covered(start, s) || !covered(end, s)) return null
        return VerifiedFuelPriceGeographyMatch(tripID, start, end, matchedAtMs, a.countryCode, a.regionCode, a.locality, a.resolvedAtMs, loc, id)
    }

    private fun covered(e: TripEndpointLocality, s: FuelSettings): Boolean {
        val id = s.sourceIdentifier ?: return false; val evidence = s.locality ?: return false
        when (id) {
            OfficialFuelPriceEvidenceContract.BURKINA_ID -> return e.countryCode == "BF"
            OfficialFuelPriceEvidenceContract.ONTARIO_ID -> { if (e.countryCode != "CA" || !isOntario(e.regionCode)) return false; if (FuelText.alnum(evidence) == "ontario") return true }
            OfficialFuelPriceEvidenceContract.STATCAN_ID -> { if (e.countryCode != "CA") return false; if (FuelText.alnum(evidence) == "canada") return true }
            else -> return false
        }
        val market = canonical(id, e.countryCode, e.regionCode, e.locality) ?: return false
        return FuelText.alnum(market) == FuelText.alnum(evidence)
    }

    private fun canonical(id: String, country: String, region: String, locality: String): String? {
        if (id == OfficialFuelPriceEvidenceContract.BURKINA_ID) {
            return if (country.uppercase() == "BF") BurkinaRegulatedFuelPriceClient.evidenceLocality(locality) else null
        }
        if (country.uppercase() != "CA") return null
        return when (id) {
            OfficialFuelPriceEvidenceContract.ONTARIO_ID -> if (isOntario(region)) OntarioPublicFuelPriceClient.evidenceLocality(locality) else null
            OfficialFuelPriceEvidenceContract.STATCAN_ID -> if (!isOntario(region)) StatisticsCanadaPublicFuelPriceClient.evidenceLocality(region, locality) else null
            else -> null
        }
    }

    private fun isOntario(region: String) = FuelText.alnum(region) in setOf("on", "ontario")
}

/** Miroir de `FuelPriceLookupRequest` (réutilisation du cache, localité grossière). */
object FuelPriceLookupPolicy {
    fun coarseLocality(locality: String?, regionCode: String): String? {
        val region = regionCode.trim().ifEmpty { return null }
        return locality?.trim()?.takeIf { it.isNotEmpty() } ?: region
    }

    fun canReuseCachedOfficialPrice(s: FuelSettings, fuelType: VehicleFuelType, country: String?, region: String?, locality: String?, atMs: Long): Boolean {
        if (s.priceSource != FuelPriceSource.OFFICIAL_PUBLIC_DATA || s.fuelType != fuelType.storage || !s.canSnapshotCost(atMs) ||
            !FuelPriceGeographyMatcher.acquisitionMatchesPrice(s) || country == null || region == null || locality == null) return false
        val cached = FuelText.alnum(s.locality ?: return false); val c = country.trim().uppercase()
        return when (s.sourceIdentifier) {
            OfficialFuelPriceEvidenceContract.BURKINA_ID -> c == "BF"
            OfficialFuelPriceEvidenceContract.ONTARIO_ID -> c == "CA" && FuelText.alnum(region) in setOf("on", "ontario") &&
                (cached == "ontario" || cached == FuelText.alnum(OntarioPublicFuelPriceClient.evidenceLocality(locality)))
            OfficialFuelPriceEvidenceContract.STATCAN_ID -> c == "CA" && cached == FuelText.alnum(StatisticsCanadaPublicFuelPriceClient.evidenceLocality(region, locality))
            else -> false
        }
    }
}

fun interface TripEndpointLocalityResolving { suspend fun resolve(latitude: Double, longitude: Double): TripEndpointLocality }

/** Équivalent Android d'`AppleTripEndpointLocalityResolver` (géocodeur système, résultat grossier). */
class AndroidTripEndpointLocalityResolver(private val context: Context) : TripEndpointLocalityResolving {
    @Suppress("DEPRECATION")
    override suspend fun resolve(latitude: Double, longitude: Double): TripEndpointLocality = withContext(Dispatchers.IO) {
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || !Geocoder.isPresent()) throw IllegalStateException("locationUnknown")
        val a = Geocoder(context, Locale.CANADA_FRENCH).getFromLocation(latitude, longitude, 1)?.firstOrNull() ?: throw IllegalStateException("noResult")
        val country = a.countryCode ?: throw IllegalStateException("noResult"); val region = a.adminArea ?: throw IllegalStateException("noResult")
        val locality = FuelPriceLookupPolicy.coarseLocality(a.locality, region) ?: throw IllegalStateException("noResult")
        TripEndpointLocality.of(country, region, locality).takeIf { it.isStructurallyValid } ?: throw IllegalStateException("noResult")
    }
}

enum class TripFuelCostEnrichmentOutcome { ENRICHED, NOT_APPLIED, NO_QUALIFIED_ENDPOINTS, LOCATION_RESOLUTION_FAILED, GEOGRAPHY_MISMATCH, PERSISTENCE_FAILED }

data class TripFuelCostEnrichmentRequest(val tripID: String, val routePoints: List<TripRoutePoint>, val settings: FuelSettings, val tripEndedAtMs: Long)

fun interface TripFuelCostPersisting { fun persistVerifiedOfficialFuelCost(tripID: String, settings: FuelSettings, match: VerifiedFuelPriceGeographyMatch): Boolean }

/**
 * Portage de `TripFuelCostEnricher` : enrichissement asynchrone non critique. Une erreur de géocodage
 * ou de stockage laisse seulement le coût officiel indisponible et retentable.
 */
class TripFuelCostEnricher(private val persister: TripFuelCostPersisting, private val resolver: TripEndpointLocalityResolving) {
    private val inFlight = Collections.synchronizedSet(mutableSetOf<String>())

    suspend fun enrichPending(requests: List<TripFuelCostEnrichmentRequest>) {
        for (r in requests) {
            if (!inFlight.add(r.tripID)) continue
            try { log(enrich(r), r.tripID) } finally { inFlight.remove(r.tripID) }
        }
    }

    suspend fun enrich(r: TripFuelCostEnrichmentRequest, matchedAtMs: Long = System.currentTimeMillis()): TripFuelCostEnrichmentOutcome {
        if (r.settings.priceSource != FuelPriceSource.OFFICIAL_PUBLIC_DATA || !r.settings.canSnapshotCost(r.tripEndedAtMs)) return TripFuelCostEnrichmentOutcome.NO_QUALIFIED_ENDPOINTS
        val q = r.routePoints.filter { it.latitude.isFinite() && it.longitude.isFinite() && it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 &&
            it.horizontalAccuracy > 0 && it.horizontalAccuracy <= MAX_ENDPOINT_ACCURACY }
        val first = q.firstOrNull() ?: return TripFuelCostEnrichmentOutcome.NO_QUALIFIED_ENDPOINTS; val last = q.last()
        val (start, end) = try {
            val s = resolver.resolve(first.latitude, first.longitude)
            s to if (first.latitude == last.latitude && first.longitude == last.longitude) s else resolver.resolve(last.latitude, last.longitude)
        } catch (e: Exception) { return TripFuelCostEnrichmentOutcome.LOCATION_RESOLUTION_FAILED }
        val match = FuelPriceGeographyMatcher.verifiedMatch(r.tripID, r.settings, start, end, matchedAtMs) ?: return TripFuelCostEnrichmentOutcome.GEOGRAPHY_MISMATCH
        return try { if (persister.persistVerifiedOfficialFuelCost(r.tripID, r.settings, match)) TripFuelCostEnrichmentOutcome.ENRICHED else TripFuelCostEnrichmentOutcome.NOT_APPLIED }
        catch (e: Exception) { TripFuelCostEnrichmentOutcome.PERSISTENCE_FAILED }
    }

    private fun log(o: TripFuelCostEnrichmentOutcome, id: String) = ViimDiagnostics.log("trip.fuelCost.enrichment id=$id outcome=${o.name}")

    companion object { const val MAX_ENDPOINT_ACCURACY = 100f }
}
