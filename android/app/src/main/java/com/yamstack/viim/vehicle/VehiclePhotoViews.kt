package com.yamstack.viim.vehicle

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.R
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.ui.design.ViimColors
import com.yamstack.viim.ui.design.icon
import com.yamstack.viim.ui.design.tint
import com.yamstack.viim.ui.design.titleResource

/** Portage de `VehiclePhotoThumbnail` : photo vérifiée sinon icône générique, pastille du type de véhicule. */
@Composable
fun VehiclePhotoThumbnail(type: VehicleType, photo: VehiclePhotoResolution?) {
    Box(Modifier.size(112.dp, 84.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFEDF3F8)).border(1.dp, Color.White, RoundedCornerShape(14.dp))) {
        if (photo != null) {
            Image(painterResource(photo.drawable), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, ViimColors.text.copy(alpha = 0.45f)))))
        } else Icon(type.icon, null, tint = type.tint, modifier = Modifier.size(56.dp).align(Alignment.Center))
        Box(Modifier.align(Alignment.BottomEnd).padding(7.dp).size(26.dp).clip(CircleShape).background(type.tint), contentAlignment = Alignment.Center) {
            Icon(type.icon, null, tint = Color.White, modifier = Modifier.size(16.dp))
        }
    }
}

/** Portage de `VehiclePhotoCreditLine` : auteur (lien source) · licence (lien) · redimensionnée. */
@Composable
fun VehiclePhotoCreditLine(a: VehiclePhotoAttribution) {
    val context = LocalContext.current
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val style = Modifier
        Text(stringResource(R.string.vehicle_photo_authorFormat, a.author), fontSize = 10.sp, color = ViimColors.muted, textDecoration = TextDecoration.Underline,
            maxLines = 1, modifier = style.clickable { open(a.sourceURL) }.weight(1f, fill = false))
        Text("·", fontSize = 10.sp, color = ViimColors.muted)
        Text(a.license.displayName, fontSize = 10.sp, color = ViimColors.muted, textDecoration = TextDecoration.Underline, modifier = style.clickable { open(a.license.url) })
        Text("·", fontSize = 10.sp, color = ViimColors.muted)
        Text(stringResource(R.string.vehicle_photo_modified), fontSize = 10.sp, color = ViimColors.muted)
    }
}

/** Portage de `VehiclePreviewCard` (inscription). */
@Composable
fun VehiclePreviewCard(type: VehicleType, brand: String, model: String, year: String) {
    val photo = VehiclePhotoCatalog.resolve(type, brand, model, year)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        if (photo != null) {
            Image(painterResource(photo.drawable), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(12.dp)))
            VehiclePhotoCreditLine(photo.attribution)
        } else Icon(type.icon, null, tint = type.tint, modifier = Modifier.size(72.dp))
        val name = listOf(brand, model, year).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { stringResource(type.titleResource) }
        Text(name.uppercase(), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = ViimColors.text)
        Text(stringResource(R.string.onboarding_vehicle_preview_detail), fontSize = 12.sp, color = ViimColors.muted)
    }
}
