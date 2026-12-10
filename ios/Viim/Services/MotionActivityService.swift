import CoreMotion
import Foundation

enum MovementDetectionPhase: Equatable {
    case unavailable
    case waitingForMovement
    case stationary
    case movementDetected

    var shouldTriggerLocationMonitoring: Bool {
        self == .movementDetected
    }
}

struct MotionActivitySnapshot {
    let isAutomotive: Bool
    let isCycling: Bool
    let isWalking: Bool
    let isRunning: Bool
    let isStationary: Bool
    let confidence: CMMotionActivityConfidence

    init(
        isAutomotive: Bool,
        isCycling: Bool,
        isWalking: Bool,
        isRunning: Bool,
        isStationary: Bool,
        confidence: CMMotionActivityConfidence
    ) {
        self.isAutomotive = isAutomotive
        self.isCycling = isCycling
        self.isWalking = isWalking
        self.isRunning = isRunning
        self.isStationary = isStationary
        self.confidence = confidence
    }

    init(activity: CMMotionActivity) {
        self.init(
            isAutomotive: activity.automotive,
            isCycling: activity.cycling,
            isWalking: activity.walking,
            isRunning: activity.running,
            isStationary: activity.stationary,
            confidence: activity.confidence
        )
    }
}

@MainActor
final class MotionActivityService: ObservableObject {
    private let manager = CMMotionActivityManager()
    private let queue: OperationQueue
    private let collectionHealthJournal: (any CollectionHealthJournaling)?
    private var vehicleType: VehicleType = .moto

    @Published private(set) var phase: MovementDetectionPhase = .waitingForMovement
    @Published private(set) var isAutoDetectionActive = false

    /// Incrémenté à chaque démarrage et arrêt pour invalider les rappels en attente.
    private var detectionGeneration = 0

    init(collectionHealthJournal: (any CollectionHealthJournaling)? = nil) {
        let queue = OperationQueue()
        queue.name = "com.yamstack.viim.motion-activity"
        queue.qualityOfService = .utility
        self.queue = queue
        self.collectionHealthJournal = collectionHealthJournal
    }

    func startAutoDetection(vehicleType: VehicleType) {
        self.vehicleType = vehicleType

        guard CMMotionActivityManager.isActivityAvailable() else {
            phase = .unavailable
            isAutoDetectionActive = false
            ViimDiagnostics.log("motion.unavailable")
            return
        }

        // Autorisation Mouvement et fitness refusee : sans ce signal, la phase
        // resterait bloquee sur waitingForMovement et le GPS ne demarrerait
        // jamais. On passe en .unavailable pour que l'app bascule sur la
        // detection GPS pure.
        if CMMotionActivityManager.authorizationStatus() == .denied ||
            CMMotionActivityManager.authorizationStatus() == .restricted {
            phase = .unavailable
            isAutoDetectionActive = false
            ViimDiagnostics.log("motion.authorizationDenied")
            return
        }

        guard !isAutoDetectionActive else {
            return
        }

        phase = .waitingForMovement
        isAutoDetectionActive = true
        detectionGeneration &+= 1
        let generation = detectionGeneration
        ViimDiagnostics.log("motion.startAutoDetection vehicleType=\(vehicleType.rawValue)")

        manager.startActivityUpdates(to: queue) { [weak self] activity in
            guard let activity else {
                return
            }

            let snapshot = MotionActivitySnapshot(activity: activity)
            Task { @MainActor in
                // Un rappel déjà en file après `stopAutoDetection` (ou un redémarrage) est ignoré :
                // il réactiverait sinon une phase remise à zéro.
                guard let self, self.isAutoDetectionActive, self.detectionGeneration == generation else {
                    return
                }
                if Self.isStrongVehicleMovementEvidence(
                    snapshot,
                    vehicleType: self.vehicleType
                ) {
                    self.recordStrongMovementEvidence()
                }
                self.phase = Self.phase(for: snapshot, vehicleType: self.vehicleType)
            }
        }
    }

    func stopAutoDetection() {
        manager.stopActivityUpdates()
        detectionGeneration &+= 1
        isAutoDetectionActive = false
        phase = .waitingForMovement
        ViimDiagnostics.log("motion.stopAutoDetection")
    }

    nonisolated static func phase(
        for snapshot: MotionActivitySnapshot,
        vehicleType: VehicleType
    ) -> MovementDetectionPhase {
        guard snapshot.confidence != .low else {
            return .waitingForMovement
        }

        if snapshot.isStationary {
            return .stationary
        }

        // Seule une activite vehicule classee declenche le GPS continu. Une
        // activite "inconnue" survient des qu'on manipule le telephone : elle
        // allumait le GPS (et l'indicateur de localisation iOS) sans trajet.
        // Les departs que CoreMotion ne classe pas (motos surtout) sont
        // rattrapes par la sortie de la zone de depart et les changements
        // significatifs, qui ouvrent une verification GPS bornee.
        switch vehicleType {
        case .voiture:
            return snapshot.isAutomotive ? .movementDetected : .waitingForMovement
        case .moto, .velo:
            return (snapshot.isAutomotive || snapshot.isCycling) ? .movementDetected : .waitingForMovement
        }
    }

    nonisolated static func isStrongVehicleMovementEvidence(
        _ snapshot: MotionActivitySnapshot,
        vehicleType: VehicleType
    ) -> Bool {
        guard snapshot.confidence != .low else { return false }
        switch vehicleType {
        case .voiture, .moto:
            return snapshot.isAutomotive
        case .velo:
            return snapshot.isCycling
        }
    }

    private func recordStrongMovementEvidence(at date: Date = Date()) {
        do {
            try collectionHealthJournal?.append(
                CollectionHealthEvent(occurredAt: date, kind: .motionMovementDetected),
                now: date
            )
        } catch {
            ViimDiagnostics.log("collection.health.append.failed kind=motionMovementDetected")
        }
    }
}
