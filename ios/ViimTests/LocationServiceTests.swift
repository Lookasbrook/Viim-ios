import CoreLocation
import XCTest
@testable import Viim

final class LocationServiceTests: XCTestCase {
    func testInitialUndeterminedCallbackDoesNotCancelPendingStartRequest() {
        let manager = LocationManagerSpy(authorizationStatus: .notDetermined)
        let service = LocationService(manager: manager, backgroundRefreshStatusProvider: { .available })
        service.startMonitoring()
        service.locationManagerDidChangeAuthorization(CLLocationManager())
        manager.authorizationStatus = .authorizedWhenInUse
        service.locationManagerDidChangeAuthorization(CLLocationManager())
        XCTAssertTrue(service.isMonitoring)
        XCTAssertTrue(manager.actions.contains(.startStandard))
    }

    func testDelayedGPSIsStoredButNeverPresentedAsLiveSpeedOrFreshCollection() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedWhenInUse)
        let journal = CollectionHealthJournalSpy()
        let service = LocationService(collectionHealthJournal: journal, manager: manager,
                                      backgroundRefreshStatusProvider: { .available })
        service.startMonitoring()
        let old = location(latitude: 45, longitude: -73, accuracy: 5, speedMps: 12,
                           timestamp: Date().addingTimeInterval(-300))
        service.locationManager(CLLocationManager(), didUpdateLocations: [old])
        XCTAssertFalse(service.isCurrentSpeedFresh)
        XCTAssertEqual(service.currentSpeedKmh, 0)
        XCTAssertEqual(service.latestLocation?.timestamp, old.timestamp)
        XCTAssertTrue(journal.events.contains { $0.kind == .locationBatchReceived })
        XCTAssertFalse(journal.events.contains { $0.kind == .acceptedSample })
    }

    func testUnorderedBatchKeepsNewestLivePosition() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedWhenInUse)
        let service = LocationService(manager: manager, backgroundRefreshStatusProvider: { .available })
        service.startMonitoring()
        let now = Date()
        let fresh = location(latitude: 45, longitude: -73, accuracy: 5, speedMps: 5, timestamp: now)
        let old = location(latitude: 45, longitude: -73, accuracy: 5, speedMps: 20,
                           timestamp: now.addingTimeInterval(-300))
        service.locationManager(CLLocationManager(), didUpdateLocations: [fresh, old])
        XCTAssertEqual(service.latestLocation?.timestamp, now)
        XCTAssertTrue(service.isCurrentSpeedFresh)
        XCTAssertEqual(service.currentSpeedKmh, 18, accuracy: 0.01)
        service.locationManager(CLLocationManager(), didUpdateLocations: [old])
        XCTAssertEqual(service.latestLocation?.timestamp, now)
        XCTAssertTrue(service.isCurrentSpeedFresh)
    }

    func testForegroundAndSystemPauseReassertActiveGPSWithoutRestartingIdleTracking() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedWhenInUse)
        let service = LocationService(manager: manager, backgroundRefreshStatusProvider: { .available })
        service.startMonitoring()
        manager.actions.removeAll()
        service.prepareForForegroundUse()
        service.locationManagerDidPauseLocationUpdates(CLLocationManager())
        XCTAssertEqual(manager.actions.filter { $0 == .startStandard }.count, 2)
        XCTAssertTrue(service.isMonitoring)
        service.stopMonitoring(keepPassiveWakeups: false)
        manager.actions.removeAll()
        service.locationManagerDidPauseLocationUpdates(CLLocationManager())
        XCTAssertFalse(manager.actions.contains(.startStandard))
    }

    func testRevokedPermissionStopsNativeMonitoringAndClearsLiveState() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let service = LocationService(manager: manager, backgroundRefreshStatusProvider: { .available })
        service.startMonitoring()
        manager.authorizationStatus = .denied
        service.locationManagerDidChangeAuthorization(CLLocationManager())
        XCTAssertFalse(service.isMonitoring)
        XCTAssertFalse(service.isPassiveWakeupMonitoring)
        XCTAssertFalse(service.hasAlwaysServiceSession)
        XCTAssertFalse(service.isCurrentSpeedFresh)
        XCTAssertNil(service.latestLocation)
        XCTAssertTrue(manager.actions.contains(.stopStandard))
    }

    func testPublishedSpeedFreshnessExpiresAndRejectsFutureReceiptTime() {
        let now = Date(timeIntervalSince1970: 2_000_000_000)

        XCTAssertTrue(LocationService.isPublishedSpeedFresh(lastUpdateAt: now, now: now, maximumAge: 15))
        XCTAssertTrue(LocationService.isPublishedSpeedFresh(lastUpdateAt: now, now: now.addingTimeInterval(14.9), maximumAge: 15))
        XCTAssertFalse(LocationService.isPublishedSpeedFresh(lastUpdateAt: now, now: now.addingTimeInterval(15), maximumAge: 15))
        XCTAssertFalse(LocationService.isPublishedSpeedFresh(lastUpdateAt: now.addingTimeInterval(1), now: now, maximumAge: 15))
        XCTAssertFalse(LocationService.isPublishedSpeedFresh(lastUpdateAt: nil, now: now, maximumAge: 15))
    }

    func testStoppingMonitoringClearsPublishedSpeedEvidence() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedWhenInUse)
        let service = LocationService(manager: manager, backgroundRefreshStatusProvider: { .available })
        let location = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 45, longitude: -73),
            altitude: 0,
            horizontalAccuracy: 5,
            verticalAccuracy: 5,
            course: 0,
            speed: 10,
            timestamp: Date()
        )

        service.startMonitoring()
        service.locationManager(CLLocationManager(), didUpdateLocations: [location])
        XCTAssertTrue(service.isCurrentSpeedFresh)

        service.stopMonitoring()

        XCTAssertFalse(service.isCurrentSpeedFresh)
        XCTAssertEqual(service.currentSpeedKmh, 0)
    }

    func testForegroundOneShotLocationDoesNotBecomeAutomaticCollectionEvidence() throws {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedWhenInUse)
        let healthJournal = CollectionHealthJournalSpy()
        let service = LocationService(
            collectionHealthJournal: healthJournal,
            manager: manager,
            backgroundRefreshStatusProvider: { .available }
        )
        let location = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 45, longitude: -73),
            altitude: 0,
            horizontalAccuracy: 5,
            verticalAccuracy: 5,
            timestamp: Date()
        )

        service.requestCurrentLocation()
        service.locationManager(CLLocationManager(), didUpdateLocations: [location])

        XCTAssertFalse(healthJournal.events.contains { $0.kind == .locationBatchReceived })
        XCTAssertFalse(healthJournal.events.contains { $0.kind == .acceptedSample })
    }

    func testAutomaticMonitoringRecordsAcceptedCollectionEvidence() throws {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedWhenInUse)
        let healthJournal = CollectionHealthJournalSpy()
        let service = LocationService(
            collectionHealthJournal: healthJournal,
            manager: manager,
            backgroundRefreshStatusProvider: { .available }
        )
        let location = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 45, longitude: -73),
            altitude: 0,
            horizontalAccuracy: 5,
            verticalAccuracy: 5,
            timestamp: Date()
        )

        service.startMonitoring()
        service.locationManager(CLLocationManager(), didUpdateLocations: [location])

        XCTAssertTrue(healthJournal.events.contains { $0.kind == .locationBatchReceived })
        XCTAssertTrue(healthJournal.events.contains { $0.kind == .acceptedSample })
    }

    func testLocationTimestampRejectsFutureSamplesBeyondClockTolerance() {
        let now = Date(timeIntervalSince1970: 2_000_000_000)

        XCTAssertTrue(
            LocationService.isLocationTimestampFresh(
                now.addingTimeInterval(5),
                now: now,
                maximumAge: 300
            )
        )
        XCTAssertFalse(
            LocationService.isLocationTimestampFresh(
                now.addingTimeInterval(6),
                now: now,
                maximumAge: 300
            )
        )
        XCTAssertFalse(
            LocationService.isLocationTimestampFresh(
                now.addingTimeInterval(-301),
                now: now,
                maximumAge: 300
            )
        )
    }
    func testReadinessRequiresEveryBackgroundPrerequisite() {
        XCTAssertEqual(
            LocationCollectionReadiness.evaluate(
                authorization: .authorizedAlways,
                hasFullAccuracy: true,
                backgroundRefresh: .available,
                passiveWakeupRequested: true
            ),
            .ready
        )
        XCTAssertEqual(
            LocationCollectionReadiness.evaluate(
                authorization: .authorizedWhenInUse,
                hasFullAccuracy: true,
                backgroundRefresh: .available,
                passiveWakeupRequested: true
            ),
            .foregroundOnly
        )
        XCTAssertEqual(
            LocationCollectionReadiness.evaluate(
                authorization: .authorizedAlways,
                hasFullAccuracy: false,
                backgroundRefresh: .available,
                passiveWakeupRequested: true
            ),
            .preciseLocationDisabled
        )
        XCTAssertEqual(
            LocationCollectionReadiness.evaluate(
                authorization: .authorizedAlways,
                hasFullAccuracy: true,
                backgroundRefresh: .denied,
                passiveWakeupRequested: true
            ),
            .backgroundRefreshDisabled
        )
        XCTAssertEqual(
            LocationCollectionReadiness.evaluate(
                authorization: .authorizedAlways,
                hasFullAccuracy: true,
                backgroundRefresh: .available,
                passiveWakeupRequested: false
            ),
            .passiveWakeupPending
        )
    }

    func testFreshPermissionFlowRequiresExplicitAlwaysAction() {
        let manager = LocationManagerSpy(authorizationStatus: .notDetermined)
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available }
        )
        let callbackManager = CLLocationManager()

        service.prepareForForegroundUse()
        XCTAssertEqual(manager.requestWhenInUseCallCount, 1)
        XCTAssertEqual(manager.requestAlwaysCallCount, 0)
        XCTAssertEqual(service.collectionReadiness, .permissionNotDetermined)

        manager.authorizationStatus = .authorizedWhenInUse
        service.locationManagerDidChangeAuthorization(callbackManager)
        XCTAssertEqual(service.collectionReadiness, .foregroundOnly)
        XCTAssertEqual(manager.requestAlwaysCallCount, 0)

        service.requestBackgroundAuthorization()
        XCTAssertEqual(manager.requestAlwaysCallCount, 1)

        manager.authorizationStatus = .authorizedAlways
        service.locationManagerDidChangeAuthorization(callbackManager)
        XCTAssertEqual(service.collectionReadiness, .ready)
        XCTAssertTrue(service.isPassiveWakeupMonitoring)
    }

    func testDeniedLocationErrorImmediatelyDegradesReadiness() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() }
        )

        service.prepareForForegroundUse()
        XCTAssertEqual(service.collectionReadiness, .ready)
        XCTAssertTrue(service.hasAlwaysServiceSession)
        XCTAssertFalse(manager.showsBackgroundLocationIndicator)
        XCTAssertEqual(manager.activityType, .otherNavigation)

        manager.authorizationStatus = .denied

        let deniedError = NSError(
            domain: kCLErrorDomain,
            code: CLError.denied.rawValue
        )
        service.locationManager(CLLocationManager(), didFailWithError: deniedError)

        XCTAssertEqual(service.authorizationState, .denied)
        XCTAssertEqual(service.collectionReadiness, .permissionDenied)
        XCTAssertFalse(service.hasAlwaysServiceSession)
        XCTAssertFalse(service.isPassiveWakeupMonitoring)
        XCTAssertFalse(manager.allowsBackgroundLocationUpdates)
    }

    func testDeniedLocationErrorPreservesActualWhenInUseAuthorization() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedWhenInUse)
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() }
        )

        service.prepareForForegroundUse()
        service.startMonitoring()
        XCTAssertTrue(service.isMonitoring)
        XCTAssertEqual(service.collectionReadiness, .foregroundOnly)

        let deniedError = NSError(
            domain: kCLErrorDomain,
            code: CLError.denied.rawValue
        )
        service.locationManager(CLLocationManager(), didFailWithError: deniedError)

        XCTAssertEqual(service.authorizationState, .authorizedWhenInUse)
        XCTAssertEqual(service.collectionReadiness, .foregroundOnly)
        XCTAssertFalse(service.isMonitoring)
        XCTAssertFalse(service.hasAlwaysServiceSession)
        XCTAssertFalse(service.isPassiveWakeupMonitoring)
        XCTAssertFalse(manager.allowsBackgroundLocationUpdates)
        XCTAssertTrue(manager.actions.contains(.stopStandard))
    }

    func testAlwaysDowngradeReleasesIdleBackgroundSessions() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() }
        )

        service.prepareForForegroundUse()
        XCTAssertTrue(service.hasAlwaysServiceSession)

        manager.authorizationStatus = .authorizedWhenInUse
        service.locationManagerDidChangeAuthorization(CLLocationManager())

        XCTAssertEqual(service.collectionReadiness, .foregroundOnly)
        XCTAssertFalse(service.hasAlwaysServiceSession)
        XCTAssertFalse(service.isPassiveWakeupMonitoring)
        XCTAssertFalse(manager.allowsBackgroundLocationUpdates)
    }

    func testLocationSampleCapturesAltitudeWithItsAccuracy() {
        let point = location(
            latitude: 12.3714,
            longitude: -1.5197,
            accuracy: 5,
            speedMps: 12,
            timestamp: Date(timeIntervalSince1970: 1_783_000_000)
        )

        let sample = LocationSample(location: point, speedKmh: point.speed * 3.6)

        XCTAssertEqual(sample.altitudeMeters, 300)
        XCTAssertEqual(sample.verticalAccuracy, 10)
    }

    func testStationaryFinalizationKeepsShortNoiseOut() {
        let shouldPersist = LocationService.shouldPersistTripAfterStationaryMotion(
            distanceMeters: 40,
            duration: 30
        )

        XCTAssertFalse(shouldPersist)
    }

    func testStationaryFinalizationRejectsDistanceWithoutMinimumDuration() {
        let shouldPersist = LocationService.shouldPersistTripAfterStationaryMotion(
            distanceMeters: 90,
            duration: 30
        )

        XCTAssertFalse(shouldPersist)
    }

    func testStationaryFinalizationRejectsDurationWithoutMinimumDistance() {
        let shouldPersist = LocationService.shouldPersistTripAfterStationaryMotion(
            distanceMeters: 40,
            duration: 70
        )

        XCTAssertFalse(shouldPersist)
    }

    func testStationaryFinalizationPersistsOnlyWhenDistanceAndDurationAreMeaningful() {
        let shouldPersist = LocationService.shouldPersistTripAfterStationaryMotion(
            distanceMeters: 90,
            duration: 70
        )

        XCTAssertTrue(shouldPersist)
    }

    func testCompletedTripUsesReceiptDurationWhenGpsTimestampsWereCompressed() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let trip = CompletedDetectedTrip(
            id: UUID(),
            startedAt: start,
            endedAt: start.addingTimeInterval(10),
            distanceMeters: 2_514,
            sampleCount: 11,
            observedDuration: 12 * 60
        )

        XCTAssertEqual(trip.duration, 12 * 60)
        XCTAssertNotNil(TripMetricsCalculator.durationMetric(completedTrip: trip).value)
    }

    func testStationaryFinalizationEndsAtLastMovingSample() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let activeTrip = ActiveDetectedTrip(
            id: UUID(),
            startedAt: start,
            lastUpdatedAt: start.addingTimeInterval(240),
            lastMovingAt: start.addingTimeInterval(120),
            distanceMeters: 900,
            sampleCount: 8
        )

        XCTAssertEqual(
            LocationService.endDateForStationaryFinalization(activeTrip: activeTrip),
            start.addingTimeInterval(120)
        )
    }

    func testInactiveTripCanBeFinalizedAfterSustainedLocationGap() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let activeTrip = ActiveDetectedTrip(
            id: UUID(),
            startedAt: start,
            lastUpdatedAt: start.addingTimeInterval(120),
            lastMovingAt: start.addingTimeInterval(100),
            distanceMeters: 900,
            sampleCount: 8
        )

        XCTAssertFalse(
            LocationService.shouldFinalizeInactiveTrip(
                activeTrip: activeTrip,
                now: start.addingTimeInterval(240)
            )
        )
        XCTAssertTrue(
            LocationService.shouldFinalizeInactiveTrip(
                activeTrip: activeTrip,
                now: start.addingTimeInterval(421)
            )
        )
    }

    func testStaleActiveTripIsNotFinalizedWhenIncomingPointIsStillMoving() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let activeTrip = ActiveDetectedTrip(
            id: UUID(),
            startedAt: start,
            lastUpdatedAt: start.addingTimeInterval(120),
            lastMovingAt: start.addingTimeInterval(120),
            distanceMeters: 900,
            sampleCount: 4
        )
        let incomingSample = sample(
            latitude: 12.3794,
            longitude: -1.5117,
            speedKmh: 18,
            timestamp: start.addingTimeInterval(500)
        )

        XCTAssertFalse(
            LocationService.shouldFinalizeInactiveTripBeforeIngest(
                activeTrip: activeTrip,
                incomingSample: incomingSample
            )
        )
    }

    func testStaleActiveTripFinalizesWhenIncomingPointIsStationary() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let activeTrip = ActiveDetectedTrip(
            id: UUID(),
            startedAt: start,
            lastUpdatedAt: start.addingTimeInterval(120),
            lastMovingAt: start.addingTimeInterval(120),
            distanceMeters: 900,
            sampleCount: 4
        )
        let incomingSample = sample(
            latitude: 12.3794,
            longitude: -1.5117,
            speedKmh: 0,
            timestamp: start.addingTimeInterval(500)
        )

        XCTAssertTrue(
            LocationService.shouldFinalizeInactiveTripBeforeIngest(
                activeTrip: activeTrip,
                incomingSample: incomingSample
            )
        )
    }

    func testStaleActiveTripFinalizesAfterHardGapEvenIfIncomingPointIsFast() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let activeTrip = ActiveDetectedTrip(
            id: UUID(),
            startedAt: start,
            lastUpdatedAt: start.addingTimeInterval(120),
            lastMovingAt: start.addingTimeInterval(120),
            distanceMeters: 900,
            sampleCount: 4
        )
        // Voiture garee 2 h, puis premier point rapide du trajet suivant :
        // l'ancien trajet doit etre cloture, pas fusionne avec le nouveau.
        let incomingSample = sample(
            latitude: 12.3794,
            longitude: -1.5117,
            speedKmh: 45,
            timestamp: start.addingTimeInterval(2 * 3_600)
        )

        XCTAssertTrue(
            LocationService.shouldFinalizeInactiveTripBeforeIngest(
                activeTrip: activeTrip,
                incomingSample: incomingSample
            )
        )
    }

    func testStartCandidateRequiresEnoughGpsSamples() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let shouldBegin = LocationService.shouldBeginTripFromCandidateSamples(
            [
                sample(latitude: 12.3714, longitude: -1.5197, speedKmh: 18, timestamp: start),
                sample(latitude: 12.3734, longitude: -1.5177, speedKmh: 18, timestamp: start.addingTimeInterval(35))
            ],
            vehicleType: .moto
        )

        XCTAssertFalse(shouldBegin)
    }

    func testSparseBackgroundCandidateStartsFromTwoPreciseDisplacedPoints() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let shouldBegin = LocationService.shouldBeginTripFromCandidateSamples(
            [
                sample(latitude: 12.3714, longitude: -1.5197, speedKmh: 18, timestamp: start),
                sample(latitude: 12.3754, longitude: -1.5157, speedKmh: 18, timestamp: start.addingTimeInterval(300))
            ],
            vehicleType: .moto
        )

        XCTAssertTrue(shouldBegin)
    }

    func testSparseBackgroundCandidateRejectsNearbyPoints() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let shouldBegin = LocationService.shouldBeginTripFromCandidateSamples(
            [
                sample(latitude: 12.3714, longitude: -1.5197, speedKmh: 18, timestamp: start),
                sample(latitude: 12.3716, longitude: -1.5195, speedKmh: 18, timestamp: start.addingTimeInterval(300))
            ],
            vehicleType: .moto
        )

        XCTAssertFalse(shouldBegin)
    }

    func testStartCandidateRejectsSpeedSpikeWithoutDistance() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let shouldBegin = LocationService.shouldBeginTripFromCandidateSamples(
            [
                sample(latitude: 12.3714, longitude: -1.5197, speedKmh: 18, timestamp: start),
                sample(latitude: 12.3714, longitude: -1.5197, speedKmh: 18, timestamp: start.addingTimeInterval(20)),
                sample(latitude: 12.3714, longitude: -1.5197, speedKmh: 18, timestamp: start.addingTimeInterval(40))
            ],
            vehicleType: .moto
        )

        XCTAssertFalse(shouldBegin)
    }

    func testStartCandidateRejectsImpossibleGpsJump() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let shouldBegin = LocationService.shouldBeginTripFromCandidateSamples(
            [
                sample(latitude: 12.3714, longitude: -1.5197, speedKmh: 18, timestamp: start),
                sample(latitude: 12.4714, longitude: -1.5197, speedKmh: 18, timestamp: start.addingTimeInterval(10)),
                sample(latitude: 12.4724, longitude: -1.5187, speedKmh: 18, timestamp: start.addingTimeInterval(40))
            ],
            vehicleType: .moto
        )

        XCTAssertFalse(shouldBegin)
    }

    func testDelayedBackgroundSegmentUsesReceiptTimeline() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let receivedStart = start.addingTimeInterval(1_000)
        let delayedSamples = [
            sample(
                latitude: 46.8915,
                longitude: -71.2137,
                speedKmh: 18,
                timestamp: start,
                receivedAt: receivedStart
            ),
            sample(
                latitude: 46.9027,
                longitude: -71.2137,
                speedKmh: 20,
                timestamp: start.addingTimeInterval(5),
                receivedAt: receivedStart.addingTimeInterval(360)
            ),
            sample(
                latitude: 46.9140,
                longitude: -71.2137,
                speedKmh: 22,
                timestamp: start.addingTimeInterval(10),
                receivedAt: receivedStart.addingTimeInterval(720)
            )
        ]

        XCTAssertTrue(
            LocationService.shouldBeginTripFromCandidateSamples(
                delayedSamples,
                vehicleType: .voiture
            )
        )
        XCTAssertGreaterThan(
            TripMetricsCalculator.distanceMetric(
                samples: delayedSamples,
                vehicleType: .voiture
            ).value ?? 0,
            2_000
        )
        XCTAssertEqual(
            LocationService.observedMovementDuration(samples: delayedSamples),
            720
        )
    }

    func testStartCandidateAcceptsCoherentSustainedMovement() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let shouldBegin = LocationService.shouldBeginTripFromCandidateSamples(
            [
                sample(latitude: 12.3714, longitude: -1.5197, speedKmh: 18, timestamp: start),
                sample(latitude: 12.3720, longitude: -1.5191, speedKmh: 18, timestamp: start.addingTimeInterval(20)),
                sample(latitude: 12.3726, longitude: -1.5185, speedKmh: 18, timestamp: start.addingTimeInterval(40))
            ],
            vehicleType: .moto
        )

        XCTAssertTrue(shouldBegin)
    }

    func testShortReliableDrivingBurstBecomesDurableTripBeforeIOSSuspension() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let shouldBegin = LocationService.shouldBeginTripFromCandidateSamples(
            [
                sample(latitude: 46.89150, longitude: -71.21370, speedKmh: 34, timestamp: start),
                sample(latitude: 46.89175, longitude: -71.21370, speedKmh: 34, timestamp: start.addingTimeInterval(3)),
                sample(latitude: 46.89200, longitude: -71.21370, speedKmh: 34, timestamp: start.addingTimeInterval(6)),
                sample(latitude: 46.89225, longitude: -71.21370, speedKmh: 34, timestamp: start.addingTimeInterval(9))
            ],
            vehicleType: .voiture
        )

        XCTAssertTrue(shouldBegin)
    }

    func testShortBurstRejectsUnreliableReportedSpeeds() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let samples = [0.0, 3.0, 6.0, 9.0].enumerated().map { index, offset in
            LocationSample(
                timestamp: start.addingTimeInterval(offset),
                latitude: 46.89150 + Double(index) * 0.00025,
                longitude: -71.21370,
                speedKmh: 4_388,
                horizontalAccuracy: 5,
                speedAccuracy: -1
            )
        }

        XCTAssertFalse(
            LocationService.shouldBeginTripFromCandidateSamples(samples, vehicleType: .voiture)
        )
    }

    func testStartCandidateSurvivesIsolatedGpsGlitch() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        // Points coherents avec un seul point aberrant au milieu : le glitch
        // est saute, le demarrage du trajet n'est plus annule.
        let shouldBegin = LocationService.shouldBeginTripFromCandidateSamples(
            [
                sample(latitude: 12.3714, longitude: -1.5197, speedKmh: 18, timestamp: start),
                sample(latitude: 12.3720, longitude: -1.5191, speedKmh: 18, timestamp: start.addingTimeInterval(15)),
                sample(latitude: 12.4900, longitude: -1.5191, speedKmh: 18, timestamp: start.addingTimeInterval(16)),
                sample(latitude: 12.3726, longitude: -1.5185, speedKmh: 18, timestamp: start.addingTimeInterval(30)),
                sample(latitude: 12.3732, longitude: -1.5179, speedKmh: 18, timestamp: start.addingTimeInterval(45))
            ],
            vehicleType: .moto
        )

        XCTAssertTrue(shouldBegin)
    }

    func testPassiveWakeupPromotesOnColdRelaunchWithoutReferenceLocation() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)
        // Relance a froid : fix cellulaire imprecis, vitesse inconnue, aucune
        // position de reference. Le reveil significatif implique un deplacement,
        // la promotion doit avoir lieu.
        let coarseWakeupFix = location(
            latitude: 12.3714,
            longitude: -1.5197,
            accuracy: 1_500,
            speedMps: -1,
            timestamp: now.addingTimeInterval(-30)
        )

        XCTAssertTrue(
            LocationService.shouldPromotePassiveWakeup(
                locations: [coarseWakeupFix],
                lastKnownLocation: nil,
                now: now
            )
        )
    }

    func testPassiveWakeupIgnoresStaleLocationsOnColdRelaunch() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)
        let staleFix = location(
            latitude: 12.3714,
            longitude: -1.5197,
            accuracy: 1_500,
            speedMps: -1,
            timestamp: now.addingTimeInterval(-3_600)
        )

        XCTAssertFalse(
            LocationService.shouldPromotePassiveWakeup(
                locations: [staleFix],
                lastKnownLocation: nil,
                now: now
            )
        )
    }

    func testPassiveWakeupPromotesOnReportedDrivingSpeed() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)
        let movingFix = location(
            latitude: 12.3714,
            longitude: -1.5197,
            accuracy: 50,
            speedMps: 12,
            timestamp: now.addingTimeInterval(-5)
        )

        XCTAssertTrue(
            LocationService.shouldPromotePassiveWakeup(
                locations: [movingFix],
                lastKnownLocation: nil,
                now: now
            )
        )
    }

    func testPassiveWakeupStaysQuietNearLastKnownLocation() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)
        let reference = location(
            latitude: 12.3714,
            longitude: -1.5197,
            accuracy: 10,
            speedMps: 0,
            timestamp: now.addingTimeInterval(-60)
        )
        // Fix precis a ~40 m de la reference, sans vitesse : pas de promotion.
        let nearbyFix = location(
            latitude: 12.37176,
            longitude: -1.5197,
            accuracy: 30,
            speedMps: -1,
            timestamp: now.addingTimeInterval(-10)
        )

        XCTAssertFalse(
            LocationService.shouldPromotePassiveWakeup(
                locations: [nearbyFix],
                lastKnownLocation: reference,
                now: now
            )
        )
    }

    func testPassiveWakeupPromotesOnRealDisplacementFromLastKnownLocation() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)
        let reference = location(
            latitude: 12.3714,
            longitude: -1.5197,
            accuracy: 10,
            speedMps: 0,
            timestamp: now.addingTimeInterval(-600)
        )
        // ~1.1 km de deplacement avec un fix a 150 m de precision : promotion.
        let displacedFix = location(
            latitude: 12.3814,
            longitude: -1.5197,
            accuracy: 150,
            speedMps: -1,
            timestamp: now.addingTimeInterval(-10)
        )

        XCTAssertTrue(
            LocationService.shouldPromotePassiveWakeup(
                locations: [displacedFix],
                lastKnownLocation: reference,
                now: now
            )
        )
    }

    func testMovementEvidenceFromReportedDrivingSpeed() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)
        let movingFix = location(
            latitude: 46.8915,
            longitude: -71.2137,
            accuracy: 40,
            speedMps: 12,
            timestamp: now.addingTimeInterval(-5)
        )

        XCTAssertTrue(
            LocationService.isMovementEvidence(previous: nil, current: movingFix, now: now)
        )
    }

    func testMovementEvidenceFromCoarseDisplacedFix() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)
        let previous = location(
            latitude: 46.8915,
            longitude: -71.2137,
            accuracy: 30,
            speedMps: -1,
            timestamp: now.addingTimeInterval(-320)
        )
        // ~2,2 km plus loin, fix imprecis (800 m) sans vitesse : cadence typique
        // des reveils significatifs quand l'app est suspendue. C'est une preuve
        // de deplacement, meme si le point est inutilisable pour la route.
        let displaced = location(
            latitude: 46.9115,
            longitude: -71.2137,
            accuracy: 800,
            speedMps: -1,
            timestamp: now.addingTimeInterval(-10)
        )

        XCTAssertTrue(
            LocationService.isMovementEvidence(previous: previous, current: displaced, now: now)
        )
    }

    func testNoMovementEvidenceFromCoarseJitterWithinAccuracyMargin() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)
        let previous = location(
            latitude: 46.8915,
            longitude: -71.2137,
            accuracy: 30,
            speedMps: -1,
            timestamp: now.addingTimeInterval(-120)
        )
        // ~400 m de deplacement apparent mais precision 1500 m : indiscernable
        // du bruit, pas une preuve de mouvement.
        let jitter = location(
            latitude: 46.8951,
            longitude: -71.2137,
            accuracy: 1_500,
            speedMps: -1,
            timestamp: now.addingTimeInterval(-10)
        )

        XCTAssertFalse(
            LocationService.isMovementEvidence(previous: previous, current: jitter, now: now)
        )
    }

    func testIdleStopDeferredWhileMovementEvidenceIsRecent() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)

        XCTAssertTrue(
            LocationService.shouldDeferIdleStop(
                lastMovementEvidenceAt: now.addingTimeInterval(-60),
                now: now
            )
        )
        XCTAssertFalse(
            LocationService.shouldDeferIdleStop(
                lastMovementEvidenceAt: now.addingTimeInterval(-600),
                now: now
            )
        )
        XCTAssertFalse(
            LocationService.shouldDeferIdleStop(lastMovementEvidenceAt: nil, now: now)
        )
    }

    func testStationaryStopIsDeferredDuringInitialArmingGraceWithoutGpsEvidence() {
        let startedAt = Date(timeIntervalSince1970: 1_783_000_000)

        XCTAssertTrue(
            LocationService.shouldDeferStationaryStop(
                monitoringStartedAt: startedAt,
                lastMovementEvidenceAt: nil,
                now: startedAt.addingTimeInterval(5)
            )
        )
    }

    func testStationaryStopIsAllowedAfterArmingGraceWithoutMovementEvidence() {
        let startedAt = Date(timeIntervalSince1970: 1_783_000_000)

        XCTAssertFalse(
            LocationService.shouldDeferStationaryStop(
                monitoringStartedAt: startedAt,
                lastMovementEvidenceAt: nil,
                now: startedAt.addingTimeInterval(181)
            )
        )
    }

    func testCandidateTimeoutWaitsForFullDurableRecoveryWindow() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)

        XCTAssertTrue(
            LocationService.shouldDeferCandidateTimeout(
                lastUpdatedAt: now.addingTimeInterval(-5 * 60),
                now: now
            )
        )
        XCTAssertFalse(
            LocationService.shouldDeferCandidateTimeout(
                lastUpdatedAt: now.addingTimeInterval(-15 * 60),
                now: now
            )
        )
    }

    func testInvalidReportedSpeedCannotCreateImpossibleDerivedSpeed() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)
        let previous = location(
            latitude: 46.8915,
            longitude: -71.2137,
            accuracy: 5,
            speedMps: 0,
            timestamp: start,
            speedAccuracy: 1
        )
        let invalidSpeedFix = location(
            latitude: 46.8915,
            longitude: -71.2137,
            accuracy: 5,
            speedMps: 1_219,
            timestamp: start.addingTimeInterval(9),
            speedAccuracy: -1
        )

        XCTAssertEqual(
            LocationService.resolvedSpeedKmh(
                for: invalidSpeedFix,
                previousLocation: previous,
                vehicleType: .voiture
            ),
            0
        )
    }

    func testAlwaysServiceSessionCoversBackgroundWithoutIndicatorAcrossIdleStops() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        var alwaysSessionCreationCount = 0
        let suiteName = "LocationServiceTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let service = LocationService(
            manager: manager,
            userDefaults: defaults,
            alwaysServiceSessionFactory: {
                alwaysSessionCreationCount += 1
                return NSObject()
            }
        )

        service.prepareForForegroundUse()

        XCTAssertEqual(alwaysSessionCreationCount, 1)
        XCTAssertTrue(service.hasAlwaysServiceSession)
        XCTAssertFalse(manager.allowsBackgroundLocationUpdates, "au repos, pas d'autorisation d'arriere-plan active")
        XCTAssertFalse(manager.showsBackgroundLocationIndicator)
        XCTAssertEqual(manager.activityType, .otherNavigation)
        XCTAssertEqual(manager.actions, [.startSignificant])

        manager.actions.removeAll()
        service.startMonitoring()

        XCTAssertEqual(manager.actions, [.startStandard])
        XCTAssertTrue(manager.allowsBackgroundLocationUpdates)
        XCTAssertTrue(service.isPassiveWakeupMonitoring)

        manager.actions.removeAll()
        service.stopMonitoring()

        XCTAssertEqual(manager.actions, [.stopStandard])
        XCTAssertFalse(manager.allowsBackgroundLocationUpdates)
        XCTAssertTrue(service.isPassiveWakeupMonitoring)
        XCTAssertTrue(service.hasAlwaysServiceSession)

        service.stopMonitoring(keepPassiveWakeups: false)

        XCTAssertEqual(manager.actions, [.stopStandard, .stopStandard, .stopSignificant])
        XCTAssertFalse(service.hasAlwaysServiceSession)
    }

    func testColdLaunchRestoreRecreatesAlwaysServiceSessionWithoutIndicator() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let suiteName = "LocationServiceTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let service = LocationService(
            manager: manager,
            userDefaults: defaults,
            alwaysServiceSessionFactory: { NSObject() }
        )

        service.restoreAutomaticTrackingSession()

        XCTAssertTrue(service.hasAlwaysServiceSession)
        XCTAssertFalse(manager.showsBackgroundLocationIndicator)
        XCTAssertFalse(manager.allowsBackgroundLocationUpdates, "relance au repos : pas de GPS continu")
    }

    func testGpsSessionSplitCannotDisableAlwaysReliabilitySession() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let suiteName = "LocationServiceTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let service = LocationService(
            manager: manager,
            userDefaults: defaults,
            carburantFeatureFlags: CarburantFeatureFlags(
                gpsSessionSplit: true,
                physicalFuelModel: false,
                transitClassifier: false
            ),
            alwaysServiceSessionFactory: { NSObject() }
        )

        service.prepareForForegroundUse()

        XCTAssertTrue(service.hasAlwaysServiceSession)
        XCTAssertEqual(manager.actions, [.startSignificant])

        manager.actions.removeAll()
        service.startMonitoring()

        XCTAssertTrue(service.hasAlwaysServiceSession)
        XCTAssertEqual(manager.actions, [.startStandard])

        manager.actions.removeAll()
        service.stopMonitoring()

        XCTAssertEqual(manager.actions, [.stopStandard])
        XCTAssertTrue(service.hasAlwaysServiceSession)
        XCTAssertTrue(service.isPassiveWakeupMonitoring)
    }

    func testGpsSessionSplitColdRestoreCreatesReliabilitySessionBeforeWakeup() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let suiteName = "LocationServiceTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let service = LocationService(
            manager: manager,
            userDefaults: defaults,
            carburantFeatureFlags: CarburantFeatureFlags(
                gpsSessionSplit: true,
                physicalFuelModel: false,
                transitClassifier: false
            ),
            alwaysServiceSessionFactory: { NSObject() }
        )
        let delegateManager = CLLocationManager()

        service.restoreAutomaticTrackingSession()
        XCTAssertTrue(service.hasAlwaysServiceSession)

        let wakeup = location(
            latitude: 12.3714,
            longitude: -1.5197,
            accuracy: 10,
            speedMps: 12,
            timestamp: Date()
        )
        service.locationManager(delegateManager, didUpdateLocations: [wakeup])

        XCTAssertTrue(service.hasAlwaysServiceSession)
        XCTAssertTrue(service.isMonitoring)
        XCTAssertTrue(manager.actions.contains(.startStandard))
    }

    func testWhenInUseRestoreDoesNotCreateBackgroundSession() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedWhenInUse)
        let suiteName = "LocationServiceTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let service = LocationService(
            manager: manager,
            userDefaults: defaults,
            alwaysServiceSessionFactory: { NSObject() }
        )

        service.restoreAutomaticTrackingSession()
        service.prepareForForegroundUse()

        XCTAssertFalse(service.hasAlwaysServiceSession)
        XCTAssertFalse(manager.allowsBackgroundLocationUpdates)
        XCTAssertFalse(service.isPassiveWakeupMonitoring)
    }

    func testGrantingAlwaysEnablesBackgroundServiceWithBluePillOnlyWhileTracking() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedWhenInUse)
        let suiteName = "LocationServiceTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let service = LocationService(
            manager: manager,
            userDefaults: defaults,
            alwaysServiceSessionFactory: { NSObject() }
        )

        service.prepareForForegroundUse()
        service.startMonitoring()
        XCTAssertFalse(service.hasAlwaysServiceSession)
        XCTAssertFalse(manager.allowsBackgroundLocationUpdates)
        XCTAssertFalse(manager.showsBackgroundLocationIndicator)

        manager.authorizationStatus = .authorizedAlways
        service.locationManagerDidChangeAuthorization(CLLocationManager())

        XCTAssertTrue(service.hasAlwaysServiceSession)
        XCTAssertTrue(manager.allowsBackgroundLocationUpdates)
        // Verification sans trajet confirme : aucune fleche ...
        XCTAssertFalse(manager.showsBackgroundLocationIndicator)
        XCTAssertTrue(service.isPassiveWakeupMonitoring)

        // ... et jamais au repos.
        service.stopMonitoring()
        XCTAssertFalse(manager.showsBackgroundLocationIndicator)
        XCTAssertFalse(manager.allowsBackgroundLocationUpdates)
    }

    func testDepartureRegionArmsOnIdleStopAndPromotesOnExit() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let suiteName = "LocationServiceTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let service = LocationService(
            manager: manager,
            userDefaults: defaults,
            alwaysServiceSessionFactory: { NSObject() }
        )
        let delegateManager = CLLocationManager()

        service.prepareForForegroundUse()
        service.startMonitoring()

        // Sans position connue, aucun armement possible.
        service.stopMonitoring()
        XCTAssertFalse(manager.actions.contains(.startRegion("viim.departure")))

        service.startMonitoring()
        let parked = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 12.3714, longitude: -1.5197),
            altitude: 0,
            horizontalAccuracy: 5,
            verticalAccuracy: 5,
            course: 0,
            speed: 0,
            timestamp: Date()
        )
        service.locationManager(delegateManager, didUpdateLocations: [parked])

        manager.actions.removeAll()
        service.stopMonitoring()

        XCTAssertEqual(manager.actions, [.stopStandard, .startRegion("viim.departure")])

        manager.actions.removeAll()
        let region = CLCircularRegion(
            center: parked.coordinate,
            radius: 150,
            identifier: "viim.departure"
        )
        service.locationManager(delegateManager, didExitRegion: region)

        // La sortie de zone relance la collecte GPS et desarme la geofence.
        XCTAssertEqual(manager.actions, [.stopRegion("viim.departure"), .startStandard])
        XCTAssertTrue(service.isMonitoring)
    }

    func testSustainedGpsStationarityOverridesNoisyMotionMovement() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)

        XCTAssertTrue(
            LocationService.shouldFinalizeDespiteMotionMovement(
                hasActiveTrip: true,
                currentSpeedKmh: 0,
                lastMovementEvidenceAt: now.addingTimeInterval(-6 * 60),
                now: now
            )
        )
        XCTAssertFalse(
            LocationService.shouldFinalizeDespiteMotionMovement(
                hasActiveTrip: true,
                currentSpeedKmh: 25,
                lastMovementEvidenceAt: now.addingTimeInterval(-6 * 60),
                now: now
            )
        )
        XCTAssertFalse(
            LocationService.shouldFinalizeDespiteMotionMovement(
                hasActiveTrip: true,
                currentSpeedKmh: 0,
                lastMovementEvidenceAt: now.addingTimeInterval(-60),
                now: now
            )
        )
    }

    func testWhenInUseTracksOnlyInForegroundAndStopsImmediatelyOnBackground() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedWhenInUse)
        let suiteName = "LocationServiceTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let service = LocationService(
            manager: manager,
            userDefaults: defaults,
            alwaysServiceSessionFactory: { NSObject() }
        )

        service.prepareForForegroundUse()
        XCTAssertFalse(manager.allowsBackgroundLocationUpdates)
        XCTAssertFalse(manager.showsBackgroundLocationIndicator)
        XCTAssertFalse(service.hasAlwaysServiceSession)

        service.startMonitoring()
        XCTAssertTrue(service.isMonitoring)
        XCTAssertEqual(manager.actions, [.startStandard])

        service.handleScenePhaseChanged(isBackground: true)
        XCTAssertFalse(service.isMonitoring)
        XCTAssertFalse(service.isPassiveWakeupMonitoring)
        XCTAssertEqual(manager.actions, [.startStandard, .stopStandard])
    }

    func testForegroundOnlyModeDisablesAllBackgroundSessionsEvenUnderAlways() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let suiteName = "LocationServiceTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let staleRegion = CLCircularRegion(
            center: CLLocationCoordinate2D(latitude: 12.3714, longitude: -1.5197),
            radius: 150,
            identifier: "viim.departure"
        )
        manager.trackedRegions.insert(staleRegion)

        let service = LocationService(
            manager: manager,
            userDefaults: defaults,
            alwaysServiceSessionFactory: { NSObject() }
        )

        service.prepareForForegroundUse()
        XCTAssertTrue(service.hasAlwaysServiceSession)
        XCTAssertTrue(service.isPassiveWakeupMonitoring)

        service.setTrackingMode(.foregroundOnly)

        XCTAssertEqual(service.trackingMode, .foregroundOnly)
        XCTAssertFalse(service.canTrackInBackground)
        XCTAssertFalse(service.hasAlwaysServiceSession)
        XCTAssertFalse(service.isPassiveWakeupMonitoring)
        XCTAssertFalse(manager.allowsBackgroundLocationUpdates)
        XCTAssertTrue(manager.actions.contains(.stopSignificant))
        XCTAssertTrue(manager.actions.contains(.stopRegion("viim.departure")))
        XCTAssertEqual(service.collectionReadiness, .foregroundOnly)

        service.startMonitoring()
        XCTAssertTrue(service.isMonitoring)
        service.handleScenePhaseChanged(isBackground: true)
        XCTAssertFalse(service.isMonitoring)
    }

    func testAlwaysVerificationWithoutTripSurvivesBackgroundUntilDeadline() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let suiteName = "LocationServiceTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let service = LocationService(
            manager: manager,
            userDefaults: defaults,
            alwaysServiceSessionFactory: { NSObject() }
        )
        service.prepareForForegroundUse()
        XCTAssertFalse(service.isMonitoring, "le premier plan au repos ne lance pas le GPS continu")
        XCTAssertFalse(manager.actions.contains(.startStandard))

        service.startMonitoring()
        XCTAssertTrue(service.isMonitoring)

        XCTAssertNotNil(defaults.object(forKey: "viim.location.verificationStartedAt"), "debut persiste pour la relance")

        service.handleScenePhaseChanged(isBackground: true)
        XCTAssertTrue(service.isMonitoring, "un depart peut encore se confirmer avant le premier point")
        XCTAssertFalse(manager.actions.contains(.stopStandard))

        service.stopMonitoring()
        XCTAssertNil(defaults.object(forKey: "viim.location.verificationStartedAt"))
        XCTAssertTrue(service.isPassiveWakeupMonitoring, "les reveils passifs restent armes")
    }

    func testDepartureAnchorMustBeRecentAndPrecise() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)
        func fix(accuracy: Double, age: TimeInterval) -> CLLocation {
            CLLocation(coordinate: CLLocationCoordinate2D(latitude: 12.37, longitude: -1.52), altitude: 0,
                       horizontalAccuracy: accuracy, verticalAccuracy: 5, timestamp: now.addingTimeInterval(-age))
        }
        XCTAssertTrue(LocationService.isUsableDepartureAnchor(fix(accuracy: 20, age: 30), now: now))
        XCTAssertFalse(LocationService.isUsableDepartureAnchor(fix(accuracy: 20, age: 600), now: now), "position ancienne")
        XCTAssertFalse(LocationService.isUsableDepartureAnchor(fix(accuracy: 500, age: 10), now: now), "position imprecise")
    }

    func testInterruptedVerificationIsClearedAtNextLaunch() {
        let suiteName = "LocationServiceTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(Date().addingTimeInterval(-300).timeIntervalSince1970, forKey: "viim.location.verificationStartedAt")

        _ = LocationService(manager: LocationManagerSpy(authorizationStatus: .authorizedAlways), userDefaults: defaults, alwaysServiceSessionFactory: { NSObject() })
        XCTAssertNil(defaults.object(forKey: "viim.location.verificationStartedAt"))
    }

    func testVerificationEndsAtWindowForIdleAndUnconfirmedCandidate() {
        let start = Date(timeIntervalSince1970: 1_783_000_000)

        XCTAssertFalse(LocationService.shouldEndVerification(
            tripPhase: .idle, hasActiveTrip: false, monitoringStartedAt: start, now: start.addingTimeInterval(60)
        ))
        XCTAssertTrue(LocationService.shouldEndVerification(
            tripPhase: .idle, hasActiveTrip: false, monitoringStartedAt: start, now: start.addingTimeInterval(121)
        ))
        XCTAssertTrue(LocationService.shouldEndVerification(
            tripPhase: .starting, hasActiveTrip: false, monitoringStartedAt: start, now: start.addingTimeInterval(121)
        ), "un candidat non confirme et sans point recent est abandonne a 120 s")
        XCTAssertFalse(LocationService.shouldEndVerification(
            tripPhase: .starting, hasActiveTrip: false, monitoringStartedAt: start,
            lastCandidateSampleAt: start.addingTimeInterval(70), now: start.addingTimeInterval(121)
        ), "un candidat encore alimente (points espaces) est prolonge")
        XCTAssertTrue(LocationService.shouldEndVerification(
            tripPhase: .starting, hasActiveTrip: false, monitoringStartedAt: start,
            lastCandidateSampleAt: start.addingTimeInterval(299), now: start.addingTimeInterval(301)
        ), "le prolongement est borne a 5 minutes")
        XCTAssertTrue(LocationService.shouldEndVerification(
            tripPhase: .idle, hasActiveTrip: false, monitoringStartedAt: start,
            lastCandidateSampleAt: start.addingTimeInterval(115), now: start.addingTimeInterval(121)
        ), "sans candidat, aucun prolongement")
        XCTAssertFalse(LocationService.shouldEndVerification(
            tripPhase: .starting, hasActiveTrip: false, monitoringStartedAt: start, now: start.addingTimeInterval(90)
        ))
        XCTAssertFalse(LocationService.shouldEndVerification(
            tripPhase: .active, hasActiveTrip: true, monitoringStartedAt: start, now: start.addingTimeInterval(600)
        ))
        XCTAssertFalse(LocationService.shouldEndVerification(
            tripPhase: .idle, hasActiveTrip: false, monitoringStartedAt: nil, now: start.addingTimeInterval(600)
        ))
    }

    func testForegroundUseDoesNotRequestAlwaysWithoutExplicitUserAction() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedWhenInUse)
        let service = LocationService(manager: manager)

        service.prepareForForegroundUse()
        service.prepareForForegroundUse()

        XCTAssertEqual(manager.requestAlwaysCallCount, 0)
    }

    func testForegroundUseDoesNotRequestAlwaysWhenAlreadyAlways() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let service = LocationService(manager: manager)

        service.prepareForForegroundUse()

        XCTAssertEqual(manager.requestAlwaysCallCount, 0)
    }

    func testForegroundUseDoesNotRequestAlwaysWhenLocationDenied() {
        let manager = LocationManagerSpy(authorizationStatus: .denied)
        let service = LocationService(manager: manager)

        service.prepareForForegroundUse()

        XCTAssertEqual(manager.requestAlwaysCallCount, 0)
    }

    func testCandidateExpiresOnlyAfterFullRecoveryWindow() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)

        XCTAssertFalse(
            LocationService.isCandidateExpired(
                lastUpdatedAt: now.addingTimeInterval(-60),
                now: now
            )
        )
        XCTAssertTrue(
            LocationService.isCandidateExpired(
                lastUpdatedAt: now.addingTimeInterval(-15 * 60),
                now: now
            )
        )
    }

    private func location(
        latitude: Double,
        longitude: Double,
        accuracy: Double,
        speedMps: Double,
        timestamp: Date,
        speedAccuracy: Double = 1
    ) -> CLLocation {
        CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: latitude, longitude: longitude),
            altitude: 300,
            horizontalAccuracy: accuracy,
            verticalAccuracy: 10,
            course: 0,
            courseAccuracy: 1,
            speed: speedMps,
            speedAccuracy: speedAccuracy,
            timestamp: timestamp
        )
    }

    private func sample(
        latitude: Double,
        longitude: Double,
        speedKmh: Double,
        timestamp: Date,
        receivedAt: Date? = nil
    ) -> LocationSample {
        LocationSample(
            timestamp: timestamp,
            latitude: latitude,
            longitude: longitude,
            speedKmh: speedKmh,
            horizontalAccuracy: 5,
            speedAccuracy: 1,
            receivedAt: receivedAt
        )
    }

    // MARK: - Continuite GPS en trajet (terrain 2026-12-10)

    private func relayFix(_ latitude: Double, at date: Date = Date()) -> CLLocation {
        CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: latitude, longitude: -71.2137),
            altitude: 0,
            horizontalAccuracy: 8,
            verticalAccuracy: 10,
            course: 0,
            speed: 14,
            timestamp: date
        )
    }

    /// Livre une suite de points a 50 km/h se terminant maintenant.
    private func driveUntilTripBegins(_ service: LocationService) {
        let now = Date()
        for step in 0..<24 {
            let date = now.addingTimeInterval(TimeInterval(step - 23) * 5)
            service.locationManager(
                CLLocationManager(),
                didUpdateLocations: [relayFix(46.8915 + Double(step) * 0.00063, at: date)]
            )
            if service.tripPhase == .active { return }
        }
    }

    func testVerificationAtRestShowsNoArrowAndOpensNoSession() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() },
            tripActivitySessionFactory: { NSObject() }
        )
        service.prepareForForegroundUse()
        service.startMonitoring()
        XCTAssertTrue(service.isMonitoring)
        XCTAssertFalse(service.hasTripActivitySession)
        XCTAssertFalse(manager.showsBackgroundLocationIndicator)
    }

    func testTripActivitySessionOpensForConfirmedForegroundTripAndEndsWithMonitoring() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() },
            tripActivitySessionFactory: { NSObject() }
        )
        service.prepareForForegroundUse()
        service.startMonitoring()
        driveUntilTripBegins(service)
        XCTAssertEqual(service.tripPhase, .active)
        XCTAssertTrue(service.hasTripActivitySession)
        XCTAssertTrue(manager.showsBackgroundLocationIndicator)

        service.stopMonitoring()
        XCTAssertFalse(service.hasTripActivitySession)
        XCTAssertFalse(manager.showsBackgroundLocationIndicator)
    }

    func testTripActivitySessionIsNeverCreatedFromBackground() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        var created = 0
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() },
            tripActivitySessionFactory: { created += 1; return NSObject() }
        )
        service.prepareForForegroundUse()
        service.handleScenePhaseChanged(isBackground: true)

        service.startMonitoring()
        driveUntilTripBegins(service)
        XCTAssertEqual(service.tripPhase, .active)
        XCTAssertFalse(service.hasTripActivitySession)
        XCTAssertEqual(created, 0)
        XCTAssertTrue(manager.showsBackgroundLocationIndicator)

        // Retrogradation d'autorisation : tout est retire immediatement.
        manager.authorizationStatus = .authorizedWhenInUse
        service.locationManagerDidChangeAuthorization(CLLocationManager())
        XCTAssertFalse(manager.showsBackgroundLocationIndicator)
        XCTAssertFalse(manager.monitoredRegions.contains { $0.identifier == "viim.tripRelay" })
    }

    func testInactiveAppNeverCreatesTripActivitySession() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        var created = 0
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() },
            tripActivitySessionFactory: { created += 1; return NSObject() },
            applicationStateProvider: { .inactive }
        )
        service.prepareForForegroundUse()
        service.startMonitoring()
        driveUntilTripBegins(service)
        XCTAssertEqual(service.tripPhase, .active)
        XCTAssertEqual(created, 0)
        XCTAssertFalse(service.hasTripActivitySession)
        XCTAssertTrue(manager.showsBackgroundLocationIndicator)
    }

    func testColdBackgroundLaunchIsTreatedAsBackground() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        var created = 0
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() },
            tripActivitySessionFactory: { created += 1; return NSObject() },
            applicationStateProvider: { .background }
        )
        // La configuration appelle prepareForForegroundUse meme lors d'une relance froide.
        service.prepareForForegroundUse()
        service.startMonitoring()
        driveUntilTripBegins(service)
        XCTAssertEqual(service.tripPhase, .active)
        XCTAssertEqual(created, 0)
        XCTAssertTrue(manager.monitoredRegions.contains { $0.identifier == "viim.tripRelay" })
    }

    func testIndicatorFollowsTripThroughReconfiguration() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() },
            tripActivitySessionFactory: { NSObject() },
            applicationStateProvider: { .background }
        )
        service.prepareForForegroundUse()
        service.startMonitoring()
        driveUntilTripBegins(service)
        service.setBatterySavingMode(true)
        XCTAssertTrue(manager.showsBackgroundLocationIndicator)

        service.stopMonitoring()
        service.setBatterySavingMode(false)
        XCTAssertFalse(manager.showsBackgroundLocationIndicator)
    }

    func testInheritedRelayRegionSurvivesRestoreAndItsExitRestartsDetection() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        manager.trackedRegions.insert(
            CLCircularRegion(center: CLLocationCoordinate2D(latitude: 46.89, longitude: -71.21), radius: 150, identifier: "viim.tripRelay")
        )
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() },
            tripActivitySessionFactory: { NSObject() }
        )
        service.restoreAutomaticTrackingSession()
        let inherited = try! XCTUnwrap(manager.monitoredRegions.first { $0.identifier == "viim.tripRelay" })

        service.locationManager(CLLocationManager(), didExitRegion: inherited)
        XCTAssertTrue(service.isMonitoring)
        XCTAssertFalse(manager.monitoredRegions.contains { $0.identifier == "viim.tripRelay" })
    }

    func testBackgroundTripArmsRelayRegionAndRemovesItAtStop() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() },
            tripActivitySessionFactory: { NSObject() }
        )
        service.prepareForForegroundUse()
        service.handleScenePhaseChanged(isBackground: true)
        service.startMonitoring()

        // Verification sans trajet confirme : pas de zone relais.
        service.locationManager(CLLocationManager(), didUpdateLocations: [relayFix(46.8800, at: Date().addingTimeInterval(-200))])
        XCTAssertFalse(manager.monitoredRegions.contains { $0.identifier == "viim.tripRelay" })

        driveUntilTripBegins(service)
        XCTAssertEqual(service.tripPhase, .active)
        XCTAssertTrue(manager.monitoredRegions.contains { $0.identifier == "viim.tripRelay" })

        // Moins de 100 m : la zone n'est pas deplacee.
        let armCount = manager.actions.filter { $0 == .startRegion("viim.tripRelay") }.count
        let relay = try! XCTUnwrap(manager.monitoredRegions.first { $0.identifier == "viim.tripRelay" } as? CLCircularRegion)
        let base = relay.center.latitude
        service.locationManager(CLLocationManager(), didUpdateLocations: [relayFix(base + 0.0003, at: Date().addingTimeInterval(1))])
        XCTAssertEqual(manager.actions.filter { $0 == .startRegion("viim.tripRelay") }.count, armCount)

        // Plus de 100 m : la zone suit le vehicule.
        service.locationManager(CLLocationManager(), didUpdateLocations: [relayFix(base + 0.0025, at: Date().addingTimeInterval(12))])
        XCTAssertEqual(manager.actions.filter { $0 == .startRegion("viim.tripRelay") }.count, armCount + 1)
        XCTAssertEqual(manager.monitoredRegions.filter { $0.identifier == "viim.tripRelay" }.count, 1)

        service.stopMonitoring()
        XCTAssertFalse(manager.monitoredRegions.contains { $0.identifier == "viim.tripRelay" })
    }

    func testForegroundTripDoesNotArmRelayRegion() {
        let manager = LocationManagerSpy(authorizationStatus: .authorizedAlways)
        let service = LocationService(
            manager: manager,
            backgroundRefreshStatusProvider: { .available },
            alwaysServiceSessionFactory: { NSObject() },
            tripActivitySessionFactory: { NSObject() }
        )
        service.prepareForForegroundUse()
        service.startMonitoring()
        service.locationManager(CLLocationManager(), didUpdateLocations: [relayFix(46.8915)])
        XCTAssertFalse(manager.monitoredRegions.contains { $0.identifier == "viim.tripRelay" })
    }

}

private final class CollectionHealthJournalSpy: CollectionHealthJournaling {
    private(set) var events: [CollectionHealthEvent] = []

    func load(now: Date) throws -> [CollectionHealthEvent] {
        events
    }

    func append(_ event: CollectionHealthEvent, now: Date) throws {
        events.append(event)
    }
}

private final class LocationManagerSpy: LocationManaging {
    enum Action: Equatable {
        case startStandard
        case stopStandard
        case startSignificant
        case stopSignificant
        case startRegion(String)
        case stopRegion(String)
    }

    weak var delegate: CLLocationManagerDelegate?
    var authorizationStatus: CLAuthorizationStatus
    var accuracyAuthorization: CLAccuracyAuthorization = .fullAccuracy
    var allowsBackgroundLocationUpdates = false
    var pausesLocationUpdatesAutomatically = true
    var showsBackgroundLocationIndicator = false
    var activityType: CLActivityType = .other
    var desiredAccuracy: CLLocationAccuracy = kCLLocationAccuracyBest
    var distanceFilter: CLLocationDistance = kCLDistanceFilterNone
    var trackedRegions: Set<CLRegion> = []
    var monitoredRegions: Set<CLRegion> { trackedRegions }
    var actions: [Action] = []
    var requestWhenInUseCallCount = 0
    var requestAlwaysCallCount = 0

    init(authorizationStatus: CLAuthorizationStatus) {
        self.authorizationStatus = authorizationStatus
    }

    func requestWhenInUseAuthorization() { requestWhenInUseCallCount += 1 }
    func requestAlwaysAuthorization() { requestAlwaysCallCount += 1 }
    func requestLocation() {}
    func startUpdatingLocation() { actions.append(.startStandard) }
    func stopUpdatingLocation() { actions.append(.stopStandard) }
    func startMonitoringSignificantLocationChanges() { actions.append(.startSignificant) }
    func stopMonitoringSignificantLocationChanges() { actions.append(.stopSignificant) }
    func startMonitoring(for region: CLRegion) {
        trackedRegions.insert(region)
        actions.append(.startRegion(region.identifier))
    }
    func stopMonitoring(for region: CLRegion) {
        trackedRegions.remove(region)
        actions.append(.stopRegion(region.identifier))
    }
}

@MainActor
final class PreventionRegionTests: XCTestCase {
    func testOuagadougouCoordinateIsClassifiedAsBurkina() {
        let ouagadougou = CLLocation(latitude: 12.3714, longitude: -1.5197)
        XCTAssertEqual(PreventionRegion.classify(location: ouagadougou), .burkina)
    }

    func testQuebecCoordinateIsClassifiedAsCanada() {
        let quebec = CLLocation(latitude: 46.8139, longitude: -71.2080)
        XCTAssertEqual(PreventionRegion.classify(location: quebec), .canada)
    }

    func testMontrealAndTorontoAreClassifiedAsCanada() {
        let montreal = CLLocation(latitude: 45.5019, longitude: -73.5674)
        let toronto = CLLocation(latitude: 43.6532, longitude: -79.3832)
        XCTAssertEqual(PreventionRegion.classify(location: montreal), .canada)
        XCTAssertEqual(PreventionRegion.classify(location: toronto), .canada)
    }

    func testParisCoordinateIsClassifiedOutsideKnownRegions() {
        let paris = CLLocation(latitude: 48.8566, longitude: 2.3522)
        XCTAssertEqual(PreventionRegion.classify(location: paris), .outsideKnownRegions)
    }

    func testBoboDioulassoCoordinateIsClassifiedAsBurkina() {
        let bobo = CLLocation(latitude: 11.1771, longitude: -4.2979)
        XCTAssertEqual(PreventionRegion.classify(location: bobo), .burkina)
    }

    func testMissingLocationIsClassifiedAsUnknown() {
        XCTAssertEqual(PreventionRegion.classify(location: nil), .unknown)
    }

    func testInvalidAccuracyIsClassifiedAsUnknown() {
        let invalid = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 12.3714, longitude: -1.5197),
            altitude: 0,
            horizontalAccuracy: -1,
            verticalAccuracy: -1,
            timestamp: Date()
        )
        XCTAssertEqual(PreventionRegion.classify(location: invalid), .unknown)
    }

    func testStaleOrVeryCoarseLocationIsClassifiedAsUnknown() {
        let now = Date(timeIntervalSince1970: 1_783_000_000)
        let stale = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 12.3714, longitude: -1.5197),
            altitude: 0,
            horizontalAccuracy: 25,
            verticalAccuracy: 25,
            timestamp: now.addingTimeInterval(-901)
        )
        let coarse = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 46.8139, longitude: -71.2080),
            altitude: 0,
            horizontalAccuracy: 20_000,
            verticalAccuracy: 25,
            timestamp: now
        )

        XCTAssertEqual(PreventionRegion.classify(location: stale, now: now), .unknown)
        XCTAssertEqual(PreventionRegion.classify(location: coarse, now: now), .unknown)
    }
}
