package com.yamstack.viim.profile

import android.content.SharedPreferences
import com.yamstack.viim.core.VehicleType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Miroir de `UserProfile` (OnboardingStore.swift). Les contacts d'urgence vivent dans `SecureVault`. */
@Serializable
data class UserProfile(
    val firstName: String,
    val phoneNumber: String,
    val vehicleType: String,
    val vehicleBrand: String = "",
    val vehicleModel: String = "",
    val vehicleYear: String = "",
    val synced: Boolean = false,
    val odometerBaselineKm: Double? = null,
    val odometerBaselineDateMs: Long? = null,
    val countryCode: String? = null,
    val fuelType: String? = null
) {
    val vehicle: VehicleType get() = VehicleType.entries.firstOrNull { it.storageValue == vehicleType } ?: VehicleType.MOTO
    val vehicleDisplayName: String? get() = listOf(vehicleBrand, vehicleModel, vehicleYear).map { it.trim() }.filter { it.isNotEmpty() }
        .takeIf { it.isNotEmpty() }?.joinToString(" ")
    /** Miroir de `UserProfile.country`. */
    val country: String get() = countryCode ?: when {
        phoneNumber.startsWith("+226") -> "BF"
        phoneNumber.startsWith("+1") -> "CA"
        else -> "other"
    }
}

/** Préférences non sensibles (équivalent du plist `viim.userProfile.v1`). */
class ProfileStore(private val prefs: SharedPreferences) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _profile = MutableStateFlow(load())
    val profile: StateFlow<UserProfile?> = _profile

    val isOnboardingComplete get() = _profile.value != null

    fun save(profile: UserProfile) {
        prefs.edit().putString(KEY, json.encodeToString(profile)).apply()
        _profile.value = profile
    }

    fun clear() { prefs.edit().remove(KEY).apply(); _profile.value = null }

    private fun load(): UserProfile? = prefs.getString(KEY, null)?.let { runCatching { json.decodeFromString<UserProfile>(it) }.getOrNull() }

    var batterySavingMode: Boolean
        get() = prefs.getBoolean("viim.batterySaving", false)
        set(value) { prefs.edit().putBoolean("viim.batterySaving", value).apply() }

    var locationPermissionAsked: Boolean
        get() = prefs.getBoolean("viim.locationPermissionAsked", false)
        set(value) { prefs.edit().putBoolean("viim.locationPermissionAsked", value).apply() }

    var contactsConsent: Boolean
        get() = prefs.getBoolean("viim.contactsConsent", false)
        set(value) { prefs.edit().putBoolean("viim.contactsConsent", value).apply() }

    companion object { const val KEY = "viim.userProfile.v1" }
}
