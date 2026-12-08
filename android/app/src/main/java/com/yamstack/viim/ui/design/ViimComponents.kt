package com.yamstack.viim.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Portage de `ViimCard.swift` : carte blanche arrondie, ombre légère. */
@Composable
fun ViimCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth()
    Card(
        modifier = if (onClick != null) m.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick) else m,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
}

enum class ChipStyle(val fg: Color) { SUCCESS(ViimColors.success), WARNING(ViimColors.warningText), DANGER(ViimColors.danger), NEUTRAL(ViimColors.blue) }

@Composable
fun ViimChip(text: String, style: ChipStyle) {
    Text(text, color = style.fg, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(style.fg.copy(alpha = .12f)).padding(horizontal = 10.dp, vertical = 4.dp))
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
        if (showDivider) HorizontalDivider(color = ViimColors.muted.copy(alpha = .15f))
    }
}

@Composable
fun MetricTile(value: String, label: String, modifier: Modifier = Modifier, tint: Color = ViimColors.text) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(ViimColors.background).padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = tint, maxLines = 1)
        Text(label, fontSize = 11.sp, color = ViimColors.muted, maxLines = 1)
    }
}

@Composable
fun InfoRow(label: String, value: String, valueColor: androidx.compose.ui.graphics.Color = ViimColors.text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, color = ViimColors.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(value, color = valueColor, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
