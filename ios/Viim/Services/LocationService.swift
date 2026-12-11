import CoreLocation
import Foundation
import UIKit

protocol LocationManaging: AnyObject {
    var delegate: CLLocationManagerDelegate? { get set }
    var authorizationStatus: CLAuthorizationStatus { get }
    var accuracyAuthorization: CLAccuracyAuthorization { get }
    var allowsBackgroundLocationUpdates: Bool { get set }
    var pausesLocationUpdatesAutomatically: Bool { get set }
    var showsBackgroundLocationIndicator: Bool { get set }
    var activityType: CLActivityType { get set }
    var desiredAccuracy: CLLocationAccuracy { get set }
    var distanceFilter: CLLocationDistance { get set }
    var monitoredRegions: Set<CLRegion> { get }

    func requestWhenInUseAuthorization()
    func requestAlwaysAuthorization()
    func requestLocation()
    func startUpdatingLocation()
    func stopUpdatingLocation()
    func startMonitoringSignificantLocationChanges()
    func stopMonitoringSignificantLocationChanges()
    func startMonitoring(for region: CLRegion)
    func stopMonitoring(for region: CLRegion)
}

enum LocationTrackingMode: String, CaseIterable, Codable {
    case automaticBackground
    case foregroundOnly
}

extension CLLocationManager: LocationManaging {}

enum LocationAuthorizationState: Equatable {
    case notDetermined
    case restricted
    case denied
    case authorizedWhenInUse
    case authorizedAlways

    init(status: CLAuthorizationStatus) {
        switch status {
        case .notDetermined:
            self = .notDetermined
        case .restricted:
            self = .restricted
        case .denied:
            self = .denied
        case .authorizedWhenInUse:
            self = .authorizedWhenInUse
        case .authorizedAlways:
            self = .authorizedAlways
        @unknown default:
            self = .restricted
        }
    }

    var canTrackLocation: Bool {
        self == .authorizedWhenInUse || self == .authorizedAlways
    }
}

enum BackgroundRefreshAvailability: String, Equatable {
    case available
    case denied
    case restricted

    static var current: BackgroundRefreshAvailability {
        switch UIApplication.shared.backgroundRefreshStatus {
        case .available:
            return .available
        case .denied:
            return .denied
        case .restricted:
            return .restricted
        @unknown default:
            return .restricted
        }
    }
}

/// Source de verite unique pour tout statut de collecte affiche ou journalise.
/// `ready` signifie que les prerequis iOS sont configures, pas qu'un trajet
/// terrain a deja ete observe.
enum LocationCollectionReadiness: String, Equatable {
    case ready
    case permissionNotDetermined
    case permissionDenied
    case permissionRestricted
    case foregroundOnly
    case preciseLocationDisabled
    case backgroundRefreshDisabled
    case backgroundRefreshRestricted
    case passiveWakeupPending

    static func evaluate(
        authorization: LocationAuthorizationState,
        hasFullAccuracy: Bool,
        backgroundRefresh: BackgroundRefreshAvailability,
        passiveWakeupRequested: Bool
    ) -> LocationCollectionReadiness {
        switch authorization {
        case .notDetermined:
            return .permissionNotDetermined
        case .denied:
            return .permissionDenied
        case .restricted:
            return .permissionRestricted
        case .authorizedWhenInUse:
            return .foregroundOnly
        case .authorizedAlways:
            break
        }

        guard hasFullAccuracy else {
            return .preciseLocationDisabled
        }
        switch backgroundRefresh {
        case .denied:
            return .backgroundRefreshDisabled
        case .restricted:
            return .backgroundRefreshRestricted
        case .available:
            break
        }
        guard passiveWakeupRequested else {
            return .passiveWakeupPending
        }
        return .ready
    }

    var isReadyForBackground: Bool {
        self == .ready
    }

    var isPermissionBlocked: Bool {
        self == .permissionDenied || self == .permissionRestricted
    }
}

enum TripDetectionPhase: Equatable {
    case idle
    case starting
    case active
    case stopping
}

struct LocationSample {
    let timestamp: Date
    let receivedAt: Date
    let latitude: Double
    let longitude: Double
    let speedKmh: Double
    let horizontalAccuracy: CLLocationAccuracy
    let speedAccuracy: CLLocationSpeedAccuracy
    /// Altitude brute livree par Core Location. Elle n'est exploitable que
    /// conjointement avec `verticalAccuracy`.
    let altitudeMeters: CLLocationDistance?
    let verticalAccuracy: CLLocationAccuracy

    init(
        timestamp: Date,
        latitude: Double,
        longitude: Double,
        speedKmh: Double,
        horizontalAccuracy: CLLocationAccuracy,
        speedAccuracy: CLLocationSpeedAccuracy = 1,
        altitudeMeters: CLLocationDistance? = nil,
        verticalAccuracy: CLLocationAccuracy = -1,
        receivedAt: Date? = nil
    ) {
        self.timestamp = timestamp
        self.receivedAt = receivedAt ?? timestamp
        self.latitude = latitude
        self.longitude = longitude
        self.speedKmh = speedKmh
        self.horizontalAccuracy = horizontalAccuracy
        self.speedAccuracy = speedAccuracy
        self.altitudeMeters = altitudeMeters
        self.verticalAccuracy = verticalAccuracy
    }

    init(location: CLLocation, speedKmh: Double, receivedAt: Date = Date()) {
        self.timestamp = location.timestamp
        self.receivedAt = receivedAt
        self.latitude = location.coordinate.latitude
        self.longitude = location.coordinate.longitude
        self.speedKmh = speedKmh
        self.horizontalAccuracy = location.horizontalAccuracy
        self.speedAccuracy = location.speedAccuracy
        self.altitudeMeters = location.altitude.isFinite ? location.altitude : nil
        self.verticalAccuracy = location.verticalAccuracy
    }

    var coordinate: CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
    }
}

struct ActiveDetectedTrip {
    let id: UUID
    let startedAt: Date
    var lastUpdatedAt: Date
    var lastMovingAt: Date
    var distanceMeters: CLLocationDistance
    var sampleCount: Int
}

struct CompletedDetectedTrip {
    let id: UUID
    let startedAt: Date
    let endedAt: Date
    let distanceMeters: CLLocationDistance
    let sampleCount: Int
    let observedDuration: TimeInterval

    init(
        id: UUID,
        startedAt: Date,
        endedAt: Date,
        distanceMeters: CLLocationDistance,
        sampleCount: Int,
        observedDuration: TimeInterval? = nil
    ) {
        self.id = id
        self.startedAt = startedAt
        self.endedAt = endedAt
        self.distanceMeters = distanceMeters
        self.sampleCount = sampleCount
        self.observedDuration = max(0, observedDuration ?? endedAt.timeIntervalSince(startedAt))
    }

    var duration: TimeInterval {
        max(endedAt.timeIntervalSince(startedAt), observedDuration)
    }
}

final class LocationService: NSObject, ObservableObject {
    private enum Constants {
        static let normalAccuracyMeters: CLLocationAccuracy = 5
        static let economyAccuracyMeters: CLLocationAccuracy = 20
        static let normalDistanceFilterMeters: CLLocationDistance = 10
        static let economyDistanceFilterMeters: CLLocationDistance = 25
        static let maximumHorizontalAccuracyMeters: CLLocationAccuracy = 100
        // Core Location peut relivrer une rafale mise en file apres une
        // suspension. Deux minutes supprimait silencieusement ces points alors
        // que la fenetre de capture durable est de quinze minutes.
        static let maximumLocationAge: TimeInterval = 15 * 60
        static let maximumFutureLocationSkew: TimeInterval = 5
        static let startSpeedThresholdKmh = 10.0
        static let minimumFastStartDuration: TimeInterval = 5
        static let minimumFastStartReliableSpeedSamples = 2
        static let minimumDerivedSpeedInterval: TimeInterval = 2
        static let startSustainedDuration: TimeInterval = 30
        static let stopSpeedThresholdKmh = 3.0
        static let stopSustainedDuration: TimeInterval = 5 * 60
        static let candidateWindow: TimeInterval = 15 * 60
        static let minimumStartCandidateDistanceMeters: CLLocationDistance = 60
        static let minimumSparseStartCandidateDistanceMeters: CLLocationDistance = 250
        static let minimumSparseStartCandidateDuration: TimeInterval = 60
        static let minimumStartCandidateSamples = 3
        static let minimumPersistedTripDistanceMeters = TripReliabilityRules.minimumPersistedTripDistanceMeters
        static let minimumPersistedTripDuration = TripReliabilityRules.minimumPersistedTripDuration
        static let passiveWakeupDistanceThresholdMeters: CLLocationDistance = 250
        static let passiveWakeupMaximumAge: TimeInterval = 300
        static let idleMonitoringTimeout: TimeInterval = 180
        /// Duree maximale d'une verification GPS ouverte sans trajet confirme.
        static let verificationStartedAtKey = "viim.location.verificationStartedAt"
        static let verificationWindow: TimeInterval = 120
        static let verificationHardLimit: TimeInterval = 300
        static let verificationCandidateFreshness: TimeInterval = 60
        static let departureAnchorMaximumAge: TimeInterval = 120
        static let departureAnchorMaximumAccuracyMeters: CLLocationAccuracy = 100
        static let publishedSpeedMaximumAge: TimeInterval = 15
        static let hardInactivityGap: TimeInterval = 30 * 60
        // La sortie de zone reveille une app terminee des ~150-200 m, la ou le
        // changement significatif peut attendre plusieurs kilometres : c'est ce
        // retard qui a ampute le debut du trajet du 18 juillet au soir.
        static let departureRegionRadiusMeters: CLLocationDistance = 150
        static let departureRegionIdentifier = "viim.departure"
        /// Zone relais du trajet en arriere-plan : sa sortie oblige iOS a
        /// reveiller Viim, qui relance le GPS et deplace la zone.
        static let tripRelayRegionIdentifier = "viim.tripRelay"
        static let tripRelayRadiusMeters: CLLocationDistance = 150
        static let tripRelayRearmDistanceMeters: CLLocationDistance = 100
        static let tripRelayMaximumAccuracyMeters: CLLocationAccuracy = 65
        static let trackingModeDefaultsKey = "viim.tracking.mode"
    }

    private let manager: LocationManaging
    private let userDefaults: UserDefaults
    private let alwaysServiceSessionFactory: () -> Any?
    private let carburantFeatureFlags: CarburantFeatureFlags
    private let backgroundRefreshStatusProvider: () -> BackgroundRefreshAvailability
    private var shouldMonitorAfterAuthorization = false
    private var shouldRequestCurrentLocationAfterAuthorization = false
    private var batterySavingMode = false
    private var isAppInBackground = false
    private var vehicleType: VehicleType = .moto
    private var aboveStartSpeedSince: Date?
    private var belowStopSpeedSince: Date?
    private var candidateSamples: [LocationSample] = []
    private var candidateTripID: UUID?
    private var lastAcceptedLocation: CLLocation?
    private var lastRouteLocation: CLLocation?
    private var lastReceivedLocation: CLLocation?
    private var lastLocationBatchReceivedAt: Date?
    private var lastMovementEvidenceAt: Date?
    private var lastDiagnosticsHeartbeatAt: Date?
    private var lastHealthReadinessEvent: CollectionHealthEventKind?
    private var monitoringStartedAt: Date?
    private var tripBegunDuringMonitoring = false
    private var idleStopWorkItem: DispatchWorkItem?
    private var verificationDeadlineWorkItem: DispatchWorkItem?
    private var pendingContextRequest = false
    private var pendingDepartureAnchor = false
    private var speedStaleWorkItem: DispatchWorkItem?
    private var lastPublishedSpeedAt: Date?
    private var departureRegion: CLCircularRegion?
    private var tripRelayRegion: CLCircularRegion?
    private var departureRegionMonitoringConfirmed = false
    // Depuis iOS 18, Apple demande de conserver cette session explicite pour
    // exploiter l'autorisation Always et de la recreer immediatement lors
    // d'une relance en arriere-plan, sans jamais ouvrir de
    // CLBackgroundActivitySession qui force la pastille bleue de navigation.
    private var alwaysServiceSession: Any?
    /// `CLBackgroundActivitySession` limitee au GPS continu (verification puis
    /// trajet). Sans elle, iOS ne livre en arriere-plan qu'un point toutes les
    /// ~5 min puis suspend l'app : trajets coupes, jamais finalises (terrain
    /// 2026-12-10). Elle affiche la fleche bleue UNIQUEMENT pendant ce temps et
    /// est invalidee des l'arret : jamais au repos.
    private var tripActivitySession: Any?
    private let tripActivitySessionFactory: () -> Any?
    private let applicationStateProvider: () -> UIApplication.State
    private var serviceDiagnosticsTask: Task<Void, Never>?
    private let activeTripJournal: ActiveTripJournal?
    private let collectionHealthJournal: (any CollectionHealthJournaling)?

    @Published private(set) var trackingMode: LocationTrackingMode = .automaticBackground
    @Published private(set) var authorizationState: LocationAuthorizationState = .notDetermined
    @Published private(set) var isMonitoring = false
    @Published private(set) var isPassiveWakeupMonitoring = false
    @Published private(set) var tripPhase: TripDetectionPhase = .idle
    @Published private(set) var currentSpeedKmh = 0.0
    @Published private(set) var isCurrentSpeedFresh = false
    @Published private(set) var latestLocation: CLLocation?
    @Published private(set) var activeTrip: ActiveDetectedTrip?
    @Published private(set) var lastCompletedTrip: CompletedDetectedTrip?
    @Published private(set) var routeSamples: [LocationSample] = []
    @Published private(set) var collectionReadiness: LocationCollectionReadiness = .permissionNotDetermined

    var canTrackInBackground: Bool {
        trackingMode == .automaticBackground && authorizationState == .authorizedAlways
    }

    var hasAlwaysServiceSession: Bool {
        alwaysServiceSession != nil
    }

    init(
        activeTripJournal: ActiveTripJournal? = nil,
        collectionHealthJournal: (any CollectionHealthJournaling)? = nil,
        manager: LocationManaging = CLLocationManager(),
        userDefaults: UserDefaults = .standard,
        carburantFeatureFlags: CarburantFeatureFlags = .resolved(),
        backgroundRefreshStatusProvider: @escaping () -> BackgroundRefreshAvailability = {
            BackgroundRefreshAvailability.current
        },
        alwaysServiceSessionFactory: @escaping () -> Any? = {
            if #available(iOS 18.0, *) {
                return CLServiceSession(authorization: .always)
            }
            return nil
        },
        tripActivitySessionFactory: @escaping () -> Any? = {
            if #available(iOS 17.0, *) {
                return CLBackgroundActivitySession()
            }
            return nil
        },
        applicationStateProvider: @escaping () -> UIApplication.State = {
            UIApplication.shared.applicationState
        }
    ) {
        self.tripActivitySessionFactory = tripActivitySessionFactory
        self.applicationStateProvider = applicationStateProvider
        self.activeTripJournal = activeTripJournal
        self.collectionHealthJournal = collectionHealthJournal
        self.manager = manager
        self.userDefaults = userDefaults
        self.carburantFeatureFlags = carburantFeatureFlags
        self.backgroundRefreshStatusProvider = backgroundRefreshStatusProvider
        self.alwaysServiceSessionFactory = alwaysServiceSessionFactory
        if let rawMode = userDefaults.string(forKey: Constants.trackingModeDefaultsKey),
           let storedMode = LocationTrackingMode(rawValue: rawMode) {
            self.trackingMode = storedMode
        }
        super.init()
        recordInterruptedVerificationIfNeeded()
        manager.delegate = self
        authorizationState = LocationAuthorizationState(status: manager.authorizationStatus)
        configureManager()
        refreshCollectionReadiness(context: "init")
    }

    func configure(vehicleType: VehicleType) {
        self.vehicleType = vehicleType
        configureManager()
    }

    deinit {
        serviceDiagnosticsTask?.cancel()
    }

    func setBatterySavingMode(_ isEnabled: Bool) {
        batterySavingMode = isEnabled
        configureManager()
    }

    func setTrackingMode(_ mode: LocationTrackingMode) {
        guard trackingMode != mode else { return }
        trackingMode = mode
        userDefaults.set(mode.rawValue, forKey: Constants.trackingModeDefaultsKey)
        configureManager()
        ViimDiagnostics.log("location.trackingMode.changed mode=\(mode.rawValue)")

        if mode == .foregroundOnly {
            stopPassiveWakeupMonitoring()
            stopDepartureRegionMonitoring()
            endAlwaysServiceSession()
            if isAppInBackground {
                stopMonitoring(keepPassiveWakeups: false)
            }
        } else {
            beginAlwaysServiceSessionIfNeeded()
            startPassiveWakeupMonitoringIfAllowed()
            if !isMonitoring {
                startDepartureRegionMonitoringIfAllowed()
            }
        }
        refreshCollectionReadiness(context: "trackingModeChanged")
    }

    func handleScenePhaseChanged(isBackground: Bool) {
        isAppInBackground = isBackground
        if isBackground, !canTrackInBackground {
            ViimDiagnostics.log("location.background.stop reason=foregroundOnlyOrWhenInUse")
            stopMonitoring(keepPassiveWakeups: false)
            return
        }
        // La verification continue en arriere-plan jusqu a son echeance :
        // couper avant le premier point manquerait les departs. La mise a jour
        // de position en arriere-plan empeche la suspension pendant ce temps.
    }

    /// Une verification (GPS continu sans trajet) est close quand aucun
    /// trajet n'a demarre, que la fenetre est ecoulee et qu'aucun deplacement
    /// GPS recent ne la justifie. Evaluee a chaque livraison et a la reprise,
    /// pas seulement par minuterie (inactive pendant la suspension).
    static func shouldEndVerification(
        tripPhase: TripDetectionPhase,
        hasActiveTrip: Bool,
        monitoringStartedAt: Date?,
        lastCandidateSampleAt: Date? = nil,
        now: Date
    ) -> Bool {
        guard !hasActiveTrip, tripPhase == .idle || tripPhase == .starting,
              let monitoringStartedAt else { return false }
        let elapsed = now.timeIntervalSince(monitoringStartedAt)
        guard elapsed >= Constants.verificationWindow else { return false }
        // Un candidat encore alimente (point en mouvement de moins de 30 s)
        // (point de moins de 60 s) obtient un prolongement borne : un depart reel n'est pas perdu
        // et le GPS ne reste jamais allume indefiniment sans trajet.
        if tripPhase == .starting,
           elapsed < Constants.verificationHardLimit,
           let lastCandidateSampleAt,
           now.timeIntervalSince(lastCandidateSampleAt) < Constants.verificationCandidateFreshness {
            return false
        }
        return true
    }

    /// Echeance de la verification : evaluee aussi a chaque livraison et a la
    /// reprise, la minuterie ne faisant que garantir l'arret si rien n'arrive.
    private func scheduleVerificationDeadline(after delay: TimeInterval = Constants.verificationWindow + 1) {
        verificationDeadlineWorkItem?.cancel()
        let workItem = DispatchWorkItem { [weak self] in
            self?.endVerificationIfExpired(context: "deadline")
        }
        verificationDeadlineWorkItem = workItem
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: workItem)
    }

    /// Une verification interrompue par l'arret du processus laisse sa date de
    /// debut : la duree GPS hors trajet est alors comptee au lancement suivant.
    private func recordInterruptedVerificationIfNeeded() {
        let raw = userDefaults.double(forKey: Constants.verificationStartedAtKey)
        guard raw > 0 else { return }
        userDefaults.removeObject(forKey: Constants.verificationStartedAtKey)
        let seconds = max(0, Int(Date().timeIntervalSince1970 - raw))
        ViimDiagnostics.log("location.continuous.offTrip interrupted=true secondsUpperBound=\(seconds)")
    }

    private func endVerificationIfExpired(context: String) {
        guard isMonitoring,
              Self.shouldEndVerification(
                  tripPhase: tripPhase,
                  hasActiveTrip: activeTrip != nil,
                  monitoringStartedAt: monitoringStartedAt,
                  lastCandidateSampleAt: candidateSamples.last?.timestamp,
                  now: Date()
              ) else {
            if isMonitoring, tripPhase == .starting, verificationDeadlineWorkItem == nil || context == "deadline" {
                scheduleVerificationDeadline(after: Constants.verificationCandidateFreshness)
            }
            return
        }
        if tripPhase == .starting {
            resetStartCandidate(outcomeReason: "verificationExpired")
        }
        ViimDiagnostics.log("location.verification.stop reason=expired context=\(context)")
        stopMonitoring()
    }

    /// Lecture directe du reglage « Position exacte », independante de l'etat
    /// de collecte global (utilise par l'aide « Un trajet manque ? »).
    var isPreciseLocationAuthorized: Bool {
        manager.accuracyAuthorization == .fullAccuracy
    }

    func requestAuthorization() {
        switch authorizationState {
        case .notDetermined:
            manager.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways, .denied, .restricted:
            break
        }
    }

    func requestBackgroundAuthorization() {
        switch authorizationState {
        case .authorizedWhenInUse:
            manager.requestAlwaysAuthorization()
        case .notDetermined:
            manager.requestWhenInUseAuthorization()
        case .authorizedAlways, .denied, .restricted:
            break
        }
    }

    func requestCurrentLocation() {
        guard authorizationState.canTrackLocation else {
            shouldRequestCurrentLocationAfterAuthorization = true
            requestAuthorization()
            return
        }

        shouldRequestCurrentLocationAfterAuthorization = false
        configureManager()
        ViimDiagnostics.log("location.requestCurrent state=\(authorizationState)")
        pendingContextRequest = !isMonitoring
        manager.requestLocation()
    }

    func prepareForForegroundUse() {
        // Appele aussi a la configuration : ne jamais pretendre etre au premier
        // plan lors d'une relance froide en arriere-plan.
        isAppInBackground = applicationStateProvider() == .background
        finishInactiveActiveTripIfNeeded()
        shouldMonitorAfterAuthorization = false
        configureManager()
        requestAuthorization()
        if canTrackInBackground {
            beginAlwaysServiceSessionIfNeeded()
            startPassiveWakeupMonitoringIfAllowed()
        } else {
            endAlwaysServiceSession()
            stopPassiveWakeupMonitoring()
            stopDepartureRegionMonitoring()
        }
        endVerificationIfExpired(context: "foreground")
        resumeContinuousUpdatesIfNeeded(context: "foreground")
        refreshCollectionReadiness(context: "foreground")
    }

    /// Reaffirmer la demande native apres une pause/reprise sans perdre le
    /// trajet en cours. Le booleen local ne prouve pas que le GPS livre encore.
    private func resumeContinuousUpdatesIfNeeded(context: String) {
        guard isMonitoring, authorizationState.canTrackLocation else { return }
        if isAppInBackground && !canTrackInBackground { return }
        configureManager()
        if activeTrip != nil {
            // Trajet demarre en arriere-plan puis app ouverte : c'est le seul
            // moment ou iOS autorise a ouvrir la session d'activite.
            beginTripActivitySessionIfNeeded()
        }
        manager.startUpdatingLocation()
        ViimDiagnostics.log("location.continuous.reassert context=\(context)")
    }

    /// Restaure les attentes de collecte sans dependre de la creation d'une
    /// vue. Cette methode est appelee au lancement, y compris lorsque Core
    /// Location relance Viim en arriere-plan apres une terminaison systeme.
    func restoreAutomaticTrackingSession() {
        configureManager()
        // Une zone relais heritee d'un processus termine en plein trajet est
        // conservee : sa sortie relance la detection (didExitRegion). Elle est
        // retiree au prochain arret du suivi continu.
        if canTrackInBackground {
            beginAlwaysServiceSessionIfNeeded()
            startPassiveWakeupMonitoringIfAllowed()
        } else {
            endAlwaysServiceSession()
            stopPassiveWakeupMonitoring()
            stopDepartureRegionMonitoring()
        }
        ViimDiagnostics.log("location.automaticSession.restored state=\(authorizationState) mode=\(trackingMode.rawValue)")
        refreshCollectionReadiness(context: "restore")
    }

    /// Une seule ligne, a chaque lancement, qui dit sans ambiguite si Viim
    /// PEUT capturer un trajet quand l'app n'est pas au premier plan.
    func refreshCollectionReadiness(context: String = "refresh") {
        let backgroundRefresh = backgroundRefreshStatusProvider()
        let effectiveAuthorization: LocationAuthorizationState = (
            trackingMode == .foregroundOnly && authorizationState == .authorizedAlways
        ) ? .authorizedWhenInUse : authorizationState
        let next = LocationCollectionReadiness.evaluate(
            authorization: effectiveAuthorization,
            hasFullAccuracy: manager.accuracyAuthorization == .fullAccuracy,
            backgroundRefresh: backgroundRefresh,
            passiveWakeupRequested: isPassiveWakeupMonitoring
        )
        collectionReadiness = next
        let healthEvent: CollectionHealthEventKind = next == .ready
            ? .trackingReady
            : .trackingNotReady
        if healthEvent != lastHealthReadinessEvent {
            recordCollectionHealth(healthEvent)
            lastHealthReadinessEvent = healthEvent
        }
        ViimDiagnostics.log(
            "location.readiness context=\(context) auth=\(authorizationState) "
            + "mode=\(trackingMode.rawValue) "
            + "state=\(next.rawValue) "
            + "precise=\(manager.accuracyAuthorization == .fullAccuracy) "
            + "backgroundRefresh=\(backgroundRefresh.rawValue) "
            + "passiveWakeupRequested=\(isPassiveWakeupMonitoring) "
            + "departureRegionConfirmed=\(departureRegionMonitoringConfirmed) "
            + "alwaysServiceSession=\(alwaysServiceSession != nil) "
            + "continuousMonitoring=\(isMonitoring) "
            + "gpsSessionSplit=\(carburantFeatureFlags.gpsSessionSplit)"
        )
    }

    func startMonitoring() {
        guard !isAppInBackground || canTrackInBackground else {
            ViimDiagnostics.log("location.start.blocked reason=backgroundWithoutAlways")
            return
        }
        shouldMonitorAfterAuthorization = true

        guard authorizationState.canTrackLocation else {
            isMonitoring = false
            ViimDiagnostics.log("location.start.requestAuthorization state=\(authorizationState)")
            requestAuthorization()
            return
        }

        guard !isMonitoring else {
            return
        }

        configureManager()
        if canTrackInBackground {
            beginAlwaysServiceSessionIfNeeded()
        }
        stopDepartureRegionMonitoring()
        manager.allowsBackgroundLocationUpdates = canTrackInBackground
        manager.startUpdatingLocation()
        isMonitoring = true
        let startedAt = Date()
        monitoringStartedAt = startedAt
        userDefaults.set(startedAt.timeIntervalSince1970, forKey: Constants.verificationStartedAtKey)
        tripBegunDuringMonitoring = false
        scheduleIdleMonitoringFailsafe()
        scheduleVerificationDeadline()
        ViimDiagnostics.log("location.start active authorization=\(authorizationState) mode=\(trackingMode.rawValue)")
    }

    func stopMonitoring(keepPassiveWakeups: Bool = true) {
        shouldMonitorAfterAuthorization = false
        idleStopWorkItem?.cancel()
        idleStopWorkItem = nil
        verificationDeadlineWorkItem?.cancel()
        verificationDeadlineWorkItem = nil
        userDefaults.removeObject(forKey: Constants.verificationStartedAtKey)
        manager.stopUpdatingLocation()
        manager.allowsBackgroundLocationUpdates = false
        releaseTripVisibility()
        clearPublishedSpeed()
        if isMonitoring, !tripBegunDuringMonitoring, let monitoringStartedAt {
            ViimDiagnostics.log("location.continuous.offTrip seconds=\(Int(Date().timeIntervalSince(monitoringStartedAt)))")
        }
        isMonitoring = false
        monitoringStartedAt = nil
        ViimDiagnostics.log("location.stop phase=\(tripPhase)")
        if activeTrip != nil {
            endTripAtLastMovingSample()
        } else {
            resetDetectionState()
        }

        if keepPassiveWakeups && canTrackInBackground {
            startPassiveWakeupMonitoringIfAllowed()
            startDepartureRegionMonitoringIfAllowed()
        } else {
            stopPassiveWakeupMonitoring()
            stopDepartureRegionMonitoring()
            endAlwaysServiceSession()
        }
    }

    func finishActiveTripAfterStationaryMotion() {
        guard let activeTrip else {
            return
        }

        let endedAt = Self.endDateForStationaryFinalization(activeTrip: activeTrip)
        let duration = endedAt.timeIntervalSince(activeTrip.startedAt)
        guard Self.shouldPersistTripAfterStationaryMotion(distanceMeters: activeTrip.distanceMeters, duration: duration) else {
            ViimDiagnostics.log("trip.finish.motionStop shortClosed distanceMeters=\(Int(activeTrip.distanceMeters)) durationSec=\(Int(duration))")
            endTrip(endedAt: endedAt)
            stopMonitoring(keepPassiveWakeups: canTrackInBackground)
            return
        }

        ViimDiagnostics.log("trip.finish.motionStop distanceMeters=\(Int(activeTrip.distanceMeters)) durationSec=\(Int(duration))")
        endTrip(endedAt: endedAt)
        stopMonitoring(keepPassiveWakeups: canTrackInBackground)
    }

    static func shouldPersistTripAfterStationaryMotion(
        distanceMeters: CLLocationDistance,
        duration: TimeInterval
    ) -> Bool {
        distanceMeters >= Constants.minimumPersistedTripDistanceMeters &&
            duration >= Constants.minimumPersistedTripDuration
    }

    static func endDateForStationaryFinalization(activeTrip: ActiveDetectedTrip) -> Date {
        activeTrip.lastMovingAt
    }

    static func shouldFinalizeInactiveTrip(activeTrip: ActiveDetectedTrip, now: Date) -> Bool {
        now.timeIntervalSince(activeTrip.lastUpdatedAt) >= Constants.stopSustainedDuration
    }

    /// Core Motion peut rester en mode "automotive" lorsque le telephone ne
    /// bouge plus. Apres cinq minutes sans aucune preuve GPS de mouvement, le
    /// GPS devient la source d'autorite pour terminer le trajet.
    static func shouldFinalizeDespiteMotionMovement(
        hasActiveTrip: Bool,
        currentSpeedKmh: Double,
        lastMovementEvidenceAt: Date?,
        now: Date
    ) -> Bool {
        guard hasActiveTrip,
              currentSpeedKmh <= Constants.stopSpeedThresholdKmh,
              let lastMovementEvidenceAt else {
            return false
        }
        return now.timeIntervalSince(lastMovementEvidenceAt) >= Constants.stopSustainedDuration
    }

    var shouldFinalizeDespiteMotionMovement: Bool {
        Self.shouldFinalizeDespiteMotionMovement(
            hasActiveTrip: activeTrip != nil,
            currentSpeedKmh: currentSpeedKmh,
            lastMovementEvidenceAt: lastMovementEvidenceAt,
            now: Date()
        )
    }

    static func shouldBeginTripFromCandidateSamples(
        _ samples: [LocationSample],
        vehicleType: VehicleType
    ) -> Bool {
        let validSamples = TripMetricsCalculator.validRouteSamples(from: samples)
        guard let firstTimestamp = validSamples.first?.timestamp,
              let lastTimestamp = validSamples.last?.timestamp,
              validSamples.count >= TripReliabilityRules.minimumValidRoutePoints else {
            return false
        }

        // Meme regle que distanceMetric : un segment aberrant est saute, il
        // n'annule plus le demarrage du trajet entier.
        let analysis = TripMetricsCalculator.distanceAnalysis(
            samples: validSamples,
            vehicleType: vehicleType
        )
        let elapsed = lastTimestamp.timeIntervalSince(firstTimestamp)

        // Les traces reelles du 15 juillet montrent des rafales coherentes de
        // 3 points sur 9-10 s avant suspension iOS. Une telle rafale est une
        // preuve de conduite suffisante si la distance ET au moins deux
        // vitesses GPS fiables concordent. La passer immediatement en trajet
        // actif garantit que le journal durable survivra au prochain reveil.
        let reliableDrivingSpeedCount = validSamples.filter { sample in
            TripReliabilityRules.hasReliableMovementSpeed(sample) &&
                sample.speedKmh >= Constants.startSpeedThresholdKmh
        }.count
        if validSamples.count >= Constants.minimumStartCandidateSamples,
           elapsed >= Constants.minimumFastStartDuration,
           analysis.distanceMeters >= Constants.minimumStartCandidateDistanceMeters,
           reliableDrivingSpeedCount >= Constants.minimumFastStartReliableSpeedSamples {
            return true
        }

        if validSamples.count >= Constants.minimumStartCandidateSamples,
           elapsed >= Constants.startSustainedDuration,
           analysis.distanceMeters >= Constants.minimumStartCandidateDistanceMeters {
            return true
        }

        // En arriere-plan, iOS peut ne reveiller l'app que par changements
        // significatifs, environ toutes les quelques minutes. Deux points
        // precis, separes dans le temps et dans l'espace, prouvent mieux un
        // vrai trajet qu'une exigence de 3 points denses impossible a obtenir.
        return elapsed >= Constants.minimumSparseStartCandidateDuration &&
            analysis.distanceMeters >= Constants.minimumSparseStartCandidateDistanceMeters
    }

    static func shouldFinalizeInactiveTripBeforeIngest(
        activeTrip: ActiveDetectedTrip,
        incomingSample: LocationSample
    ) -> Bool {
        let gap = incomingSample.timestamp.timeIntervalSince(activeTrip.lastUpdatedAt)

        // Plafond dur : au-dela de ce silence, le point entrant appartient a
        // un autre trajet, meme s'il est rapide (voiture garee 2 h puis
        // nouveau depart). Sans cela, deux trajets fusionneraient.
        if gap >= Constants.hardInactivityGap {
            return true
        }

        return gap >= Constants.stopSustainedDuration &&
            incomingSample.speedKmh <= Constants.stopSpeedThresholdKmh
    }

    private func configureManager() {
        // L'arriere-plan silencieux exige le mode automatique + l'autorisation Always.
        // En mode app ouverte ou When In Use, Viim suit uniquement app au premier plan.
        // N'autoriser l'arriere-plan que pendant le GPS continu : laisse a
        // true au repos, iOS affiche l'indicateur de localisation (pastille
        // bleue) meme sans aucune mise a jour en cours. Les reveils passifs
        // (zone de depart, changements significatifs) n'en ont pas besoin.
        manager.allowsBackgroundLocationUpdates = canTrackInBackground && isMonitoring
        manager.pausesLocationUpdatesAutomatically = false
        // Fleche bleue uniquement pendant le GPS continu (transparence Apple
        // pour Always) ; jamais au repos.
        manager.showsBackgroundLocationIndicator = shouldShowTripIndicator
        manager.activityType = vehicleType == .velo ? .fitness : .otherNavigation
        manager.desiredAccuracy = batterySavingMode ? Constants.economyAccuracyMeters : Constants.normalAccuracyMeters
        manager.distanceFilter = batterySavingMode ? Constants.economyDistanceFilterMeters : Constants.normalDistanceFilterMeters
    }

    private func beginAlwaysServiceSessionIfNeeded() {
        guard #available(iOS 18.0, *),
              alwaysServiceSession == nil,
              canTrackInBackground else {
            return
        }

        alwaysServiceSession = alwaysServiceSessionFactory()
        if let session = alwaysServiceSession as? CLServiceSession {
            serviceDiagnosticsTask = Task {
                do {
                    for try await diagnostic in session.diagnostics {
                        guard !Task.isCancelled else { return }
                        ViimDiagnostics.log(
                            "location.serviceDiagnostic denied=\(diagnostic.authorizationDenied) globallyDenied=\(diagnostic.authorizationDeniedGlobally) restricted=\(diagnostic.authorizationRestricted) alwaysDenied=\(diagnostic.alwaysAuthorizationDenied) insufficientlyInUse=\(diagnostic.insufficientlyInUse) accuracyDenied=\(diagnostic.fullAccuracyDenied) sessionRequired=\(diagnostic.serviceSessionRequired) requestPending=\(diagnostic.authorizationRequestInProgress)"
                        )
                    }
                } catch {
                    if !Task.isCancelled {
                        ViimDiagnostics.log("location.serviceDiagnostic failed=true")
                    }
                }
            }
        }
        if alwaysServiceSession != nil {
            ViimDiagnostics.log("location.alwaysServiceSession.start")
        }
    }

    private func beginTripActivitySessionIfNeeded() {
        guard tripActivitySession == nil, canTrackInBackground else { return }
        // Apple : une nouvelle session ne peut etre ouverte qu'au premier plan.
        guard !isEffectivelyInBackground,
              applicationStateProvider() == .active else {
            ViimDiagnostics.log("location.tripActivitySession.unavailable reason=notActive")
            return
        }
        tripActivitySession = tripActivitySessionFactory()
        if tripActivitySession != nil {
            ViimDiagnostics.log("location.tripActivitySession.start appState=\(applicationStateProvider().rawValue)")
        }
    }

    private func endTripActivitySession() {
        guard let session = tripActivitySession else { return }
        if #available(iOS 17.0, *), let session = session as? CLBackgroundActivitySession {
            session.invalidate()
        }
        tripActivitySession = nil
        ViimDiagnostics.log("location.tripActivitySession.end")
    }

    var hasTripActivitySession: Bool { tripActivitySession != nil }

    /// Toute fin de trajet ou d'autorisation de fond retire fleche, session
    /// et zone relais, sans attendre un callback ulterieur.
    private func releaseTripVisibility() {
        manager.showsBackgroundLocationIndicator = false
        endTripActivitySession()
        stopTripRelayRegion()
    }

    /// `isAppInBackground` suit les phases de scene ; lors d'une relance froide
    /// en arriere-plan, un callback peut arriver avant la premiere phase.
    private var isEffectivelyInBackground: Bool {
        isAppInBackground || applicationStateProvider() == .background
    }

    /// Invariant unique de la fleche : trajet confirme, suivi continu, fond autorise.
    private var shouldShowTripIndicator: Bool {
        canTrackInBackground && isMonitoring && activeTrip != nil
    }

    private func endAlwaysServiceSession() {
        releaseTripVisibility()
        serviceDiagnosticsTask?.cancel()
        serviceDiagnosticsTask = nil
        guard #available(iOS 18.0, *) else {
            alwaysServiceSession = nil
            return
        }

        if let session = alwaysServiceSession as? CLServiceSession {
            session.invalidate()
        }
        alwaysServiceSession = nil
        ViimDiagnostics.log("location.alwaysServiceSession.end")
    }

    /// Vrai si un point recu (meme trop imprecis pour la route) prouve un
    /// deplacement reel : vitesse GPS au-dessus du seuil de demarrage, ou
    /// deplacement superieur a la marge d'imprecision des deux points.
    static func isMovementEvidence(
        previous: CLLocation?,
        current: CLLocation,
        now: Date
    ) -> Bool {
        guard current.horizontalAccuracy >= 0,
              isLocationTimestampFresh(
                current.timestamp,
                now: now,
                maximumAge: Constants.passiveWakeupMaximumAge
              ) else {
            return false
        }

        if Self.hasReliableReportedSpeed(current),
           current.speed * 3.6 >= Constants.startSpeedThresholdKmh {
            return true
        }

        guard let previous else {
            return false
        }

        let displacement = current.distance(from: previous)
        let accuracyMargin = max(current.horizontalAccuracy, max(previous.horizontalAccuracy, 0))
        return displacement >= max(Constants.passiveWakeupDistanceThresholdMeters, accuracyMargin)
    }

    static func shouldDeferIdleStop(lastMovementEvidenceAt: Date?, now: Date) -> Bool {
        guard let lastMovementEvidenceAt else {
            return false
        }
        return now.timeIntervalSince(lastMovementEvidenceAt) < Constants.idleMonitoringTimeout
    }

    static func isCandidateExpired(lastUpdatedAt: Date, now: Date) -> Bool {
        now.timeIntervalSince(lastUpdatedAt) >= Constants.candidateWindow
    }

    static func shouldDeferCandidateTimeout(lastUpdatedAt: Date?, now: Date) -> Bool {
        guard let lastUpdatedAt else {
            return false
        }
        return !isCandidateExpired(lastUpdatedAt: lastUpdatedAt, now: now)
    }

    static func shouldDeferStationaryStop(
        monitoringStartedAt: Date?,
        lastMovementEvidenceAt: Date?,
        now: Date
    ) -> Bool {
        if let monitoringStartedAt,
           now.timeIntervalSince(monitoringStartedAt) < Constants.idleMonitoringTimeout {
            return true
        }
        return shouldDeferIdleStop(lastMovementEvidenceAt: lastMovementEvidenceAt, now: now)
    }

    var shouldDeferStationaryStop: Bool {
        Self.shouldDeferStationaryStop(
            monitoringStartedAt: monitoringStartedAt,
            lastMovementEvidenceAt: lastMovementEvidenceAt,
            now: Date()
        )
    }

    private func registerMovementEvidence(_ location: CLLocation) {
        if Self.isMovementEvidence(previous: lastReceivedLocation, current: location, now: Date()) {
            lastMovementEvidenceAt = Date()
        }
        lastReceivedLocation = location
    }

    private func scheduleIdleMonitoringFailsafe() {
        idleStopWorkItem?.cancel()

        let workItem = DispatchWorkItem { [weak self] in
            guard let self, self.isMonitoring else {
                return
            }

            if self.activeTrip != nil || self.tripPhase == .stopping {
                self.scheduleIdleMonitoringFailsafe()
                return
            }

            if self.tripPhase == .starting {
                let now = Date()
                let lastCandidateUpdate = self.candidateSamples.last?.timestamp
                if Self.shouldDeferCandidateTimeout(lastUpdatedAt: lastCandidateUpdate, now: now) {
                    ViimDiagnostics.log("location.idleFailsafe.deferred candidate=durable")
                    self.scheduleIdleMonitoringFailsafe()
                    return
                }
                self.resetStartCandidate(outcomeReason: "armingTimeout")
                ViimDiagnostics.log("location.idleFailsafe.stop phase=starting")
                self.stopMonitoring()
                return
            }

            // Un deplacement recent prouve par n'importe quel point recu (meme
            // imprecis) signifie que l'utilisateur roule probablement : ne pas
            // couper le GPS en plein trajet quand iOS livre les points au
            // compte-gouttes.
            if Self.shouldDeferIdleStop(lastMovementEvidenceAt: self.lastMovementEvidenceAt, now: Date()) {
                ViimDiagnostics.log("location.idleFailsafe.deferred movementEvidence=recent")
                self.scheduleIdleMonitoringFailsafe()
                return
            }

            ViimDiagnostics.log("location.idleFailsafe.stop phase=\(self.tripPhase)")
            self.stopMonitoring()
        }

        idleStopWorkItem = workItem
        DispatchQueue.main.asyncAfter(
            deadline: .now() + Constants.idleMonitoringTimeout,
            execute: workItem
        )
    }

    private func startPassiveWakeupMonitoringIfAllowed() {
        guard canTrackInBackground else {
            if isPassiveWakeupMonitoring {
                manager.stopMonitoringSignificantLocationChanges()
                ViimDiagnostics.log("location.passiveWakeups.stop reason=modeOrAuthorization")
            }
            isPassiveWakeupMonitoring = false
            refreshCollectionReadiness(context: "passiveWakeupUnavailable")
            return
        }

        guard !isPassiveWakeupMonitoring else {
            return
        }

        manager.startMonitoringSignificantLocationChanges()
        isPassiveWakeupMonitoring = true
        ViimDiagnostics.log("location.passiveWakeups.start")
        refreshCollectionReadiness(context: "passiveWakeupStart")
    }

    private func stopPassiveWakeupMonitoring() {
        guard isPassiveWakeupMonitoring else {
            return
        }

        manager.stopMonitoringSignificantLocationChanges()
        isPassiveWakeupMonitoring = false
        ViimDiagnostics.log("location.passiveWakeups.stop")
        refreshCollectionReadiness(context: "passiveWakeupStop")
    }

    /// Arme une geofence de sortie autour du dernier point connu quand le GPS
    /// se coupe a l'idle. La sortie de zone relance l'app (meme terminee) des
    /// les premieres centaines de metres du prochain trajet, bien avant le
    /// changement significatif de cellule.
    /// Une zone de depart n'est armee qu'autour d'un point recent et precis :
    /// une position ancienne ou approximative ferait manquer le depart.
    static func isUsableDepartureAnchor(_ location: CLLocation, now: Date) -> Bool {
        location.horizontalAccuracy >= 0
            && location.horizontalAccuracy <= Constants.departureAnchorMaximumAccuracyMeters
            && now.timeIntervalSince(location.timestamp) <= Constants.departureAnchorMaximumAge
    }

    private func startDepartureRegionMonitoringIfAllowed() {
        guard canTrackInBackground else { return }
        let now = Date()
        let anchor = [lastReceivedLocation, lastAcceptedLocation, latestLocation]
            .compactMap { $0 }
            .filter { Self.isUsableDepartureAnchor($0, now: now) }
            .max { $0.timestamp < $1.timestamp }
        guard let center = anchor?.coordinate else {
            // Point ponctuel pour armer la zone ; il n'alimente pas la detection.
            if !isMonitoring, !pendingDepartureAnchor, authorizationState == .authorizedAlways {
                pendingDepartureAnchor = true
                pendingContextRequest = true
                ViimDiagnostics.log("location.departureRegion.anchorRequest reason=staleOrImprecise")
                manager.requestLocation()
            }
            return
        }
        pendingDepartureAnchor = false

        stopDepartureRegionMonitoring()
        let region = CLCircularRegion(
            center: center,
            radius: Constants.departureRegionRadiusMeters,
            identifier: Constants.departureRegionIdentifier
        )
        region.notifyOnExit = true
        region.notifyOnEntry = false
        manager.startMonitoring(for: region)
        departureRegion = region
        departureRegionMonitoringConfirmed = false
        ViimDiagnostics.log("location.departureRegion.start radius=\(Int(Constants.departureRegionRadiusMeters))")
    }

    private func stopDepartureRegionMonitoring() {
        var regionsToStop: [CLRegion] = []
        if let departureRegion {
            regionsToStop.append(departureRegion)
        }
        for region in manager.monitoredRegions where region.identifier == Constants.departureRegionIdentifier {
            if !regionsToStop.contains(where: { $0.identifier == region.identifier }) {
                regionsToStop.append(region)
            }
        }
        guard !regionsToStop.isEmpty else {
            return
        }
        for region in regionsToStop {
            manager.stopMonitoring(for: region)
        }
        self.departureRegion = nil
        departureRegionMonitoringConfirmed = false
        ViimDiagnostics.log("location.departureRegion.stop")
    }

    private func shouldPromotePassiveWakeupToContinuousMonitoring(_ locations: [CLLocation]) -> Bool {
        Self.shouldPromotePassiveWakeup(
            locations: locations,
            lastKnownLocation: lastAcceptedLocation,
            now: Date()
        )
    }

    static func shouldPromotePassiveWakeup(
        locations: [CLLocation],
        lastKnownLocation: CLLocation?,
        now: Date
    ) -> Bool {
        for location in locations {
            guard location.horizontalAccuracy >= 0,
                  isLocationTimestampFresh(
                    location.timestamp,
                    now: now,
                    maximumAge: Constants.passiveWakeupMaximumAge
                  ) else {
                continue
            }

            if Self.hasReliableReportedSpeed(location),
               location.speed * 3.6 >= Constants.startSpeedThresholdKmh {
                return true
            }

            guard let lastKnownLocation else {
                // Relance a froid : aucune position de reference en memoire. Le reveil
                // par changement significatif implique deja un deplacement (~500 m),
                // donc on promeut et on laisse le failsafe d'inactivite couper le GPS
                // si aucun trajet ne demarre.
                return true
            }

            let displacement = location.distance(from: lastKnownLocation)
            let accuracyMargin = max(location.horizontalAccuracy, Constants.maximumHorizontalAccuracyMeters)
            if displacement >= max(Constants.passiveWakeupDistanceThresholdMeters, accuracyMargin) {
                return true
            }
        }

        return false
    }

    private func ingest(_ location: CLLocation) {
        guard isUsable(location) else {
            return
        }

        let speedKmh = resolvedSpeedKmh(for: location)
        let sample = LocationSample(location: location, speedKmh: speedKmh)

        if let activeTrip,
           Self.shouldFinalizeInactiveTripBeforeIngest(activeTrip: activeTrip, incomingSample: sample) {
            ViimDiagnostics.log("trip.finish.inactive distanceMeters=\(Int(activeTrip.distanceMeters)) samples=\(activeTrip.sampleCount)")
            endTrip(endedAt: Self.endDateForStationaryFinalization(activeTrip: activeTrip))
        }

        if latestLocation == nil || location.timestamp >= latestLocation!.timestamp {
            latestLocation = location
            if Self.isPublishedSpeedFresh(lastUpdateAt: location.timestamp, now: sample.receivedAt) {
                publishCurrentSpeed(speedKmh, at: location.timestamp)
            } else {
                clearPublishedSpeed()
            }
        }
        updateTripDetection(with: sample, location: location)
        lastAcceptedLocation = location
    }

    private func isUsable(_ location: CLLocation) -> Bool {
        guard location.horizontalAccuracy >= 0,
              location.horizontalAccuracy <= Constants.maximumHorizontalAccuracyMeters else {
            return false
        }

        return Self.isLocationTimestampFresh(
            location.timestamp,
            now: Date(),
            maximumAge: Constants.maximumLocationAge
        )
    }

    static func isPublishedSpeedFresh(
        lastUpdateAt: Date?,
        now: Date,
        maximumAge: TimeInterval = Constants.publishedSpeedMaximumAge
    ) -> Bool {
        guard let lastUpdateAt else { return false }
        let age = now.timeIntervalSince(lastUpdateAt)
        return age >= 0 && age < maximumAge
    }

    private func publishCurrentSpeed(_ speedKmh: Double, at receivedAt: Date) {
        speedStaleWorkItem?.cancel()
        lastPublishedSpeedAt = receivedAt
        currentSpeedKmh = speedKmh
        isCurrentSpeedFresh = true

        let workItem = DispatchWorkItem { [weak self] in
            guard let self,
                  self.lastPublishedSpeedAt == receivedAt,
                  !Self.isPublishedSpeedFresh(lastUpdateAt: receivedAt, now: Date()) else {
                return
            }
            self.clearPublishedSpeed()
        }
        speedStaleWorkItem = workItem
        DispatchQueue.main.asyncAfter(
            deadline: .now() + max(0, Constants.publishedSpeedMaximumAge - Date().timeIntervalSince(receivedAt)),
            execute: workItem
        )
    }

    private func clearPublishedSpeed() {
        speedStaleWorkItem?.cancel()
        speedStaleWorkItem = nil
        lastPublishedSpeedAt = nil
        currentSpeedKmh = 0
        isCurrentSpeedFresh = false
    }

    static func isLocationTimestampFresh(
        _ timestamp: Date,
        now: Date,
        maximumAge: TimeInterval
    ) -> Bool {
        let age = now.timeIntervalSince(timestamp)
        return age >= -Constants.maximumFutureLocationSkew && age <= maximumAge
    }

    static func hasReliableReportedSpeed(_ location: CLLocation) -> Bool {
        location.speed >= 0 &&
            TripReliabilityRules.isValidSpeedAccuracy(location.horizontalAccuracy) &&
            TripReliabilityRules.isValidReportedSpeedAccuracy(location.speedAccuracy)
    }

    static func resolvedSpeedKmh(
        for location: CLLocation,
        previousLocation: CLLocation?,
        vehicleType: VehicleType
    ) -> Double {
        if hasReliableReportedSpeed(location) {
            let reportedSpeedKmh = location.speed * 3.6
            guard reportedSpeedKmh.isFinite,
                  reportedSpeedKmh <= TripReliabilityRules.maximumReasonableSpeedKmh(for: vehicleType) else {
                return 0
            }
            return reportedSpeedKmh
        }

        guard let previousLocation else {
            return 0
        }

        let elapsed = location.timestamp.timeIntervalSince(previousLocation.timestamp)
        guard elapsed >= Constants.minimumDerivedSpeedInterval,
              elapsed <= Constants.maximumLocationAge else {
            return 0
        }

        let displacement = previousLocation.distance(from: location)
        let uncertainty = max(0, previousLocation.horizontalAccuracy) + max(0, location.horizontalAccuracy)
        guard displacement > uncertainty else {
            return 0
        }

        let derivedSpeedKmh = displacement / elapsed * 3.6
        guard derivedSpeedKmh.isFinite,
              derivedSpeedKmh <= TripReliabilityRules.maximumReasonableSpeedKmh(for: vehicleType) else {
            return 0
        }
        return max(0, derivedSpeedKmh)
    }

    private func resolvedSpeedKmh(for location: CLLocation) -> Double {
        Self.resolvedSpeedKmh(
            for: location,
            previousLocation: lastAcceptedLocation,
            vehicleType: vehicleType
        )
    }

    private func updateTripDetection(with sample: LocationSample, location: CLLocation) {
        if activeTrip != nil {
            appendActiveSample(sample, location: location)
            updateActiveTripStopDetection(with: sample)
            return
        }

        guard sample.speedKmh >= Constants.startSpeedThresholdKmh else {
            guard candidateTripID != nil else {
                tripPhase = .idle
                return
            }

            // Un point lent isole (feu rouge, vitesse GPS momentanement nulle)
            // ne doit pas effacer une tentative deja prouvee par un point en
            // mouvement. Le failsafe d'armement fermera la tentative si le
            // calme se confirme.
            candidateSamples.append(sample)
            trimCandidateSamples(now: sample.timestamp)
            journalCandidateSamples()
            evaluateStartCandidate(currentSample: sample, location: location)
            if activeTrip == nil {
                tripPhase = .starting
            }
            return
        }

        if aboveStartSpeedSince == nil {
            aboveStartSpeedSince = sample.timestamp
            candidateSamples = [sample]
            candidateTripID = UUID()
            journalCandidateSamples()
            if let candidateTripID {
                ViimDiagnostics.log("trip.capture.start id=\(candidateTripID.uuidString) source=location")
            }
            tripPhase = .starting
            return
        }

        candidateSamples.append(sample)
        trimCandidateSamples(now: sample.timestamp)
        journalCandidateSamples()
        evaluateStartCandidate(currentSample: sample, location: location)
        if activeTrip == nil {
            tripPhase = .starting
        }
    }

    private func evaluateStartCandidate(currentSample sample: LocationSample, location: CLLocation) {
        guard let startDate = aboveStartSpeedSince else {
            return
        }

        guard Self.shouldBeginTripFromCandidateSamples(candidateSamples, vehicleType: vehicleType) else {
            // Une tentative sparse reste ouverte pendant sa fenetre : iOS peut
            // livrer le second point plusieurs minutes apres le premier.
            if sample.timestamp.timeIntervalSince(startDate) < Constants.candidateWindow {
                return
            }
            ViimDiagnostics.log("trip.begin.candidateRejected samples=\(candidateSamples.count)")
            resetStartCandidate(outcomeReason: "candidateRejected")
            tripPhase = .idle
            return
        }
        beginTrip(startedAt: startDate, currentLocation: location)
    }

    private func updateActiveTripStopDetection(with sample: LocationSample) {
        guard sample.speedKmh <= Constants.stopSpeedThresholdKmh else {
            belowStopSpeedSince = nil
            tripPhase = .active
            return
        }

        if belowStopSpeedSince == nil {
            belowStopSpeedSince = sample.timestamp
            tripPhase = .stopping
            return
        }

        guard let stopStartDate = belowStopSpeedSince else {
            return
        }

        if sample.timestamp.timeIntervalSince(stopStartDate) >= Constants.stopSustainedDuration {
            endTripAtLastMovingSample()
        } else {
            tripPhase = .stopping
        }
    }

    private func beginTrip(startedAt: Date, currentLocation: CLLocation) {
        let distanceMeters = distanceMeters(in: candidateSamples)
        let trip = ActiveDetectedTrip(
            id: candidateTripID ?? UUID(),
            startedAt: startedAt,
            lastUpdatedAt: currentLocation.timestamp,
            lastMovingAt: currentLocation.timestamp,
            distanceMeters: distanceMeters,
            sampleCount: candidateSamples.count
        )

        routeSamples = candidateSamples
        activeTrip = trip
        lastRouteLocation = currentLocation
        journalStartTrip(trip, samples: routeSamples)
        resetStartCandidate(deleteJournal: false)
        belowStopSpeedSince = nil
        tripPhase = .active
        if !tripBegunDuringMonitoring, let monitoringStartedAt {
            ViimDiagnostics.log("location.verification.confirmed secondsBeforeTrip=\(Int(Date().timeIntervalSince(monitoringStartedAt)))")
        }
        tripBegunDuringMonitoring = true
        verificationDeadlineWorkItem?.cancel()
        verificationDeadlineWorkItem = nil
        userDefaults.removeObject(forKey: Constants.verificationStartedAtKey)
        recordCollectionHealth(.tripStarted)
        // Trajet confirme : fleche visible (transparence Apple) et session
        // d'activite si l'app est au premier plan. Jamais pendant une simple
        // verification, pour qu'un faux reveil au repos reste invisible.
        manager.showsBackgroundLocationIndicator = shouldShowTripIndicator
        beginTripActivitySessionIfNeeded()
        ViimDiagnostics.log("trip.begin samples=\(trip.sampleCount) distanceMeters=\(Int(trip.distanceMeters))")
    }

    private func appendActiveSample(_ sample: LocationSample, location: CLLocation) {
        routeSamples.append(sample)

        lastRouteLocation = location

        guard var activeTrip else {
            return
        }

        // Recalculer avec la meme regle a double chronologie que la
        // persistance. L'etat live ne peut ainsi ni compter un saut impossible,
        // ni perdre un segment rendu plausible par douze minutes de reception.
        activeTrip.distanceMeters = distanceMeters(in: routeSamples)
        activeTrip.lastUpdatedAt = sample.timestamp
        if sample.speedKmh > Constants.stopSpeedThresholdKmh {
            activeTrip.lastMovingAt = sample.timestamp
        }
        activeTrip.sampleCount = routeSamples.count
        self.activeTrip = activeTrip
        journalAppendSample(sample, to: activeTrip)
    }

    private func endTripAtLastMovingSample() {
        guard let activeTrip else {
            return
        }

        endTrip(endedAt: activeTrip.lastMovingAt)
    }

    private func endTrip(endedAt: Date) {
        guard let activeTrip else {
            return
        }

        lastCompletedTrip = CompletedDetectedTrip(
            id: activeTrip.id,
            startedAt: activeTrip.startedAt,
            endedAt: endedAt,
            distanceMeters: activeTrip.distanceMeters,
            sampleCount: activeTrip.sampleCount,
            observedDuration: Self.observedMovementDuration(samples: routeSamples)
        )
        ViimDiagnostics.log("trip.end distanceMeters=\(Int(activeTrip.distanceMeters)) samples=\(activeTrip.sampleCount)")

        self.activeTrip = nil
        lastRouteLocation = nil
        belowStopSpeedSince = nil
        tripPhase = .idle
        releaseTripVisibility()
    }

    private func finishInactiveActiveTripIfNeeded(now: Date = Date()) {
        guard let activeTrip,
              Self.shouldFinalizeInactiveTrip(activeTrip: activeTrip, now: now) else {
            return
        }

        ViimDiagnostics.log("trip.finish.inactive distanceMeters=\(Int(activeTrip.distanceMeters)) samples=\(activeTrip.sampleCount)")
        endTrip(endedAt: Self.endDateForStationaryFinalization(activeTrip: activeTrip))
    }

    private func trimCandidateSamples(now: Date) {
        candidateSamples.removeAll { sample in
            now.timeIntervalSince(sample.timestamp) > Constants.candidateWindow
        }
    }

    private func resetStartCandidate(
        deleteJournal: Bool = true,
        outcomeReason: String? = nil
    ) {
        let abandonedCandidateID = candidateTripID
        let abandonedSampleCount = candidateSamples.count
        aboveStartSpeedSince = nil
        candidateSamples.removeAll(keepingCapacity: true)
        candidateTripID = nil

        guard deleteJournal, let abandonedCandidateID else {
            return
        }
        if let outcomeReason {
            ViimDiagnostics.log(
                "trip.capture.outcome id=\(abandonedCandidateID.uuidString) status=rejected reason=\(outcomeReason) samples=\(abandonedSampleCount)"
            )
        }
        do {
            if let outcomeReason {
                try activeTripJournal?.finalizeTrip(
                    id: abandonedCandidateID,
                    status: "rejected",
                    reason: outcomeReason,
                    source: "location",
                    sampleCount: abandonedSampleCount
                )
                recordCollectionHealthOutcome(.rejected)
            } else {
                try activeTripJournal?.deleteTrip(id: abandonedCandidateID)
            }
        } catch {
            recordCollectionHealthFailure(.activeTripJournalWrite)
            ViimDiagnostics.log("trip.journal.candidate.cleanup.failed id=\(abandonedCandidateID.uuidString)")
        }
    }

    private func resetDetectionState() {
        activeTrip = nil
        lastRouteLocation = nil
        resetStartCandidate(outcomeReason: "monitoringStopped")
        belowStopSpeedSince = nil
        tripPhase = .idle
    }

    private func journalStartTrip(_ activeTrip: ActiveDetectedTrip, samples: [LocationSample]) {
        do {
            try activeTripJournal?.startTrip(activeTrip, vehicleType: vehicleType, samples: samples)
        } catch {
            recordCollectionHealthFailure(.activeTripJournalWrite)
            ViimDiagnostics.log("trip.journal.start.failed")
        }
    }

    private func journalCandidateSamples() {
        guard let candidateTripID else {
            return
        }
        do {
            try activeTripJournal?.saveCandidate(
                id: candidateTripID,
                vehicleType: vehicleType,
                samples: candidateSamples,
                distanceMeters: distanceMeters(in: candidateSamples)
            )
        } catch {
            recordCollectionHealthFailure(.activeTripJournalWrite)
            ViimDiagnostics.log("trip.journal.candidate.failed id=\(candidateTripID.uuidString)")
        }
    }

    private func journalAppendSample(_ sample: LocationSample, to activeTrip: ActiveDetectedTrip) {
        do {
            try activeTripJournal?.appendSample(sample, to: activeTrip, vehicleType: vehicleType)
        } catch {
            recordCollectionHealthFailure(.activeTripJournalWrite)
            ViimDiagnostics.log("trip.journal.append.failed")
        }
    }

    private func recordCollectionHealth(
        _ kind: CollectionHealthEventKind,
        at date: Date = Date()
    ) {
        do {
            try collectionHealthJournal?.append(
                CollectionHealthEvent(occurredAt: date, kind: kind),
                now: date
            )
        } catch {
            ViimDiagnostics.log("collection.health.append.failed kind=\(kind.rawValue)")
        }
    }

    private func recordCollectionHealthFailure(
        _ failure: CollectionHealthPersistenceFailure,
        at date: Date = Date()
    ) {
        do {
            try collectionHealthJournal?.append(
                .persistenceFailure(failure, at: date),
                now: date
            )
        } catch {
            ViimDiagnostics.log("collection.health.append.failed kind=persistenceFailure")
        }
    }

    private func recordCollectionHealthOutcome(
        _ outcome: CollectionHealthTripOutcome,
        at date: Date = Date()
    ) {
        do {
            try collectionHealthJournal?.append(.outcome(outcome, at: date), now: date)
        } catch {
            ViimDiagnostics.log("collection.health.append.failed kind=tripOutcome")
        }
    }

    private func distanceMeters(in samples: [LocationSample]) -> CLLocationDistance {
        let validSamples = TripMetricsCalculator.validRouteSamples(from: samples)
        return TripMetricsCalculator.distanceAnalysis(
            samples: validSamples,
            vehicleType: vehicleType
        ).distanceMeters
    }

    static func observedMovementDuration(samples: [LocationSample]) -> TimeInterval {
        guard let first = samples.first else {
            return 0
        }

        let lastMoving = samples.last { sample in
            sample.speedKmh > Constants.stopSpeedThresholdKmh
        } ?? samples.last
        guard let lastMoving else {
            return 0
        }

        let gpsDuration = lastMoving.timestamp.timeIntervalSince(first.timestamp)
        let receiptDuration = lastMoving.receivedAt.timeIntervalSince(first.receivedAt)
        return max(0, max(gpsDuration, receiptDuration))
    }
}

extension LocationService: CLLocationManagerDelegate {
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        authorizationState = LocationAuthorizationState(status: self.manager.authorizationStatus)
        configureManager()
        ViimDiagnostics.log("location.authorization state=\(authorizationState) mode=\(trackingMode.rawValue)")
        if canTrackInBackground {
            beginAlwaysServiceSessionIfNeeded()
        } else {
            endAlwaysServiceSession()
            stopDepartureRegionMonitoring()
            if isAppInBackground && isMonitoring {
                stopMonitoring(keepPassiveWakeups: false)
            }
        }
        if authorizationState == .denied || authorizationState == .restricted {
            stopMonitoring(keepPassiveWakeups: false)
            latestLocation = nil
        }
        startPassiveWakeupMonitoringIfAllowed()
        refreshCollectionReadiness(context: "authorizationChanged")

        if shouldRequestCurrentLocationAfterAuthorization, authorizationState.canTrackLocation {
            requestCurrentLocation()
        }

        if shouldMonitorAfterAuthorization, authorizationState.canTrackLocation, !isAppInBackground || canTrackInBackground {
            startMonitoring()
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        let receivedAt = Date()
        if isAppInBackground && !canTrackInBackground {
            ViimDiagnostics.log("location.background.ignored reason=foregroundOnlyOrWhenInUse")
            stopMonitoring(keepPassiveWakeups: false)
            return
        }
        if let previous = lastLocationBatchReceivedAt,
           receivedAt.timeIntervalSince(previous) > 30 {
            ViimDiagnostics.log(
                "location.deliveryGap seconds=\(Int(receivedAt.timeIntervalSince(previous))) count=\(locations.count) appState=\(UIApplication.shared.applicationState.rawValue) monitoring=\(isMonitoring) lowPower=\(ProcessInfo.processInfo.isLowPowerModeEnabled)"
            )
        }
        lastLocationBatchReceivedAt = receivedAt
        // Un point demande pour le contexte (meteo, prix) n'alimente ni la
        // detection de trajet ni la promotion en GPS continu.
        // Seul un point en mouvement echappe a ce routage : vitesse de depart,
        // ou deplacement mesure depuis une position connue. Un point immobile
        // sans reference ne relance jamais le GPS.
        if pendingContextRequest, !isMonitoring,
           !locations.contains(where: { isUsable($0) && $0.speed * 3.6 >= Constants.startSpeedThresholdKmh }),
           !(lastAcceptedLocation != nil && canTrackInBackground && shouldPromotePassiveWakeupToContinuousMonitoring(locations)) {
            pendingContextRequest = false
            if let fix = locations.filter(isUsable).max(by: { $0.timestamp < $1.timestamp }),
               latestLocation == nil || fix.timestamp >= latestLocation!.timestamp {
                latestLocation = fix
            }
            ViimDiagnostics.log("location.context.received count=\(locations.count)")
            if pendingDepartureAnchor, canTrackInBackground {
                startDepartureRegionMonitoringIfAllowed()
                pendingDepartureAnchor = false
            }
            return
        }
        pendingContextRequest = false
        let wasPassiveWakeup = !isMonitoring &&
            canTrackInBackground &&
            UIApplication.shared.applicationState != .active
        let isAutomaticCollection = isMonitoring || wasPassiveWakeup
        if isAutomaticCollection {
            recordCollectionHealth(.locationBatchReceived, at: receivedAt)
        }
        if wasPassiveWakeup {
            recordCollectionHealth(.passiveWakeupReceived, at: receivedAt)
        }
        if isAutomaticCollection, locations.contains(where: {
            isUsable($0) && Self.isPublishedSpeedFresh(lastUpdateAt: $0.timestamp, now: receivedAt)
        }) {
            recordCollectionHealth(.acceptedSample, at: receivedAt)
        }

        // Enregistre la preuve de mouvement sur TOUS les points recus, y
        // compris ceux trop imprecis pour la route : c'est ce qui empeche le
        // failsafe et l'arret stationnaire de couper le GPS en plein trajet
        // quand iOS ne livre que des points epars.
        locations.forEach(registerMovementEvidence)
        logDiagnosticsHeartbeatIfNeeded(locations: locations)

        if !isMonitoring, canTrackInBackground {
            if shouldPromotePassiveWakeupToContinuousMonitoring(locations) {
                ViimDiagnostics.log("location.passiveWakeup.promote count=\(locations.count)")
                startMonitoring()
            } else {
                ViimDiagnostics.log("location.passiveWakeup.ignored count=\(locations.count)")
            }
        }

        // L'echeance est evaluee avant d'ingerer : une minuterie retardee ne
        // doit pas laisser des points tardifs confirmer un trajet hors fenetre.
        let wasMonitoring = isMonitoring
        endVerificationIfExpired(context: "delivery")
        if wasMonitoring, !isMonitoring { return }
        locations.sorted { $0.timestamp < $1.timestamp }.forEach(ingest)
        endVerificationIfExpired(context: "delivery")
        if let latest = locations.max(by: { $0.timestamp < $1.timestamp }) {
            armTripRelayRegionIfNeeded(at: latest)
        }
    }

    /// Sans session d'activite (trajet detecte en arriere-plan), iOS espace
    /// les livraisons GPS. Une petite zone autour du dernier point, deplacee a
    /// chaque livraison, force un reveil a chaque sortie : aucune fleche au
    /// repos, la zone disparait des l'arret du suivi continu.
    private func armTripRelayRegionIfNeeded(at location: CLLocation) {
        guard isMonitoring, activeTrip != nil, canTrackInBackground, isEffectivelyInBackground,
              tripActivitySession == nil,
              location.horizontalAccuracy >= 0,
              location.horizontalAccuracy <= Constants.tripRelayMaximumAccuracyMeters else {
            return
        }
        if let current = tripRelayRegion {
            let center = CLLocation(latitude: current.center.latitude, longitude: current.center.longitude)
            guard location.distance(from: center) >= Constants.tripRelayRearmDistanceMeters else { return }
            manager.stopMonitoring(for: current)
        }
        let region = CLCircularRegion(
            center: location.coordinate,
            radius: Constants.tripRelayRadiusMeters,
            identifier: Constants.tripRelayRegionIdentifier
        )
        region.notifyOnExit = true
        region.notifyOnEntry = false
        manager.startMonitoring(for: region)
        tripRelayRegion = region
        ViimDiagnostics.log("location.tripRelay.arm")
    }

    private func stopTripRelayRegion() {
        var stopped = false
        if let tripRelayRegion {
            manager.stopMonitoring(for: tripRelayRegion)
            stopped = true
        }
        for region in manager.monitoredRegions where region.identifier == Constants.tripRelayRegionIdentifier {
            manager.stopMonitoring(for: region)
            stopped = true
        }
        tripRelayRegion = nil
        if stopped {
            ViimDiagnostics.log("location.tripRelay.stop")
        }
    }

    func locationManagerDidPauseLocationUpdates(_ manager: CLLocationManager) {
        ViimDiagnostics.log("location.systemPaused monitoring=\(isMonitoring)")
        resumeContinuousUpdatesIfNeeded(context: "systemPause")
    }

    func locationManagerDidResumeLocationUpdates(_ manager: CLLocationManager) {
        ViimDiagnostics.log("location.systemResumed monitoring=\(isMonitoring)")
    }

    func locationManager(_ manager: CLLocationManager, didExitRegion region: CLRegion) {
        if region.identifier == Constants.tripRelayRegionIdentifier {
            ViimDiagnostics.log("location.tripRelay.exit monitoring=\(isMonitoring)")
            if isMonitoring {
                tripRelayRegion = nil
                manager.stopMonitoring(for: region)
                // La zone suivante est armee a la prochaine livraison GPS.
                resumeContinuousUpdatesIfNeeded(context: "tripRelay")
            } else {
                // Relance apres terminaison en plein trajet : le brouillon a
                // ete recupere au lancement ; on reprend la detection comme
                // pour une sortie de zone de depart.
                stopTripRelayRegion()
                if UIApplication.shared.applicationState != .active {
                    recordCollectionHealth(.passiveWakeupReceived)
                }
                if canTrackInBackground {
                    startMonitoring()
                }
            }
            return
        }
        guard region.identifier == Constants.departureRegionIdentifier else {
            return
        }

        ViimDiagnostics.log("location.departureRegion.exit")
        if UIApplication.shared.applicationState != .active {
            recordCollectionHealth(.passiveWakeupReceived)
        }
        guard canTrackInBackground, !isMonitoring else {
            return
        }
        startMonitoring()
    }

    func locationManager(_ manager: CLLocationManager, didStartMonitoringFor region: CLRegion) {
        guard region.identifier == Constants.departureRegionIdentifier else {
            return
        }
        departureRegionMonitoringConfirmed = true
        ViimDiagnostics.log("location.departureRegion.confirmed")
        refreshCollectionReadiness(context: "departureRegionConfirmed")
    }

    func locationManager(
        _ manager: CLLocationManager,
        monitoringDidFailFor region: CLRegion?,
        withError error: Error
    ) {
        if region?.identifier == Constants.tripRelayRegionIdentifier {
            tripRelayRegion = nil
            ViimDiagnostics.log("location.tripRelay.failed")
            return
        }
        if region?.identifier == Constants.departureRegionIdentifier {
            departureRegionMonitoringConfirmed = false
        }
        ViimDiagnostics.log("location.departureRegion.failed region=\(region?.identifier ?? "nil")")
        refreshCollectionReadiness(context: "departureRegionFailed")
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        pendingContextRequest = false
        pendingDepartureAnchor = false
        let nsError = error as NSError
        if nsError.domain == kCLErrorDomain, nsError.code == CLError.denied.rawValue {
            // `kCLErrorDenied` peut signaler qu'une livraison est interdite
            // dans le contexte courant (par exemple app suspendue avec une
            // autorisation When In Use). Ce n'est pas une preuve que
            // l'utilisateur a retire l'autorisation. Le statut du manager est
            // la source de verite, comme dans le callback d'autorisation.
            authorizationState = LocationAuthorizationState(status: self.manager.authorizationStatus)
            shouldRequestCurrentLocationAfterAuthorization = false
            idleStopWorkItem?.cancel()
            idleStopWorkItem = nil
            verificationDeadlineWorkItem?.cancel()
            verificationDeadlineWorkItem = nil
            userDefaults.removeObject(forKey: Constants.verificationStartedAtKey)
            self.manager.stopUpdatingLocation()
            releaseTripVisibility()
            clearPublishedSpeed()
            isMonitoring = false
            monitoringStartedAt = nil

            if !canTrackInBackground {
                if isPassiveWakeupMonitoring {
                    self.manager.stopMonitoringSignificantLocationChanges()
                }
                isPassiveWakeupMonitoring = false
                stopDepartureRegionMonitoring()
                endAlwaysServiceSession()
            }

            configureManager()
            ViimDiagnostics.log("location.error code=denied authSnapshot=\(authorizationState)")
            refreshCollectionReadiness(context: "locationDeliveryDenied")
        }
    }

    private func logDiagnosticsHeartbeatIfNeeded(locations: [CLLocation], now: Date = Date()) {
        guard let newest = locations.max(by: { $0.timestamp < $1.timestamp }) else {
            return
        }
        if let lastDiagnosticsHeartbeatAt,
           now.timeIntervalSince(lastDiagnosticsHeartbeatAt) < 5 * 60 {
            return
        }
        lastDiagnosticsHeartbeatAt = now
        let age = max(0, now.timeIntervalSince(newest.timestamp))
        ViimDiagnostics.log(
            "location.heartbeat sampleAgeSec=\(Int(age)) "
            + "horizontalAccuracy=\(Int(newest.horizontalAccuracy.rounded())) "
            + "speedValid=\(newest.speed >= 0) "
            + "continuousMonitoring=\(isMonitoring) "
            + "passiveWakeupRequested=\(isPassiveWakeupMonitoring) "
            + "mode=\(trackingMode.rawValue)"
        )
    }
}
