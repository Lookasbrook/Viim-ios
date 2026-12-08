package com.yamstack.viim.network

import com.yamstack.viim.domain.EmergencyContact
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class BackendAPIClientTests {
    private val contact = EmergencyContact("Contact", "+22670000000")
    private fun client(block: (Request) -> Pair<Int, String>): BackendAPIClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val (code, body) = block(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("test")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        return BackendAPIClient(http)
    }
    @Test fun invalidContactResponseKeepsErrorCode() = runBlocking {
        val api = client { request -> assertEquals("https://api.burktech-ia.com/v1/alerts/test", request.url.toString()); 422 to "{\"error\":\"invalid_contact\"}" }
        val error = assertThrows(BackendAPIException.ApiStatus::class.java) { runBlocking { api.sendAlertTest(contact, "Guy", true) } }
        assertEquals(422, error.status); assertEquals("invalid_contact", error.code)
    }
    @Test fun providerUnavailableResponseKeepsErrorCode() = runBlocking {
        val api = client { 503 to "{\"error\":\"newagent_unavailable\"}" }
        val error = assertThrows(BackendAPIException.ApiStatus::class.java) { runBlocking { api.sendAlertTest(contact, "Guy", true) } }
        assertEquals(503, error.status); assertEquals("newagent_unavailable", error.code)
    }
    @Test fun offlineTransportMapsToNetworkError() = runBlocking {
        val api = client { throw IOException("offline") }
        assertThrows(BackendAPIException.Network::class.java) { runBlocking { api.sendAlertTest(contact, "Guy", true) } }
        Unit
    }
    @Test fun consentIsRequiredAndExplicitlyIncluded() = runBlocking {
        var called = false
        val api = client { request ->
            called = true
            val buffer = Buffer(); request.body!!.writeTo(buffer)
            assertTrue(buffer.readUtf8().contains("\"contactsConsent\":true"))
            200 to "{\"status\":\"sent\",\"alertId\":\"id\",\"providerMessageId\":\"provider\"}"
        }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.sendAlertTest(contact, "Guy", false) } }
        assertFalse(called)
        assertEquals(AlertDispatchReceipt("id", "provider"), api.sendAlertTest(contact, "Guy", true))
    }
    @Test fun responseWithoutProviderProofIsNotSuccess() = runBlocking {
        val api = client { 200 to "{\"status\":\"sent\",\"alertId\":\"id\"}" }
        assertThrows(BackendAPIException.InvalidResponse::class.java) { runBlocking { api.sendAlertTest(contact, null, true) } }
        Unit
    }
}
