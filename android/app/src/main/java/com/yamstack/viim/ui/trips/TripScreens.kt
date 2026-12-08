package com.yamstack.viim.ui.trips

import androidx.compose.foundation.Canvas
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
import com.yamstack.viim.ui.home.TripCard
import kotlin.math.cos
import java.util.Locale

@Composable
private fun BackHeader(title: String, onBack: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.onboarding_action_back)) }
    Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = ViimColors.text)
}

/** Liste des trajets récents (30 jours), comme la section « Trajets récents » d'iOS. */
@Composable
fun TripListScreen(onBack: () -> Unit, onOpen: (StoredTrip) -> Unit) {
    val state by LocalContext.current.viim.tripManager.state.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackHeader(stringResource(R.string.home_recentTrips_title), onBack)
        if (state.recentTrips.isEmpty()) ViimCard {
            Text(stringResource(R.string.home_recentTrips_empty_title), fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.home_recentTrips_empty_detail), fontSize = 13.sp, color = ViimColors.muted)
        }
        state.recentTrips.forEach { TripCard(it) { onOpen(it) } }
    }
}

/** Portage simplifié de `TripDetailView.swift` : tracé local (sans service cartographique), métriques et fiabilité. */
@Composable
fun TripDetailScreen(trip: StoredTrip, onBack: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackHeader(stringResource(R.string.trip_detail_title), onBack)
        Text(ViimFormat.tripDate(trip.startMs), color = ViimColors.muted)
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
        if (trip.isTrustedForDisplay) ViimCard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile(ViimFormat.distance(context, trip.distanceKm), stringResource(R.string.driving_hero_distance_label), Modifier.weight(1f))
                MetricTile(ViimFormat.duration(context, trip.durationSec), stringResource(R.string.driving_hero_duration_label), Modifier.weight(1f))
                MetricTile(ViimFormat.score(context, trip.score), stringResource(R.string.driving_score_title), Modifier.weight(1f))
            }
        }
        ViimCard {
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
        if (trip.isTrustedForDisplay && trip.score != null) ViimCard {
            listOf(R.string.driving_criteria_speed to trip.speedScore, R.string.driving_criteria_smoothness to trip.fluidityScore, R.string.driving_criteria_eco to trip.ecoScore)
                .forEach { (label, value) -> if (value != null) InfoRow(stringResource(label), value.toString(), scoreColor(value)) }
        }
        ViimCard {
            Text(stringResource(R.string.trip_quality_evidence_title), fontWeight = FontWeight.Bold)
            InfoRow(stringResource(R.string.trip_detail_dataQuality), stringResource(trip.confidence.labelRes))
            trip.coverageRatio?.let { InfoRow(stringResource(R.string.trip_quality_evidence_gpsCoverage), ViimFormat.percent(it)) }
            Text(stringResource(R.string.trip_quality_evidence_summary), fontSize = 12.sp, color = ViimColors.muted)
        }
        trip.fuelLiters?.takeIf { trip.isTrustedForDisplay }?.let { liters -> FuelEvidenceCard(trip, liters) }
        Spacer(Modifier.height(12.dp))
    }
}

/** Portage de la carte « Preuve de l'estimation » de `TripDetailView`. */
@Composable
private fun FuelEvidenceCard(trip: StoredTrip, liters: Double) {
    val f = trip.fuel
    ViimCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.trip_fuelEvidence_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            ViimChip(stringResource(R.string.driving_eco_estimatedTag), ChipStyle.WARNING)
        }
        trip.fuelProfileName?.let { InfoRow(stringResource(R.string.trip_fuelEvidence_vehicle), it) }
        f?.fuelProfileLitersPer100Km?.let { InfoRow(stringResource(R.string.trip_fuelEvidence_consumption), String.format(Locale.FRANCE, stringResource(R.string.trip_fuelEvidence_consumptionFormat), it)) }
        InfoRow(stringResource(R.string.trip_fuelEvidence_referenceResolution), stringResource(when (f?.fuelReferenceResolution) {
            "bicycleZero" -> R.string.trip_fuelEvidence_reference_bicycle; "officialVariant" -> R.string.trip_fuelEvidence_reference_official
            "indicativeModel" -> R.string.trip_fuelEvidence_reference_indicative; "calibratedFullTank" -> R.string.trip_fuelEvidence_reference_calibrated
            else -> R.string.trip_fuelEvidence_reference_legacy }))
        f?.fuelDynamicsMultiplier?.let { m -> InfoRow(stringResource(R.string.trip_fuelEvidence_dynamics),
            if (f.fuelDynamicsCoverageRatio != null && m != 1.0) String.format(Locale.FRANCE, stringResource(R.string.trip_fuelEvidence_dynamicsFormat), m) else stringResource(R.string.trip_fuelEvidence_notApplied)) }
        f?.fuelElevationMultiplier?.let { m -> InfoRow(stringResource(R.string.trip_fuelEvidence_elevation),
            if (m != 1.0) String.format(Locale.FRANCE, stringResource(R.string.trip_fuelEvidence_dynamicsFormat), m) else stringResource(R.string.trip_fuelEvidence_notApplied)) }
        InfoRow(stringResource(R.string.trip_fuelEvidence_modeledFuel),
            if (f?.fuelLitersLowerBound != null && f.fuelLitersUpperBound != null) String.format(Locale.FRANCE, stringResource(R.string.trip_fuelEvidence_modeledFuelRangeFormat), f.fuelLitersLowerBound, f.fuelLitersUpperBound, liters)
            else String.format(Locale.FRANCE, stringResource(R.string.trip_fuelEvidence_modeledFuelFormat), liters))
        val currency = trip.fuelCurrency; val cost = f?.fuelCostMinorUnits
        if (cost != null && currency != null) InfoRow(stringResource(R.string.trip_fuelEvidence_modeledCost),
            if (f.fuelCostLowerBoundMinorUnits != null && f.fuelCostUpperBoundMinorUnits != null)
                stringResource(R.string.trip_fuelEvidence_modeledCostRangeFormat, ViimFormat.money(f.fuelCostLowerBoundMinorUnits, currency), ViimFormat.money(f.fuelCostUpperBoundMinorUnits, currency), ViimFormat.money(cost, currency))
            else ViimFormat.money(cost, currency))
        InfoRow(stringResource(R.string.trip_fuelEvidence_price), f?.fuelPricePerLiter?.takeIf { currency != null }?.let { "${FuelPriceFormat.text(it)} ${currency!!.code}/L" } ?: stringResource(R.string.trip_fuelEvidence_priceMissing))
        f?.fuelFormulaVersion?.let { InfoRow(stringResource(R.string.trip_fuelEvidence_formula), it) }
        Text(stringResource(R.string.trip_fuelEvidence_disclaimer), fontSize = 12.sp, color = ViimColors.muted)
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
