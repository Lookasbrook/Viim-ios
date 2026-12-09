package com.yamstack.viim.ui.profile

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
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
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.fuel.*
import com.yamstack.viim.profile.UserProfile
import com.yamstack.viim.ui.ViimFormat
import com.yamstack.viim.ui.design.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

/** Miroir de `FuelPriceEditorPolicy`. */
object FuelPriceEditorPolicy {
    fun priceText(value: Double, locale: Locale = Locale.getDefault()): String =
        NumberFormat.getNumberInstance(locale).apply { minimumFractionDigits = 0; maximumFractionDigits = 3; isGroupingUsed = false }.format(value)

    fun parse(text: String): Double? = text.trim().replace(",", ".").replace(" ", "").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

    /** Un prix officiel inchangé garde sa provenance ; toute autre saisie devient un prix utilisateur daté. */
    fun settingsForSave(current: FuelSettings, type: VehicleFuelType, currency: SupportedCurrency, price: Double, nowMs: Long): FuelSettings {
        // Un prix officiel inchangé garde sa provenance tant qu'il est valide ; périmé, le confirmer
        // en fait un prix saisi par l'utilisateur, daté d'aujourd'hui.
        if (current.priceSource == FuelPriceSource.OFFICIAL_PUBLIC_DATA && current.fuelType == type.storage &&
            current.currency == currency.code && abs(current.pricePerLiter - price) < 0.000_001 &&
            current.canSnapshotCost(nowMs)) return current
        return FuelSettings(currency.code, price, FuelPriceSource.USER_PROVIDED.storage, nowMs, type.storage)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FuelSettingsSection(profile: UserProfile) {
    val context = LocalContext.current
    val graph = context.viim
    val scope = rememberCoroutineScope()
    val settings by graph.profiles.fuelSettings.collectAsState()
    var type by remember(profile.fuelType) { mutableStateOf(profile.vehicleFuelType) }
    var currency by remember(settings.currency) { mutableStateOf(settings.supportedCurrency) }
    // Ne jamais préremplir un prix par défaut non vérifié (R3) : champ vide si UNVERIFIED_DEFAULT.
    var priceText by remember(settings) {
        mutableStateOf(
            if (settings.priceSource == FuelPriceSource.UNVERIFIED_DEFAULT) ""
            else FuelPriceEditorPolicy.priceText(settings.pricePerLiter)
        )
    }
    var showManualEdit by remember(settings) {
        // Prix absent ou périmé : le formulaire est ouvert d'office pour saisir un prix à jour.
        mutableStateOf(
            settings.priceSource == FuelPriceSource.UNVERIFIED_DEFAULT ||
                !settings.canSnapshotCost(System.currentTimeMillis())
        )
    }
    var feedback by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    var loadingOfficial by remember { mutableStateOf(false) }

    ViimCard {
        Text(stringResource(R.string.profile_section_fuel), fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.profile_fuelType), fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VehicleFuelType.entries.forEach {
                FilterChip(
                    selected = type == it,
                    onClick = {
                        type = it
                        if (it != VehicleFuelType.ELECTRIC) {
                            scope.launch {
                                graph.profiles.save(profile.copy(fuelType = it.storage))
                            }
                        }
                    },
                    label = { Text(stringResource(it.label)) },
                    enabled = !loadingOfficial
                )
            }
        }

        val now = System.currentTimeMillis()
        if (type?.supportsLiquidFuelEstimate != false) {
            if (settings.priceSource != FuelPriceSource.UNVERIFIED_DEFAULT && settings.canSnapshotCost(now)) {
                val formattedPrice = ViimFormat.money(
                    Math.round(settings.pricePerLiter * settings.supportedCurrency.minorUnitScale),
                    settings.supportedCurrency
                )
                val locLabel = settings.locality ?: stringResource(R.string.profile_fuel_official_localityUnknown)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.profile_fuel_autoLine, formattedPrice, locLabel),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ViimColors.success,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { showManualEdit = !showManualEdit }) {
                        Text(stringResource(if (showManualEdit) R.string.profile_fuel_hideEdit else R.string.profile_fuel_editPrice))
                    }
                }
            }
            if (showManualEdit) {
                val unitLabel = if (currency == SupportedCurrency.XOF) "FCFA" else currency.code
                OutlinedTextField(
                    value = priceText,
                    onValueChange = { priceText = it },
                    label = { Text(stringResource(R.string.profile_fuelPrice_placeholder)) },
                    suffix = { Text(unitLabel) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(enabled = !loadingOfficial && type?.supportsLiquidFuelEstimate == true, modifier = Modifier.fillMaxWidth(), onClick = {
                    val t = type ?: return@OutlinedButton
                    loadingOfficial = true
                    scope.launch {
                        feedback = OfficialFuelPriceLookup.run(context, profile, settings, t)
                        loadingOfficial = false
                    }
                }) { if (loadingOfficial) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.profile_fuel_official_lookup)) }

                Button(enabled = !loadingOfficial, modifier = Modifier.fillMaxWidth(), onClick = {
                    val t = type
                    feedback = when {
                        t == null -> R.string.profile_fuelType_required to true
                        t == VehicleFuelType.ELECTRIC -> { graph.profiles.updateVehicleFuelType(t); R.string.profile_fuel_saved to false }
                        else -> FuelPriceEditorPolicy.parse(priceText)?.let { price ->
                            runCatching { graph.profiles.updateFuelConfiguration(t, FuelPriceEditorPolicy.settingsForSave(settings, t, currency, price, System.currentTimeMillis())) }
                                .fold({ showManualEdit = false; R.string.profile_fuel_saved to false }, { R.string.profile_fuel_invalid to true })
                        } ?: (R.string.profile_fuel_invalid to true)
                    }
                }) { Text(stringResource(R.string.profile_fuel_save)) }
            }
        }
        Text(stringResource(R.string.profile_fuel_help), fontSize = 12.sp, color = ViimColors.muted)
        when {
            settings.priceSource == FuelPriceSource.OFFICIAL_PUBLIC_DATA && settings.canSnapshotCost(now) ->
                Text(stringResource(R.string.profile_fuel_official_detail, settings.locality ?: stringResource(R.string.profile_fuel_official_localityUnknown),
                    settings.capturedAtMs?.let(ViimFormat::shortDate) ?: "—"), fontSize = 12.sp, color = ViimColors.muted)
            settings.priceSource == FuelPriceSource.OFFICIAL_PUBLIC_DATA -> Text(stringResource(R.string.profile_fuel_official_stale), fontSize = 12.sp, color = ViimColors.warningText)
            settings.priceSource == FuelPriceSource.USER_PROVIDED && !settings.canSnapshotCost(now) -> Text(stringResource(R.string.profile_fuel_stale), fontSize = 12.sp, color = ViimColors.warningText)
        }
        feedback?.let { (msg, error) -> Text(stringResource(msg), fontSize = 13.sp, color = if (error) ViimColors.danger else ViimColors.success) }
    }
}

/** Portage de `vehicleSpecificationSection` : variante officielle choisie explicitement, jamais devinée. */
@Composable
fun VehicleSpecificationSection(profile: UserProfile) {
    val context = LocalContext.current
    val graph = context.viim
    val scope = rememberCoroutineScope()
    val client = remember { LocalizedVehicleCatalogClient() }
    var variants by remember(profile) { mutableStateOf<List<FuelEconomyVehicleVariant>>(emptyList()) }
    var selected by remember(profile) { mutableStateOf<FuelEconomyVehicleVariant?>(null) }
    var loading by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    var changing by remember { mutableStateOf(false) }
    val spec = profile.vehicleSpecification?.matched(profile)

    ViimCard {
        Text(stringResource(R.string.profile_section_vehicleData), fontWeight = FontWeight.Bold)
        if (spec != null && !changing) {
            InfoRow(stringResource(R.string.profile_vehicleData_status), stringResource(R.string.profile_vehicleData_verified), ViimColors.success)
            InfoRow(stringResource(R.string.profile_vehicleData_variant), spec.variant)
            InfoRow(stringResource(R.string.profile_vehicleData_source), spec.officialSourceDisplayName)
            InfoRow(stringResource(R.string.profile_vehicleData_engine), spec.engineDescription)
            InfoRow(stringResource(R.string.profile_vehicleData_transmission), spec.transmission)
            InfoRow(stringResource(R.string.profile_vehicleData_combinedConsumption), String.format(Locale.FRANCE, "%.1f L/100 km", spec.combinedLitersPer100Km))
            TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(spec.sourceURL))) }) { Text(stringResource(R.string.profile_vehicleData_openSource)) }
            TextButton(onClick = { changing = true }) { Text(stringResource(R.string.profile_vehicleData_changeVariant)) }
        } else {
            InfoRow(stringResource(R.string.profile_vehicleData_status), stringResource(R.string.profile_vehicleData_indicative))
            Button(enabled = !loading, onClick = {
                val year = profile.vehicleYear.trim().toIntOrNull(); val fuel = profile.vehicleFuelType
                if (year == null || fuel == null || !fuel.supportsLiquidFuelEstimate || profile.vehicleBrand.isBlank() || profile.vehicleModel.isBlank()) {
                    feedback = R.string.profile_vehicleData_invalidProfile to true; return@Button
                }
                loading = true
                scope.launch {
                    feedback = runCatching { client.fetchVariants(profile.country, year, profile.vehicleBrand, profile.vehicleModel, fuel) }.fold(
                        { variants = it; selected = null; R.string.profile_vehicleData_variantsLoaded to false },
                        { ViimDiagnostics.log("vehicle.catalog.lookup failed=${it.javaClass.simpleName}"); variants = emptyList(); R.string.profile_vehicleData_unavailable to true })
                    loading = false
                }
            }) { if (loading && variants.isEmpty()) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.profile_vehicleData_lookup)) }
            variants.forEach { v ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected?.id == v.id, { selected = v })
                    Text(v.description, fontSize = 13.sp)
                }
            }
            if (variants.isNotEmpty()) Button(enabled = !loading, onClick = {
                val v = selected ?: run { feedback = R.string.profile_vehicleData_selectVariant to true; return@Button }
                val year = profile.vehicleYear.trim().toInt()
                loading = true
                scope.launch {
                    feedback = runCatching {
                        val s = client.fetchSpecification(v, year, profile.vehicleBrand, profile.vehicleModel, profile.vehicleFuelType)
                        // La saisie a pu changer pendant la requête : ne jamais écraser un autre profil.
                        if (graph.profiles.profile.value != profile) throw IllegalStateException("profileChanged")
                        graph.profiles.updateVehicleSpecification(s)
                    }.fold({ changing = false; variants = emptyList(); R.string.profile_vehicleData_saved to false },
                        { R.string.profile_vehicleData_unavailable to true })
                    loading = false
                }
            }) { Text(stringResource(R.string.profile_vehicleData_confirm)) }
        }
        Text(stringResource(R.string.profile_vehicleData_privacy), fontSize = 12.sp, color = ViimColors.muted)
        feedback?.let { (msg, error) -> Text(stringResource(msg), fontSize = 13.sp, color = if (error) ViimColors.danger else ViimColors.success) }
    }
}

/** Portage de `fuelCalibrationSection` : méthode plein à plein, calibration des futurs trajets seulement. */
@Composable
fun FuelCalibrationSection(profile: UserProfile) {
    val graph = LocalContext.current.viim
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var odometer by remember { mutableStateOf("") }
    var liters by remember { mutableStateOf("") }
    var full by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var calibration by remember { mutableStateOf<FuelCalibrationEvidence?>(null) }
    var latest by remember { mutableStateOf<FuelFillUpRecord?>(null) }
    LaunchedEffect(profile, version) {
        withContext(Dispatchers.IO) {
            calibration = graph.tripManager.fuelCalibration(profile)
            latest = graph.tripManager.fuelFillUps(profile, 1).firstOrNull()
        }
    }

    ViimCard {
        Text(stringResource(R.string.profile_section_fuelCalibration), fontWeight = FontWeight.Bold)
        calibration?.let {
            InfoRow(stringResource(R.string.profile_fuelCalibration_consumption), String.format(Locale.FRANCE, "%.1f L/100 km", it.litersPer100Km))
            InfoRow(stringResource(R.string.profile_fuelCalibration_evidence), String.format(Locale.FRANCE, stringResource(R.string.profile_fuelCalibration_evidenceValue), it.intervalCount, it.totalDistanceKm))
        } ?: Text(stringResource(R.string.profile_fuelCalibration_pending), fontSize = 12.sp, color = ViimColors.muted)
        latest?.let { InfoRow(stringResource(R.string.profile_fuelCalibration_latest), String.format(Locale.FRANCE, stringResource(R.string.profile_fuelCalibration_latestValue), it.odometerKm, it.liters)) }
        OutlinedTextField(odometer, { odometer = it }, label = { Text(stringResource(R.string.profile_fuelCalibration_odometerPlaceholder)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(liters, { liters = it }, label = { Text(stringResource(R.string.profile_fuelCalibration_litersPlaceholder)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(full, { full = it }); Text(stringResource(R.string.profile_fuelCalibration_fullTankConfirmation), fontSize = 13.sp)
        }
        Button(modifier = Modifier.fillMaxWidth(), onClick = {
            val km = FuelPriceEditorPolicy.parse(odometer); val l = FuelPriceEditorPolicy.parse(liters)
            if (km == null || l == null) { feedback = R.string.profile_fuelCalibration_invalid to true; return@Button }
            scope.launch {
                feedback = withContext(Dispatchers.IO) {
                    try {
                        graph.tripManager.recordFullTankFillUp(profile, km, l, full)
                        if (graph.tripManager.fuelCalibration(profile) != null) R.string.profile_fuelCalibration_savedCalibrated to false
                        else R.string.profile_fuelCalibration_savedPending to false
                    } catch (e: FuelFillUpValidationException) {
                        when (e.reason) {
                            FuelFillUpValidationException.Reason.FULL_TANK_CONFIRMATION_REQUIRED -> R.string.profile_fuelCalibration_confirmRequired
                            FuelFillUpValidationException.Reason.NON_MONOTONIC_DATE, FuelFillUpValidationException.Reason.NON_MONOTONIC_ODOMETER -> R.string.profile_fuelCalibration_nonMonotonic
                            else -> R.string.profile_fuelCalibration_invalid
                        } to true
                    } catch (e: Exception) { R.string.profile_fuelCalibration_invalid to true }
                }
                if (feedback?.second == false) { odometer = ""; liters = ""; full = false }
                version++
            }
        }) { Text(stringResource(R.string.profile_fuelCalibration_save)) }
        if (latest != null) TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.profile_fuelCalibration_deleteLatest), color = ViimColors.danger) }
        Text(stringResource(R.string.profile_fuelCalibration_help), fontSize = 12.sp, color = ViimColors.muted)
        feedback?.let { (msg, error) -> Text(stringResource(msg), fontSize = 13.sp, color = if (error) ViimColors.danger else ViimColors.success) }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.profile_fuelCalibration_deleteTitle)) },
        text = { Text(stringResource(R.string.profile_fuelCalibration_deleteMessage)) },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.common_cancel)) } },
        confirmButton = { TextButton({
            confirmDelete = false
            scope.launch {
                feedback = withContext(Dispatchers.IO) { runCatching { graph.tripManager.deleteLatestFullTankFillUp(profile) } }
                    .fold({ R.string.profile_fuelCalibration_deleted to false }, { R.string.profile_fuelCalibration_deleteFailed to true })
                version++
            }
        }) { Text(stringResource(R.string.profile_fuelCalibration_deleteConfirm), color = ViimColors.danger) } })
}

/** Les sections carburant du profil, dans l'ordre iOS. */
@Composable
fun ProfileFuelSections(profile: UserProfile) {
    if (profile.vehicle == VehicleType.VELO) return
    if (profile.vehicle == VehicleType.VOITURE) VehicleSpecificationSection(profile)
    FuelSettingsSection(profile)
    if (profile.vehicleFuelType?.supportsLiquidFuelEstimate == true) FuelCalibrationSection(profile)
}
