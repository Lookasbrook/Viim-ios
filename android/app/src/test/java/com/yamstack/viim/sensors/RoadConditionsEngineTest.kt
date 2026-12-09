package com.yamstack.viim.sensors

import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.network.WeatherClient
import com.yamstack.viim.network.WeatherSnapshot
import com.yamstack.viim.ui.prevention.PreventionRegion
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.ZoneOffset
import java.time.ZonedDateTime

class RoadConditionsEngineTest {

    private fun loadPack(): RoadConditionsPack {
        val candidates = listOf(
            File("shared-data/viim-road-conditions-v1.json"),
            File("../shared-data/viim-road-conditions-v1.json"),
            File("../../shared-data/viim-road-conditions-v1.json"),
            File("/Users/lookasbrook/05_Dev/apps/Viim-android-rewrite/shared-data/viim-road-conditions-v1.json")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("viim-road-conditions-v1.json introuvable depuis ${File(".").absolutePath}")
        return RoadConditionsPack.fromJsonString(file.readText(Charsets.UTF_8))
    }

    private fun snapshot(
        tempC: Double = 25.0,
        feelsLikeC: Double = tempC,
        precipMmH: Double = 0.0,
        precipProb1h: Int = 0,
        snowCmH: Double = 0.0,
        thunder: Boolean = false,
        visibilityM: Double = 10_000.0,
        dustUgM3: Double? = null,
        windKmh: Double = 10.0,
        gustKmh: Double = 15.0,
        isDaylight: Boolean = true
    ) = WeatherSnapshot(
        observedAtMs = 1_790_000_000_000L,
        tempC = tempC,
        feelsLikeC = feelsLikeC,
        precipMmH = precipMmH,
        precipProb1h = precipProb1h,
        snowCmH = snowCmH,
        thunder = thunder,
        visibilityM = visibilityM,
        dustUgM3 = dustUgM3,
        windKmh = windKmh,
        gustKmh = gustKmh,
        isDaylight = isDaylight,
        weatherCode = 0
    )

    private fun ms(year: Int, month: Int, day: Int, hour: Int): Long =
        ZonedDateTime.of(year, month, day, hour, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun burkinaJanuaryHarmattanMotoSelectsHarmattanRuleWithoutRain() {
        val engine = RoadConditionsEngine(loadPack())
        val snap = snapshot(tempC = 28.0, visibilityM = 700.0, dustUgM3 = 210.0)
        val eval = engine.evaluate(snap, VehicleType.MOTO, PreventionRegion.BURKINA, ms(2026, 1, 15, 11))

        assertFalse(eval.isOfflineFallback)
        assertEquals("harmattan_dust_bf", eval.primary.id)
        assertEquals("high", eval.primary.severity)
        assertTrue(eval.primary.advice.contains("visière", ignoreCase = true))
        assertFalse(eval.primary.advice.contains("pluie", ignoreCase = true))
        assertNull(eval.secondary)
    }

    @Test
    fun burkinaAugustNoRainReturnsClearConditionsWithoutRainAdvice() {
        val engine = RoadConditionsEngine(loadPack())
        val snap = snapshot(tempC = 31.0, precipMmH = 0.0, precipProb1h = 15, visibilityM = 10_000.0)
        val eval = engine.evaluate(snap, VehicleType.MOTO, PreventionRegion.BURKINA, ms(2026, 8, 12, 14))

        assertFalse(eval.isOfflineFallback)
        assertEquals("clear", eval.primary.id)
        assertEquals("clear", eval.primary.severity)
        assertFalse(eval.primary.advice.contains("pluie", ignoreCase = true))
    }

    @Test
    fun canadaApril12DegreesSunnyReturnsClearWithoutWinterAdvice() {
        val engine = RoadConditionsEngine(loadPack())
        val snap = snapshot(tempC = 12.0, feelsLikeC = 11.0, precipMmH = 0.0, snowCmH = 0.0, isDaylight = true)
        val eval = engine.evaluate(snap, VehicleType.VOITURE, PreventionRegion.CANADA, ms(2026, 4, 18, 13))

        assertFalse(eval.isOfflineFallback)
        assertEquals("clear", eval.primary.id)
        assertFalse(eval.primary.title.contains("hiver", ignoreCase = true))
        assertFalse(eval.primary.advice.contains("neige", ignoreCase = true))
    }

    @Test
    fun canadaMinus2LightRainTriggersCriticalFreezingRainAlert() {
        val engine = RoadConditionsEngine(loadPack())
        val snap = snapshot(tempC = -2.0, feelsLikeC = -7.0, precipMmH = 0.8)
        val eval = engine.evaluate(snap, VehicleType.VOITURE, PreventionRegion.CANADA, ms(2026, 12, 20, 9))

        assertFalse(eval.isOfflineFallback)
        assertEquals("freezing_rain_ice", eval.primary.id)
        assertEquals("critical", eval.primary.severity)
        assertTrue(eval.primary.isHighOrCritical)
        assertTrue(eval.primary.title.contains("Verglas", ignoreCase = true))
    }

    @Test
    fun offlineFallbackUsesSeasonalCopyWithoutClaimingCurrentRain() {
        val engine = RoadConditionsEngine(loadPack())

        val bfRainy = engine.evaluate(null, VehicleType.MOTO, PreventionRegion.BURKINA, ms(2026, 8, 10, 14), ZoneOffset.UTC)
        assertTrue(bfRainy.isOfflineFallback)
        assertEquals("BF_RAINY", bfRainy.primary.id)
        assertTrue(bfRainy.primary.advice.contains("en cas d'averse"))
        assertFalse(bfRainy.primary.advice.contains("pluie actuelle", ignoreCase = true))

        val caWinter = engine.evaluate(null, VehicleType.VOITURE, PreventionRegion.CANADA, ms(2026, 1, 10, 14), ZoneOffset.UTC)
        assertTrue(caWinter.isOfflineFallback)
        assertEquals("CA_WINTER", caWinter.primary.id)

        // Arrondi de confidentialité à 0.05°
        assertEquals(12.35, WeatherClient.roundCoord(12.3714), 1e-6)
        assertEquals(-1.50, WeatherClient.roundCoord(-1.5197), 1e-6)
    }
}
