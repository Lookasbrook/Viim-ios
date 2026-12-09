package com.yamstack.viim.network

import com.yamstack.viim.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@Serializable
data class WeatherSnapshot(
    val observedAtMs: Long,
    val tempC: Double,
    val feelsLikeC: Double,
    val precipMmH: Double,
    val precipProb1h: Int,
    val snowCmH: Double,
    val thunder: Boolean,
    val visibilityM: Double? = null,
    val dustUgM3: Double? = null,
    val windKmh: Double,
    val gustKmh: Double,
    val isDaylight: Boolean,
    val weatherCode: Int = 0
)

/**
 * Client météo avec arrondissement de confidentialité à 0,05° (~5 km) et cache mémoire 30 min.
 * Interroge d'abord le proxy backend `/v1/weather/current` puis bascule sur Open-Meteo HTTPS.
 * Ne lève jamais d'exception vers l'UI en cas de mode hors ligne.
 */
class WeatherClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        // Jamais de redirection : une requête qui contient des coordonnées ne doit pas changer d'hôte.
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    private val backendBaseUrl: String = BuildConfig.BASE_URL,
    private val now: () -> Long = System::currentTimeMillis
) {
    private data class CacheEntry(val snapshot: WeatherSnapshot, val fetchedAtMs: Long)

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchCurrent(latitude: Double, longitude: Double): WeatherSnapshot? {
        if (!latitude.isFinite() || !longitude.isFinite() ||
            latitude !in -90.0..90.0 || longitude !in -180.0..180.0
        ) return null

        val rLat = roundCoord(latitude)
        val rLon = roundCoord(longitude)
        val key = String.format(Locale.US, "%.2f_%.2f", rLat, rLon)
        val currentMs = now()

        cache[key]?.let { entry ->
            if (currentMs - entry.fetchedAtMs in 0L until CACHE_TTL_MS) {
                return entry.snapshot
            }
        }

        val snapshot = withContext(Dispatchers.IO) {
            fetchFromBackend(rLat, rLon, currentMs) ?: fetchFromOpenMeteo(rLat, rLon, currentMs)
        } ?: return null

        cache[key] = CacheEntry(snapshot, currentMs)
        return snapshot
    }

    private fun fetchFromBackend(lat: Double, lon: Double, fallbackMs: Long): WeatherSnapshot? = runCatching {
        val latStr = String.format(Locale.US, "%.2f", lat)
        val lonStr = String.format(Locale.US, "%.2f", lon)
        val url = "${backendBaseUrl.trimEnd('/')}/weather/current?lat=$latStr&lon=$lonStr"
        val body = getBody(url) ?: return null
        val obj = json.parseToJsonElement(body).jsonObject

        // Supporte le format normalisé direct ou un enveloppement `{ "weather": ... }`
        val w = obj["weather"]?.jsonObject ?: obj
        val tempC = w["tempC"]?.jsonPrimitive?.doubleOrNull ?: return null
        val precipMmH = w["precipMmH"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val precipProbRaw = w["precipProb1h"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val precipProb1h = if (precipProbRaw in 0.0..1.0 && precipProbRaw > 0.0 && precipProbRaw <= 1.0) {
            (precipProbRaw * 100.0).roundToInt()
        } else {
            precipProbRaw.roundToInt().coerceIn(0, 100)
        }
        val feelsLikeC = w["feelsLikeC"]?.jsonPrimitive?.doubleOrNull ?: tempC
        val snowCmH = w["snowCmH"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val thunder = w["thunder"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
        val visibilityM = w["visibilityM"]?.jsonPrimitive?.doubleOrNull
        val dustUgM3 = w["dustUgM3"]?.jsonPrimitive?.doubleOrNull
            ?: w["dustAOD"]?.jsonPrimitive?.doubleOrNull?.let { it * 150.0 }
        val windKmh = w["windKmh"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val gustKmh = w["gustKmh"]?.jsonPrimitive?.doubleOrNull ?: windKmh
        val isDaylight = w["isDaylight"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: true
        val weatherCode = w["weatherCode"]?.jsonPrimitive?.intOrNull ?: 0
        val observedAtMs = w["observedAtMs"]?.jsonPrimitive?.content?.toLongOrNull() ?: fallbackMs

        WeatherSnapshot(
            observedAtMs = observedAtMs,
            tempC = tempC,
            feelsLikeC = feelsLikeC,
            precipMmH = precipMmH,
            precipProb1h = precipProb1h,
            snowCmH = snowCmH,
            thunder = thunder,
            visibilityM = visibilityM,
            dustUgM3 = dustUgM3,
            windKmh = windKmh,
            gustKmh = gustKmh,
            isDaylight = isDaylight,
            weatherCode = weatherCode
        )
    }.getOrNull()

    private fun fetchFromOpenMeteo(lat: Double, lon: Double, fallbackMs: Long): WeatherSnapshot? = runCatching {
        val latStr = String.format(Locale.US, "%.2f", lat)
        val lonStr = String.format(Locale.US, "%.2f", lon)
        val forecastUrl = "https://api.open-meteo.com/v1/forecast?latitude=$latStr&longitude=$lonStr" +
            "&current=temperature_2m,apparent_temperature,precipitation,rain,snowfall,weather_code," +
            "wind_speed_10m,wind_gusts_10m,visibility,is_day&hourly=precipitation_probability&forecast_days=1&timezone=auto"
        val body = getBody(forecastUrl) ?: return null
        val root = json.parseToJsonElement(body).jsonObject
        val cur = root["current"]?.jsonObject ?: return null

        val tempC = cur["temperature_2m"]?.jsonPrimitive?.doubleOrNull ?: return null
        val feelsLikeC = cur["apparent_temperature"]?.jsonPrimitive?.doubleOrNull ?: tempC
        val precipMmH = cur["precipitation"]?.jsonPrimitive?.doubleOrNull
            ?: cur["rain"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val snowCmH = cur["snowfall"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val weatherCode = cur["weather_code"]?.jsonPrimitive?.intOrNull ?: 0
        val windKmh = cur["wind_speed_10m"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val gustKmh = cur["wind_gusts_10m"]?.jsonPrimitive?.doubleOrNull ?: windKmh
        val visibilityM = cur["visibility"]?.jsonPrimitive?.doubleOrNull
        val isDaylight = (cur["is_day"]?.jsonPrimitive?.intOrNull ?: 1) == 1
        val thunder = weatherCode in THUNDER_WEATHER_CODES

        val curTimeStr = cur["time"]?.jsonPrimitive?.content
        val precipProb1h = runCatching {
            val hourly = root["hourly"]?.jsonObject ?: return@runCatching 0
            val probs = hourly["precipitation_probability"]?.jsonArray ?: return@runCatching 0
            if (probs.isEmpty()) return@runCatching 0
            val times = hourly["time"]?.jsonArray
            val matchedIndex = if (curTimeStr != null && times != null && times.isNotEmpty()) {
                val hourPrefix = curTimeStr.take(13) // "YYYY-MM-DDTHH"
                times.indexOfFirst { it.jsonPrimitive.content.startsWith(hourPrefix) }
                    .takeIf { it >= 0 }
                    ?: curTimeStr.substringAfter('T').substringBefore(':').toIntOrNull()?.coerceIn(0, probs.lastIndex)
                    ?: 0
            } else {
                curTimeStr?.substringAfter('T')?.substringBefore(':')?.toIntOrNull()?.coerceIn(0, probs.lastIndex) ?: 0
            }
            val p0 = probs.getOrNull(matchedIndex)?.jsonPrimitive?.intOrNull ?: 0
            val p1 = probs.getOrNull((matchedIndex + 1).coerceAtMost(probs.lastIndex))?.jsonPrimitive?.intOrNull ?: p0
            maxOf(p0, p1).coerceIn(0, 100)
        }.getOrDefault(0)

        val dustUgM3 = if (lat < 20.0) fetchOpenMeteoDust(latStr, lonStr) else null

        val observedAtMs = runCatching {
            val iso = cur["time"]?.jsonPrimitive?.content ?: return@runCatching fallbackMs
            val offsetSec = root["utc_offset_seconds"]?.jsonPrimitive?.intOrNull ?: 0
            ZonedDateTime.parse("$iso:00Z").toInstant().toEpochMilli() - offsetSec * 1000L
        }.getOrDefault(fallbackMs)

        WeatherSnapshot(
            observedAtMs = observedAtMs,
            tempC = tempC,
            feelsLikeC = feelsLikeC,
            precipMmH = precipMmH,
            precipProb1h = precipProb1h,
            snowCmH = snowCmH,
            thunder = thunder,
            visibilityM = visibilityM,
            dustUgM3 = dustUgM3,
            windKmh = windKmh,
            gustKmh = gustKmh,
            isDaylight = isDaylight,
            weatherCode = weatherCode
        )
    }.getOrNull()

    private fun fetchOpenMeteoDust(latStr: String, lonStr: String): Double? = runCatching {
        val aqUrl = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$latStr&longitude=$lonStr&current=dust"
        val body = getBody(aqUrl) ?: return null
        val root = json.parseToJsonElement(body).jsonObject
        root["current"]?.jsonObject?.get("dust")?.jsonPrimitive?.doubleOrNull
    }.getOrNull()

    private fun getBody(url: String): String? = runCatching {
        val request = Request.Builder().url(url).get().header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            val source = body.source()
            source.request(MAX_BODY_BYTES + 1L)
            if (source.buffer.size > MAX_BODY_BYTES) return null
            source.buffer.readUtf8()
        }
    }.getOrNull()

    companion object {
        private const val CACHE_TTL_MS = 30L * 60_000L
        private const val MAX_BODY_BYTES = 256_000
        private val THUNDER_WEATHER_CODES = setOf(95, 96, 99)

        fun roundCoord(value: Double): Double = (value / 0.05).roundToInt() * 0.05
    }
}
