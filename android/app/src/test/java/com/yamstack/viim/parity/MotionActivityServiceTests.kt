package com.yamstack.viim.parity

import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.location.*
import com.google.android.gms.location.DetectedActivity
import org.junit.Assert.*
import org.junit.Test

class MotionActivityServiceTests {
    @Test fun automotiveActivityStartsMotoAndCarTracking() {
        val s = MotionActivitySnapshot(isAutomotive = true, confidence = MotionConfidence.MEDIUM)
        assertEquals(MovementDetectionPhase.MOVEMENT_DETECTED, MotionActivityRules.phase(s, VehicleType.MOTO))
        assertEquals(MovementDetectionPhase.MOVEMENT_DETECTED, MotionActivityRules.phase(s, VehicleType.VOITURE))
    }
    @Test fun cyclingActivityStartsBikeAndMotoTracking() {
        val s = MotionActivitySnapshot(isCycling = true, confidence = MotionConfidence.HIGH)
        assertEquals(MovementDetectionPhase.MOVEMENT_DETECTED, MotionActivityRules.phase(s, VehicleType.VELO))
        assertEquals(MovementDetectionPhase.MOVEMENT_DETECTED, MotionActivityRules.phase(s, VehicleType.MOTO))
    }
    @Test fun walkingDoesNotStartMotoTracking() {
        val s = MotionActivitySnapshot(isWalking = true, confidence = MotionConfidence.HIGH)
        assertEquals(MovementDetectionPhase.WAITING_FOR_MOVEMENT, MotionActivityRules.phase(s, VehicleType.MOTO))
        assertEquals(MovementDetectionPhase.WAITING_FOR_MOVEMENT, MotionActivityRules.phase(s, VehicleType.VOITURE))
    }
    @Test fun unclassifiedMovementStartsTrackingForAllVehicles() {
        val s = MotionActivitySnapshot(confidence = MotionConfidence.MEDIUM)
        VehicleType.entries.forEach { assertEquals(MovementDetectionPhase.MOVEMENT_DETECTED, MotionActivityRules.phase(s, it)) }
    }
    @Test fun stationaryActivityDoesNotStartLocationMonitoring() {
        val phase = MotionActivityRules.phase(MotionActivitySnapshot(isStationary = true, confidence = MotionConfidence.HIGH), VehicleType.VOITURE)
        assertEquals(MovementDetectionPhase.STATIONARY, phase); assertFalse(phase.shouldTriggerLocationMonitoring)
    }
    @Test fun lowConfidenceMovementWaitsForBetterSignal() {
        assertEquals(MovementDetectionPhase.WAITING_FOR_MOVEMENT, MotionActivityRules.phase(MotionActivitySnapshot(isAutomotive = true, confidence = MotionConfidence.LOW), VehicleType.VOITURE))
    }
    @Test fun onlyClassifiedVehicleMotionCreatesIndependentHealthEvidence() {
        assertTrue(MotionActivityRules.isStrongVehicleMovementEvidence(MotionActivitySnapshot(isAutomotive = true, confidence = MotionConfidence.MEDIUM), VehicleType.MOTO))
        assertFalse(MotionActivityRules.isStrongVehicleMovementEvidence(MotionActivitySnapshot(confidence = MotionConfidence.HIGH), VehicleType.MOTO))
    }
    @Test fun cyclingIsStrongEvidenceOnlyForBikeProfile() {
        val s = MotionActivitySnapshot(isCycling = true, confidence = MotionConfidence.HIGH)
        assertTrue(MotionActivityRules.isStrongVehicleMovementEvidence(s, VehicleType.VELO))
        assertFalse(MotionActivityRules.isStrongVehicleMovementEvidence(s, VehicleType.MOTO))
    }
    @Test fun androidPercentConfidenceMapsConservatively() {
        assertEquals(MotionConfidence.LOW, MotionActivityMapper.fromDetectedActivity(DetectedActivity.IN_VEHICLE, 49).confidence)
        assertEquals(MotionConfidence.MEDIUM, MotionActivityMapper.fromDetectedActivity(DetectedActivity.IN_VEHICLE, 50).confidence)
        assertEquals(MotionConfidence.HIGH, MotionActivityMapper.fromDetectedActivity(DetectedActivity.IN_VEHICLE, 75).confidence)
        assertTrue(MotionActivityMapper.fromDetectedActivity(DetectedActivity.ON_FOOT, 80).isWalking)
    }
}
