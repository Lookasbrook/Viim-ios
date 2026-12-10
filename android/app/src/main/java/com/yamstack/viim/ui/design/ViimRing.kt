package com.yamstack.viim.ui.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.trip.TripMarkerState

/** Anneau Viim : piste en pointillés (route latérite) et arc qui se remplit une fois. */
@Composable
fun ViimRing(
    progress: Float?,
    tint: Color,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = 8.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val reduceMotion = ViimMotion.rememberReduceMotionEnabled()
    val shown = remember { Animatable(0f) }
    LaunchedEffect(progress, reduceMotion) {
        val target = (progress ?: 0f).coerceIn(0f, 1f)
        if (reduceMotion) shown.snapTo(target) else shown.animateTo(target, spring(dampingRatio = 0.9f, stiffness = 60f))
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val w = strokeWidth.toPx()
            val inset = w / 2
            val arcSize = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
            val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
            drawArc(
                ViimColors.cardBorder, 0f, 360f, false, topLeft, arcSize,
                style = Stroke(w * 0.45f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 7.dp.toPx())))
            )
            if (progress != null) {
                drawArc(tint, -90f, 360f * shown.value, false, topLeft, arcSize, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
        content()
    }
}

/** Pastille de repère d'un trajet. */
@Composable
fun TripMarkerDot(state: TripMarkerState, icon: ImageVector, label: String, size: Dp = 30.dp) {
    val (fg, bg) = when (state) {
        TripMarkerState.REACHED -> Color.White to ViimColors.nereGreen
        TripMarkerState.NOT_REACHED -> ViimColors.laterite to ViimColors.laterite.copy(alpha = 0.14f)
        TripMarkerState.UNAVAILABLE -> ViimColors.muted.copy(alpha = 0.6f) to ViimColors.background
    }
    val stateText = when (state) {
        TripMarkerState.REACHED -> "repère atteint"
        TripMarkerState.NOT_REACHED -> "à travailler"
        TripMarkerState.UNAVAILABLE -> "indisponible"
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "$label : $stateText" }
    ) {
        Box(
            Modifier.size(size).clip(CircleShape).background(bg)
                .then(if (state == TripMarkerState.UNAVAILABLE) Modifier.border(1.dp, ViimColors.cardBorder, CircleShape) else Modifier),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(size * 0.5f))
        }
        if (label.isNotEmpty()) Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ViimColors.muted, maxLines = 1)
    }
}
