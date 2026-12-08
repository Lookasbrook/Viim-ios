package com.yamstack.viim.ui.prevention

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.location.LocationTrackingService
import com.yamstack.viim.maintenance.*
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
    val region = PreventionRegion.classify(latest, System.currentTimeMillis())
    var tasks by remember { mutableStateOf<List<MaintenanceTaskState>>(emptyList()) }
    val odometer = profile?.odometerBaselineKm?.let { base ->
        base + state.recentTrips.filter { it.includedInSummary && it.startMs >= (profile?.odometerBaselineDateMs ?: 0) }.sumOf { it.distanceKm }
    }
    LaunchedEffect(profile?.vehicle) { profile?.let { tasks = graph.maintenance.configure(it.vehicle) } }
    var odometerInput by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.prevention_title), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = ViimColors.green)
        Text(stringResource(R.string.prevention_hero_detail), color = ViimColors.muted)

        ViimCard {
            when (region) {
                PreventionRegion.BURKINA -> {
                    Row { Text(stringResource(R.string.prevention_dangerZones_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); ViimChip(stringResource(R.string.prevention_dangerZones_referenceChip), ChipStyle.NEUTRAL) }
                    Text(stringResource(R.string.prevention_dangerZones_source), fontSize = 12.sp, color = ViimColors.muted)
                    Zone(R.string.prevention_zone_jeunes, R.string.prevention_zone_rank1, ViimColors.red)
                    Zone(R.string.prevention_zone_insurrection, R.string.prevention_zone_rank2, ViimColors.red)
                    Zone(R.string.prevention_zone_bassawarga, R.string.prevention_zone_rank3, ViimColors.warning)
                    Text(stringResource(R.string.prevention_dangerZones_upcoming), fontSize = 12.sp, color = ViimColors.muted)
                }
                PreventionRegion.CANADA -> {
                    Row { Text(stringResource(R.string.prevention_dangerZones_canada_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); ViimChip(stringResource(R.string.prevention_dangerZones_referenceChip), ChipStyle.NEUTRAL) }
                    Text(stringResource(R.string.prevention_dangerZones_canada_source), fontSize = 12.sp, color = ViimColors.muted)
                    Zone(R.string.prevention_zone_canada_blackIce, R.string.prevention_zone_canada_blackIce_season, ViimColors.red)
                    Zone(R.string.prevention_zone_canada_wildlife, R.string.prevention_zone_canada_wildlife_season, ViimColors.red)
                    Zone(R.string.prevention_zone_canada_construction, R.string.prevention_zone_canada_construction_season, ViimColors.warning)
                    Zone(R.string.prevention_zone_canada_school, R.string.prevention_zone_canada_school_season, ViimColors.warning)
                    Text(stringResource(R.string.prevention_dangerZones_canada_upcoming), fontSize = 12.sp, color = ViimColors.muted)
                }
                PreventionRegion.OUTSIDE -> {
                    Row { Text(stringResource(R.string.prevention_dangerZones_outside_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); ViimChip(stringResource(R.string.prevention_dangerZones_outside_chip), ChipStyle.NEUTRAL) }
                    Text(stringResource(R.string.prevention_dangerZones_outside_detail), fontSize = 13.sp)
                }
                PreventionRegion.UNKNOWN -> {
                    Row { Text(stringResource(R.string.prevention_dangerZones_outside_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); ViimChip(stringResource(R.string.prevention_dangerZones_unknown_chip), ChipStyle.WARNING) }
                    Text(stringResource(R.string.prevention_dangerZones_unknown_detail), fontSize = 13.sp)
                }
            }
        }

        SectionTitle(stringResource(R.string.prevention_road_title))
        ViimCard {
            StatusRow(Icons.Default.WaterDrop, stringResource(R.string.prevention_weather_rainySeason_generic), stringResource(R.string.prevention_weather_rainySeason_advice), ViimColors.blue)
            if (region == PreventionRegion.BURKINA) StatusRow(Icons.Default.Air, stringResource(R.string.prevention_weather_harmattan), stringResource(R.string.prevention_weather_harmattan_advice), ViimColors.warning)
            if (region == PreventionRegion.CANADA) StatusRow(Icons.Default.AcUnit, stringResource(R.string.prevention_weather_winter), stringResource(R.string.prevention_weather_winter_advice), ViimColors.blue)
            StatusRow(Icons.Default.DarkMode, stringResource(R.string.prevention_weather_night), stringResource(R.string.prevention_weather_night_advice), ViimColors.navy, showDivider = false)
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
        // Défi actif : parmi les 5 derniers trajets fiables, ceux sans excès de vitesse (score vitesse ≥ 90).
        val challenge = state.recentTrips.take(5).count { it.isTrustedForDisplay && (it.speedScore ?: 0) >= 90 }
        Surface(color = Color(0xFFEFFAF3), shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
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

@Composable private fun Zone(title: Int, detail: Int, tint: Color) =
    StatusRow(Icons.Default.Warning, stringResource(title), stringResource(detail), tint)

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
    is MaintenanceStatus.Overdue -> ViimColors.danger; is MaintenanceStatus.DueSoon -> ViimColors.warning
    is MaintenanceStatus.Ok -> ViimColors.success; else -> ViimColors.muted
}
