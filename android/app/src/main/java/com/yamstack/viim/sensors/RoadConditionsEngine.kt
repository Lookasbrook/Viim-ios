package com.yamstack.viim.sensors

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.yamstack.viim.R
import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.network.WeatherClient
import com.yamstack.viim.network.WeatherSnapshot
import com.yamstack.viim.ui.prevention.PreventionRegion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

@Serializable
data class RuleCondition(
    val thunder: Boolean? = null,
    @SerialName("temp_max_c") val tempMaxC: Double? = null,
    @SerialName("temp_min_c") val tempMinC: Double? = null,
    @SerialName("feels_like_max_c") val feelsLikeMaxC: Double? = null,
    @SerialName("precip_or_snow_gt") val precipOrSnowGt: Double? = null,
    @SerialName("precip_min_mm_h") val precipMinMmH: Double? = null,
    @SerialName("precip_prob_1h_min") val precipProb1hMin: Int? = null,
    @SerialName("or_precip_prob_1h_min") val orPrecipProb1hMin: Int? = null,
    @SerialName("snow_min_cm_h") val snowMinCmH: Double? = null,
    @SerialName("dust_min_ug_m3") val dustMinUgM3: Double? = null,
    @SerialName("or_visibility_max_m") val orVisibilityMaxM: Double? = null,
    @SerialName("visibility_max_m") val visibilityMaxM: Double? = null,
    @SerialName("gust_min_kmh") val gustMinKmh: Double? = null,
    @SerialName("or_wind_min_kmh") val orWindMinKmh: Double? = null,
    @SerialName("is_daylight") val isDaylight: Boolean? = null
)

@Serializable
data class RoadConditionRule(
    val id: String,
    val priority: Int,
    val regions: List<String>,
    val severity: String,
    @SerialName("title_fr") val titleFr: String,
    val condition: RuleCondition,
    @SerialName("moto_advice_fr") val motoAdviceFr: String,
    @SerialName("car_advice_fr") val carAdviceFr: String,
    @SerialName("voice_moto_fr") val voiceMotoFr: String,
    @SerialName("voice_car_fr") val voiceCarFr: String,
    @SerialName("metric_label_template_fr") val metricLabelTemplateFr: String
)

@Serializable
data class ClearConditionsCopy(
    @SerialName("title_fr") val titleFr: String,
    @SerialName("moto_advice_fr") val motoAdviceFr: String,
    @SerialName("car_advice_fr") val carAdviceFr: String
)

@Serializable
data class OfflineFallbackCopy(
    @SerialName("title_fr") val titleFr: String,
    @SerialName("moto_advice_fr") val motoAdviceFr: String,
    @SerialName("car_advice_fr") val carAdviceFr: String
)

@Serializable
data class RoadConditionsPack(
    val version: String = "1.0.0",
    val rules: List<RoadConditionRule> = emptyList(),
    @SerialName("clear_conditions") val clearConditions: ClearConditionsCopy = ClearConditionsCopy(
        titleFr = "Conditions favorables",
        motoAdviceFr = "Météo calme et bonne visibilité : gardez une marge de sécurité aux intersections.",
        carAdviceFr = "Météo dégagée : maintenez une allure régulière et surveillez les angles morts."
    ),
    @SerialName("offline_seasonal_fallbacks") val offlineSeasonalFallbacks: Map<String, OfflineFallbackCopy> = emptyMap()
) {
    companion object {
        const val ASSET_FILE_NAME = "viim-road-conditions-v1.json"
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJsonString(rawJson: String): RoadConditionsPack = json.decodeFromString(serializer(), rawJson)

        fun loadFromAssets(assets: AssetManager, fileName: String = ASSET_FILE_NAME): RoadConditionsPack =
            runCatching {
                assets.open(fileName).bufferedReader(Charsets.UTF_8).use { fromJsonString(it.readText()) }
            }.getOrElse { defaultFallback() }

        fun defaultFallback(): RoadConditionsPack = RoadConditionsPack(
            offlineSeasonalFallbacks = mapOf(
                "BF_RAINY" to OfflineFallbackCopy("Saison des pluies", "Saison des pluies : soyez prudent en cas d'averse et évitez les bas-fonds.", "Saison des pluies : méfiez-vous des chaussées glissantes lors des averses."),
                "BF_HARMATTAN" to OfflineFallbackCopy("Saison de l'Harmattan", "Saison de l'Harmattan : la poussière peut réduire la visibilité par moments.", "Saison de l'Harmattan : restez prêt à allumer les feux si la visibilité baisse."),
                "BF_DRY" to OfflineFallbackCopy("Temps sec", "Temps sec : hydratez-vous bien et gardez vos distances sur les axes chargés.", "Temps sec : anticipez les changements de file aux heures de pointe."),
                "CA_WINTER" to OfflineFallbackCopy("Conditions hivernales", "Période froide : surveillez le gel matinal et les résidus d'abrasifs.", "Période hivernale : gardez des distances larges sur ponts et bretelles."),
                "CA_CLEAR" to OfflineFallbackCopy("Conditions de saison", "Prudence aux intersections et sur les marquages au sol.", "Gardez une marge de freinage confortable et surveillez vos angles morts.")
            )
        )
    }
}

data class RoadHazard(
    val id: String,
    val severity: String,
    val title: String,
    val advice: String,
    val voiceCue: String?,
    val metricLabel: String
) {
    val isAtLeastModerate: Boolean get() = severity in setOf("moderate", "high", "critical")
    val isHighOrCritical: Boolean get() = severity in setOf("high", "critical")
}

data class RoadConditionEvaluation(
    val primary: RoadHazard,
    val secondary: RoadHazard? = null,
    val isOfflineFallback: Boolean,
    val observedAtMs: Long? = null,
    val tempC: Double? = null
)

data class RoadConditionAlert(
    val ruleId: String,
    val title: String,
    val severity: String,
    val advice: String,
    val metricLabel: String,
    val triggeredAtMs: Long
)

/**
 * Évalue les conditions routières réelles (ou le repli saisonnier hors ligne sans jamais
 * affirmer de météo actuelle hors ligne) à partir de `viim-road-conditions-v1.json`.
 */
class RoadConditionsEngine(
    val pack: RoadConditionsPack,
    private val weatherClient: WeatherClient? = null,
    private val context: Context? = null,
    private val isVoiceEnabled: () -> Boolean = { false },
    private val voiceSpeaker: ((String) -> Unit)? = null,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()
    private val lastNotifiedAtMsByRule = ConcurrentHashMap<String, Long>()
    private var lastFetchAtMs: Long? = null
    private var lastFetchSample: LocationSample? = null
    private var lastSuccessAtMs: Long? = null
    private var lastSuccessSample: LocationSample? = null
    private var latestSnapshot: WeatherSnapshot? = null

    private val _evaluation = MutableStateFlow(
        evaluate(null, VehicleType.MOTO, PreventionRegion.UNKNOWN, now())
    )
    val evaluation: StateFlow<RoadConditionEvaluation> = _evaluation.asStateFlow()

    private val _activeAlert = MutableStateFlow<RoadConditionAlert?>(null)
    val activeAlert: StateFlow<RoadConditionAlert?> = _activeAlert.asStateFlow()

    fun dismissAlert() {
        _activeAlert.value = null
    }

    suspend fun refreshIfNeeded(
        sample: LocationSample?,
        vehicle: VehicleType,
        nowMs: Long = now()
    ): RoadConditionEvaluation {
        val region = classify24hRegion(sample, nowMs)
        if (sample != null && region != PreventionRegion.UNKNOWN && weatherClient != null && shouldRefresh(sample, nowMs)) {
            val fetched = weatherClient.fetchCurrent(sample.latitude, sample.longitude)
            synchronized(lock) {
                lastFetchAtMs = nowMs
                lastFetchSample = sample
                if (fetched != null) {
                    latestSnapshot = fetched
                    lastSuccessAtMs = nowMs
                    lastSuccessSample = sample
                } else {
                    // Échec : ne pas présenter une météo trop ancienne ou d'un autre lieu.
                    val successAt = lastSuccessAtMs
                    val successSample = lastSuccessSample
                    val tooOld = successAt == null || nowMs - successAt > STALE_SNAPSHOT_MS
                    val tooFar = successSample == null || RoadCompanionEngine.haversineMeters(
                        successSample.latitude, successSample.longitude, sample.latitude, sample.longitude
                    ) > STALE_DISTANCE_METERS
                    if (tooOld || tooFar) latestSnapshot = null
                }
            }
        }
        val eval = synchronized(lock) {
            evaluate(freshSnapshot(sample, nowMs), vehicle, region, nowMs)
        }
        _evaluation.value = eval
        maybeNotifyAndSpeak(eval, sample, nowMs)
        return eval
    }

    fun updateVehicleOrRegion(
        sample: LocationSample?,
        vehicle: VehicleType,
        nowMs: Long = now()
    ): RoadConditionEvaluation {
        val region = classify24hRegion(sample, nowMs)
        val eval = synchronized(lock) {
            evaluate(freshSnapshot(sample, nowMs), vehicle, region, nowMs)
        }
        _evaluation.value = eval
        return eval
    }

    /** Relevé utilisable seulement s'il a moins de 2 h et vient de moins de 20 km (appelé sous `lock`). */
    private fun freshSnapshot(sample: LocationSample?, nowMs: Long): WeatherSnapshot? {
        val snapshot = latestSnapshot ?: return null
        val successAt = lastSuccessAtMs ?: return null
        if (nowMs - successAt > STALE_SNAPSHOT_MS) return null
        if (nowMs - snapshot.observedAtMs > STALE_SNAPSHOT_MS) return null
        val successSample = lastSuccessSample
        if (sample != null && successSample != null && RoadCompanionEngine.haversineMeters(
                successSample.latitude, successSample.longitude, sample.latitude, sample.longitude
            ) > STALE_DISTANCE_METERS
        ) return null
        return snapshot
    }

    private fun shouldRefresh(sample: LocationSample, nowMs: Long): Boolean {
        val prevAt = lastFetchAtMs ?: return true
        if (nowMs - prevAt >= REFRESH_INTERVAL_MS) return true
        val prevSample = lastFetchSample ?: return true
        return RoadCompanionEngine.haversineMeters(
            prevSample.latitude, prevSample.longitude, sample.latitude, sample.longitude
        ) > REFRESH_DISTANCE_METERS
    }

    private fun maybeNotifyAndSpeak(
        eval: RoadConditionEvaluation,
        sample: LocationSample?,
        nowMs: Long
    ) {
        // Sans relevé frais (hors ligne, périmé ou lointain) ou sans danger actuel : l'alerte affichée disparaît.
        if (eval.isOfflineFallback) { _activeAlert.value = null; return }
        val primary = eval.primary
        if (!primary.isHighOrCritical) { _activeAlert.value = null; return }

        val lastSent = lastNotifiedAtMsByRule[primary.id]
        if (lastSent != null && nowMs - lastSent < NOTIFICATION_COOLDOWN_MS) return
        lastNotifiedAtMsByRule[primary.id] = nowMs

        _activeAlert.value = RoadConditionAlert(
            ruleId = primary.id,
            title = primary.title,
            severity = primary.severity,
            advice = primary.advice,
            metricLabel = primary.metricLabel,
            triggeredAtMs = nowMs
        )

        context?.let { postWeatherNotification(it, primary) }

        val speedKmh = sample?.speedKmh ?: 0.0
        if (isVoiceEnabled() && speedKmh >= 10.0) {
            primary.voiceCue?.let { voiceSpeaker?.invoke(it) }
        }
    }

    private fun postWeatherNotification(ctx: Context, hazard: RoadHazard) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                ALERT_CHANNEL_ID,
                ctx.getString(R.string.weather_alert_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            )
        )
        val notification = NotificationCompat.Builder(ctx, ALERT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(hazard.title)
            .setContentText(hazard.advice)
            .setStyle(NotificationCompat.BigTextStyle().bigText(hazard.advice))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        nm.notify(hazard.id.hashCode(), notification)
    }

    fun evaluate(
        snapshot: WeatherSnapshot?,
        vehicle: VehicleType,
        region: PreventionRegion,
        nowMs: Long = now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): RoadConditionEvaluation {
        if (snapshot == null) {
            val key = offlineFallbackKey(region, nowMs, zoneId)
            val fb = if (key == UNKNOWN_REGION_KEY) UNKNOWN_REGION_COPY else pack.offlineSeasonalFallbacks[key]
                ?: pack.offlineSeasonalFallbacks["CA_CLEAR"]
                ?: RoadConditionsPack.defaultFallback().offlineSeasonalFallbacks.getValue("CA_CLEAR")
            val advice = if (vehicle == VehicleType.VOITURE) fb.carAdviceFr else fb.motoAdviceFr
            return RoadConditionEvaluation(
                primary = RoadHazard(
                    id = key,
                    severity = "info",
                    title = fb.titleFr,
                    advice = advice,
                    voiceCue = null,
                    metricLabel = fb.titleFr
                ),
                secondary = null,
                isOfflineFallback = true,
                observedAtMs = null,
                tempC = null
            )
        }

        val matching = pack.rules
            .filter { ruleAppliesToRegion(it.regions, region) && matches(it.condition, snapshot) }
            .sortedWith(compareBy<RoadConditionRule> { it.priority }.thenBy { it.id == "fog_low_visibility" })

        if (matching.isEmpty()) {
            val clear = pack.clearConditions
            val advice = if (vehicle == VehicleType.VOITURE) clear.carAdviceFr else clear.motoAdviceFr
            val tempLabel = "${snapshot.tempC.roundToInt()} °C"
            return RoadConditionEvaluation(
                primary = RoadHazard(
                    id = "clear",
                    severity = "clear",
                    title = clear.titleFr,
                    advice = advice,
                    voiceCue = null,
                    metricLabel = tempLabel
                ),
                secondary = null,
                isOfflineFallback = false,
                observedAtMs = snapshot.observedAtMs,
                tempC = snapshot.tempC
            )
        }

        val primaryRule = matching.first()
        val secondaryRule = matching.drop(1).firstOrNull { it.id != primaryRule.id && it.priority != primaryRule.priority }
        return RoadConditionEvaluation(
            primary = toHazard(primaryRule, snapshot, vehicle),
            secondary = secondaryRule?.let { toHazard(it, snapshot, vehicle) },
            isOfflineFallback = false,
            observedAtMs = snapshot.observedAtMs,
            tempC = snapshot.tempC
        )
    }

    private fun toHazard(rule: RoadConditionRule, s: WeatherSnapshot, vehicle: VehicleType): RoadHazard {
        val isCar = vehicle == VehicleType.VOITURE
        val advice = if (isCar) rule.carAdviceFr else rule.motoAdviceFr
        val voice = if (isCar) rule.voiceCarFr else rule.voiceMotoFr
        val metric = formatMetricLabel(rule.metricLabelTemplateFr, s)
        return RoadHazard(
            id = rule.id,
            severity = rule.severity,
            title = rule.titleFr,
            advice = advice,
            voiceCue = voice,
            metricLabel = metric
        )
    }

    internal fun formatMetricLabel(template: String, s: WeatherSnapshot): String = template
        .replace("{gust}", s.gustKmh.roundToInt().toString())
        .replace("{temp}", s.tempC.roundToInt().toString())
        .replace("{feels}", s.feelsLikeC.roundToInt().toString())
        .replace("{precip}", String.format(java.util.Locale.FRANCE, "%.1f", s.precipMmH))
        .replace("{precip_prob}", s.precipProb1h.toString())
        .replace("{vis_m}", s.visibilityM?.roundToInt()?.toString() ?: "—")

    private fun ruleAppliesToRegion(regions: List<String>, region: PreventionRegion): Boolean {
        if ("ALL" in regions) return true
        return when (region) {
            PreventionRegion.BURKINA -> "BF" in regions
            PreventionRegion.CANADA -> "CA" in regions
            PreventionRegion.OUTSIDE, PreventionRegion.UNKNOWN -> false
        }
    }

    private fun matches(c: RuleCondition, s: WeatherSnapshot): Boolean {
        c.thunder?.let { if (s.thunder != it) return false }
        if (c.tempMaxC != null && c.precipOrSnowGt != null) {
            return s.tempC <= c.tempMaxC && (s.precipMmH > c.precipOrSnowGt || s.snowCmH > c.precipOrSnowGt)
        }
        c.snowMinCmH?.let { return s.snowCmH >= it }
        c.dustMinUgM3?.let { minDust ->
            val dustMatch = s.dustUgM3 != null && s.dustUgM3 >= minDust
            val visMatch = c.orVisibilityMaxM != null && s.visibilityM != null && s.visibilityM <= c.orVisibilityMaxM
            return dustMatch || visMatch
        }
        c.visibilityMaxM?.let { maxVis ->
            return s.visibilityM != null && s.visibilityM <= maxVis
        }
        if (c.gustMinKmh != null && c.orWindMinKmh != null) {
            return s.gustKmh >= c.gustMinKmh || s.windKmh >= c.orWindMinKmh
        }
        c.precipProb1hMin?.let { minProb ->
            val probMatch = s.precipProb1h >= minProb
            val precipMatch = c.precipMinMmH != null && s.precipMmH >= c.precipMinMmH
            return probMatch || precipMatch
        }
        if (c.precipMinMmH != null && c.orPrecipProb1hMin != null) {
            return s.precipMmH >= c.precipMinMmH || s.precipProb1h >= c.orPrecipProb1hMin
        }
        c.precipMinMmH?.let { return s.precipMmH >= it }
        c.feelsLikeMaxC?.let { return s.feelsLikeC <= it }
        c.tempMinC?.let { return s.tempC >= it }
        c.isDaylight?.let { return s.isDaylight == it }
        return c.thunder != null
    }

    private fun offlineFallbackKey(region: PreventionRegion, nowMs: Long, zoneId: ZoneId): String {
        val month = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneId).monthValue
        return when (region) {
            PreventionRegion.BURKINA -> when (month) {
                in 6..9 -> "BF_RAINY"
                11, 12, 1, 2, 3 -> "BF_HARMATTAN"
                else -> "BF_DRY"
            }
            PreventionRegion.CANADA -> when (month) {
                11, 12, 1, 2, 3, 4 -> "CA_WINTER"
                else -> "CA_CLEAR"
            }
            // Région inconnue : aucune saison supposée (parité iOS).
            PreventionRegion.OUTSIDE, PreventionRegion.UNKNOWN -> UNKNOWN_REGION_KEY
        }
    }

    companion object {
        const val UNKNOWN_REGION_KEY = "UNKNOWN_REGION"
        private const val UNKNOWN_REGION_ADVICE = "Viim n'a pas encore votre position : les conditions locales s'afficheront dès qu'elle sera connue. Adaptez votre allure à ce que vous voyez."
        val UNKNOWN_REGION_COPY = OfflineFallbackCopy("Météo indisponible", UNKNOWN_REGION_ADVICE, UNKNOWN_REGION_ADVICE)
        const val ALERT_CHANNEL_ID = "viim_weather_alerts"
        private const val REFRESH_INTERVAL_MS = 15L * 60_000L
        const val STALE_SNAPSHOT_MS = 2 * 60 * 60 * 1000L
        const val STALE_DISTANCE_METERS = 20_000.0
        private const val REFRESH_DISTANCE_METERS = 10_000.0
        private const val NOTIFICATION_COOLDOWN_MS = 2L * 3600_000L

        fun classify24hRegion(sample: LocationSample?, nowMs: Long): PreventionRegion =
            PreventionRegion.classifyForAmbientServices(sample, nowMs)
    }
}
