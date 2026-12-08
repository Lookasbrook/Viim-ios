package com.yamstack.viim.ui.home

import com.yamstack.viim.diagnostics.CollectionHealthState

import android.Manifest
import com.yamstack.viim.diagnostics.ViimDiagnostics
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.location.LocationPermissionState
import com.yamstack.viim.location.LocationTrackingService
import com.yamstack.viim.safety.*
import com.yamstack.viim.trip.*
import com.yamstack.viim.ui.ViimFormat
import com.yamstack.viim.ui.design.*
import kotlinx.coroutines.delay
import java.time.LocalTime

/** Portage de `AccueilView.swift`. */
@Composable
fun AccueilScreen(readiness: LocationReadiness, snapshot: ProtectionReadinessSnapshot, onRefreshPermissions: () -> Unit,
                  onOpenTrip: (StoredTrip) -> Unit, onOpenAllTrips: () -> Unit, onOpenProfile: () -> Unit) {
    val context = LocalContext.current
    val graph = context.viim
    val profile by graph.profiles.profile.collectAsState()
    val trips by graph.tripManager.state.collectAsState()
    val phase by LocationTrackingService.phase.collectAsState()
    val latest by LocationTrackingService.latestLocation.collectAsState()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); nowMs = System.currentTimeMillis() } }
    val speed = remember(latest, nowMs) { LocationTrackingService.currentSpeedKmh(nowMs) }
    val lastOutcome = remember(trips) { graph.tripManager.lastPersistenceOutcome }

    val companions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        graph.profiles.companionPermissionsAsked = true
        ViimDiagnostics.log("permissions.companions " + result.entries.joinToString(" ") { "${it.key.substringAfterLast('.')}=${it.value}" })
        graph.motion.start { ViimDiagnostics.log("motion.updates.unavailable") }
        onRefreshPermissions()
    }
    // Reconnaissance d'activité (Android 10+) et notifications (Android 13+) : sans elles, aucune preuve de
    // mouvement n'est collectée et la notification de suivi reste masquée.
    val missingCompanions = remember(readiness) { companionPermissions().filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED } }
    val foreground = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        graph.profiles.locationPermissionAsked = true; onRefreshPermissions()
        LocationTrackingService.start(context, "permissionGranted")
        val missing = companionPermissions().filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (LocationTrackingService.hasFineLocation(context) && missing.isNotEmpty()) companions.launch(missing.toTypedArray())
    }
    // Installations antérieures : une seule demande, une fois la localisation accordée.
    LaunchedEffect(readiness, missingCompanions) {
        if (missingCompanions.isNotEmpty() && !graph.profiles.companionPermissionsAsked && LocationTrackingService.hasFineLocation(context))
            companions.launch(missingCompanions.toTypedArray())
    }
    val background = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onRefreshPermissions() }
    val openSettings = {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.home_title), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = ViimColors.navy, modifier = Modifier.weight(1f))
            IconButton(onClick = onOpenProfile) { Icon(Icons.Default.AccountCircle, stringResource(R.string.profile_open), tint = ViimColors.navy) }
        }
        HomeHero(profile?.firstName)

        // Bannière non masquable (incident 2026-08-20) : blocage système + conduite récurrente prouvée.
        if (snapshot.collectionHealth.isBackgroundCaptureStalled) CollectionStalledBanner(openSettings)

        VehicleTrackingCard(profile, tripStatus(snapshot, phase), tripTone(snapshot))

        ViimCard {
            Text(stringResource(readiness.headline), fontWeight = FontWeight.Bold, color = ViimColors.text)
            Text(stringResource(readiness.detail), fontSize = 13.sp, color = ViimColors.muted)
            if (speed != null) Text(ViimFormat.speed(context, speed), fontWeight = FontWeight.Bold, color = ViimColors.blue)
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

        lastOutcome?.let { CaptureOutcomeCard(it) }

        if (phase != TripPhase.IDLE) ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.home_activeTrip_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                ViimChip(stringResource(phase.statusRes), if (phase == TripPhase.STOPPING) ChipStyle.WARNING else ChipStyle.SUCCESS)
            }
            if (speed != null) Text(ViimFormat.speed(context, speed), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = ViimColors.navy)
        }

        DailySummaryCard(trips.todaySummary, trips.hasPersistenceError)

        ViimCard {
            StatusRow(Icons.Default.LocationOn, stringResource(R.string.home_status_tripDetection), stringResource(tripStatus(snapshot, phase)), tripTone(snapshot).fg)
            val (healthText, healthTint) = collectionHealthPresentation(snapshot.collectionHealth.state)
            StatusRow(Icons.Default.MonitorHeart, stringResource(R.string.home_status_collectionHealth), stringResource(healthText), healthTint)
            StatusRow(Icons.Default.Warning, stringResource(R.string.home_status_collisionDetection), stringResource(R.string.home_status_collisionDetection_unavailable), ViimColors.warning)
            val (alertText, alertTint) = when (val a = snapshot.manualAlerts) {
                ManualAlertProtection.Unavailable -> R.string.home_status_familyAlert_unavailable to ViimColors.danger
                ManualAlertProtection.NotConfigured -> R.string.home_status_familyAlert_empty to ViimColors.warning
                is ManualAlertProtection.NeedsCorrection -> R.string.home_status_familyAlert_unavailable to ViimColors.warning
                is ManualAlertProtection.ConfiguredUnverified -> R.string.home_status_familyAlert_unverified to ViimColors.blue
            }
            StatusRow(Icons.Default.People, stringResource(R.string.home_status_familyAlert), stringResource(alertText), alertTint)
            StatusRow(Icons.Default.Wifi, stringResource(R.string.home_status_network),
                stringResource(if (snapshot.network == ProtectionNetwork.ONLINE) R.string.status_online else R.string.status_offlineReady),
                if (snapshot.network == ProtectionNetwork.ONLINE) ViimColors.success else ViimColors.muted, showDivider = false)
        }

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
private fun HomeHero(firstName: String?) {
    val greeting = if (LocalTime.now().hour < 17) R.string.home_greeting_morning else R.string.home_greeting_evening
    Column {
        Text("${stringResource(greeting)}, ${firstName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.home_greeting_defaultName)}",
            fontSize = 22.sp, fontWeight = FontWeight.Bold, color = ViimColors.text)
        Text(stringResource(R.string.home_hero_tagline), color = ViimColors.muted)
    }
}

@Composable
private fun VehicleTrackingCard(profile: com.yamstack.viim.profile.UserProfile?, status: Int, tone: ChipStyle) {
    val vehicle = profile?.vehicle
    val photo = com.yamstack.viim.vehicle.VehiclePhotoCatalog.resolve(profile)
    ViimCard {
        Text(stringResource(R.string.home_vehicle_title), fontSize = 13.sp, color = ViimColors.muted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            com.yamstack.viim.vehicle.VehiclePhotoThumbnail(vehicle ?: com.yamstack.viim.core.VehicleType.MOTO, photo)
            Column(Modifier.weight(1f)) {
                val name = profile?.let { p -> listOf(p.vehicleBrand, p.vehicleModel).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { null } }
                Text((name ?: vehicle?.let { stringResource(it.titleResource) } ?: stringResource(R.string.home_vehicle_empty)).uppercase(), fontWeight = FontWeight.Bold)
                profile?.vehicleYear?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 12.sp, color = ViimColors.muted) }
                Spacer(Modifier.height(4.dp))
                ViimChip(stringResource(status), tone)
            }
        }
        photo?.let { com.yamstack.viim.vehicle.VehiclePhotoCreditLine(it.attribution) }
    }
}

@Composable
private fun CaptureOutcomeCard(outcome: TripPersistenceOutcome) {
    val (title, detail, tint) = when (outcome) {
        TripPersistenceOutcome.Persisted -> Triple(R.string.home_capture_persisted_title, R.string.home_capture_persisted_detail, ViimColors.success)
        TripPersistenceOutcome.Duplicate -> Triple(R.string.home_capture_persisted_title, R.string.home_capture_duplicate_detail, ViimColors.success)
        is TripPersistenceOutcome.Rejected -> Triple(R.string.home_capture_rejected_title, R.string.home_capture_rejected_detail, ViimColors.warning)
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
    ViimCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.home_summary_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            when {
                error -> ViimChip(stringResource(R.string.home_summary_persistenceError), ChipStyle.DANGER)
                summary.includedTripCount == 0 -> ViimChip(stringResource(R.string.home_summary_waiting), ChipStyle.NEUTRAL)
                summary.excludedTripCount > 0 -> ViimChip(stringResource(R.string.home_summary_partial), ChipStyle.WARNING)
                else -> ViimChip(stringResource(R.string.home_summary_status), ChipStyle.SUCCESS)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile(ViimFormat.score(context, summary.avgScore), stringResource(R.string.home_metric_score_label), Modifier.weight(1f), ViimColors.blue)
            MetricTile(ViimFormat.distance(context, summary.totalKm), stringResource(R.string.home_metric_distance_label), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile(summary.includedTripCount.toString(), stringResource(R.string.home_metric_trips_label), Modifier.weight(1f))
            MetricTile(ViimFormat.duration(context, summary.totalDurationSec), stringResource(R.string.home_metric_duration_label), Modifier.weight(1f))
        }
        Text(stringResource(if (summary.avgScore != null) R.string.home_summary_score_ready else R.string.home_summary_score_pending), fontSize = 12.sp, color = ViimColors.muted)
    }
}

@Composable
fun TripCard(trip: StoredTrip, onClick: () -> Unit) {
    val context = LocalContext.current
    ViimCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(trip.vehicleType.icon, null, tint = trip.vehicleType.tint)
            Column(Modifier.weight(1f)) {
                Text(ViimFormat.tripDate(trip.startMs), fontWeight = FontWeight.Bold)
                Text("${ViimFormat.distance(context, trip.distanceKm)} · ${ViimFormat.duration(context, trip.durationSec)}", fontSize = 13.sp, color = ViimColors.muted)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(ViimFormat.score(context, trip.score), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = ViimColors.blue)
                when (trip.confidence) {
                    com.yamstack.viim.core.QualityConfidence.RELIABLE -> ViimChip(stringResource(R.string.home_recentTrips_saved), ChipStyle.SUCCESS)
                    com.yamstack.viim.core.QualityConfidence.PARTIAL -> ViimChip(stringResource(R.string.home_recentTrips_partial), ChipStyle.WARNING)
                    else -> ViimChip(stringResource(R.string.home_recentTrips_needsReview), ChipStyle.DANGER)
                }
            }
        }
    }
}

/** Portage de `HomeStatusPresenter.collectionHealth`. */
fun collectionHealthPresentation(state: CollectionHealthState): Pair<Int, androidx.compose.ui.graphics.Color> = when (state) {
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
    Surface(onClick = onOpenSettings, color = ViimColors.danger, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Warning, null, tint = androidx.compose.ui.graphics.Color.White)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.home_collectionStalled_title), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = androidx.compose.ui.graphics.Color.White)
                Text(stringResource(R.string.home_collectionStalled_detail), fontSize = 12.sp, color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.92f))
                Text(stringResource(R.string.home_collectionStalled_action), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color.White)
            }
        }
    }
}

val TripPhase.statusRes: Int get() = when (this) {
    TripPhase.IDLE -> R.string.location_trip_idle; TripPhase.STARTING -> R.string.location_trip_starting
    TripPhase.ACTIVE -> R.string.location_trip_active; TripPhase.STOPPING -> R.string.location_trip_stopping
}

private fun tripStatus(snapshot: ProtectionReadinessSnapshot, phase: TripPhase): Int = when (val t = snapshot.tripCollection) {
    is TripCollectionProtection.ConfigurationRequired -> t.reason.status
    TripCollectionProtection.Standby -> R.string.home_monitoring_status_passiveWakeup
    TripCollectionProtection.Collecting -> phase.statusRes
}

private fun tripTone(snapshot: ProtectionReadinessSnapshot) = when (val t = snapshot.tripCollection) {
    TripCollectionProtection.Collecting -> ChipStyle.SUCCESS
    TripCollectionProtection.Standby -> ChipStyle.NEUTRAL
    is TripCollectionProtection.ConfigurationRequired -> if (t.reason == LocationReadiness.PERMISSION_DENIED) ChipStyle.DANGER else ChipStyle.WARNING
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
