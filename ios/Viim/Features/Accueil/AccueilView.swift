import MapKit
import SwiftUI
import UIKit

struct AccueilView: View {
    @ObservedObject private var tripPlaces = TripPlaceResolver.shared
    @EnvironmentObject private var onboardingStore: OnboardingStore
    @EnvironmentObject private var locationService: LocationService
    @EnvironmentObject private var motionActivityService: MotionActivityService
    @EnvironmentObject private var protectionReadinessService: ProtectionReadinessService
    @EnvironmentObject private var tripManager: TripManager
    @EnvironmentObject private var vehicleModeDetector: VehicleModeConsistencyDetector
    @EnvironmentObject private var roadCompanionEngine: RoadCompanionEngine
    @EnvironmentObject private var roadConditionsEngine: RoadConditionsEngine
    @State private var hasAppeared = false

    var body: some View {
        NavigationStack {
            ScrollView {
                HomeHero(
                    firstName: onboardingStore.profile?.firstName,
                    vehicleType: onboardingStore.profile?.vehicleType,
                    statusKey: heroPillKey,
                    isTrackingActive: locationService.tripPhase == .active
                )
                VStack(spacing: 12) {

                    if let hazardBanner = roadConditionsEngine.activeHazardBanner {
                        WeatherHazardBanner(
                            hazard: hazardBanner,
                            onDismiss: { roadConditionsEngine.dismissBanner() }
                        )
                        .transition(.move(edge: .top).combined(with: .opacity))
                    }

                    if let approach = roadCompanionEngine.activeApproachAlert {
                        CompanionApproachBanner(
                            alert: approach,
                            onDismiss: { roadCompanionEngine.dismissApproachAlert() }
                        )
                        .transition(.move(edge: .top).combined(with: .opacity))
                    }

                    if let mismatch = vehicleModeDetector.mismatchAlert {
                        VehicleModeMismatchBanner(
                            alert: mismatch,
                            onDismiss: { vehicleModeDetector.dismissAlert() }
                        )
                        .transition(.move(edge: .top).combined(with: .opacity))
                    }

                    if protectionReadinessService.snapshot.collectionHealth.isBackgroundCaptureStalled {
                        CollectionStalledBanner(onOpenSettings: openSystemSettings)
                            .transition(.move(edge: .top).combined(with: .opacity))
                    }

                    if !locationService.collectionReadiness.isReadyForBackground {
                        AutoDetectionStatusCard(
                            authorizationState: locationService.authorizationState,
                            collectionReadiness: locationService.collectionReadiness,
                            movementPhase: motionActivityService.phase,
                            isMonitoring: locationService.isMonitoring,
                            isPassiveWakeupMonitoring: locationService.isPassiveWakeupMonitoring,
                            tripPhase: locationService.tripPhase,
                            collectionHealth: protectionReadinessService.snapshot.collectionHealth,
                            speedKmh: locationService.isCurrentSpeedFresh ? locationService.currentSpeedKmh : nil,
                            onEnableBackgroundDetection: {
                                locationService.requestBackgroundAuthorization()
                            },
                            onOpenSettings: openSystemSettings
                        )
                        .staggeredAppear(hasAppeared, index: 1)
                    }

                    if !roadConditionsEngine.evaluation.isOfflineFallback || roadConditionsEngine.evaluation.severity >= .moderate {
                        HomeWeatherStrip(evaluation: roadConditionsEngine.evaluation)
                            .staggeredAppear(hasAppeared, index: 1)
                    }

                    if let outcome = tripManager.lastPersistenceOutcome {
                        CaptureOutcomeCard(outcome: outcome)
                            .transition(.move(edge: .top).combined(with: .opacity))
                    }

                    if locationService.activeTrip != nil || locationService.tripPhase == .starting || locationService.tripPhase == .stopping {
                        ActiveTripStatusCard(
                            activeTrip: locationService.activeTrip,
                            tripPhase: locationService.tripPhase,
                            speedKmh: locationService.isCurrentSpeedFresh ? locationService.currentSpeedKmh : nil
                        )
                        .transition(.move(edge: .top).combined(with: .opacity))
                    }

                    DailySummaryCard(
                        summary: tripManager.todaySummary,
                        hasPersistenceError: tripManager.hasPersistenceError,
                        fuelSettings: onboardingStore.fuelSettings
                    )
                    .staggeredAppear(hasAppeared, index: 2)

                    VehicleTrackingCard(
                        profile: onboardingStore.profile,
                        statusKey: tripDetectionDetailKey,
                        statusStyle: tripDetectionStyle
                    )
                    .staggeredAppear(hasAppeared, index: 3)

                    HStack {
                        Text("home.recentTrips.title")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundStyle(ViimColors.text)
                        Spacer()
                        NavigationLink {
                            TripsListView()
                        } label: {
                            Label("Mes trajets", systemImage: "list.bullet")
                                .font(.caption.weight(.bold))
                        }
                        .foregroundStyle(ViimColors.blue)
                    }
                    .padding(.horizontal, 2)
                    .padding(.top, 2)

                    Group {
                        if tripManager.recentTrips.isEmpty {
                            RecentTripPlaceholderCard()
                        } else {
                            VStack(spacing: 10) {
                                ForEach(tripManager.recentTrips.prefix(3)) { trip in
                                    NavigationLink {
                                        TripDetailView(trip: trip, fuelSettings: onboardingStore.fuelSettings)
                                    } label: {
                                        // Même ligne que « Mes trajets » : un seul gabarit de trajet dans l'app.
                                        TripListRow(trip: trip, places: tripPlaces.places[trip.id])
                                    }
                                    .buttonStyle(PressableButtonStyle())
                                    .onAppear { tripPlaces.request(trip) }
                                }
                            }
                        }
                    }
                    .staggeredAppear(hasAppeared, index: 4)
                }
                .padding(.horizontal, 14)
                .padding(.bottom, 18)
                .animation(.spring(response: 0.45, dampingFraction: 0.85), value: locationService.tripPhase)
                .animation(.spring(response: 0.45, dampingFraction: 0.85), value: tripManager.lastPersistenceOutcome)
                .animation(.spring(response: 0.45, dampingFraction: 0.85), value: vehicleModeDetector.mismatchAlert)
                .animation(.spring(response: 0.45, dampingFraction: 0.85), value: roadConditionsEngine.activeHazardBanner)
            }
            .ignoresSafeArea(edges: .top)
            .background(ViimColors.background.ignoresSafeArea())
            .navigationTitle("home.title")
            .toolbar(.hidden, for: .navigationBar)
        }
        .onAppear {
            guard !hasAppeared else { return }
            hasAppeared = true
        }
    }

    private func openSystemSettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) {
            UIApplication.shared.open(url)
        }
    }

    private var heroPillKey: LocalizedStringKey {
        if locationService.tripPhase == .active {
            return "location.trip.active"
        }
        return locationService.collectionReadiness.isReadyForBackground
            ? "home.hero.ready"
            : "home.hero.locationRequired"
    }

    private var tripDetectionDetailKey: LocalizedStringKey {
        switch protectionReadinessService.snapshot.tripCollection {
        case .configurationRequired(let readiness):
            return readiness.statusKey
        case .standby:
            return "home.monitoring.status.passiveWakeup"
        case .collecting:
            return locationService.tripPhase.statusKey
        }
    }

    private var tripDetectionStyle: ViimChip.Style {
        switch tripDetectionTone {
        case .success: return .success
        case .warning: return .warning
        case .danger: return .danger
        case .blue: return .neutral
        }
    }

    private var tripDetectionTint: Color {
        tripDetectionTone.tint
    }

    private var tripDetectionTone: HomeStatusTone {
        HomeStatusPresenter.tripCollection(
            protectionReadinessService.snapshot.tripCollection
        ).tone
    }
}

private struct CaptureOutcomeCard: View {
    let outcome: TripPersistenceOutcome

    var body: some View {
        ViimCard {
            HStack(spacing: 10) {
                Image(systemName: iconName)
                    .foregroundStyle(tint)
                    .frame(width: 28, height: 28)
                VStack(alignment: .leading, spacing: 3) {
                    Text(titleKey)
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(ViimColors.text)
                    Text(detailKey)
                        .font(.caption)
                        .foregroundStyle(ViimColors.muted)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 0)
            }
        }
    }

    private var titleKey: LocalizedStringKey {
        switch outcome {
        case .persisted, .duplicate: "home.capture.persisted.title"
        case .rejected: "home.capture.rejected.title"
        case .failedRetryable: "home.capture.retry.title"
        }
    }

    private var detailKey: LocalizedStringKey {
        switch outcome {
        case .persisted: "home.capture.persisted.detail"
        case .duplicate: "home.capture.duplicate.detail"
        case .rejected: "home.capture.rejected.detail"
        case .failedRetryable: "home.capture.retry.detail"
        }
    }

    private var iconName: String {
        switch outcome {
        case .persisted, .duplicate: "checkmark.circle.fill"
        case .rejected: "location.slash.fill"
        case .failedRetryable: "arrow.clockwise.circle.fill"
        }
    }

    private var tint: Color {
        switch outcome {
        case .persisted, .duplicate: ViimColors.success
        case .rejected: ViimColors.warning
        case .failedRetryable: ViimColors.red
        }
    }
}

struct HomeStatusPresentation: Equatable {
    let detailKey: String
    let tone: HomeStatusTone

    var localizedDetailKey: LocalizedStringKey {
        LocalizedStringKey(detailKey)
    }

    var tint: Color {
        tone.tint
    }
}

enum HomeStatusTone: Equatable {
    case success
    case warning
    case danger
    case blue

    var tint: Color {
        switch self {
        case .success:
            return ViimColors.success
        case .warning:
            return ViimColors.warning
        case .danger:
            return ViimColors.danger
        case .blue:
            return ViimColors.blue
        }
    }
}

enum HomeStatusPresenter {
    static func tripCollection(
        _ state: TripCollectionProtectionState
    ) -> HomeStatusPresentation {
        switch state {
        case .configurationRequired(let readiness):
            return HomeStatusPresentation(
                detailKey: readiness.statusKeyString,
                tone: readiness.isPermissionBlocked ? .danger : .warning
            )
        case .standby:
            return HomeStatusPresentation(
                detailKey: "home.monitoring.status.passiveWakeup",
                tone: .blue
            )
        case .collecting:
            return HomeStatusPresentation(
                detailKey: "home.monitoring.status.gpsConfirming",
                tone: .blue
            )
        }
    }

    static func collectionHealth(
        _ state: CollectionHealthState
    ) -> HomeStatusPresentation {
        switch state {
        case .unavailable:
            return HomeStatusPresentation(
                detailKey: "collection.health.unavailable",
                tone: .danger
            )
        case .configurationRequired(let readiness):
            return HomeStatusPresentation(
                detailKey: readiness.statusKeyString,
                tone: readiness.isPermissionBlocked ? .danger : .warning
            )
        case .persistenceAtRisk:
            return HomeStatusPresentation(
                detailKey: "collection.health.persistenceRisk",
                tone: .danger
            )
        case .probableDataLoss:
            return HomeStatusPresentation(
                detailKey: "collection.health.probableLoss",
                tone: .danger
            )
        case .receivingFreshSamples:
            return HomeStatusPresentation(
                detailKey: "collection.health.fresh",
                tone: .success
            )
        case .recentlyObserved:
            return HomeStatusPresentation(
                detailKey: "collection.health.recent",
                tone: .blue
            )
        case .clockUntrusted:
            return HomeStatusPresentation(
                detailKey: "collection.health.clockUntrusted",
                tone: .warning
            )
        case .noRecentEvidence:
            return HomeStatusPresentation(
                detailKey: "collection.health.noRecentEvidence",
                tone: .warning
            )
        case .awaitingFirstEvidence:
            return HomeStatusPresentation(
                detailKey: "collection.health.awaitingEvidence",
                tone: .blue
            )
        }
    }

    static func tripDetectionTone(
        readiness: LocationCollectionReadiness,
        isMonitoring: Bool,
        isPassiveWakeupMonitoring: Bool
    ) -> HomeStatusTone {
        let state: TripCollectionProtectionState
        if !readiness.isReadyForBackground {
            state = .configurationRequired(readiness)
        } else if isMonitoring {
            state = .collecting
        } else if isPassiveWakeupMonitoring {
            state = .standby
        } else {
            state = .configurationRequired(.passiveWakeupPending)
        }
        return tripCollection(state).tone
    }

    static func collisionDetection(
        _ state: AutomaticCollisionProtectionState
    ) -> HomeStatusPresentation {
        switch state {
        case .unavailable:
            return HomeStatusPresentation(
                detailKey: "home.status.collisionDetection.unavailable",
                tone: .warning
            )
        }
    }

    static func manualAlerts(
        _ state: ManualAlertProtectionState
    ) -> HomeStatusPresentation {
        switch state {
        case .unavailable:
            return HomeStatusPresentation(
                detailKey: "home.status.familyAlert.unavailable",
                tone: .danger
            )
        case .notConfigured:
            return HomeStatusPresentation(
                detailKey: "home.status.familyAlert.empty",
                tone: .blue
            )
        case .needsCorrection:
            return HomeStatusPresentation(
                detailKey: "assistance.contacts.needsCorrection",
                tone: .danger
            )
        case .configuredUnverified:
            return HomeStatusPresentation(
                detailKey: "home.status.familyAlert.unverified",
                tone: .warning
            )
        }
    }

    static func network(_ state: ProtectionNetworkState) -> HomeStatusPresentation {
        HomeStatusPresentation(
            detailKey: state == .online ? "status.online" : "status.offlineReady",
            tone: state == .online ? .success : .warning
        )
    }
}

/// En-tête « Horizon » : un ciel qui suit l'heure réelle (aube, jour, crépuscule, nuit)
/// se courbe en horizon et se fond dans le fond sable. Aucune donnée inventée :
/// seules l'heure, la date, le prénom et l'état réel de détection sont affichés.
private struct HomeHero: View {
    let firstName: String?
    var vehicleType: VehicleType? = nil
    var statusKey: LocalizedStringKey = "home.monitoring.status.passiveWakeup"
    var isTrackingActive = false

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var drift = false
    @State private var risen = false

    private let curveDepth: CGFloat = 44

    var body: some View {
        let period = SkyPeriod.current()
        ZStack(alignment: .topLeading) {
            HorizonSky(period: period, drift: drift)
                .clipShape(HorizonShape(depth: curveDepth))
                .overlay(HorizonRim(depth: curveDepth, glow: period.glow, risen: risen))

            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .center) {
                    HStack(spacing: 0) {
                        Text(verbatim: "Viim")
                        Text(verbatim: ".").foregroundStyle(ViimColors.laterite)
                    }
                    .font(.system(size: 19, weight: .heavy, design: .rounded))
                    .foregroundStyle(.white)

                    Spacer()

                    NavigationLink {
                        ProfilView()
                    } label: {
                        Image(systemName: "person.fill")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 40, height: 40)
                            .background(.ultraThinMaterial, in: Circle())
                            .overlay(Circle().strokeBorder(.white.opacity(0.22), lineWidth: 0.6))
                            .environment(\.colorScheme, .dark)
                    }
                    .accessibilityLabel(Text("profile.open"))
                }

                Spacer(minLength: 18)

                Text(Date.now.formatted(.dateTime.weekday(.wide).day().month(.wide)).uppercased())
                    .font(.caption.weight(.semibold))
                    .tracking(1.6)
                    .foregroundStyle(.white.opacity(0.66))

                Text(greetingKey)
                    .font(.system(.title2, design: .rounded).weight(.regular))
                    .foregroundStyle(.white.opacity(0.88))
                    .padding(.top, 6)

                Text(displayName)
                    .font(.system(size: 46, weight: .heavy, design: .rounded))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)

                statusCapsule
                    .padding(.top, 12)
            }
            .padding(.horizontal, 22)
            .padding(.top, 62)
            .padding(.bottom, curveDepth + 26)
            .opacity(risen ? 1 : 0)
            .offset(y: risen ? 0 : 10)
        }
        .frame(height: 360)
        .accessibilityElement(children: .contain)
        .onAppear {
            withAnimation(.easeOut(duration: 0.9)) { risen = true }
            guard !reduceMotion else { return }
            withAnimation(.easeInOut(duration: 9).repeatForever(autoreverses: true)) { drift = true }
        }
    }

    private var statusCapsule: some View {
        HStack(spacing: 7) {
            Circle()
                .fill(isTrackingActive ? Color(hex: 0x4ADE9A) : ViimColors.soleilFaso)
                .frame(width: 7, height: 7)
                .shadow(color: (isTrackingActive ? Color(hex: 0x4ADE9A) : ViimColors.soleilFaso).opacity(0.9), radius: 4)
            if let vehicleType {
                Image(systemName: vehicleType.symbolName)
                    .font(.footnote.weight(.semibold))
                    .accessibilityHidden(true)
            }
            Text(statusKey)
                .font(.footnote.weight(.semibold))
                .fixedSize(horizontal: false, vertical: true)
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 13)
        .padding(.vertical, 8)
        .background(.ultraThinMaterial, in: Capsule())
        .overlay(Capsule().strokeBorder(.white.opacity(0.22), lineWidth: 0.6))
        .environment(\.colorScheme, .dark)
    }

    private var greetingKey: LocalizedStringKey {
        let hour = Calendar.current.component(.hour, from: Date())
        return (5..<18).contains(hour) ? "home.greeting.morning" : "home.greeting.evening"
    }

    private var displayName: String {
        let trimmed = firstName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return trimmed.isEmpty ? String(localized: "home.greeting.defaultName") : trimmed
    }
}

/// Moment de la journée, déduit de l'heure locale uniquement.
enum SkyPeriod: Equatable {
    case dawn, day, dusk, night

    static func current(_ date: Date = .now, calendar: Calendar = .current) -> SkyPeriod {
        #if DEBUG
        switch UserDefaults.standard.string(forKey: "viimSkyPeriod") {
        case "dawn": return .dawn
        case "day": return .day
        case "dusk": return .dusk
        case "night": return .night
        default: break
        }
        #endif
        switch calendar.component(.hour, from: date) {
        case 5..<8: return .dawn
        case 8..<17: return .day
        case 17..<20: return .dusk
        default: return .night
        }
    }

    /// Trois bandes du haut vers l'horizon.
    var bands: [Color] {
        switch self {
        case .dawn: return [Color(hex: 0x1B2256), Color(hex: 0x6A4A8E), Color(hex: 0xF29267)]
        case .day: return [Color(hex: 0x23408F), Color(hex: 0x3F6FC4), Color(hex: 0xF3C07A)]
        case .dusk: return [Color(hex: 0x161C4A), Color(hex: 0x6E3468), Color(hex: 0xE8743B)]
        case .night: return [Color(hex: 0x070B1E), Color(hex: 0x141A45), Color(hex: 0x2E2A68)]
        }
    }

    var glow: Color {
        switch self {
        case .night: return Color(hex: 0x8C9BFF)
        case .dusk: return ViimColors.laterite
        default: return ViimColors.soleilFaso
        }
    }

    var hasStars: Bool { self == .night || self == .dusk }
}

private struct HorizonSky: View {
    let period: SkyPeriod
    let drift: Bool

    var body: some View {
        let b = period.bands
        ZStack {
            if #available(iOS 18.0, *) {
                MeshGradient(
                    width: 3, height: 3,
                    points: [
                        [0, 0], [0.5, 0], [1, 0],
                        [0, drift ? 0.42 : 0.55], [drift ? 0.62 : 0.38, drift ? 0.5 : 0.58], [1, drift ? 0.6 : 0.45],
                        [0, 1], [0.5, 1], [1, 1]
                    ],
                    colors: [
                        b[0], b[0], b[1],
                        b[1], b[1].mix(b[0], 0.3), b[1],
                        b[2], b[2].mix(b[1], 0.35), b[2]
                    ]
                )
            } else {
                LinearGradient(colors: b, startPoint: drift ? .topLeading : .top, endPoint: .bottom)
            }

            // Lueur qui monte de l'horizon (soleil ou lune selon l'heure).
            RadialGradient(colors: [period.glow.opacity(0.55), .clear], center: .bottom, startRadius: 4, endRadius: 230)
                .scaleEffect(x: 1.5, y: 1, anchor: .bottom)
                .offset(x: drift ? 18 : -18)
                .blendMode(.screen)

            if period.hasStars {
                StarField(opacity: period == .night ? 0.9 : 0.4)
            }

            // Grain fin pour un rendu « matière » plutôt que dégradé plat.
            Rectangle().fill(.white.opacity(0.025)).blendMode(.overlay)
        }
        .accessibilityHidden(true)
    }
}

private struct StarField: View {
    let opacity: Double
    private static let stars: [(CGFloat, CGFloat, CGFloat)] = {
        var g = SeededGenerator(seed: 7)
        return (0..<34).map { _ in
            (CGFloat.random(in: 0...1, using: &g), CGFloat.random(in: 0...0.62, using: &g), CGFloat.random(in: 0.8...2.0, using: &g))
        }
    }()

    var body: some View {
        Canvas { ctx, size in
            for (x, y, r) in Self.stars {
                let rect = CGRect(x: x * size.width, y: y * size.height, width: r, height: r)
                ctx.fill(Path(ellipseIn: rect), with: .color(.white.opacity(Double(r) / 2.0 * opacity)))
            }
        }
        .accessibilityHidden(true)
    }
}

private struct SeededGenerator: RandomNumberGenerator {
    var state: UInt64
    init(seed: UInt64) { state = seed }
    mutating func next() -> UInt64 {
        state &+= 0x9E3779B97F4A7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58476D1CE4E5B9
        z = (z ^ (z >> 27)) &* 0x94D049BB133111EB
        return z ^ (z >> 31)
    }
}

/// Ciel coupé par une courbe d'horizon : plus haute au centre, comme la Terre vue de haut.
private struct HorizonShape: Shape {
    let depth: CGFloat
    func path(in rect: CGRect) -> Path {
        Path { p in
            p.move(to: .zero)
            p.addLine(to: CGPoint(x: rect.maxX, y: 0))
            p.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
            p.addQuadCurve(to: CGPoint(x: 0, y: rect.maxY), control: CGPoint(x: rect.midX, y: rect.maxY - depth * 2))
            p.closeSubpath()
        }
    }
}

private struct HorizonArc: Shape {
    let depth: CGFloat
    func path(in rect: CGRect) -> Path {
        Path { p in
            p.move(to: CGPoint(x: 0, y: rect.maxY))
            p.addQuadCurve(to: CGPoint(x: rect.maxX, y: rect.maxY), control: CGPoint(x: rect.midX, y: rect.maxY - depth * 2))
        }
    }
}

/// Liseré lumineux le long de l'horizon, plus intense au centre.
private struct HorizonRim: View {
    let depth: CGFloat
    let glow: Color
    let risen: Bool

    var body: some View {
        let fade = LinearGradient(
            stops: [.init(color: .clear, location: 0), .init(color: glow, location: 0.5), .init(color: .clear, location: 1)],
            startPoint: .leading, endPoint: .trailing
        )
        ZStack {
            HorizonArc(depth: depth).stroke(fade, lineWidth: 10).blur(radius: 9).opacity(0.7)
            HorizonArc(depth: depth).stroke(fade, lineWidth: 1.6)
        }
        .opacity(risen ? 1 : 0)
        .accessibilityHidden(true)
    }
}

private extension Color {
    func mix(_ other: Color, _ amount: Double) -> Color {
        let a = UIColor(self), b = UIColor(other)
        var (r1, g1, b1, a1): (CGFloat, CGFloat, CGFloat, CGFloat) = (0, 0, 0, 0)
        var (r2, g2, b2, a2): (CGFloat, CGFloat, CGFloat, CGFloat) = (0, 0, 0, 0)
        a.getRed(&r1, green: &g1, blue: &b1, alpha: &a1)
        b.getRed(&r2, green: &g2, blue: &b2, alpha: &a2)
        let t = CGFloat(amount)
        return Color(red: r1 + (r2 - r1) * t, green: g1 + (g2 - g1) * t, blue: b1 + (b2 - b1) * t)
    }
}

private struct VehicleModeMismatchBanner: View {
    let alert: VehicleModeMismatchAlert
    let onDismiss: () -> Void

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    Image(systemName: "arrow.triangle.2.circlepath.circle.fill")
                        .font(.headline)
                        .foregroundStyle(ViimColors.warningText)
                    Text("home.modeMismatch.title")
                        .font(.system(size: 13, weight: .heavy))
                        .foregroundStyle(ViimColors.text)
                    Spacer(minLength: 0)
                    ViimChip(titleKey: LocalizedStringKey(alert.detectedMode.localizedTitleKey), style: .warning)
                }

                Text(
                    String.localizedStringWithFormat(
                        String(localized: "home.modeMismatch.detailFormat"),
                        String(localized: String.LocalizationValue(alert.detectedMode.localizedTitleKey)),
                        alert.confidence * 100,
                        alert.declaredVehicle.fallbackDisplayName
                    )
                )
                .font(.caption)
                .foregroundStyle(ViimColors.muted)
                .fixedSize(horizontal: false, vertical: true)

                HStack(spacing: 10) {
                    NavigationLink {
                        ProfilView()
                    } label: {
                        Text("home.modeMismatch.changeAction")
                            .font(.caption.weight(.bold))
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(ViimColors.blue)

                    Button("home.modeMismatch.dismissAction", action: onDismiss)
                        .font(.caption.weight(.semibold))
                        .buttonStyle(.bordered)
                        .tint(ViimColors.muted)
                }
            }
        }
    }
}

private struct CompanionApproachBanner: View {
    let alert: CompanionApproachAlert
    let onDismiss: () -> Void

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    Image(systemName: "shield.lefthalf.filled.badge.checkmark")
                        .font(.headline)
                        .foregroundStyle(severityColor)
                    Text("companion.banner.title")
                        .font(.system(size: 13, weight: .heavy))
                        .foregroundStyle(ViimColors.text)
                    Spacer(minLength: 0)
                    ViimChip(titleKey: LocalizedStringKey(alert.zone.severity.localizedTitleKey), style: chipStyle)
                }

                Text(
                    String.localizedStringWithFormat(
                        String(localized: "companion.banner.distanceFormat"),
                        alert.distanceMeters,
                        alert.zone.title
                    )
                )
                .font(.caption.weight(.bold))
                .monospacedDigit()
                .foregroundStyle(ViimColors.text)

                Text(LocalizedStringKey(alert.zone.sourceStatus.localizedBadgeKey))
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(ViimColors.muted)

                Text(verbatim: alert.tip)
                    .font(.caption)
                    .foregroundStyle(ViimColors.muted)
                    .fixedSize(horizontal: false, vertical: true)

                HStack {
                    Spacer()
                    Button("companion.banner.dismiss", action: onDismiss)
                        .font(.caption.weight(.bold))
                        .buttonStyle(.borderedProminent)
                        .controlSize(.small)
                        .tint(severityColor)
                }
            }
        }
    }

    private var severityColor: Color {
        switch alert.zone.severity {
        case .critical: return ViimColors.red
        case .high: return ViimColors.warningText
        case .medium: return ViimColors.blue
        }
    }

    private var chipStyle: ViimChip.Style {
        switch alert.zone.severity {
        case .critical: return .danger
        case .high: return .warning
        case .medium: return .neutral
        }
    }
}

/// Trace de trajet stylisee du hero : une route en pointilles qui se dessine,
/// un depart navy et une arrivee doree qui pulse doucement.
private struct HeroRoute: View {
    let drawn: Bool

    var body: some View {
        GeometryReader { proxy in
            let w = proxy.size.width
            let h = proxy.size.height

            ZStack {
                routePath(width: w, height: h)
                    .trim(from: 0, to: drawn ? 1 : 0)
                    .stroke(
                        LinearGradient(
                            colors: [.white.opacity(0.16), ViimColors.gold.opacity(0.85)],
                            startPoint: .leading,
                            endPoint: .trailing
                        ),
                        style: StrokeStyle(lineWidth: 2.5, lineCap: .round, dash: [1, 7])
                    )

                Circle()
                    .fill(.white.opacity(0.35))
                    .frame(width: 7, height: 7)
                    .position(x: w * 0.42, y: h * 0.88)

                PulsingDot(color: ViimColors.gold)
                    .position(x: w * 0.88, y: h * 0.60)
                    .opacity(drawn ? 1 : 0)
            }
        }
        .accessibilityHidden(true)
    }

    private func routePath(width: CGFloat, height: CGFloat) -> Path {
        Path { path in
            path.move(to: CGPoint(x: width * 0.42, y: height * 0.88))
            path.addCurve(
                to: CGPoint(x: width * 0.66, y: height * 0.72),
                control1: CGPoint(x: width * 0.54, y: height * 0.92),
                control2: CGPoint(x: width * 0.60, y: height * 0.82)
            )
            path.addCurve(
                to: CGPoint(x: width * 0.88, y: height * 0.60),
                control1: CGPoint(x: width * 0.74, y: height * 0.62),
                control2: CGPoint(x: width * 0.82, y: height * 0.60)
            )
        }
    }
}

private struct HomeWeatherStrip: View {
    let evaluation: RoadConditionEvaluation

    var body: some View {
        ViimCard {
            HStack(spacing: 10) {
                Image(systemName: iconName)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(tintColor)
                    .frame(width: 32, height: 32)
                    .background(tintColor.opacity(0.12))
                    .clipShape(Circle())

                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: evaluation.title)
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(ViimColors.text)
                    Text(verbatim: evaluation.advice)
                        .font(.caption)
                        .foregroundStyle(ViimColors.muted)
                        .lineLimit(2)
                }

                Spacer(minLength: 4)

                if let badge = evaluation.summaryBadgeText {
                    Text(verbatim: badge)
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(tintColor)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(tintColor.opacity(0.12))
                        .clipShape(Capsule())
                }
            }
        }
    }

    private var tintColor: Color {
        switch evaluation.severity {
        case .critical: ViimColors.red
        case .high: ViimColors.warningText
        case .moderate: ViimColors.blue
        case .info: ViimColors.green
        }
    }

    private var iconName: String {
        switch evaluation.severity {
        case .critical, .high: "exclamationmark.triangle.fill"
        case .moderate: "cloud.rain.fill"
        case .info: "cloud.sun.fill"
        }
    }
}

private struct WeatherHazardBanner: View {
    let hazard: RoadConditionHazard
    let onDismiss: () -> Void

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    Image(systemName: "cloud.bolt.rain.fill")
                        .font(.headline)
                        .foregroundStyle(tint)
                    Text(verbatim: hazard.title)
                        .font(.system(size: 13, weight: .heavy))
                        .foregroundStyle(ViimColors.text)
                    Spacer(minLength: 0)
                    Text(verbatim: hazard.metricLabel)
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(tint)
                }

                Text(verbatim: hazard.advice)
                    .font(.caption)
                    .foregroundStyle(ViimColors.muted)
                    .fixedSize(horizontal: false, vertical: true)

                HStack {
                    Spacer()
                    Button("companion.banner.dismiss", action: onDismiss)
                        .font(.caption.weight(.bold))
                        .buttonStyle(.borderedProminent)
                        .controlSize(.small)
                        .tint(tint)
                }
            }
        }
    }

    private var tint: Color {
        hazard.severity == .critical ? ViimColors.red : ViimColors.warningText
    }
}

private struct VehicleTrackingCard: View {
    let profile: UserProfile?
    let statusKey: LocalizedStringKey
    let statusStyle: ViimChip.Style

    var body: some View {
        // Photo pleine largeur, nom posé dessus : composition propre à Viim.
        VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .bottomLeading) {
                VehiclePhotoThumbnail(profile: profile)
                    .frame(maxWidth: .infinity)
                    .frame(height: 150)
                    .clipped()
                LinearGradient(colors: [.clear, .black.opacity(0.65)], startPoint: .center, endPoint: .bottom)
                HStack(alignment: .bottom) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(vehicleName)
                            .font(.system(size: 17, weight: .heavy))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                        if let vehicleYear {
                            Text(vehicleYear)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.white.opacity(0.8))
                        }
                    }
                    Spacer(minLength: 8)
                    ViimChip(titleKey: statusKey, style: statusStyle)
                }
                .padding(14)
            }
            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))

            if let attribution = photoResolution?.attribution {
                VehiclePhotoCreditLine(attribution: attribution)
                    .padding(.horizontal, 6)
            } else if hasNamedVehicle {
                // Le repli silhouette est volontaire (pas de photo verifiee
                // pour ce modele), mais sans cette ligne il se lit comme un
                // bug d'affichage. Cf. incident 2026-09-09.
                Text("vehicle.photo.unavailable")
                    .font(.caption2)
                    .foregroundStyle(ViimColors.muted)
                    .lineLimit(2)
                    .minimumScaleFactor(0.75)
                    .padding(.horizontal, 6)
            }
        }
    }

    private var photoResolution: VehiclePhotoResolution? {
        VehiclePhotoCatalog.resolve(for: profile)
    }

    private var hasNamedVehicle: Bool {
        guard let profile else { return false }
        return [profile.vehicleBrand, profile.vehicleModel]
            .contains { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    }

    private var vehicleName: String {
        guard let profile else {
            return String(localized: "home.vehicle.empty").uppercased()
        }
        let parts = [profile.vehicleBrand, profile.vehicleModel]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        return (parts.isEmpty ? profile.vehicleType.fallbackDisplayName : parts.joined(separator: " ")).uppercased()
    }

    private var vehicleYear: String? {
        guard let year = profile?.vehicleYear, !year.isEmpty else {
            return nil
        }
        return year
    }
}

private struct VehiclePhotoCreditLine: View {
    let attribution: VehiclePhotoAttribution

    var body: some View {
        HStack(spacing: 4) {
            Link(destination: attribution.sourceURL) {
                Text(
                    String.localizedStringWithFormat(
                        String(localized: "vehicle.photo.authorFormat"),
                        attribution.author
                    )
                )
            }
            Text(verbatim: "·")
            Link(attribution.license.displayName, destination: attribution.license.url)
            Text(verbatim: "·")
            Text("vehicle.photo.modified")
        }
        .font(.system(size: 10))
        .foregroundStyle(ViimColors.muted.opacity(0.8))
        .tint(ViimColors.muted)
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .accessibilityElement(children: .combine)
    }
}

private struct VehiclePhotoThumbnail: View {
    let profile: UserProfile?

    var body: some View {
        // Remplit le cadre donné par le parent (bannière pleine largeur).
        ZStack {
            if let resolution = VehiclePhotoCatalog.resolve(for: profile) {
                Image(resolution.assetName)
                    .resizable()
                    .scaledToFill()
            } else {
                LinearGradient(colors: [Color(hex: 0xEDF3F8), Color(hex: 0xDCE5EE)], startPoint: .top, endPoint: .bottom)
                VehicleIllustration(type: vehicleType, width: 150)
                    .frame(width: 150, height: 90)
                    .offset(y: -12)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .clipped()
        .shadow(color: ViimColors.text.opacity(0.12), radius: 6, x: 0, y: 3)
        .accessibilityHidden(true)
    }

    private var vehicleType: VehicleType {
        profile?.vehicleType ?? .moto
    }
}

/// Banniere bloquante affichee quand `isBackgroundCaptureStalled` est vrai :
/// un reglage systeme empeche la capture ecran verrouille alors que
/// l'utilisateur conduit regulierement. Non masquable : c'est la seule chose
/// qui aurait rendu l'incident 2026-08-20 visible en moins de trois semaines.
private struct CollectionStalledBanner: View {
    let onOpenSettings: () -> Void

    var body: some View {
        Button(action: onOpenSettings) {
            HStack(alignment: .top, spacing: 10) {
                Image(systemName: "exclamationmark.octagon.fill")
                    .font(.headline.weight(.bold))
                    .foregroundStyle(.white)

                VStack(alignment: .leading, spacing: 3) {
                    Text("home.collectionStalled.title")
                        .font(.system(size: 14, weight: .heavy))
                        .foregroundStyle(.white)
                        .fixedSize(horizontal: false, vertical: true)
                    Text("home.collectionStalled.detail")
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.92))
                        .fixedSize(horizontal: false, vertical: true)
                    Text("home.collectionStalled.action")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(.white)
                        .padding(.top, 2)
                }

                Spacer(minLength: 0)

                Image(systemName: "chevron.right")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.white.opacity(0.9))
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(ViimColors.danger, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(PressableButtonStyle())
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }
}

private struct AutoDetectionStatusCard: View {
    let authorizationState: LocationAuthorizationState
    let collectionReadiness: LocationCollectionReadiness
    let movementPhase: MovementDetectionPhase
    let isMonitoring: Bool
    let isPassiveWakeupMonitoring: Bool
    let tripPhase: TripDetectionPhase
    let collectionHealth: CollectionHealthSnapshot
    let speedKmh: Double?
    let onEnableBackgroundDetection: () -> Void
    let onOpenSettings: () -> Void

    private var isBackgroundCapable: Bool {
        collectionReadiness.isReadyForBackground
    }

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 8) {
                if !isBackgroundCapable {
                    HStack(spacing: 7) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .font(.caption.weight(.bold))
                        Text(collectionReadiness.headlineKey)
                            .font(.system(size: 13, weight: .heavy))
                            .fixedSize(horizontal: false, vertical: true)
                        Spacer(minLength: 0)
                    }
                    .foregroundStyle(collectionReadiness.isPermissionBlocked ? ViimColors.danger : ViimColors.warning)
                }

                HStack(spacing: 10) {
                    Image(systemName: "location.viewfinder")
                        .font(.headline.weight(.bold))
                        .foregroundStyle(tint)
                        .frame(width: 36, height: 36)
                        .background(tint.opacity(0.12))
                        .clipShape(Circle())

                    VStack(alignment: .leading, spacing: 3) {
                        Text("home.monitoring.title")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(ViimColors.text)
                        Text(detailKey)
                            .font(.caption)
                            .foregroundStyle(ViimColors.muted)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    Spacer(minLength: 8)

                    Text(speedText)
                        .font(.caption.weight(.bold))
                        .foregroundStyle(tint)
                }

                HStack(spacing: 7) {
                    Circle()
                        .fill(tint)
                        .frame(width: 7, height: 7)
                    Text(statusKey)
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(tint)
                    Spacer(minLength: 0)
                }

                if collectionReadiness == .foregroundOnly {
                    Button {
                        onEnableBackgroundDetection()
                    } label: {
                        Label("home.monitoring.background.action", systemImage: "lock.open.fill")
                            .font(.caption.weight(.bold))
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(ViimColors.blue)
                }

                if !isBackgroundCapable, authorizationState != .notDetermined {
                    Button {
                        onOpenSettings()
                    } label: {
                        Label("home.monitoring.background.openSettings", systemImage: "gearshape.fill")
                            .font(.caption.weight(.bold))
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                    .tint(ViimColors.blue)
                }
            }
        }
    }

    private var tint: Color {
        if !collectionReadiness.isReadyForBackground {
            return collectionReadiness.isPermissionBlocked ? ViimColors.danger : ViimColors.warning
        }
        return HomeStatusPresenter.collectionHealth(collectionHealth.state).tint
    }

    private var speedText: String {
        speedKmh.map(DrivingValueFormatter.speedText(kmh:))
            ?? String(localized: "format.score.empty")
    }

    private var detailKey: LocalizedStringKey {
        guard collectionReadiness.isReadyForBackground else {
            return collectionReadiness.detailKey
        }
        if !isMonitoring, isPassiveWakeupMonitoring {
            return "home.monitoring.passive.detail"
        }
        return isMonitoring ? tripPhase.statusKey : movementPhase.detailKey
    }

    private var statusKey: LocalizedStringKey {
        guard collectionReadiness.isReadyForBackground else {
            return collectionReadiness.statusKey
        }
        if !isMonitoring, isPassiveWakeupMonitoring {
            return "home.monitoring.status.passiveWakeup"
        }
        return isMonitoring ? "home.monitoring.status.gpsConfirming" : movementPhase.statusKey
    }
}

private struct ActiveTripStatusCard: View {
    let activeTrip: ActiveDetectedTrip?
    let tripPhase: TripDetectionPhase
    let speedKmh: Double?

    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { context in
            let elapsedSec = activeTrip.map { max(0, Int(context.date.timeIntervalSince($0.startedAt))) } ?? 0
            ViimCard {
                VStack(alignment: .leading, spacing: 9) {
                    HStack(spacing: 8) {
                        PulsingDot(color: ViimColors.success)
                        Text("home.activeTrip.title")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(ViimColors.text)
                        Spacer()
                        ViimChip(titleKey: tripPhase.statusKey, style: .success)
                    }

                    HStack(spacing: 8) {
                        SummaryMetricTile(
                            value: DrivingValueFormatter.distanceText(kilometers: (activeTrip?.distanceMeters ?? 0) / 1_000),
                            labelKey: "home.metric.distance.label",
                            color: ViimColors.blue
                        )
                        SummaryMetricTile(
                            value: DrivingValueFormatter.durationText(seconds: elapsedSec),
                            labelKey: "home.metric.duration.label",
                            color: ViimColors.navy
                        )
                        SummaryMetricTile(
                            value: speedKmh.map(DrivingValueFormatter.speedText(kmh:))
                                ?? String(localized: "format.score.empty"),
                            labelKey: "home.metric.speed.label",
                            color: ViimColors.success
                        )
                    }
                }
            }
        }
    }
}

private struct DailySummaryCard: View {
    let summary: DrivingSummary
    let hasPersistenceError: Bool
    let fuelSettings: FuelSettings

    var body: some View {
        ViimCard {
            VStack(spacing: 9) {
                HStack {
                    Text("home.summary.title")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(ViimColors.text)
                    Spacer()
                    ViimChip(titleKey: summaryStatusKey, style: summaryStatusStyle)
                }

                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 2), spacing: 10) {
                    SummaryMetricTile(
                        value: String(summary.tripsCount),
                        labelKey: "home.metric.trips.label"
                    )
                    SummaryMetricTile(
                        value: DrivingValueFormatter.distanceText(kilometers: summary.totalKm),
                        labelKey: "home.metric.distance.label"
                    )
                    SummaryMetricTile(
                        value: DrivingValueFormatter.durationText(seconds: summary.totalDurationSec),
                        labelKey: "home.metric.duration.label"
                    )
                    SummaryMetricTile(
                        value: costText,
                        labelKey: "home.metric.cost.label",
                        color: costMetric.value != nil ? ViimColors.inkNight : ViimColors.slateMuted
                    )
                }
            }
        }
    }

    private var summaryStatusKey: LocalizedStringKey {
        if hasPersistenceError { return "home.summary.persistenceError" }
        if summary.candidateTripCount == 0 { return "home.summary.waiting" }
        if summary.excludedTripCount > 0 { return "home.summary.partial" }
        return "home.summary.status"
    }

    private var summaryStatusStyle: ViimChip.Style {
        if hasPersistenceError { return .danger }
        if summary.candidateTripCount == 0 { return .neutral }
        if summary.excludedTripCount > 0 { return .warning }
        return .success
    }

    private var scoreMetric: ReliableMetric<Int> {
        TripMetricsCalculator.summaryScoreMetric(summary)
    }

    private var costText: String {
        let currency = summary.fuelCurrency ?? fuelSettings.currency
        let single = DrivingValueFormatter.moneyText(costMetric, currency: currency)
        return costMetric.value != nil ? "≈ \(single)" : single
    }

    private var costLabelKey: LocalizedStringKey {
        if costMetric.value != nil,
           summary.fuelCostEligibleTripCount < summary.includedTripCount {
            return "home.metric.cost.subtotal.label"
        }
        return "home.metric.cost.label"
    }

    private var scoreColor: Color {
        guard let score = scoreMetric.value else {
            return ViimColors.muted
        }
        if score >= 80 { return ViimColors.success }
        if score >= 60 { return ViimColors.warning }
        return ViimColors.danger
    }

    private var costMetric: ReliableMetric<Int> {
        TripMetricsCalculator.summaryFuelCostMetric(summary)
    }
}

private struct SummaryMetricTile: View {
    let value: String
    let labelKey: LocalizedStringKey
    var color: Color = ViimColors.text
    var isLarge = false

    var body: some View {
        VStack(spacing: 2) {
            Text(value)
                .font((isLarge ? Font.system(size: 34, weight: .heavy, design: .rounded) : Font.system(size: 17, weight: .bold, design: .rounded)).monospacedDigit())
                .foregroundStyle(color)
                .lineLimit(1)
                .minimumScaleFactor(0.65)
            Text(labelKey)
                .font(.caption2)
                .foregroundStyle(ViimColors.muted)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
        .frame(maxWidth: .infinity)
    }
}

private struct HomeStatusRow: View {
    let icon: String
    let titleKey: LocalizedStringKey
    let detailKey: LocalizedStringKey
    let tint: Color
    var showsDivider = true

    var body: some View {
        HStack(spacing: 11) {
            Image(systemName: icon)
                .font(.subheadline.weight(.bold))
                .foregroundStyle(tint)
                .frame(width: 34, height: 34)
                .background(Color(hex: 0xF0F5FA))
                .clipShape(Circle())

            Text(titleKey)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(ViimColors.text)

            Spacer(minLength: 8)

            HStack(spacing: 5) {
                Circle()
                    .fill(tint)
                    .frame(width: 7, height: 7)
                Text(detailKey)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(ViimColors.muted)
                    .multilineTextAlignment(.trailing)
                    .lineLimit(2)
                    .minimumScaleFactor(0.75)
            }
        }
        .padding(.vertical, 10)
        .overlay(alignment: .bottom) {
            if showsDivider {
                Rectangle()
                    .fill(Color(hex: 0xEDF2F6))
                    .frame(height: 1)
                    .padding(.leading, 45)
            }
        }
    }
}

private struct RecentTripPlaceholderCard: View {
    var body: some View {
        ViimCard {
            HStack(spacing: 10) {
                ZStack {
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(Color(hex: 0xE8F0E4))
                    MiniRoute()
                        .stroke(ViimColors.success, style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
                        .padding(10)
                }
                .frame(width: 74, height: 64)

                VStack(alignment: .leading, spacing: 5) {
                    HStack {
                        Text("home.recentTrips.empty.title")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(ViimColors.text)
                        Spacer()
                        ViimChip(titleKey: "home.recentTrips.empty.status", style: .neutral)
                    }
                    Text("home.recentTrips.empty.detail")
                        .font(.caption)
                        .foregroundStyle(ViimColors.muted)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }
}

private struct RecentTripCard: View {
    let trip: TripRecord
    let fuelSettings: FuelSettings

    var body: some View {
        ViimCard {
            HStack(spacing: 10) {
                RoundedRectangle(cornerRadius: 3, style: .continuous)
                    .fill(trip.vehicleType.tint)
                    .frame(width: 4, height: 56)

                TripRoutePreview(trip: trip)
                    .frame(width: 70, height: 64)

                VStack(alignment: .leading, spacing: 5) {
                    HStack(spacing: 8) {
                        Text(DrivingValueFormatter.tripDateText(trip.endDate))
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(ViimColors.text)
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                        Spacer(minLength: 6)
                        ViimChip(
                            titleKey: tripStatusTitleKey,
                            style: tripStatusStyle
                        )
                    }

                    HStack(spacing: 10) {
                        Label(
                            trip.isTrustedForDisplay
                                ? DrivingValueFormatter.distanceText(kilometers: trip.distanceKm)
                                : String(localized: "format.score.empty"),
                            systemImage: "road.lanes"
                        )
                        Label(
                            trip.isTrustedForDisplay
                                ? DrivingValueFormatter.durationText(seconds: trip.durationSec)
                                : String(localized: "format.score.empty"),
                            systemImage: "clock.fill"
                        )
                        Label(DrivingValueFormatter.scoreText(scoreMetric), systemImage: "star.fill")
                    }
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(ViimColors.muted)

                    HStack(spacing: 8) {
                        Label(
                            fuelCostText,
                            systemImage: "fuelpump.fill"
                        )
                        Spacer(minLength: 6)
                        Text("home.recentTrips.local")
                    }
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(ViimColors.muted)
                }
            }
        }
    }

    private var scoreMetric: ReliableMetric<Int> {
        TripMetricsCalculator.scoreMetric(for: trip)
    }

    private var tripStatusTitleKey: LocalizedStringKey {
        switch trip.qualityConfidence {
        case .reliable:
            return "home.recentTrips.saved"
        case .partial:
            return "home.recentTrips.partial"
        case .needsReview, .rejected:
            return "home.recentTrips.needsReview"
        }
    }

    private var tripStatusStyle: ViimChip.Style {
        trip.qualityConfidence == .reliable ? .success : .warning
    }

    private var fuelMetric: ReliableMetric<Int> {
        TripMetricsCalculator.fuelCostMetric(for: trip)
    }

    private var fuelCostText: String {
        // Meme garde que la distance, la duree, la vitesse et le score : un
        // trajet non fiable ne doit pas exposer un cout precis derive de sa
        // distance masquee.
        guard trip.isTrustedForDisplay else {
            return String(localized: "format.score.empty")
        }
        let currency = trip.fuelCurrency ?? .xof
        let text = DrivingValueFormatter.moneyText(fuelMetric, currency: currency)
        return fuelMetric.value != nil ? "≈ \(text)" : text
    }
}

struct TripRoutePreview: View {
    let trip: TripRecord

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(trip.vehicleType.tint.opacity(0.12))

            if validRoutePoints.count >= 2 {
                RouteShape(points: validRoutePoints)
                    .stroke(trip.vehicleType.tint, style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
                    .padding(10)
            } else {
                RouteUnavailableThumbnail(tint: trip.vehicleType.tint)
            }

            if validRoutePoints.count >= 2 {
                Image(systemName: trip.vehicleType.symbolName)
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.white)
                    .frame(width: 24, height: 24)
                    .background(trip.vehicleType.tint)
                    .clipShape(Circle())
                    .offset(x: 24, y: 18)
            }
        }
    }

    private var validRoutePoints: [TripRoutePoint] {
        guard trip.isTrustedForDisplay else {
            return []
        }
        return TripMetricsCalculator.validRoutePoints(from: trip.routePoints)
    }
}

private struct RouteUnavailableThumbnail: View {
    let tint: Color

    var body: some View {
        VStack(spacing: 3) {
            Image(systemName: "location.slash.fill")
                .font(.caption.weight(.bold))
                .foregroundStyle(tint)
            Text("trip.route.unavailable.short")
                .font(.system(size: 9, weight: .bold))
                .foregroundStyle(ViimColors.muted)
                .lineLimit(2)
                .minimumScaleFactor(0.75)
                .multilineTextAlignment(.center)
        }
        .padding(6)
    }
}

private struct RouteUnavailableMap: View {
    var body: some View {
        VStack(spacing: 8) {
            Image(systemName: "map.fill")
                .font(.title2.weight(.bold))
                .foregroundStyle(ViimColors.blue)
            Text("trip.route.unavailable.title")
                .font(.system(size: 14, weight: .bold))
                .foregroundStyle(ViimColors.text)
            Text("trip.route.unavailable.detail")
                .font(.caption)
                .foregroundStyle(ViimColors.muted)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(16)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(hex: 0xE8F0E4))
    }
}

struct TripDetailView: View {
    let trip: TripRecord
    let fuelSettings: FuelSettings
    @EnvironmentObject private var tripManager: TripManager
    @StateObject private var placeResolver = TripPlaceResolver.shared

    private var liveTrip: TripRecord {
        tripManager.recentTrips.first(where: { $0.id == trip.id }) ?? trip
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                TripRouteMapSection(trip: liveTrip)

                ViimCard {
                    VStack(alignment: .leading, spacing: 12) {
                        HStack(alignment: .top) {
                            TripPlacesLine(places: placeResolver.places[liveTrip.id])
                            Spacer(minLength: 8)
                        }
                        if liveTrip.role == .conducteur {
                            Divider()
                            Text("Repères du trajet")
                                .font(.subheadline.weight(.bold))
                            HStack(spacing: 28) {
                                TripMarkerDot(
                                    state: DrivingIndicators.marker(.speed, for: liveTrip),
                                    symbol: DrivingIndicator.speed.symbol,
                                    label: "Vitesse",
                                    size: 44
                                )
                                TripMarkerDot(
                                    state: DrivingIndicators.marker(.smoothness, for: liveTrip),
                                    symbol: DrivingIndicator.smoothness.symbol,
                                    label: "Variations",
                                    size: 44
                                )
                            }
                            Text("Vert : score estimé d'au moins \(DrivingIndicators.markerThreshold)/100. Pointillés : pas assez de données.")
                                .font(.caption)
                                .foregroundStyle(ViimColors.slateMuted)
                        }
                    }
                }
                .onAppear { placeResolver.request(liveTrip) }

                ViimCard {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Vous étiez sur ce trajet…")
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(ViimColors.slateMuted)

                        Picker(
                            "Rôle sur ce trajet",
                            selection: Binding(
                                get: { liveTrip.role == .passagerTransport ? TripRole.passagerTransport : TripRole.conducteur },
                                set: { newRole in
                                    tripManager.updateTripRole(newRole, for: liveTrip.id)
                                }
                            )
                        ) {
                            Text(liveTrip.vehicleType.driverRoleLabel).tag(TripRole.conducteur)
                            Text("Passager").tag(TripRole.passagerTransport)
                        }
                        .pickerStyle(.segmented)

                        if liveTrip.role == .passagerTransport {
                            Text("Trajet passager : exclu de vos chiffres de conduite et du budget carburant.")
                                .font(.footnote)
                                .foregroundStyle(ViimColors.slateMuted)
                        }
                    }
                }

                if !liveTrip.isTrustedForDisplay {
                    ViimCard {
                        Label {
                            VStack(alignment: .leading, spacing: 4) {
                                Text("trip.quality.needsReview.title")
                                    .font(.headline)
                                Text("trip.quality.needsReview.detail")
                                    .font(.caption)
                                    .foregroundStyle(ViimColors.muted)
                            }
                        } icon: {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .foregroundStyle(ViimColors.warningText)
                        }
                    }
                }

                ViimCard {
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 2), spacing: 12) {
                        SummaryMetricTile(
                            value: trustedText(DrivingValueFormatter.distanceText(kilometers: liveTrip.distanceKm)),
                            labelKey: "home.metric.distance.label",
                            color: ViimColors.inkNight
                        )
                        SummaryMetricTile(
                            value: trustedText(DrivingValueFormatter.durationText(seconds: liveTrip.durationSec)),
                            labelKey: "home.metric.duration.label",
                            color: ViimColors.inkNight
                        )
                        SummaryMetricTile(
                            value: trustedText(DrivingValueFormatter.speedText(kmh: liveTrip.avgSpeedKmh)),
                            labelKey: "trip.detail.avgSpeed",
                            color: ViimColors.inkNight
                        )
                        SummaryMetricTile(
                            value: DrivingValueFormatter.speedText(maxSpeedMetric),
                            labelKey: "trip.detail.maxSpeed",
                            color: maxSpeedMetric.confidence == .needsReview ? ViimColors.warningText : ViimColors.inkNight
                        )
                        SummaryMetricTile(
                            value: fuelCostText,
                            labelKey: "home.metric.cost.label",
                            color: fuelMetric.value != nil ? ViimColors.inkNight : ViimColors.slateMuted
                        )
                    }
                }

                // Données techniques repliées : utiles pour vérifier, pas pour lire.
                DisclosureGroup {
                    VStack(spacing: 12) {
                        TripMetricEvidenceCard(trip: liveTrip)
                        if liveTrip.isTrustedForDisplay, liveTrip.fuelLiters != nil {
                            TripFuelEvidenceCard(trip: liveTrip)
                        }
                        TripNavigationDataCard(trip: liveTrip)
                    }
                    .padding(.top, 10)
                } label: {
                    Label("Détails techniques", systemImage: "wrench.and.screwdriver")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(ViimColors.inkNight)
                }
                .tint(ViimColors.slateMuted)
                .padding(14)
                .background(ViimColors.cardWarm, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(ViimColors.borderWarm, lineWidth: 1))

                NavigationLink {
                    MissingTripHelpView()
                } label: {
                    ViimLinkRow(icon: "flag", title: "Ce trajet est faux ou incomplet ?", tint: ViimColors.laterite)
                }
                .buttonStyle(PressableButtonStyle())
            }
            .padding(14)
        }
        .viimPushedScreen()
        .navigationTitle("trip.detail.title")
        .navigationBarTitleDisplayMode(.inline)
    }

    private var maxSpeedMetric: ReliableMetric<Double> {
        TripMetricsCalculator.maxSpeedMetric(for: liveTrip)
    }

    private var fuelCostText: String {
        guard liveTrip.isTrustedForDisplay else {
            return String(localized: "format.score.empty")
        }
        let currency = liveTrip.fuelCurrency ?? .xof
        let text = DrivingValueFormatter.moneyText(fuelMetric, currency: currency)
        return fuelMetric.value != nil ? "≈ \(text)" : text
    }

    private var scoreMetric: ReliableMetric<Int> {
        TripMetricsCalculator.scoreMetric(for: liveTrip)
    }

    private var fuelMetric: ReliableMetric<Int> {
        TripMetricsCalculator.fuelCostMetric(for: liveTrip)
    }

    private func trustedText(_ value: String) -> String {
        liveTrip.isTrustedForDisplay ? value : String(localized: "format.score.empty")
    }
}

private struct TripMetricEvidenceCard: View {
    let trip: TripRecord

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Label("trip.quality.evidence.title", systemImage: "waveform.path.ecg.rectangle.fill")
                        .font(.system(size: 14, weight: .bold))
                    Spacer()
                    ViimChip(titleKey: confidenceKey, style: confidenceStyle)
                }

                Text("trip.quality.evidence.summary")
                    .font(.caption)
                    .foregroundStyle(ViimColors.muted)
                    .fixedSize(horizontal: false, vertical: true)

                TripDetailInfoRow(
                    titleKey: "trip.quality.evidence.gpsCoverage",
                    value: trip.coverageRatio.formatted(.percent.precision(.fractionLength(0)).locale(.current))
                )
                if trip.gpsAccuracyAvg >= 0 {
                    TripDetailInfoRow(
                        titleKey: "trip.quality.evidence.gpsAccuracy",
                        value: String.localizedStringWithFormat(
                            String(localized: "trip.quality.evidence.metersFormat"),
                            trip.gpsAccuracyAvg
                        )
                    )
                }
                TripDetailInfoRow(
                    titleKey: "trip.quality.evidence.maxGap",
                    value: DrivingValueFormatter.durationText(seconds: Int(trip.maxSampleGapSec.rounded()))
                )
                TripDetailInfoRow(
                    titleKey: "trip.quality.evidence.segments",
                    value: "\(trip.validSegmentCount) / \(trip.rejectedSegmentCount)"
                )
                TripDetailInfoRow(
                    titleKey: "trip.quality.evidence.formulas",
                    value: "\(TripMetricsCalculator.formulaVersion) · \(trip.qualityFormulaVersion)"
                )

                Text("trip.quality.evidence.provenance")
                    .font(.caption2)
                    .foregroundStyle(ViimColors.muted)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private var confidenceKey: LocalizedStringKey {
        switch trip.qualityConfidence {
        case .reliable:
            return "trip.quality.confidence.reliable"
        case .partial:
            return "trip.quality.confidence.partial"
        case .needsReview:
            return "trip.quality.confidence.needsReview"
        case .rejected:
            return "trip.quality.confidence.rejected"
        }
    }

    private var confidenceStyle: ViimChip.Style {
        switch trip.qualityConfidence {
        case .reliable:
            return .success
        case .partial:
            return .warning
        case .needsReview, .rejected:
            return .danger
        }
    }
}

private struct TripFuelEvidenceCard: View {
    let trip: TripRecord

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Label("trip.fuelEvidence.title", systemImage: "checkmark.seal.fill")
                        .font(.system(size: 14, weight: .bold))
                    Spacer()
                    ViimChip(titleKey: "driving.eco.estimatedTag", style: .neutral)
                }

                TripDetailInfoRow(
                    titleKey: "trip.fuelEvidence.vehicle",
                    value: trip.fuelProfileName ?? String(localized: "format.score.empty")
                )
                TripDetailInfoRow(
                    titleKey: "trip.fuelEvidence.baselineConsumption",
                    value: baselineConsumptionText
                )
                TripDetailInfoRow(
                    titleKey: "trip.fuelEvidence.dynamics",
                    value: dynamicsText
                )
                TripDetailInfoRow(
                    titleKey: "trip.fuelEvidence.elevation",
                    value: elevationText
                )
                TripDetailInfoRow(
                    titleKey: "trip.fuelEvidence.modeledFuel",
                    value: modeledFuelText
                )
                TripDetailInfoRow(
                    titleKey: "trip.fuelEvidence.modeledCost",
                    value: modeledCostText
                )
                TripDetailInfoRow(
                    titleKey: "trip.fuelEvidence.referenceResolution",
                    value: referenceResolutionText
                )
                TripDetailInfoRow(
                    titleKey: "trip.fuelEvidence.price",
                    value: priceText
                )
                if let source = trip.fuelPriceSourceIdentifier {
                    TripDetailInfoRow(
                        titleKey: "trip.fuelEvidence.priceSource",
                        value: [trip.fuelPriceLocality, source].compactMap { $0 }.joined(separator: " · ")
                    )
                }
                TripDetailInfoRow(
                    titleKey: "trip.fuelEvidence.formula",
                    value: trip.fuelFormulaVersion
                )

                Text("trip.fuelEvidence.disclaimer")
                    .font(.caption2)
                    .foregroundStyle(ViimColors.muted)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private var baselineConsumptionText: String {
        guard let value = trip.fuelProfileLitersPer100Km else {
            return String(localized: "format.score.empty")
        }
        return String.localizedStringWithFormat(
            String(localized: "trip.fuelEvidence.consumptionFormat"),
            value
        )
    }

    private var dynamicsText: String {
        guard let multiplier = trip.fuelDynamicsMultiplier else {
            return String(localized: "format.score.empty")
        }
        let effect = String.localizedStringWithFormat(
            String(localized: "trip.fuelEvidence.dynamicsFormat"),
            multiplier
        )
        guard let coverage = trip.fuelDynamicsCoverageRatio else {
            return effect + " · " + String(localized: "trip.fuelEvidence.notApplied")
        }
        let coverageText = coverage.formatted(
            .percent.precision(.fractionLength(0)).locale(.current)
        )
        let state = coverage >= VehicleFuelCatalog.minimumDynamicsCoverageRatio
            ? String(localized: "trip.fuelEvidence.applied")
            : String(localized: "trip.fuelEvidence.notApplied")
        return "\(effect) · \(coverageText) · \(state)"
    }

    private var elevationText: String {
        guard let multiplier = trip.fuelElevationMultiplier else {
            return String(localized: "format.score.empty")
        }
        let effect = String.localizedStringWithFormat(
            String(localized: "trip.fuelEvidence.dynamicsFormat"),
            multiplier
        )
        guard let coverage = trip.fuelElevationCoverageRatio else {
            return effect + " · " + String(localized: "trip.fuelEvidence.notApplied")
        }
        return effect + " · " + coverage.formatted(
            .percent.precision(.fractionLength(0)).locale(.current)
        )
    }

    private var modeledFuelText: String {
        guard let liters = trip.fuelLiters else {
            return String(localized: "format.score.empty")
        }
        if let lower = trip.fuelLitersLowerBound,
           let upper = trip.fuelLitersUpperBound {
            return String.localizedStringWithFormat(
                String(localized: "trip.fuelEvidence.modeledFuelRangeFormat"),
                lower,
                upper,
                liters
            )
        }
        return String.localizedStringWithFormat(
            String(localized: "trip.fuelEvidence.modeledFuelFormat"),
            liters
        )
    }

    private var modeledCostText: String {
        guard let currency = trip.fuelCurrency,
              let lower = trip.fuelCostLowerBoundMinorUnits,
              let upper = trip.fuelCostUpperBoundMinorUnits,
              let central = trip.fuelCostMinorUnits else {
            return String(localized: "trip.fuelEvidence.priceMissing")
        }
        return String.localizedStringWithFormat(
            String(localized: "trip.fuelEvidence.modeledCostRangeFormat"),
            moneyText(lower, currency: currency),
            moneyText(upper, currency: currency),
            moneyText(central, currency: currency)
        )
    }

    private var referenceResolutionText: String {
        switch trip.fuelReferenceResolution {
        case .bicycleZero:
            return String(localized: "trip.fuelEvidence.reference.bicycle")
        case .officialVariant:
            return String(localized: "trip.fuelEvidence.reference.official")
        case .indicativeModel:
            return String(localized: "trip.fuelEvidence.reference.indicative")
        case .calibratedFullTank:
            return String(localized: "trip.fuelEvidence.reference.calibrated")
        case nil:
            return String(localized: "trip.fuelEvidence.reference.legacy")
        }
    }

    private func moneyText(_ minorUnits: Int, currency: SupportedCurrency) -> String {
        DrivingValueFormatter.moneyText(
            .reliable(
                minorUnits,
                source: "TripStore.fuelCostRangeSnapshot",
                formulaVersion: trip.fuelFormulaVersion
            ),
            currency: currency
        )
    }

    private var priceText: String {
        guard let price = trip.fuelPricePerLiter,
              let currency = trip.fuelCurrency else {
            return String(localized: "trip.fuelEvidence.priceMissing")
        }
        let priceValue = price.formatted(
            .number.precision(.fractionLength(0...3)).locale(.current)
        )
        if let capturedAt = trip.fuelPriceCapturedAt {
            let date = capturedAt.formatted(date: .abbreviated, time: .omitted)
            return "\(priceValue) \(currency.shortUnitSymbol)/L · \(date)"
        }
        return "\(priceValue) \(currency.shortUnitSymbol)/L"
    }
}

private struct TripRouteMapSection: View {
    let trip: TripRecord

    var body: some View {
        // Carte pleine largeur, sans en-tête technique : le tracé parle de lui-même.
        Group {
            if validRoutePoints.count >= 2 {
                TripRouteMapView(routePoints: validRoutePoints, tint: trip.vehicleType.tint)
            } else {
                RouteUnavailableMap()
            }
        }
        .frame(height: 240)
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(ViimColors.borderWarm, lineWidth: 1))
    }

    private var validRoutePoints: [TripRoutePoint] {
        guard trip.isTrustedForDisplay else {
            return []
        }
        return TripMetricsCalculator.validRoutePoints(from: trip.routePoints)
    }
}

private struct TripRouteMapView: View {
    let routePoints: [TripRoutePoint]
    let tint: Color

    var body: some View {
        if routePoints.count >= 2 {
            if #available(iOS 17.0, *) {
                TripRouteMapModern(routePoints: routePoints, tint: tint)
            } else {
                TripRouteMapFallback(routePoints: routePoints, tint: tint)
            }
        } else {
            RouteUnavailableMap()
        }
    }
}

@available(iOS 17.0, *)
private struct TripRouteMapModern: View {
    let routePoints: [TripRoutePoint]
    let tint: Color
    @State private var position: MapCameraPosition

    init(routePoints: [TripRoutePoint], tint: Color) {
        self.routePoints = routePoints
        self.tint = tint
        _position = State(initialValue: .region(Self.region(for: routePoints)))
    }

    var body: some View {
        Map(position: $position, interactionModes: [.pan, .zoom]) {
            MapPolyline(coordinates: coordinates)
                .stroke(tint, lineWidth: 5)

            if let start = coordinates.first {
                Marker("trip.detail.start", systemImage: "play.fill", coordinate: start)
                    .tint(ViimColors.success)
            }

            if let end = coordinates.last {
                Marker("trip.detail.end", systemImage: "flag.fill", coordinate: end)
                    .tint(ViimColors.red)
            }
        }
    }

    private var coordinates: [CLLocationCoordinate2D] {
        routePoints.map(\.coordinate)
    }

    private static func region(for points: [TripRoutePoint]) -> MKCoordinateRegion {
        TripMapRegionBuilder.region(for: points)
    }
}

private struct TripRouteMapFallback: View {
    let routePoints: [TripRoutePoint]
    let tint: Color

    var body: some View {
        ZStack {
            Color(hex: 0xE8F0E4)
            if routePoints.count >= 2 {
                RouteShape(points: routePoints)
                    .stroke(tint, style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
                    .padding(18)
            } else {
                RouteUnavailableMap()
            }
        }
    }
}

private struct TripNavigationDataCard: View {
    let trip: TripRecord

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 10) {
                Text("trip.detail.gpsData")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(ViimColors.text)

                TripDetailInfoRow(
                    titleKey: "trip.detail.points",
                    value: DrivingValueFormatter.routePointsText(validRoutePoints.count)
                )

                if let elevationProfile {
                    TripDetailInfoRow(
                        titleKey: "trip.detail.elevation",
                        value: DrivingValueFormatter.elevationText(
                            gainMeters: elevationProfile.gainMeters,
                            lossMeters: elevationProfile.lossMeters
                        )
                    )
                    TripDetailInfoRow(
                        titleKey: "trip.detail.elevationCoverage",
                        value: elevationProfile.coverageRatio.formatted(
                            .percent.precision(.fractionLength(0)).locale(.current)
                        )
                    )
                }

                if let start = validRoutePoints.first {
                    TripDetailInfoRow(
                        titleKey: "trip.detail.start",
                        value: DrivingValueFormatter.coordinatesText(latitude: start.latitude, longitude: start.longitude)
                    )
                }

                if let end = validRoutePoints.last {
                    TripDetailInfoRow(
                        titleKey: "trip.detail.end",
                        value: DrivingValueFormatter.coordinatesText(latitude: end.latitude, longitude: end.longitude)
                    )
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var validRoutePoints: [TripRoutePoint] {
        guard trip.isTrustedForDisplay else {
            return []
        }
        return TripMetricsCalculator.validRoutePoints(from: trip.routePoints)
    }

    private var elevationProfile: ElevationProfile? {
        ElevationProfileAnalyzer.profile(
            routePoints: validRoutePoints,
            referenceDistanceKm: trip.distanceKm
        )
    }

    private var routeMetric: ReliableMetric<Int> {
        TripMetricsCalculator.routeMetric(points: trip.routePoints)
    }
}

private struct TripDetailInfoRow: View {
    let titleKey: LocalizedStringKey
    let value: String

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(titleKey)
                .font(.caption.weight(.semibold))
                .foregroundStyle(ViimColors.muted)
            Spacer(minLength: 12)
            Text(value)
                .font(.caption.weight(.bold))
                .foregroundStyle(ViimColors.text)
                .multilineTextAlignment(.trailing)
        }
    }
}

private enum TripMapRegionBuilder {
    static func region(for points: [TripRoutePoint]) -> MKCoordinateRegion {
        guard let first = points.first else {
            return MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: 12.3714, longitude: -1.5197),
                span: MKCoordinateSpan(latitudeDelta: 0.05, longitudeDelta: 0.05)
            )
        }

        let latitudes = points.map(\.latitude)
        let longitudes = points.map(\.longitude)
        let minLatitude = latitudes.min() ?? first.latitude
        let maxLatitude = latitudes.max() ?? first.latitude
        let minLongitude = longitudes.min() ?? first.longitude
        let maxLongitude = longitudes.max() ?? first.longitude
        let latitudeSpan = max((maxLatitude - minLatitude) * 1.6, 0.01)
        let longitudeSpan = max((maxLongitude - minLongitude) * 1.6, 0.01)

        return MKCoordinateRegion(
            center: CLLocationCoordinate2D(
                latitude: (minLatitude + maxLatitude) / 2,
                longitude: (minLongitude + maxLongitude) / 2
            ),
            span: MKCoordinateSpan(latitudeDelta: latitudeSpan, longitudeDelta: longitudeSpan)
        )
    }
}

private struct RouteShape: Shape {
    let points: [TripRoutePoint]

    func path(in rect: CGRect) -> Path {
        guard let first = points.first else {
            return Path()
        }

        let minLatitude = points.map(\.latitude).min() ?? first.latitude
        let maxLatitude = points.map(\.latitude).max() ?? first.latitude
        let minLongitude = points.map(\.longitude).min() ?? first.longitude
        let maxLongitude = points.map(\.longitude).max() ?? first.longitude
        let latitudeSpan = max(maxLatitude - minLatitude, 0.00001)
        let longitudeSpan = max(maxLongitude - minLongitude, 0.00001)

        var path = Path()
        for (index, point) in points.enumerated() {
            let x = rect.minX + CGFloat((point.longitude - minLongitude) / longitudeSpan) * rect.width
            let y = rect.maxY - CGFloat((point.latitude - minLatitude) / latitudeSpan) * rect.height
            let cgPoint = CGPoint(x: x, y: y)

            if index == 0 {
                path.move(to: cgPoint)
            } else {
                path.addLine(to: cgPoint)
            }
        }
        return path
    }
}

private struct MiniRoute: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.minX, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.minX + rect.width * 0.22, y: rect.maxY - rect.height * 0.30))
        path.addLine(to: CGPoint(x: rect.minX + rect.width * 0.20, y: rect.minY + rect.height * 0.36))
        path.addLine(to: CGPoint(x: rect.minX + rect.width * 0.58, y: rect.minY + rect.height * 0.28))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.minY))
        return path
    }
}

private extension TripDetectionPhase {
    var statusKey: LocalizedStringKey {
        switch self {
        case .idle: "location.trip.idle"
        case .starting: "location.trip.starting"
        case .active: "location.trip.active"
        case .stopping: "location.trip.stopping"
        }
    }

    var tint: Color {
        switch self {
        case .idle: ViimColors.blue
        case .starting: ViimColors.green
        case .active: ViimColors.success
        case .stopping: ViimColors.red
        }
    }
}

private extension MovementDetectionPhase {
    var statusKey: LocalizedStringKey {
        switch self {
        case .unavailable: "motion.status.unavailable"
        case .waitingForMovement: "motion.status.waiting"
        case .stationary: "motion.status.stationary"
        case .movementDetected: "motion.status.moving"
        }
    }

    var detailKey: LocalizedStringKey {
        switch self {
        case .unavailable: "motion.detail.unavailable"
        case .waitingForMovement: "motion.detail.waiting"
        case .stationary: "motion.detail.stationary"
        case .movementDetected: "motion.detail.moving"
        }
    }

    var tint: Color {
        switch self {
        case .unavailable: ViimColors.warning
        case .waitingForMovement: ViimColors.blue
        case .stationary: ViimColors.muted
        case .movementDetected: ViimColors.success
        }
    }
}

private extension LocationAuthorizationState {
    var statusKey: LocalizedStringKey {
        switch self {
        case .notDetermined: "location.permission.notDetermined"
        case .restricted: "location.permission.restricted"
        case .denied: "location.permission.denied"
        case .authorizedWhenInUse: "location.permission.whenInUse"
        case .authorizedAlways: "location.permission.always"
        }
    }
}

private extension LocationCollectionReadiness {
    var headlineKey: LocalizedStringKey {
        switch self {
        case .ready:
            return "home.monitoring.title"
        case .foregroundOnly:
            return "home.monitoring.background.headline"
        case .permissionNotDetermined, .permissionDenied, .permissionRestricted:
            return "home.monitoring.readiness.permissionHeadline"
        case .preciseLocationDisabled:
            return "home.monitoring.readiness.preciseHeadline"
        case .backgroundRefreshDisabled, .backgroundRefreshRestricted:
            return "home.monitoring.readiness.refreshHeadline"
        case .passiveWakeupPending:
            return "home.monitoring.readiness.wakeupHeadline"
        }
    }

    var statusKey: LocalizedStringKey {
        LocalizedStringKey(statusKeyString)
    }

    var statusKeyString: String {
        switch self {
        case .ready:
            return "home.monitoring.status.passiveWakeup"
        case .permissionNotDetermined:
            return "location.permission.notDetermined"
        case .permissionDenied:
            return "location.permission.denied"
        case .permissionRestricted:
            return "location.permission.restricted"
        case .foregroundOnly:
            return "location.permission.whenInUse"
        case .preciseLocationDisabled:
            return "home.monitoring.readiness.preciseStatus"
        case .backgroundRefreshDisabled:
            return "home.monitoring.readiness.refreshDisabledStatus"
        case .backgroundRefreshRestricted:
            return "home.monitoring.readiness.refreshRestrictedStatus"
        case .passiveWakeupPending:
            return "home.monitoring.readiness.wakeupStatus"
        }
    }

    var detailKey: LocalizedStringKey {
        switch self {
        case .ready:
            return "home.monitoring.passive.detail"
        case .permissionNotDetermined:
            return "home.monitoring.permission.detail"
        case .permissionDenied, .permissionRestricted:
            return "home.monitoring.denied.detail"
        case .foregroundOnly:
            return "home.monitoring.whenInUse.detail"
        case .preciseLocationDisabled:
            return "home.monitoring.readiness.preciseDetail"
        case .backgroundRefreshDisabled, .backgroundRefreshRestricted:
            return "home.monitoring.readiness.refreshDetail"
        case .passiveWakeupPending:
            return "home.monitoring.readiness.wakeupDetail"
        }
    }
}
