package com.yamstack.viim.ui.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.diagnostics.CollectionHealthState
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.location.LocationTrackingService
import com.yamstack.viim.safety.*
import com.yamstack.viim.sensors.CompanionApproachAlert
import com.yamstack.viim.sensors.RoadConditionAlert
import com.yamstack.viim.sensors.RoadConditionEvaluation
import com.yamstack.viim.sensors.VehicleModeMismatchAlert
import com.yamstack.viim.trip.*
import com.yamstack.viim.ui.ViimFormat
import com.yamstack.viim.ui.design.*
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.util.Locale

/** Portage de `AccueilView.swift`. */
@Composable
fun AccueilScreen(
    readiness: LocationReadiness,
    snapshot: ProtectionReadinessSnapshot,
    onRefreshPermissions: () -> Unit,
    onOpenTrip: (StoredTrip) -> Unit,
    onOpenAllTrips: () -> Unit,
    onOpenProfile: (VehicleType?) -> Unit,
    onOpenPrevention: () -> Unit = {}
) {
    val context = LocalContext.current
    val graph = context.viim
    val profile by graph.profiles.profile.collectAsState()
    val trips by graph.tripManager.state.collectAsState()
    val phase by LocationTrackingService.phase.collectAsState()
    val activeTrip by LocationTrackingService.activeTripSnapshot.collectAsState()
    val latest by LocationTrackingService.latestLocation.collectAsState()
    val modeAlert by graph.vehicleModeDetector.mismatchAlert.collectAsState()
    val approachAlert by graph.roadCompanionEngine.activeApproachAlert.collectAsState()
    val weatherEval by graph.roadConditionsEngine.evaluation.collectAsState()
    val weatherAlert by graph.roadConditionsEngine.activeAlert.collectAsState()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Horloge à la seconde seulement pendant un trajet : au repos, l'Accueil ne se redessine pas.
    LaunchedEffect(phase) {
        nowMs = System.currentTimeMillis()
        while (phase != TripPhase.IDLE) { delay(1_000); nowMs = System.currentTimeMillis() }
    }
    val speed = remember(latest, nowMs) { LocationTrackingService.currentSpeedKmh(nowMs) }
    val lastOutcome = remember(trips) { graph.tripManager.lastPersistenceOutcome }

    val companions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        graph.profiles.companionPermissionsAsked = true
        ViimDiagnostics.log("permissions.companions " + result.entries.joinToString(" ") { "${it.key.substringAfterLast('.')}=${it.value}" })
        graph.motion.start { ViimDiagnostics.log("motion.updates.unavailable") }
        onRefreshPermissions()
    }
    val missingCompanions = remember(readiness) { companionPermissions().filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED } }
    val foreground = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        graph.profiles.locationPermissionAsked = true; onRefreshPermissions()
        LocationTrackingService.start(context, "permissionGranted")
    }
    LaunchedEffect(readiness, missingCompanions) {
        if (missingCompanions.isNotEmpty() && !graph.profiles.companionPermissionsAsked && LocationTrackingService.hasFineLocation(context))
            companions.launch(missingCompanions.toTypedArray())
    }
    val background = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onRefreshPermissions() }
    val openSettings = {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        HomeHero(profile?.firstName, profile?.vehicle, readiness, nowMs, onOpenProfile = { onOpenProfile(null) })

        weatherAlert?.let { alert ->
            WeatherAlertBanner(alert = alert, onDismiss = { graph.roadConditionsEngine.dismissAlert() })
        }

        approachAlert?.let { alert ->
            CompanionApproachBanner(
                alert = alert,
                onDismiss = { graph.roadCompanionEngine.dismissApproachAlert() }
            )
        }

        modeAlert?.let { alert ->
            VehicleModeMismatchBanner(
                alert = alert,
                onChangeVehicle = { target ->
                    graph.vehicleModeDetector.dismiss()
                    onOpenProfile(target)
                },
                onIgnore = { graph.vehicleModeDetector.dismiss() }
            )
        }

        if (snapshot.collectionHealth.isBackgroundCaptureStalled) CollectionStalledBanner(openSettings)

        if (readiness != LocationReadiness.READY) {
            ViimCard {
                Text(stringResource(readiness.headline), fontWeight = FontWeight.Bold, color = ViimColors.text)
                Text(stringResource(readiness.detail), fontSize = 13.sp, color = ViimColors.muted)
                when (readiness) {
                    LocationReadiness.PERMISSION_NOT_DETERMINED, LocationReadiness.PRECISE_LOCATION_DISABLED -> Button(onClick = {
                        foreground.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }) { Text(stringResource(R.string.home_monitoring_permission_action)) }
                    LocationReadiness.FOREGROUND_ONLY -> Button(onClick = {
                        if (Build.VERSION.SDK_INT >= 29) background.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else openSettings()
                    }) { Text(stringResource(R.string.home_monitoring_background_action)) }
                    LocationReadiness.PERMISSION_DENIED, LocationReadiness.PERMISSION_RESTRICTED -> OutlinedButton(onClick = openSettings) {
                        Text(stringResource(R.string.home_monitoring_background_openSettings))
                    }
                    else -> {}
                }
            }
        }

        if (lastOutcome is TripPersistenceOutcome.Rejected || lastOutcome is TripPersistenceOutcome.FailedRetryable) {
            CaptureOutcomeCard(lastOutcome)
        }

        if (phase != TripPhase.IDLE) {
            ViimCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.home_activeTrip_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    ViimChip(stringResource(phase.statusRes), if (phase == TripPhase.STOPPING) ChipStyle.WARNING else ChipStyle.SUCCESS)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        speed?.let { ViimFormat.speed(context, it) } ?: "--",
                        stringResource(R.string.home_metric_speed_label),
                        Modifier.weight(1f),
                        ViimColors.navy
                    )
                    MetricTile(
                        activeTrip?.let { ViimFormat.distance(context, it.distanceMeters / 1000.0) } ?: "0,0 km",
                        stringResource(R.string.home_metric_distance_label),
                        Modifier.weight(1f)
                    )
                    MetricTile(
                        activeTrip?.let { ViimFormat.duration(context, maxOf(0L, (nowMs - it.startedAtMs) / 1000L)) } ?: "0 min",
                        stringResource(R.string.home_metric_duration_label),
                        Modifier.weight(1f)
                    )
                }
            }
        }

        WeatherConditionsCompactRow(eval = weatherEval, onClick = onOpenPrevention)

        VehicleTrackingCard(profile)

        DailySummaryCard(trips.todaySummary, trips.hasPersistenceError)

        SectionTitle(stringResource(R.string.home_recentTrips_title)) {
            if (trips.recentTrips.isNotEmpty()) TextButton(onClick = onOpenAllTrips) { Text(stringResource(R.string.home_todayTrips_viewAll)) }
        }
        if (trips.recentTrips.isEmpty()) ViimCard {
            Text(stringResource(R.string.home_recentTrips_empty_title), fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.home_recentTrips_empty_detail), fontSize = 13.sp, color = ViimColors.muted)
        } else trips.recentTrips.take(3).forEach { TripCard(it) { onOpenTrip(it) } }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun HomeHero(
    firstName: String?,
    vehicle: VehicleType?,
    readiness: LocationReadiness,
    nowMs: Long,
    onOpenProfile: () -> Unit
) {
    val greeting = if (LocalTime.now().hour < 18) R.string.home_greeting_morning else R.string.home_greeting_evening
    val isReady = readiness == LocationReadiness.READY
    GradientHeroCard {
        SunriseHorizon(vehicleType = vehicle, modifier = Modifier.matchParentSize())
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.ExtraBold)) {
                            append(stringResource(R.string.home_hero_brand))
                        }
                        withStyle(SpanStyle(color = ViimColors.laterite, fontWeight = FontWeight.ExtraBold)) {
                            append(".")
                        }
                    },
                    fontSize = 24.sp,
                    modifier = Modifier.weight(1f)
                )
                val pillBg = if (isReady) ViimColors.success.copy(alpha = 0.25f) else ViimColors.gold.copy(alpha = 0.25f)
                val pillFg = if (isReady) Color(0xFFB7F4D8) else Color(0xFFFFE59E)
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(pillBg).padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(pillFg))
                    Text(
                        stringResource(if (isReady) R.string.home_hero_readiness_ready else R.string.home_hero_readiness_attention),
                        color = pillFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                IconButton(onClick = onOpenProfile, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.AccountCircle, stringResource(R.string.profile_open), tint = Color.White)
                }
            }
            Text(ViimFormat.shortDate(nowMs), fontSize = 12.sp, color = Color.White.copy(alpha = 0.74f))
            Text(
                "${stringResource(greeting)}, ${firstName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.home_greeting_defaultName)}",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(stringResource(R.string.home_hero_tagline), fontSize = 13.sp, color = Color.White.copy(alpha = 0.86f))
        }
    }
}

@Composable
private fun WeatherConditionsCompactRow(eval: RoadConditionEvaluation, onClick: () -> Unit) {
    val hazard = eval.primary
    val highlight = !eval.isOfflineFallback && hazard.isAtLeastModerate
    val bgColor = when {
        !highlight -> Color.White
        hazard.severity == "critical" -> Color(0xFFFFF2F2)
        hazard.severity == "high" -> Color(0xFFFFF8EC)
        else -> Color(0xFFF3F8FF)
    }
    val tint = when {
        !highlight -> ViimColors.navy
        hazard.severity == "critical" -> ViimColors.danger
        hazard.severity == "high" -> ViimColors.warningText
        else -> ViimColors.blue
    }
    val border = if (highlight) tint.copy(alpha = 0.35f) else ViimColors.cardBorder
    val icon = when (hazard.id) {
        "thunderstorm" -> Icons.Default.Thunderstorm
        "freezing_rain_ice", "snow_accumulation", "extreme_cold_ca" -> Icons.Default.AcUnit
        "heavy_rain_flood", "moderate_rain" -> Icons.Default.WaterDrop
        "harmattan_dust_bf", "fog_low_visibility", "strong_wind_gusts" -> Icons.Default.Air
        "night_low_light" -> Icons.Default.DarkMode
        "extreme_heat_bf" -> Icons.Default.WbSunny
        else -> Icons.Default.WbSunny
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(tint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(hazard.title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ViimColors.text, modifier = Modifier.weight(1f, fill = false))
                    eval.tempC?.let {
                        Text("· ${it.toInt()} °C", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tint)
                    }
                    Spacer(Modifier.weight(1f))
                    if (eval.isOfflineFallback) {
                        ViimChip(stringResource(R.string.weather_offline_chip), ChipStyle.NEUTRAL)
                    } else {
                        Icon(Icons.Default.ChevronRight, null, tint = ViimColors.muted)
                    }
                }
                Text(hazard.advice, fontSize = 12.sp, color = ViimColors.muted)
            }
        }
    }
}

@Composable
private fun WeatherAlertBanner(alert: RoadConditionAlert, onDismiss: () -> Unit) {
    val isCritical = alert.severity == "critical"
    val borderColor = if (isCritical) ViimColors.danger.copy(alpha = 0.45f) else ViimColors.warning.copy(alpha = 0.45f)
    val bgColor = if (isCritical) Color(0xFFFFF2F2) else Color(0xFFFFF8EC)
    val tint = if (isCritical) ViimColors.danger else ViimColors.warningText
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.Warning, null, tint = tint)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${alert.title} · ${alert.metricLabel}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = tint)
                Text(alert.advice, fontSize = 12.sp, color = ViimColors.text)
            }
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.weather_alert_dismiss), fontWeight = FontWeight.Bold, color = tint)
            }
        }
    }
}

@Composable
private fun CompanionApproachBanner(alert: CompanionApproachAlert, onDismiss: () -> Unit) {
    val isCritical = alert.severity == "critical"
    val borderColor = if (isCritical) ViimColors.danger.copy(alpha = 0.45f) else ViimColors.warning.copy(alpha = 0.45f)
    val bgColor = if (isCritical) Color(0xFFFFF2F2) else Color(0xFFFFF8EC)
    val tint = if (isCritical) ViimColors.danger else ViimColors.warningText
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.Warning, null, tint = tint)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.home_companionApproach_title), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = tint)
                    Text(
                        String.format(Locale.FRANCE, stringResource(R.string.home_companionApproach_distanceMeters), alert.distanceMeters),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = tint
                    )
                }
                Text(alert.zoneTitle, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ViimColors.text)
                Text(
                    stringResource(if (alert.sourceStatus == "officiel_agrege") R.string.companion_source_official else R.string.companion_source_toVerify),
                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ViimColors.muted
                )
                Text(alert.tip, fontSize = 12.sp, color = ViimColors.text)
            }
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.home_companionApproach_dismiss), fontWeight = FontWeight.Bold, color = tint)
            }
        }
    }
}

@Composable
private fun VehicleModeMismatchBanner(
    alert: VehicleModeMismatchAlert,
    onChangeVehicle: (VehicleType?) -> Unit,
    onIgnore: () -> Unit
) {
    val detectedLabel = stringResource(
        when (alert.detectedMode) {
            "moto" -> R.string.home_modeMismatch_mode_moto
            "voiture" -> R.string.home_modeMismatch_mode_voiture
            "velo" -> R.string.home_modeMismatch_mode_velo
            else -> R.string.home_modeMismatch_mode_pieton
        }
    )
    val declaredLabel = stringResource(alert.declaredVehicle.titleResource)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFFFFF8EC),
        border = BorderStroke(1.dp, ViimColors.warning.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.SwapHoriz, null, tint = ViimColors.warningText)
                Text(stringResource(R.string.home_modeMismatch_title), fontWeight = FontWeight.Bold, color = ViimColors.warningText, fontSize = 14.sp)
            }
            Text(
                stringResource(R.string.home_modeMismatch_detail, declaredLabel, detectedLabel),
                fontSize = 13.sp,
                color = ViimColors.text
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                alert.detectedVehicleType?.let { target ->
                    Button(
                        onClick = { onChangeVehicle(target) },
                        colors = ButtonDefaults.buttonColors(containerColor = ViimColors.navy),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) { Text(stringResource(R.string.home_modeMismatch_action_change), fontSize = 13.sp) }
                }
                OutlinedButton(
                    onClick = onIgnore,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) { Text(stringResource(R.string.home_modeMismatch_action_ignore), fontSize = 13.sp) }
            }
        }
    }
}

@Composable
private fun VehicleTrackingCard(profile: com.yamstack.viim.profile.UserProfile?) {
    val vehicle = profile?.vehicle
    val photo = com.yamstack.viim.vehicle.VehiclePhotoCatalog.resolve(profile)
    ViimCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            com.yamstack.viim.vehicle.VehiclePhotoThumbnail(vehicle ?: VehicleType.MOTO, photo)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.home_vehicle_title), fontSize = 12.sp, color = ViimColors.muted)
                val name = profile?.let { p -> listOf(p.vehicleBrand, p.vehicleModel).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { null } }
                Text((name ?: vehicle?.let { stringResource(it.titleResource) } ?: stringResource(R.string.home_vehicle_empty)).uppercase(), fontWeight = FontWeight.Bold, color = ViimColors.text)
                profile?.vehicleYear?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 12.sp, color = ViimColors.muted) }
            }
        }
    }
}

@Composable
private fun CaptureOutcomeCard(outcome: TripPersistenceOutcome) {
    val (title, detail, tint) = when (outcome) {
        TripPersistenceOutcome.Persisted -> Triple(R.string.home_capture_persisted_title, R.string.home_capture_persisted_detail, ViimColors.success)
        TripPersistenceOutcome.Duplicate -> Triple(R.string.home_capture_persisted_title, R.string.home_capture_duplicate_detail, ViimColors.success)
        is TripPersistenceOutcome.Rejected -> Triple(R.string.home_capture_rejected_title, R.string.home_capture_rejected_detail, ViimColors.warningText)
        is TripPersistenceOutcome.FailedRetryable -> Triple(R.string.home_capture_retry_title, R.string.home_capture_retry_detail, ViimColors.danger)
    }
    ViimCard {
        Text(stringResource(title), fontWeight = FontWeight.Bold, color = tint)
        Text(stringResource(detail), fontSize = 13.sp, color = ViimColors.text)
    }
}

@Composable
private fun DailySummaryCard(summary: DrivingSummary, error: Boolean) {
    val context = LocalContext.current
    val scoreValue = TripMetricsCalculator.summaryScoreMetric(summary).value
    val costText = summary.fuelCostMinorUnits?.let { amount ->
        summary.fuelCurrency?.let { currency -> ViimFormat.approxMoney(amount, currency) }
    } ?: "—"

    ViimCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.home_summary_title), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ViimColors.text, modifier = Modifier.weight(1f))
            when {
                error -> ViimChip(stringResource(R.string.home_summary_persistenceError), ChipStyle.NEUTRAL)
                summary.candidateTripCount == 0 -> ViimChip(stringResource(R.string.home_summary_waiting), ChipStyle.NEUTRAL)
                summary.excludedTripCount > 0 -> ViimChip(stringResource(R.string.home_summary_partial), ChipStyle.WARNING)
                else -> ViimChip(stringResource(R.string.home_summary_status), ChipStyle.SUCCESS)
            }
        }
        HorizontalDivider(color = ViimColors.cardBorder)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile(summary.includedTripCount.toString(), stringResource(R.string.home_metric_trips_label), Modifier.weight(1f))
            MetricTile(ViimFormat.distance(context, summary.totalKm), stringResource(R.string.home_metric_distance_label), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile(ViimFormat.score(context, scoreValue), stringResource(R.string.home_metric_score_label), Modifier.weight(1f), ViimColors.blue)
            MetricTile(costText, stringResource(R.string.home_metric_cost_label), Modifier.weight(1f), ViimColors.green)
        }
    }
}

@Composable
fun TripCard(trip: StoredTrip, onClick: () -> Unit) {
    val context = LocalContext.current
    val tint = trip.vehicleType.tint
    val costText = trip.fuel?.fuelCostMinorUnits?.let { amount ->
        trip.fuelCurrency?.let { cur -> ViimFormat.approxMoney(amount, cur) }
    }
    VehicleAccentTripCard(accentColor = tint, onClick = onClick) {
        Box(
            modifier = Modifier.size(38.dp).clip(CircleShape).background(tint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(trip.vehicleType.icon, null, tint = tint, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(ViimFormat.tripDate(trip.startMs), fontWeight = FontWeight.Bold, color = ViimColors.text, fontSize = 14.sp)
            Text("${ViimFormat.distance(context, trip.distanceKm)} · ${ViimFormat.duration(context, trip.durationSec)}", fontSize = 12.sp, color = ViimColors.muted)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(ViimFormat.score(context, trip.score), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = ViimColors.blue)
            costText?.let {
                Text(it, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ViimColors.green)
            } ?: when (trip.confidence) {
                com.yamstack.viim.core.QualityConfidence.RELIABLE -> Unit
                com.yamstack.viim.core.QualityConfidence.PARTIAL -> ViimChip(stringResource(R.string.home_recentTrips_partial), ChipStyle.WARNING)
                else -> ViimChip(stringResource(R.string.home_recentTrips_needsReview), ChipStyle.NEUTRAL)
            }
        }
    }
}

/** Portage de `HomeStatusPresenter.collectionHealth`. */
fun collectionHealthPresentation(state: CollectionHealthState): Pair<Int, Color> = when (state) {
    CollectionHealthState.Unavailable -> R.string.collection_health_unavailable to ViimColors.danger
    is CollectionHealthState.ConfigurationRequired -> state.readiness.status to
        (if (state.readiness in setOf(LocationReadiness.PERMISSION_DENIED, LocationReadiness.PERMISSION_RESTRICTED)) ViimColors.danger else ViimColors.warning)
    is CollectionHealthState.PersistenceAtRisk -> R.string.collection_health_persistenceRisk to ViimColors.danger
    is CollectionHealthState.ProbableDataLoss -> R.string.collection_health_probableLoss to ViimColors.danger
    is CollectionHealthState.ReceivingFreshSamples -> R.string.collection_health_fresh to ViimColors.success
    is CollectionHealthState.RecentlyObserved -> R.string.collection_health_recent to ViimColors.blue
    is CollectionHealthState.ClockUntrusted -> R.string.collection_health_clockUntrusted to ViimColors.warning
    is CollectionHealthState.NoRecentEvidence -> R.string.collection_health_noRecentEvidence to ViimColors.warning
    CollectionHealthState.AwaitingFirstEvidence -> R.string.collection_health_awaitingEvidence to ViimColors.blue
}

@Composable
private fun CollectionStalledBanner(onOpenSettings: () -> Unit) {
    Surface(onClick = onOpenSettings, color = ViimColors.danger, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Warning, null, tint = Color.White)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.home_collectionStalled_title), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                Text(stringResource(R.string.home_collectionStalled_detail), fontSize = 12.sp, color = Color.White.copy(alpha = 0.92f))
                Text(stringResource(R.string.home_collectionStalled_action), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

val TripPhase.statusRes: Int get() = when (this) {
    TripPhase.IDLE -> R.string.location_trip_idle; TripPhase.STARTING -> R.string.location_trip_starting
    TripPhase.ACTIVE -> R.string.location_trip_active; TripPhase.STOPPING -> R.string.location_trip_stopping
}

val LocationReadiness.headline: Int get() = when (this) {
    LocationReadiness.READY -> R.string.home_monitoring_title
    LocationReadiness.FOREGROUND_ONLY -> R.string.home_monitoring_background_headline
    LocationReadiness.PERMISSION_NOT_DETERMINED, LocationReadiness.PERMISSION_DENIED, LocationReadiness.PERMISSION_RESTRICTED -> R.string.home_monitoring_readiness_permissionHeadline
    LocationReadiness.PRECISE_LOCATION_DISABLED -> R.string.home_monitoring_readiness_preciseHeadline
    LocationReadiness.BACKGROUND_REFRESH_DISABLED, LocationReadiness.BACKGROUND_REFRESH_RESTRICTED -> R.string.home_monitoring_readiness_refreshHeadline
    LocationReadiness.PASSIVE_WAKEUP_PENDING -> R.string.home_monitoring_readiness_wakeupHeadline
}
val LocationReadiness.status: Int get() = when (this) {
    LocationReadiness.READY -> R.string.home_monitoring_status_passiveWakeup
    LocationReadiness.PERMISSION_NOT_DETERMINED -> R.string.location_permission_notDetermined
    LocationReadiness.PERMISSION_DENIED -> R.string.location_permission_denied
    LocationReadiness.PERMISSION_RESTRICTED -> R.string.location_permission_restricted
    LocationReadiness.FOREGROUND_ONLY -> R.string.location_permission_whenInUse
    LocationReadiness.PRECISE_LOCATION_DISABLED -> R.string.home_monitoring_readiness_preciseStatus
    LocationReadiness.BACKGROUND_REFRESH_DISABLED -> R.string.home_monitoring_readiness_refreshDisabledStatus
    LocationReadiness.BACKGROUND_REFRESH_RESTRICTED -> R.string.home_monitoring_readiness_refreshRestrictedStatus
    LocationReadiness.PASSIVE_WAKEUP_PENDING -> R.string.home_monitoring_readiness_wakeupStatus
}
val LocationReadiness.detail: Int get() = when (this) {
    LocationReadiness.READY -> R.string.home_monitoring_passive_detail
    LocationReadiness.PERMISSION_NOT_DETERMINED -> R.string.home_monitoring_permission_detail
    LocationReadiness.PERMISSION_DENIED, LocationReadiness.PERMISSION_RESTRICTED -> R.string.home_monitoring_denied_detail
    LocationReadiness.FOREGROUND_ONLY -> R.string.home_monitoring_whenInUse_detail
    LocationReadiness.PRECISE_LOCATION_DISABLED -> R.string.home_monitoring_readiness_preciseDetail
    LocationReadiness.BACKGROUND_REFRESH_DISABLED, LocationReadiness.BACKGROUND_REFRESH_RESTRICTED -> R.string.home_monitoring_readiness_refreshDetail
    LocationReadiness.PASSIVE_WAKEUP_PENDING -> R.string.home_monitoring_readiness_wakeupDetail
}

private fun companionPermissions(): List<String> = buildList {
    if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACTIVITY_RECOGNITION)
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}
