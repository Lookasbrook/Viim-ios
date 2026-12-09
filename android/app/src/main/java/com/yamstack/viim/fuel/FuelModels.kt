package com.yamstack.viim.fuel

import com.yamstack.viim.R
import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.util.Locale

/** Miroir de `VehicleFuelType`. */
enum class VehicleFuelType(val storage: String, val label: Int) {
    GASOLINE("gasoline", R.string.vehicle_fuelType_gasoline), DIESEL("diesel", R.string.vehicle_fuelType_diesel),
    GASOLINE_HYBRID("gasolineHybrid", R.string.vehicle_fuelType_gasolineHybrid), DIESEL_HYBRID("dieselHybrid", R.string.vehicle_fuelType_dieselHybrid),
    ELECTRIC("electric", R.string.vehicle_fuelType_electric);

    val supportsLiquidFuelEstimate get() = this != ELECTRIC

    companion object { fun fromStorage(value: String?) = entries.firstOrNull { it.storage == value } }
}

/** Miroir de `SupportedCurrency`. */
enum class SupportedCurrency(val code: String, val defaultFuelPricePerLiter: Double) {
    XOF("XOF", 850.0), CAD("CAD", 1.70), USD("USD", 1.00), EUR("EUR", 1.80);

    val fractionDigits get() = if (this == XOF) 0 else 2
    val minorUnitScale get() = if (fractionDigits == 0) 1.0 else 100.0
    val displayName: String get() = "${runCatching { java.util.Currency.getInstance(code).getDisplayName(Locale.getDefault()) }.getOrDefault(code)} ($code)"

    companion object {
        fun fromCode(code: String?) = entries.firstOrNull { it.code == code }
        fun preferred(locale: Locale = Locale.getDefault()) = fromCode(runCatching { java.util.Currency.getInstance(locale).currencyCode }.getOrNull()) ?: XOF
    }
}

/** Miroir de `FuelPriceSource`. */
enum class FuelPriceSource(val storage: String) {
    USER_PROVIDED("userProvided"), OFFICIAL_PUBLIC_DATA("officialPublicData"), UNVERIFIED_DEFAULT("unverifiedDefault");
    companion object { fun fromStorage(value: String?) = entries.firstOrNull { it.storage == value } }
}

/** Miroir de `OfficialFuelPriceEvidenceContract`. */
object OfficialFuelPriceEvidenceContract {
    const val ONTARIO_ID = "government_of_ontario_fuel_price_survey"
    const val ONTARIO_URL = "https://www.ontario.ca/v1/files/fuel-prices/fueltypesall.csv"
    const val STATCAN_ID = "statistics_canada_table_18_10_0001_01"
    const val STATCAN_URL = "https://www150.statcan.gc.ca/t1/tbl1/en/tv.action?pid=1810000101"
    const val BURKINA_ID = "sonabhy_burkina_regulated_tariff"
    const val BURKINA_URL = "https://www.sonabhy.bf"
    const val ONTARIO_MAX_AGE_MS = 14L * 24 * 3600 * 1000
    const val STATCAN_MAX_AGE_MS = 60L * 24 * 3600 * 1000
    const val BURKINA_MAX_AGE_MS = 180L * 24 * 3600 * 1000

    fun maximumAgeMs(identifier: String?): Long? = when (identifier) {
        ONTARIO_ID -> ONTARIO_MAX_AGE_MS
        STATCAN_ID -> STATCAN_MAX_AGE_MS
        BURKINA_ID -> BURKINA_MAX_AGE_MS
        else -> null
    }

    fun hasTrustedSource(identifier: String?, url: String?): Boolean = when (identifier) {
        ONTARIO_ID -> url == ONTARIO_URL
        STATCAN_ID -> url == STATCAN_URL
        BURKINA_ID -> url == BURKINA_URL
        else -> false
    }

    fun supportsEvidence(identifier: String?, fuelType: VehicleFuelType, locality: String): Boolean {
        if (identifier == BURKINA_ID) return fuelType.supportsLiquidFuelEstimate
        if (identifier != STATCAN_ID) return true
        return if (FuelText.folded(locality) == "canada") fuelType == VehicleFuelType.GASOLINE || fuelType == VehicleFuelType.GASOLINE_HYBRID else true
    }
}

/**
 * Miroir de `FuelPriceLocationEvidence` : localité grossière obtenue au moment de la demande de prix.
 * Aucune coordonnée n'y est conservée.
 */
@Serializable
data class FuelPriceLocationEvidence(val countryCode: String, val regionCode: String, val locality: String, val resolvedAtMs: Long, val schemaVersion: Int = SCHEMA_VERSION) {
    val isStructurallyValid: Boolean get() = schemaVersion == SCHEMA_VERSION && countryCode.length == 2 && countryCode.all(Char::isLetter) &&
        valid(regionCode) && valid(locality)
    companion object {
        const val SCHEMA_VERSION = 1
        fun of(country: String, region: String, locality: String, resolvedAtMs: Long) =
            FuelPriceLocationEvidence(country.trim().uppercase(), region.trim(), locality.trim(), resolvedAtMs)
        internal fun valid(v: String) = v.isNotEmpty() && v.length <= 80 && v.none(Char::isISOControl)
    }
}

/** Miroir de `FuelSettings` : seul un prix confirmé (ou officiel prouvé) peut figer un coût de trajet. */
@Serializable
data class FuelSettings(
    val currency: String,
    val pricePerLiter: Double,
    val source: String? = FuelPriceSource.USER_PROVIDED.storage,
    val capturedAtMs: Long? = null,
    val fuelType: String? = null,
    val sourceIdentifier: String? = null,
    val sourceURL: String? = null,
    val locality: String? = null,
    val locationEvidence: FuelPriceLocationEvidence? = null
) {
    val supportedCurrency get() = SupportedCurrency.fromCode(currency) ?: SupportedCurrency.XOF
    val priceSource get() = FuelPriceSource.fromStorage(source)
    val vehicleFuelType get() = VehicleFuelType.fromStorage(fuelType)

    val canSnapshotCost: Boolean get() = when (priceSource) {
        FuelPriceSource.USER_PROVIDED -> true
        FuelPriceSource.OFFICIAL_PUBLIC_DATA -> hasTrustedOfficialEvidence
        else -> false
    }

    fun canSnapshotCost(atMs: Long): Boolean {
        val captured = capturedAtMs ?: return false
        if (!canSnapshotCost) return false
        val maximumAge = if (priceSource == FuelPriceSource.OFFICIAL_PUBLIC_DATA) {
            if (sourceIdentifier.isNullOrBlank() || sourceURL?.startsWith("https://") != true || locality.isNullOrBlank()) return false
            OfficialFuelPriceEvidenceContract.maximumAgeMs(sourceIdentifier) ?: return false
        } else MAXIMUM_SNAPSHOT_AGE_MS
        val age = atMs - captured
        return age >= -MAXIMUM_FUTURE_CLOCK_SKEW_MS && age <= maximumAge
    }

    private val hasTrustedOfficialEvidence: Boolean get() {
        val type = vehicleFuelType ?: return false
        val loc = locality?.trim() ?: return false
        val priceValid = if (sourceIdentifier == OfficialFuelPriceEvidenceContract.BURKINA_ID) {
            supportedCurrency == SupportedCurrency.XOF && pricePerLiter in 100.0..3000.0
        } else {
            supportedCurrency == SupportedCurrency.CAD && pricePerLiter in 0.20..5.00
        }
        return priceValid && type.supportsLiquidFuelEstimate &&
            pricePerLiter.isFinite() &&
            OfficialFuelPriceEvidenceContract.hasTrustedSource(sourceIdentifier, sourceURL) &&
            OfficialFuelPriceEvidenceContract.supportsEvidence(sourceIdentifier, type, loc) &&
            loc.isNotEmpty() && loc.length <= 80 && loc.none { it.isISOControl() }
    }

    fun costMinorUnits(liters: Double?): Int? {
        if (!canSnapshotCost || liters == null || !liters.isFinite() || liters < 0 || !pricePerLiter.isFinite() || pricePerLiter < 0) return null
        return Math.round(liters * pricePerLiter * supportedCurrency.minorUnitScale).toInt()
    }

    companion object {
        const val MAXIMUM_SNAPSHOT_AGE_MS = 30L * 24 * 3600 * 1000
        const val MAXIMUM_FUTURE_CLOCK_SKEW_MS = 5L * 60 * 1000
        fun defaults(locale: Locale = Locale.getDefault()): FuelSettings {
            val c = SupportedCurrency.preferred(locale)
            return FuelSettings(c.code, c.defaultFuelPricePerLiter, FuelPriceSource.UNVERIFIED_DEFAULT.storage)
        }
    }
}

/** Normalisation partagée (équivalent de `folding(.caseInsensitive, .diacriticInsensitive)`). */
object FuelText {
    /** Équivalent de `components(separatedBy: alphanumerics.inverted).joined()` après pliage. */
    fun alnum(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        .lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
    fun folded(value: String): String = Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)
    fun normalized(value: String): String = folded(value).replace(Regex("[^a-z0-9]"), "")
}
