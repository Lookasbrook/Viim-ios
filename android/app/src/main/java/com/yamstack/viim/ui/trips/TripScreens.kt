package com.yamstack.viim.ui.trips

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import com.yamstack.viim.core.TripRole
import com.yamstack.viim.trip.DrivingIndicator
import com.yamstack.viim.trip.DrivingIndicators
import com.yamstack.viim.trip.TripPlaceResolver
import com.yamstack.viim.ui.driving.icon
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.core.QualityConfidence
import com.yamstack.viim.trip.StoredTrip
import com.yamstack.viim.trip.TripRoutePoint
import com.yamstack.viim.ui.ViimFormat
import com.yamstack.viim.ui.design.*
import com.yamstack.viim.ui.driving.scoreColor
import kotlin.math.cos
import java.util.Locale

@Composable
private fun BackHeader(title: String, onBack: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.onboarding_action_back)) }
    Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = ViimColors.text)
}

/** « Mes trajets » : filtre volant/passager, totaux 30 jours, lieux et repères. */
@Composable
fun TripListScreen(onBack: () -> Unit, onOpen: (StoredTrip) -> Unit, onOpenHelp: () -> Unit) {
    val context = LocalContext.current
    val graph = context.viim
    val state by graph.tripManager.state.collectAsState()
    val places by graph.tripPlaces.places.collectAsState()
    var passenger by rememberSaveable { mutableStateOf(false) }
    val filtered = state.recentTrips.filter { (it.role == TripRole.PASSAGER_TRANSPORT) == passenger }
    val cutoff = System.currentTimeMillis() - 30L * 86_400_000L
    val last30 = filtered.filter { it.endMs >= cutoff && it.isTrustedForDisplay }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { BackHeader("Mes trajets", onBack) }
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(selected = !passenger, onClick = { passenger = false }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Au volant / guidon", fontSize = 13.sp) }
                SegmentedButton(selected = passenger, onClick = { passenger = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Passager et transport", fontSize = 13.sp) }
            }
        }
        item {
            ViimCard {
                Text("30 DERNIERS JOURS", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ViimColors.muted)
                Row {
                    TotalCell(last30.size.toString(), if (last30.size > 1) "trajets" else "trajet", Modifier.weight(1f))
                    TotalCell(ViimFormat.distance(context, last30.sumOf { it.distanceKm }), "parcourus", Modifier.weight(1f))
                    TotalCell(ViimFormat.duration(context, last30.sumOf { it.durationSec }), "en route", Modifier.weight(1f))
                }
                if (passenger) Text("Exclus de vos chiffres de conduite", fontSize = 12.sp, color = ViimColors.muted)
            }
        }
        item {
            Surface(onClick = onOpenHelp, shape = RoundedCornerShape(12.dp), color = ViimColors.indigo.copy(alpha = 0.06f), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.AutoMirrored.Filled.HelpOutline, null, tint = ViimColors.indigo)
                    Text("Un trajet manque ?", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ViimColors.text, modifier = Modifier.weight(1f))
                    Icon(Icons.Default.ChevronRight, null, tint = ViimColors.muted)
                }
            }
        }
        if (filtered.isEmpty()) item {
            ViimCard {
                Text(if (passenger) "Aucun trajet passager" else "Aucun trajet au volant pour l'instant", fontWeight = FontWeight.Bold)
                Text(
                    if (passenger) "Les trajets que vous marquez « Passager » sont rangés ici, hors de vos chiffres."
                    else "Vos trajets apparaîtront ici dès que Viim aura confirmé un déplacement.",
                    fontSize = 13.sp, color = ViimColors.muted
                )
            }
        }
        items(filtered, key = { it.id }) { trip ->
            LaunchedEffect(trip.id) { graph.tripPlaces.request(trip) }
            TripListRow(trip, places[trip.id]) { onOpen(trip) }
        }
    }
}

@Composable
private fun TotalCell(value: String, label: String, modifier: Modifier) = Column(modifier) {
    Text(value, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = ViimColors.text, maxLines = 1)
    Text(label, fontSize = 12.sp, color = ViimColors.muted)
}

@Composable
private fun TripListRow(trip: StoredTrip, places: TripPlaceResolver.Places?, onClick: () -> Unit) {
    val context = LocalContext.current
    ViimCard(onClick = onClick) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RouteThumbnail(trip, Modifier.size(74.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row {
                    Text(ViimFormat.tripDate(trip.startMs), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ViimColors.text, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(if (trip.isTrustedForDisplay) ViimFormat.distance(context, trip.distanceKm) else "—", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, color = ViimColors.indigo)
                }
                TripPlacesLine(places, compact = true)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (trip.isTrustedForDisplay) ViimFormat.duration(context, trip.durationSec) else "—", fontSize = 11.sp, color = ViimColors.muted, modifier = Modifier.weight(1f))
                    if (trip.role != TripRole.PASSAGER_TRANSPORT) {
                        TripMarkerDot(DrivingIndicators.marker(DrivingIndicator.SPEED, trip), DrivingIndicator.SPEED.icon, "", 22.dp)
                        TripMarkerDot(DrivingIndicators.marker(DrivingIndicator.SMOOTHNESS, trip), DrivingIndicator.SMOOTHNESS.icon, "", 22.dp)
                    } else {
                        Text("Exclu de vos chiffres", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ViimColors.muted)
                    }
                }
            }
        }
    }
}

/** Départ → arrivée, ou « Lieu indisponible ». */
@Composable
fun TripPlacesLine(places: TripPlaceResolver.Places?, compact: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 6.dp)) {
        listOf(Icons.Default.TripOrigin to places?.start, Icons.Default.Place to places?.end).forEach { (icon, name) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, null, tint = ViimColors.laterite, modifier = Modifier.size(if (compact) 13.dp else 16.dp))
                Text(name ?: "Lieu indisponible", fontSize = if (compact) 12.sp else 14.sp, fontWeight = if (compact) FontWeight.Normal else FontWeight.SemiBold,
                    color = if (name == null) ViimColors.muted else ViimColors.text, maxLines = 1)
            }
        }
    }
}

/** Miniature du tracé dessinée localement. */
@Composable
fun RouteThumbnail(trip: StoredTrip, modifier: Modifier = Modifier) {
    val tint = trip.vehicleType.tint
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        val points = if (trip.isTrustedForDisplay) trip.routePoints else emptyList()
        if (points.size >= 2) {
            val minLat = points.minOf { it.latitude }; val maxLat = points.maxOf { it.latitude }
            val minLon = points.minOf { it.longitude }; val maxLon = points.maxOf { it.longitude }
            val k = cos(Math.toRadians((minLat + maxLat) / 2))
            Canvas(Modifier.matchParentSize().padding(10.dp)) {
                val w = ((maxLon - minLon) * k).coerceAtLeast(1e-6); val h = (maxLat - minLat).coerceAtLeast(1e-6)
                val scale = minOf(size.width / w, size.height / h)
                val ox = (size.width - w * scale) / 2; val oy = (size.height - h * scale) / 2
                fun pt(p: TripRoutePoint) = Offset((ox + (p.longitude - minLon) * k * scale).toFloat(), (size.height - oy - (p.latitude - minLat) * scale).toFloat())
                val step = maxOf(1, points.size / 64)
                val sampled = points.filterIndexed { i, _ -> i % step == 0 } + points.last()
                val path = Path().apply { moveTo(pt(sampled.first()).x, pt(sampled.first()).y); sampled.drop(1).forEach { lineTo(pt(it).x, pt(it).y) } }
                drawPath(path, tint, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round))
            }
        } else {
            Icon(Icons.Default.LocationOff, null, tint = tint)
        }
    }
}

/** Aide locale « Un trajet manque ? » : vérifications sur l'appareil, rien n'est stocké ni envoyé. */
@Composable
fun MissingTripHelpScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val power = context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
    fun granted(p: String) = androidx.core.content.ContextCompat.checkSelfPermission(context, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val checks = listOf(
        Triple(granted(android.Manifest.permission.ACCESS_FINE_LOCATION), "Position exacte autorisée", "Paramètres → Applis → Viim → Autorisations → Position → Position exacte."),
        Triple(android.os.Build.VERSION.SDK_INT < 29 || granted(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION), "Position « Toujours autoriser »", "Paramètres → Applis → Viim → Autorisations → Position → Toujours autoriser."),
        Triple(android.os.Build.VERSION.SDK_INT < 29 || granted(android.Manifest.permission.ACTIVITY_RECOGNITION), "Activité physique autorisée", "Paramètres → Applis → Viim → Autorisations → Activité physique."),
        Triple(power.isIgnoringBatteryOptimizations(context.packageName), "Batterie non restreinte", "Paramètres → Applis → Viim → Batterie → Sans restriction."),
        Triple(!power.isPowerSaveMode, "Économiseur de batterie désactivé", "Paramètres → Batterie → Économiseur de batterie.")
    )
    val causes = listOf(
        "Vous avez forcé l'arrêt de Viim : Android ne le relance pas toujours.",
        "Le trajet était très court (moins de 2 minutes ou quelques centaines de mètres).",
        "Le départ a été détecté tard : le début du trajet peut manquer.",
        "Le téléphone était éteint, sans batterie ou très chaud."
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackHeader("Un trajet manque ?", onBack)
        ViimCard {
            Text("Vérifications sur ce téléphone", fontWeight = FontWeight.Bold)
            checks.forEach { (ok, title, fix) ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(if (ok) Icons.Default.CheckCircle else Icons.Default.Error, null, tint = if (ok) ViimColors.nereGreen else ViimColors.laterite)
                    Column {
                        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        if (!ok) Text(fix, fontSize = 12.sp, color = ViimColors.muted)
                    }
                }
            }
            Button(
                onClick = {
                    runCatching {
                        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)))
                    }
                },
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ViimColors.indigo)
            ) { Text("Ouvrir les paramètres de Viim", fontWeight = FontWeight.Bold) }
        }
        ViimCard {
            Text("Autres causes possibles", fontWeight = FontWeight.Bold)
            causes.forEach { Text("• $it", fontSize = 13.sp, color = ViimColors.muted) }
            Text("Viim ne peut pas reconstituer un trajet qui n'a pas été enregistré. Cette page ne stocke et n'envoie rien.", fontSize = 12.sp, color = ViimColors.muted)
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** Portage simplifié de `TripDetailView.swift` : tracé local (sans service cartographique), métriques et fiabilité. */
@Composable
fun TripDetailScreen(initialTrip: StoredTrip, onBack: () -> Unit, onOpenHelp: () -> Unit) {
    val context = LocalContext.current
    val graph = context.viim
    val managerState by graph.tripManager.state.collectAsState()
    // Le trajet affiché suit le stockage : un rôle corrigé se reflète aussitôt.
    val trip = managerState.recentTrips.firstOrNull { it.id == initialTrip.id } ?: initialTrip
    val scope = rememberCoroutineScope()
    val places by graph.tripPlaces.places.collectAsState()
    LaunchedEffect(trip.id) { graph.tripPlaces.request(trip) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackHeader("Détail du trajet", onBack)
        Text(ViimFormat.tripDate(trip.startMs), color = ViimColors.muted)
        ViimCard {
            Text("Qui conduisait ?", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.yamstack.viim.ui.driving.RoleChoiceChip(
                    label = if (trip.vehicleType == com.yamstack.viim.core.VehicleType.VOITURE) "Au volant" else "Au guidon",
                    selected = trip.role != TripRole.PASSAGER_TRANSPORT,
                    onClick = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { graph.tripManager.updateTripRole(trip.id, TripRole.CONDUCTEUR) } },
                    modifier = Modifier.weight(1f)
                )
                com.yamstack.viim.ui.driving.RoleChoiceChip(
                    label = stringResource(R.string.driving_role_passenger),
                    selected = trip.role == TripRole.PASSAGER_TRANSPORT,
                    onClick = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { graph.tripManager.updateTripRole(trip.id, TripRole.PASSAGER_TRANSPORT) } },
                    modifier = Modifier.weight(1f)
                )
            }
            if (trip.role == TripRole.PASSAGER_TRANSPORT) Text("Ce trajet est exclu de vos chiffres de conduite.", fontSize = 12.sp, color = ViimColors.muted)
        }
        if (!trip.isTrustedForDisplay) ViimCard {
            Text(stringResource(R.string.trip_quality_needsReview_title), fontWeight = FontWeight.Bold, color = ViimColors.warningText)
            Text(stringResource(R.string.trip_quality_needsReview_detail), fontSize = 13.sp)
        }
        ViimCard {
            if (trip.routePoints.size >= 2) RouteSketch(trip.routePoints)
            else {
                Text(stringResource(R.string.trip_route_unavailable_title), fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.trip_route_unavailable_detail), fontSize = 13.sp, color = ViimColors.muted)
            }
        }
        ViimCard {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.weight(1f)) { TripPlacesLine(places[trip.id]) }
                if (trip.isTrustedForDisplay) Text(ViimFormat.duration(context, trip.durationSec), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ViimColors.muted)
            }
            if (trip.role != TripRole.PASSAGER_TRANSPORT) {
                HorizontalDivider(color = ViimColors.cardBorder)
                Text("Repères du trajet", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    TripMarkerDot(DrivingIndicators.marker(DrivingIndicator.SPEED, trip), DrivingIndicator.SPEED.icon, "Vitesse", 44.dp)
                    TripMarkerDot(DrivingIndicators.marker(DrivingIndicator.SMOOTHNESS, trip), DrivingIndicator.SMOOTHNESS.icon, "Variations", 44.dp)
                }
                Text("Vert : score estimé d'au moins ${DrivingIndicators.MARKER_THRESHOLD}/100. Pointillés : pas assez de données.", fontSize = 12.sp, color = ViimColors.muted)
            }
        }
        if (trip.isTrustedForDisplay) ViimCard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile(ViimFormat.distance(context, trip.distanceKm), stringResource(R.string.driving_hero_distance_label), Modifier.weight(1f))
                MetricTile(ViimFormat.duration(context, trip.durationSec), stringResource(R.string.driving_hero_duration_label), Modifier.weight(1f))
                MetricTile(ViimFormat.speed(context, trip.avgSpeedKmh), stringResource(R.string.trip_detail_avgSpeed), Modifier.weight(1f))
            }
        }
        // Données techniques repliées (parité iOS) : utiles pour vérifier, pas pour lire.
        var showTechnical by rememberSaveable { mutableStateOf(false) }
        Surface(onClick = { showTechnical = !showTechnical }, shape = RoundedCornerShape(16.dp), color = ViimColors.cardSurface,
            border = androidx.compose.foundation.BorderStroke(1.dp, ViimColors.cardBorder), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Build, null, tint = ViimColors.muted, modifier = Modifier.size(18.dp))
                Text("Détails techniques", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Icon(if (showTechnical) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = ViimColors.muted)
            }
        }
        if (showTechnical) ViimCard {
            Text(stringResource(R.string.trip_detail_gpsData), fontWeight = FontWeight.Bold)
            InfoRow(stringResource(R.string.trip_detail_start), ViimFormat.time(trip.startMs))
            InfoRow(stringResource(R.string.trip_detail_end), ViimFormat.time(trip.endMs))
            if (trip.isTrustedForDisplay) {
                InfoRow(stringResource(R.string.trip_detail_avgSpeed), ViimFormat.speed(context, trip.avgSpeedKmh))
                // Comme iOS : une vitesse max imprécise ou impossible n'est jamais affichée.
                InfoRow(stringResource(R.string.trip_detail_maxSpeed), com.yamstack.viim.trip.TripMetricsCalculator.maxSpeedMetric(trip).value?.let { ViimFormat.speed(context, it) } ?: "--")
            }
            InfoRow(stringResource(R.string.trip_detail_points), trip.routePoints.size.toString())
        }
        if (showTechnical) ViimCard {
            Text(stringResource(R.string.trip_quality_evidence_title), fontWeight = FontWeight.Bold)
            InfoRow(stringResource(R.string.trip_detail_dataQuality), stringResource(trip.confidence.labelRes))
            trip.coverageRatio?.let { InfoRow(stringResource(R.string.trip_quality_evidence_gpsCoverage), ViimFormat.percent(it)) }
            Text(stringResource(R.string.trip_quality_evidence_summary), fontSize = 12.sp, color = ViimColors.muted)
        }
        if (showTechnical) trip.fuelLiters?.takeIf { trip.isTrustedForDisplay }?.let { liters -> FuelEvidenceCard(trip, liters) }
        ViimLinkRow(Icons.Default.Flag, "Ce trajet est faux ou incomplet ?", onOpenHelp, tint = ViimColors.laterite)
        Spacer(Modifier.height(12.dp))
    }
}

/** Carte « Comment c'est calculé » simplifiée dans `TripDetailScreen`. */
@Composable
private fun FuelEvidenceCard(trip: StoredTrip, liters: Double) {
    val f = trip.fuel
    var expanded by remember { mutableStateOf(false) }
    ViimCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.home_metric_cost_subtotal_label), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(ViimFormat.approxLiters(liters), fontWeight = FontWeight.Bold, color = ViimColors.navy)
        }
        val currency = trip.fuelCurrency
        val cost = f?.fuelCostMinorUnits
        if (cost != null && currency != null) {
            InfoRow(stringResource(R.string.trip_fuelEvidence_modeledCost), ViimFormat.approxMoney(cost, currency), ViimColors.green)
        }
        TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
            Text(stringResource(R.string.trip_fuelEvidence_title), fontSize = 13.sp)
        }
        if (expanded) {
            trip.fuelProfileName?.let { InfoRow(stringResource(R.string.trip_fuelEvidence_vehicle), it) }
            f?.fuelProfileLitersPer100Km?.let { InfoRow(stringResource(R.string.trip_fuelEvidence_consumption), String.format(Locale.FRANCE, stringResource(R.string.trip_fuelEvidence_consumptionFormat), it)) }
            InfoRow(
                stringResource(R.string.trip_fuelEvidence_price),
                f?.fuelPricePerLiter?.takeIf { currency != null }?.let { price ->
                    "${ViimFormat.money(Math.round(price * currency!!.minorUnitScale), currency)}/L"
                } ?: stringResource(R.string.trip_fuelEvidence_priceMissing)
            )
        }
    }
}

private object FuelPriceFormat { fun text(v: Double) = com.yamstack.viim.ui.profile.FuelPriceEditorPolicy.priceText(v) }

private val QualityConfidence.labelRes get() = when (this) {
    QualityConfidence.RELIABLE -> R.string.trip_quality_confidence_reliable
    QualityConfidence.PARTIAL -> R.string.trip_quality_confidence_partial
    QualityConfidence.NEEDS_REVIEW -> R.string.trip_quality_confidence_needsReview
    QualityConfidence.REJECTED -> R.string.trip_quality_confidence_rejected
}

/** Tracé équirectangulaire du trajet, dessiné localement : aucune coordonnée ne quitte le téléphone. */
@Composable
private fun RouteSketch(points: List<TripRoutePoint>) {
    val minLat = points.minOf { it.latitude }; val maxLat = points.maxOf { it.latitude }
    val minLon = points.minOf { it.longitude }; val maxLon = points.maxOf { it.longitude }
    val k = cos(Math.toRadians((minLat + maxLat) / 2))
    Canvas(Modifier.fillMaxWidth().height(200.dp)) {
        val w = ((maxLon - minLon) * k).coerceAtLeast(1e-6); val h = (maxLat - minLat).coerceAtLeast(1e-6)
        val pad = 12.dp.toPx(); val scale = minOf((size.width - 2 * pad) / w, (size.height - 2 * pad) / h)
        val ox = (size.width - w * scale) / 2; val oy = (size.height - h * scale) / 2
        fun pt(p: TripRoutePoint) = Offset((ox + (p.longitude - minLon) * k * scale).toFloat(), (size.height - oy - (p.latitude - minLat) * scale).toFloat())
        val path = Path().apply { moveTo(pt(points.first()).x, pt(points.first()).y); points.drop(1).forEach { lineTo(pt(it).x, pt(it).y) } }
        drawPath(path, ViimColors.blue, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(ViimColors.green, 6.dp.toPx(), pt(points.first()))
        drawCircle(ViimColors.red, 6.dp.toPx(), pt(points.last()))
    }
}
