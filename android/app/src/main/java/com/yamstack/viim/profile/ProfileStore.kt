package com.yamstack.viim.profile

import android.content.SharedPreferences
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.fuel.FuelPriceSource
import com.yamstack.viim.fuel.FuelSettings
import com.yamstack.viim.fuel.VehicleFuelType
import com.yamstack.viim.fuel.VerifiedVehicleSpecification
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
    val fuelType: String? = null,
    /** Variante officielle choisie explicitement ; toute discordance avec le profil l'invalide. */
    val vehicleSpecification: com.yamstack.viim.fuel.VerifiedVehicleSpecification? = null
) {
    val vehicleFuelType get() = com.yamstack.viim.fuel.VehicleFuelType.fromStorage(fuelType)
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
        // Miroir de `OnboardingStore.complete` : une fiche officielle incohérente est retirée.
        val validated = profile.vehicleSpecification?.let { if (it.matched(profile) == null) profile.copy(vehicleSpecification = null) else null } ?: profile
        prefs.edit().putString(KEY, json.encodeToString(validated)).apply()
        _profile.value = validated
    }

    private val _fuelSettings = MutableStateFlow(loadFuelSettings())
    val fuelSettings: StateFlow<FuelSettings> = _fuelSettings

    fun saveFuelSettings(settings: FuelSettings) {
        require(settings.pricePerLiter.isFinite() && settings.pricePerLiter >= 0)
        prefs.edit().putString(FUEL_KEY, json.encodeToString(settings)).apply()
        _fuelSettings.value = settings
    }

    /** Miroir de `updateVehicleFuelType` : un prix saisi pour un autre carburant n'est jamais réutilisé. */
    fun updateVehicleFuelType(type: VehicleFuelType) {
        val p = _profile.value ?: return
        if (p.vehicle == VehicleType.VELO) return
        save(p.copy(fuelType = type.storage, vehicleSpecification = p.vehicleSpecification?.takeIf { it.fuelType == type.storage }))
        val current = _fuelSettings.value
        if (current.fuelType == type.storage) return
        val c = current.supportedCurrency
        saveFuelSettings(FuelSettings(c.code, c.defaultFuelPricePerLiter, FuelPriceSource.UNVERIFIED_DEFAULT.storage, fuelType = type.storage))
    }

    /** Miroir de `updateFuelConfiguration` : motorisation et preuve de prix appliquées ensemble. */
    fun updateFuelConfiguration(type: VehicleFuelType, settings: FuelSettings) {
        val p = _profile.value ?: return
        if (p.vehicle == VehicleType.VELO) return
        require(settings.fuelType == type.storage && settings.pricePerLiter.isFinite() && settings.pricePerLiter >= 0)
        save(p.copy(fuelType = type.storage, vehicleSpecification = p.vehicleSpecification?.takeIf { it.fuelType == type.storage }))
        saveFuelSettings(settings)
    }

    /** Miroir de `updateVehicleSpecification`. */
    fun updateVehicleSpecification(spec: VerifiedVehicleSpecification) {
        val p = _profile.value ?: throw IllegalStateException("identityMismatch")
        if (spec.matched(p) == null) throw IllegalStateException("identityMismatch")
        save(p.copy(vehicleSpecification = spec))
    }

    private fun loadFuelSettings(): FuelSettings = prefs.getString(FUEL_KEY, null)
        ?.let { runCatching { json.decodeFromString<FuelSettings>(it) }.getOrNull() } ?: FuelSettings.defaults()

    fun clear() { prefs.edit().remove(KEY).apply(); _profile.value = null }

    private fun load(): UserProfile? = prefs.getString(KEY, null)?.let { runCatching { json.decodeFromString<UserProfile>(it) }.getOrNull() }

    var batterySavingMode: Boolean
        get() = prefs.getBoolean("viim.batterySaving", false)
        set(value) { prefs.edit().putBoolean("viim.batterySaving", value).apply() }

    var locationPermissionAsked: Boolean
        get() = prefs.getBoolean("viim.locationPermissionAsked", false)
        set(value) { prefs.edit().putBoolean("viim.locationPermissionAsked", value).apply() }

    /** Demande unique de la reconnaissance d'activité et des notifications après la localisation. */
    var companionPermissionsAsked: Boolean
        get() = prefs.getBoolean("viim.companionPermissionsAsked", false)
        set(value) { prefs.edit().putBoolean("viim.companionPermissionsAsked", value).apply() }

    var contactsConsent: Boolean
        get() = prefs.getBoolean("viim.contactsConsent", false)
        set(value) { prefs.edit().putBoolean("viim.contactsConsent", value).apply() }

    companion object { const val KEY = "viim.userProfile.v1"; const val FUEL_KEY = "viim.fuelSettings.v1" }
}
