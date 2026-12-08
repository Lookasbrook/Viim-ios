package com.yamstack.viim.safety

import com.yamstack.viim.domain.BurkinaPhoneNumber
import com.yamstack.viim.domain.EmergencyContact

enum class LocationReadiness { READY, PERMISSION_NOT_DETERMINED, PERMISSION_DENIED, PERMISSION_RESTRICTED, FOREGROUND_ONLY, PRECISE_LOCATION_DISABLED, BACKGROUND_REFRESH_DISABLED, BACKGROUND_REFRESH_RESTRICTED, PASSIVE_WAKEUP_PENDING }
sealed interface TripCollectionProtection {
    data class ConfigurationRequired(val reason: LocationReadiness) : TripCollectionProtection
    data object Standby : TripCollectionProtection
    data object Collecting : TripCollectionProtection
}
sealed interface ManualAlertProtection {
    data object Unavailable : ManualAlertProtection
    data object NotConfigured : ManualAlertProtection
    data class NeedsCorrection(val validCount: Int, val invalidCount: Int) : ManualAlertProtection
    data class ConfiguredUnverified(val contactCount: Int) : ManualAlertProtection
}
enum class CollisionProtection { UNAVAILABLE }
enum class ProtectionNetwork { ONLINE, OFFLINE }

data class ProtectionReadinessSnapshot(
    val tripCollection: TripCollectionProtection,
    val automaticCollision: CollisionProtection,
    val manualAlerts: ManualAlertProtection,
    val network: ProtectionNetwork,
    val collectionHealth: com.yamstack.viim.diagnostics.CollectionHealthSnapshot = com.yamstack.viim.diagnostics.CollectionHealthSnapshot.UNAVAILABLE
) {
    companion object {
        fun evaluate(readiness: LocationReadiness, monitoring: Boolean, passive: Boolean, contacts: List<EmergencyContact>?, online: Boolean,
                     collectionHealth: com.yamstack.viim.diagnostics.CollectionHealthSnapshot = com.yamstack.viim.diagnostics.CollectionHealthSnapshot.UNAVAILABLE): ProtectionReadinessSnapshot {
            val trip = when {
                readiness != LocationReadiness.READY -> TripCollectionProtection.ConfigurationRequired(readiness)
                monitoring -> TripCollectionProtection.Collecting
                passive -> TripCollectionProtection.Standby
                else -> TripCollectionProtection.ConfigurationRequired(LocationReadiness.PASSIVE_WAKEUP_PENDING)
            }
            val alert = when {
                contacts == null -> ManualAlertProtection.Unavailable
                contacts.isEmpty() -> ManualAlertProtection.NotConfigured
                else -> {
                    val valid = contacts.count { BurkinaPhoneNumber.normalizedContact(it) != null }
                    val invalid = contacts.size - valid
                    if (invalid > 0) ManualAlertProtection.NeedsCorrection(valid, invalid) else ManualAlertProtection.ConfiguredUnverified(valid)
                }
            }
            return ProtectionReadinessSnapshot(trip, CollisionProtection.UNAVAILABLE, alert, if (online) ProtectionNetwork.ONLINE else ProtectionNetwork.OFFLINE, collectionHealth)
        }
    }
}
