package com.yamstack.viim.network

import com.yamstack.viim.BuildConfig
import com.yamstack.viim.domain.BurkinaPhoneNumber
import com.yamstack.viim.domain.EmergencyContact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

sealed class BackendAPIException(message: String) : Exception(message) {
    class ApiStatus(val status: Int, val code: String?) : BackendAPIException("API status $status")
    class Network(cause: IOException) : BackendAPIException("Network error") { init { initCause(cause) } }
    class InvalidResponse : BackendAPIException("Invalid API response")
}

@Serializable private data class ContactPayload(val name: String, val phoneNumber: String)
@Serializable private data class LocationPayload(val latitude: Double, val longitude: Double, val accuracyMeters: Double)
@Serializable private data class AlertTestPayload(val driverName: String?, val contact: ContactPayload, val contactsConsent: Boolean)
@Serializable private data class LocationSharePayload(val driverName: String?, val contact: ContactPayload, val location: LocationPayload, val contactsConsent: Boolean)
@Serializable private data class ErrorPayload(val error: String? = null)
@Serializable private data class DispatchPayload(val status: String? = null, val alertId: String? = null, val providerMessageId: String? = null)
data class AlertDispatchReceipt(val alertId: String, val providerMessageId: String)
data class AlertLocation(val latitude: Double, val longitude: Double, val accuracyMeters: Double)

/** Manual actions only. A sent receipt is not proof that a contact received the message. */
class BackendAPIClient(client: OkHttpClient = OkHttpClient()) {
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val json = Json { ignoreUnknownKeys = true }
    suspend fun sendAlertTest(contact: EmergencyContact, driverName: String?, contactsConsent: Boolean): AlertDispatchReceipt {
        require(contactsConsent) { "Contacts consent is required" }
        val normalized = BurkinaPhoneNumber.normalizedContact(contact) ?: throw IllegalArgumentException("Invalid contact")
        return post("alerts/test", json.encodeToString(AlertTestPayload(driverName, ContactPayload(normalized.name, normalized.phoneNumber), true)))
    }
    suspend fun shareLocation(contact: EmergencyContact, driverName: String?, location: AlertLocation, contactsConsent: Boolean): AlertDispatchReceipt {
        require(contactsConsent) { "Contacts consent is required" }
        require(location.latitude.isFinite() && location.latitude in -90.0..90.0 && location.longitude.isFinite() && location.longitude in -180.0..180.0 && location.accuracyMeters.isFinite() && location.accuracyMeters >= 0)
        val normalized = BurkinaPhoneNumber.normalizedContact(contact) ?: throw IllegalArgumentException("Invalid contact")
        val payload = LocationSharePayload(driverName, ContactPayload(normalized.name, normalized.phoneNumber), LocationPayload(location.latitude, location.longitude, location.accuracyMeters), true)
        return post("alerts/location-share", json.encodeToString(payload))
    }
    private suspend fun post(path: String, body: String): AlertDispatchReceipt = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(BuildConfig.BASE_URL + path).post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        try {
            client.newCall(request).execute().use { response ->
                val source = response.body?.source() ?: throw BackendAPIException.InvalidResponse()
                source.request(128_001)
                val data = source.readByteArray(minOf(source.buffer.size, 128_001L))
                if (data.size > 128_000 || !source.exhausted()) throw BackendAPIException.InvalidResponse()
                val text = data.toString(Charsets.UTF_8)
                if (!response.isSuccessful) {
                    val code = runCatching { json.decodeFromString<ErrorPayload>(text).error }.getOrNull()
                    throw BackendAPIException.ApiStatus(response.code, code)
                }
                val result = runCatching { json.decodeFromString<DispatchPayload>(text) }.getOrNull() ?: throw BackendAPIException.InvalidResponse()
                val alertId = result.alertId?.takeIf { it.isNotBlank() } ?: throw BackendAPIException.InvalidResponse()
                val providerId = result.providerMessageId?.takeIf { it.isNotBlank() } ?: throw BackendAPIException.InvalidResponse()
                if (result.status != "sent") throw BackendAPIException.InvalidResponse()
                AlertDispatchReceipt(alertId, providerId)
            }
        } catch (e: IOException) { throw BackendAPIException.Network(e) }
    }
}
