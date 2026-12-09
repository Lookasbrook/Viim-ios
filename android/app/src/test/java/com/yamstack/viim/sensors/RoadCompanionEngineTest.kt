package com.yamstack.viim.sensors

import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.ui.prevention.PreventionRegion
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.ZoneOffset
import java.time.ZonedDateTime

class RoadCompanionEngineTest {

    private fun loadPack(): RoadSafetyPack {
        val candidates = listOf(
            File("shared-data/viim-prevention-pack-v1.json"),
            File("../shared-data/viim-prevention-pack-v1.json"),
            File("../../shared-data/viim-prevention-pack-v1.json"),
            File("/Users/lookasbrook/05_Dev/apps/Viim-android-rewrite/shared-data/viim-prevention-pack-v1.json")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("viim-prevention-pack-v1.json introuvable depuis ${File(".").absolutePath}")
        return RoadSafetyPack.fromJsonString(file.readText(Charsets.UTF_8))
    }

    /** Décalage en degrés latitude pour `meters` au nord/sud (1 deg lat ~ 110_540 m). */
    private fun latAtMetersSouth(targetLat: Double, metersSouth: Double): Double =
        targetLat - (metersSouth / 110_540.0)

    private fun sample(
        lat: Double,
        lon: Double,
        speedKmh: Double,
        accuracyM: Float = 10f,
        tsMs: Long
    ) = LocationSample(tsMs, lat, lon, speedKmh, accuracyM, 1f)

    @Test
    fun packLoads40CuratedZonesWithHonestyRulesAndRankVisibility() {
        val pack = loadPack()
        assertEquals("viim-prevention-pack-v1", pack.schemaVersion)
        assertFalse(pack.honestyRules.isRealtime)
        assertEquals(40, pack.zones.size)
        assertEquals(18, pack.zones.count { it.country == "BF" })
        assertEquals(22, pack.zones.count { it.country == "CA" })

        val jeunesse = pack.zones.first { it.id == "bf_ouaga_jeunesse" }
        assertFalse(jeunesse.shouldShowRank)
        assertEquals("a_verifier", jeunesse.sourceStatus)

        val mtl = pack.zones.first { it.id == "ca_mtl_cluster_1" }
        assertTrue(mtl.isOfficialAggregated)
        assertNotEquals(jeunesse.motoTip, jeunesse.carTip)
        assertNotEquals(jeunesse.voiceCueMoto, jeunesse.voiceCueCar)
    }

    @Test
    fun approachTriggersOnlyWhenClosingAndWithinHeadingAndSpeedGuards() {
        val pack = loadPack()
        val z = pack.zones.first { it.id == "bf_ouaga_jeunesse" } // radius = 280m -> trigger <= 380m at 36 km/h
        val spoken = mutableListOf<String>()
        val engine = RoadCompanionEngine(pack, voiceSpeaker = { spoken += it })
        engine.setVoiceGuidanceEnabled(true)

        val t0 = 1_790_000_000_000L
        // 1) Éloignement vers le sud : 320m -> 350m (receding) : aucune alerte
        engine.evaluate(sample(latAtMetersSouth(z.latitude, 320.0), z.longitude, 36.0, tsMs = t0), VehicleType.MOTO, t0)
        engine.evaluate(sample(latAtMetersSouth(z.latitude, 350.0), z.longitude, 36.0, tsMs = t0 + 3_000), VehicleType.MOTO, t0 + 3_000)
        assertNull(engine.activeApproachAlert.value)
        assertTrue(spoken.isEmpty())

        // 2) Rapprochement vers le nord : 350m -> 310m : déclenche alerte + cue moto
        engine.evaluate(sample(latAtMetersSouth(z.latitude, 310.0), z.longitude, 36.0, tsMs = t0 + 6_000), VehicleType.MOTO, t0 + 6_000)
        val alert = engine.activeApproachAlert.value
        assertNotNull(alert)
        assertEquals(z.id, alert!!.zoneId)
        assertEquals(z.motoTip, alert.tip)
        assertEquals(listOf(z.voiceCueMoto), spoken)

        // Expiration automatique après 20 s
        engine.evaluate(sample(latAtMetersSouth(z.latitude, 290.0), z.longitude, 36.0, tsMs = t0 + 27_000), VehicleType.MOTO, t0 + 27_000)
        assertNull(engine.activeApproachAlert.value)
    }

    @Test
    fun speedAdaptiveLookaheadAndStrictHalfRadiusAccuracyGuard() {
        val pack = loadPack()
        val z = pack.zones.first { it.id == "bf_ouaga_jeunesse" } // radius = 280m, half = 140m
        val t0 = 1_790_000_000_000L

        // Précision > radius / 2 (141m > 140m) -> refus strict (fail-closed)
        val engineBadAcc = RoadCompanionEngine(pack)
        engineBadAcc.evaluate(sample(latAtMetersSouth(z.latitude, 300.0), z.longitude, 36.0, accuracyM = 141f, tsMs = t0), VehicleType.VOITURE, t0)
        engineBadAcc.evaluate(sample(latAtMetersSouth(z.latitude, 270.0), z.longitude, 36.0, accuracyM = 141f, tsMs = t0 + 3_000), VehicleType.VOITURE, t0 + 3_000)
        assertNull(engineBadAcc.activeApproachAlert.value)

        // À 420 m : à 36 km/h (max(380, 150)=380m) ne déclenche pas ; à 108 km/h (30*15=450m) déclenche
        val engineSlow = RoadCompanionEngine(pack)
        engineSlow.evaluate(sample(latAtMetersSouth(z.latitude, 440.0), z.longitude, 36.0, accuracyM = 10f, tsMs = t0), VehicleType.VOITURE, t0)
        engineSlow.evaluate(sample(latAtMetersSouth(z.latitude, 420.0), z.longitude, 36.0, accuracyM = 10f, tsMs = t0 + 2_000), VehicleType.VOITURE, t0 + 2_000)
        assertNull(engineSlow.activeApproachAlert.value)

        val engineFast = RoadCompanionEngine(pack)
        engineFast.evaluate(sample(latAtMetersSouth(z.latitude, 440.0), z.longitude, 108.0, accuracyM = 10f, tsMs = t0), VehicleType.VOITURE, t0)
        engineFast.evaluate(sample(latAtMetersSouth(z.latitude, 420.0), z.longitude, 108.0, accuracyM = 10f, tsMs = t0 + 1_000), VehicleType.VOITURE, t0 + 1_000)
        val fastAlert = engineFast.activeApproachAlert.value
        assertNotNull(fastAlert)
        assertEquals(z.carTip, fastAlert!!.tip)
    }

    @Test
    fun voiceBudgetEnforces90sSpacing6PerHourAnd1200sZoneCooldown() {
        val basePack = loadPack()
        // Construire 8 zones bien séparées au Burkina pour tester le plafond horaire (6/h) & 90s spacing
        val syntheticZones = (0 until 8).map { idx ->
            basePack.zones.first { it.country == "BF" }.copy(
                id = "bf_test_$idx",
                title = "Zone $idx",
                latitude = 12.0 + idx * 0.1,
                longitude = -1.5,
                radiusMeters = 280.0
            )
        }
        val pack = basePack.copy(zones = syntheticZones)
        val spoken = mutableListOf<String>()
        val engine = RoadCompanionEngine(pack, voiceSpeaker = { spoken += it })
        engine.setVoiceGuidanceEnabled(true)

        var t = 1_790_000_000_000L

        // Déclenchement zone 0 à t
        engine.evaluate(sample(latAtMetersSouth(12.0, 200.0), -1.5, 40.0, tsMs = t), VehicleType.MOTO, t)
        engine.evaluate(sample(latAtMetersSouth(12.0, 150.0), -1.5, 40.0, tsMs = t + 3_000), VehicleType.MOTO, t + 3_000)
        assertEquals(1, spoken.size)

        // Zone 1 seulement 30 s plus tard (< 90 s) : alerte visuelle permise, mais PAS de voix
        t += 30_000
        engine.evaluate(sample(latAtMetersSouth(12.1, 200.0), -1.5, 40.0, tsMs = t), VehicleType.MOTO, t)
        engine.evaluate(sample(latAtMetersSouth(12.1, 150.0), -1.5, 40.0, tsMs = t + 3_000), VehicleType.MOTO, t + 3_000)
        assertEquals("bf_test_1", engine.activeApproachAlert.value?.zoneId)
        assertEquals(1, spoken.size)

        // Zones 2..6 espacées de 100 s chacune -> 5 annonces supplémentaires (total = 6/h atteint)
        for (idx in 2..6) {
            t += 100_000
            val lat = 12.0 + idx * 0.1
            engine.evaluate(sample(latAtMetersSouth(lat, 200.0), -1.5, 40.0, tsMs = t), VehicleType.MOTO, t)
            engine.evaluate(sample(latAtMetersSouth(lat, 150.0), -1.5, 40.0, tsMs = t + 3_000), VehicleType.MOTO, t + 3_000)
        }
        assertEquals(6, spoken.size)

        // Zone 7 à +100 s dans la même heure : budget 6/h épuisé -> plus d'annonce vocale
        t += 100_000
        engine.evaluate(sample(latAtMetersSouth(12.7, 200.0), -1.5, 40.0, tsMs = t), VehicleType.MOTO, t)
        engine.evaluate(sample(latAtMetersSouth(12.7, 150.0), -1.5, 40.0, tsMs = t + 3_000), VehicleType.MOTO, t + 3_000)
        assertEquals(6, spoken.size)

        // Cooldown 1200 s sur zone 0 : avant 1200 s -> pas d'alerte ; après 1200 s -> alerte visuelle OK
        val beforeCooldown = 1_790_000_000_000L + 600_000L
        engine.dismissApproachAlert()
        engine.evaluate(sample(latAtMetersSouth(12.0, 200.0), -1.5, 40.0, tsMs = beforeCooldown), VehicleType.MOTO, beforeCooldown)
        engine.evaluate(sample(latAtMetersSouth(12.0, 150.0), -1.5, 40.0, tsMs = beforeCooldown + 3_000), VehicleType.MOTO, beforeCooldown + 3_000)
        assertNull(engine.activeApproachAlert.value)

        val afterCooldown = 1_790_000_000_000L + 1_300_000L
        engine.evaluate(sample(latAtMetersSouth(12.0, 200.0), -1.5, 40.0, tsMs = afterCooldown), VehicleType.MOTO, afterCooldown)
        engine.evaluate(sample(latAtMetersSouth(12.0, 150.0), -1.5, 40.0, tsMs = afterCooldown + 3_000), VehicleType.MOTO, afterCooldown + 3_000)
        assertEquals("bf_test_0", engine.activeApproachAlert.value?.zoneId)
    }

    @Test
    fun contextBriefingsAdaptToClockCalendarRegionAndVehicleWithoutRealtimeClaims() {
        val pack = loadPack()
        val engine = RoadCompanionEngine(pack)
        val utc = ZoneOffset.UTC

        fun ms(year: Int, month: Int, day: Int, hour: Int): Long =
            ZonedDateTime.of(year, month, day, hour, 0, 0, 0, utc).toInstant().toEpochMilli()

        // Nuit (22h)
        val nightMoto = engine.buildContextBriefing(PreventionRegion.BURKINA, VehicleType.MOTO, ms(2026, 7, 10, 22), utc)
        val nightCar = engine.buildContextBriefing(PreventionRegion.BURKINA, VehicleType.VOITURE, ms(2026, 7, 10, 22), utc)
        assertEquals("night", nightMoto.key)
        assertFalse(nightMoto.isRealtime)
        assertNotEquals(nightMoto.advice, nightCar.advice)

        // Hiver Canada (janvier, midi)
        val winterCa = engine.buildContextBriefing(PreventionRegion.CANADA, VehicleType.VOITURE, ms(2026, 1, 15, 12), utc)
        assertEquals("winter_ca", winterCa.key)

        // Saison des pluies BF (août, midi)
        val rainyBf = engine.buildContextBriefing(PreventionRegion.BURKINA, VehicleType.MOTO, ms(2026, 8, 15, 12), utc)
        assertEquals("rainy_bf", rainyBf.key)

        // Harmattan BF (janvier, midi)
        val harmattanBf = engine.buildContextBriefing(PreventionRegion.BURKINA, VehicleType.MOTO, ms(2026, 1, 15, 12), utc)
        assertEquals("harmattan_bf", harmattanBf.key)

        // Heure de pointe (mai, 17h)
        val peak = engine.buildContextBriefing(PreventionRegion.CANADA, VehicleType.VOITURE, ms(2026, 5, 15, 17), utc)
        assertEquals("peak_hour", peak.key)

        // Standard (mai, 10h)
        val std = engine.buildContextBriefing(PreventionRegion.BURKINA, VehicleType.VOITURE, ms(2026, 5, 15, 10), utc)
        assertEquals("standard", std.key)
    }

    @Test
    fun zonesNearPositionFiltersStrictlyWithin50KmRadius() {
        val pack = loadPack()
        val engine = RoadCompanionEngine(pack)
        val nowMs = 1_790_000_000_000L

        // Québec City (46.8139, -71.2080) -> ONLY the 4 Québec City zones (0 Montréal, 0 Toronto)
        val qcZones = engine.zonesNearPosition(sample(46.8139, -71.2080, 0.0, tsMs = nowMs), VehicleType.VOITURE, nowMs = nowMs)
        assertEquals(4, qcZones.size)
        assertTrue(qcZones.all { it.zone.city == "Québec" && (it.distanceMeters ?: Double.MAX_VALUE) <= 50_000.0 })

        // Montréal (45.5017, -73.5673) -> ONLY the 10 Montréal zones
        val mtlZones = engine.zonesNearPosition(sample(45.5017, -73.5673, 0.0, tsMs = nowMs), VehicleType.VOITURE, nowMs = nowMs)
        assertEquals(10, mtlZones.size)
        assertTrue(mtlZones.all { it.zone.city == "Montréal" && (it.distanceMeters ?: Double.MAX_VALUE) <= 50_000.0 })

        // Bobo-Dioulasso (11.1771, -4.2979) -> ONLY the 2 Bobo zones (0 Ouagadougou)
        val boboZones = engine.zonesNearPosition(sample(11.1771, -4.2979, 0.0, tsMs = nowMs), VehicleType.MOTO, nowMs = nowMs)
        assertEquals(2, boboZones.size)
        assertTrue(boboZones.all { it.zone.city == "Bobo-Dioulasso" && (it.distanceMeters ?: Double.MAX_VALUE) <= 50_000.0 })

        // Sherbrooke (45.4042, -71.8929) -> empty within 50 km
        val sherbrookeZones = engine.zonesNearPosition(sample(45.4042, -71.8929, 0.0, tsMs = nowMs), VehicleType.VOITURE, nowMs = nowMs)
        assertTrue(sherbrookeZones.isEmpty())

        // Null sample -> empty
        assertTrue(engine.zonesNearPosition(null, VehicleType.MOTO, nowMs = nowMs).isEmpty())

        // evaluate() updates nearbyZones strictly within 50 km
        engine.evaluate(sample(46.8139, -71.2080, 0.0, tsMs = nowMs), VehicleType.VOITURE, nowMs)
        assertEquals(4, engine.nearbyZones.value.size)
        assertTrue(engine.nearbyZones.value.all { it.zone.city == "Québec" })
    }
}
