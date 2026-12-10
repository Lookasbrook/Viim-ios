package com.yamstack.viim.ui.driving

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.core.TripRole
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.fuel.FuelPriceSource
import com.yamstack.viim.location.LocationTrackingService
import com.yamstack.viim.trip.DrivingCriterionKind
import com.yamstack.viim.trip.DrivingInsights
import com.yamstack.viim.trip.DrivingSummary
import com.yamstack.viim.trip.DrivingIndicator
import com.yamstack.viim.trip.StoredTrip
import com.yamstack.viim.trip.TripMetricsCalculator
import com.yamstack.viim.ui.ViimFormat
import com.yamstack.viim.ui.design.*
import com.yamstack.viim.ui.prevention.PreventionRegion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale

/** Écran « Votre conduite » aligné sur la charte Harmattan (9 blocs ordonnés). */
@Composable
fun ConduiteScreen(
    onOpenTrip: (StoredTrip) -> Unit,
    onOpenAllTrips: () -> Unit,
    onOpenIndicator: (IndicatorSnapshot) -> Unit,
    onOpenMethod: () -> Unit
) {
    val context = LocalContext.current
    val graph = context.viim
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val state by graph.tripManager.state.collectAsState()
    val profile by graph.profiles.profile.collectAsState()
    val fuelSettings by graph.profiles.fuelSettings.collectAsState()
    val latestLocation by LocationTrackingService.latestLocation.collectAsState()
    val sponsoredConfig by graph.sponsoredRepository.config.collectAsState()
    val sponsoredUserEnabled by graph.sponsoredRepository.isUserEnabled.collectAsState()

    val s = state.last30DaysSummary
    val vehicle = profile?.vehicle ?: VehicleType.MOTO
    val nowMs = System.currentTimeMillis()
    val region = PreventionRegion.classifyForAmbientServices(latestLocation, nowMs)
    val weeklyTrend = DrivingInsights.weeklyTrend(state.last7DaysSummary, state.previous7DaysSummary)
    val displayScore = TripMetricsCalculator.summaryScoreMetric(s).value
    val weakest = DrivingInsights.weakestCriterion(s)

    val indicators = remember(state.recentTrips, s, vehicle) {
        DrivingIndicator.entries.map { IndicatorSnapshot.make(it, s, state.recentTrips, vehicle, nowMs) }
    }

    val latestRecentTrip = remember(state.recentTrips, nowMs) {
        state.recentTrips.firstOrNull { (nowMs - it.endMs) in 0L..(48L * 3600_000L) }
    }
    val sponsoredAd = remember(sponsoredConfig, sponsoredUserEnabled, region, vehicle) {
        graph.sponsoredRepository.adForPlacement("conduite", region, vehicle)
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.driving_title), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = ViimColors.indigo)

        // 1. Hero Soleil (SunriseHorizon + SunScoreGauge + TrendChip)
        GradientHeroCard {
            SunriseHorizon(vehicleType = vehicle, modifier = Modifier.matchParentSize())
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.driving_score_title), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Text(stringResource(R.string.driving_period), fontSize = 12.sp, color = Color.White.copy(alpha = 0.82f))
                    }
                    weeklyTrend?.let { TrendChip(delta = it.delta) }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    SunScoreGauge(score = displayScore, onDark = true)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(performanceSubline(s, displayScore), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text(stringResource(R.string.driving_performance_detail), fontSize = 12.sp, color = Color.White.copy(alpha = 0.80f))
                    }
                }
            }
        }

        // 2. Sélecteur « Vous étiez… [Au volant | Passager] » sur le dernier trajet < 48 h
        latestRecentTrip?.let { recent ->
            ViimCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.driving_role_prompt), fontWeight = FontWeight.Bold, color = ViimColors.text)
                        Text(
                            "${ViimFormat.tripDate(recent.startMs)} · ${ViimFormat.distance(context, recent.distanceKm)}",
                            fontSize = 12.sp,
                            color = ViimColors.muted
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RoleChoiceChip(
                        label = stringResource(R.string.driving_role_driver),
                        selected = recent.role != TripRole.PASSAGER_TRANSPORT,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch(Dispatchers.IO) { graph.tripManager.updateTripRole(recent.id, TripRole.CONDUCTEUR) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    RoleChoiceChip(
                        label = stringResource(R.string.driving_role_passenger),
                        selected = recent.role == TripRole.PASSAGER_TRANSPORT,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch(Dispatchers.IO) { graph.tripManager.updateTripRole(recent.id, TripRole.PASSAGER_TRANSPORT) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (recent.role == TripRole.PASSAGER_TRANSPORT) {
                    Text(stringResource(R.string.driving_role_excludedNote), fontSize = 12.sp, color = ViimColors.muted)
                }
            }
        }

        // 3. Vos indicateurs, comparés à vos 30 jours précédents
        SectionTitle("Vos indicateurs · 30 derniers jours")
        indicators.forEach { snap -> IndicatorCard(snap) { onOpenIndicator(snap) } }

        // 4. Derniers trajets
        SectionTitle("Derniers trajets") {
            TextButton(onClick = onOpenAllTrips) { Text("Mes trajets", fontWeight = FontWeight.Bold, color = ViimColors.indigo) }
        }
        if (state.recentTrips.isEmpty()) ViimCard {
            Text("Vos trajets apparaîtront ici dès le premier déplacement confirmé.", fontSize = 13.sp, color = ViimColors.muted)
        } else RecentTripsRow(state.recentTrips.take(6), onOpenTrip)

        // 5. Grille 3×2 « Vos chiffres »
        SectionTitle(stringResource(R.string.driving_numbers_section))
        val avgSpeed = DrivingInsights.avgSpeedKmh(s)
        val avgDist = DrivingInsights.avgDistanceKm(s)
        val nightPct = DrivingInsights.nightSharePercent(s)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(s.includedTripCount.toString(), stringResource(R.string.driving_stat_trips), Modifier.weight(1f))
                StatTile(ViimFormat.distance(context, s.totalKm), stringResource(R.string.driving_stat_distance), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(ViimFormat.duration(context, s.totalDurationSec), stringResource(R.string.driving_stat_time), Modifier.weight(1f))
                StatTile(avgSpeed?.let { ViimFormat.speed(context, it) } ?: "—", stringResource(R.string.driving_stat_avgSpeed), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(avgDist?.let { ViimFormat.distance(context, it) } ?: "—", stringResource(R.string.driving_stat_avgDistance), Modifier.weight(1f))
                StatTile(nightPct?.let { "$it %" } ?: "—", stringResource(R.string.driving_stat_night), Modifier.weight(1f))
            }
        }

        // 4. Carburant & Budget
        SectionTitle(stringResource(R.string.driving_fuel_section))
        ViimCard {
            val lPer100 = DrivingInsights.litersPer100Km(s)
            val liters = s.fuelLiters
            if (liters == null || s.includedTripCount == 0) {
                Text(stringResource(R.string.driving_eco_savings), fontSize = 13.sp, color = ViimColors.muted)
            } else {
                if (lPer100 != null) {
                    Text(
                        String.format(Locale.FRANCE, stringResource(R.string.driving_fuel_per100KmFormat), lPer100),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = ViimColors.indigo
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile(ViimFormat.approxLiters(liters), stringResource(R.string.driving_fuel_totalLabel), Modifier.weight(1f), ViimColors.indigo)
                    val currency = s.fuelCurrency
                    val avgPerTrip = DrivingInsights.avgCostPerTripMinor(s)
                    if (avgPerTrip != null && currency != null) {
                        StatTile(ViimFormat.approxMoney(avgPerTrip, currency), stringResource(R.string.driving_fuel_costPerTripLabel), Modifier.weight(1f), ViimColors.nereGreen)
                    }
                }
                val currency = s.fuelCurrency
                val avgPer100 = DrivingInsights.avgCostPer100KmMinor(s)
                if (avgPer100 != null && currency != null) {
                    InfoRow(stringResource(R.string.driving_fuel_costPer100KmLabel), ViimFormat.approxMoney(avgPer100, currency), ViimColors.nereGreen)
                }
            }
            HorizontalDivider(color = ViimColors.cardBorder)
            val sourceFooter = when (fuelSettings.priceSource) {
                FuelPriceSource.OFFICIAL_PUBLIC_DATA -> stringResource(
                    R.string.driving_fuel_footerFormat,
                    stringResource(R.string.driving_fuel_sourceOfficial),
                    fuelSettings.locality ?: stringResource(R.string.profile_fuel_official_localityUnknown),
                    fuelSettings.capturedAtMs?.let(ViimFormat::shortDate) ?: "—"
                )
                FuelPriceSource.USER_PROVIDED -> stringResource(
                    R.string.driving_fuel_footerFormat,
                    stringResource(R.string.driving_fuel_sourceUser),
                    fuelSettings.locality ?: profile?.country ?: "—",
                    fuelSettings.capturedAtMs?.let(ViimFormat::shortDate) ?: "—"
                )
                else -> stringResource(R.string.driving_fuel_sourceMissing)
            }
            Text(sourceFooter, fontSize = 12.sp, color = ViimColors.muted)
        }

        // 7. Pour des trajets bien enregistrés
        SectionTitle("Pour des trajets bien enregistrés")
        RecordingTipsRow()

        // 7. Conseil du moment dynamique
        if (displayScore != null || s.includedTripCount > 0) {
            ViimCard {
                Text(stringResource(R.string.driving_advice_section), fontWeight = FontWeight.Bold, color = ViimColors.indigo)
                Text(DrivingInsights.dynamicAdvice(s, vehicle), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ViimColors.text)
            }
        }

        // 8. Carte sponsorisée optionnelle tout en bas (zéro animation)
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

        // 9. Méthode de calcul
        Button(
            onClick = onOpenMethod,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ViimColors.indigo)
        ) {
            Text("Méthode de calcul", fontWeight = FontWeight.Bold)
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
internal fun RoleChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(40.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) ViimColors.indigo else ViimColors.background,
        border = BorderStroke(1.dp, if (selected) ViimColors.indigo else ViimColors.cardBorder)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) Color.White else ViimColors.text
            )
        }
    }
}

@Composable
private fun performanceSubline(s: DrivingSummary, displayScore: Int?): String = when {
    displayScore == null -> stringResource(R.string.driving_performance_empty)
    s.scoreEligibleTripCount < s.includedTripCount -> stringResource(R.string.driving_performance_basedOnCoveredTrips, s.scoreEligibleTripCount, s.includedTripCount)
    else -> stringResource(R.string.driving_performance_basedOnTrips, s.scoreEligibleTripCount)
}

fun scoreColor(score: Int?): Color = when {
    score == null -> ViimColors.indigo
    score >= 80 -> ViimColors.nereGreen
    score >= 60 -> ViimColors.warningText
    else -> ViimColors.danger
}
