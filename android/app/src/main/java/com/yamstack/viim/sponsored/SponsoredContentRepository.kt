package com.yamstack.viim.sponsored

import android.content.SharedPreferences
import com.yamstack.viim.BuildConfig
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.ui.prevention.PreventionRegion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

@Serializable
data class SponsoredAd(
    val id: String,
    val title: String,
    val body: String,
    @SerialName("cta_label") val ctaLabel: String = "Découvrir",
    @SerialName("cta_url") val ctaUrl: String = "",
    @SerialName("partner_name") val partnerName: String = "",
    val placements: List<String> = emptyList(),
    val regions: List<String> = listOf("ALL"),
    val vehicles: List<String> = listOf("ALL")
)

@Serializable
data class SponsoredConfigPayload(
    val enabled: Boolean = true,
    val ads: List<SponsoredAd> = emptyList(),
    val sponsored: SponsoredSectionPayload? = null
)

@Serializable
data class SponsoredSectionPayload(
    val enabled: Boolean = true,
    val ads: List<SponsoredAd> = emptyList()
)

data class SponsoredConfig(
    val remoteEnabled: Boolean = false,
    val ads: List<SponsoredAd> = emptyList(),
    val version: Long = 0L
)

/**
 * Dépôt des « Bons plans partenaires » :
 * - Lit `GET https://api.burktech-ia.com/v1/app-config` avec cache de 12 h.
 * - Respecte le kill-switch distant (`enabled == false`), l'interrupteur utilisateur
 *   et le masquage local de 30 jours par identifiant.
 */
class SponsoredContentRepository(
    private val prefs: SharedPreferences? = null,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build(),
    private val configUrl: String = "${BuildConfig.BASE_URL.trimEnd('/')}/app-config",
    private val now: () -> Long = System::currentTimeMillis
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val _isUserEnabled = MutableStateFlow(prefs?.getBoolean(PREF_USER_ENABLED, true) ?: true)
    val isUserEnabled: StateFlow<Boolean> = _isUserEnabled.asStateFlow()

    private val _config = MutableStateFlow(loadCachedConfig())
    val config: StateFlow<SponsoredConfig> = _config.asStateFlow()

    fun setUserEnabled(enabled: Boolean) {
        _isUserEnabled.value = enabled
        prefs?.edit()?.putBoolean(PREF_USER_ENABLED, enabled)?.apply()
        bumpVersion()
    }

    fun hideFor30Days(adId: String) {
        if (adId.isBlank()) return
        val until = now() + HIDE_DURATION_MS
        prefs?.edit()?.putLong("$PREF_HIDDEN_PREFIX$adId", until)?.apply()
        bumpVersion()
    }

    fun isHidden(adId: String, nowMs: Long = now()): Boolean {
        val until = prefs?.getLong("$PREF_HIDDEN_PREFIX$adId", 0L) ?: 0L
        return until > nowMs
    }

    suspend fun refreshIfNeeded(force: Boolean = false) {
        val nowMs = now()
        val cachedAt = prefs?.getLong(PREF_CACHED_AT_MS, 0L) ?: 0L
        if (!force && cachedAt > 0L && (nowMs - cachedAt) in 0L until CACHE_TTL_MS) {
            return
        }
        val raw = withContext(Dispatchers.IO) { fetchBody() } ?: return
        applyRawJson(raw, nowMs)
    }

    internal fun applyRawJson(rawJson: String, nowMs: Long = now()): Boolean {
        val parsed = parsePayload(rawJson) ?: return false
        prefs?.edit()
            ?.putString(PREF_CACHED_JSON, rawJson)
            ?.putLong(PREF_CACHED_AT_MS, nowMs)
            ?.apply()
        _config.value = parsed.copy(version = _config.value.version + 1L)
        return true
    }

    fun adForPlacement(
        placement: String,
        region: PreventionRegion,
        vehicle: VehicleType = VehicleType.VOITURE,
        nowMs: Long = now()
    ): SponsoredAd? {
        if (!_isUserEnabled.value) return null
        val current = _config.value
        if (!current.remoteEnabled) return null
        val country = when (region) {
            PreventionRegion.BURKINA -> "BF"
            PreventionRegion.CANADA -> "CA"
            else -> null
        }
        return current.ads.firstOrNull { ad ->
            ad.id.isNotBlank() &&
                ad.title.isNotBlank() &&
                ad.ctaUrl.startsWith("https://") &&
                !isHidden(ad.id, nowMs) &&
                (ad.placements.isEmpty() || placement in ad.placements) &&
                matchesRegion(ad.regions, country) &&
                (ad.vehicles.isEmpty() || "ALL" in ad.vehicles || vehicle.storageValue in ad.vehicles)
        }
    }

    private fun matchesRegion(regions: List<String>, country: String?): Boolean {
        if (regions.isEmpty() || "ALL" in regions) return true
        return country != null && country in regions
    }

    private fun bumpVersion() {
        _config.value = _config.value.copy(version = _config.value.version + 1L)
    }

    private fun loadCachedConfig(): SponsoredConfig {
        val raw = prefs?.getString(PREF_CACHED_JSON, null) ?: return SponsoredConfig()
        return parsePayload(raw) ?: SponsoredConfig()
    }

    private fun parsePayload(rawJson: String): SponsoredConfig? = runCatching {
        val payload = json.decodeFromString(SponsoredConfigPayload.serializer(), rawJson)
        val section = payload.sponsored
        val enabled = payload.enabled && (section?.enabled ?: true)
        val ads = if (section != null && section.ads.isNotEmpty()) section.ads else payload.ads
        SponsoredConfig(remoteEnabled = enabled, ads = ads)
    }.getOrNull()

    private fun fetchBody(): String? = runCatching {
        val req = Request.Builder().url(configUrl).get().header("Accept", "application/json").build()
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            val body = res.body ?: return null
            val src = body.source()
            src.request(MAX_BODY_BYTES + 1L)
            if (src.buffer.size > MAX_BODY_BYTES) return null
            src.buffer.readUtf8()
        }
    }.getOrNull()

    companion object {
        const val PREF_USER_ENABLED = "viim.sponsored.userEnabled"
        private const val PREF_CACHED_JSON = "viim.sponsored.cachedJson"
        private const val PREF_CACHED_AT_MS = "viim.sponsored.cachedAtMs"
        private const val PREF_HIDDEN_PREFIX = "viim.sponsored.hiddenUntil."
        private const val CACHE_TTL_MS = 12L * 3600_000L
        private const val HIDE_DURATION_MS = 30L * 24L * 3600_000L
        private const val MAX_BODY_BYTES = 256_000
    }
}
