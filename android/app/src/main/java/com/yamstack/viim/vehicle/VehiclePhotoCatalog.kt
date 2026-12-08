package com.yamstack.viim.vehicle

import androidx.annotation.DrawableRes
import com.yamstack.viim.R
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.profile.UserProfile
import java.net.URI
import java.text.Normalizer
import java.util.Locale

/** Portage de `VehiclePhotoCatalog.swift` : photographies réelles Wikimedia Commons, attribution et licence obligatoires. */
data class VehiclePhotoResolution(val assetName: String, @DrawableRes val drawable: Int, val canonicalName: String, val attribution: VehiclePhotoAttribution)

/** Seule la photographie d'un véhicule réel est admise : aucune image générée ou complétée par IA. */
enum class VehiclePhotoCreationMethod { PHOTOGRAPH }

enum class VehiclePhotoLicense(val displayName: String, val url: String) {
    CC_BY_40("CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/"),
    CC_BY_SA_40("CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/"),
    CC_BY_SA_30_DE("CC BY-SA 3.0 DE", "https://creativecommons.org/licenses/by-sa/3.0/de/"),
    CC0("CC0 1.0", "https://creativecommons.org/publicdomain/zero/1.0/"),
    PUBLIC_DOMAIN("Domaine public", "https://commons.wikimedia.org/wiki/Commons:Copyright_tags#Public_domain")
}

data class VehiclePhotoAttribution(
    val assetName: String, val author: String, val sourceURL: String, val license: VehiclePhotoLicense,
    /** SHA-1 de la révision source Wikimedia contrôlée ; l'image embarquée en est une copie redimensionnée. */
    val sourceRevisionSHA1: String, val verifiedAtMs: Long, val modifications: String, val creationMethod: VehiclePhotoCreationMethod
) {
    fun isEligibleForDisplay(nowMs: Long = System.currentTimeMillis()): Boolean {
        val uri = runCatching { URI(sourceURL) }.getOrNull() ?: return false
        return assetName.isNotEmpty() && author.isNotBlank() && uri.scheme?.lowercase() == "https" &&
            uri.host?.lowercase() == "commons.wikimedia.org" && (uri.rawPath ?: "").startsWith("/wiki/File:") &&
            license.url.startsWith("https://") && sourceRevisionSHA1.length == 40 && sourceRevisionSHA1.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } &&
            verifiedAtMs <= nowMs && modifications.isNotBlank() && creationMethod == VehiclePhotoCreationMethod.PHOTOGRAPH
    }
}

object VehiclePhotoCatalog {
    private const val VERIFIED_AT_MS = 1_788_408_000_000L
    private const val MODIFICATIONS = "Resized to maximum 1200 px; no generative modification."

    private class Entry(val vehicleType: VehicleType, val brandKeys: List<String>, val modelKeys: List<String>, val assetName: String,
                        @DrawableRes val drawable: Int, val canonicalName: String, val yearRange: IntRange?, val attribution: VehiclePhotoAttribution) {
        fun matchesYear(year: Int?) = yearRange == null || (year != null && year in yearRange)
        fun matches(brand: String, model: String, combined: String): Boolean {
            val brandMatches = brand.isEmpty() || brand in brandKeys
            val modelMatches = model in modelKeys || brandKeys.any { b -> modelKeys.any { m -> combined == b + m || model == b + m } }
            return brandMatches && modelMatches
        }
    }

    private fun photo(type: VehicleType, brands: List<String>, models: List<String>, asset: String, @DrawableRes drawable: Int, canonical: String,
                      author: String, source: String, license: VehiclePhotoLicense, sha1: String, yearRange: IntRange? = null) =
        Entry(type, brands, models, asset, drawable, canonical, yearRange,
            VehiclePhotoAttribution(asset, author, source, license, sha1, VERIFIED_AT_MS, MODIFICATIONS, VehiclePhotoCreationMethod.PHOTOGRAPH))

    // L'E170 (2014-2019) précède la Corolla Altis sans borne : pour ces millésimes cette photo prime.
    private val entries = listOf(
        photo(VehicleType.VOITURE, listOf("toyota"), listOf("prado", "landcruiserprado"), "VehiclePhotoToyotaPrado", R.drawable.vehicle_photo_toyota_prado, "Toyota Land Cruiser Prado", "Self-Proclaimed-Car-Enthusiast", "https://commons.wikimedia.org/wiki/File:2013-2017_Toyota_Land_Cruiser_Prado_(front).jpg", VehiclePhotoLicense.CC_BY_SA_40, "bc05eb5dabfa5e2510b0b072311d4591f7b52bda"),
        photo(VehicleType.VOITURE, listOf("toyota"), listOf("landcruiser70"), "VehiclePhotoToyotaLandCruiser", R.drawable.vehicle_photo_toyota_land_cruiser, "Toyota Land Cruiser 70", "TTTNIS", "https://commons.wikimedia.org/wiki/File:2023_Toyota_Land_Cruiser_70_front_left.jpg", VehiclePhotoLicense.CC0, "ae0bfb7fd6b3b033bae0fc238f097687c355d5cb"),
        photo(VehicleType.VOITURE, listOf("toyota"), listOf("corolla", "corollal", "corollale", "corollaleeco", "corollas", "corollase", "corollaxle", "corollaxse", "corollagli", "corollaxli", "corollasedan"), "VehiclePhotoToyotaCorollaE170", R.drawable.vehicle_photo_toyota_corolla_e170, "Toyota Corolla (E170, 2014-2019)", "Kevauto", "https://commons.wikimedia.org/wiki/File:2015_Toyota_Corolla_LE_front_5.6.18.jpg", VehiclePhotoLicense.CC_BY_SA_40, "9f470c31a6c02198d4d61b2c7749a65f3586db75", 2014..2019),
        photo(VehicleType.VOITURE, listOf("toyota"), listOf("corolla", "corollaaltis", "altis"), "VehiclePhotoToyotaCorolla", R.drawable.vehicle_photo_toyota_corolla, "Toyota Corolla Altis", "Poramin", "https://commons.wikimedia.org/wiki/File:Toyota_Corolla_Altis_Front_27082022.jpg", VehiclePhotoLicense.CC_BY_SA_40, "179b674915813b1628d4851a15b31ce214077e8d"),
        photo(VehicleType.VOITURE, listOf("toyota"), listOf("hilux", "hiluxe"), "VehiclePhotoToyotaHilux", R.drawable.vehicle_photo_toyota_hilux, "Toyota Hilux E", "Ethan Llamas", "https://commons.wikimedia.org/wiki/File:2020_Toyota_Hilux_E_(front_left_side_view).jpg", VehiclePhotoLicense.CC_BY_SA_40, "f56e0cdf570e768817183670166710d6ef94b29a"),
        photo(VehicleType.VOITURE, listOf("toyota"), listOf("rav4"), "VehiclePhotoToyotaRAV4", R.drawable.vehicle_photo_toyota_rav4, "Toyota RAV4 (5e generation)", "Wh.0414.justin", "https://commons.wikimedia.org/wiki/File:Toyota_RAV4_(5th_Gen.)_front_look.jpg", VehiclePhotoLicense.CC_BY_SA_40, "1368557d6ae29286610ef0de997253ae4216af08"),
        photo(VehicleType.VOITURE, listOf("toyota"), listOf("yaris"), "VehiclePhotoToyotaYaris", R.drawable.vehicle_photo_toyota_yaris, "Toyota Yaris 2020-2024", "TTTNIS", "https://commons.wikimedia.org/wiki/File:2020-2024_Toyota_Yaris.jpg", VehiclePhotoLicense.CC0, "22568d1b34d87bb6f4917653faeae26ce457b7bf"),
        photo(VehicleType.VOITURE, listOf("toyota"), listOf("fortuner"), "VehiclePhotoToyotaFortuner", R.drawable.vehicle_photo_toyota_fortuner, "Toyota Fortuner 2018 (AN160)", "VulcanSphere", "https://commons.wikimedia.org/wiki/File:2018_Toyota_Fortuner_TRD_Sportivo_looking_from_front.jpg", VehiclePhotoLicense.CC_BY_40, "4721dbd316a58211779afccdd8a51c1644a96d1f", 2016..2026),
        photo(VehicleType.VOITURE, listOf("nissan"), listOf("xtrail"), "VehiclePhotoNissanXTrail", R.drawable.vehicle_photo_nissan_xtrail, "Nissan X-Trail T33", "Tokumeigakarinoaoshima", "https://commons.wikimedia.org/wiki/File:Nissan_X-TRAIL_G_2WD_%286AA-T33%29_front.jpg", VehiclePhotoLicense.CC0, "71a0f7b39285df4eda1c2d17a03fee517ba1d1cb", 2022..2026),
        photo(VehicleType.VOITURE, listOf("hyundai"), listOf("tucson"), "VehiclePhotoHyundaiTucson", R.drawable.vehicle_photo_hyundai_tucson, "Hyundai Tucson NX4", "Trop86", "https://commons.wikimedia.org/wiki/File:Hyundai_Tucson_%28NX4%29_091227.jpg", VehiclePhotoLicense.CC0, "3e47bcf9bb589190551b46120749f9b4fedcbc3e", 2021..2026),
        photo(VehicleType.VOITURE, listOf("kia"), listOf("sportage"), "VehiclePhotoKiaSportage", R.drawable.vehicle_photo_kia_sportage, "Kia Sportage NQ5", "Benespit", "https://commons.wikimedia.org/wiki/File:2023_Kia_Sportage_%28NQ5%29_in_White%2C_front_left.jpg", VehiclePhotoLicense.CC_BY_SA_40, "3c25e8eb66e4ad6c9b8a62eb62468ad94ad19b6e", 2022..2026),
        photo(VehicleType.VOITURE, listOf("renault"), listOf("duster"), "VehiclePhotoRenaultDuster", R.drawable.vehicle_photo_renault_duster, "Renault Duster", "Retired electrician", "https://commons.wikimedia.org/wiki/File:Moscow,_Renault_Duster_Aug_2025_01.jpg", VehiclePhotoLicense.CC0, "3c5ebaa64d8b2fa31b340c0e5cd59c26122cde06"),
        photo(VehicleType.VOITURE, listOf("kia"), listOf("picanto"), "VehiclePhotoKiaPicanto", R.drawable.vehicle_photo_kia_picanto, "Kia Picanto III", "M 93", "https://commons.wikimedia.org/wiki/File:Kia_Picanto_GT_Line_(III)_%E2%80%93_f_01062025.jpg", VehiclePhotoLicense.CC_BY_SA_30_DE, "3bd5924e1b16187cfdce45536c79f46995f8215a"),
        photo(VehicleType.VOITURE, listOf("nissan"), listOf("navara"), "VehiclePhotoNissanNavara", R.drawable.vehicle_photo_nissan_navara, "Nissan Navara 2025", "Captainmorlypogi1959", "https://commons.wikimedia.org/wiki/File:Nissan_Navara_4x2_VE_2025_(3).jpg", VehiclePhotoLicense.CC_BY_SA_40, "069c0d7fc63c1a5aebd6056b1024d071554cbf9f"),
        photo(VehicleType.MOTO, listOf("yamaha"), listOf("crypton", "t110c"), "VehiclePhotoYamahaCrypton", R.drawable.vehicle_photo_yamaha_crypton, "Yamaha Crypton", "Thigre", "https://commons.wikimedia.org/wiki/File:Crypton.jpg", VehiclePhotoLicense.CC_BY_SA_40, "342d89697a5c646da958bbc1f9c530cdfb14bb45"),
        photo(VehicleType.MOTO, listOf("yamaha"), listOf("ybr125"), "VehiclePhotoYamahaYBR", R.drawable.vehicle_photo_yamaha_ybr, "Yamaha YBR 125", "Kyrylo Danylchenko", "https://commons.wikimedia.org/wiki/File:Yamaha_YBR-125_Kiev1.JPG", VehiclePhotoLicense.PUBLIC_DOMAIN, "f4d12aa7747d740a730f02e88f599fc502ddb657"),
        photo(VehicleType.MOTO, listOf("yamaha"), listOf("xtz125"), "VehiclePhotoYamahaXTZ125", R.drawable.vehicle_photo_yamaha_xtz125, "Yamaha XTZ 125", "Borowskki", "https://commons.wikimedia.org/wiki/File:Yamaha_XTZ_125_Brazil.jpg", VehiclePhotoLicense.PUBLIC_DOMAIN, "e6c1cab8e35864d29a0d180e80efd6db34197dd7"),
        photo(VehicleType.MOTO, listOf("yamaha"), listOf("fzs", "fzs150"), "VehiclePhotoYamahaFZS", R.drawable.vehicle_photo_yamaha_fzs, "Yamaha FZ-S", "Rosinisubramani", "https://commons.wikimedia.org/wiki/File:Fz_bike.jpg", VehiclePhotoLicense.CC_BY_SA_40, "80cd6d19c258d5fbfb0406c8b26bfa2de0541fb7"),
        photo(VehicleType.MOTO, listOf("bajaj"), listOf("boxerbm150", "bm150"), "VehiclePhotoBajajBoxer", R.drawable.vehicle_photo_bajaj_boxer, "Bajaj Boxer BM 150", "Axxter99", "https://commons.wikimedia.org/wiki/File:Bajaj_Boxer_BM_150.jpg", VehiclePhotoLicense.CC_BY_SA_40, "dc63ad7ca23684c4972fcc547403500b4ac30778"),
        photo(VehicleType.MOTO, listOf("bajaj"), listOf("pulsar150"), "VehiclePhotoBajajPulsar150", R.drawable.vehicle_photo_bajaj_pulsar150, "Bajaj Pulsar 150", "CAPTAIN RAJU", "https://commons.wikimedia.org/wiki/File:Bajaj_Pulsar_150_motorcycle_with_a_cat_sitting_on_the_seat_in_2025.02.jpg", VehiclePhotoLicense.CC0, "857674cba0de4e7347816f1490651486053cb89f"),
        photo(VehicleType.MOTO, listOf("tvs"), listOf("apachertr200", "rtr200"), "VehiclePhotoTVSApache", R.drawable.vehicle_photo_tvs_apache, "TVS Apache RTR 200 4V", "OffPoynt", "https://commons.wikimedia.org/wiki/File:TVS_Apache_RTR_200_4V_Front-Right_Profile.jpg", VehiclePhotoLicense.CC_BY_SA_40, "62dbf9941650902629208910a5fca5335a5732ab"),
        photo(VehicleType.MOTO, listOf("honda"), listOf("cg125"), "VehiclePhotoHondaCG125", R.drawable.vehicle_photo_honda_cg125, "Honda CG125", "SEDJRO SETONDJI", "https://commons.wikimedia.org/wiki/File:Honda_CG125.jpg", VehiclePhotoLicense.CC_BY_SA_40, "f9e9d9cf1787a69025bfbab5812c001369d76472"),
        photo(VehicleType.MOTO, listOf("honda"), listOf("cb125", "cb125f"), "VehiclePhotoHondaCB125F", R.drawable.vehicle_photo_honda_cb125f, "Honda CB125F", "Hasan HH", "https://commons.wikimedia.org/wiki/File:CB_125_F_in_Pakistan.jpg", VehiclePhotoLicense.CC_BY_SA_40, "13bb77d16dcc72454862c9bb77b9f77fd235723d"),
        photo(VehicleType.MOTO, listOf("honda"), listOf("wave110"), "VehiclePhotoHondaWave110", R.drawable.vehicle_photo_honda_wave110, "Honda Wave 110 Special Edition 2026", "Chanokchon", "https://commons.wikimedia.org/wiki/File:2026_Honda_Wave_110_Special_Edition_(Alloy_Type).jpg", VehiclePhotoLicense.CC_BY_SA_40, "dad5561136623982ec722eaf1457626c639be6a3", 2026..2026),
        photo(VehicleType.MOTO, listOf("suzuki"), listOf("gn125"), "VehiclePhotoSuzukiGN125", R.drawable.vehicle_photo_suzuki_gn125, "Suzuki GN 125", "Addvisor", "https://commons.wikimedia.org/wiki/File:Suzuki_GN_125_DSCF0735.JPG", VehiclePhotoLicense.CC_BY_SA_40, "fc8d5a3745392ad267da7972ce031c6d38743efb"),
        photo(VehicleType.MOTO, listOf("suzuki"), listOf("gixxer155"), "VehiclePhotoSuzukiGixxer155", R.drawable.vehicle_photo_suzuki_gixxer155, "Suzuki Gixxer 155", "NahidHossain", "https://commons.wikimedia.org/wiki/File:Suzuki_Gixxer_155cc_DD_black_edition.jpg", VehiclePhotoLicense.CC_BY_SA_40, "81b0a79a2eeaf34851190949409c4566fa040872")
    )

    fun resolve(profile: UserProfile?): VehiclePhotoResolution? =
        profile?.let { resolve(it.vehicle, it.vehicleBrand, it.vehicleModel, it.vehicleYear) }

    fun resolve(vehicleType: VehicleType, brand: String, model: String, year: String? = null): VehiclePhotoResolution? {
        val b = normalize(brand); val m = normalize(model); val combined = b + m
        if (combined.isEmpty()) return null
        val y = year?.trim()?.toIntOrNull()
        return entries.firstOrNull { it.vehicleType == vehicleType && it.attribution.isEligibleForDisplay() && it.matchesYear(y) && it.matches(b, m, combined) }
            ?.let { VehiclePhotoResolution(it.assetName, it.drawable, it.canonicalName, it.attribution) }
    }

    fun catalogedAssetNames(): Set<String> = entries.filter { it.attribution.isEligibleForDisplay() }.map { it.assetName }.toSet()
    fun catalogedAttributions(): List<VehiclePhotoAttribution> = entries.map { it.attribution }.filter { it.isEligibleForDisplay() }

    internal fun normalize(v: String) = Normalizer.normalize(v, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        .lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
}
