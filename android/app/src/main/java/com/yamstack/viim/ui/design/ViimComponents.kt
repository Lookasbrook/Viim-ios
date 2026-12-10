package com.yamstack.viim.ui.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.core.VehicleType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Carte Harmattan : blanc chaud, bordure 1 dp Sable (#EDE5D8), sans ombre floue lourde. */
@Composable
fun ViimCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val m = modifier.fillMaxWidth()
    Card(
        modifier = if (onClick != null) m.clip(shape).clickable(onClick = onClick) else m,
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = ViimColors.cardSurface),
        border = BorderStroke(1.dp, ViimColors.cardBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
}

/** Carte héro dégradée Indigo Pagne (#1F2766 → #2F3A8F → #3E4CA8). */
@Composable
fun GradientHeroCard(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(ViimColors.indigoDeep, ViimColors.indigo, ViimColors.blue)
                )
            ),
        content = content
    )
}

/** Carte de trajet dotée d'une barre verticale d'accent selon le type de véhicule. */
@Composable
fun VehicleAccentTripCard(
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier.fillMaxWidth().clip(shape).clickable(onClick = onClick),
        shape = shape,
        color = ViimColors.cardSurface,
        border = BorderStroke(1.dp, ViimColors.cardBorder),
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(accentColor))
            Row(
                modifier = Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

/**
 * Illustration Harmattan : horizon plat du Sahel, soleil latérite levant et route tracée animée.
 */
@Composable
fun SunriseHorizon(
    vehicleType: VehicleType? = null,
    modifier: Modifier = Modifier
) {
    val reduceMotion = ViimMotion.rememberReduceMotionEnabled()
    var revealed by remember { mutableStateOf(reduceMotion) }
    LaunchedEffect(reduceMotion) { if (!reduceMotion) revealed = true }
    val progress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reduceMotion) 0 else ViimMotion.ENTRANCE_MS,
            easing = FastOutSlowInEasing
        ),
        label = "sunriseHorizonProgress"
    )
    val vehicleIcon = when (vehicleType) {
        VehicleType.VOITURE -> Icons.Default.DirectionsCar
        VehicleType.VELO -> Icons.AutoMirrored.Filled.DirectionsBike
        else -> Icons.Default.TwoWheeler
    }

    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val horizonY = h * 0.78f
            val sunCenter = Offset(w * 0.86f, horizonY - h * 0.16f * progress)

            // Halo Soleil Faso + disque Latérite
            drawCircle(
                color = ViimColors.gold.copy(alpha = 0.22f * progress),
                radius = 28.dp.toPx(),
                center = sunCenter
            )
            drawCircle(
                color = ViimColors.laterite.copy(alpha = 0.88f),
                radius = 13.dp.toPx(),
                center = sunCenter
            )

            // Ligne d'horizon plane du Sahel
            drawLine(
                color = Color.White.copy(alpha = 0.20f),
                start = Offset(w * 0.45f, horizonY),
                end = Offset(w * 0.96f, horizonY),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round
            )

            // Route tracée en douceur jusqu'à l'horizon
            val routeEndX = w * (0.50f + 0.36f * progress)
            val routePath = Path().apply {
                moveTo(w * 0.50f, h * 0.92f)
                quadraticTo(w * 0.66f, horizonY + h * 0.02f, routeEndX, horizonY)
            }
            drawPath(
                path = routePath,
                color = Color.White.copy(alpha = 0.35f),
                style = Stroke(
                    width = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                )
            )
            drawCircle(
                color = ViimColors.gold,
                radius = 3.5.dp.toPx(),
                center = Offset(routeEndX, horizonY)
            )
        }
        Icon(
            imageVector = vehicleIcon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.85f * progress),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 26.dp, bottom = 14.dp)
                .size(18.dp)
        )
    }
}

/**
 * Jauge demi-arc 180° + soleil levant animé pour « Votre note ».
 * Conserve un contraste >= 7:1 sur fond clair comme sur fond Indigo Pagne.
 */
@Composable
fun SunScoreGauge(
    score: Int?,
    onDark: Boolean = false,
    modifier: Modifier = Modifier
) {
    val reduceMotion = ViimMotion.rememberReduceMotionEnabled()
    val target = ((score ?: 0).coerceIn(0, 100)) / 100f
    var progress by remember { mutableFloatStateOf(if (reduceMotion) target else 0f) }
    LaunchedEffect(target, reduceMotion) { progress = target }
    val animated by animateFloatAsState(
        targetValue = progress,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else ViimMotion.ENTRANCE_MS),
        label = "sunScoreGauge"
    )

    val arcColor = when {
        score == null -> if (onDark) Color.White.copy(alpha = 0.45f) else ViimColors.muted
        score >= 80 -> if (onDark) Color(0xFF7BE0B5) else ViimColors.nereGreen
        score >= 60 -> ViimColors.gold
        else -> if (onDark) Color(0xFFFFB4AB) else ViimColors.warningText
    }
    val trackColor = if (onDark) Color.White.copy(alpha = 0.20f) else ViimColors.cardBorder
    val valueColor = if (onDark) Color.White else ViimColors.text
    val subColor = if (onDark) Color.White.copy(alpha = 0.82f) else ViimColors.muted

    Box(modifier.size(width = 112.dp, height = 66.dp), contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp)) {
            val strokePx = 9.dp.toPx()
            val diameter = minOf(size.width, size.height * 1.85f)
            val left = (size.width - diameter) / 2f
            val top = size.height - diameter / 2f - strokePx / 2f
            val arcSize = Size(diameter, diameter)

            drawArc(
                color = trackColor,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(left, top),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            if (score != null && animated > 0f) {
                drawArc(
                    color = arcColor,
                    startAngle = 180f,
                    sweepAngle = 180f * animated,
                    useCenter = false,
                    topLeft = Offset(left, top),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
                val angleRad = PI * (1.0 - animated)
                val radius = diameter / 2f
                val cx = left + radius + radius * cos(angleRad).toFloat()
                val cy = top + radius - radius * sin(angleRad).toFloat()
                drawCircle(color = ViimColors.laterite, radius = 5.dp.toPx(), center = Offset(cx, cy))
                drawCircle(color = ViimColors.gold, radius = 2.5.dp.toPx(), center = Offset(cx, cy))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = score?.toString() ?: "--",
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                color = valueColor,
                lineHeight = 26.sp
            )
            Text(
                text = "/ 100",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = subColor
            )
        }
    }
}

/** Pastille de tendance hebdomadaire (`▲ +4` / `▼ -2`) avec léger rebond 4 dp. */
@Composable
fun TrendChip(delta: Int, modifier: Modifier = Modifier) {
    val reduceMotion = ViimMotion.rememberReduceMotionEnabled()
    val bounceY = remember { Animatable(0f) }
    LaunchedEffect(delta, reduceMotion) {
        if (!reduceMotion && delta != 0) {
            bounceY.snapTo(4f)
            bounceY.animateTo(0f, tween(durationMillis = ViimMotion.MICRO_MS))
        } else {
            bounceY.snapTo(0f)
        }
    }
    val (bg, fg, label) = when {
        delta > 0 -> Triple(ViimColors.nereGreen.copy(alpha = 0.14f), ViimColors.nereGreen, "▲ +$delta")
        delta < 0 -> Triple(ViimColors.warning.copy(alpha = 0.16f), ViimColors.warningText, "▼ $delta")
        else -> Triple(ViimColors.muted.copy(alpha = 0.12f), ViimColors.muted, "= 0")
    }
    Text(
        text = label,
        color = fg,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = modifier
            .offset(y = (-bounceY.value).dp)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.24f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

/** Tuile statistique plein soleil : chiffre >= 22 sp ExtraBold, libellé >= 13 sp Ardoise. */
@Composable
fun StatTile(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = ViimColors.text
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(ViimColors.background)
            .border(1.dp, ViimColors.cardBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = ViimColors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Carte bon plan sponsorisée : fond Sable gris (#F1ECE3), bordure pointillée,
 * badge « Sponsorisé » en haut à gauche, bouton « Masquer 30 jours », zéro animation ni couleur de statut.
 */
@Composable
fun SponsoredSlotCard(
    partnerName: String,
    title: String,
    body: String,
    ctaLabel: String,
    badgeLabel: String,
    hideLabel: String,
    onOpen: () -> Unit,
    onHide30Days: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ViimColors.sponsoredSand)
            .drawBehind {
                drawRoundRect(
                    color = ViimColors.muted.copy(alpha = 0.35f),
                    cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                    style = Stroke(
                        width = 1.2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
                    )
                )
            }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = badgeLabel,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = ViimColors.muted,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.72f))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
            if (partnerName.isNotBlank()) {
                Text(
                    text = partnerName,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ViimColors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = ViimColors.text)
        Text(body, fontSize = 13.sp, color = ViimColors.muted)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onHide30Days, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                Text(hideLabel, fontSize = 12.sp, color = ViimColors.muted)
            }
            TextButton(onClick = onOpen, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                Text(ctaLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ViimColors.indigo)
            }
        }
    }
}

enum class ChipStyle(val fg: Color) {
    SUCCESS(ViimColors.nereGreen),
    WARNING(ViimColors.warningText),
    DANGER(ViimColors.danger),
    NEUTRAL(ViimColors.indigo)
}

@Composable
fun ViimChip(text: String, style: ChipStyle) {
    Text(
        text = text,
        color = style.fg,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(style.fg.copy(alpha = .12f))
            .border(1.dp, style.fg.copy(alpha = .22f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

@Composable
fun SectionTitle(text: String, trailing: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, start = 2.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ViimColors.text, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun StatusRow(icon: ImageVector, title: String, detail: String, tint: Color, showDivider: Boolean = true) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(tint.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = ViimColors.text, fontSize = 14.sp)
                Text(detail, color = ViimColors.muted, fontSize = 12.sp)
            }
        }
        if (showDivider) HorizontalDivider(color = ViimColors.cardBorder)
    }
}

@Composable
fun MetricTile(value: String, label: String, modifier: Modifier = Modifier, tint: Color = ViimColors.text) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(ViimColors.background)
            .border(1.dp, ViimColors.cardBorder, RoundedCornerShape(12.dp))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = tint, maxLines = 1)
        Text(label, fontSize = 11.sp, color = ViimColors.muted, maxLines = 1)
    }
}

@Composable
fun InfoRow(label: String, value: String, valueColor: Color = ViimColors.text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, color = ViimColors.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(value, color = valueColor, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Ligne d'action secondaire unique (miroir de `ViimLinkRow` iOS) : fond teinté léger, rayon 12, chevron. */
@Composable
fun ViimLinkRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    tint: Color = ViimColors.indigo,
    detail: String? = null
) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = tint.copy(alpha = 0.07f), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = ViimColors.text, modifier = Modifier.weight(1f))
            detail?.let { Text(it, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ViimColors.muted) }
            Icon(Icons.Default.ChevronRight, null, tint = ViimColors.muted)
        }
    }
}

/** Titre d'onglet racine, identique sur les 4 onglets. */
@Composable
fun ScreenTitle(text: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = ViimColors.text)
        subtitle?.let { Text(it, fontSize = 14.sp, color = ViimColors.muted) }
    }
}
