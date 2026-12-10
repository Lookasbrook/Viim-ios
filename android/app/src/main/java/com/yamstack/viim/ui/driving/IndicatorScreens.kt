package com.yamstack.viim.ui.driving

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.core.TripRole
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.trip.*
import com.yamstack.viim.ui.ViimFormat
import com.yamstack.viim.ui.design.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class IndicatorSnapshot(val indicator: DrivingIndicator, val value: Double?, val comparison: IndicatorComparison) {
    companion object {
        fun make(indicator: DrivingIndicator, summary: DrivingSummary, trips: List<StoredTrip>, vehicle: VehicleType, nowMs: Long): IndicatorSnapshot {
            val comparison = DrivingIndicators.comparison(indicator, trips, vehicle, nowMs)
            val fallback = when (indicator) {
                DrivingIndicator.SPEED -> TripMetricsCalculator.summarySpeedScoreMetric(summary).value?.toDouble()
                DrivingIndicator.SMOOTHNESS -> summary.avgFluidityScore?.toDouble()
                DrivingIndicator.CONSUMPTION -> DrivingInsights.litersPer100Km(summary)
            }
            return IndicatorSnapshot(indicator, comparison.current ?: fallback, comparison)
        }
    }
}

val DrivingIndicator.title get() = when (this) {
    DrivingIndicator.SPEED -> "Score vitesse estimé"
    DrivingIndicator.SMOOTHNESS -> "Variations de vitesse"
    DrivingIndicator.CONSUMPTION -> "Consommation estimée"
}
val DrivingIndicator.subtitle get() = when (this) {
    DrivingIndicator.SPEED -> "Durée et ampleur au-dessus du seuil Viim"
    DrivingIndicator.SMOOTHNESS -> "Freinages et accélérations, score estimé"
    DrivingIndicator.CONSUMPTION -> "Litres pour 100 km, d'après votre véhicule"
}
val DrivingIndicator.icon: ImageVector get() = when (this) {
    DrivingIndicator.SPEED -> Icons.Default.Speed
    DrivingIndicator.SMOOTHNESS -> Icons.AutoMirrored.Filled.ShowChart
    DrivingIndicator.CONSUMPTION -> Icons.Default.LocalGasStation
}
val DrivingIndicator.shortLabel get() = when (this) {
    DrivingIndicator.SPEED -> "Vitesse"
    DrivingIndicator.SMOOTHNESS -> "Variations"
    DrivingIndicator.CONSUMPTION -> "Carburant"
}
fun DrivingIndicator.valueText(v: Double?): String = when {
    v == null -> "—"
    this == DrivingIndicator.CONSUMPTION -> String.format(Locale.FRANCE, "%.1f", v)
    else -> v.roundToInt().toString()
}
val DrivingIndicator.unitText get() = if (this == DrivingIndicator.CONSUMPTION) "L/100 km" else "/100"
fun DrivingIndicator.tint(v: Double?): Color = when {
    v == null -> ViimColors.muted
    this == DrivingIndicator.CONSUMPTION -> ViimColors.indigo
    v >= 80 -> ViimColors.nereGreen
    v >= 60 -> ViimColors.warning
    else -> ViimColors.laterite
}
fun DrivingIndicator.comparisonText(c: IndicatorComparison): String = when (c.outcome) {
    IndicatorComparison.Outcome.INSUFFICIENT_DATA -> "Pas encore assez de trajets pour comparer"
    IndicatorComparison.Outcome.STABLE -> "Stable par rapport à vos 30 jours précédents"
    else -> {
        val d = c.delta ?: 0.0
        val sign = if (d >= 0) "+" else "−"
        val unit = if (this == DrivingIndicator.CONSUMPTION) " %" else " pts"
        "$sign${abs(d).roundToInt()}$unit par rapport à vos 30 jours précédents"
    }
}
fun comparisonColor(c: IndicatorComparison): Color = when (c.outcome) {
    IndicatorComparison.Outcome.BETTER -> ViimColors.nereGreen
    IndicatorComparison.Outcome.WORSE -> ViimColors.laterite
    else -> ViimColors.muted
}
val DrivingIndicator.explanation get() = when (this) {
    DrivingIndicator.SPEED -> "Viim regarde combien de temps et de combien vous roulez au-dessus d'un seuil fixe propre à votre véhicule (80 km/h moto, 100 km/h voiture, 35 km/h vélo, plus une marge). Viim ne connaît pas la limitation de chaque route : ce score ne dit pas si vous avez respecté le Code de la route."
    DrivingIndicator.SMOOTHNESS -> "Viim estime vos changements brusques de vitesse à partir du GPS et des capteurs du téléphone, ramenés à la distance parcourue. La qualité dépend du signal GPS et de la position du téléphone."
    DrivingIndicator.CONSUMPTION -> "Viim estime les litres consommés à partir de la fiche de votre véhicule, de la distance et de votre façon de rouler. Ce n'est pas une mesure à la pompe : comparez-la à vos pleins réels."
}
fun DrivingIndicator.advice(v: VehicleType): String = when {
    this == DrivingIndicator.SPEED && v == VehicleType.MOTO -> "Sur les grands axes, gardez une marge sous le seuil : à moto, chaque km/h en plus allonge la distance de freinage."
    this == DrivingIndicator.SPEED -> "Réglez votre allure sur la circulation et gardez de la marge avant les carrefours et les écoles."
    this == DrivingIndicator.SMOOTHNESS && v == VehicleType.MOTO -> "Relâchez la poignée plus tôt à l'approche des feux et des ralentisseurs : vous freinerez moins fort."
    this == DrivingIndicator.SMOOTHNESS -> "Anticipez les arrêts en levant le pied plus tôt ; vous gagnez en douceur et en carburant."
    v == VehicleType.MOTO -> "Pneus bien gonflés, chaîne graissée et accélérations progressives réduisent la consommation."
    else -> "Évitez les accélérations fortes et le moteur qui tourne à l'arrêt ; vérifiez la pression des pneus chaque mois."
}

@Composable
fun BackTitle(title: String, onBack: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") }
    Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = ViimColors.text)
}

@Composable
fun IndicatorCard(s: IndicatorSnapshot, onClick: () -> Unit) {
    val ind = s.indicator
    val tint = ind.tint(s.value)
    ViimCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ViimRing(
                progress = if (ind == DrivingIndicator.CONSUMPTION) null else s.value?.let { (it / 100).toFloat() },
                tint = tint, modifier = Modifier.size(66.dp), strokeWidth = 7.dp
            ) {
                Text(ind.valueText(s.value), fontSize = if (ind == DrivingIndicator.CONSUMPTION) 16.sp else 20.sp, fontWeight = FontWeight.ExtraBold,
                    color = if (s.value == null) ViimColors.muted else ViimColors.text)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(ind.title, fontWeight = FontWeight.Bold, color = ViimColors.text, fontSize = 15.sp)
                Text(ind.subtitle, fontSize = 12.sp, color = ViimColors.muted)
                Text(ind.comparisonText(s.comparison), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = comparisonColor(s.comparison))
            }
            Icon(Icons.Default.ChevronRight, null, tint = ViimColors.muted)
        }
    }
}

@Composable
fun IndicatorDetailScreen(s: IndicatorSnapshot, vehicle: VehicleType, trips: List<StoredTrip>, onBack: () -> Unit, onOpenMethod: () -> Unit) {
    val ind = s.indicator
    val tint = ind.tint(s.value)
    val recent = DrivingIndicators.eligibleTrips(trips, vehicle).take(8)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackTitle(ind.shortLabel, onBack)
        ViimCard {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("30 DERNIERS JOURS", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ViimColors.muted)
                ViimRing(
                    progress = if (ind == DrivingIndicator.CONSUMPTION) null else s.value?.let { (it / 100).toFloat() },
                    tint = tint, modifier = Modifier.size(180.dp), strokeWidth = 14.dp
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(ind.icon, null, tint = tint)
                        Text(ind.valueText(s.value), fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, color = ViimColors.text)
                        Text(if (s.value == null) "Pas encore de données" else ind.unitText, fontSize = 12.sp, color = ViimColors.muted)
                    }
                }
                Text(ind.comparisonText(s.comparison), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = comparisonColor(s.comparison), textAlign = TextAlign.Center)
            }
        }
        ViimCard {
            Text("Ce que Viim mesure", fontWeight = FontWeight.Bold, color = ViimColors.text)
            Text(ind.explanation, fontSize = 13.sp, color = ViimColors.muted)
        }
        if (ind != DrivingIndicator.CONSUMPTION && recent.isNotEmpty()) ViimCard {
            Text("Vos derniers trajets", fontWeight = FontWeight.Bold, color = ViimColors.text)
            Text("Pastille verte : score estimé d'au moins ${DrivingIndicators.MARKER_THRESHOLD}/100 sur ce trajet.", fontSize = 12.sp, color = ViimColors.muted)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                recent.forEach { TripMarkerDot(DrivingIndicators.marker(ind, it), ind.icon, ViimFormat.dayMonth(it.endMs)) }
            }
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFFFFF7E2)).padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(ViimColors.gold.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Icon(vehicle.icon, null, tint = ViimColors.goldText, modifier = Modifier.size(18.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Conseil", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ViimColors.goldText)
                Text(ind.advice(vehicle), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ViimColors.text)
            }
        }
        OutlinedButton(onClick = onOpenMethod, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, ViimColors.indigo.copy(alpha = 0.3f))) {
            Icon(Icons.Default.Functions, null, tint = ViimColors.indigo); Spacer(Modifier.width(8.dp))
            Text("Méthode de calcul", fontWeight = FontWeight.Bold, color = ViimColors.indigo)
        }
        Spacer(Modifier.height(12.dp))
    }
}

private val methodSections = listOf(
    Triple("Quels trajets comptent", Icons.Default.Verified, listOf(
        "Seuls les trajets au volant ou au guidon, jugés fiables, entrent dans vos chiffres.",
        "Les trajets passager, taxi ou bus sont exclus de vos chiffres.",
        "Les moyennes sont pondérées par la distance : un long trajet compte plus qu'un court.")),
    Triple("Score vitesse estimé", Icons.Default.Speed, listOf(
        "Seuil Viim : 80 km/h moto, 100 km/h voiture, 35 km/h vélo, plus une marge de tolérance.",
        "Le score baisse avec la durée passée au-dessus du seuil et avec l'ampleur du dépassement.",
        "Viim ne connaît pas les limitations de chaque route : ce n'est pas un contrôle du Code de la route.")),
    Triple("Variations de vitesse", Icons.AutoMirrored.Filled.ShowChart, listOf(
        "Estimées à partir des accélérations GPS et des capteurs du téléphone, rapportées à la distance.",
        "Un téléphone qui bouge beaucoup ou un GPS faible rendent l'estimation moins sûre.")),
    Triple("Consommation estimée", Icons.Default.LocalGasStation, listOf(
        "Calculée avec la fiche de consommation de votre véhicule, la distance et votre conduite.",
        "Le coût utilise le prix du litre affiché avec sa source et sa date.",
        "C'est une estimation : vos pleins réels restent la référence.")),
    Triple("Comparaison avec vos 30 jours précédents", Icons.Default.CalendarMonth, listOf(
        "Viim compare les 30 derniers jours aux 30 jours d'avant, avec le même véhicule et la même méthode.",
        "Il faut au moins 5 trajets et 20 km dans chaque période ; sinon Viim l'indique.",
        "Écart de moins de 3 points (ou de 5 % pour le carburant) : « stable ».")),
    Triple("Ce que Viim ne mesure pas", Icons.Default.VisibilityOff, listOf(
        "L'usage du téléphone en roulant, la fatigue ou l'attention ne sont pas mesurés.",
        "Viim ne compare pas vos chiffres à ceux d'autres conducteurs."))
)

@Composable
fun CalculationMethodScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackTitle("Méthode de calcul", onBack)
        methodSections.forEach { (title, icon, lines) ->
            ViimCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(icon, null, tint = ViimColors.indigo, modifier = Modifier.size(18.dp))
                    Text(title, fontWeight = FontWeight.Bold, color = ViimColors.text)
                }
                lines.forEach { line ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.padding(top = 7.dp).size(5.dp).clip(CircleShape).background(ViimColors.laterite))
                        Text(line, fontSize = 13.sp, color = ViimColors.muted)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

private data class Tip(val icon: ImageVector, val tint: Color, val title: String, val text: String)
private val tips = listOf(
    Tip(Icons.Default.BatteryChargingFull, ViimColors.nereGreen, "Batterie et chaleur", "Au-dessous de 20 % de batterie ou en plein soleil, le téléphone limite le GPS. Gardez-le à l'ombre et chargé."),
    Tip(Icons.Default.EnergySavingsLeaf, ViimColors.goldText, "Économiseur de batterie", "Ce mode peut retarder la détection des départs. Désactivez-le si des trajets manquent."),
    Tip(Icons.Default.PhoneAndroid, ViimColors.indigo, "Téléphone bien placé", "Dans la poche ou fixé au guidon, mais pas en main : les mesures de variations restent plus justes."),
    Tip(Icons.Default.People, ViimColors.laterite, "Passager ? Dites-le", "En taxi, bus ou à l'arrière d'une moto, marquez le trajet « Passager » : il sort de vos chiffres.")
)

@Composable
fun RecordingTipsRow() {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        tips.forEach { tip ->
            Surface(shape = RoundedCornerShape(16.dp), color = ViimColors.cardSurface, border = BorderStroke(1.dp, ViimColors.cardBorder), modifier = Modifier.width(230.dp).height(176.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(tip.tint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                        Icon(tip.icon, null, tint = tip.tint, modifier = Modifier.size(20.dp))
                    }
                    Text(tip.title, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ViimColors.text)
                    Text(tip.text, fontSize = 12.sp, color = ViimColors.muted)
                }
            }
        }
    }
}

@Composable
fun RecentTripsRow(trips: List<StoredTrip>, onOpen: (StoredTrip) -> Unit) {
    val context = LocalContext.current
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        trips.forEach { trip ->
            Surface(onClick = { onOpen(trip) }, shape = RoundedCornerShape(16.dp), color = ViimColors.cardSurface, border = BorderStroke(1.dp, ViimColors.cardBorder), modifier = Modifier.width(170.dp)) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.yamstack.viim.ui.trips.RouteThumbnail(trip, Modifier.fillMaxWidth().height(92.dp))
                    Text(ViimFormat.tripDate(trip.startMs), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ViimColors.text, maxLines = 1)
                    Row {
                        Text(if (trip.isTrustedForDisplay) ViimFormat.distance(context, trip.distanceKm) else "—", fontSize = 12.sp, color = ViimColors.muted, modifier = Modifier.weight(1f))
                        val driver = trip.role != TripRole.PASSAGER_TRANSPORT
                        Text(if (driver) "Au volant" else "Passager", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (driver) ViimColors.nereGreen else ViimColors.muted)
                    }
                }
            }
        }
    }
}
