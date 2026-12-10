package com.yamstack.viim.trip

import com.yamstack.viim.core.QualityConfidence
import com.yamstack.viim.core.TripRole
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.data.room.TripFuelSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DrivingIndicatorsTests {
    private val now = 1_796_000_000_000L
    private val day = 86_400_000L

    private fun trip(
        daysAgo: Double, km: Double = 5.0, speed: Int? = 80, smooth: Int? = 80, liters: Double? = 0.2,
        role: TripRole = TripRole.CONDUCTEUR, vehicle: VehicleType = VehicleType.MOTO,
        confidence: QualityConfidence = QualityConfidence.RELIABLE, scoreVersion: String = "score-v3"
    ): StoredTrip {
        val end = now - (daysAgo * day).toLong()
        return StoredTrip("t$daysAgo$km$speed$role$vehicle$scoreVersion", end - 600_000, end, km, 600, 30.0, 50.0, vehicle, confidence, 100, 1.0,
            speed, speed, smooth, null, emptyList(), true, liters, false,
            fuel = TripFuelSnapshot(fuelFormulaVersion = "fuel-v11"), scoreFormulaVersion = scoreVersion, role = role)
    }

    @Test fun currentValueFollowsContractWithoutMinimum() {
        val trips = listOf(
            trip(1.0, km = 10.0, speed = 90), trip(2.0, km = 30.0, speed = 70),
            trip(3.0, km = 50.0, speed = 10, vehicle = VehicleType.VOITURE),
            trip(4.0, km = 50.0, speed = 10, role = TripRole.PASSAGER_TRANSPORT),
            trip(5.0, km = 50.0, speed = 10, scoreVersion = "score-v2"),
            trip(40.0, km = 50.0, speed = 10)
        )
        assertEquals(75.0, DrivingIndicators.currentValue(DrivingIndicator.SPEED, trips, VehicleType.MOTO, now)!!, 0.001)
        assertEquals(IndicatorComparison.Outcome.INSUFFICIENT_DATA, DrivingIndicators.comparison(DrivingIndicator.SPEED, trips, VehicleType.MOTO, now).outcome)
        assertNull(DrivingIndicators.currentValue(DrivingIndicator.SPEED, emptyList(), VehicleType.MOTO, now))
    }

    @Test fun insufficientDataBelowThresholds() {
        val few = (0 until 4).map { trip(it + 1.0) } + (0 until 5).map { trip(it + 35.0) }
        assertEquals(IndicatorComparison.Outcome.INSUFFICIENT_DATA, DrivingIndicators.comparison(DrivingIndicator.SPEED, few, VehicleType.MOTO, now).outcome)
        val short = (0 until 6).map { trip(it + 1.0, km = 1.0) } + (0 until 6).map { trip(it + 35.0) }
        assertEquals(IndicatorComparison.Outcome.INSUFFICIENT_DATA, DrivingIndicators.comparison(DrivingIndicator.SPEED, short, VehicleType.MOTO, now).outcome)
    }

    @Test fun scoreComparisonPointsAndStableBand() {
        val better = (0 until 5).map { trip(it + 1.0, speed = 90) } + (0 until 5).map { trip(it + 35.0, speed = 80) }
        val r = DrivingIndicators.comparison(DrivingIndicator.SPEED, better, VehicleType.MOTO, now)
        assertEquals(IndicatorComparison.Outcome.BETTER, r.outcome)
        assertEquals(10.0, r.delta!!, 0.001)
        val stable = (0 until 5).map { trip(it + 1.0, speed = 82) } + (0 until 5).map { trip(it + 35.0, speed = 80) }
        assertEquals(IndicatorComparison.Outcome.STABLE, DrivingIndicators.comparison(DrivingIndicator.SPEED, stable, VehicleType.MOTO, now).outcome)
    }

    @Test fun weightedByDistance() {
        val trips = listOf(trip(1.0, km = 40.0, speed = 100)) + (0 until 4).map { trip(it + 2.0, km = 2.5, speed = 0) }
        assertEquals(80.0, DrivingIndicators.weightedAverage(DrivingIndicator.SPEED, trips)!!, 0.001)
    }

    @Test fun consumptionLowerIsBetter() {
        val trips = (0 until 5).map { trip(it + 1.0, km = 10.0, liters = 0.3) } + (0 until 5).map { trip(it + 35.0, km = 10.0, liters = 0.4) }
        val r = DrivingIndicators.comparison(DrivingIndicator.CONSUMPTION, trips, VehicleType.MOTO, now)
        assertEquals(IndicatorComparison.Outcome.BETTER, r.outcome)
        assertEquals(-25.0, r.delta!!, 0.001)
    }

    @Test fun exclusions() {
        val current = (0 until 5).map { trip(it + 1.0, speed = 90) }
        val other = (0 until 5).map { trip(it + 35.0, speed = 50, scoreVersion = "score-v2") } +
            (0 until 5).map { trip(it + 35.0, speed = 50, role = TripRole.PASSAGER_TRANSPORT) } +
            (0 until 5).map { trip(it + 35.0, speed = 50, vehicle = VehicleType.VOITURE) }
        val r = DrivingIndicators.comparison(DrivingIndicator.SPEED, current + other, VehicleType.MOTO, now)
        assertEquals(IndicatorComparison.Outcome.INSUFFICIENT_DATA, r.outcome)
        assertNull(r.previous)
    }

    @Test fun markers() {
        assertEquals(TripMarkerState.REACHED, DrivingIndicators.marker(DrivingIndicator.SPEED, trip(1.0, speed = 85)))
        assertEquals(TripMarkerState.NOT_REACHED, DrivingIndicators.marker(DrivingIndicator.SPEED, trip(1.0, speed = 60)))
        assertEquals(TripMarkerState.UNAVAILABLE, DrivingIndicators.marker(DrivingIndicator.SMOOTHNESS, trip(1.0, smooth = null)))
        assertEquals(TripMarkerState.UNAVAILABLE, DrivingIndicators.marker(DrivingIndicator.SPEED, trip(1.0, role = TripRole.PASSAGER_TRANSPORT)))
        assertEquals(TripMarkerState.UNAVAILABLE, DrivingIndicators.marker(DrivingIndicator.CONSUMPTION, trip(1.0)))
        assertEquals(TripMarkerState.UNAVAILABLE, DrivingIndicators.marker(DrivingIndicator.SPEED, trip(1.0, confidence = QualityConfidence.NEEDS_REVIEW)))
    }
}
