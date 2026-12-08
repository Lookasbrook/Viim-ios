package com.yamstack.viim.ui.driving

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.trip.DrivingSummary
import com.yamstack.viim.ui.ViimFormat
import com.yamstack.viim.ui.design.*
import java.util.Locale

/** Portage de `ConduiteView.swift` : synthèse des 30 derniers jours, critères et conseils. */
@Composable
fun ConduiteScreen() {
    val context = LocalContext.current
    val state by context.viim.tripManager.state.collectAsState()
    val s = state.last30DaysSummary
    var showStyle by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(showStyle) { showStyle = false }
    if (showStyle) return DrivingStyleDetail(s) { showStyle = false }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.driving_title), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = ViimColors.blue)
        ViimCard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile(s.includedTripCount.toString(), stringResource(R.string.driving_hero_trips_label), Modifier.weight(1f))
                MetricTile(String.format(Locale.FRANCE, "%.0f", s.totalKm), stringResource(R.string.driving_hero_distance_label), Modifier.weight(1f))
                MetricTile(ViimFormat.duration(context, s.totalDurationSec), stringResource(R.string.driving_hero_duration_label), Modifier.weight(1f))
            }
        }
        Text(stringResource(R.string.driving_period), fontSize = 12.sp, color = ViimColors.muted, modifier = Modifier.fillMaxWidth())
        SectionTitle(stringResource(R.string.driving_performance_section))
        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(performanceTitle(s), fontWeight = FontWeight.Bold, color = ViimColors.text, fontSize = 14.sp)
                    if (s.avgScore != null) ViimChip(stringResource(R.string.driving_score_gpsChip), ChipStyle.NEUTRAL)
                }
                ScoreRing(s.avgScore)
            }
            Text(stringResource(if (s.avgScore == null) R.string.driving_performance_empty_detail else R.string.driving_performance_detail), fontSize = 12.sp, color = ViimColors.muted)
        }
        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.driving_eco_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (s.fuelLiters != null) ViimChip(stringResource(R.string.driving_eco_estimatedTag), ChipStyle.WARNING)
            }
            Text(ecoDetail(s), color = ViimColors.green, fontWeight = FontWeight.SemiBold)
        }
        ViimCard {
            Row { Text(stringResource(R.string.driving_badges_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); ViimChip(stringResource(R.string.driving_badges_status), ChipStyle.NEUTRAL) }
        }
        Button(onClick = { showStyle = true }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ViimColors.blue)) {
            Text(stringResource(R.string.driving_action_style), fontWeight = FontWeight.Bold)
        }
        SectionTitle(stringResource(R.string.driving_portrait_title))
        Criteria(s)
        ViimCard {
            Text(stringResource(R.string.driving_advice_title), fontWeight = FontWeight.Bold, color = ViimColors.warningText)
            Text(stringResource(R.string.driving_advice_detail), fontSize = 13.sp)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun Criteria(s: DrivingSummary) {
    Criterion(stringResource(R.string.driving_criteria_speed), s.avgSpeedScore, stringResource(if (s.avgSpeedScore != null) R.string.driving_criteria_speed_detail_real else R.string.driving_criteria_speed_detail))
    Criterion(stringResource(R.string.driving_criteria_smoothness), s.avgFluidityScore, stringResource(if (s.avgFluidityScore != null) R.string.driving_criteria_smoothness_detail_real else R.string.driving_criteria_smoothness_detail))
    if (s.avgEcoScore != null) Criterion(stringResource(R.string.driving_criteria_eco), s.avgEcoScore, stringResource(R.string.driving_criteria_eco_detail_real))
}

/** Portage de `DrivingStyleDetailView` : synthèse, portrait expliqué et critères mesurés. */
@Composable
private fun DrivingStyleDetail(s: DrivingSummary, onBack: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.onboarding_action_back)) }
            Text(stringResource(R.string.driving_portrait_title), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = ViimColors.blue)
        }
        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(s.includedTripCount.toString(), stringResource(R.string.driving_hero_trips_label), Modifier.weight(1f))
                    MetricTile(String.format(Locale.FRANCE, "%.0f", s.totalKm), stringResource(R.string.driving_hero_distance_label), Modifier.weight(1f))
                    MetricTile(ViimFormat.duration(context, s.totalDurationSec), stringResource(R.string.driving_hero_duration_label), Modifier.weight(1f))
                }
                // Espace explicite : l'anneau touchait la tuile « Durée » (QA 2026-12-08).
                Spacer(Modifier.width(10.dp))
                ScoreRing(s.avgScore)
            }
        }
        ViimCard {
            Text(stringResource(R.string.driving_portrait_title), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(stringResource(R.string.driving_portrait_explanation), color = ViimColors.muted)
        }
        Criteria(s)
        Spacer(Modifier.height(12.dp))
    }
}

/** Portage de `EcoSummaryRow.detailText` : litres, plage, coût en devise unique et couverture. */
@Composable
private fun ecoDetail(s: DrivingSummary): String {
    val liters = s.fuelLiters ?: return stringResource(R.string.driving_eco_savings)
    if (s.includedTripCount == 0) return stringResource(R.string.driving_eco_savings)
    val litersText = if (s.fuelLitersLowerBound != null && s.fuelLitersUpperBound != null)
        String.format(Locale.FRANCE, stringResource(R.string.driving_eco_litersRangeFormat), s.fuelLitersLowerBound, s.fuelLitersUpperBound, liters)
    else String.format(Locale.FRANCE, stringResource(R.string.driving_eco_litersFormat), liters)
    var suffix = ""
    if (s.fuelEligibleTripCount < s.includedTripCount) suffix += stringResource(R.string.driving_eco_fuelCoverageSuffixFormat, s.fuelEligibleTripCount, s.includedTripCount)
    if (s.fuelCostMinorUnits != null && s.fuelCostEligibleTripCount < s.includedTripCount) suffix += stringResource(R.string.driving_eco_costCoverageSuffixFormat, s.fuelCostEligibleTripCount, s.includedTripCount)
    val currency = s.fuelCurrency
    val cost = s.fuelCostMinorUnits
    if (cost != null && currency != null) {
        val costText = if (s.fuelCostLowerBoundMinorUnits != null && s.fuelCostUpperBoundMinorUnits != null)
            "${ViimFormat.money(s.fuelCostLowerBoundMinorUnits, currency)}–${ViimFormat.money(s.fuelCostUpperBoundMinorUnits, currency)}"
        else ViimFormat.money(cost, currency)
        return "$litersText · $costText$suffix"
    }
    return "$litersText$suffix"
}

@Composable
private fun performanceTitle(s: DrivingSummary): String = when {
    s.avgScore == null -> stringResource(R.string.driving_performance_empty)
    s.scoreEligibleTripCount < s.includedTripCount -> stringResource(R.string.driving_performance_basedOnCoveredTrips, s.scoreEligibleTripCount, s.includedTripCount)
    else -> stringResource(R.string.driving_performance_basedOnTrips, s.scoreEligibleTripCount)
}

fun scoreColor(score: Int?): Color = when {
    score == null -> ViimColors.navy
    score >= 80 -> ViimColors.success
    score >= 60 -> ViimColors.warning
    else -> ViimColors.danger
}

@Composable
private fun ScoreRing(score: Int?) {
    val color = scoreColor(score)
    val target = (score ?: 0) / 100f
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(target) { progress = target }
    val animated by androidx.compose.animation.core.animateFloatAsState(progress, label = "score")
    Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawArc(color.copy(alpha = .15f), 0f, 360f, false, style = Stroke(8.dp.toPx()))
            drawArc(color, -90f, 360f * animated, false, style = Stroke(8.dp.toPx(), cap = StrokeCap.Round))
        }
        Text(score?.toString() ?: stringResource(R.string.format_score_empty), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun Criterion(title: String, score: Int?, detail: String) {
    ViimCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (score != null) Text("$score${stringResource(R.string.driving_criteria_speed_unit)}", fontWeight = FontWeight.Bold, color = scoreColor(score))
            else ViimChip(stringResource(R.string.driving_criteria_comingSoon), ChipStyle.NEUTRAL)
        }
        if (score != null) LinearProgressIndicator(progress = { score / 100f }, modifier = Modifier.fillMaxWidth().height(6.dp), color = scoreColor(score), trackColor = scoreColor(score).copy(alpha = .15f))
        Text(detail, fontSize = 12.sp, color = ViimColors.muted)
    }
}
