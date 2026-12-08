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
}
