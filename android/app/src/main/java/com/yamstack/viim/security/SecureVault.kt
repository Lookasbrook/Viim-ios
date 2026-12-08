package com.yamstack.viim.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.yamstack.viim.domain.EmergencyContact
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class MedicalProfile(val bloodType: String, val allergies: String, val conditions: String, val medications: String, val cnib: String) {
    val hasContent: Boolean get() = listOf(bloodType, allergies, conditions, medications, cnib).any { it.isNotBlank() }
}

/** Keystore keys never leave Android Keystore. Storage is authenticated and excluded from backup. */
class SecureVault private constructor(private val directory: File, private val keyProvider: (Boolean) -> SecretKey) {
    companion object {
        private const val KEY_ALIAS = "viim.secure.v1"
        /** Miroir de `SecureEmergencyContactStore.maximumContacts`. */
        const val MAXIMUM_CONTACTS = 4
        fun create(context: Context): SecureVault = SecureVault(context.noBackupFilesDir) { hasExistingData ->
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) existing else {
                check(!hasExistingData) { "Secure storage key is unavailable" }
                KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                    init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256).build())
                }.generateKey()
            }
        }
        internal fun forTesting(directory: File, key: SecretKey) = SecureVault(directory) { key }
    }
    @Synchronized fun saveMedical(profile: MedicalProfile) {
        write("medical", JSONObject().put("bloodType", profile.bloodType).put("allergies", profile.allergies)
            .put("conditions", profile.conditions).put("medications", profile.medications).put("cnib", profile.cnib).toString())
    }
    @Synchronized fun loadMedical(): MedicalProfile? = read("medical")?.let {
        val data = JSONObject(it)
        MedicalProfile(data.getString("bloodType"), data.getString("allergies"), data.getString("conditions"), data.getString("medications"), data.getString("cnib"))
    }
    @Synchronized fun deleteMedical() = AtomicFile(file("medical")).delete()
    @Synchronized fun saveContacts(contacts: List<EmergencyContact>) {
        require(contacts.size <= MAXIMUM_CONTACTS)
        val data = JSONArray()
        contacts.forEach { data.put(JSONObject().put("name", it.name).put("phoneNumber", it.phoneNumber)) }
        write("contacts", data.toString())
    }
    /** Liste vide si aucun contact n'a jamais été enregistré ; une lecture illisible lève une exception (état « indisponible »). */
    @Synchronized fun loadContacts(): List<EmergencyContact> = read("contacts")?.let {
        val data = JSONArray(it)
        List(data.length()) { index -> data.getJSONObject(index).let { item -> EmergencyContact(item.getString("name"), item.getString("phoneNumber")) } }
    } ?: emptyList()
    private fun file(name: String) = File(directory, "viim-$name.v1")
    private fun hasRecord(name: String): Boolean =
        file(name).exists() || File(file(name).path + ".bak").exists() || File(file(name).path + ".new").exists()
    private fun hasStoredData() = hasRecord("medical") || hasRecord("contacts")
    private fun write(name: String, plaintext: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider(hasStoredData()))
        cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
        require(cipher.iv.size == 12) { "Unexpected secure storage nonce size" }
        val plainBytes = plaintext.toByteArray(Charsets.UTF_8)
        require(plainBytes.size <= 65_508) { "Secure storage record too large" }
        val bytes = cipher.iv + cipher.doFinal(plainBytes)
        val atomic = AtomicFile(file(name)); val stream = atomic.startWrite()
        try { stream.write(bytes); atomic.finishWrite(stream) } catch (e: Exception) { atomic.failWrite(stream); throw e }
    }
    private fun read(name: String): String? {
        val target = file(name)
        if (!hasRecord(name)) return null
        val buffer = ByteArray(65_537)
        val count = AtomicFile(target).openRead().use { stream ->
            var total = 0
            while (total < buffer.size) {
                val read = stream.read(buffer, total, buffer.size - total)
                if (read < 0) break
                if (read == 0) continue
                total += read
            }
            total
        }
        require(count in 28..65_536) { "Invalid secure storage record" }
        val bytes = buffer.copyOf(count)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(true), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
    }
}
