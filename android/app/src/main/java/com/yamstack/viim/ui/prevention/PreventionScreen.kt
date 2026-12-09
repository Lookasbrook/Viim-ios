package com.yamstack.viim.ui.prevention

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.location.LocationTrackingService
import com.yamstack.viim.maintenance.*
import com.yamstack.viim.sensors.NearbyRiskZone
import com.yamstack.viim.ui.ViimFormat
import com.yamstack.viim.ui.design.*
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/** Portage de `PreventionRegion` : boîtes englobantes embarquées, aucun appel réseau. */
enum class PreventionRegion {
    BURKINA, CANADA, OUTSIDE, UNKNOWN;
    companion object {
        fun classify(sample: LocationSample?, nowMs: Long): PreventionRegion {
            if (sample == null || sample.horizontalAccuracyMeters !in 0f..10_000f || abs(nowMs - sample.timestampMs) > 15 * 60_000L) return UNKNOWN
            if (sample.latitude in 9.0..15.5 && sample.longitude in -6.0..2.5) return BURKINA
            if (sample.latitude in 41.5..84.0 && sample.longitude in -141.0..-52.0) return CANADA
            return OUTSIDE
        }

        fun classifyForAmbientServices(sample: LocationSample?, nowMs: Long): PreventionRegion {
            if (sample == null ||
                !sample.horizontalAccuracyMeters.isFinite() ||
                sample.horizontalAccuracyMeters !in 0f..10_000f ||
                abs(nowMs - sample.timestampMs) > 24L * 3600_000L
            ) return UNKNOWN
            if (sample.latitude in 9.0..15.5 && sample.longitude in -6.0..2.5) return BURKINA
            if (sample.latitude in 41.5..84.0 && sample.longitude in -141.0..-52.0) return CANADA
            return OUTSIDE
        }
    }
}

/** Portage de `PreventionView.swift`. */
@Composable
fun PreventionScreen() {
    val context = LocalContext.current
    val graph = context.viim
    val scope = rememberCoroutineScope()
    val profile by graph.profiles.profile.collectAsState()
    val latest by LocationTrackingService.latestLocation.collectAsState()
    val state by graph.tripManager.state.collectAsState()
    val vehicle = profile?.vehicle ?: VehicleType.MOTO
    val nowMs = System.currentTimeMillis()
    val region = PreventionRegion.classify(latest, nowMs)
    val ambientRegion = PreventionRegion.classifyForAmbientServices(latest, nowMs)
    val inSupportedRegion = ambientRegion == PreventionRegion.BURKINA || ambientRegion == PreventionRegion.CANADA

    val companion = graph.roadCompanionEngine
    val voiceEnabled by companion.isVoiceGuidanceEnabled.collectAsState()
    val weatherEval by graph.roadConditionsEngine.evaluation.collectAsState()
    val sponsoredConfig by graph.sponsoredRepository.config.collectAsState()
    val sponsoredUserEnabled by graph.sponsoredRepository.isUserEnabled.collectAsState()

    var showAllZones by remember(ambientRegion) { mutableStateOf(false) }
    val nearbyZones = remember(latest, vehicle, companion.pack) {
        companion.zonesNearPosition(latest, vehicle, nowMs = nowMs)
    }
    val sponsoredAd = remember(sponsoredConfig, sponsoredUserEnabled, ambientRegion, vehicle) {
        graph.sponsoredRepository.adForPlacement("prevention", ambientRegion, vehicle)
    }

    var tasks by remember { mutableStateOf<List<MaintenanceTaskState>>(emptyList()) }
    val odometer = profile?.odometerBaselineKm?.let { base ->
        base + state.recentTrips.filter { it.includedInSummary && it.startMs >= (profile?.odometerBaselineDateMs ?: 0) }.sumOf { it.distanceKm }
    }
    LaunchedEffect(profile?.vehicle) { profile?.let { tasks = graph.maintenance.configure(it.vehicle) } }
    var odometerInput by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.prevention_title), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = ViimColors.navy)
        Text(stringResource(R.string.prevention_hero_detail), color = ViimColors.muted)

        // Carte unique « Conditions de route » (météo réelle ou repli saisonnier si hors ligne)
        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.weather_card_title), fontWeight = FontWeight.Bold, color = ViimColors.navy, modifier = Modifier.weight(1f))
                if (weatherEval.isOfflineFallback) {
                    ViimChip(stringResource(R.string.weather_offline_chip), ChipStyle.NEUTRAL)
                }
            }
            val hazard = weatherEval.primary
            val chipStyle = when (hazard.severity) {
                "critical" -> ChipStyle.DANGER
                "high", "moderate" -> ChipStyle.WARNING
                "clear" -> ChipStyle.SUCCESS
                else -> ChipStyle.NEUTRAL
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(hazard.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = ViimColors.text, modifier = Modifier.weight(1f))
                ViimChip(hazard.metricLabel, chipStyle)
            }
            Text(hazard.advice, fontSize = 13.sp, color = ViimColors.text)
            weatherEval.secondary?.let { sec ->
                Text(stringResource(R.string.weather_also_format, sec.title), fontSize = 12.sp, color = ViimColors.muted)
            }
            weatherEval.observedAtMs?.takeIf { !weatherEval.isOfflineFallback }?.let { obsMs ->
                Text(stringResource(R.string.weather_updated_format, ViimFormat.time(obsMs)), fontSize = 11.sp, color = ViimColors.muted)
            }
            HorizontalDivider(color = ViimColors.cardBorder)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.prevention_companion_voiceToggle), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ViimColors.text)
                    Text(stringResource(R.string.prevention_companion_voiceSub), fontSize = 11.sp, color = ViimColors.muted)
                }
                Switch(
                    checked = voiceEnabled,
                    onCheckedChange = { companion.setVoiceGuidanceEnabled(it) }
                )
            }
        }

        // Zones à risque filtrées strictement dans un rayon de 50 km autour de la position GPS
        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.prevention_zones_nearbyTitle),
                    fontWeight = FontWeight.Bold,
                    color = ViimColors.text,
                    modifier = Modifier.weight(1f)
                )
                ViimChip(stringResource(R.string.prevention_zones_nearbyRadiusChip), ChipStyle.NEUTRAL)
            }
            if (!inSupportedRegion || latest == null) {
                Text(
                    stringResource(
                        if (ambientRegion == PreventionRegion.OUTSIDE || region == PreventionRegion.OUTSIDE) {
                            R.string.prevention_dangerZones_outside_detail
                        } else {
                            R.string.prevention_zones_enableLocation
                        }
                    ),
                    fontSize = 13.sp,
                    color = ViimColors.muted
                )
            } else if (nearbyZones.isEmpty()) {
                Text(
                    stringResource(R.string.prevention_zones_noneNearby),
                    fontSize = 13.sp,
                    color = ViimColors.muted
                )
            } else {
                val visibleZones = if (showAllZones) nearbyZones else nearbyZones.take(5)
                visibleZones.forEachIndexed { idx, item ->
                    CuratedRiskZoneRow(item = item, showDivider = idx < visibleZones.lastIndex)
                }
                if (nearbyZones.size > 5) {
                    TextButton(onClick = { showAllZones = !showAllZones }, modifier = Modifier.align(Alignment.End)) {
                        Text(
                            if (showAllZones) stringResource(R.string.prevention_zones_showLess)
                            else stringResource(R.string.prevention_zones_showAll, nearbyZones.size)
                        )
                    }
                }
            }
        }

        SectionTitle(stringResource(R.string.prevention_maintenance_title))
        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(profile?.vehicleDisplayName ?: stringResource(R.string.prevention_maintenance_vehicleFallback), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                ViimChip(stringResource(if (odometer != null) R.string.prevention_maintenance_trackingActive else R.string.prevention_maintenance_odometerMissing), if (odometer != null) ChipStyle.SUCCESS else ChipStyle.WARNING)
            }
            if (odometer == null) {
                Text(stringResource(R.string.prevention_maintenance_needsOdometer), fontSize = 13.sp)
                OutlinedTextField(odometerInput, { odometerInput = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.prevention_maintenance_odometer_placeholder)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(enabled = odometerInput.toDoubleOrNull() != null, onClick = {
                    profile?.let { graph.profiles.save(it.copy(odometerBaselineKm = odometerInput.toDouble(), odometerBaselineDateMs = System.currentTimeMillis())) }
                }) { Text(stringResource(R.string.prevention_maintenance_odometer_save)) }
            } else {
                Text(String.format(Locale.FRANCE, stringResource(R.string.prevention_maintenance_odometerFormat), odometer), fontSize = 13.sp, color = ViimColors.muted)
            }
            tasks.forEach { task ->
                val status = MaintenanceStatus.compute(task, odometer)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(task.kind.titleRes), fontWeight = FontWeight.SemiBold)
                        Text(statusText(status), fontSize = 12.sp, color = statusColor(status))
                    }
                    if (odometer != null) TextButton(onClick = { scope.launch { graph.maintenance.markServiced(task.kind, odometer); tasks = graph.maintenance.tasks() } }) {
                        Text(stringResource(R.string.prevention_maintenance_markDone))
                    }
                }
            }
        }

        // Bon plan partenaire sous Entretien (jamais en tête, zéro animation)
        sponsoredAd?.let { ad ->
            SponsoredSlotCard(
                partnerName = ad.partnerName,
                title = ad.title,
                body = ad.body,
                ctaLabel = ad.ctaLabel,
                badgeLabel = stringResource(R.string.sponsored_badge),
                hideLabel = stringResource(R.string.sponsored_hide30Days),
                onOpen = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ad.ctaUrl))) }
                },
                onHide30Days = { graph.sponsoredRepository.hideFor30Days(ad.id) }
            )
        }

        // Défi actif : parmi les 5 derniers trajets fiables, ceux sans excès de vitesse (note Vitesse >= 90).
        val challenge = state.recentTrips.take(5).count { it.isTrustedForDisplay && (it.speedScore ?: 0) >= 90 }
        Surface(color = Color(0xFFEFFAF3), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.EmojiEvents, null, tint = ViimColors.green, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.prevention_challenge_title), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ViimColors.green, modifier = Modifier.weight(1f))
                    ViimChip(stringResource(if (challenge >= 5) R.string.prevention_challenge_done else R.string.prevention_challenge_active), if (challenge >= 5) ChipStyle.SUCCESS else ChipStyle.NEUTRAL)
                }
                Text(stringResource(R.string.prevention_challenge_detail), fontSize = 12.sp, color = ViimColors.muted)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(5) { index ->
                        Surface(shape = androidx.compose.foundation.shape.CircleShape, color = if (index < challenge) ViimColors.green else Color(0xFFDDEFE4), modifier = Modifier.size(14.dp)) {}
                    }
                    Spacer(Modifier.weight(1f))
                    Text(stringResource(R.string.prevention_challenge_progressFormat, challenge, 5), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ViimColors.muted)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun CuratedRiskZoneRow(item: NearbyRiskZone, showDivider: Boolean) {
    val z = item.zone
    val (sevRes, sevStyle) = when (z.severity) {
        "critical" -> R.string.prevention_zones_severity_critical to ChipStyle.DANGER
        "high" -> R.string.prevention_zones_severity_high to ChipStyle.WARNING
        else -> R.string.prevention_zones_severity_medium to ChipStyle.NEUTRAL
    }
    val distLabel = item.distanceMeters?.let { d ->
        if (d < 1000.0) String.format(Locale.FRANCE, stringResource(R.string.prevention_zones_distanceMeters), d)
        else String.format(Locale.FRANCE, stringResource(R.string.prevention_zones_distanceKm), d / 1000.0)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "${z.title} · ${z.city}",
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = ViimColors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            distLabel?.let {
                Text(it, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ViimColors.navy)
            }
            ViimChip(stringResource(sevRes), sevStyle)
        }
        Text(item.tip, fontSize = 12.sp, color = ViimColors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            stringResource(if (z.isOfficialAggregated) R.string.companion_source_official else R.string.companion_source_toVerify),
            fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ViimColors.muted
        )
        if (z.source.isNotBlank()) {
            Text(z.source, fontSize = 11.sp, color = ViimColors.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (showDivider) HorizontalDivider(color = ViimColors.cardBorder)
    }
}

private val MaintenanceTaskKind.titleRes get() = when (this) {
    MaintenanceTaskKind.OIL -> R.string.prevention_maintenance_oil; MaintenanceTaskKind.BRAKES -> R.string.prevention_maintenance_brakes
    MaintenanceTaskKind.TIRES -> R.string.prevention_maintenance_tires; MaintenanceTaskKind.CHAIN -> R.string.prevention_maintenance_chain
}

@Composable private fun statusText(s: MaintenanceStatus): String = when (s) {
    MaintenanceStatus.NeedsOdometer -> stringResource(R.string.prevention_maintenance_status_needsOdometer)
    MaintenanceStatus.NotTracked -> stringResource(R.string.prevention_maintenance_status_notTracked)
    is MaintenanceStatus.Ok -> String.format(Locale.FRANCE, stringResource(R.string.prevention_maintenance_status_okFormat), s.remainingKm)
    is MaintenanceStatus.DueSoon -> String.format(Locale.FRANCE, stringResource(R.string.prevention_maintenance_status_dueSoonFormat), s.remainingKm)
    is MaintenanceStatus.Overdue -> String.format(Locale.FRANCE, stringResource(R.string.prevention_maintenance_status_overdueFormat), s.kmOverdue)
}

private fun statusColor(s: MaintenanceStatus) = when (s) {
    is MaintenanceStatus.Overdue -> ViimColors.danger; is MaintenanceStatus.DueSoon -> ViimColors.warningText
    is MaintenanceStatus.Ok -> ViimColors.success; else -> ViimColors.muted
}
