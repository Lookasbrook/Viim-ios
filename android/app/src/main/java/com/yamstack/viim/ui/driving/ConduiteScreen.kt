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
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.ui.graphics.Brush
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
        ScreenTitle(stringResource(R.string.driving_title))

        // 1. Synthèse 30 jours (pas de note globale : les indicateurs suffisent)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(Brush.linearGradient(listOf(ViimColors.indigo, Color(0xFF202868))))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("30 DERNIERS JOURS", fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, color = Color.White.copy(alpha = 0.7f))
            Row(Modifier.fillMaxWidth()) {
                HeroValue(s.includedTripCount.toString(), if (s.includedTripCount > 1) "trajets" else "trajet", Modifier.weight(1f))
                HeroValue(ViimFormat.distance(context, s.totalKm), "parcourus", Modifier.weight(1f))
                HeroValue(ViimFormat.duration(context, s.totalDurationSec), (if (vehicle == VehicleType.VOITURE) "au volant" else "au guidon"), Modifier.weight(1f))
            }
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(3.dp)) {
                drawLine(ViimColors.gold.copy(alpha = 0.85f), androidx.compose.ui.geometry.Offset(0f, size.height / 2), androidx.compose.ui.geometry.Offset(size.width, size.height / 2),
                    strokeWidth = 2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 7.dp.toPx())))
            }
            Text(
                if (s.includedTripCount == 0) "Vos chiffres apparaîtront après votre premier trajet confirmé."
                else "Trajets ${(if (vehicle == VehicleType.VOITURE) "au volant" else "au guidon")} uniquement : les trajets passager sont exclus.",
                fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.85f)
            )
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
                        label = if (recent.vehicleType == VehicleType.VOITURE) "Au volant" else "Au guidon",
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

        // 4. Tous les trajets (la liste vit dans « Mes trajets », pas en double ici)
        ViimLinkRow(Icons.AutoMirrored.Filled.List, "Mes trajets", onOpenAllTrips, detail = state.recentTrips.size.takeIf { it > 0 }?.toString())

        // 5. Autres repères
        SectionTitle("Autres repères")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val avgSpeed = DrivingInsights.avgSpeedKmh(s)
            val avgDist = DrivingInsights.avgDistanceKm(s)
            val nightPct = DrivingInsights.nightSharePercent(s)
            StatTile(avgSpeed?.let { ViimFormat.speed(context, it) } ?: "—", stringResource(R.string.driving_stat_avgSpeed), Modifier.weight(1f))
            StatTile(avgDist?.let { ViimFormat.distance(context, it) } ?: "—", stringResource(R.string.driving_stat_avgDistance), Modifier.weight(1f))
            StatTile(nightPct?.let { "$it %" } ?: "—", "De nuit", Modifier.weight(1f))
        }

        // 6. Budget carburant (le L/100 km est déjà dans l'indicateur « Consommation estimée »)
        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.LocalGasStation, null, tint = ViimColors.text, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Budget carburant", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = ViimColors.text, modifier = Modifier.weight(1f))
            }
            val currency = s.fuelCurrency
            val avgPerTrip = DrivingInsights.avgCostPerTripMinor(s)
            val avgPer100 = DrivingInsights.avgCostPer100KmMinor(s)
            if (avgPerTrip == null || currency == null) {
                Text("Renseignez le prix du litre dans Profil pour estimer ce que vos trajets vous coûtent.", fontSize = 13.sp, color = ViimColors.muted)
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text(ViimFormat.approxMoney(avgPerTrip, currency), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = ViimColors.text)
                        Text(stringResource(R.string.driving_fuel_costPerTripLabel), fontSize = 12.sp, color = ViimColors.muted)
                    }
                    if (avgPer100 != null) Column(horizontalAlignment = Alignment.End) {
                        Text(ViimFormat.approxMoney(avgPer100, currency), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ViimColors.text)
                        Text(stringResource(R.string.driving_fuel_costPer100KmLabel), fontSize = 12.sp, color = ViimColors.muted)
                    }
                }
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
        ViimLinkRow(Icons.Default.Functions, "Méthode de calcul", onOpenMethod)

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun HeroValue(value: String, label: String, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(value, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1)
    Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.7f))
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
