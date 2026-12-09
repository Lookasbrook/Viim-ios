package com.yamstack.viim.fuel

import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.profile.ProfileStore
import com.yamstack.viim.profile.UserProfile
import com.yamstack.viim.sensors.RoadConditionsEngine
import com.yamstack.viim.ui.prevention.PreventionRegion
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Synchronise automatiquement la devise (`BF -> XOF`, `CA -> CAD`) et le tarif officiel local
 * dès le premier fix GPS exploitable (<= 10 km, <= 24 h) ou changement de région/profil.
 * Préserve les prix saisis manuellement dans le même pays.
 */
class AutoFuelPriceService(
    private val profiles: ProfileStore,
    private val coordinator: OfficialFuelPriceLookupCoordinator = OfficialFuelPriceLookupCoordinator(),
    private val localityResolver: TripEndpointLocalityResolving? = null,
    private val onConfigured: ((UserProfile, FuelSettings) -> Unit)? = null
) {
    private val mutex = Mutex()

    suspend fun syncForLocation(
        sample: LocationSample?,
        profile: UserProfile?,
        nowMs: Long = System.currentTimeMillis()
    ): FuelSettings? = mutex.withLock {
        val activeProfile = profile ?: return@withLock null
        if (activeProfile.vehicle == VehicleType.VELO ||
            activeProfile.vehicleFuelType == VehicleFuelType.ELECTRIC
        ) return@withLock null

        val gpsRegion = RoadConditionsEngine.classify24hRegion(sample, nowMs)
        val country = when (gpsRegion) {
            PreventionRegion.BURKINA -> "BF"
            PreventionRegion.CANADA -> "CA"
            PreventionRegion.OUTSIDE, PreventionRegion.UNKNOWN -> when (activeProfile.country) {
                "BF" -> "BF"
                "CA" -> "CA"
                else -> return@withLock null
            }
        }

        val targetCurrency = if (country == "BF") SupportedCurrency.XOF else SupportedCurrency.CAD
        val current = profiles.fuelSettings.value
        val fuelType = activeProfile.vehicleFuelType ?: VehicleFuelType.GASOLINE
        val countryChanged = current.currency != targetCurrency.code

        // Conserve un prix manuel saisi par l'utilisateur tant que le pays n'a pas changé.
        if (!countryChanged &&
            current.priceSource == FuelPriceSource.USER_PROVIDED &&
            current.fuelType == fuelType.storage &&
            current.canSnapshotCost(nowMs)
        ) {
            return@withLock current
        }

        val updated: FuelSettings? = if (country == "BF") {
            val endpoint = sample?.takeIf { gpsRegion == PreventionRegion.BURKINA }?.let { s ->
                runCatching { localityResolver?.resolve(s.latitude, s.longitude) }.getOrNull()
                    ?.takeIf { it.countryCode == "BF" }
            } ?: TripEndpointLocality.of("BF", "BF", "Burkina Faso")

            val alreadyCurrentBf = !countryChanged &&
                current.priceSource == FuelPriceSource.OFFICIAL_PUBLIC_DATA &&
                current.sourceIdentifier == OfficialFuelPriceEvidenceContract.BURKINA_ID &&
                current.fuelType == fuelType.storage &&
                current.canSnapshotCost(nowMs)

            if (alreadyCurrentBf) return@withLock current

            val quote = runCatching {
                coordinator.fetchCurrentPrice(endpoint.countryCode, endpoint.regionCode, endpoint.locality, fuelType, nowMs)
            }.getOrNull() ?: return@withLock null

            val evidence = FuelPriceLocationEvidence.of(endpoint.countryCode, endpoint.regionCode, quote.locality, nowMs)
            quote.toSettings(evidence)
        } else {
            val endpoint = sample?.takeIf { gpsRegion == PreventionRegion.CANADA }?.let { s ->
                runCatching { localityResolver?.resolve(s.latitude, s.longitude) }.getOrNull()
                    ?.takeIf { it.countryCode == "CA" }
            }

            if (endpoint != null && FuelPriceLookupPolicy.canReuseCachedOfficialPrice(
                    current, fuelType, endpoint.countryCode, endpoint.regionCode, endpoint.locality, nowMs
                )
            ) {
                return@withLock current
            }

            val resolvedEndpoint = endpoint ?: TripEndpointLocality.of("CA", "QC", "Canada")
            val quote = runCatching {
                coordinator.fetchCurrentPrice(
                    resolvedEndpoint.countryCode,
                    resolvedEndpoint.regionCode,
                    resolvedEndpoint.locality,
                    fuelType,
                    nowMs
                )
            }.getOrNull()

            if (quote != null) {
                val evidence = FuelPriceLocationEvidence.of(
                    resolvedEndpoint.countryCode,
                    resolvedEndpoint.regionCode,
                    resolvedEndpoint.locality,
                    nowMs
                )
                quote.toSettings(evidence)
            } else if (countryChanged) {
                // Bascule au minimum la devise vers CAD si le réseau est absent.
                FuelSettings(
                    currency = SupportedCurrency.CAD.code,
                    pricePerLiter = SupportedCurrency.CAD.defaultFuelPricePerLiter,
                    source = FuelPriceSource.UNVERIFIED_DEFAULT.storage,
                    fuelType = fuelType.storage
                )
            } else {
                null
            }
        }

        if (updated != null && updated != current) {
            profiles.saveFuelSettings(updated)
            onConfigured?.invoke(activeProfile, updated)
            ViimDiagnostics.log(
                "fuel.autoPrice.synced country=$country currency=${updated.currency} source=${updated.source} locality=${updated.locality ?: "none"}"
            )
        }
        updated
    }
}
