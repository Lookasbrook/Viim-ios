import CoreLocation
import Foundation

/// Resume de la dynamique reelle d'un trajet, derive des vitesses GPS
/// horodatees. Sert a moduler l'estimation carburant et a calculer les
/// scores de fluidite et d'eco-conduite : un meme kilometrage ne coute
/// pas pareil selon les variations de vitesse et le temps a tres basse vitesse.
struct DrivingDynamics: Equatable {
    /// Vitesse moyenne pendant les phases de deplacement (km/h).
    let meanMovingSpeedKmh: Double
    /// Fraction du temps analyse passee quasi a l'arret. L'etat moteur est inconnu.
    let idleRatio: Double
    /// Variations positives de vitesse GPS compatibles avec une acceleration franche.
    let hardAccelerationCount: Int
    /// Variations negatives de vitesse GPS compatibles avec un freinage brusque.
    let hardBrakingCount: Int
    /// RMS des accelerations positives (m/s2) : agressivite globale.
    let accelerationRms: Double
    /// Duree effectivement couverte par des paires d'echantillons valides.
    let analyzedDurationSec: Double
    /// Distance de reference pour normaliser les evenements.
    let distanceKm: Double
    /// Type de vehicule associe pour selectionner la courbe physique VSP.
    let vehicleType: VehicleType

    init(
        meanMovingSpeedKmh: Double,
        idleRatio: Double,
        hardAccelerationCount: Int,
        hardBrakingCount: Int,
        accelerationRms: Double,
        analyzedDurationSec: Double,
        distanceKm: Double,
        vehicleType: VehicleType = .voiture
    ) {
        self.meanMovingSpeedKmh = meanMovingSpeedKmh
        self.idleRatio = idleRatio
        self.hardAccelerationCount = hardAccelerationCount
        self.hardBrakingCount = hardBrakingCount
        self.accelerationRms = accelerationRms
        self.analyzedDurationSec = analyzedDurationSec
        self.distanceKm = distanceKm
        self.vehicleType = vehicleType
    }

    var abruptEventsPer10Km: Double? {
        guard distanceKm > 0.2 else {
            return nil
        }
        return Double(hardAccelerationCount + hardBrakingCount) / distanceKm * 10
    }

    /// Les valeurs de dynamique peuvent aussi provenir de trajets historiques.
    /// Refuser toute valeur incoherente evite qu'un NaN ou un snapshot corrompu
    /// contamine les litres et le cout persistants.
    var isUsableForFuelEstimate: Bool {
        meanMovingSpeedKmh.isFinite && meanMovingSpeedKmh >= 0 &&
            idleRatio.isFinite && (0...1).contains(idleRatio) &&
            hardAccelerationCount >= 0 && hardBrakingCount >= 0 &&
            accelerationRms.isFinite && accelerationRms >= 0 &&
            analyzedDurationSec.isFinite &&
            analyzedDurationSec >= DrivingDynamicsAnalyzer.minimumAnalyzedDuration &&
            distanceKm.isFinite && distanceKm > 0
    }
}

enum DrivingDynamicsAnalyzer {
    static let formulaVersion = "driving-dynamics-v3-interpolated"

    /// Seuils issus des standards telematiques assurantiels (m/s2).
    static let hardAccelerationThreshold = 2.5
    static let hardBrakingThreshold = -3.0
    /// Hysteresis : une paire legerement sous le seuil ne doit pas transformer
    /// une meme manoeuvre en plusieurs evenements selon la cadence GPS.
    private static let accelerationEpisodeReleaseThreshold = 1.0
    private static let brakingEpisodeReleaseThreshold = -1.0
    /// En dessous, le vehicule est considere quasi a l'arret par le GPS.
    static let idleSpeedThresholdKmh = 4.0
    /// Paires d'echantillons exploitables pour une derivee de vitesse.
    private static let minimumPairInterval: TimeInterval = 0.4
    private static let maximumPairInterval: TimeInterval = 8.0
    /// Couverture minimale pour publier une dynamique fiable.
    static let minimumAnalyzedDuration: TimeInterval = 60

    static func dynamics(
        samples: [LocationSample],
        vehicleType: VehicleType,
        distanceKm: Double
    ) -> DrivingDynamics? {
        dynamics(
            points: samples.map { ($0.timestamp, $0.speedKmh, $0.horizontalAccuracy, $0.speedAccuracy) },
            vehicleType: vehicleType,
            distanceKm: distanceKm,
            allowUnknownSpeedAccuracy: false
        )
    }

    /// Variante pour les trajets deja stockes : leurs points de trace ont
    /// deja passe le filtre qualite a l'enregistrement, mais les anciens
    /// encodages ne persistaient pas `speedAccuracy` (-1 au decodage). On
    /// l'accepte donc comme « inconnue » pour ne pas priver l'historique
    /// des scores de fluidite et de la consommation dynamique.
    static func dynamics(
        routePoints: [TripRoutePoint],
        vehicleType: VehicleType,
        distanceKm: Double
    ) -> DrivingDynamics? {
        dynamics(
            points: routePoints.map { ($0.timestamp, $0.speedKmh, $0.horizontalAccuracy, $0.speedAccuracy) },
            vehicleType: vehicleType,
            distanceKm: distanceKm,
            allowUnknownSpeedAccuracy: true
        )
    }

    private static func dynamics(
        points: [(timestamp: Date, speedKmh: Double, horizontalAccuracy: Double, speedAccuracy: Double)],
        vehicleType: VehicleType,
        distanceKm: Double,
        allowUnknownSpeedAccuracy: Bool
    ) -> DrivingDynamics? {
        let validPoints = points
            .filter { point in
                TripReliabilityRules.isValidSpeedAccuracy(point.horizontalAccuracy) &&
                    (TripReliabilityRules.isValidReportedSpeedAccuracy(point.speedAccuracy) ||
                        (allowUnknownSpeedAccuracy && point.speedAccuracy < 0)) &&
                    point.speedKmh.isFinite &&
                    point.speedKmh >= 0 &&
                    point.speedKmh <= TripReliabilityRules.maximumReasonableSpeedKmh(for: vehicleType)
            }
            .sorted { $0.timestamp < $1.timestamp }

        guard validPoints.count >= 2 else {
            return nil
        }

        // Traces denses : lissage Kalman 1D + RTS + seuils calibres par type de vehicule
        if validPoints.count >= KalmanTripFilter.minimumSamplesForKalman {
            let syntheticSamples = validPoints.map {
                LocationSample(
                    timestamp: $0.timestamp,
                    latitude: 0,
                    longitude: 0,
                    speedKmh: $0.speedKmh,
                    horizontalAccuracy: $0.horizontalAccuracy,
                    speedAccuracy: $0.speedAccuracy
                )
            }
            let kalman = KalmanTripFilter.filter(
                samples: syntheticSamples,
                vehicleType: vehicleType,
                allowUnknownSpeedAccuracyForDynamics: allowUnknownSpeedAccuracy
            )
            let params = ViimVNextModelBundle.shared?.params(for: vehicleType)
                ?? ViimKalmanVehicleParams.defaults(for: vehicleType)
            if let smoothed = kalmanDynamics(
                speeds: kalman.filteredSpeeds,
                vehicleType: vehicleType,
                distanceKm: distanceKm,
                params: params
            ) {
                return smoothed
            }
        }

        var analyzedDuration: TimeInterval = 0
        var idleDuration: TimeInterval = 0
        var movingSpeedWeightedSum = 0.0
        var movingDuration: TimeInterval = 0
        var hardAccelerations = 0
        var hardBrakings = 0
        var positiveAccelerationSquaredSum = 0.0
        var positiveAccelerationDuration: TimeInterval = 0
        var accelerationEpisodeIsActive = false
        var brakingEpisodeIsActive = false

        for (previous, current) in zip(validPoints, validPoints.dropFirst()) {
            let interval = current.timestamp.timeIntervalSince(previous.timestamp)
            guard interval >= minimumPairInterval, interval <= maximumPairInterval else {
                accelerationEpisodeIsActive = false
                brakingEpisodeIsActive = false
                continue
            }

            analyzedDuration += interval
            let averageSpeedKmh = (previous.speedKmh + current.speedKmh) / 2
            if averageSpeedKmh < idleSpeedThresholdKmh {
                idleDuration += interval
            } else {
                movingSpeedWeightedSum += averageSpeedKmh * interval
                movingDuration += interval
            }

            let accelerationMs2 = (current.speedKmh - previous.speedKmh) / 3.6 / interval
            if accelerationMs2 >= hardAccelerationThreshold {
                if !accelerationEpisodeIsActive {
                    hardAccelerations += 1
                }
                accelerationEpisodeIsActive = true
                brakingEpisodeIsActive = false
            } else if accelerationMs2 <= hardBrakingThreshold {
                if !brakingEpisodeIsActive {
                    hardBrakings += 1
                }
                brakingEpisodeIsActive = true
                accelerationEpisodeIsActive = false
            } else {
                if accelerationMs2 < accelerationEpisodeReleaseThreshold {
                    accelerationEpisodeIsActive = false
                }
                if accelerationMs2 > brakingEpisodeReleaseThreshold {
                    brakingEpisodeIsActive = false
                }
            }
            if accelerationMs2 > 0 {
                positiveAccelerationSquaredSum += accelerationMs2 * accelerationMs2 * interval
                positiveAccelerationDuration += interval
            }
        }

        guard analyzedDuration >= minimumAnalyzedDuration else {
            return nil
        }

        let accelerationRms = positiveAccelerationDuration > 0
            ? (positiveAccelerationSquaredSum / positiveAccelerationDuration).squareRoot()
            : 0

        return DrivingDynamics(
            meanMovingSpeedKmh: movingDuration > 0 ? movingSpeedWeightedSum / movingDuration : 0,
            idleRatio: idleDuration / analyzedDuration,
            hardAccelerationCount: hardAccelerations,
            hardBrakingCount: hardBrakings,
            accelerationRms: accelerationRms,
            analyzedDurationSec: analyzedDuration,
            distanceKm: distanceKm,
            vehicleType: vehicleType
        )
    }

    private static func kalmanDynamics(
        speeds: [KalmanSpeedSample],
        vehicleType: VehicleType,
        distanceKm: Double,
        params: ViimKalmanVehicleParams
    ) -> DrivingDynamics? {
        guard speeds.count >= 2 else { return nil }
        var analyzedDuration: TimeInterval = 0
        var idleDuration: TimeInterval = 0
        var movingSpeedWeightedSum = 0.0
        var movingDuration: TimeInterval = 0
        var hardAccelerations = 0
        var hardBrakings = 0
        var positiveAccelerationSquaredSum = 0.0
        var positiveAccelerationDuration: TimeInterval = 0

        var accDuration: TimeInterval = 0
        var brkDuration: TimeInterval = 0
        var accCounted = false
        var brkCounted = false

        for (previous, current) in zip(speeds, speeds.dropFirst()) {
            let interval = current.timestamp.timeIntervalSince(previous.timestamp)
            guard interval >= minimumPairInterval, interval <= maximumPairInterval else {
                accDuration = 0
                brkDuration = 0
                accCounted = false
                brkCounted = false
                continue
            }

            analyzedDuration += interval
            let avgSpeedKmh = 0.5 * (previous.speedMs + current.speedMs) * 3.6
            if avgSpeedKmh < idleSpeedThresholdKmh {
                idleDuration += interval
            } else {
                movingSpeedWeightedSum += avgSpeedKmh * interval
                movingDuration += interval
            }

            let aSeg = (current.speedMs - previous.speedMs) / interval
            let sigASeg = sqrt(previous.speedStdMs * previous.speedStdMs + current.speedStdMs * current.speedStdMs) / interval
            let aEst = 0.5 * aSeg + 0.5 * current.accelMs2
            let sigA = min(sigASeg, max(0.25, current.accelStdMs2))

            let aLower = aEst - params.dynZUnc * sigA
            let aUpper = aEst + params.dynZUnc * sigA

            if aLower >= params.dynAccThresh {
                accDuration += interval
                brkDuration = 0
                brkCounted = false
                if accDuration >= params.dynMinSec && !accCounted {
                    hardAccelerations += 1
                    accCounted = true
                }
            } else if aUpper <= params.dynBrkThresh {
                brkDuration += interval
                accDuration = 0
                accCounted = false
                if brkDuration >= params.dynMinSec && !brkCounted {
                    hardBrakings += 1
                    brkCounted = true
                }
            } else {
                if aEst < 0.8 {
                    accDuration = 0
                    accCounted = false
                }
                if aEst > -0.8 {
                    brkDuration = 0
                    brkCounted = false
                }
            }

            if aEst > 0 {
                let netA2 = max(0, aEst * aEst - 0.5 * sigA * sigA)
                positiveAccelerationSquaredSum += netA2 * interval
                positiveAccelerationDuration += interval
            }
        }

        guard analyzedDuration >= minimumAnalyzedDuration else { return nil }
        let accelerationRms = positiveAccelerationDuration > 0
            ? (positiveAccelerationSquaredSum / positiveAccelerationDuration).squareRoot()
            : 0
        return DrivingDynamics(
            meanMovingSpeedKmh: movingDuration > 0 ? movingSpeedWeightedSum / movingDuration : 0,
            idleRatio: idleDuration / analyzedDuration,
            hardAccelerationCount: hardAccelerations,
            hardBrakingCount: hardBrakings,
            accelerationRms: accelerationRms,
            analyzedDurationSec: analyzedDuration,
            distanceKm: distanceKm,
            vehicleType: vehicleType
        )
    }
}

extension DrivingDynamics {
    /// Multiplicateur applique a la consommation constructeur (cycle mixte).
    /// Chaque composante est bornee pour rester une estimation credible :
    /// - profil de vitesse : le stop-and-go urbain et la tres haute vitesse
    ///   consomment plus que le cycle mixte de la fiche technique ;
    /// - agressivite : accelerations soutenues = surconsommation ;
    /// - faible vitesse / arret : proxy GPS du stop-and-go. Le telephone ne
    ///   sait pas si le moteur tourne, ce facteur reste donc volontairement
    ///   faible et ne doit pas etre presente comme du ralenti mesure.
    var fuelConsumptionMultiplier: Double {
        let combined = speedFuelConsumptionFactor * drivingBehaviorFuelConsumptionMultiplier
        return min(1.5, max(0.85, combined))
    }

    /// Ajustement comportemental sans le regime de vitesse. Les profils
    /// officiels ville/route utilisent deja la vitesse pour choisir leur
    /// reference et ne doivent donc pas compter ce facteur deux fois.
    var drivingBehaviorFuelConsumptionMultiplier: Double {
        let smoothRms = 0.5
        let aggressivenessFactor = accelerationRms <= smoothRms
            ? 0.97
            : min(1.25, 1.0 + (accelerationRms - smoothRms) * 0.25)

        let idleFactor = 1.0 + min(idleRatio, 0.5) * 0.2

        let eventsFactor: Double
        if let eventsPer10Km = abruptEventsPer10Km {
            eventsFactor = 1.0 + min(eventsPer10Km * 0.01, 0.10)
        } else {
            eventsFactor = 1.0
        }

        return min(1.35, max(0.90, aggressivenessFactor * idleFactor * eventsFactor))
    }

    private var speedFuelConsumptionFactor: Double {
        switch vehicleType {
        case .moto:
            return DrivingDynamics.speedFuelConsumptionFactor(
                forMeanMovingSpeedKmh: meanMovingSpeedKmh,
                vehicleType: .moto
            )
        case .velo:
            return 1.0
        case .voiture:
            return DrivingDynamics.speedFuelConsumptionFactor(forMeanMovingSpeedKmh: meanMovingSpeedKmh)
        }
    }

    /// Courbe baseline voiture preservee pour la compatibilite avec l'appel a 1 argument.
    static func speedFuelConsumptionFactor(forMeanMovingSpeedKmh speedKmh: Double) -> Double {
        interpolateFuelAnchors(
            speedKmh: speedKmh,
            anchors: [
                (15, 1.20),
                (27.5, 1.12),
                (45, 1.05),
                (72.5, 1.00),
                (100, 1.05),
                (120, 1.12)
            ]
        )
    }

    /// Courbes physiques VSP (Vehicle Specific Power) differenciees Moto vs Voiture :
    /// une moto 125cc atteint son optimum vers 25-40 km/h et subit une trainee
    /// aerodynamique forte au-dela de 65 km/h ; une voiture culmine vers 55 km/h.
    static func speedFuelConsumptionFactor(
        forMeanMovingSpeedKmh speedKmh: Double,
        vehicleType: VehicleType
    ) -> Double {
        switch vehicleType {
        case .velo:
            return 1.0
        case .moto:
            return interpolateFuelAnchors(
                speedKmh: speedKmh,
                anchors: [
                    (15, 1.217),
                    (25, 1.003),
                    (30, 1.000),
                    (35, 1.034),
                    (48, 1.236),
                    (65, 1.670),
                    (85, 2.427),
                    (105, 3.560)
                ]
            )
        case .voiture:
            return interpolateFuelAnchors(
                speedKmh: speedKmh,
                anchors: [
                    (15, 1.873),
                    (27.5, 1.255),
                    (45, 1.024),
                    (55, 0.975),
                    (60, 0.980),
                    (65, 0.995),
                    (72.5, 1.049),
                    (95, 1.257),
                    (120, 1.724)
                ]
            )
        }
    }

    private static func interpolateFuelAnchors(
        speedKmh: Double,
        anchors: [(speed: Double, factor: Double)]
    ) -> Double {

        guard let first = anchors.first, let last = anchors.last else {
            return 1.0
        }
        guard speedKmh.isFinite else {
            return 1.0
        }
        if speedKmh <= first.speed {
            return first.factor
        }
        if speedKmh >= last.speed {
            return last.factor
        }
        for (lower, upper) in zip(anchors, anchors.dropFirst()) where speedKmh <= upper.speed {
            let progress = (speedKmh - lower.speed) / (upper.speed - lower.speed)
            return lower.factor + progress * (upper.factor - lower.factor)
        }
        return last.factor
    }
}

struct ElevationProfile: Equatable {
    let gainMeters: Double
    let lossMeters: Double
    let analyzedDistanceMeters: Double
    let coverageRatio: Double
}

/// Produit un denivele conservateur a partir de l'altitude GPS. L'analyse se
/// fait sur des fenetres longues afin de ne pas additionner le bruit vertical
/// de chaque point comme s'il s'agissait de petites montees successives.
enum ElevationProfileAnalyzer {
    static let formulaVersion = "elevation-profile-v1-conservative"
    static let maximumVerticalAccuracyMeters = 20.0
    static let minimumWindowDistanceMeters = 150.0
    static let maximumSegmentDistanceMeters = 500.0
    static let minimumAnalyzedDistanceMeters = 300.0
    static let minimumCoverageRatio = 0.5
    static let maximumPlausibleGrade = 0.25

    static func profile(
        samples: [LocationSample],
        referenceDistanceKm: Double
    ) -> ElevationProfile? {
        profile(
            points: samples.map {
                ElevationPoint(
                    timestamp: $0.timestamp,
                    latitude: $0.latitude,
                    longitude: $0.longitude,
                    horizontalAccuracy: $0.horizontalAccuracy,
                    altitudeMeters: $0.altitudeMeters,
                    verticalAccuracy: $0.verticalAccuracy
                )
            },
            referenceDistanceKm: referenceDistanceKm
        )
    }

    static func profile(
        routePoints: [TripRoutePoint],
        referenceDistanceKm: Double
    ) -> ElevationProfile? {
        profile(
            points: routePoints.map {
                ElevationPoint(
                    timestamp: $0.timestamp,
                    latitude: $0.latitude,
                    longitude: $0.longitude,
                    horizontalAccuracy: $0.horizontalAccuracy,
                    altitudeMeters: $0.altitudeMeters,
                    verticalAccuracy: $0.verticalAccuracy
                )
            },
            referenceDistanceKm: referenceDistanceKm
        )
    }

    private static func profile(
        points: [ElevationPoint],
        referenceDistanceKm: Double
    ) -> ElevationProfile? {
        guard referenceDistanceKm.isFinite, referenceDistanceKm > 0 else {
            return nil
        }

        let validPoints = points
            .filter(\.isUsable)
            .sorted { $0.timestamp < $1.timestamp }
        guard validPoints.count >= 2 else {
            return nil
        }

        if validPoints.count >= 10,
           let rtsProfile = KalmanTripFilter.elevationProfile(
               points: validPoints.map {
                   ($0.timestamp, $0.latitude, $0.longitude, $0.horizontalAccuracy, $0.altitudeMeters, $0.verticalAccuracy)
               },
               referenceDistanceKm: referenceDistanceKm
           ) {
            return rtsProfile
        }

        var windowStart = validPoints[0]
        var previous = validPoints[0]
        var windowDistance = 0.0
        var analyzedDistance = 0.0
        var gain = 0.0
        var loss = 0.0

        for current in validPoints.dropFirst() {
            let segmentDistance = previous.location.distance(from: current.location)
            previous = current

            guard segmentDistance.isFinite,
                  segmentDistance > 0,
                  segmentDistance <= maximumSegmentDistanceMeters else {
                windowStart = current
                windowDistance = 0
                continue
            }

            windowDistance += segmentDistance
            guard windowDistance >= minimumWindowDistanceMeters else {
                continue
            }

            let altitudeDelta = current.altitude - windowStart.altitude
            let grade = altitudeDelta / windowDistance
            guard grade.isFinite, abs(grade) <= maximumPlausibleGrade else {
                windowStart = current
                windowDistance = 0
                continue
            }

            // Retrancher l'incertitude plutot que la compter comme denivele.
            // Le resultat sous-estime parfois une pente douce, mais n'invente
            // pas des dizaines de metres sur une route plate.
            let uncertainty = max(windowStart.verticalAccuracy, current.verticalAccuracy)
            let conservativeDelta = max(0, abs(altitudeDelta) - uncertainty)
            if altitudeDelta > 0 {
                gain += conservativeDelta
            } else if altitudeDelta < 0 {
                loss += conservativeDelta
            }
            analyzedDistance += windowDistance
            windowStart = current
            windowDistance = 0
        }

        let referenceDistanceMeters = referenceDistanceKm * 1_000
        let coverageRatio = min(1, analyzedDistance / referenceDistanceMeters)
        guard analyzedDistance >= minimumAnalyzedDistanceMeters,
              coverageRatio >= minimumCoverageRatio else {
            return nil
        }

        return ElevationProfile(
            gainMeters: gain,
            lossMeters: loss,
            analyzedDistanceMeters: analyzedDistance,
            coverageRatio: coverageRatio
        )
    }

    private struct ElevationPoint {
        let timestamp: Date
        let latitude: Double
        let longitude: Double
        let horizontalAccuracy: Double
        let altitudeMeters: Double?
        let verticalAccuracy: Double

        var altitude: Double {
            altitudeMeters ?? 0
        }

        var location: CLLocation {
            CLLocation(latitude: latitude, longitude: longitude)
        }

        var isUsable: Bool {
            guard let altitudeMeters else {
                return false
            }
            let coordinate = CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
            return CLLocationCoordinate2DIsValid(coordinate) &&
                horizontalAccuracy.isFinite && horizontalAccuracy >= 0 && horizontalAccuracy <= 100 &&
                altitudeMeters.isFinite &&
                verticalAccuracy.isFinite && verticalAccuracy >= 0 &&
                verticalAccuracy <= ElevationProfileAnalyzer.maximumVerticalAccuracyMeters
        }
    }
}
