package com.yamstack.viim.fuel

import com.yamstack.viim.core.MetricConfidence
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.profile.UserProfile
import com.yamstack.viim.sensors.DrivingDynamics
import org.junit.Assert.*
import org.junit.Test

/** Portage d'une sélection de `VehicleFuelCatalogTests.swift`. */
class VehicleFuelCatalogTest {
    @Test fun corollaLEUsesIndicativeReferenceWithoutClaimingExactVariant() {
        for (model in listOf("Corolla Le", "COROLLA LE", "Corolla-LE")) {
            val p = VehicleFuelCatalog.profile(VehicleType.VOITURE, "Toyota", model)!!
            assertEquals(VehicleFuelReferenceResolution.INDICATIVE_MODEL, p.referenceResolution)
            assertEquals(MetricConfidence.PARTIAL, p.confidence)
            assertEquals(0.816, VehicleFuelCatalog.estimateConsumption(12.0, p)!!.liters, 1e-4)
        }
        for (model in listOf("Corolla Cross", "Corolla LE Hybrid", "Corolla inconnu")) assertNull(VehicleFuelCatalog.profile(VehicleType.VOITURE, "Toyota", model))
        assertNull(VehicleFuelCatalog.profile(VehicleType.VOITURE, "Honda", "Corolla LE"))
    }

    @Test fun corollaEstimateAndCadCost() {
        val p = VehicleFuelCatalog.profile(VehicleType.VOITURE, "Toyota", "Corolla")!!
        val e = VehicleFuelCatalog.estimateConsumption(12.0, p)!!
        assertEquals("Toyota Corolla", p.canonicalName); assertEquals(6.8, p.litersPer100Km, 0.0)
        assertEquals(0.816, e.liters, 1e-4)
        assertEquals(139, FuelSettings("CAD", 1.70).costMinorUnits(e.liters))
    }

    @Test fun invalidReferenceCannotProduceLiters() {
        val invalid = VehicleFuelProfile(VehicleType.VOITURE, VehicleFuelType.GASOLINE, "Invalid", Double.NaN, confidence = MetricConfidence.PARTIAL,
            sourceIdentifier = "invalid", referenceResolution = VehicleFuelReferenceResolution.INDICATIVE_MODEL)
        assertNull(VehicleFuelCatalog.estimateConsumption(10.0, invalid))
    }

    @Test fun unknownProfileDoesNotInventCost() {
        val p = VehicleFuelCatalog.profile(VehicleType.VOITURE, "Marque inconnue", "Modele inconnu")
        assertNull(p); assertNull(VehicleFuelCatalog.estimateConsumption(12.0, p))
    }

    @Test fun catalogSuggestsButDoesNotSilentlyCanonicalizeTypos() {
        assertNull(VehicleFuelCatalog.canonicalSuggestion(VehicleType.VOITURE, "toyota", "coral"))
        assertNull(VehicleFuelCatalog.profile(VehicleType.VOITURE, "toyota", "coral"))
        val s = VehicleFuelCatalog.suggestions(VehicleType.VOITURE, "toyota coral", 3).first()
        assertEquals("Toyota", s.brand); assertEquals("Corolla", s.model)
    }

    @Test fun commonVehiclesAreCovered() {
        fun l(t: VehicleType, b: String, m: String) = VehicleFuelCatalog.profile(t, b, m)?.litersPer100Km
        assertEquals(5.8, l(VehicleType.VOITURE, "Toyota", "Yaris")); assertEquals(8.0, l(VehicleType.VOITURE, "Hyundai", "Tucson"))
        assertEquals(5.3, l(VehicleType.VOITURE, "Kia", "Picanto")); assertEquals(8.0, l(VehicleType.VOITURE, "Nissan", "X-Trail"))
        assertEquals(7.2, l(VehicleType.VOITURE, "Renault", "Duster"))
        assertEquals("Mercedes-Benz Classe C", VehicleFuelCatalog.profile(VehicleType.VOITURE, "Mercedes", "C200")?.canonicalName)
        assertEquals(2.2, l(VehicleType.MOTO, "Bajaj", "Boxer")); assertEquals(2.0, l(VehicleType.MOTO, "TVS", "HLX 125"))
        assertEquals(2.2, l(VehicleType.MOTO, "Haojue", "HJ125")); assertEquals(2.5, l(VehicleType.MOTO, "Apsonic", "AP 150"))
        assertEquals(2.2, l(VehicleType.MOTO, "Dayun", "DY 125")); assertEquals(1.8, l(VehicleType.MOTO, "Honda", "Wave 110"))
        assertEquals(1.8, l(VehicleType.MOTO, "Bajaj", "Boxer BM 100")); assertEquals(2.2, l(VehicleType.MOTO, "TVS", "HLX 150"))
        assertEquals(3.0, l(VehicleType.MOTO, "Bajaj", "Pulsar NS 200")); assertEquals(3.0, l(VehicleType.MOTO, "TVS", "Apache RTR 200"))
        assertNull(VehicleFuelCatalog.profile(VehicleType.VOITURE, "Mazda", "CX-30"))
    }

    @Test fun autocompleteReturnsCanonicalSuggestions() {
        val s = VehicleFuelCatalog.suggestions(VehicleType.MOTO, "boxer 150", 3).first()
        assertEquals("Bajaj", s.brand); assertEquals("Boxer BM 150", s.model)
    }

    @Test fun indicativeReferenceDoesNotPretendFuelTypeWasResolved() {
        val p = UserProfile("Awa", "+22670000000", "voiture", "Toyota", "Corolla", "2024", fuelType = "diesel")
        val r = VehicleFuelCatalog.profile(p)!!
        assertNull(r.fuelType); assertEquals(MetricConfidence.PARTIAL, r.confidence)
    }

    private fun spec(year: Int = 2024) = VerifiedVehicleSpecification(sourceIdentifier = "fueleconomy.gov.vehicle", sourceRecordID = "47343",
        sourceURL = "https://www.fueleconomy.gov/ws/rest/vehicle/47343", retrievedAtMs = 1_800_000_000_000, year = year, make = "Toyota",
        model = "Corolla", variant = "Auto (AV-S10), 4 cyl, 2.0 L, SIDI & PFI", engineDescription = "2.0 L · 4 cyl · SIDI & PFI",
        transmission = "Automatic (AV-S10)", fuelType = "gasoline", cityLitersPer100Km = 235.214583 / 32,
        highwayLitersPer100Km = 235.214583 / 41, combinedLitersPer100Km = 235.214583 / 35)

    @Test fun officialVariantOverridesOnlyWhenEveryIdentityFieldMatches() {
        val s = spec(); assertTrue(s.hasTrustedEvidence)
        val exact = UserProfile("Awa", "+14185550123", "voiture", "Toyota", "Corolla", "2024", fuelType = "gasoline", vehicleSpecification = s)
        val r = VehicleFuelCatalog.profile(exact)!!
        assertEquals(s.combinedLitersPer100Km, r.litersPer100Km, 1e-6)
        assertEquals(s.cityLitersPer100Km, r.cityLitersPer100Km); assertEquals(VehicleFuelType.GASOLINE, r.fuelType)
        assertEquals("fueleconomy.gov.vehicle#47343", r.sourceIdentifier); assertEquals(VehicleFuelReferenceResolution.OFFICIAL_VARIANT, r.referenceResolution)
        assertNull(VehicleFuelCatalog.profile(exact.copy(fuelType = "diesel")))
        val wrongYear = exact.copy(vehicleSpecification = spec(2023))
        assertNull(wrongYear.vehicleSpecification!!.matched(wrongYear))
    }

    @Test fun tamperedSourceUrlIsNotTrusted() {
        assertFalse(spec().copy(sourceURL = "https://evil.example/ws/rest/vehicle/47343").hasTrustedEvidence)
        assertFalse(spec().copy(sourceURL = "http://www.fueleconomy.gov/ws/rest/vehicle/47343").hasTrustedEvidence)
    }

    @Test fun officialCycleSelectedOnlyWithQualifiedDynamicsCoverage() {
        val s = spec()
        val p = VehicleFuelCatalog.profile(UserProfile("Awa", "+14185550123", "voiture", "Toyota", "Corolla", "2024", fuelType = "gasoline", vehicleSpecification = s))!!
        val city = DrivingDynamics(20.0, 0.1, 0, 0, 0.4, 900.0, 10.0)
        val e = VehicleFuelCatalog.estimateConsumption(10.0, p, city, 1000.0)!!
        assertEquals(FuelReferenceApplicationMode.OFFICIAL_CITY, e.referenceApplicationMode)
        assertEquals(s.cityLitersPer100Km, e.appliedReferenceLitersPer100Km, 1e-9)
        val low = VehicleFuelCatalog.estimateConsumption(10.0, p, city, 2000.0)!!
        assertEquals(FuelReferenceApplicationMode.OFFICIAL_COMBINED, low.referenceApplicationMode)
        assertEquals(0.45, low.dynamicsCoverageRatio!!, 1e-9); assertFalse(low.usedDynamics)
    }

    @Test fun bicycleEstimateIsExactZero() {
        val e = VehicleFuelCatalog.estimateConsumption(12.0, VehicleFuelCatalog.profile(VehicleType.VELO, "Trek", "Marlin"))!!
        assertEquals(0.0, e.liters, 0.0); assertEquals(0.0, e.upperBoundLiters, 0.0); assertEquals(0.0, e.uncertaintyRatio, 0.0)
        assertEquals(VehicleFuelReferenceResolution.BICYCLE_ZERO, e.referenceResolution); assertEquals(MetricConfidence.RELIABLE, e.confidence)
    }

    @Test fun currenciesConvertIntoTheirOwnMinorUnits() {
        assertEquals(1063, FuelSettings("XOF", 850.0).costMinorUnits(1.25)); assertEquals(213, FuelSettings("CAD", 1.70).costMinorUnits(1.25))
        assertEquals(125, FuelSettings("USD", 1.00).costMinorUnits(1.25)); assertEquals(225, FuelSettings("EUR", 1.80).costMinorUnits(1.25))
    }

    @Test fun defaultPriceIsExplicitlyUnverified() {
        val s = FuelSettings.defaults(java.util.Locale.CANADA_FRENCH)
        assertEquals("CAD", s.currency); assertEquals(FuelPriceSource.UNVERIFIED_DEFAULT, s.priceSource)
        assertFalse(s.canSnapshotCost); assertNull(s.costMinorUnits(1.25))
    }

    @Test fun priceMustBeDatedAndRecentToSnapshotCost() {
        val now = 1_800_000_000_000L; val day = 86_400_000L
        assertFalse(FuelSettings("CAD", 1.70).canSnapshotCost(now))
        assertTrue(FuelSettings("CAD", 1.70, capturedAtMs = now - 29 * day).canSnapshotCost(now))
        assertFalse(FuelSettings("CAD", 1.70, capturedAtMs = now - 31 * day).canSnapshotCost(now))
    }

    @Test fun recentOfficialPublicPriceCanSnapshotCost() {
        val at = 1_800_000_000_000L; val day = 86_400_000L
        val s = FuelSettings("CAD", 1.55, FuelPriceSource.OFFICIAL_PUBLIC_DATA.storage, at, "gasoline",
            OfficialFuelPriceEvidenceContract.ONTARIO_ID, OfficialFuelPriceEvidenceContract.ONTARIO_URL, "Toronto")
        assertTrue(s.canSnapshotCost(at + 7 * day)); assertFalse(s.canSnapshotCost(at + 15 * day))
        assertEquals(1550, s.costMinorUnits(10.0))
        assertFalse(s.copy(sourceURL = "https://example.com/x.csv").canSnapshotCost)
    }

    @Test fun electricVehicleDoesNotInventLiquidFuel() {
        assertNull(VehicleFuelCatalog.profile(UserProfile("Awa", "+22670000000", "voiture", "Toyota", "Corolla", "2024", fuelType = "electric")))
    }
}
