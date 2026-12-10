import CoreLocation
import Foundation
import UserNotifications

enum RoadConditionSeverity: String, Codable, Comparable {
    case info
    case moderate
    case high
    case critical

    private var rank: Int {
        switch self {
        case .info: return 0
        case .moderate: return 1
        case .high: return 2
        case .critical: return 3
        }
    }

    static func < (lhs: Self, rhs: Self) -> Bool {
        lhs.rank < rhs.rank
    }
}

struct RoadConditionRule: Codable, Equatable {
    struct Condition: Codable, Equatable {
        let thunder: Bool?
        let tempMaxC: Double?
        let tempMinC: Double?
        let feelsLikeMaxC: Double?
        let precipOrSnowGt: Double?
        let precipMinMmH: Double?
        let precipProb1hMin: Int?
        let orPrecipProb1hMin: Int?
        let snowMinCmH: Double?
        let dustMinUgM3: Double?
        let orVisibilityMaxM: Double?
        let visibilityMaxM: Double?
        let gustMinKmh: Double?
        let orWindMinKmh: Double?
        let isDaylight: Bool?

        private enum CodingKeys: String, CodingKey {
            case thunder
            case tempMaxC = "temp_max_c"
            case tempMinC = "temp_min_c"
            case feelsLikeMaxC = "feels_like_max_c"
            case precipOrSnowGt = "precip_or_snow_gt"
            case precipMinMmH = "precip_min_mm_h"
            case precipProb1hMin = "precip_prob_1h_min"
            case orPrecipProb1hMin = "or_precip_prob_1h_min"
            case snowMinCmH = "snow_min_cm_h"
            case dustMinUgM3 = "dust_min_ug_m3"
            case orVisibilityMaxM = "or_visibility_max_m"
            case visibilityMaxM = "visibility_max_m"
            case gustMinKmh = "gust_min_kmh"
            case orWindMinKmh = "or_wind_min_kmh"
            case isDaylight = "is_daylight"
        }
    }

    let id: String
    let priority: Int
    let regions: [String]
    let severity: RoadConditionSeverity
    let titleFr: String
    let condition: Condition
    let motoAdviceFr: String
    let carAdviceFr: String
    let voiceMotoFr: String
    let voiceCarFr: String
    let metricLabelTemplateFr: String

    private enum CodingKeys: String, CodingKey {
        case id
        case priority
        case regions
        case severity
        case titleFr = "title_fr"
        case condition
        case motoAdviceFr = "moto_advice_fr"
        case carAdviceFr = "car_advice_fr"
        case voiceMotoFr = "voice_moto_fr"
        case voiceCarFr = "voice_car_fr"
        case metricLabelTemplateFr = "metric_label_template_fr"
    }
}

struct RoadConditionCopyBlock: Codable, Equatable {
    let titleFr: String
    let motoAdviceFr: String
    let carAdviceFr: String

    private enum CodingKeys: String, CodingKey {
        case titleFr = "title_fr"
        case motoAdviceFr = "moto_advice_fr"
        case carAdviceFr = "car_advice_fr"
    }
}

struct RoadConditionsPack: Codable, Equatable {
    let version: String
    let rules: [RoadConditionRule]
    let clearConditions: RoadConditionCopyBlock
    let offlineSeasonalFallbacks: [String: RoadConditionCopyBlock]

    private enum CodingKeys: String, CodingKey {
        case version
        case rules
        case clearConditions = "clear_conditions"
        case offlineSeasonalFallbacks = "offline_seasonal_fallbacks"
    }

    static func loadFromBundle(_ bundle: Bundle = .main) -> RoadConditionsPack? {
        guard let url = bundle.url(forResource: "viim-road-conditions-v1", withExtension: "json"),
              let data = try? Data(contentsOf: url) else {
            return nil
        }
        return try? JSONDecoder().decode(RoadConditionsPack.self, from: data)
    }
}

struct RoadConditionHazard: Equatable {
    let id: String
    let severity: RoadConditionSeverity
    let title: String
    let advice: String
    let metricLabel: String
    let voiceCue: String
}

struct RoadConditionEvaluation: Equatable {
    let primary: RoadConditionHazard?
    let secondary: RoadConditionHazard?
    let title: String
    let advice: String
    let severity: RoadConditionSeverity
    let summaryBadgeText: String?
    let isOfflineFallback: Bool
    let temperatureC: Double?
    let observedAt: Date?

    static let defaultPlaceholder = RoadConditionEvaluation(
        primary: nil,
        secondary: nil,
        title: "Conditions de route",
        advice: "Activez la localisation pour adapter les conseils à la météo de votre secteur.",
        severity: .info,
        summaryBadgeText: nil,
        isOfflineFallback: true,
        temperatureC: nil,
        observedAt: nil
    )
}

@MainActor
final class RoadConditionsEngine: ObservableObject {
    @Published private(set) var evaluation: RoadConditionEvaluation = .defaultPlaceholder
    @Published private(set) var activeHazardBanner: RoadConditionHazard?
    @Published private(set) var lastSnapshot: WeatherSnapshot?

    private let pack: RoadConditionsPack?
    private let weatherClient: any WeatherFetching
    private var lastFetchDate: Date?
    /// Après un échec réseau, on attend avant de réessayer (évite une requête à chaque position).
    private var lastFailureDate: Date?
    private static let failureRetryInterval: TimeInterval = 5 * 60
    private static let staleSnapshotInterval: TimeInterval = 2 * 60 * 60
    private static let staleSnapshotDistanceMeters: CLLocationDistance = 20_000
    private var lastFetchCoordinate: CLLocationCoordinate2D?
    private var fetchTask: Task<Void, Never>?
    private var lastNotificationByHazardID: [String: Date] = [:]
    private var dismissedHazardIDThisTrip: Set<String> = []
    private static let notificationCooldown: TimeInterval = 2 * 60 * 60
    private static let minimumFetchInterval: TimeInterval = 15 * 60

    init(
        pack: RoadConditionsPack? = RoadConditionsPack.loadFromBundle(),
        weatherClient: any WeatherFetching = OpenMeteoWeatherClient.shared
    ) {
        self.pack = pack
        self.weatherClient = weatherClient
    }

    func refreshIfNeeded(
        location: CLLocation?,
        vehicleType: VehicleType,
        isInActiveTrip: Bool = false,
        now: Date = Date()
    ) {
        let region = PreventionRegion.classifyForAmbientServices(location: location, now: now)
        evaluation = Self.evaluate(
            pack: pack,
            snapshot: freshSnapshot(near: location, now: now),
            region: region,
            vehicleType: vehicleType,
            now: now
        )

        guard let location,
              location.horizontalAccuracy >= 0,
              location.horizontalAccuracy <= 10_000,
              abs(now.timeIntervalSince(location.timestamp)) <= 24 * 60 * 60 else {
            return
        }

        let needsFetch: Bool = {
            if let lastDate = lastFetchDate,
               let lastCoord = lastFetchCoordinate {
                let elapsed = now.timeIntervalSince(lastDate)
                let movedMeters = CLLocation(latitude: lastCoord.latitude, longitude: lastCoord.longitude)
                    .distance(from: location)
                return elapsed >= Self.minimumFetchInterval || movedMeters >= 5_000
            }
            return true
        }()

        if let failedAt = lastFailureDate,
           now.timeIntervalSince(failedAt) >= 0,
           now.timeIntervalSince(failedAt) < Self.failureRetryInterval {
            return
        }
        guard needsFetch, fetchTask == nil else { return }

        let lat = location.coordinate.latitude
        let lon = location.coordinate.longitude
        fetchTask = Task { [weak self] in
            guard let self else { return }
            defer { self.fetchTask = nil }
            do {
                let snapshot = try await self.weatherClient.fetchCurrentWeather(
                    latitude: lat,
                    longitude: lon,
                    now: now
                )
                self.lastFetchDate = now
                self.lastFailureDate = nil
                self.lastFetchCoordinate = CLLocationCoordinate2D(latitude: lat, longitude: lon)
                self.lastSnapshot = snapshot
                // Relevé trop ancien (cache serveur, horloge) : il n'est pas présenté comme actuel.
                let usable = self.freshSnapshot(near: location, now: now)
                let evaluated = Self.evaluate(
                    pack: self.pack,
                    snapshot: usable,
                    region: region,
                    vehicleType: vehicleType,
                    now: now
                )
                self.evaluation = evaluated
                self.handleNotificationAndBanner(
                    for: evaluated,
                    vehicleType: vehicleType,
                    isInActiveTrip: isInActiveTrip,
                    now: now
                )
            } catch {
                self.lastFailureDate = now
                self.evaluation = Self.evaluate(
                    pack: self.pack,
                    snapshot: nil,
                    region: region,
                    vehicleType: vehicleType,
                    now: now
                )
            }
        }
    }

    /// Le dernier relevé n'est utilisé que s'il a moins de 2 h et a été pris à moins de 20 km :
    /// une météo ancienne ou d'un autre lieu n'est jamais présentée comme actuelle.
    private func freshSnapshot(near location: CLLocation?, now: Date) -> WeatherSnapshot? {
        guard let snapshot = lastSnapshot, let fetchedAt = lastFetchDate else { return nil }
        let age = now.timeIntervalSince(fetchedAt)
        guard age >= -60, age <= Self.staleSnapshotInterval else { return nil }
        let observedAge = now.timeIntervalSince(snapshot.observedAt)
        guard observedAge <= Self.staleSnapshotInterval else { return nil }
        if let location, let coordinate = lastFetchCoordinate {
            let distance = CLLocation(latitude: coordinate.latitude, longitude: coordinate.longitude).distance(from: location)
            guard distance <= Self.staleSnapshotDistanceMeters else { return nil }
        }
        return snapshot
    }

    func dismissBanner() {
        if let active = activeHazardBanner {
            dismissedHazardIDThisTrip.insert(active.id)
        }
        activeHazardBanner = nil
    }

    func resetTripCooldowns() {
        dismissedHazardIDThisTrip.removeAll()
    }

    static func evaluate(
        pack: RoadConditionsPack?,
        snapshot: WeatherSnapshot?,
        region: PreventionRegion,
        vehicleType: VehicleType,
        now: Date = Date(),
        calendar: Calendar = .current
    ) -> RoadConditionEvaluation {
        let isMoto = vehicleType == .moto || vehicleType == .velo
        guard let pack else {
            return .defaultPlaceholder
        }

        guard let snapshot else {
            let block = offlineFallbackBlock(
                pack: pack,
                region: region,
                month: calendar.component(.month, from: now)
            )
            let advice = isMoto ? block.motoAdviceFr : block.carAdviceFr
            return RoadConditionEvaluation(
                primary: nil,
                secondary: nil,
                title: block.titleFr,
                advice: advice,
                severity: .info,
                summaryBadgeText: nil,
                isOfflineFallback: true,
                temperatureC: nil,
                observedAt: nil
            )
        }

        let regionCode: String? = switch region {
        case .burkina: "BF"
        case .canada: "CA"
        case .outsideKnownRegions, .unknown: nil
        }

        var matched: [RoadConditionHazard] = []
        let sortedRules = pack.rules.sorted { $0.priority < $1.priority }

        for rule in sortedRules {
            let appliesToRegion = rule.regions.contains("ALL") ||
                (regionCode != nil && rule.regions.contains(regionCode!))
            guard appliesToRegion else { continue }
            guard matches(rule: rule, snapshot: snapshot) else { continue }
            // Éviter d'afficher brouillard en doublon immédiat après Harmattan
            if rule.id == "fog_low_visibility",
               matched.contains(where: { $0.id == "harmattan_dust_bf" }) {
                continue
            }

            let hazard = RoadConditionHazard(
                id: rule.id,
                severity: rule.severity,
                title: rule.titleFr,
                advice: isMoto ? rule.motoAdviceFr : rule.carAdviceFr,
                metricLabel: formatMetricLabel(rule.metricLabelTemplateFr, snapshot: snapshot),
                voiceCue: isMoto ? rule.voiceMotoFr : rule.voiceCarFr
            )
            matched.append(hazard)
            if matched.count == 2 {
                break
            }
        }

        if let primary = matched.first {
            let secondary = matched.count > 1 ? matched[1] : nil
            return RoadConditionEvaluation(
                primary: primary,
                secondary: secondary,
                title: primary.title,
                advice: primary.advice,
                severity: primary.severity,
                summaryBadgeText: primary.metricLabel,
                isOfflineFallback: false,
                temperatureC: snapshot.tempC,
                observedAt: snapshot.observedAt
            )
        }

        let clear = pack.clearConditions
        let tempRounded = Int(snapshot.tempC.rounded())
        return RoadConditionEvaluation(
            primary: nil,
            secondary: nil,
            title: clear.titleFr,
            advice: isMoto ? clear.motoAdviceFr : clear.carAdviceFr,
            severity: .info,
            summaryBadgeText: "\(tempRounded) °C · Temps calme",
            isOfflineFallback: false,
            temperatureC: snapshot.tempC,
            observedAt: snapshot.observedAt
        )
    }

    private static func matches(rule: RoadConditionRule, snapshot: WeatherSnapshot) -> Bool {
        let c = rule.condition
        if let thunderReq = c.thunder, thunderReq {
            return snapshot.thunder || snapshot.weatherCode >= 95
        }
        if let tempMax = c.tempMaxC, let precipGt = c.precipOrSnowGt {
            return snapshot.tempC <= tempMax && (snapshot.precipMmH > precipGt || snapshot.snowCmH > precipGt)
        }
        if let snowMin = c.snowMinCmH {
            return snapshot.snowCmH >= snowMin
        }
        if let dustMin = c.dustMinUgM3 {
            if let visMax = c.orVisibilityMaxM, let visM = snapshot.visibilityM, visM <= visMax {
                return true
            }
            return (snapshot.dustUgM3 ?? 0.0) >= dustMin
        }
        if let visMax = c.visibilityMaxM, let visM = snapshot.visibilityM {
            return visM <= visMax
        }
        if let gustMin = c.gustMinKmh, let windMin = c.orWindMinKmh {
            return snapshot.gustKmh >= gustMin || snapshot.windKmh >= windMin
        }
        if let precipMin = c.precipMinMmH, let probMin = c.orPrecipProb1hMin {
            return snapshot.precipMmH >= precipMin || snapshot.precipProb1h >= probMin
        }
        if let precipMin = c.precipMinMmH {
            return snapshot.precipMmH >= precipMin
        }
        if let probMin = c.precipProb1hMin {
            return snapshot.precipProb1h >= probMin
        }
        if let feelsMax = c.feelsLikeMaxC {
            return snapshot.feelsLikeC <= feelsMax
        }
        if let tempMin = c.tempMinC {
            return snapshot.tempC >= tempMin
        }
        if let isDayReq = c.isDaylight {
            return snapshot.isDaylight == isDayReq
        }
        return false
    }

    private static func formatMetricLabel(_ template: String, snapshot: WeatherSnapshot) -> String {
        let visText = snapshot.visibilityM.map { String(Int($0.rounded())) } ?? "—"
        return template
            .replacingOccurrences(of: "{temp}", with: String(Int(snapshot.tempC.rounded())))
            .replacingOccurrences(of: "{feels}", with: String(Int(snapshot.feelsLikeC.rounded())))
            .replacingOccurrences(of: "{gust}", with: String(Int(snapshot.gustKmh.rounded())))
            .replacingOccurrences(of: "{precip}", with: String(format: "%.0f", snapshot.precipMmH.rounded()))
            .replacingOccurrences(of: "{precip_prob}", with: String(snapshot.precipProb1h))
            .replacingOccurrences(of: "{vis_m}", with: visText)
    }

    private static func offlineFallbackBlock(
        pack: RoadConditionsPack,
        region: PreventionRegion,
        month: Int
    ) -> RoadConditionCopyBlock {
        let key: String
        switch region {
        case .burkina:
            if (6...9).contains(month) {
                key = "BF_RAINY"
            } else if [11, 12, 1, 2, 3].contains(month) {
                key = "BF_HARMATTAN"
            } else {
                key = "BF_DRY"
            }
        case .canada:
            key = [11, 12, 1, 2, 3, 4].contains(month) ? "CA_WINTER" : "CA_CLEAR"
        case .outsideKnownRegions, .unknown:
            // Région inconnue : aucune saison ni météo supposée (jamais l'hiver
            // canadien par défaut pour un conducteur au Burkina).
            return RoadConditionCopyBlock(
                titleFr: "Météo indisponible",
                motoAdviceFr: "Viim n'a pas encore votre position : les conditions locales s'afficheront dès qu'elle sera connue. Adaptez votre allure à ce que vous voyez.",
                carAdviceFr: "Viim n'a pas encore votre position : les conditions locales s'afficheront dès qu'elle sera connue. Adaptez votre allure à ce que vous voyez."
            )
        }
        return pack.offlineSeasonalFallbacks[key] ?? pack.clearConditions
    }

    private func handleNotificationAndBanner(
        for evaluation: RoadConditionEvaluation,
        vehicleType: VehicleType,
        isInActiveTrip: Bool,
        now: Date
    ) {
        guard let primary = evaluation.primary, primary.severity >= .high else {
            activeHazardBanner = nil
            return
        }

        if !dismissedHazardIDThisTrip.contains(primary.id) {
            activeHazardBanner = primary
        }

        guard !ProcessInfo.processInfo.environment.keys.contains("XCTestConfigurationFilePath") else {
            return
        }
        if let lastSent = lastNotificationByHazardID[primary.id],
           now.timeIntervalSince(lastSent) < Self.notificationCooldown {
            return
        }
        // Envoyer une notification locale si alerte critique ou pendant un trajet / alerte élevée
        guard primary.severity == .critical || isInActiveTrip || primary.severity == .high else {
            return
        }
        lastNotificationByHazardID[primary.id] = now

        let center = UNUserNotificationCenter.current()
        center.getNotificationSettings { settings in
            let sendBlock = {
                let content = UNMutableNotificationContent()
                content.title = primary.title
                content.body = primary.advice
                content.sound = .default
                let request = UNNotificationRequest(
                    identifier: "viim.weather.\(primary.id)",
                    content: content,
                    trigger: nil
                )
                center.add(request)
            }

            switch settings.authorizationStatus {
            case .authorized, .provisional, .ephemeral:
                sendBlock()
            case .notDetermined:
                center.requestAuthorization(options: [.alert, .sound]) { granted, _ in
                    if granted { sendBlock() }
                }
            default:
                break
            }
        }
    }
}
