package com.yamstack.viim.sensors

import android.content.Context
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.speech.tts.TextToSpeech
import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.VehicleType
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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
data class HonestyRules(
    @SerialName("is_realtime") val isRealtime: Boolean = false,
    @SerialName("data_nature") val dataNature: String =
        "Zones et conseils statiques issus de données historiques et du calendrier. Jamais de trafic, météo ou état routier en temps réel."
)

@Serializable
data class ClientAlertBudget(
    @SerialName("min_seconds_between_voice_cues") val minSecondsBetweenVoiceCues: Int = 90,
    @SerialName("max_voice_cues_per_hour") val maxVoiceCuesPerHour: Int = 6,
    @SerialName("voice_once_per_zone_per_trip") val voiceOncePerZonePerTrip: Boolean = true,
    @SerialName("require_horizontal_accuracy_le_half_radius") val requireHorizontalAccuracyLeHalfRadius: Boolean = true,
    @SerialName("require_valid_course") val requireValidCourse: Boolean = true
)

@Serializable
data class GeofencePolicy(
    @SerialName("min_trigger_speed_kmh") val minTriggerSpeedKmh: Double = 12.0,
    @SerialName("lookahead_seconds") val lookaheadSeconds: Double = 15.0,
    @SerialName("min_closing_delta_meters") val minClosingDeltaMeters: Double = 3.0,
    @SerialName("max_heading_deviation_deg") val maxHeadingDeviationDeg: Double = 60.0,
    @SerialName("cooldown_seconds") val cooldownSeconds: Int = 1200,
    @SerialName("max_alert_display_seconds") val maxAlertDisplaySeconds: Int = 20
)

@Serializable
data class RiskModel(
    @SerialName("night_hours_local") val nightHoursLocal: List<Int> = listOf(20, 21, 22, 23, 0, 1, 2, 3, 4, 5),
    @SerialName("bf_rainy_months") val bfRainyMonths: List<Int> = listOf(6, 7, 8, 9),
    @SerialName("bf_harmattan_months") val bfHarmattanMonths: List<Int> = listOf(12, 1, 2),
    @SerialName("ca_winter_months") val caWinterMonths: List<Int> = listOf(11, 12, 1, 2, 3, 4),
    @SerialName("ca_construction_months") val caConstructionMonths: List<Int> = listOf(5, 6, 7, 8, 9, 10)
)

@Serializable
data class ContextBriefingEntry(
    @SerialName("applies_when") val appliesWhen: String = "",
    val title: String = "",
    @SerialName("moto_advice") val motoAdvice: String = "",
    @SerialName("car_advice") val carAdvice: String = "",
    @SerialName("evidence_note") val evidenceNote: String = "",
    @SerialName("display_moment") val displayMoment: String = "",
    @SerialName("is_realtime") val isRealtime: Boolean = false
)

@Serializable
data class RiskZone(
    val id: String,
    val country: String,
    val city: String,
    val title: String,
    @SerialName("zone_type") val zoneType: String = "",
    val latitude: Double,
    val longitude: Double,
    @SerialName("radius_meters") val radiusMeters: Double,
    val severity: String,
    val rank: Int? = null,
    @SerialName("display_rank") val displayRank: Boolean? = null,
    @SerialName("observed_collisions") val observedCollisions: Int? = null,
    @SerialName("severe_or_fatal_count") val severeOrFatalCount: Int? = null,
    val source: String,
    @SerialName("source_status") val sourceStatus: String = "a_verifier",
    @SerialName("is_realtime") val isRealtime: Boolean = false,
    @SerialName("moto_tip") val motoTip: String,
    @SerialName("car_tip") val carTip: String,
    @SerialName("voice_cue_moto") val voiceCueMoto: String,
    @SerialName("voice_cue_car") val voiceCueCar: String,
    @SerialName("moto_risk_weight") val motoRiskWeight: Double = 1.0,
    @SerialName("car_risk_weight") val carRiskWeight: Double = 1.0
) {
    fun tipFor(vehicle: VehicleType): String = if (vehicle == VehicleType.VOITURE) carTip else motoTip
    fun voiceCueFor(vehicle: VehicleType): String = if (vehicle == VehicleType.VOITURE) voiceCueCar else voiceCueMoto
    fun weightFor(vehicle: VehicleType): Double = if (vehicle == VehicleType.VOITURE) carRiskWeight else motoRiskWeight
    val isOfficialAggregated: Boolean get() = sourceStatus == "officiel_agrege"
    val shouldShowRank: Boolean get() = displayRank != false && rank != null && isOfficialAggregated
}

@Serializable
data class RoadSafetyPack(
    @SerialName("schema_version") val schemaVersion: String = "viim-prevention-pack-v1",
    @SerialName("curated_at") val curatedAt: String = "",
    val countries: List<String> = listOf("BF", "CA"),
    @SerialName("honesty_rules") val honestyRules: HonestyRules = HonestyRules(),
    @SerialName("client_alert_budget_recommendation") val clientAlertBudgetRecommendation: ClientAlertBudget = ClientAlertBudget(),
    @SerialName("geofence_policy") val geofencePolicy: GeofencePolicy = GeofencePolicy(),
    @SerialName("risk_model") val riskModel: RiskModel = RiskModel(),
    @SerialName("context_briefings") val contextBriefings: Map<String, ContextBriefingEntry> = emptyMap(),
    val zones: List<RiskZone> = emptyList()
) {
    companion object {
        const val ASSET_FILE_NAME = "viim-prevention-pack-v1.json"
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJsonString(rawJson: String): RoadSafetyPack = json.decodeFromString(serializer(), rawJson)

        fun loadFromAssets(assets: AssetManager, fileName: String = ASSET_FILE_NAME): RoadSafetyPack =
            runCatching {
                assets.open(fileName).bufferedReader(Charsets.UTF_8).use { fromJsonString(it.readText()) }
            }.getOrElse { defaultFallback() }

        fun defaultFallback(): RoadSafetyPack = RoadSafetyPack(
            contextBriefings = mapOf(
                "standard" to ContextBriefingEntry(
                    title = "Avant de partir",
                    motoAdvice = "Équipement complet, phare allumé, distance de sécurité.",
                    carAdvice = "Regardez deux fois aux intersections et gardez deux secondes d'écart.",
                    evidenceNote = "Données historiques agrégées, aucune information en temps réel.",
                    isRealtime = false
                )
            )
        )
    }
}

data class CompanionApproachAlert(
    val zoneId: String,
    val zoneTitle: String,
    val city: String,
    val severity: String,
    val distanceMeters: Double,
    val tip: String,
    val voiceCue: String,
    val source: String,
    val sourceStatus: String,
    val triggeredAtMs: Long,
    val expiresAtMs: Long
)

data class NearbyRiskZone(
    val zone: RiskZone,
    val distanceMeters: Double?,
    val tip: String,
    val weight: Double
)

data class CompanionContextBriefing(
    val key: String,
    val title: String,
    val advice: String,
    val motoAdvice: String,
    val carAdvice: String,
    val evidenceNote: String,
    val dataNatureNote: String,
    val isRealtime: Boolean = false
)

/**
 * Compagnon de route hors-ligne Viim (Burkina Faso & Canada) :
 * - Briefings contextuels basés strictement sur le calendrier, l'horloge locale et la région.
 * - Détection d'approche géofencée anti-fatigue avec garde stricte sur précision GPS, cap et vitesse.
 * - Budget vocal borné (90 s entre annonces, max 6/heure, 1 fois par zone et par trajet).
 */
class RoadCompanionEngine(
    val pack: RoadSafetyPack,
    private val prefs: SharedPreferences? = null,
    private val voiceSpeaker: ((String) -> Unit)? = null
) {
    private val lock = Any()
    private val previousDistanceByZone = mutableMapOf<String, Double>()
    private val lastZoneAlertAtMs = mutableMapOf<String, Long>()
    private val spokenZonesInTrip = mutableSetOf<String>()
    private val voiceCueTimestampsMs = ArrayDeque<Long>()
    private var lastVoiceCueAtMs: Long? = null
    private var previousSample: LocationSample? = null
    private var lastRegion: PreventionRegion = PreventionRegion.UNKNOWN

    private val _isVoiceGuidanceEnabled = MutableStateFlow(prefs?.getBoolean(PREF_VOICE_ENABLED, false) ?: false)
    val isVoiceGuidanceEnabled: StateFlow<Boolean> = _isVoiceGuidanceEnabled.asStateFlow()

    private val _activeApproachAlert = MutableStateFlow<CompanionApproachAlert?>(null)
    val activeApproachAlert: StateFlow<CompanionApproachAlert?> = _activeApproachAlert.asStateFlow()

    private val _nearbyZones = MutableStateFlow<List<NearbyRiskZone>>(emptyList())
    val nearbyZones: StateFlow<List<NearbyRiskZone>> = _nearbyZones.asStateFlow()

    private val _contextBriefing = MutableStateFlow(
        buildContextBriefing(PreventionRegion.UNKNOWN, VehicleType.MOTO, System.currentTimeMillis(), ZoneId.systemDefault())
    )
    val contextBriefing: StateFlow<CompanionContextBriefing> = _contextBriefing.asStateFlow()

    fun setVoiceGuidanceEnabled(enabled: Boolean) {
        synchronized(lock) {
            _isVoiceGuidanceEnabled.value = enabled
            prefs?.edit()?.putBoolean(PREF_VOICE_ENABLED, enabled)?.apply()
        }
    }

    fun dismissApproachAlert() {
        synchronized(lock) {
            _activeApproachAlert.value = null
        }
    }

    fun resetTripSession() {
        synchronized(lock) {
            spokenZonesInTrip.clear()
            previousDistanceByZone.clear()
            previousSample = null
            _activeApproachAlert.value = null
        }
    }

    fun zonesNearPosition(
        sample: LocationSample?,
        vehicle: VehicleType,
        maxRadiusMeters: Double = DEFAULT_NEARBY_RADIUS_METERS,
        nowMs: Long = System.currentTimeMillis()
    ): List<NearbyRiskZone> {
        if (sample == null ||
            !sample.horizontalAccuracyMeters.isFinite() ||
            sample.horizontalAccuracyMeters !in 0f..10_000f
        ) return emptyList()
        val region = PreventionRegion.classifyForAmbientServices(sample, nowMs)
        if (region != PreventionRegion.BURKINA && region != PreventionRegion.CANADA) return emptyList()
        return pack.zones.mapNotNull { z ->
            val d = haversineMeters(sample.latitude, sample.longitude, z.latitude, z.longitude)
            if (d <= maxRadiusMeters) NearbyRiskZone(z, d, z.tipFor(vehicle), z.weightFor(vehicle)) else null
        }.sortedWith(
            compareBy<NearbyRiskZone> { it.distanceMeters ?: Double.MAX_VALUE }
                .thenByDescending { it.weight }
        )
    }

    fun zonesForCountry(
        countryCode: String,
        sample: LocationSample?,
        vehicle: VehicleType,
        nowMs: Long = System.currentTimeMillis()
    ): List<NearbyRiskZone> {
        val region = PreventionRegion.classify(sample, nowMs)
        val hasUsablePosition = sample != null && region != PreventionRegion.UNKNOWN
        val matching = pack.zones.filter { it.country == countryCode }
        val mapped = matching.map { z ->
            val d = if (hasUsablePosition) haversineMeters(sample!!.latitude, sample.longitude, z.latitude, z.longitude) else null
            NearbyRiskZone(z, d, z.tipFor(vehicle), z.weightFor(vehicle))
        }
        return if (hasUsablePosition) {
            mapped.sortedWith(compareBy<NearbyRiskZone> { it.distanceMeters ?: Double.MAX_VALUE }.thenByDescending { it.weight })
        } else {
            mapped.sortedWith(compareByDescending<NearbyRiskZone> { it.weight }.thenBy { it.zone.rank ?: Int.MAX_VALUE })
        }
    }

    fun evaluate(
        sample: LocationSample?,
        vehicle: VehicleType,
        nowMs: Long = System.currentTimeMillis(),
        bearingDeg: Double? = null,
        zoneId: ZoneId = ZoneId.systemDefault()
    ) {
        var cueToSpeak: String? = null

        synchronized(lock) {
            // Expiration automatique de la bannière après max_alert_display_seconds (20 s)
            _activeApproachAlert.value?.let { cur ->
                if (nowMs >= cur.expiresAtMs) _activeApproachAlert.value = null
            }

            val region = PreventionRegion.classify(sample, nowMs)
            _contextBriefing.value = buildContextBriefing(region, vehicle, nowMs, zoneId)

            if (region != lastRegion) {
                previousDistanceByZone.clear()
                lastRegion = region
            }

            val countryCode = when (region) {
                PreventionRegion.BURKINA -> "BF"
                PreventionRegion.CANADA -> "CA"
                PreventionRegion.OUTSIDE, PreventionRegion.UNKNOWN -> null
            }

            val nearbyZonesForPos = zonesNearPosition(sample, vehicle, DEFAULT_NEARBY_RADIUS_METERS, nowMs)
            _nearbyZones.value = nearbyZonesForPos

            if (countryCode == null || sample == null) {
                previousSample = sample
                return
            }

            val sortedZones = nearbyZonesForPos

            val policy = pack.geofencePolicy
            val budget = pack.clientAlertBudgetRecommendation

            val courseDeg = resolveCourseDeg(sample, bearingDeg)
            val speedOk = sample.speedKmh.isFinite() && sample.speedKmh >= policy.minTriggerSpeedKmh
            val speedMs = (sample.speedKmh / 3.6).coerceAtLeast(0.0)
            val cooldownMs = policy.cooldownSeconds * 1000L

            data class Candidate(val nearby: NearbyRiskZone, val dist: Double)
            val candidates = mutableListOf<Candidate>()

            for (item in sortedZones) {
                val z = item.zone
                val dist = item.distanceMeters ?: continue
                val prevDist = previousDistanceByZone[z.id]
                previousDistanceByZone[z.id] = dist

                if (!speedOk) continue
                if (!sample.horizontalAccuracyMeters.isFinite() || sample.horizontalAccuracyMeters < 0f) continue
                if (budget.requireHorizontalAccuracyLeHalfRadius && sample.horizontalAccuracyMeters > z.radiusMeters / 2.0) continue
                if (prevDist == null || (prevDist - dist) < policy.minClosingDeltaMeters) continue

                if (courseDeg != null) {
                    val bearingToZone = initialBearingDeg(sample.latitude, sample.longitude, z.latitude, z.longitude)
                    if (smallestAngleDiffDeg(courseDeg, bearingToZone) > policy.maxHeadingDeviationDeg) continue
                } else if (budget.requireValidCourse) {
                    continue
                }

                val triggerRadius = max(z.radiusMeters + 100.0, speedMs * policy.lookaheadSeconds)
                if (dist > triggerRadius) continue

                val lastAlert = lastZoneAlertAtMs[z.id]
                if (lastAlert != null && (nowMs - lastAlert) < cooldownMs) continue

                candidates += Candidate(item, dist)
            }

            val best = candidates.sortedWith(
                compareByDescending<Candidate> { it.nearby.weight }.thenBy { it.dist }
            ).firstOrNull()

            if (best != null) {
                val z = best.nearby.zone
                lastZoneAlertAtMs[z.id] = nowMs
                val displayMs = policy.maxAlertDisplaySeconds * 1000L
                val cue = z.voiceCueFor(vehicle)
                _activeApproachAlert.value = CompanionApproachAlert(
                    zoneId = z.id,
                    zoneTitle = z.title,
                    city = z.city,
                    severity = z.severity,
                    distanceMeters = best.dist,
                    tip = z.tipFor(vehicle),
                    voiceCue = cue,
                    source = z.source,
                    sourceStatus = z.sourceStatus,
                    triggeredAtMs = nowMs,
                    expiresAtMs = nowMs + displayMs
                )

                if (_isVoiceGuidanceEnabled.value && sample.speedKmh >= 5.0 && canEmitVoiceCueLocked(z.id, nowMs)) {
                    lastVoiceCueAtMs = nowMs
                    voiceCueTimestampsMs.addLast(nowMs)
                    spokenZonesInTrip.add(z.id)
                    cueToSpeak = cue
                }
            }

            previousSample = sample
        }

        cueToSpeak?.let { voiceSpeaker?.invoke(it) }
    }

    private fun canEmitVoiceCueLocked(zoneId: String, nowMs: Long): Boolean {
        val budget = pack.clientAlertBudgetRecommendation
        if (budget.voiceOncePerZonePerTrip && zoneId in spokenZonesInTrip) return false
        val minIntervalMs = budget.minSecondsBetweenVoiceCues * 1000L
        if (lastVoiceCueAtMs != null && (nowMs - lastVoiceCueAtMs!!) < minIntervalMs) return false
        val oneHourAgo = nowMs - 3_600_000L
        while (voiceCueTimestampsMs.isNotEmpty() && voiceCueTimestampsMs.first() < oneHourAgo) {
            voiceCueTimestampsMs.removeFirst()
        }
        return voiceCueTimestampsMs.size < budget.maxVoiceCuesPerHour
    }

    private fun resolveCourseDeg(current: LocationSample, explicitBearingDeg: Double?): Double? {
        if (explicitBearingDeg != null && explicitBearingDeg.isFinite() && explicitBearingDeg in 0.0..360.0) {
            return explicitBearingDeg
        }
        val prev = previousSample ?: return null
        if (current.timestampMs <= prev.timestampMs) return null
        val moved = haversineMeters(prev.latitude, prev.longitude, current.latitude, current.longitude)
        if (!moved.isFinite() || moved < 3.0) return null
        return initialBearingDeg(prev.latitude, prev.longitude, current.latitude, current.longitude)
    }

    fun buildContextBriefing(
        region: PreventionRegion,
        vehicle: VehicleType,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): CompanionContextBriefing {
        val dt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneId)
        val hour = dt.hour
        val month = dt.monthValue
        val rm = pack.riskModel

        val key = when {
            hour in rm.nightHoursLocal -> "night"
            region == PreventionRegion.CANADA && month in rm.caWinterMonths -> "winter_ca"
            region == PreventionRegion.BURKINA && month in rm.bfRainyMonths -> "rainy_bf"
            region == PreventionRegion.BURKINA && month in rm.bfHarmattanMonths -> "harmattan_bf"
            hour in 15..19 -> "peak_hour"
            else -> "standard"
        }

        val entry = pack.contextBriefings[key]
            ?: pack.contextBriefings["standard"]
            ?: RoadSafetyPack.defaultFallback().contextBriefings.getValue("standard")

        val advice = if (vehicle == VehicleType.VOITURE) entry.carAdvice else entry.motoAdvice
        return CompanionContextBriefing(
            key = key,
            title = entry.title,
            advice = advice,
            motoAdvice = entry.motoAdvice,
            carAdvice = entry.carAdvice,
            evidenceNote = entry.evidenceNote,
            dataNatureNote = pack.honestyRules.dataNature,
            isRealtime = false
        )
    }

    companion object {
        const val DEFAULT_NEARBY_RADIUS_METERS = 50_000.0
        private const val PREF_VOICE_ENABLED = "viim.roadCompanion.voiceEnabled"

        fun createAndroidSpeaker(context: Context): (String) -> Unit {
            var tts: TextToSpeech? = null
            var ready = false
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale.FRENCH
                    ready = true
                }
            }
            return { text ->
                if (ready) {
                    tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "viim-road-cue-${System.currentTimeMillis()}")
                }
            }
        }

        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val rLat1 = Math.toRadians(lat1)
            val rLat2 = Math.toRadians(lat2)
            val dLat = rLat2 - rLat1
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) + cos(rLat1) * cos(rLat2) * sin(dLon / 2).pow(2)
            return 6_371_000.0 * 2.0 * atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1.0 - a).coerceIn(0.0, 1.0)))
        }

        fun initialBearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val rLat1 = Math.toRadians(lat1)
            val rLat2 = Math.toRadians(lat2)
            val dLon = Math.toRadians(lon2 - lon1)
            val y = sin(dLon) * cos(rLat2)
            val x = cos(rLat1) * sin(rLat2) - sin(rLat1) * cos(rLat2) * cos(dLon)
            return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
        }

        fun smallestAngleDiffDeg(a: Double, b: Double): Double {
            val d = abs(a - b) % 360.0
            return if (d > 180.0) 360.0 - d else d
        }
    }
}
