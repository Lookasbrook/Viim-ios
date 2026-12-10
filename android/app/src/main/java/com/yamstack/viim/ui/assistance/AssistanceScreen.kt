package com.yamstack.viim.ui.assistance

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.BuildConfig
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.core.LocationSample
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
import com.yamstack.viim.sensors.RoadConditionsEngine
import com.yamstack.viim.ui.design.*
import com.yamstack.viim.ui.prevention.PreventionRegion
import kotlinx.coroutines.launch
import java.util.Locale

/** Numéros d'urgence résolus par région GPS active puis pays du profil. */
object EmergencyNumberCatalog {
    data class Numbers(val firefighters: String?, val police: String?, val samu: String? = null, val singleEmergency: String? = null, val source: String)

    fun numbers(country: String) = when (country) {
        // SAMU : 15 (ministère de la Santé, Ouagadougou et Bobo-Dioulasso).
        "BF" -> Numbers(firefighters = "18", police = "17", samu = "15", source = "police.gov.bf / sante.gov.bf")
        "CA" -> Numbers(firefighters = "911", police = "911", singleEmergency = "911", source = "canada.ca")
        // Hors Burkina/Canada : aucun numéro inventé, l'écran l'indique.
        else -> Numbers(firefighters = null, police = null, source = "unavailable")
    }

    fun resolveForLocation(sample: LocationSample?, profileCountry: String, nowMs: Long = System.currentTimeMillis()): Numbers {
        val region = PreventionRegion.classify(sample, nowMs).takeIf { it == PreventionRegion.BURKINA || it == PreventionRegion.CANADA }
            ?: RoadConditionsEngine.classify24hRegion(sample, nowMs)
        val country = when (region) {
            PreventionRegion.BURKINA -> "BF"
            PreventionRegion.CANADA -> "CA"
            PreventionRegion.OUTSIDE -> "OTHER"
            PreventionRegion.UNKNOWN -> profileCountry
        }
        return numbers(country)
    }
}

private enum class AssistanceRoute { HOME, GUIDE, LOCATION, CONTACTS, MEDICAL, COLLISION_REVIEW }

@Composable
fun AssistanceScreen(snapshot: ProtectionReadinessSnapshot, onContactsChanged: () -> Unit) {
    var route by remember { mutableStateOf(AssistanceRoute.HOME) }
    BackHandler(route != AssistanceRoute.HOME) { route = AssistanceRoute.HOME }
    when (route) {
        AssistanceRoute.HOME -> AssistanceHome(snapshot) { route = it }
        AssistanceRoute.GUIDE -> SubScreen("Guide accident", { route = AssistanceRoute.HOME }) { AccidentGuideContent() }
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
    val latest by LocationTrackingService.latestLocation.collectAsState()
    var consent by remember { mutableStateOf(graph.profiles.contactsConsent) }
    var sending by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, String>?>(null) }
    val medical = remember { runCatching { graph.vault.loadMedical() }.getOrNull() }
    val numbers = remember(latest, profile?.country) {
        EmergencyNumberCatalog.resolveForLocation(latest, profile?.country ?: "other")
    }

    val testTitle = stringResource(R.string.assistance_test_success_title)
    val testDetail = stringResource(R.string.assistance_test_success_detail)
    val partialTitle = stringResource(R.string.assistance_send_partial_title)
    val partialDetail = stringResource(R.string.assistance_send_partial_detail)
    val testError = stringResource(R.string.assistance_test_error)
    val missingContact = stringResource(R.string.assistance_test_missingContact)
    val errorTitle = stringResource(R.string.assistance_error_title)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenTitle(stringResource(R.string.assistance_title), "Vos actions rapides en cas d'incident.")

        // Urgences en tout premier
        SectionTitle(stringResource(R.string.assistance_emergency_section))
        val single = numbers.singleEmergency
        if (single != null) {
            val label = if (single == "911") stringResource(R.string.assistance_emergency_911) else stringResource(R.string.assistance_emergency_112)
            Button(
                onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$single"))) } },
                modifier = Modifier.fillMaxWidth().height(64.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ViimColors.red)
            ) {
                Icon(Icons.Default.Call, null)
                Spacer(Modifier.width(10.dp))
                Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EmergencyButton(stringResource(R.string.assistance_firefighters_title), numbers.firefighters, ViimColors.red, Modifier.weight(1f))
                EmergencyButton(stringResource(R.string.assistance_police_title), numbers.police, ViimColors.navy, Modifier.weight(1f))
                numbers.samu?.let { samuNum ->
                    EmergencyButton(stringResource(R.string.assistance_samu_title), samuNum, ViimColors.green, Modifier.weight(1f))
                }
            }
        }

        // Actions rapides cliquables (sans duplication de boutons)
        ViimCard {
            Box(Modifier.fillMaxWidth().clickable { open(AssistanceRoute.GUIDE) }) {
                StatusRow(Icons.Default.FormatListNumbered, "Guide accident", "Hors ligne", ViimColors.laterite)
            }
            Box(Modifier.fillMaxWidth().clickable { open(AssistanceRoute.LOCATION) }) {
                StatusRow(Icons.Default.LocationOn, stringResource(R.string.assistance_location_title), stringResource(R.string.assistance_row_open), ViimColors.blue)
            }
            Box(Modifier.fillMaxWidth().clickable { open(AssistanceRoute.CONTACTS) }) {
                StatusRow(Icons.Default.People, stringResource(R.string.assistance_contacts_title), stringResource(contactStatus(snapshot.manualAlerts)), ViimColors.navy)
            }
            Box(Modifier.fillMaxWidth().clickable { open(AssistanceRoute.MEDICAL) }) {
                StatusRow(
                    Icons.Default.MedicalServices,
                    stringResource(R.string.assistance_medical_title),
                    stringResource(if (medical?.hasContent == true) R.string.assistance_medical_savedStatus else R.string.assistance_medical_status),
                    ViimColors.green,
                    showDivider = false
                )
            }
        }

        // Alertes manuelles à tous les proches configurés
        ViimCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.assistance_manualAlerts_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                ViimChip(
                    stringResource(contactStatus(snapshot.manualAlerts)),
                    // « Configurés » sans livraison vérifiée n'est pas un succès (parité iOS).
                    ChipStyle.WARNING
                )
            }
            Text(stringResource(R.string.assistance_manualAlerts_detail), fontSize = 13.sp, color = ViimColors.muted)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(consent, { consent = it; graph.profiles.contactsConsent = it })
                Text(stringResource(R.string.assistance_consent_label), fontSize = 13.sp)
            }
            Button(
                enabled = !sending && consent && snapshot.manualAlerts is ManualAlertProtection.ConfiguredUnverified,
                onClick = {
                    sending = true
                    scope.launch {
                        val contacts = runCatching { graph.vault.loadContacts() }.getOrNull().orEmpty()
                            .mapNotNull { BurkinaPhoneNumber.normalizedContact(it) }
                        message = if (contacts.isEmpty()) {
                            errorTitle to missingContact
                        } else {
                            var sent = 0
                            var failed = 0
                            for (c in contacts) {
                                try {
                                    graph.backend.sendAlertTest(c, profile?.firstName, graph.profiles.contactsConsent)
                                    sent++
                                } catch (e: BackendAPIException) {
                                    ViimDiagnostics.log("assistance.test.failed type=${e.javaClass.simpleName}")
                                    failed++
                                } catch (_: Exception) {
                                    failed++
                                }
                            }
                            when {
                                sent > 0 && failed == 0 -> {
                                    ViimDiagnostics.log("assistance.test.sent count=$sent")
                                    testTitle to testDetail
                                }
                                sent > 0 -> partialTitle to partialDetail
                                else -> errorTitle to testError
                            }
                        }
                        sending = false
                    }
                }
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (sending) R.string.assistance_test_sending else R.string.assistance_test_action))
            }
        }

        // Contrat produit : la détection automatique reste indisponible et le dit.
        ViimCard {
            Text(stringResource(R.string.assistance_collisionCalibration_title), fontWeight = FontWeight.Bold)
            ViimChip(stringResource(R.string.assistance_collisionCalibration_noAlerts), ChipStyle.WARNING)
            Text(stringResource(R.string.assistance_collisionCalibration_detail), fontSize = 13.sp, color = ViimColors.muted)
        }

        // Revue debug uniquement
        if (BuildConfig.DEBUG) {
            OutlinedButton(onClick = { open(AssistanceRoute.COLLISION_REVIEW) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.assistance_collisionCalibration_reviewAction))
            }
        }

        Spacer(Modifier.height(12.dp))
    }

    message?.let { (title, detail) ->
        AlertDialog(
            onDismissRequest = { message = null },
            confirmButton = { TextButton({ message = null }) { Text(stringResource(R.string.common_ok)) } },
            title = { Text(title) },
            text = { Text(detail) }
        )
    }
}

private fun contactStatus(m: ManualAlertProtection) = when (m) {
    ManualAlertProtection.Unavailable -> R.string.assistance_contacts_unavailable
    ManualAlertProtection.NotConfigured -> R.string.assistance_contacts_status
    is ManualAlertProtection.NeedsCorrection -> R.string.assistance_contacts_needsCorrection
    is ManualAlertProtection.ConfiguredUnverified -> R.string.assistance_contacts_configured
}

@Composable
private fun EmergencyButton(title: String, number: String?, tint: Color, modifier: Modifier) {
    val context = LocalContext.current
    // Style sobre et uniforme (miroir iOS) : carte blanche, pastille de couleur, numéro lisible.
    Surface(
        onClick = { number?.let { runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$it"))) } } },
        enabled = number != null,
        shape = RoundedCornerShape(16.dp),
        color = ViimColors.cardSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
        modifier = modifier.heightIn(min = 72.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(24.dp).clip(androidx.compose.foundation.shape.CircleShape).background(tint), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Call, null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
                Spacer(Modifier.weight(1f))
                Text(number ?: "—", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = ViimColors.text)
            }
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ViimColors.text, maxLines = 1)
        }
    }
}

@Composable
private fun SubScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.onboarding_action_back)) }
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = ViimColors.navy)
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
    val ok = stringResource(R.string.assistance_location_shared_detail)
    val partial = stringResource(R.string.assistance_send_partial_detail)
    val ko = stringResource(R.string.assistance_location_shared_error)
    val missingContact = stringResource(R.string.assistance_test_missingContact)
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
        OutlinedButton(onClick = {
            (context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(ClipData.newPlainText("Viim", coordinates))
            result = context.getString(R.string.assistance_location_copied_detail)
        }) { Text(stringResource(R.string.assistance_location_copy)) }
        Button(enabled = !sharing && graph.profiles.contactsConsent, onClick = {
            sharing = true
            scope.launch {
                val contacts = runCatching { graph.vault.loadContacts() }.getOrNull().orEmpty()
                    .mapNotNull { BurkinaPhoneNumber.normalizedContact(it) }
                result = if (contacts.isEmpty()) {
                    missingContact
                } else {
                    var sent = 0
                    var failed = 0
                    for (contact in contacts) {
                        try {
                            graph.backend.shareLocation(
                                contact,
                                profile?.firstName,
                                AlertLocation(loc.latitude, loc.longitude, loc.horizontalAccuracyMeters.toDouble()),
                                graph.profiles.contactsConsent
                            )
                            sent++
                        } catch (_: Exception) {
                            failed++
                        }
                    }
                    when {
                        sent > 0 && failed == 0 -> ok
                        sent > 0 -> partial
                        else -> ko
                    }
                }
                sharing = false
            }
        }) { Text(stringResource(if (sharing) R.string.assistance_location_sharing else R.string.assistance_location_share)) }
    }
    result?.let { Text(it, fontSize = 13.sp, color = ViimColors.text) }
}

@Composable
private fun ContactsContent(onChanged: () -> Unit) {
    val context = LocalContext.current
    val graph = context.viim
    val vault = graph.vault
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
            runCatching { vault.saveContacts(updated) }.onSuccess {
                contacts = updated; name = ""; phone = ""; error = null; onChanged()
            }.onFailure { error = R.string.assistance_contacts_error }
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
