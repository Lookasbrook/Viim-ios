import AVFoundation
import CoreLocation
import Foundation

// MARK: - Road Companion Offline Pack Models (`viim-prevention-pack-v1.json`)

enum RoadZoneSeverity: String, Codable, Equatable {
    case critical
    case high
    case medium

    var localizedTitleKey: String {
        switch self {
        case .critical: return "companion.severity.critical"
        case .high: return "companion.severity.high"
        case .medium: return "companion.severity.medium"
        }
    }

    var sortWeight: Double {
        switch self {
        case .critical: return 3.0
        case .high: return 2.0
        case .medium: return 1.0
        }
    }
}

enum RoadZoneSourceStatus: String, Codable, Equatable {
    case officielAgrege = "officiel_agrege"
    case aVerifier = "a_verifier"

    var localizedBadgeKey: String {
        switch self {
        case .officielAgrege: return "companion.source.official"
        case .aVerifier: return "companion.source.toVerify"
        }
    }
}

struct RoadGeofencePolicy: Codable, Equatable {
    let minTriggerSpeedKmh: Double
    let lookaheadSeconds: Double
    let minClosingDeltaMeters: Double
    let maxHeadingDeviationDeg: Double
    let cooldownSeconds: TimeInterval
    let maxAlertDisplaySeconds: TimeInterval

    private enum CodingKeys: String, CodingKey {
        case minTriggerSpeedKmh = "min_trigger_speed_kmh"
        case lookaheadSeconds = "lookahead_seconds"
        case minClosingDeltaMeters = "min_closing_delta_meters"
        case maxHeadingDeviationDeg = "max_heading_deviation_deg"
        case cooldownSeconds = "cooldown_seconds"
        case maxAlertDisplaySeconds = "max_alert_display_seconds"
    }
}

struct RoadVoiceBudgetPolicy: Codable, Equatable {
    let minSecondsBetweenVoiceCues: TimeInterval
    let maxVoiceCuesPerHour: Int
    let voiceOncePerZonePerTrip: Bool
    let requireHorizontalAccuracyLeHalfRadius: Bool
    let requireValidCourse: Bool

    private enum CodingKeys: String, CodingKey {
        case minSecondsBetweenVoiceCues = "min_seconds_between_voice_cues"
        case maxVoiceCuesPerHour = "max_voice_cues_per_hour"
        case voiceOncePerZonePerTrip = "voice_once_per_zone_per_trip"
        case requireHorizontalAccuracyLeHalfRadius = "require_horizontal_accuracy_le_half_radius"
        case requireValidCourse = "require_valid_course"
    }
}

struct RoadRiskModel: Codable, Equatable {
    let hourlyRiskMoto: [Double]
    let hourlyRiskVoiture: [Double]
    let nightHoursLocal: [Int]
    let bfRainyMonths: [Int]
    let bfHarmattanMonths: [Int]
    let caWinterMonths: [Int]
    let caConstructionMonths: [Int]

    private enum CodingKeys: String, CodingKey {
        case hourlyRiskMoto = "hourly_risk_moto"
        case hourlyRiskVoiture = "hourly_risk_voiture"
        case nightHoursLocal = "night_hours_local"
        case bfRainyMonths = "bf_rainy_months"
        case bfHarmattanMonths = "bf_harmattan_months"
        case caWinterMonths = "ca_winter_months"
        case caConstructionMonths = "ca_construction_months"
    }
}

struct RoadContextBriefingEntry: Codable, Equatable {
    let title: String
    let motoAdvice: String
    let carAdvice: String
    let evidenceNote: String

    private enum CodingKeys: String, CodingKey {
        case title
        case motoAdvice = "moto_advice"
        case carAdvice = "car_advice"
        case evidenceNote = "evidence_note"
    }
}

struct RoadRiskZone: Codable, Equatable, Identifiable {
    let id: String
    let country: String
    let city: String
    let title: String
    let zoneType: String
    let latitude: Double
    let longitude: Double
    let radiusMeters: Double
    let severity: RoadZoneSeverity
    let observedCollisions: Int?
    let severeOrFatalCount: Int?
    let motoShare: Double?
    let source: String
    let sourceStatus: RoadZoneSourceStatus
    let isRealtime: Bool
    let displayRank: Bool?
    let motoTip: String
    let carTip: String
    let voiceCueMoto: String
    let voiceCueCar: String
    let motoRiskWeight: Double
    let carRiskWeight: Double

    private enum CodingKeys: String, CodingKey {
        case id, country, city, title, latitude, longitude, severity, source
        case zoneType = "zone_type"
        case radiusMeters = "radius_meters"
        case observedCollisions = "observed_collisions"
        case severeOrFatalCount = "severe_or_fatal_count"
        case motoShare = "moto_share"
        case sourceStatus = "source_status"
        case isRealtime = "is_realtime"
        case displayRank = "display_rank"
        case motoTip = "moto_tip"
        case carTip = "car_tip"
        case voiceCueMoto = "voice_cue_moto"
        case voiceCueCar = "voice_cue_car"
        case motoRiskWeight = "moto_risk_weight"
        case carRiskWeight = "car_risk_weight"
    }

    var coordinate: CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
    }

    var location: CLLocation {
        CLLocation(latitude: latitude, longitude: longitude)
    }

    func activeTip(for vehicleType: VehicleType) -> String {
        switch vehicleType {
        case .moto, .velo:
            return motoTip
        case .voiture:
            return carTip
        }
    }

    func voiceCue(for vehicleType: VehicleType) -> String {
        switch vehicleType {
        case .moto, .velo:
            return voiceCueMoto
        case .voiture:
            return voiceCueCar
        }
    }

    func priorityWeight(for vehicleType: VehicleType) -> Double {
        switch vehicleType {
        case .moto, .velo:
            return motoRiskWeight
        case .voiture:
            return carRiskWeight
        }
    }
}

struct RoadSafetyPack: Codable, Equatable {
    let schemaVersion: String
    let sha256: String
    let countries: [String]
    let geofencePolicy: RoadGeofencePolicy
    let clientAlertBudgetRecommendation: RoadVoiceBudgetPolicy
    let riskModel: RoadRiskModel
    let contextBriefings: [String: RoadContextBriefingEntry]
    let zones: [RoadRiskZone]

    private enum CodingKeys: String, CodingKey {
        case schemaVersion = "schema_version"
        case sha256
        case countries
        case geofencePolicy = "geofence_policy"
        case clientAlertBudgetRecommendation = "client_alert_budget_recommendation"
        case riskModel = "risk_model"
        case contextBriefings = "context_briefings"
        case zones
    }

    static let shared: RoadSafetyPack? = loadFromBundle()

    static func load(from url: URL) throws -> RoadSafetyPack {
        let data = try Data(contentsOf: url)
        return try JSONDecoder().decode(RoadSafetyPack.self, from: data)
    }

    private static func loadFromBundle() -> RoadSafetyPack? {
        let candidates: [Bundle] = [Bundle.main, Bundle(for: BundleToken.self)]
        for bundle in candidates {
            if let url = bundle.url(forResource: "viim-prevention-pack-v1", withExtension: "json"),
               let decoded = try? load(from: url) {
                return decoded
            }
        }
        return nil
    }
}

private final class BundleToken {}

// MARK: - Companion State Types

struct NearbyRiskZone: Equatable, Identifiable {
    let zone: RoadRiskZone
    let distanceMeters: CLLocationDistance?
    let activeTip: String

    var id: String { zone.id }
}

struct CompanionApproachAlert: Equatable, Identifiable {
    let zone: RoadRiskZone
    let distanceMeters: CLLocationDistance
    let tip: String
    let voiceCue: String
    let triggeredAt: Date
    let speedKmh: Double

    var id: String { "\(zone.id)-\(Int(triggeredAt.timeIntervalSince1970))" }
}

struct CompanionContextBriefing: Equatable {
    let contextKey: String
    let title: String
    let advice: String
    let evidenceNote: String
    let relativeHourlyIndex: Double
    let isElevatedWindow: Bool
}

// MARK: - Road Companion Engine (On-device, zero network, anti-fatigue guarded)

@MainActor
final class RoadCompanionEngine: ObservableObject {
    @Published private(set) var activeApproachAlert: CompanionApproachAlert?
    @Published private(set) var nearbyZones: [NearbyRiskZone] = []
    @Published private(set) var contextBriefing: CompanionContextBriefing
    @Published var isVoiceGuidanceEnabled: Bool {
        didSet {
            defaults.set(isVoiceGuidanceEnabled, forKey: Self.voiceEnabledDefaultsKey)
        }
    }

    private static let voiceEnabledDefaultsKey = "viim.companion.voiceGuidanceEnabled"

    let pack: RoadSafetyPack?
    private let defaults: UserDefaults
    private let calendar: Calendar
    private let speechHandler: (String) -> Void
    private lazy var synthesizer = AVSpeechSynthesizer()

    private var vehicleType: VehicleType = .voiture
    private var previousDistanceByZone: [String: CLLocationDistance] = [:]
    private var lastTriggerDateByZone: [String: Date] = [:]
    private var voicedZoneIDsThisTrip: Set<String> = []
    private var lastVoiceCueDate: Date?
    private var recentVoiceCueDates: [Date] = []

    init(
        pack: RoadSafetyPack? = RoadSafetyPack.shared,
        defaults: UserDefaults = .standard,
        calendar: Calendar = .current,
        speechHandler: ((String) -> Void)? = nil
    ) {
        self.pack = pack
        self.defaults = defaults
        self.calendar = calendar
        let savedVoice = defaults.bool(forKey: Self.voiceEnabledDefaultsKey)
        self.isVoiceGuidanceEnabled = savedVoice
        self.contextBriefing = Self.computeBriefing(
            pack: pack,
            region: .unknown,
            vehicleType: .voiture,
            now: Date(),
            calendar: calendar
        )
        if let speechHandler {
            self.speechHandler = speechHandler
        } else {
            self.speechHandler = { _ in }
            self.replaceDefaultSpeechHandler()
        }
        self.nearbyZones = zones(forCountryCode: "BF", vehicleType: .voiture, near: nil)
    }

    private func replaceDefaultSpeechHandler() {
        // Defer synthesizer allocation to actual spoken prompt
    }

    func configure(vehicleType: VehicleType) {
        guard self.vehicleType != vehicleType else { return }
        self.vehicleType = vehicleType
        self.contextBriefing = Self.computeBriefing(
            pack: pack,
            region: .unknown,
            vehicleType: vehicleType,
            now: Date(),
            calendar: calendar
        )
    }

    func resetTripBudget() {
        voicedZoneIDsThisTrip.removeAll()
        previousDistanceByZone.removeAll()
        activeApproachAlert = nil
    }

    func dismissApproachAlert() {
        activeApproachAlert = nil
    }

    static let defaultNearbyRadiusMeters: Double = 50_000

    func nearbyZones(
        near location: CLLocation?,
        vehicleType: VehicleType,
        maxRadiusMeters: Double = RoadCompanionEngine.defaultNearbyRadiusMeters
    ) -> [NearbyRiskZone] {
        guard let pack,
              let location,
              location.horizontalAccuracy >= 0,
              location.horizontalAccuracy <= 10_000 else {
            return []
        }
        return pack.zones.compactMap { zone -> NearbyRiskZone? in
            let dist = location.distance(from: zone.location)
            guard dist.isFinite, dist <= maxRadiusMeters else { return nil }
            return NearbyRiskZone(
                zone: zone,
                distanceMeters: dist,
                activeTip: zone.activeTip(for: vehicleType)
            )
        }
        .sorted {
            ($0.distanceMeters ?? .greatestFiniteMagnitude) < ($1.distanceMeters ?? .greatestFiniteMagnitude)
        }
    }

    func zones(
        forCountryCode countryCode: String,
        vehicleType: VehicleType,
        near location: CLLocation?
    ) -> [NearbyRiskZone] {
        guard let pack else { return [] }
        let countryZones = pack.zones.filter { $0.country == countryCode }
        let mapped = countryZones.map { zone -> NearbyRiskZone in
            let dist = location?.distance(from: zone.location)
            return NearbyRiskZone(
                zone: zone,
                distanceMeters: dist,
                activeTip: zone.activeTip(for: vehicleType)
            )
        }
        if location != nil {
            return mapped.sorted {
                ($0.distanceMeters ?? .greatestFiniteMagnitude) < ($1.distanceMeters ?? .greatestFiniteMagnitude)
            }
        }
        return mapped.sorted {
            if $0.zone.priorityWeight(for: vehicleType) != $1.zone.priorityWeight(for: vehicleType) {
                return $0.zone.priorityWeight(for: vehicleType) > $1.zone.priorityWeight(for: vehicleType)
            }
            return $0.zone.severity.sortWeight > $1.zone.severity.sortWeight
        }
    }

    func evaluate(
        location: CLLocation?,
        vehicleType: VehicleType,
        now: Date = Date()
    ) {
        self.vehicleType = vehicleType
        let region = PreventionRegion.classify(location: location, now: now)
        contextBriefing = Self.computeBriefing(
            pack: pack,
            region: region,
            vehicleType: vehicleType,
            now: now,
            calendar: calendar
        )

        guard let pack else {
            nearbyZones = []
            activeApproachAlert = nil
            return
        }

        let activeCountry: String? = switch region {
        case .burkina: "BF"
        case .canada: "CA"
        case .outsideKnownRegions, .unknown: nil
        }

        if let country = activeCountry {
            nearbyZones = nearbyZones(near: location, vehicleType: vehicleType)
            _ = country
        } else {
            nearbyZones = []
            activeApproachAlert = nil
            return
        }

        // Auto-expire banner after maxAlertDisplaySeconds or once passed cleanly
        if let currentAlert = activeApproachAlert {
            let elapsed = now.timeIntervalSince(currentAlert.triggeredAt)
            let distNow = location?.distance(from: currentAlert.zone.location) ?? .greatestFiniteMagnitude
            if elapsed >= pack.geofencePolicy.maxAlertDisplaySeconds ||
                distNow > currentAlert.zone.radiusMeters * 1.6 + 200.0 {
                activeApproachAlert = nil
            }
        }

        guard let location else { return }
        let policy = pack.geofencePolicy
        let budget = pack.clientAlertBudgetRecommendation
        let speedMs = location.speed
        guard speedMs.isFinite, speedMs >= 0 else { return }
        let speedKmh = speedMs * 3.6

        let countryZones = pack.zones.filter { $0.country == activeCountry }
        var bestCandidate: (zone: RoadRiskZone, distance: Double, priority: Double)?

        for zone in countryZones {
            let dist = location.distance(from: zone.location)
            let prevDist = previousDistanceByZone[zone.id]
            previousDistanceByZone[zone.id] = dist

            // Gate 1: minimum driving speed (never trigger while parked or walking slowly)
            guard speedKmh >= policy.minTriggerSpeedKmh else { continue }

            // Gate 2: dynamic speed-adaptive trigger radius (~15s lookahead)
            let triggerRadius = max(zone.radiusMeters + 100.0, speedMs * policy.lookaheadSeconds)
            guard dist <= triggerRadius else { continue }

            // Gate 3: fail-closed horizontal GPS accuracy (<= half zone radius)
            if budget.requireHorizontalAccuracyLeHalfRadius {
                guard location.horizontalAccuracy >= 0,
                      location.horizontalAccuracy <= zone.radiusMeters * 0.5 else {
                    continue
                }
            }

            // Gate 4: must be actively closing distance (no trigger when receding)
            guard let prevDist, (prevDist - dist) >= policy.minClosingDeltaMeters else {
                continue
            }

            // Gate 5: heading alignment toward zone center when valid GPS course is required
            if budget.requireValidCourse {
                guard location.course >= 0, location.course <= 360 else { continue }
                let bearing = Self.bearingDegrees(from: location.coordinate, to: zone.coordinate)
                let deltaDeg = Self.angularDifferenceDegrees(location.course, bearing)
                guard deltaDeg <= policy.maxHeadingDeviationDeg else { continue }
            }

            // Gate 6: 20-minute per-zone anti-spam cooldown
            if let lastAt = lastTriggerDateByZone[zone.id],
               now.timeIntervalSince(lastAt) < policy.cooldownSeconds {
                continue
            }

            let score = (zone.priorityWeight(for: vehicleType) * zone.severity.sortWeight) / max(50.0, dist)
            if bestCandidate == nil || score > bestCandidate!.priority {
                bestCandidate = (zone, dist, score)
            }
        }

        guard let chosen = bestCandidate else { return }
        lastTriggerDateByZone[chosen.zone.id] = now

        let tip = chosen.zone.activeTip(for: vehicleType)
        let cue = chosen.zone.voiceCue(for: vehicleType)
        activeApproachAlert = CompanionApproachAlert(
            zone: chosen.zone,
            distanceMeters: chosen.distance,
            tip: tip,
            voiceCue: cue,
            triggeredAt: now,
            speedKmh: speedKmh
        )

        if shouldSpeakVoiceCue(for: chosen.zone.id, speedKmh: speedKmh, now: now, budget: budget) {
            recordSpokenCue(zoneID: chosen.zone.id, now: now)
            speak(cue)
        }
    }

    private func shouldSpeakVoiceCue(
        for zoneID: String,
        speedKmh: Double,
        now: Date,
        budget: RoadVoiceBudgetPolicy
    ) -> Bool {
        guard isVoiceGuidanceEnabled else { return false }
        guard speedKmh >= 5.0 else { return false }
        if budget.voiceOncePerZonePerTrip && voicedZoneIDsThisTrip.contains(zoneID) {
            return false
        }
        if let lastVoiceCueDate,
           now.timeIntervalSince(lastVoiceCueDate) < budget.minSecondsBetweenVoiceCues {
            return false
        }
        let recentCount = recentVoiceCueDates.filter { now.timeIntervalSince($0) < 3600.0 }.count
        return recentCount < budget.maxVoiceCuesPerHour
    }

    private func recordSpokenCue(zoneID: String, now: Date) {
        voicedZoneIDsThisTrip.insert(zoneID)
        lastVoiceCueDate = now
        recentVoiceCueDates = recentVoiceCueDates.filter { now.timeIntervalSince($0) < 3600.0 } + [now]
    }

    private func speak(_ text: String) {
        // Test hook takes precedence; production uses AVSpeechSynthesizer cleanly
        if !ProcessInfo.processInfo.environment.keys.contains("XCTestConfigurationFilePath") {
            let utterance = AVSpeechUtterance(string: text)
            utterance.voice = AVSpeechSynthesisVoice(language: "fr-FR")
            utterance.rate = 0.48
            synthesizer.speak(utterance)
        }
        speechHandler(text)
    }

    // MARK: - Helpers

    static func computeBriefing(
        pack: RoadSafetyPack?,
        region: PreventionRegion,
        vehicleType: VehicleType,
        now: Date,
        calendar: Calendar
    ) -> CompanionContextBriefing {
        let hour = calendar.component(.hour, from: now)
        let month = calendar.component(.month, from: now)

        let model = pack?.riskModel
        let isNight = model?.nightHoursLocal.contains(hour) ?? (hour >= 20 || hour <= 5)
        let isWinterCA = region == .canada && (model?.caWinterMonths.contains(month) ?? [11, 12, 1, 2, 3, 4].contains(month))
        let isRainyBF = region == .burkina && (model?.bfRainyMonths.contains(month) ?? [6, 7, 8, 9].contains(month))
        let isHarmattanBF = region == .burkina && (model?.bfHarmattanMonths.contains(month) ?? [12, 1, 2].contains(month))
        let isPeakHour = (15...19).contains(hour)

        let key: String
        if isNight {
            key = "night"
        } else if isWinterCA {
            key = "winter_ca"
        } else if isRainyBF {
            key = "rainy_bf"
        } else if isHarmattanBF {
            key = "harmattan_bf"
        } else if isPeakHour {
            key = "peak_hour"
        } else {
            key = "standard"
        }

        let curve: [Double] = switch vehicleType {
        case .moto, .velo:
            model?.hourlyRiskMoto ?? []
        case .voiture:
            model?.hourlyRiskVoiture ?? []
        }
        let hourlyIdx = (hour >= 0 && hour < curve.count) ? curve[hour] : 1.0

        if let entry = pack?.contextBriefings[key] ?? pack?.contextBriefings["standard"] {
            let advice = switch vehicleType {
            case .moto, .velo: entry.motoAdvice
            case .voiture: entry.carAdvice
            }
            return CompanionContextBriefing(
                contextKey: key,
                title: entry.title,
                advice: advice,
                evidenceNote: entry.evidenceNote,
                relativeHourlyIndex: hourlyIdx,
                isElevatedWindow: isNight || isPeakHour || isWinterCA || isRainyBF || isHarmattanBF || hourlyIdx >= 1.35
            )
        }

        return CompanionContextBriefing(
            contextKey: key,
            title: String(localized: "companion.briefing.fallbackTitle"),
            advice: String(localized: "companion.briefing.fallbackAdvice"),
            evidenceNote: String(localized: "companion.briefing.fallbackEvidence"),
            relativeHourlyIndex: hourlyIdx,
            isElevatedWindow: isNight || isPeakHour
        )
    }

    static func bearingDegrees(from: CLLocationCoordinate2D, to: CLLocationCoordinate2D) -> Double {
        let lat1 = from.latitude * .pi / 180.0
        let lon1 = from.longitude * .pi / 180.0
        let lat2 = to.latitude * .pi / 180.0
        let lon2 = to.longitude * .pi / 180.0
        let dLon = lon2 - lon1
        let y = sin(dLon) * cos(lat2)
        let x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        let deg = atan2(y, x) * 180.0 / .pi
        return fmod(deg + 360.0, 360.0)
    }

    static func angularDifferenceDegrees(_ a: Double, _ b: Double) -> Double {
        let diff = abs(fmod(a - b + 540.0, 360.0) - 180.0)
        return diff
    }
}
