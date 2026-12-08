package com.yamstack.viim.ui.assistance

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.domain.BurkinaPhoneNumber
import com.yamstack.viim.domain.EmergencyContact
import com.yamstack.viim.location.LocationTrackingService
import com.yamstack.viim.network.AlertLocation
import com.yamstack.viim.network.BackendAPIException
import com.yamstack.viim.safety.ManualAlertProtection
import com.yamstack.viim.safety.ProtectionReadinessSnapshot
import com.yamstack.viim.security.MedicalProfile
import com.yamstack.viim.security.SecureVault
import com.yamstack.viim.ui.design.*
import kotlinx.coroutines.launch
import java.util.Locale

/** Miroir de `EmergencyNumberCatalog` : aucun numéro deviné pour un pays inconnu. */
object EmergencyNumberCatalog {
    data class Numbers(val firefighters: String?, val police: String?, val source: String)
    fun numbers(country: String) = when (country) {
        "BF" -> Numbers("18", "17", "police.gov.bf")
        "CA" -> Numbers("911", "911", "canada.ca")
        else -> Numbers(null, null, "unavailable")
    }
}

private enum class AssistanceRoute { HOME, LOCATION, CONTACTS, MEDICAL, COLLISION_REVIEW }

/** Portage de `AssistanceView.swift`. La collision automatique reste indisponible, comme sur iOS. */
@Composable
fun AssistanceScreen(snapshot: ProtectionReadinessSnapshot, onContactsChanged: () -> Unit) {
    var route by remember { mutableStateOf(AssistanceRoute.HOME) }
    BackHandler(route != AssistanceRoute.HOME) { route = AssistanceRoute.HOME }
    when (route) {
        AssistanceRoute.HOME -> AssistanceHome(snapshot) { route = it }
        AssistanceRoute.LOCATION -> SubScreen(stringResource(R.string.assistance_location_title), { route = AssistanceRoute.HOME }) { LocationContent() }
        AssistanceRoute.CONTACTS -> SubScreen(stringResource(R.string.assistance_contacts_title), { route = AssistanceRoute.HOME }) { ContactsContent(onContactsChanged) }
        AssistanceRoute.MEDICAL -> SubScreen(stringResource(R.string.assistance_medical_title), { route = AssistanceRoute.HOME }) { MedicalContent() }
        AssistanceRoute.COLLISION_REVIEW -> SubScreen(stringResource(R.string.assistance_collisionCalibration_reviewTitle), { route = AssistanceRoute.HOME }) { CollisionCalibrationReviewContent() }
    }
}

@Composable
private fun AssistanceHome(snapshot: ProtectionReadinessSnapshot, open: (AssistanceRoute) -> Unit) {
    val context = LocalContext.current
    val graph = context.viim
    val scope = rememberCoroutineScope()
    val profile by graph.profiles.profile.collectAsState()
    var consent by remember { mutableStateOf(graph.profiles.contactsConsent) }
    var sending by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, String>?>(null) }
    val medical = remember { runCatching { graph.vault.loadMedical() }.getOrNull() }
    val numbers = EmergencyNumberCatalog.numbers(profile?.country ?: "other")
    val testTitle = stringResource(R.string.assistance_test_success_title); val testDetail = stringResource(R.string.assistance_test_success_detail)
    val testError = stringResource(R.string.assistance_location_shared_error); val correction = stringResource(R.string.assistance_contacts_correctRequired)
    val errorTitle = stringResource(R.string.home_capture_rejected_title)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.assistance_title), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = ViimColors.red)
        Text(stringResource(R.string.assistance_hero_detail), color = ViimColors.muted)

        ViimCard {
            val h = snapshot.collectionHealth
            val (healthText, healthTint) = com.yamstack.viim.ui.home.collectionHealthPresentation(h.state)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.MonitorHeart, null, tint = ViimColors.navy)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.assistance_collectionHealth_title), fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            }
            Text(stringResource(healthText), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (healthTint == ViimColors.warning) ViimColors.warningText else healthTint)
            Text(stringResource(R.string.assistance_collectionHealth_summary, h.summary.acceptedSampleHeartbeatCount, h.summary.persistedTripCount,
                h.summary.rejectedTripCount, h.summary.recoveredTripCount), fontSize = 11.sp, color = ViimColors.muted)
        }

        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.assistance_manualAlerts_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                ViimChip(stringResource(contactStatus(snapshot.manualAlerts)), if (snapshot.manualAlerts is ManualAlertProtection.ConfiguredUnverified) ChipStyle.NEUTRAL else ChipStyle.WARNING)
            }
            Text(stringResource(R.string.assistance_manualAlerts_detail), fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(consent, { consent = it; graph.profiles.contactsConsent = it })
                Text(stringResource(R.string.assistance_consent_label), fontSize = 13.sp)
            }
            Button(enabled = !sending && consent && snapshot.manualAlerts is ManualAlertProtection.ConfiguredUnverified, onClick = {
                sending = true
                scope.launch {
                    val contacts = runCatching { graph.vault.loadContacts() }.getOrNull().orEmpty()
                    message = try {
                        val first = contacts.firstOrNull { BurkinaPhoneNumber.normalizedContact(it) != null } ?: throw IllegalArgumentException()
                        graph.backend.sendAlertTest(first, profile?.firstName, consent)
                        ViimDiagnostics.log("assistance.test.sent")
                        testTitle to testDetail
                    } catch (e: IllegalArgumentException) { errorTitle to correction }
                    catch (e: BackendAPIException) { ViimDiagnostics.log("assistance.test.failed type=${e.javaClass.simpleName}"); errorTitle to testError }
                    sending = false
                }
            }) {
                Icon(Icons.Default.Send, null); Spacer(Modifier.width(8.dp))
                Text(stringResource(if (sending) R.string.assistance_test_sending else R.string.assistance_test_action))
            }
        }

        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.assistance_collisionCalibration_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                ViimChip(stringResource(R.string.assistance_collisionCalibration_noAlerts), ChipStyle.WARNING)
            }
            Text(stringResource(R.string.assistance_collisionCalibration_detail), fontSize = 13.sp)
            // Comme sur iOS (#if DEBUG) : la revue des observations capteur n'existe qu'en build debug.
            if (com.yamstack.viim.BuildConfig.DEBUG) OutlinedButton(onClick = { open(AssistanceRoute.COLLISION_REVIEW) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.assistance_collisionCalibration_reviewAction))
            }
        }

        ViimCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    StatusRow(Icons.Default.LocationOn, stringResource(R.string.assistance_location_title), stringResource(R.string.assistance_row_open), ViimColors.blue)
                }
            }
            TextButton(onClick = { open(AssistanceRoute.LOCATION) }) { Text(stringResource(R.string.assistance_location_title)) }
            StatusRow(Icons.Default.People, stringResource(R.string.assistance_contacts_title), stringResource(contactStatus(snapshot.manualAlerts)), ViimColors.navy)
            TextButton(onClick = { open(AssistanceRoute.CONTACTS) }) { Text(stringResource(R.string.assistance_contacts_title)) }
            StatusRow(Icons.Default.MedicalServices, stringResource(R.string.assistance_medical_title),
                stringResource(if (medical?.hasContent == true) R.string.assistance_medical_savedStatus else R.string.assistance_medical_status), ViimColors.green, showDivider = false)
            TextButton(onClick = { open(AssistanceRoute.MEDICAL) }) { Text(stringResource(R.string.assistance_medical_title)) }
        }

        SectionTitle(stringResource(R.string.assistance_emergency_section))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            EmergencyButton(stringResource(R.string.assistance_firefighters_title), numbers.firefighters, Modifier.weight(1f))
            EmergencyButton(stringResource(R.string.assistance_police_title), numbers.police, Modifier.weight(1f))
        }
        Text(stringResource(R.string.assistance_medical_privacy), fontSize = 12.sp, color = ViimColors.muted)
        Text(stringResource(R.string.assistance_footer_publisher), fontSize = 12.sp, color = ViimColors.muted)
        Spacer(Modifier.height(12.dp))
    }
    message?.let { (title, detail) ->
        AlertDialog(onDismissRequest = { message = null }, confirmButton = { TextButton({ message = null }) { Text(stringResource(R.string.common_ok)) } },
            title = { Text(title) }, text = { Text(detail) })
    }
}

private fun contactStatus(m: ManualAlertProtection) = when (m) {
    ManualAlertProtection.Unavailable -> R.string.assistance_contacts_unavailable
    ManualAlertProtection.NotConfigured -> R.string.assistance_contacts_status
    is ManualAlertProtection.NeedsCorrection -> R.string.assistance_contacts_needsCorrection
    is ManualAlertProtection.ConfiguredUnverified -> R.string.assistance_contacts_configuredUnverified
}

@Composable
private fun EmergencyButton(title: String, number: String?, modifier: Modifier) {
    val context = LocalContext.current
    Button(onClick = { number?.let { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$it"))) } }, enabled = number != null, modifier = modifier.height(72.dp),
        colors = ButtonDefaults.buttonColors(containerColor = ViimColors.red)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(number?.let { stringResource(R.string.assistance_emergency_call, it) } ?: stringResource(R.string.assistance_emergency_unavailable), fontSize = 12.sp)
        }
    }
}

@Composable
private fun SubScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.onboarding_action_back)) }
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = ViimColors.text)
        }
        content()
    }
}

@Composable
private fun LocationContent() {
    val context = LocalContext.current
    val graph = context.viim
    val scope = rememberCoroutineScope()
    val latest by LocationTrackingService.latestLocation.collectAsState()
    val profile by graph.profiles.profile.collectAsState()
    var result by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(false) }
    val ok = stringResource(R.string.assistance_location_shared_detail); val ko = stringResource(R.string.assistance_location_shared_error)
    if (!LocationTrackingService.hasFineLocation(context)) {
        ViimCard { Text(stringResource(R.string.assistance_location_permission_title), fontWeight = FontWeight.Bold); Text(stringResource(R.string.assistance_location_permission_detail), fontSize = 13.sp) }
        return
    }
    val loc = latest
    if (loc == null) {
        ViimCard { Text(stringResource(R.string.assistance_location_waiting_title), fontWeight = FontWeight.Bold); Text(stringResource(R.string.assistance_location_waiting_detail), fontSize = 13.sp) }
        return
    }
    val coordinates = String.format(Locale.US, "%.5f, %.5f", loc.latitude, loc.longitude)
    ViimCard {
        InfoRow(stringResource(R.string.assistance_location_coordinates), coordinates)
        // Carte dans l'app : lien géo interne au téléphone seulement si l'utilisateur le demande (pas de dépendance Maps).
        OutlinedButton(onClick = {
            (context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(ClipData.newPlainText("Viim", coordinates))
            result = context.getString(R.string.assistance_location_copied_detail)
        }) { Text(stringResource(R.string.assistance_location_copy)) }
        Button(enabled = !sharing && graph.profiles.contactsConsent, onClick = {
            sharing = true
            scope.launch {
                val contact = runCatching { graph.vault.loadContacts() }.getOrNull().orEmpty().firstOrNull { BurkinaPhoneNumber.normalizedContact(it) != null }
                result = try {
                    if (contact == null) throw IllegalArgumentException()
                    graph.backend.shareLocation(contact, profile?.firstName, AlertLocation(loc.latitude, loc.longitude, loc.horizontalAccuracyMeters.toDouble()), true); ok
                } catch (e: Exception) { ko }
                sharing = false
            }
        }) { Text(stringResource(if (sharing) R.string.assistance_location_sharing else R.string.assistance_location_share)) }
    }
    result?.let { Text(it, fontSize = 13.sp, color = ViimColors.text) }
}

@Composable
private fun ContactsContent(onChanged: () -> Unit) {
    val context = LocalContext.current
    val vault = context.viim.vault
    var contacts by remember { mutableStateOf(runCatching { vault.loadContacts() }.getOrNull()) }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    val list = contacts
    if (list == null && runCatching { vault.loadContacts() }.isFailure) {
        Text(stringResource(R.string.assistance_contacts_unavailable), color = ViimColors.danger); return
    }
    val current = list.orEmpty()
    ViimCard {
        Text(stringResource(R.string.assistance_contacts_listHeader__lld__lld, current.size, SecureVault.MAXIMUM_CONTACTS), fontWeight = FontWeight.Bold)
        current.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(c.name, fontWeight = FontWeight.SemiBold); Text(c.phoneNumber, fontSize = 12.sp, color = ViimColors.muted) }
                IconButton(onClick = {
                    val updated = current - c
                    runCatching { vault.saveContacts(updated) }.onSuccess { contacts = updated; onChanged() }.onFailure { error = R.string.assistance_contacts_error }
                }) { Icon(Icons.Default.Delete, stringResource(R.string.assistance_contacts_delete), tint = ViimColors.danger) }
            }
        }
    }
    if (current.size < SecureVault.MAXIMUM_CONTACTS) ViimCard {
        Text(stringResource(R.string.assistance_contacts_addHeader), fontWeight = FontWeight.Bold)
        OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.assistance_contacts_name_placeholder)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(phone, { phone = it }, label = { Text(stringResource(R.string.assistance_contacts_phone_placeholder)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            val normalized = BurkinaPhoneNumber.normalize(phone)
            if (name.isBlank() || normalized == null) { error = R.string.assistance_contacts_invalidPhone; return@Button }
            val updated = current + EmergencyContact(name.trim(), normalized)
            runCatching { vault.saveContacts(updated) }.onSuccess { contacts = updated; name = ""; phone = ""; error = null; onChanged() }
                .onFailure { error = R.string.assistance_contacts_error }
        }) { Text(stringResource(R.string.assistance_contacts_add)) }
    } else Text(stringResource(R.string.assistance_contacts_maxReached), fontSize = 13.sp, color = ViimColors.muted)
    error?.let { Text(stringResource(it), color = ViimColors.danger, fontSize = 13.sp) }
    Text(stringResource(R.string.assistance_contacts_footer), fontSize = 12.sp, color = ViimColors.muted)
}

@Composable
private fun MedicalContent() {
    val context = LocalContext.current
    val vault = context.viim.vault
    val stored = remember { runCatching { vault.loadMedical() }.getOrNull() }
    var blood by remember { mutableStateOf(stored?.bloodType.orEmpty()) }
    var allergies by remember { mutableStateOf(stored?.allergies.orEmpty()) }
    var conditions by remember { mutableStateOf(stored?.conditions.orEmpty()) }
    var meds by remember { mutableStateOf(stored?.medications.orEmpty()) }
    var cnib by remember { mutableStateOf(stored?.cnib.orEmpty()) }
    var status by remember { mutableStateOf<Int?>(null) }
    ViimCard {
        listOf(
            Triple(R.string.assistance_medical_bloodType, blood) { v: String -> blood = v },
            Triple(R.string.assistance_medical_allergies, allergies) { v: String -> allergies = v },
            Triple(R.string.assistance_medical_conditions, conditions) { v: String -> conditions = v },
            Triple(R.string.assistance_medical_medications, meds) { v: String -> meds = v },
            Triple(R.string.assistance_medical_cnib, cnib) { v: String -> cnib = v }
        ).forEach { (label, value, set) ->
            OutlinedTextField(value, set, label = { Text(stringResource(label)) }, modifier = Modifier.fillMaxWidth())
        }
        Button(onClick = {
            status = runCatching { vault.saveMedical(MedicalProfile(blood, allergies, conditions, meds, cnib)) }
                .fold({ R.string.assistance_medical_saved_detail }, { R.string.assistance_medical_error })
        }) { Text(stringResource(R.string.assistance_medical_save)) }
        OutlinedButton(onClick = {
            status = runCatching { vault.deleteMedical() }.fold({ blood = ""; allergies = ""; conditions = ""; meds = ""; cnib = ""; R.string.assistance_medical_deleted_detail }, { R.string.assistance_medical_error })
        }) { Text(stringResource(R.string.assistance_medical_delete)) }
    }
    status?.let { Text(stringResource(it), fontSize = 13.sp) }
    Text(stringResource(R.string.assistance_medical_privacy), fontSize = 12.sp, color = ViimColors.muted)
}
