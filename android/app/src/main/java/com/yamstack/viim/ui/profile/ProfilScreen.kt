package com.yamstack.viim.ui.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.location.LocationTrackingService
import com.yamstack.viim.onboarding.OnboardingValidation
import com.yamstack.viim.ui.design.*
import java.util.Locale

/** Portage de `ProfilView.swift` (identité, véhicule, odomètre, mode économie, diagnostics). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilScreen(onBack: () -> Unit, suggestedVehicle: VehicleType? = null) {
    val context = LocalContext.current
    val graph = context.viim
    val profile by graph.profiles.profile.collectAsState()
    val trips by graph.tripManager.state.collectAsState()
    var odometerInput by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<Int?>(null) }
    var vehicleMessage by remember { mutableStateOf<Int?>(null) }
    var economy by remember { mutableStateOf(graph.profiles.batterySavingMode) }
    val sponsoredEnabled by graph.sponsoredRepository.isUserEnabled.collectAsState()
    val p = profile ?: return
    var selectedVehicle by remember(p.vehicle, suggestedVehicle) { mutableStateOf(suggestedVehicle ?: p.vehicle) }
    val odometer = p.odometerBaselineKm?.let { base -> base + trips.recentTrips.filter { it.includedInSummary && it.startMs >= (p.odometerBaselineDateMs ?: 0) }.sumOf { it.distanceKm } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.onboarding_action_back)) }
            Text(stringResource(R.string.profile_title), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        ViimCard {
            Text(stringResource(R.string.profile_section_account), fontWeight = FontWeight.Bold)
            InfoRow(stringResource(R.string.profile_name), p.firstName)
            InfoRow(stringResource(R.string.onboarding_identity_phone_label), p.phoneNumber)
            InfoRow(stringResource(R.string.profile_vehicle), p.vehicleDisplayName ?: stringResource(p.vehicle.titleResource))
        }
        ViimCard {
            Text(stringResource(R.string.profile_vehicle_changeTitle), fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VehicleType.entries.forEach { vt ->
                    FilterChip(
                        selected = selectedVehicle == vt,
                        onClick = { selectedVehicle = vt },
                        label = { Text(stringResource(vt.titleResource)) }
                    )
                }
            }
            if (selectedVehicle != p.vehicle) {
                Button(onClick = {
                    graph.profiles.save(p.copy(vehicleType = selectedVehicle.storageValue))
                    vehicleMessage = R.string.profile_vehicle_changeSaved
                }) { Text(stringResource(R.string.profile_vehicle_changeConfirm)) }
            }
            vehicleMessage?.let { Text(stringResource(it), fontSize = 12.sp, color = ViimColors.success) }
        }
        ViimCard {
            Text(stringResource(R.string.profile_section_odometer), fontWeight = FontWeight.Bold)
            odometer?.let { InfoRow(stringResource(R.string.profile_odometer_current), String.format(Locale.FRANCE, "%.0f km", it)) }
            OutlinedTextField(odometerInput, { odometerInput = it }, label = { Text(stringResource(R.string.profile_odometer_placeholder)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                val value = OnboardingValidation.odometer(odometerInput)
                message = if (value == null) R.string.profile_odometer_invalid else {
                    graph.profiles.save(p.copy(odometerBaselineKm = value, odometerBaselineDateMs = System.currentTimeMillis())); odometerInput = ""; R.string.profile_odometer_saved
                }
            }) { Text(stringResource(R.string.profile_odometer_save)) }
            Text(stringResource(R.string.profile_odometer_help), fontSize = 12.sp, color = ViimColors.muted)
            message?.let { Text(stringResource(it), fontSize = 13.sp) }
        }
        ProfileFuelSections(p)
        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.profile_batterySaving_title), fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.profile_batterySaving_detail), fontSize = 12.sp, color = ViimColors.muted)
                }
                Switch(economy, {
                    economy = it; graph.profiles.batterySavingMode = it
                    if (LocationTrackingService.running.value) LocationTrackingService.start(context, "batterySavingChanged")
                })
            }
        }
        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.profile_sponsored_title), fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.profile_sponsored_detail), fontSize = 12.sp, color = ViimColors.muted)
                }
                Switch(
                    checked = sponsoredEnabled,
                    onCheckedChange = { graph.sponsoredRepository.setUserEnabled(it) }
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
