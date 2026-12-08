package com.yamstack.viim.fuel

import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.data.room.FuelFillUpDao
import com.yamstack.viim.data.room.FuelFillUpEntity
import com.yamstack.viim.profile.UserProfile
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/** Miroir de `FuelFillUpRecord`. */
data class FuelFillUpRecord(val id: String, val vehicleIdentity: String, val vehicleDisplayName: String, val fuelType: VehicleFuelType,
                            val odometerKm: Double, val liters: Double, val occurredAtMs: Long, val createdAtMs: Long)

/** Miroir de `FuelFillUpValidationError`. */
class FuelFillUpValidationException(val reason: Reason) : Exception(reason.name) {
    enum class Reason { UNSUPPORTED_VEHICLE, FULL_TANK_CONFIRMATION_REQUIRED, INVALID_ODOMETER, INVALID_LITERS, INVALID_DATE, NON_MONOTONIC_ODOMETER, NON_MONOTONIC_DATE }
}

/** Portage de `FuelFillUpStore.swift` : pleins complets et calibration réelle de la consommation. */
class FuelFillUpStore(private val dao: FuelFillUpDao) {

    @Synchronized
    fun recordFullTank(profile: UserProfile, odometerKm: Double, liters: Double, fullTankConfirmed: Boolean,
                       occurredAtMs: Long = System.currentTimeMillis(), nowMs: Long = System.currentTimeMillis()): FuelFillUpRecord {
        val fuel = profile.vehicleFuelType
        if (fuel == null || !fuel.supportsLiquidFuelEstimate || profile.vehicle == VehicleType.VELO) fail(FuelFillUpValidationException.Reason.UNSUPPORTED_VEHICLE)
        if (!fullTankConfirmed) fail(FuelFillUpValidationException.Reason.FULL_TANK_CONFIRMATION_REQUIRED)
        if (!odometerKm.isFinite() || odometerKm < 0 || odometerKm >= 3_000_000) fail(FuelFillUpValidationException.Reason.INVALID_ODOMETER)
        if (!liters.isFinite() || liters !in 0.2..250.0) fail(FuelFillUpValidationException.Reason.INVALID_LITERS)
        if (occurredAtMs > nowMs + 5 * 60_000 || occurredAtMs < 946_684_800_000) fail(FuelFillUpValidationException.Reason.INVALID_DATE)
        val identity = vehicleIdentity(profile)
        dao.latest(identity, 1).firstOrNull()?.let { previous ->
            if (odometerKm <= previous.odometerKm) fail(FuelFillUpValidationException.Reason.NON_MONOTONIC_ODOMETER)
            if (occurredAtMs <= previous.occurredAtMs) fail(FuelFillUpValidationException.Reason.NON_MONOTONIC_DATE)
        }
        val record = FuelFillUpRecord(UUID.randomUUID().toString(), identity, profile.vehicleDisplayName ?: profile.vehicle.storageValue,
            fuel!!, odometerKm, liters, occurredAtMs, nowMs)
        dao.insert(FuelFillUpEntity(record.id, identity, record.vehicleDisplayName, fuel.storage, odometerKm, liters, true, occurredAtMs, nowMs, false))
        return record
    }

    fun records(profile: UserProfile, limit: Int = 20): List<FuelFillUpRecord> = dao.latest(vehicleIdentity(profile), limit).mapNotNull(::record)

    @Synchronized
    fun deleteLatestRecord(profile: UserProfile): FuelFillUpRecord? {
        val latest = dao.latest(vehicleIdentity(profile), 1).firstOrNull() ?: return null
        val record = record(latest) ?: return null
        dao.delete(latest.id)
        return record
    }

    fun calibration(profile: UserProfile, baseProfile: VehicleFuelProfile?): FuelCalibrationEvidence? {
        val fuel = profile.vehicleFuelType
        if (baseProfile == null || fuel == null || !fuel.supportsLiquidFuelEstimate || baseProfile.litersPer100Km <= 0) return null
        val identity = vehicleIdentity(profile)
        val ordered = dao.latest(identity, MAX_INTERVALS + 1).mapNotNull(::record).reversed()
        return calibrate(ordered, profile.vehicle, baseProfile.litersPer100Km, identity)
    }

    private fun record(e: FuelFillUpEntity) = VehicleFuelType.fromStorage(e.fuelType)?.let {
        FuelFillUpRecord(e.id, e.vehicleIdentity, e.vehicleDisplayName, it, e.odometerKm, e.liters, e.occurredAtMs, e.createdAtMs)
    }

    private fun fail(reason: FuelFillUpValidationException.Reason): Nothing = throw FuelFillUpValidationException(reason)

    internal data class Interval(val distanceKm: Double, val liters: Double, val litersPer100Km: Double, val endedAtMs: Long)

    companion object {
        const val MIN_INTERVALS = 2
        const val MAX_INTERVALS = 8

        /** Calcul pur (ordre chronologique), extrait pour les tests. */
        internal fun calibrate(ordered: List<FuelFillUpRecord>, vehicle: VehicleType, baseLitersPer100Km: Double, identity: String): FuelCalibrationEvidence? {
            if (ordered.size < MIN_INTERVALS + 1) return null
            val intervals = ordered.zipWithNext { p, c -> validInterval(p, c, vehicle) }.filterNotNull()
            if (intervals.size < MIN_INTERVALS) return null
            val retained = removingOutliers(intervals)
            if (retained.size < MIN_INTERVALS) return null
            val distance = retained.sumOf { it.distanceKm }; val liters = retained.sumOf { it.liters }
            if (distance <= 0) return null
            val observed = liters / distance * 100
            if (observed / baseLitersPer100Km !in 0.55..1.80) return null
            val variance = retained.sumOf { val d = it.litersPer100Km - observed; it.distanceKm * d * d } / distance
            val rsd = sqrt(maxOf(0.0, variance)) / observed
            val uncertainty = if (retained.size == 2) (rsd + 0.06).coerceIn(0.18, 0.25) else (rsd + 0.05).coerceIn(0.08, 0.25)
            val last = retained.maxOfOrNull { it.endedAtMs } ?: ordered.last().occurredAtMs
            val source = String.format(Locale.US, "ViimFullTank.v1#%s#n=%d#km=%.0f#at=%.0f", fingerprint(identity), retained.size, distance, last / 1000.0)
            return FuelCalibrationEvidence(observed, retained.size, distance, last, uncertainty, source)
        }

        private fun validInterval(p: FuelFillUpRecord, c: FuelFillUpRecord, vehicle: VehicleType): Interval? {
            val distance = c.odometerKm - p.odometerKm
            val range = if (vehicle == VehicleType.MOTO) 40.0..1500.0 else 80.0..2500.0
            if (distance !in range || c.liters <= 0) return null
            val consumption = c.liters / distance * 100
            val cRange = if (vehicle == VehicleType.MOTO) 0.5..15.0 else 1.5..35.0
            return if (consumption in cRange) Interval(distance, c.liters, consumption, c.occurredAtMs) else null
        }

        private fun removingOutliers(intervals: List<Interval>): List<Interval> {
            if (intervals.size < 3) return intervals
            val sorted = intervals.map { it.litersPer100Km }.sorted()
            val median = sorted[sorted.size / 2]
            return intervals.filter { abs(it.litersPer100Km - median) / median <= 0.35 }
        }

        fun vehicleIdentity(profile: UserProfile): String {
            val spec = profile.vehicleSpecification?.matched(profile)?.qualifiedSourceIdentifier ?: "none"
            return listOf("v1", profile.vehicle.storageValue, FuelText.normalized(profile.vehicleBrand), FuelText.normalized(profile.vehicleModel),
                FuelText.normalized(profile.vehicleYear), profile.fuelType ?: "unknown", spec).joinToString("|")
        }

        /** FNV-1a 64 bits, comme iOS. */
        internal fun fingerprint(identity: String): String {
            var value = -0x340d631b7bdddcdbL // 14695981039346656037
            for (b in identity.toByteArray()) { value = value xor (b.toLong() and 0xff); value *= 1099511628211L }
            return java.lang.Long.toUnsignedString(value, 16)
        }
    }
}
