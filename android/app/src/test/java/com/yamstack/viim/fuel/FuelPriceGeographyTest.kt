package com.yamstack.viim.fuel

import com.yamstack.viim.trip.TripRoutePoint
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Portage de FuelPriceGeographyTests.swift et des règles de marché des clients officiels. */
class FuelPriceGeographyTest {
    private val now = 2_000_000_000_000L

    private fun ontario(evidence: String = "Toronto", requested: String = "Toronto") = FuelSettings("CAD", 1.55, FuelPriceSource.OFFICIAL_PUBLIC_DATA.storage, now,
        VehicleFuelType.GASOLINE.storage, OfficialFuelPriceEvidenceContract.ONTARIO_ID, OfficialFuelPriceEvidenceContract.ONTARIO_URL, evidence,
        FuelPriceLocationEvidence.of("CA", "ON", requested, now))

    private fun statcan(evidence: String, region: String, requested: String) = FuelSettings("CAD", 1.60, FuelPriceSource.OFFICIAL_PUBLIC_DATA.storage, now,
        VehicleFuelType.GASOLINE.storage, OfficialFuelPriceEvidenceContract.STATCAN_ID, OfficialFuelPriceEvidenceContract.STATCAN_URL, evidence,
        FuelPriceLocationEvidence.of("CA", region, requested, now))

    private fun loc(c: String, r: String, l: String) = TripEndpointLocality.of(c, r, l)
    private fun match(s: FuelSettings, a: TripEndpointLocality, b: TripEndpointLocality) = FuelPriceGeographyMatcher.verifiedMatch("t", s, a, b, now)

    @Test fun priceWithoutValidAcquisitionEvidenceNeverMatches() {
        assertFalse(FuelPriceGeographyMatcher.acquisitionMatchesPrice(ontario().copy(locationEvidence = null)))
        assertFalse(FuelPriceGeographyMatcher.acquisitionMatchesPrice(ontario(evidence = "Toronto", requested = "Ottawa")))
        assertTrue(FuelPriceGeographyMatcher.acquisitionMatchesPrice(ontario()))
    }

    @Test fun torontoPriceRequiresBothEndpointsInToronto() {
        assertNotNull(match(ontario(), loc("CA", "ON", "Toronto"), loc("CA", "ON", "Toronto")))
        assertNull(match(ontario(), loc("CA", "ON", "Toronto"), loc("CA", "ON", "Ottawa")))
    }

    @Test fun ontarioFallbackAcceptsOnlyOntarioEndpoints() {
        val s = ontario(evidence = "Ontario", requested = "Kingston")
        assertNotNull(match(s, loc("CA", "ON", "Kingston"), loc("CA", "ON", "Ottawa")))
        assertNull(match(s, loc("CA", "ON", "Kingston"), loc("CA", "QC", "Gatineau")))
    }

    @Test fun canadaFallbackRejectsTripLeavingCanada() {
        val s = statcan("Canada", "QC", "Sherbrooke")
        assertNotNull(match(s, loc("CA", "QC", "Sherbrooke"), loc("CA", "BC", "Vancouver")))
        assertNull(match(s, loc("CA", "QC", "Sherbrooke"), loc("US", "VT", "Burlington")))
    }

    @Test fun statCanCityMarketRejectsAnotherCityInSameProvince() {
        assertNull(match(statcan("Montréal", "QC", "Montréal"), loc("CA", "QC", "Montréal"), loc("CA", "QC", "Québec")))
    }

    @Test fun routeAndMarketsAreResolvedLocally() {
        assertEquals(OfficialFuelPriceLookupRoute.BURKINA_REGULATED, OfficialFuelPriceLookupRoute.resolve("BF", "Centre"))
        assertEquals(OfficialFuelPriceLookupRoute.UNAVAILABLE, OfficialFuelPriceLookupRoute.resolve("US", "NY"))
        assertEquals(OfficialFuelPriceLookupRoute.ONTARIO_DIRECT, OfficialFuelPriceLookupRoute.resolve("ca", "Ontario"))
        assertEquals(OfficialFuelPriceLookupRoute.STATISTICS_CANADA_DIRECT, OfficialFuelPriceLookupRoute.resolve("CA", "QC"))
        assertEquals("Sudbury", OntarioPublicFuelPriceClient.evidenceLocality("Greater Sudbury"))
        assertEquals("Ontario", OntarioPublicFuelPriceClient.evidenceLocality("Kingston"))
        assertEquals("Montréal", StatisticsCanadaPublicFuelPriceClient.evidenceLocality("Québec", "Montreal"))
        assertEquals("Canada", StatisticsCanadaPublicFuelPriceClient.evidenceLocality("QC", "Sherbrooke"))
    }

    @Test fun unqualifiedCountryIsRefusedBeforeAnyNetworkCall() = runBlocking {
        var called = false
        val c = OfficialFuelPriceLookupCoordinator(
            { _, _, _, _, _ -> called = true; error("no") },
            { _, _, _, _, _ -> called = true; error("no") },
            { _, _, _, _, _ -> called = true; error("no") }
        )
        assertThrows(FuelPriceException.Unavailable::class.java) { runBlocking { c.fetchCurrentPrice("US", "NY", "New York", VehicleFuelType.GASOLINE) } }
        assertFalse(called)
    }

    @Test fun burkinaRegulatedTariffResolvesOfflineAndMatchesNationalTrips() = runBlocking {
        val now = 1_796_000_000_000L // déc. 2026, dans la période de validité du tarif
        val client = BurkinaRegulatedFuelPriceClient()
        val gasQuote = client.fetchCurrentPrice("BF", "Centre", "Ouagadougou", VehicleFuelType.GASOLINE, now)
        assertEquals(850.0, gasQuote.pricePerLiter, 1e-6)
        assertEquals(SupportedCurrency.XOF, gasQuote.currency)
        assertEquals(OfficialFuelPriceEvidenceContract.BURKINA_ID, gasQuote.source)
        assertTrue(gasQuote.isValid("BF", "Centre", VehicleFuelType.GASOLINE, now))

        val dieselQuote = client.fetchCurrentPrice("BF", "Hauts-Bassins", "Bobo-Dioulasso", VehicleFuelType.DIESEL, now)
        assertEquals(750.0, dieselQuote.pricePerLiter, 1e-6)
        // Tarif périmé (plus de 180 jours après la date d'effet) : il n'est plus présenté comme valide.
        val expired = client.fetchCurrentPrice("BF", "Centre", "Ouagadougou", VehicleFuelType.GASOLINE, now).isValid("BF", "Centre", VehicleFuelType.GASOLINE, 2_000_000_000_000L)
        assertFalse(expired)

        val settings = gasQuote.toSettings(FuelPriceLocationEvidence.of("BF", "Centre", "Ouagadougou", now))
        assertTrue(settings.canSnapshotCost(now))
        // Un trajet entre deux villes burkinabè correspond au tarif national SONABHY
        assertNotNull(match(settings, loc("BF", "Centre", "Ouagadougou"), loc("BF", "Hauts-Bassins", "Bobo-Dioulasso")))
        // Mais un trajet quittant le BF ne correspond pas
        assertNull(match(settings, loc("BF", "Centre", "Ouagadougou"), loc("CA", "QC", "Montréal")))
    }

    @Test fun ontarioCsvPicksLatestRowAndAveragesTorontoColumns() {
        val csv = "Date,Fuel Type,Toronto West/Ouest,Toronto East/Est,Ontario Average/Moyenne provinciale\r\n" +
            "2026-11-01,Regular Unleaded Gasoline,150.0,152.0,151.0\r\n" +
            "2026-11-08,Regular Unleaded Gasoline,140.0,142.0,141.0\r\n" +
            "2026-11-08,Diesel,170.0,172.0,171.0\r\n"
        val rows = OntarioPublicFuelPriceClient.parseCSV(csv)
        val (_, row) = OntarioPublicFuelPriceClient.latestRow(rows, "Regular Unleaded Gasoline")!!
        assertEquals("Toronto" to 141.0, OntarioPublicFuelPriceClient.priceSelection(row, "Toronto"))
        assertEquals("Ontario" to 141.0, OntarioPublicFuelPriceClient.priceSelection(row, "Kingston"))
    }

    private fun request(s: FuelSettings, accuracy: Float = 5f) = TripFuelCostEnrichmentRequest("t",
        listOf(TripRoutePoint(now, now, 43.65, -79.38, 30.0, accuracy), TripRoutePoint(now + 60_000, now + 60_000, 43.66, -79.39, 30.0, accuracy)), s, now)

    @Test fun enricherPersistsOnlyAfterBothEndpointsMatch() = runBlocking {
        var persisted = 0
        val ok = TripFuelCostEnricher({ _, _, _ -> persisted++; true }, { _, _ -> loc("CA", "ON", "Toronto") })
        assertEquals(TripFuelCostEnrichmentOutcome.ENRICHED, ok.enrich(request(ontario()), now))
        var calls = 0
        val cross = TripFuelCostEnricher({ _, _, _ -> persisted++; true }, { _, _ -> if (calls++ == 0) loc("CA", "ON", "Toronto") else loc("CA", "ON", "Ottawa") })
        assertEquals(TripFuelCostEnrichmentOutcome.GEOGRAPHY_MISMATCH, cross.enrich(request(ontario()), now))
        val failing = TripFuelCostEnricher({ _, _, _ -> persisted++; true }, { _, _ -> error("geocoder") })
        assertEquals(TripFuelCostEnrichmentOutcome.LOCATION_RESOLUTION_FAILED, failing.enrich(request(ontario()), now))
        assertEquals(1, persisted)
    }

    @Test fun enricherRejectsPoorAccuracyBeforeGeocoding() = runBlocking {
        var geocoded = false
        val e = TripFuelCostEnricher({ _, _, _ -> true }, { _, _ -> geocoded = true; loc("CA", "ON", "Toronto") })
        assertEquals(TripFuelCostEnrichmentOutcome.NO_QUALIFIED_ENDPOINTS, e.enrich(request(ontario(), accuracy = 250f), now))
        assertFalse(geocoded)
    }
}
