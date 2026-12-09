package com.yamstack.viim.fuel

import com.yamstack.viim.core.MetricConfidence
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.profile.UserProfile
import com.yamstack.viim.sensors.DrivingDynamics
import com.yamstack.viim.sensors.ElevationProfile
import com.yamstack.viim.sensors.ElevationProfileAnalyzer
import kotlin.math.abs

enum class VehicleFuelReferenceResolution(val storage: String) { BICYCLE_ZERO("bicycleZero"), INDICATIVE_MODEL("indicativeModel"), OFFICIAL_VARIANT("officialVariant"), CALIBRATED_FULL_TANK("calibratedFullTank") }

enum class FuelReferenceApplicationMode(val storage: String) {
    BICYCLE_ZERO("bicycleZero"), CALIBRATED_FULL_TANK("calibratedFullTank"), INDICATIVE_COMBINED("indicativeCombined"), OFFICIAL_COMBINED("officialCombined"),
    OFFICIAL_CITY("officialCity"), OFFICIAL_HIGHWAY("officialHighway"), OFFICIAL_INTERPOLATED("officialInterpolated")
}

/** Miroir de `FuelCalibrationEvidence`. */
data class FuelCalibrationEvidence(
    val litersPer100Km: Double,
    val intervalCount: Int,
    val totalDistanceKm: Double,
    val lastFillUpAtMs: Long,
    val uncertaintyRatio: Double,
    val sourceIdentifier: String,
    val baselineDynamicsMultiplier: Double? = null
)

/** Miroir de `VehicleFuelProfile`. */
data class VehicleFuelProfile(
    val vehicleType: VehicleType, val fuelType: VehicleFuelType?, val canonicalName: String, val litersPer100Km: Double,
    val cityLitersPer100Km: Double? = null, val highwayLitersPer100Km: Double? = null, val confidence: MetricConfidence,
    val sourceIdentifier: String, val referenceResolution: VehicleFuelReferenceResolution, val calibrationEvidence: FuelCalibrationEvidence? = null
)

/** Miroir de `FuelConsumptionEstimate`. */
data class FuelConsumptionEstimate(
    val liters: Double, val lowerBoundLiters: Double, val upperBoundLiters: Double, val baselineLiters: Double,
    val appliedReferenceLitersPer100Km: Double, val referenceApplicationMode: FuelReferenceApplicationMode,
    val dynamicsMultiplier: Double, val elevationMultiplier: Double, val dynamicsCoverageRatio: Double?, val elevationCoverageRatio: Double?,
    val usedDynamics: Boolean, val usedElevation: Boolean, val uncertaintyRatio: Double,
    val referenceResolution: VehicleFuelReferenceResolution, val formulaVersion: String, val confidence: MetricConfidence
)

data class VehicleCatalogSuggestion(val vehicleType: VehicleType, val brand: String, val model: String, val canonicalName: String, val litersPer100Km: Double) {
    val id get() = "${vehicleType.storageValue}-$brand-$model"
}

/** Portage de `VehicleFuelCatalog.swift` (références indicatives par modèle, estimation et incertitude). */
object VehicleFuelCatalog {
    const val formulaVersion = "vehicle-fuel-catalog-v12-speed-cycle-episodes"
    const val sourceIdentifier = "ViimCatalog.indicative.v8"
    const val minimumDynamicsCoverageRatio = 0.80
    private const val MIN_DYNAMICS_DURATION_SEC = 60.0

    private class Entry(val vehicleType: VehicleType, val canonicalBrand: String, val canonicalModel: String, val brandKeys: List<String>,
                        val modelKeys: List<String>, val litersPer100Km: Double, val rank: Int, val searchTokens: List<String>) {
        val canonicalName get() = "$canonicalBrand $canonicalModel"
        fun matchesExactly(brand: String, model: String, combined: String): Boolean {
            val brandMatches = brand.isEmpty() || brand in brandKeys
            val modelMatches = model in modelKeys || brandKeys.any { b -> modelKeys.any { m -> combined == b + m || model == b + m } }
            return brandMatches && modelMatches
        }
    }

    private fun car(brand: String, model: String, keys: List<String>, l: Double, rank: Int, brandKeys: List<String> = emptyList()) = entry(VehicleType.VOITURE, brand, model, keys, l, rank, brandKeys)
    private fun moto(brand: String, model: String, keys: List<String>, l: Double, rank: Int, brandKeys: List<String> = emptyList()) = entry(VehicleType.MOTO, brand, model, keys, l, rank, brandKeys)
    private fun entry(type: VehicleType, brand: String, model: String, keys: List<String>, l: Double, rank: Int, brandKeys: List<String>): Entry {
        val nb = (listOf(brand) + brandKeys).map(::normalize); val nm = (listOf(model) + keys).map(::normalize)
        val tokens = (tokens("$brand $model") + nb + nm).toSet().toList()
        return Entry(type, brand, model, nb.distinct(), nm.distinct(), l, rank, tokens)
    }

    private val entries: List<Entry> = listOf(
        car("Toyota", "Corolla", listOf("corolla", "corollale", "corollaaltis", "altis"), 6.8, rank = 10),
        car("Toyota", "Yaris", listOf("yaris", "vitz", "yarissedan"), 5.8, rank = 11),
        car("Toyota", "Camry", listOf("camry"), 8.2, rank = 24),
        car("Toyota", "Avensis", listOf("avensis"), 7.4, rank = 38),
        car("Toyota", "RAV4", listOf("rav4", "rav"), 8.2, rank = 14),
        car("Toyota", "Highlander", listOf("highlander"), 9.5, rank = 52),
        car("Toyota", "Hilux", listOf("hilux", "hiluxgr", "hiluxe"), 9.0, rank = 12),
        car("Toyota", "Fortuner", listOf("fortuner"), 9.3, rank = 18),
        car("Toyota", "Land Cruiser Prado", listOf("prado", "landcruiserprado"), 11.5, rank = 13),
        car("Toyota", "Land Cruiser", listOf("landcruiser", "landcruiser70", "lc70", "lc200"), 13.0, rank = 16),
        car("Toyota", "Hiace", listOf("hiace"), 10.0, rank = 22),
        car("Nissan", "March", listOf("march", "micra"), 5.7, rank = 44),
        car("Nissan", "Sunny", listOf("sunny", "almera", "versa"), 6.4, rank = 23),
        car("Nissan", "Qashqai", listOf("qashqai", "dualis"), 6.9, rank = 51),
        car("Nissan", "X-Trail", listOf("xtrail", "xtrailt30", "xtrailt31", "xtrailt32"), 8.0, rank = 27),
        car("Nissan", "Navara", listOf("navara", "frontier"), 8.5, rank = 29),
        car("Nissan", "Patrol", listOf("patrol"), 13.5, rank = 53),
        car("Hyundai", "i10", listOf("i10", "grand i10", "grandi10"), 5.2, rank = 20),
        car("Hyundai", "Accent", listOf("accent", "verna"), 6.2, rank = 19),
        car("Hyundai", "Elantra", listOf("elantra"), 6.8, rank = 30),
        car("Hyundai", "Tucson", listOf("tucson", "ix35"), 8.0, rank = 21),
        car("Hyundai", "Santa Fe", listOf("santafe"), 8.7, rank = 45),
        car("Kia", "Picanto", listOf("picanto", "morning"), 5.3, rank = 26),
        car("Kia", "Rio", listOf("rio"), 6.0, rank = 25),
        car("Kia", "Cerato", listOf("cerato", "forte"), 6.8, rank = 40),
        car("Kia", "Sportage", listOf("sportage"), 8.0, rank = 28),
        car("Kia", "Sorento", listOf("sorento"), 8.8, rank = 54),
        car("Mitsubishi", "L200", listOf("l200", "triton"), 8.7, rank = 32),
        car("Mitsubishi", "Pajero", listOf("pajero", "montero"), 10.8, rank = 41),
        car("Mitsubishi", "Outlander", listOf("outlander"), 7.9, rank = 57),
        car("Suzuki", "Alto", listOf("alto"), 4.8, rank = 34),
        car("Suzuki", "Swift", listOf("swift"), 5.6, rank = 35),
        car("Suzuki", "Vitara", listOf("vitara", "grandvitara"), 6.8, rank = 46),
        car("Suzuki", "Jimny", listOf("jimny"), 7.2, rank = 58),
        car("Honda", "Civic", listOf("civic"), 6.7, rank = 42),
        car("Honda", "Accord", listOf("accord"), 8.0, rank = 50),
        car("Honda", "CR-V", listOf("crv", "cr-v"), 7.8, rank = 43),
        car("Peugeot", "206", listOf("206"), 6.3, rank = 31),
        car("Peugeot", "207", listOf("207"), 6.5, rank = 39),
        car("Peugeot", "307", listOf("307"), 7.2, rank = 33),
        car("Peugeot", "308", listOf("308"), 6.8, rank = 56),
        car("Peugeot", "405", listOf("405"), 8.0, rank = 48),
        car("Peugeot", "406", listOf("406"), 8.4, rank = 49),
        car("Peugeot", "Partner", listOf("partner"), 7.0, rank = 55),
        car("Renault", "Clio", listOf("clio"), 5.9, rank = 60),
        car("Renault", "Logan", listOf("logan"), 6.4, rank = 36, brandKeys = listOf("renault", "dacia")),
        car("Renault", "Sandero", listOf("sandero"), 6.2, rank = 37, brandKeys = listOf("renault", "dacia")),
        car("Renault", "Duster", listOf("duster"), 7.2, rank = 17, brandKeys = listOf("renault", "dacia")),
        car("Renault", "Kangoo", listOf("kangoo"), 6.8, rank = 61),
        car("Volkswagen", "Polo", listOf("polo"), 5.8, rank = 47, brandKeys = listOf("volkswagen", "vw")),
        car("Volkswagen", "Golf", listOf("golf"), 6.5, rank = 62, brandKeys = listOf("volkswagen", "vw")),
        car("Volkswagen", "Passat", listOf("passat"), 7.2, rank = 63, brandKeys = listOf("volkswagen", "vw")),
        car("Volkswagen", "Tiguan", listOf("tiguan"), 7.8, rank = 64, brandKeys = listOf("volkswagen", "vw")),
        car("Mercedes-Benz", "Classe C", listOf("classec", "classc", "cclass", "c200", "c220"), 7.5, rank = 65, brandKeys = listOf("mercedes", "mercedesbenz", "benz")),
        car("Mercedes-Benz", "Classe E", listOf("classee", "classee", "classe-e", "eclass", "e200", "e220"), 8.5, rank = 66, brandKeys = listOf("mercedes", "mercedesbenz", "benz")),
        car("Ford", "Focus", listOf("focus"), 6.8, rank = 67),
        car("Ford", "Escape", listOf("escape"), 8.3, rank = 68),
        car("Ford", "Ranger", listOf("ranger"), 8.9, rank = 15),
        car("Mazda", "3", listOf("mazda3", "3"), 6.7, rank = 69),
        car("Mazda", "CX-5", listOf("cx5", "cx-5"), 7.5, rank = 70),
        car("Mazda", "BT-50", listOf("bt50", "bt-50"), 8.8, rank = 71),
        car("Chevrolet", "Spark", listOf("spark"), 5.5, rank = 72),
        car("Chevrolet", "Aveo", listOf("aveo"), 6.5, rank = 73),
        car("Opel", "Corsa", listOf("corsa"), 5.8, rank = 74),
        car("Opel", "Astra", listOf("astra"), 6.7, rank = 75),
        moto("Yamaha", "Crypton", listOf("crypton", "t110c"), 2.0, rank = 10),
        moto("Yamaha", "YBR 125", listOf("ybr", "ybr125"), 2.4, rank = 13),
        moto("Yamaha", "Libero 125", listOf("libero", "libero125"), 2.2, rank = 26),
        moto("Yamaha", "XTZ 125", listOf("xtz", "xtz125"), 2.8, rank = 27),
        moto("Yamaha", "FZ 150", listOf("fz", "fz150", "fzs", "fz-s"), 2.7, rank = 33),
        moto("Bajaj", "Boxer", listOf("boxer"), 2.2, rank = 11),
        moto("Bajaj", "Boxer BM 100", listOf("boxer100", "bm100"), 1.8, rank = 12),
        moto("Bajaj", "Boxer BM 125", listOf("boxer125", "bm125"), 2.0, rank = 14),
        moto("Bajaj", "Boxer BM 150", listOf("boxer150", "boxerbm150", "bm150"), 2.2, rank = 15),
        moto("Bajaj", "Pulsar 150", listOf("pulsar", "pulsar150"), 2.5, rank = 24),
        moto("Bajaj", "Pulsar NS 200", listOf("pulsarns200", "ns200"), 3.0, rank = 38),
        moto("Bajaj", "Discover 125", listOf("discover", "discover125"), 2.1, rank = 25),
        moto("Bajaj", "Platina 100", listOf("platina", "platina100"), 1.8, rank = 28),
        moto("Bajaj", "CT 100", listOf("ct100"), 1.7, rank = 29),
        moto("Bajaj", "CT 110", listOf("ct110"), 1.8, rank = 30),
        moto("TVS", "HLX 125", listOf("hlx", "hlx125", "starhlx"), 2.0, rank = 15),
        moto("TVS", "HLX 150", listOf("hlx150"), 2.2, rank = 16),
        moto("TVS", "Apache RTR 160", listOf("apache", "rtr", "rtr160", "apache160"), 2.7, rank = 21),
        moto("TVS", "Apache RTR 200", listOf("rtr200", "apache200"), 3.0, rank = 39),
        moto("TVS", "Star City Plus", listOf("starcity", "starcityplus"), 1.9, rank = 37),
        moto("Honda", "CG 125", listOf("cg125", "cg"), 2.3, rank = 17),
        moto("Honda", "CB 125F", listOf("cb125", "cb125f"), 2.1, rank = 31),
        moto("Honda", "Ace 110", listOf("ace", "ace110"), 1.9, rank = 32),
        moto("Honda", "Wave 110", listOf("wave", "wave110"), 1.8, rank = 34),
        moto("Honda", "Dream 110", listOf("dream", "dream110"), 1.8, rank = 35),
        moto("Honda", "XR 150L", listOf("xr150", "xr150l"), 2.7, rank = 45),
        moto("Suzuki", "AX 100", listOf("ax100"), 2.4, rank = 18),
        moto("Suzuki", "GD 110", listOf("gd110"), 1.9, rank = 36),
        moto("Suzuki", "GN 125", listOf("gn125"), 2.4, rank = 40),
        moto("Suzuki", "Gixxer 155", listOf("gixxer", "gixxer155"), 2.8, rank = 48),
        moto("Haojue", "HJ 110", listOf("hj110"), 1.9, rank = 19),
        moto("Haojue", "HJ 125", listOf("hj125"), 2.2, rank = 20),
        moto("Haojue", "DK 125", listOf("dk125"), 2.3, rank = 41),
        moto("Haojue", "KA 150", listOf("ka150"), 2.5, rank = 49),
        moto("Hero", "HF Deluxe", listOf("hfdeluxe", "hf"), 1.7, rank = 42),
        moto("Hero", "Splendor", listOf("splendor", "splendorplus"), 1.8, rank = 43),
        moto("Hero", "Hunk 150", listOf("hunk", "hunk150"), 2.5, rank = 50),
        moto("Dayun", "DY 100", listOf("dy100", "dayun100"), 1.9, rank = 22),
        moto("Dayun", "DY 125", listOf("dy125", "dayun125"), 2.2, rank = 23),
        moto("Dayun", "DY 150", listOf("dy150", "dayun150"), 2.5, rank = 46),
        moto("Sanili", "SL 125", listOf("sl125", "sanili125"), 2.2, rank = 44),
        moto("Sanili", "SL 150", listOf("sl150", "sanili150"), 2.5, rank = 51),
        moto("Apsonic", "AP 125", listOf("ap125", "apsonic125"), 2.2, rank = 47),
        moto("Apsonic", "AP 150", listOf("ap150", "apsonic150"), 2.5, rank = 52),
        moto("Lifan", "LF 125", listOf("lf125", "lifan125"), 2.2, rank = 53),
        moto("Lifan", "LF 150", listOf("lf150", "lifan150"), 2.5, rank = 54),
        moto("Jincheng", "JC 110", listOf("jc110", "jincheng110"), 1.9, rank = 55),
        moto("Jincheng", "JC 125", listOf("jc125", "jincheng125"), 2.2, rank = 56),
        moto("Sonlink", "SL 125", listOf("sonlink125"), 2.2, rank = 57),
        moto("Sonlink", "SL 150", listOf("sonlink150"), 2.5, rank = 58),
        moto("Kymco", "Agility 125", listOf("agility", "agility125"), 2.6, rank = 59)
    )

    fun profile(userProfile: UserProfile?): VehicleFuelProfile? {
        userProfile ?: return null
        if (userProfile.vehicleFuelType?.supportsLiquidFuelEstimate == false) return null
        userProfile.vehicleSpecification?.let { spec ->
            // Une preuve officielle devenue incohérente ne retombe jamais sur la moyenne indicative.
            val m = spec.matched(userProfile) ?: return null
            return VehicleFuelProfile(userProfile.vehicle, m.vehicleFuelType, "${m.make} ${m.model} ${m.year}", m.combinedLitersPer100Km,
                m.cityLitersPer100Km, m.highwayLitersPer100Km, MetricConfidence.PARTIAL, m.qualifiedSourceIdentifier, VehicleFuelReferenceResolution.OFFICIAL_VARIANT)
        }
        return profile(userProfile.vehicle, userProfile.vehicleBrand, userProfile.vehicleModel)
    }

    fun profile(vehicleType: VehicleType, brand: String, model: String, bicycleName: String = "Vélo"): VehicleFuelProfile? {
        if (vehicleType == VehicleType.VELO) return VehicleFuelProfile(vehicleType, null, bicycleName, 0.0, confidence = MetricConfidence.RELIABLE,
            sourceIdentifier = sourceIdentifier, referenceResolution = VehicleFuelReferenceResolution.BICYCLE_ZERO)
        val e = resolvedEntry(vehicleType, brand, model) ?: return null
        return VehicleFuelProfile(vehicleType, null, e.canonicalName, e.litersPer100Km, confidence = MetricConfidence.PARTIAL,
            sourceIdentifier = sourceIdentifier, referenceResolution = VehicleFuelReferenceResolution.INDICATIVE_MODEL)
    }

    fun canonicalSuggestion(vehicleType: VehicleType, brand: String, model: String): VehicleCatalogSuggestion? {
        if (vehicleType == VehicleType.VELO || !hasEnoughModelSignal(brand, model)) return null
        return resolvedEntry(vehicleType, brand, model)?.let(::suggestion)
    }

    fun suggestions(vehicleType: VehicleType, query: String, limit: Int = 6): List<VehicleCatalogSuggestion> {
        if (vehicleType == VehicleType.VELO || limit <= 0) return emptyList()
        return rankedEntries(vehicleType, query, "").take(limit).map { suggestion(it.first) }
    }

    fun estimateConsumption(distanceKm: Double, fuelProfile: VehicleFuelProfile?, dynamics: DrivingDynamics? = null,
                            tripDurationSec: Double? = null, elevationProfile: ElevationProfile? = null,
                            calibrationBaselineMultiplier: Double? = fuelProfile?.calibrationEvidence?.baselineDynamicsMultiplier): FuelConsumptionEstimate? {
        fuelProfile ?: return null
        if (!distanceKm.isFinite() || distanceKm < 0 || !fuelProfile.litersPer100Km.isFinite() || fuelProfile.litersPer100Km < 0) return null
        val calibrated = fuelProfile.referenceResolution == VehicleFuelReferenceResolution.CALIBRATED_FULL_TANK
        var dynamicsCoverage: Double? = null
        val matchingDynamics = dynamics?.let { c ->
            if (!usable(c)) return@let null
            if (abs(c.distanceKm - distanceKm) > maxOf(0.25, distanceKm * 0.10)) return@let null
            if (tripDurationSec == null || !tripDurationSec.isFinite() || tripDurationSec <= 0) return@let null
            val coverage = (c.analyzedDurationSec / tripDurationSec).coerceIn(0.0, 1.0)
            dynamicsCoverage = coverage
            c.takeIf { coverage >= minimumDynamicsCoverageRatio }
        }
        val official = matchingDynamics?.let { d ->
            val city = fuelProfile.cityLitersPer100Km; val hwy = fuelProfile.highwayLitersPer100Km
            if (fuelProfile.referenceResolution != VehicleFuelReferenceResolution.OFFICIAL_VARIANT || city == null || hwy == null ||
                !city.isFinite() || !hwy.isFinite() || city <= 0 || hwy <= 0) return@let null
            // Sous 30 km/h : cycle ville ; au-dessus de 80 km/h : route ; entre les deux : transition (temps à l'arrêt inclus).
            val effective = d.meanMovingSpeedKmh * (1 - d.idleRatio)
            val w = ((effective - 30) / 50).coerceIn(0.0, 1.0)
            val mode = when (w) { 0.0 -> FuelReferenceApplicationMode.OFFICIAL_CITY; 1.0 -> FuelReferenceApplicationMode.OFFICIAL_HIGHWAY; else -> FuelReferenceApplicationMode.OFFICIAL_INTERPOLATED }
            (city + (hwy - city) * w) to mode
        }
        val applied = official?.first ?: fuelProfile.litersPer100Km
        val mode = official?.second ?: when (fuelProfile.referenceResolution) {
            VehicleFuelReferenceResolution.BICYCLE_ZERO -> FuelReferenceApplicationMode.BICYCLE_ZERO
            VehicleFuelReferenceResolution.CALIBRATED_FULL_TANK -> FuelReferenceApplicationMode.CALIBRATED_FULL_TANK
            VehicleFuelReferenceResolution.OFFICIAL_VARIANT -> FuelReferenceApplicationMode.OFFICIAL_COMBINED
            VehicleFuelReferenceResolution.INDICATIVE_MODEL -> FuelReferenceApplicationMode.INDICATIVE_COMBINED
        }
        val base = distanceKm * applied / 100
        val vspFactor = matchingDynamics?.let { d ->
            (DrivingDynamics.speedFuelConsumptionFactor(d.meanMovingSpeedKmh, fuelProfile.vehicleType) *
                d.drivingBehaviorFuelConsumptionMultiplier).coerceIn(0.85, 4.0)
        }
        val hasCalibratedBaseline = calibrationBaselineMultiplier != null &&
            calibrationBaselineMultiplier.isFinite() && calibrationBaselineMultiplier > 0.0
        val dynamicsMultiplier = when {
            calibrated && vspFactor != null && hasCalibratedBaseline ->
                (vspFactor / calibrationBaselineMultiplier!!).coerceIn(0.75, 1.35)
            calibrated -> 1.0  // sans baseline dynamique, les pleins mesurent déjà le comportement réel
            official != null && matchingDynamics != null -> matchingDynamics.drivingBehaviorFuelConsumptionMultiplier
            else -> vspFactor ?: 1.0
        }
        val matchingElevation = elevationProfile?.takeIf { c ->
            distanceKm > 0 && c.gainMeters.isFinite() && c.gainMeters >= 0 && c.lossMeters.isFinite() && c.lossMeters >= 0 &&
                c.analyzedDistanceMeters.isFinite() && c.analyzedDistanceMeters > 0 && c.coverageRatio.isFinite() &&
                c.coverageRatio in ElevationProfileAnalyzer.minimumCoverageRatio..1.0 && c.analyzedDistanceMeters <= distanceKm * 1000 * 1.25
        }
        val elevationCoverage = if (calibrated) null else matchingElevation?.coverageRatio
        val elevationMultiplier = if (!calibrated && matchingElevation != null && distanceKm > 0)
            1 + minOf(0.15, matchingElevation.gainMeters / distanceKm / 100 * 0.08) else 1.0
        val liters = base * dynamicsMultiplier * elevationMultiplier
        val usedDynamics = matchingDynamics != null && (!calibrated || hasCalibratedBaseline)
        val usedElevation = matchingElevation != null && !calibrated
        val uncertainty = if (fuelProfile.referenceResolution == VehicleFuelReferenceResolution.BICYCLE_ZERO || liters == 0.0) 0.0 else {
            val reference = when (fuelProfile.referenceResolution) {
                VehicleFuelReferenceResolution.BICYCLE_ZERO -> 0.0
                VehicleFuelReferenceResolution.OFFICIAL_VARIANT -> 0.15
                VehicleFuelReferenceResolution.INDICATIVE_MODEL -> 0.30
                VehicleFuelReferenceResolution.CALIBRATED_FULL_TANK -> fuelProfile.calibrationEvidence?.uncertaintyRatio ?: 0.25
            }
            minOf(0.60, reference + (if (usedDynamics) 0.10 else 0.20) + (if (usedElevation) 0.05 else 0.10))
        }
        return FuelConsumptionEstimate(liters, maxOf(0.0, liters * (1 - uncertainty)), liters * (1 + uncertainty), base, applied, mode,
            dynamicsMultiplier, elevationMultiplier, if (calibrated) null else dynamicsCoverage, elevationCoverage, usedDynamics, usedElevation,
            uncertainty, fuelProfile.referenceResolution, formulaVersion, fuelProfile.confidence)
    }

    private fun usable(d: DrivingDynamics) = d.meanMovingSpeedKmh.isFinite() && d.meanMovingSpeedKmh >= 0 && d.idleRatio.isFinite() &&
        d.idleRatio in 0.0..1.0 && d.hardAccelerationCount >= 0 && d.hardBrakingCount >= 0 && d.accelerationRms.isFinite() &&
        d.accelerationRms >= 0 && d.analyzedDurationSec.isFinite() && d.analyzedDurationSec >= MIN_DYNAMICS_DURATION_SEC && d.distanceKm.isFinite() && d.distanceKm > 0

    private fun resolvedEntry(type: VehicleType, brand: String, model: String): Entry? {
        val b = normalize(brand); val m = normalize(model); val combined = b + m
        if (combined.isEmpty()) return null
        return entries.firstOrNull { it.vehicleType == type && it.matchesExactly(b, m, combined) }
    }

    private fun rankedEntries(type: VehicleType, brand: String, model: String): List<Pair<Entry, Int>> {
        val query = listOf(brand, model).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        val nq = normalize(query); val qTokens = tokens(query)
        return entries.mapNotNull { e ->
            if (e.vehicleType != type) return@mapNotNull null
            if (nq.isEmpty()) return@mapNotNull e to 1000 + e.rank
            val canonical = normalize(e.canonicalName)
            if (canonical == nq) return@mapNotNull e to e.rank
            if (canonical.startsWith(nq) || nq in canonical) return@mapNotNull e to 20 + e.rank
            var tokenScore = 0
            for (t in qTokens) tokenScore += e.searchTokens.mapNotNull { score(t, it) }.minOrNull() ?: return@mapNotNull null
            val brandBonus = if (qTokens.any { score(it, normalize(e.canonicalBrand)) != null }) -5 else 0
            val modelBonus = if (qTokens.any { score(it, normalize(e.canonicalModel)) != null }) -5 else 0
            e to 50 + tokenScore + brandBonus + modelBonus + e.rank
        }.sortedWith(compareBy<Pair<Entry, Int>> { it.second }.thenBy { it.first.canonicalName })
    }

    private fun suggestion(e: Entry) = VehicleCatalogSuggestion(e.vehicleType, e.canonicalBrand, e.canonicalModel, e.canonicalName, e.litersPer100Km)
    private fun hasEnoughModelSignal(brand: String, model: String) = normalize(model).isNotEmpty() || tokens(brand).size >= 2

    private fun score(token: String, candidate: String): Int? {
        if (token.isEmpty() || candidate.isEmpty()) return null
        if (candidate == token) return 0
        if (candidate.startsWith(token) || token.startsWith(candidate)) return 5
        if (token in candidate || candidate in token) return 10
        val threshold = when (token.length) { in 0..3 -> 0; 4 -> 2; else -> 3 }
        val d = levenshtein(token, candidate)
        return if (d <= threshold) 25 + d else null
    }

    internal fun tokens(value: String) = FuelText.folded(value).split(Regex("[^\\p{L}\\p{N}]+")).map(::normalize).filter { it.isNotEmpty() }
    internal fun normalize(value: String) = FuelText.normalized(value)

    private fun levenshtein(a: String, b: String): Int {
        if (a.isEmpty()) return b.length; if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }; var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }
}
