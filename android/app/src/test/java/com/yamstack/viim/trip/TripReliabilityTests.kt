package com.yamstack.viim.trip

import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.MetricConfidence
import com.yamstack.viim.core.QualityConfidence
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.data.room.TripFuelSnapshot
import org.junit.Assert.*
import org.junit.Test

/** Portage de TripReliabilityTests.swift (11 cas). */
class TripReliabilityTests {
    private val start = 1_783_000_000_000L

    /** `speed` en m/s comme `CLLocationSpeed` iOS. */
    private fun sample(lat: Double, lon: Double, speed: Double, accuracy: Float, speedAccuracy: Float? = 1f, atMs: Long) =
        LocationSample(atMs, lat, lon, speed * 3.6, accuracy, speedAccuracy)

    @Test fun validRoutePointsPreserveAltitudeEvidence() {
        val p = TripMetricsCalculator.validRoutePoints(listOf(LocationSample(start, 12.3714, -1.5197, 40.0, 5f, 1f, altitudeMeters = 321.0, verticalAccuracyMeters = 4.0))).first()
        assertEquals(321.0, p.altitudeMeters!!, 0.0); assertEquals(4.0, p.verticalAccuracy, 0.0)
    }

    @Test fun persistabilityRequiresDistanceDurationAndGpsSamples() {
        val trip = CompletedDetectedTrip("t", start, start + 30_000, 120.0, 2)
        val m = TripMetricsCalculator.persistabilityMetric(trip, listOf(sample(12.3714, -1.5197, 10.0, 5f, atMs = start), sample(12.3724, -1.5187, 12.0, 5f, atMs = start + 30_000)), VehicleType.MOTO)
        assertNull(m.value); assertEquals(MetricConfidence.UNAVAILABLE, m.confidence); assertEquals(MetricReasonCode.TRIP_TOO_SHORT, m.reasonCode)
    }

    @Test fun distanceMetricRejectsImpossibleGpsJumpEvenWithGoodAccuracy() {
        val m = TripMetricsCalculator.distanceMetric(listOf(sample(12.3714, -1.5197, 12.0, 5f, atMs = start), sample(12.4714, -1.5197, 12.0, 5f, atMs = start + 10_000)), VehicleType.MOTO)
        assertNull(m.value); assertEquals(MetricConfidence.NEEDS_REVIEW, m.confidence); assertEquals(MetricReasonCode.IMPOSSIBLE_SPEED, m.reasonCode)
    }

    @Test fun distanceMetricRejectsRecordedStationaryGpsDrift() {
        // Faux trajet de 108 m du 13 juillet : 42 km/h annoncés mais précision de vitesse invalide (-1).
        fun s(t: Double, lat: Double, lon: Double, kmh: Double, acc: Double, sAcc: Double) =
            LocationSample((t * 1000).toLong(), lat, lon, kmh, acc.toFloat(), sAcc.toFloat())
        val samples = listOf(
            s(805_609_546.4343005, 46.90651918767258, -71.21148568886476, 42.04800109863282, 13.344688234208022, -1.0),
            s(805_609_547.4332902, 46.9064371710842, -71.2116222594481, 42.04800109863282, 13.18918996862836, -1.0),
            s(805_609_548.9992746, 46.906243503476816, -71.21152500496223, 0.7200000107288361, 8.69995631201621, 1.0),
            s(805_609_552.0004315, 46.90632235746273, -71.21162064109608, 0.0, 9.330636966759347, 0.07000000029802322),
            s(805_609_556.0002191, 46.90644039522468, -71.21167330708708, 0.0, 16.891546370779338, 0.23000000417232513),
            s(805_609_560.0000987, 46.90640786062278, -71.2116632333361, 0.0, 6.862816888139593, 0.3080157138848601),
            s(805_609_647.9993397, 46.90661306719633, -71.21176159916901, 0.7579623522801562, 20.79176106441999, 0.7226544149975637),
            s(805_609_648.9993318, 46.90646327838196, -71.21166197924641, 0.6045068363675067, 4.632568527562044, 0.7262882770159721))
        val a = TripMetricsCalculator.distanceAnalysis(TripMetricsCalculator.validRouteSamples(samples), VehicleType.MOTO)
        val m = TripMetricsCalculator.distanceMetric(samples, VehicleType.MOTO)
        assertTrue(a.distanceMeters < TripReliabilityRules.minimumPersistedTripDistanceMeters)
        assertNull(m.value); assertEquals(MetricReasonCode.TRIP_TOO_SHORT, m.reasonCode)
    }

    @Test fun distanceMetricAccumulatesSlowMovementBeyondGpsUncertainty() {
        val samples = (0..20).map { LocationSample(start + it * 1000L, 46.9064, -71.2117 + it * 0.000072, 20.0, 5f, -1f) }
        val v = TripMetricsCalculator.distanceMetric(samples, VehicleType.VOITURE).value!!
        assertTrue(v > TripReliabilityRules.minimumPersistedTripDistanceMeters); assertTrue(v < 130)
    }

    @Test fun distanceMetricSkipsIsolatedImpossibleSegmentsInsteadOfDroppingTrip() {
        val samples = listOf(sample(12.3714, -1.5197, 12.0, 5f, atMs = start), sample(12.3724, -1.5187, 12.0, 5f, atMs = start + 120_000),
            sample(12.4724, -1.5187, 12.0, 5f, atMs = start + 130_000), sample(12.3734, -1.5177, 12.0, 5f, atMs = start + 240_000),
            sample(12.3744, -1.5167, 12.0, 5f, atMs = start + 360_000))
        val m = TripMetricsCalculator.distanceMetric(samples, VehicleType.MOTO)
        val a = TripMetricsCalculator.distanceAnalysis(TripMetricsCalculator.validRouteSamples(samples), VehicleType.MOTO)
        assertNotNull(m.value); assertEquals(MetricConfidence.RELIABLE, m.confidence)
        assertEquals(MetricNature.SENSOR_DERIVED, m.evidence.nature); assertEquals(MetricValidationStatus.ALGORITHM_VALIDATED, m.evidence.validationStatus)
        assertEquals(samples.size, m.evidence.sampleCount); assertEquals(MetricCoverageBasis.SEGMENTS, m.evidence.coverageBasis)
        assertEquals(0.75, m.evidence.coverageRatio!!, 0.001)
        assertEquals(3, a.validSegmentCount); assertEquals(1, a.rejectedSegmentCount)
        assertTrue(m.value!! > TripReliabilityRules.minimumPersistedTripDistanceMeters)
    }

    @Test fun routeMetricRequiresTwoValidGpsPoints() {
        val m = TripMetricsCalculator.routeMetric(listOf(TripRoutePoint(start, start, 12.3714, -1.5197, 12.0, 5f)))
        assertNull(m.value); assertEquals(MetricReasonCode.GPS_INSUFFICIENT, m.reasonCode)
    }

    @Test fun maxSpeedRejectsPoorAccuracy() {
        val m = TripMetricsCalculator.maxSpeedMetric(listOf(sample(12.3714, -1.5197, 20.0, 80f, atMs = start), sample(12.3724, -1.5187, 24.0, 90f, atMs = start + 30_000)), VehicleType.MOTO)
        assertNull(m.value); assertEquals(MetricConfidence.UNAVAILABLE, m.confidence); assertEquals(MetricReasonCode.GPS_ACCURACY_TOO_LOW, m.reasonCode)
    }

    @Test fun maxSpeedRejectsPoorReportedSpeedAccuracy() {
        val m = TripMetricsCalculator.maxSpeedMetric(listOf(sample(12.3714, -1.5197, 20.0, 5f, 7f, start), sample(12.3724, -1.5187, 24.0, 5f, 8f, start + 30_000)), VehicleType.MOTO)
        assertNull(m.value); assertEquals(MetricConfidence.UNAVAILABLE, m.confidence); assertEquals(MetricReasonCode.GPS_ACCURACY_TOO_LOW, m.reasonCode)
    }

    @Test fun maxSpeedRejectsImpossibleVehicleSpeed() {
        val m = TripMetricsCalculator.maxSpeedMetric(listOf(sample(12.3714, -1.5197, 30.0, 5f, atMs = start), sample(12.3724, -1.5187, 250.0, 5f, atMs = start + 30_000)), VehicleType.MOTO)
        assertNull(m.value); assertEquals(MetricConfidence.NEEDS_REVIEW, m.confidence); assertEquals(MetricReasonCode.IMPOSSIBLE_SPEED, m.reasonCode)
    }

    @Test fun scoreWithOnlySpeedSubscoreIsPartial() {
        val points = listOf(TripRoutePoint(start, start, 12.3714, -1.5197, 12.0, 5f), TripRoutePoint(start + 30_000, start + 30_000, 12.3714, -1.5197, 18.0, 5f))
        val trip = StoredTrip("t", start, start + 600_000, 1.2, 600, 7.2, 40.0, VehicleType.MOTO, QualityConfidence.RELIABLE, 100, 1.0,
            100, 100, null, null, points, true, null, false,
            fuel = TripFuelSnapshot(fuelCostMinorUnits = 123, fuelCurrencyCode = "CAD", fuelFormulaVersion = "vehicle-fuel-catalog-v11-test"),
            scoreFormulaVersion = "score-legacy-test")
        val m = TripMetricsCalculator.scoreMetric(trip)
        assertEquals(100, m.value); assertEquals(MetricConfidence.PARTIAL, m.confidence); assertEquals(MetricReasonCode.PARTIAL_SPEED_ONLY, m.reasonCode)
        assertEquals("score-legacy-test", m.formulaVersion)
        val cost = TripMetricsCalculator.fuelCostMetric(trip)
        assertEquals(123L, cost.value); assertEquals("vehicle-fuel-catalog-v11-test", cost.formulaVersion)
    }
}
