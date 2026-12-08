package com.yamstack.viim.vehicle

import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.core.VehicleType.*
import org.junit.Assert.*
import org.junit.Test

/** Portage de VehiclePhotoCatalogTests.swift. */
class VehiclePhotoCatalogTest {
    private fun asset(t: VehicleType, b: String, m: String, y: String? = null) = VehiclePhotoCatalog.resolve(t, b, m, y)?.assetName

    @Test fun toyotaCarModelsResolveToExactAssets() {
        mapOf(("Toyota" to "Corolla") to "VehiclePhotoToyotaCorolla", ("Toyota" to "Corolla Altis") to "VehiclePhotoToyotaCorolla",
            ("Toyota" to "Hilux E") to "VehiclePhotoToyotaHilux", ("Toyota" to "RAV 4") to "VehiclePhotoToyotaRAV4", ("Toyota" to "Yaris") to "VehiclePhotoToyotaYaris",
            ("Renault" to "Duster") to "VehiclePhotoRenaultDuster", ("Kia" to "Picanto") to "VehiclePhotoKiaPicanto", ("Nissan" to "Navara") to "VehiclePhotoNissanNavara",
            ("Toyota" to "Land Cruiser Prado") to "VehiclePhotoToyotaPrado", ("Toyota" to "Land Cruiser 70") to "VehiclePhotoToyotaLandCruiser")
            .forEach { (k, v) -> assertEquals(v, asset(VOITURE, k.first, k.second)) }
    }

    @Test fun motoModelsResolveToExactAssets() {
        mapOf(("Yamaha" to "Crypton") to "VehiclePhotoYamahaCrypton", ("Yamaha" to "YBR 125") to "VehiclePhotoYamahaYBR", ("Yamaha" to "XTZ 125") to "VehiclePhotoYamahaXTZ125",
            ("Yamaha" to "FZ-S 150") to "VehiclePhotoYamahaFZS", ("Honda" to "CB125F") to "VehiclePhotoHondaCB125F", ("Bajaj" to "Boxer BM 150") to "VehiclePhotoBajajBoxer",
            ("TVS" to "Apache RTR 200") to "VehiclePhotoTVSApache", ("Honda" to "CG 125") to "VehiclePhotoHondaCG125", ("Suzuki" to "GN 125") to "VehiclePhotoSuzukiGN125",
            ("Suzuki" to "Gixxer 155") to "VehiclePhotoSuzukiGixxer155", ("Bajaj" to "Pulsar 150") to "VehiclePhotoBajajPulsar150")
            .forEach { (k, v) -> assertEquals(v, asset(MOTO, k.first, k.second)) }
        assertEquals("VehiclePhotoHondaWave110", asset(MOTO, "Honda", "Wave 110", "2026"))
    }

    @Test fun recentCarGenerationsResolveOnlyInsideTheirVerifiedYearRange() {
        listOf(Triple("Toyota", "Fortuner", "2018") to "VehiclePhotoToyotaFortuner", Triple("Nissan", "X-Trail", "2024") to "VehiclePhotoNissanXTrail",
            Triple("Hyundai", "Tucson", "2025") to "VehiclePhotoHyundaiTucson", Triple("Kia", "Sportage", "2023") to "VehiclePhotoKiaSportage").forEach { (c, a) ->
            assertEquals(a, asset(VOITURE, c.first, c.second, c.third))
            assertNull("Une photo de génération ne doit pas être affichée sans année.", asset(VOITURE, c.first, c.second))
        }
        assertNull(asset(VOITURE, "Toyota", "Fortuner", "2015")); assertNull(asset(VOITURE, "Nissan", "X-Trail", "2021"))
        assertNull(asset(VOITURE, "Hyundai", "Tucson", "2020")); assertNull(asset(VOITURE, "Kia", "Sportage", "2021"))
    }

    @Test fun toyotaCorollaResolvesToItsGenerationByYear() {
        assertEquals("VehiclePhotoToyotaCorollaE170", asset(VOITURE, "Toyota", "Corolla Le", "2015"))
        listOf("2014", "2017", "2019").forEach { assertEquals("VehiclePhotoToyotaCorollaE170", asset(VOITURE, "Toyota", "Corolla", it)) }
        assertEquals("VehiclePhotoToyotaCorolla", asset(VOITURE, "Toyota", "Corolla", "2022"))
        assertEquals("VehiclePhotoToyotaCorolla", asset(VOITURE, "Toyota", "Corolla"))
    }

    @Test fun matchingHandlesBrandAndModelTypedTogether() {
        assertEquals("VehiclePhotoToyotaCorolla", asset(VOITURE, "", "Toyota Corolla"))
        assertEquals("VehiclePhotoYamahaCrypton", asset(MOTO, "", "Yamaha Crypton"))
    }

    @Test fun unknownOrWrongTypeDoesNotReturnMisleadingPhoto() {
        listOf(Triple(VOITURE, "Yamaha", "YBR 125"), Triple(MOTO, "Toyota", "Hilux"), Triple(VOITURE, "Mercedes", "Classe C"), Triple(VELO, "Trek", "Marlin"),
            Triple(VOITURE, "Toyota", "RAV4 Prime"), Triple(MOTO, "Bajaj", "Boxer BM 100"), Triple(VOITURE, "Dacia", "Duster"), Triple(VOITURE, "Nissan", "Frontier"),
            Triple(VOITURE, "Kia", "Morning"), Triple(VOITURE, "Toyota", "Vitz")).forEach { assertNull(it.toString(), asset(it.first, it.second, it.third)) }
    }

    @Test fun trimSpecificPhotosNeverMatchAnAmbiguousSiblingModel() {
        listOf(Triple(VOITURE, "Toyota", "Land Cruiser"), Triple(VOITURE, "Toyota", "Hilux GR"), Triple(VOITURE, "Toyota", "Yaris Sedan"), Triple(MOTO, "Yamaha", "YBR"),
            Triple(MOTO, "Yamaha", "FZ 150"), Triple(MOTO, "Bajaj", "Boxer"), Triple(MOTO, "TVS", "Apache"), Triple(MOTO, "Honda", "CG"), Triple(MOTO, "Honda", "Wave 110"),
            Triple(MOTO, "Yamaha", "XTZ"), Triple(MOTO, "Suzuki", "Gixxer"), Triple(MOTO, "Bajaj", "Pulsar")).forEach { assertNull(it.toString(), asset(it.first, it.second, it.third)) }
        assertNull(asset(MOTO, "Honda", "Wave 110", "2025"))
    }

    @Test fun everyDisplayablePhotoHasCompleteAuditableAttributionAndBundledDrawable() {
        val assets = VehiclePhotoCatalog.catalogedAssetNames(); val attributions = VehiclePhotoCatalog.catalogedAttributions()
        assertEquals(26, assets.size)
        assertEquals(assets, attributions.map { it.assetName }.toSet())
        assertEquals(attributions.size, attributions.map { it.sourceRevisionSHA1 }.toSet().size)
        attributions.forEach { a ->
            assertTrue(a.assetName, a.isEligibleForDisplay())
            assertTrue(a.sourceURL.startsWith("https://commons.wikimedia.org/wiki/File:"))
            assertEquals(40, a.sourceRevisionSHA1.length)
            assertTrue(a.author.isNotBlank() && a.modifications.isNotBlank())
        }
    }

    @Test fun resolvedPhotoCarriesItsSourceAndLicenseIntoTheUI() {
        val r = VehiclePhotoCatalog.resolve(MOTO, "Bajaj", "Boxer BM 150")!!
        assertEquals(r.assetName, r.attribution.assetName)
        assertEquals("Axxter99", r.attribution.author)
        assertEquals("CC BY-SA 4.0", r.attribution.license.displayName)
        assertEquals("https://commons.wikimedia.org/wiki/File:Bajaj_Boxer_BM_150.jpg", r.attribution.sourceURL)
        assertNotEquals(0, r.drawable)
    }

    @Test fun guaranteedCoverageAndKnownGaps() {
        listOf(Triple(VOITURE, "Toyota", "Land Cruiser Prado") to null, Triple(VOITURE, "Toyota", "Land Cruiser 70") to null, Triple(VOITURE, "Toyota", "Corolla") to null,
            Triple(VOITURE, "Toyota", "Corolla Altis") to null, Triple(VOITURE, "Toyota", "Corolla Le") to "2015", Triple(VOITURE, "Toyota", "Corolla") to "2016",
            Triple(VOITURE, "Toyota", "Hilux") to null, Triple(VOITURE, "Toyota", "RAV4") to null, Triple(VOITURE, "Toyota", "Yaris") to null,
            Triple(VOITURE, "Toyota", "Fortuner") to "2019", Triple(VOITURE, "Nissan", "X-Trail") to "2023", Triple(VOITURE, "Nissan", "Navara") to null,
            Triple(VOITURE, "Hyundai", "Tucson") to "2022", Triple(VOITURE, "Kia", "Sportage") to "2023", Triple(VOITURE, "Kia", "Picanto") to null,
            Triple(VOITURE, "Renault", "Duster") to null, Triple(MOTO, "Yamaha", "Crypton") to null, Triple(MOTO, "Yamaha", "YBR 125") to null,
            Triple(MOTO, "Yamaha", "XTZ 125") to null, Triple(MOTO, "Yamaha", "FZ-S") to null, Triple(MOTO, "Bajaj", "Boxer BM 150") to null,
            Triple(MOTO, "Bajaj", "Pulsar 150") to null, Triple(MOTO, "TVS", "Apache RTR 200") to null, Triple(MOTO, "Honda", "CG 125") to null,
            Triple(MOTO, "Honda", "CB125F") to null, Triple(MOTO, "Honda", "Wave 110") to "2026", Triple(MOTO, "Suzuki", "GN 125") to null,
            Triple(MOTO, "Suzuki", "Gixxer 155") to null).forEach { (v, y) ->
            val r = VehiclePhotoCatalog.resolve(v.first, v.second, v.third, y)
            assertNotNull("Couverture perdue pour $v", r); assertTrue(r!!.attribution.isEligibleForDisplay())
        }
        listOf(Triple(VOITURE, "Toyota", "Land Cruiser"), Triple(VOITURE, "Toyota", "Land Cruiser 200"), Triple(VOITURE, "Toyota", "Land Cruiser 100"),
            Triple(MOTO, "Yamaha", "FZ 150"), Triple(VOITURE, "Mercedes", "Classe C"), Triple(VOITURE, "Peugeot", "206"))
            .forEach { assertNull(it.toString(), asset(it.first, it.second, it.third)) }
    }
}
