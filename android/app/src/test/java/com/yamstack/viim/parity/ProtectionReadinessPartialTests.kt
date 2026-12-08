package com.yamstack.viim.parity

import com.yamstack.viim.domain.EmergencyContact
import com.yamstack.viim.safety.*
import org.junit.Assert.*
import org.junit.Test

class ProtectionReadinessPartialTests {
    @Test fun foregroundOnlyIsNeverReady() {
        val s = ProtectionReadinessSnapshot.evaluate(LocationReadiness.FOREGROUND_ONLY, true, true, emptyList(), true)
        assertEquals(TripCollectionProtection.ConfigurationRequired(LocationReadiness.FOREGROUND_ONLY), s.tripCollection)
        assertEquals(CollisionProtection.UNAVAILABLE, s.automaticCollision)
        assertEquals(ManualAlertProtection.NotConfigured, s.manualAlerts)
        assertEquals(ProtectionNetwork.ONLINE, s.network)
    }
    @Test fun distinguishesStandbyAndCollecting() {
        val standby = ProtectionReadinessSnapshot.evaluate(LocationReadiness.READY, false, true, emptyList(), false)
        val collecting = ProtectionReadinessSnapshot.evaluate(LocationReadiness.READY, true, true, emptyList(), false)
        assertEquals(TripCollectionProtection.Standby, standby.tripCollection)
        assertEquals(TripCollectionProtection.Collecting, collecting.tripCollection)
        assertEquals(ProtectionNetwork.OFFLINE, standby.network)
    }
    @Test fun configuredContactIsNeverProofOfDelivery() {
        val s = ProtectionReadinessSnapshot.evaluate(LocationReadiness.READY, false, true, listOf(EmergencyContact("Awa", "+22670000000")), true)
        assertEquals(ManualAlertProtection.ConfiguredUnverified(1), s.manualAlerts)
    }
    @Test fun invalidContactRequiresCorrection() {
        val s = ProtectionReadinessSnapshot.evaluate(LocationReadiness.READY, false, true, listOf(EmergencyContact("Awa", "+22670000000"), EmergencyContact("Numero casse", "1234")), true)
        assertEquals(ManualAlertProtection.NeedsCorrection(1, 1), s.manualAlerts)
    }
    @Test fun contactStoreFailureIsNotAnEmptyConfiguration() {
        val s = ProtectionReadinessSnapshot.evaluate(LocationReadiness.READY, false, true, null, true)
        assertEquals(ManualAlertProtection.Unavailable, s.manualAlerts)
    }
}
