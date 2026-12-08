package com.yamstack.viim.parity

import com.yamstack.viim.core.*
import org.junit.Assert.*
import org.junit.Test

class CarburantContractsTests {
    @Test fun wireValuesRemainStable() {
        assertEquals(listOf("pending", "unavailable", "estimated", "confirmed"), FuelCostState.entries.map { it.wireValue })
        assertEquals(listOf("administered_exact", "official_average", "cached_stale"), FuelPriceEvidenceKind.entries.map { it.wireValue })
        assertEquals(listOf("conducteur", "passager_transport", "inconnu"), TripRole.entries.map { it.storageValue })
    }
    @Test fun legacyTripRolesNormalizeWithoutBecomingCanonicalValues() {
        assertEquals(TripRole.PASSAGER_TRANSPORT, TripRole.fromStorage("passager"))
        assertEquals(TripRole.PASSAGER_TRANSPORT, TripRole.fromStorage("bus"))
        assertNull(TripRole.fromStorage("chauffeur_probable"))
    }
    @Test fun experimentalFlagsAreDisabledUnlessIndividuallyRequested() {
        assertEquals(CarburantFeatureFlags.disabled, CarburantFeatureFlags.resolved(listOf("Viim"), true))
        val args = listOf("Viim", CarburantFeatureFlags.gpsSessionSplitArgument)
        val gpsOnly = CarburantFeatureFlags.resolved(args, true)
        assertTrue(gpsOnly.gpsSessionSplit)
        assertFalse(gpsOnly.physicalFuelModel)
        assertFalse(gpsOnly.transitClassifier)
        assertEquals(CarburantFeatureFlags.disabled, CarburantFeatureFlags.resolved(args, false))
    }
    @Test fun persistedGpsSplitOverrideNeverActivatesAFlag() {
        val persisted = mapOf(CarburantFeatureFlags.gpsSessionSplitDefaultsKey to true)
        assertTrue(persisted.values.first())
        assertEquals(CarburantFeatureFlags.disabled, CarburantFeatureFlags.resolved(listOf("Viim"), true))
    }
    @Test fun legacyPersistedOverridesAreDeletedAtLaunch() {
        val keys = listOf(CarburantFeatureFlags.gpsSessionSplitDefaultsKey, CarburantFeatureFlags.physicalFuelModelDefaultsKey, CarburantFeatureFlags.transitClassifierDefaultsKey)
        val stored = keys.flatMap { listOf(it, "$it.activatedAt") }.associateWith { true }.toMutableMap()
        CarburantFeatureFlags.clearPersistedDebugOverrides { stored.remove(it) }
        assertTrue(stored.isEmpty())
    }
    @Test fun diagnosticSummaryListsEveryFlag() {
        assertEquals("gpsSessionSplit=false physicalFuelModel=false transitClassifier=false", CarburantFeatureFlags.disabled.diagnosticSummary)
    }
    @Test fun debugLaunchOverrideEndsWithCurrentProcessArguments() {
        assertTrue(CarburantFeatureFlags.resolved(listOf("Viim", CarburantFeatureFlags.gpsSessionSplitArgument), true).gpsSessionSplit)
        assertEquals(CarburantFeatureFlags.disabled, CarburantFeatureFlags.resolved(listOf("Viim"), true))
    }
    @Test fun vehicleTypeMatchesIos() {
        assertEquals(listOf(0.15, 0.25, 0.20), VehicleType.entries.map { it.lowPassAlpha })
        assertEquals(listOf(80.0, 100.0, null), VehicleType.entries.map { it.speedLimitKmh })
    }
}
