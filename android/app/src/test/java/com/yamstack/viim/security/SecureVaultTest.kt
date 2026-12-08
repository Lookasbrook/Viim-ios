package com.yamstack.viim.security

import com.yamstack.viim.domain.EmergencyContact
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SecureVaultTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun encryptedRecordsRoundTripAndTamperingFails() {
        val vault = SecureVault.forTesting(temp.root, SecretKeySpec(ByteArray(32) { it.toByte() }, "AES"))
        val profile = MedicalProfile("O+", "allergy", "", "", "")
        val contact = EmergencyContact("Awa", "+22670123456")
        vault.saveMedical(profile); vault.saveContacts(listOf(contact))
        assertEquals(profile, vault.loadMedical()); assertEquals(listOf(contact), vault.loadContacts())
        val file = temp.root.resolve("viim-medical.v1")
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("allergy"))
        val bytes = file.readBytes(); bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte(); file.writeBytes(bytes)
        assertThrows(Exception::class.java) { vault.loadMedical() }
        vault.deleteMedical(); assertNull(vault.loadMedical())
    }

    // Regression: ISSUE-003 — un coffre sans contact affichait « Contacts indisponibles » au lieu de « À configurer »
    // Found by /qa on 2026-12-08
    // Report: ~/.gstack/projects/Lookasbrook-Viim-ios/qa-reports/run-20261208T040941Z/qa-report-viim-android-2026-12-08.md
    @Test fun vaultWithoutSavedContactsReportsEmptyListNotUnavailable() {
        val vault = SecureVault.forTesting(temp.root, SecretKeySpec(ByteArray(32) { it.toByte() }, "AES"))
        assertEquals(emptyList<EmergencyContact>(), vault.loadContacts())
        val snapshot = com.yamstack.viim.safety.ProtectionReadinessSnapshot.evaluate(
            com.yamstack.viim.safety.LocationReadiness.READY, true, true, vault.loadContacts(), true)
        assertEquals(com.yamstack.viim.safety.ManualAlertProtection.NotConfigured, snapshot.manualAlerts)
    }
}
