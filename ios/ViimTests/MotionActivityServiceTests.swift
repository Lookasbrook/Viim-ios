import CoreMotion
import XCTest
@testable import Viim

final class MotionActivityServiceTests: XCTestCase {
    func testAutomotiveActivityStartsMotoAndCarTracking() {
        let snapshot = MotionActivitySnapshot(
            isAutomotive: true,
            isCycling: false,
            isWalking: false,
            isRunning: false,
            isStationary: false,
            confidence: .medium
        )

        XCTAssertEqual(MotionActivityService.phase(for: snapshot, vehicleType: .moto), .movementDetected)
        XCTAssertEqual(MotionActivityService.phase(for: snapshot, vehicleType: .voiture), .movementDetected)
    }

    func testCyclingActivityStartsBikeAndMotoTracking() {
        let snapshot = MotionActivitySnapshot(
            isAutomotive: false,
            isCycling: true,
            isWalking: false,
            isRunning: false,
            isStationary: false,
            confidence: .high
        )

        XCTAssertEqual(MotionActivityService.phase(for: snapshot, vehicleType: .velo), .movementDetected)
        // Les motos sont souvent classees cycling par CoreMotion : le GPS doit demarrer.
        XCTAssertEqual(MotionActivityService.phase(for: snapshot, vehicleType: .moto), .movementDetected)
    }

    func testWalkingDoesNotStartMotoTracking() {
        let snapshot = MotionActivitySnapshot(
            isAutomotive: false,
            isCycling: false,
            isWalking: true,
            isRunning: false,
            isStationary: false,
            confidence: .high
        )

        XCTAssertEqual(MotionActivityService.phase(for: snapshot, vehicleType: .moto), .waitingForMovement)
        XCTAssertEqual(MotionActivityService.phase(for: snapshot, vehicleType: .voiture), .waitingForMovement)
    }

    func testUnclassifiedMovementDoesNotStartContinuousGps() {
        // Un mouvement "inconnu" (telephone manipule) ne doit plus allumer le
        // GPS continu : la zone de depart et les changements significatifs
        // prennent le relais pour les departs non classes.
        let snapshot = MotionActivitySnapshot(
            isAutomotive: false,
            isCycling: false,
            isWalking: false,
            isRunning: false,
            isStationary: false,
            confidence: .medium
        )

        XCTAssertEqual(MotionActivityService.phase(for: snapshot, vehicleType: .moto), .waitingForMovement)
        XCTAssertEqual(MotionActivityService.phase(for: snapshot, vehicleType: .voiture), .waitingForMovement)
        XCTAssertEqual(MotionActivityService.phase(for: snapshot, vehicleType: .velo), .waitingForMovement)
    }

    func testCyclingDoesNotStartCarTracking() {
        let snapshot = MotionActivitySnapshot(
            isAutomotive: false,
            isCycling: true,
            isWalking: false,
            isRunning: false,
            isStationary: false,
            confidence: .high
        )

        XCTAssertEqual(MotionActivityService.phase(for: snapshot, vehicleType: .voiture), .waitingForMovement)
    }

    func testStationaryActivityDoesNotStartLocationMonitoring() {
        let snapshot = MotionActivitySnapshot(
            isAutomotive: false,
            isCycling: false,
            isWalking: false,
            isRunning: false,
            isStationary: true,
            confidence: .high
        )
        let phase = MotionActivityService.phase(for: snapshot, vehicleType: .voiture)

        XCTAssertEqual(phase, .stationary)
        XCTAssertFalse(phase.shouldTriggerLocationMonitoring)
    }

    func testLowConfidenceMovementWaitsForBetterSignal() {
        let snapshot = MotionActivitySnapshot(
            isAutomotive: true,
            isCycling: false,
            isWalking: false,
            isRunning: false,
            isStationary: false,
            confidence: .low
        )

        XCTAssertEqual(MotionActivityService.phase(for: snapshot, vehicleType: .voiture), .waitingForMovement)
    }

    func testOnlyClassifiedVehicleMotionCreatesIndependentHealthEvidence() {
        let automotive = MotionActivitySnapshot(
            isAutomotive: true,
            isCycling: false,
            isWalking: false,
            isRunning: false,
            isStationary: false,
            confidence: .medium
        )
        let unclassified = MotionActivitySnapshot(
            isAutomotive: false,
            isCycling: false,
            isWalking: false,
            isRunning: false,
            isStationary: false,
            confidence: .high
        )

        XCTAssertTrue(
            MotionActivityService.isStrongVehicleMovementEvidence(
                automotive,
                vehicleType: .moto
            )
        )
        XCTAssertFalse(
            MotionActivityService.isStrongVehicleMovementEvidence(
                unclassified,
                vehicleType: .moto
            )
        )
    }

    func testCyclingIsStrongEvidenceOnlyForBikeProfile() {
        let cycling = MotionActivitySnapshot(
            isAutomotive: false,
            isCycling: true,
            isWalking: false,
            isRunning: false,
            isStationary: false,
            confidence: .high
        )

        XCTAssertTrue(
            MotionActivityService.isStrongVehicleMovementEvidence(
                cycling,
                vehicleType: .velo
            )
        )
        XCTAssertFalse(
            MotionActivityService.isStrongVehicleMovementEvidence(
                cycling,
                vehicleType: .moto
            )
        )
    }
}
