package com.yamstack.viim.location

import com.yamstack.viim.core.VehicleType

enum class MovementDetectionPhase { UNAVAILABLE, WAITING_FOR_MOVEMENT, STATIONARY, MOVEMENT_DETECTED;
    val shouldTriggerLocationMonitoring get() = this == MOVEMENT_DETECTED
}
enum class MotionConfidence { LOW, MEDIUM, HIGH }
data class MotionActivitySnapshot(
    val isAutomotive: Boolean = false,
    val isCycling: Boolean = false,
    val isWalking: Boolean = false,
    val isRunning: Boolean = false,
    val isStationary: Boolean = false,
    val confidence: MotionConfidence
)
object MotionActivityRules {
    fun phase(snapshot: MotionActivitySnapshot, vehicle: VehicleType): MovementDetectionPhase {
        if (snapshot.confidence == MotionConfidence.LOW) return MovementDetectionPhase.WAITING_FOR_MOVEMENT
        if (snapshot.isStationary) return MovementDetectionPhase.STATIONARY
        val moving = when (vehicle) {
            VehicleType.VOITURE -> snapshot.isAutomotive || (!snapshot.isWalking && !snapshot.isRunning && !snapshot.isCycling)
            VehicleType.MOTO -> !snapshot.isWalking && !snapshot.isRunning
            VehicleType.VELO -> snapshot.isCycling || snapshot.isAutomotive || (!snapshot.isWalking && !snapshot.isRunning)
        }
        return if (moving) MovementDetectionPhase.MOVEMENT_DETECTED else MovementDetectionPhase.WAITING_FOR_MOVEMENT
    }
    fun isStrongVehicleMovementEvidence(snapshot: MotionActivitySnapshot, vehicle: VehicleType): Boolean =
        snapshot.confidence != MotionConfidence.LOW && when (vehicle) {
            VehicleType.VOITURE, VehicleType.MOTO -> snapshot.isAutomotive
            VehicleType.VELO -> snapshot.isCycling
        }
}
