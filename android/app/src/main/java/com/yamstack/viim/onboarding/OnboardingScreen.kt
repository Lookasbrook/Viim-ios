package com.yamstack.viim.onboarding

import androidx.compose.foundation.horizontalScroll

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import com.yamstack.viim.domain.BurkinaPhoneNumber
import com.yamstack.viim.domain.EmergencyContact
import com.yamstack.viim.profile.UserProfile
import com.yamstack.viim.fuel.VehicleFuelType
import com.yamstack.viim.ui.design.*
import java.time.Year

/** Validations identiques à `OnboardingView.swift`. */
object OnboardingValidation {
    fun identity(firstName: String, country: String?, phone: String): Boolean {
        val normalized = BurkinaPhoneNumber.normalize(phone) ?: return false
        return firstName.isNotBlank() && country != null && countryMatches(country, normalized)
    }
    /** Miroir de `SupportedCountry.phonePrefix`. */
    fun phonePrefix(country: String) = when (country) { "BF" -> "+226 "; "CA" -> "+1 "; else -> "+" }
    /** Miroir de `SupportedCountry.matches(phoneNumber:)` sur un numéro normalisé. */
    fun countryMatches(country: String, normalized: String) = when (country) {
        "BF" -> normalized.startsWith("+226"); "CA" -> normalized.startsWith("+1")
        else -> !normalized.startsWith("+226") && !normalized.startsWith("+1")
    }
    /** Miroir de `selectCountry` : remplace seulement un champ vide ou réduit à un indicatif connu. */
    fun phoneAfterCountryChange(current: String, country: String): String =
        if (current.isBlank() || current in listOf("BF", "CA", "other").map(::phonePrefix)) phonePrefix(country) else current
    /** Miroir de `SupportedCountry.preferred(for:)`. */
    fun preferredCountry(region: String?) = when (region) { "BF" -> "BF"; "CA" -> "CA"; else -> "other" }
    fun odometer(value: String): Double? = value.trim().takeIf { it.isNotEmpty() }?.replace(" ", "")?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 && it <= 2_000_000 }
    fun vehicle(type: VehicleType?, brand: String, model: String, year: String, fuel: VehicleFuelType?, odometer: String, currentYear: Int = Year.now().value): Boolean {
        type ?: return false
        val odometerOk = odometer.isBlank() || odometer(odometer) != null
        if (type == VehicleType.VELO) return odometerOk
        val y = year.trim().toIntOrNull()
        return brand.isNotBlank() && model.isNotBlank() && y != null && y in 1950..(currentYear + 1) && fuel != null && odometerOk
    }
    /** Contact facultatif : les deux champs vides, ou un nom et un numéro valide. */
    fun safety(name: String, phone: String) = (name.isBlank() && phone.isBlank()) || (name.isNotBlank() && BurkinaPhoneNumber.normalize(phone) != null)
}

/** Portage de `OnboardingView.swift` : identité, moyen de déplacement, sécurité. */
@Composable
fun OnboardingScreen(onFinished: () -> Unit) {
    val graph = LocalContext.current.viim
    var step by remember { mutableIntStateOf(0) }
    var firstName by remember { mutableStateOf("") }
    var country by remember { mutableStateOf<String?>(OnboardingValidation.preferredCountry(java.util.Locale.getDefault().country)) }
    var phone by remember { mutableStateOf(OnboardingValidation.phonePrefix(country!!)) }
    var vehicle by remember { mutableStateOf<VehicleType?>(null) }
    var brand by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var year by remember { mutableStateOf("") }
    var fuel by remember { mutableStateOf<VehicleFuelType?>(null) }
    var odometer by remember { mutableStateOf("") }
    var contactName by remember { mutableStateOf("") }
    var contactPhone by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }

    // safeDrawing : barre d'état, navigation gestuelle et clavier (l'onboarding passait sous l'heure, QA 2026-12-08).
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LinearProgressIndicator(progress = { (step + 1) / 3f }, modifier = Modifier.fillMaxWidth(), color = ViimColors.navy)
        when (step) {
            0 -> {
                Header(R.string.onboarding_identity_header, R.string.onboarding_identity_detail)
                Field(R.string.onboarding_identity_firstName_label, firstName) { firstName = it }
                Text(stringResource(R.string.onboarding_identity_country_label), fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("BF" to R.string.country_burkinaFaso, "CA" to R.string.country_canada, "other" to R.string.country_other).forEach { (code, label) ->
                        FilterChip(country == code, { country = code; phone = OnboardingValidation.phoneAfterCountryChange(phone, code) }, label = { Text(stringResource(label)) })
                    }
                }
                Field(R.string.onboarding_identity_phone_label, phone, KeyboardType.Phone, R.string.onboarding_identity_phone_placeholder) { phone = it }
                Text(stringResource(R.string.onboarding_identity_consent), fontSize = 12.sp, color = ViimColors.muted)
            }
            1 -> {
                Header(R.string.onboarding_vehicle_header, R.string.onboarding_vehicle_detail)
                Text(stringResource(R.string.onboarding_vehicle_type_label), fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VehicleType.entries.forEach { type ->
                        FilterChip(vehicle == type, { vehicle = type }, label = { Text(stringResource(type.titleResource)) },
                            leadingIcon = { Icon(type.icon, null, tint = type.tint) })
                    }
                }
                if (vehicle != null && vehicle != VehicleType.VELO) {
                    Field(R.string.onboarding_vehicle_brand_label, brand) { brand = it }
                    Field(R.string.onboarding_vehicle_model_label, model) { model = it }
                    Field(R.string.onboarding_vehicle_year_label, year, KeyboardType.Number) { year = it.filter(Char::isDigit).take(4) }
                    // Portage de `VehicleCatalogSuggestionPanel` : choisir une suggestion remplit marque et modèle.
                    val query = listOf(brand, model).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
                    val suggestions = remember(vehicle, query) { com.yamstack.viim.fuel.VehicleFuelCatalog.suggestions(vehicle!!, query, 5) }
                    val selected = remember(vehicle, brand, model) { com.yamstack.viim.fuel.VehicleFuelCatalog.canonicalSuggestion(vehicle!!, brand, model) }
                    if (suggestions.isNotEmpty()) {
                        Text(stringResource(R.string.onboarding_vehicle_suggestions_label), fontWeight = FontWeight.SemiBold)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            suggestions.forEach { sg ->
                                FilterChip(selected?.id == sg.id, { vehicle = sg.vehicleType; brand = sg.brand; model = sg.model }, label = {
                                    Column {
                                        Text(sg.canonicalName, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(String.format(java.util.Locale.FRANCE, stringResource(R.string.onboarding_vehicle_suggestion_consumption), sg.litersPer100Km), fontSize = 11.sp)
                                    }
                                })
                            }
                        }
                    }
                    Text(stringResource(R.string.onboarding_vehicle_fuelType_label), fontWeight = FontWeight.SemiBold)
                    FlowRowChips(VehicleFuelType.entries, fuel, { fuel = it }) { stringResource(it.label) }
                }
                if (vehicle != null && vehicle != VehicleType.VELO) com.yamstack.viim.ui.design.ViimCard {
                    com.yamstack.viim.vehicle.VehiclePreviewCard(vehicle!!, brand, model, year)
                }
                if (vehicle != null) {
                    Field(R.string.onboarding_vehicle_odometer_label, odometer, KeyboardType.Number, R.string.onboarding_vehicle_odometer_placeholder) { odometer = it }
                    Text(stringResource(R.string.onboarding_vehicle_odometer_help), fontSize = 12.sp, color = ViimColors.muted)
                }
            }
            else -> {
                Header(R.string.onboarding_safety_header, R.string.onboarding_safety_detail)
                Text(stringResource(R.string.onboarding_safety_contact_title), fontWeight = FontWeight.SemiBold)
                Field(R.string.onboarding_safety_contactName_label, contactName) { contactName = it }
                Field(R.string.onboarding_safety_contactPhone_label, contactPhone, KeyboardType.Phone) { contactPhone = it }
                Text(stringResource(R.string.onboarding_safety_keychain), fontSize = 12.sp, color = ViimColors.muted)
                Text(stringResource(R.string.onboarding_safety_medical_detail), fontSize = 12.sp, color = ViimColors.muted)
            }
        }
        error?.let { Text(stringResource(it), color = ViimColors.danger, fontSize = 13.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (step > 0) OutlinedButton(onClick = { error = null; step-- }) { Text(stringResource(R.string.onboarding_action_back)) }
            Button(modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = ViimColors.navy), onClick = {
                when (step) {
                    0 -> if (OnboardingValidation.identity(firstName, country, phone)) { error = null; step = 1 } else error = R.string.onboarding_identity_error
                    1 -> if (OnboardingValidation.vehicle(vehicle, brand, model, year, fuel, odometer)) { error = null; step = 2 } else error = R.string.onboarding_vehicle_error
                    else -> {
                        if (!OnboardingValidation.safety(contactName, contactPhone)) { error = R.string.onboarding_safety_error; return@Button }
                        try {
                            if (contactName.isNotBlank()) graph.vault.saveContacts(listOf(EmergencyContact(contactName.trim(), BurkinaPhoneNumber.normalize(contactPhone)!!)))
                            val odo = OnboardingValidation.odometer(odometer)
                            graph.profiles.save(UserProfile(firstName.trim(), BurkinaPhoneNumber.normalize(phone)!!, vehicle!!.storageValue,
                                brand.trim(), model.trim(), year.trim(), false, odo, odo?.let { System.currentTimeMillis() }, country,
                                if (vehicle == VehicleType.VELO) null else fuel?.storage))
                            ViimDiagnostics.log("onboarding.completed vehicle=${vehicle!!.storageValue}")
                            onFinished()
                        } catch (e: Exception) { error = R.string.onboarding_error_save }
                    }
                }
            }) { Text(stringResource(if (step < 2) R.string.onboarding_action_next else R.string.onboarding_action_finish)) }
        }
    }
}

@Composable private fun Header(title: Int, detail: Int) {
    Text(stringResource(title), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = ViimColors.navy)
    Text(stringResource(detail), color = ViimColors.muted)
}

@Composable private fun Field(label: Int, value: String, keyboard: KeyboardType = KeyboardType.Text, placeholder: Int? = null, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, label = { Text(stringResource(label)) }, placeholder = placeholder?.let { { Text(stringResource(it)) } },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard), modifier = Modifier.fillMaxWidth())

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun <T> FlowRowChips(items: List<T>, selected: T?, onSelect: (T) -> Unit, label: @Composable (T) -> String) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items.forEach { FilterChip(selected == it, { onSelect(it) }, label = { Text(label(it)) }) } }
