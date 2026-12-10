import SwiftUI
import UIKit

struct ConduiteView: View {
    @EnvironmentObject private var tripManager: TripManager
    @EnvironmentObject private var onboardingStore: OnboardingStore
    @EnvironmentObject private var locationService: LocationService
    @ObservedObject private var sponsoredService = SponsoredContentService.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var hasAppeared = false

    private var summary: DrivingSummary {
        tripManager.last30DaysSummary
    }

    private var vehicleType: VehicleType {
        onboardingStore.profile?.vehicleType ?? .moto
    }

    private var globalScoreMetric: ReliableMetric<Int> {
        TripMetricsCalculator.summaryScoreMetric(summary)
    }

    private var speedMetric: ReliableMetric<Int> {
        TripMetricsCalculator.summarySpeedScoreMetric(summary)
    }

    private var weeklyComparison: DrivingWeeklyComparison? {
        DrivingInsights.weeklyComparison(
            current7Days: tripManager.last7DaysSummary,
            previous7Days: tripManager.previous7DaysSummary
        )
    }

    private var advice: DrivingAdviceResult {
        DrivingInsights.dynamicAdvice(
            summary: summary,
            speedScore: speedMetric.value,
            vehicleType: vehicleType
        )
    }

    private var indicators: [IndicatorSnapshot] {
        DrivingIndicator.allCases.map {
            IndicatorSnapshot.make($0, summary: summary, trips: tripManager.recentTrips, vehicleType: vehicleType)
        }
    }

    private var region: PreventionRegion {
        PreventionRegion.classifyForAmbientServices(location: locationService.latestLocation)
    }

    private var recentEditableTrip: TripRecord? {
        let cutoff = Date().addingTimeInterval(-48 * 3_600)
        return tripManager.recentTrips.first { $0.endDate >= cutoff }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    // 1. Synthèse 30 jours (pas de note globale : les indicateurs suffisent)
                    DrivingSummaryHero(summary: summary, vehicleType: vehicleType)
                    .staggeredAppear(hasAppeared, index: 0)

                    // 2. Dernier trajet (< 48 h) : Conducteur vs Passager
                    if let recentTrip = recentEditableTrip {
                        RecentTripRoleCard(
                            trip: recentTrip,
                            onSelectRole: { role in
                                tripManager.updateTripRole(role, for: recentTrip.id)
                            }
                        )
                        .staggeredAppear(hasAppeared, index: 1)
                    }

                    // 3. Vos indicateurs (30 jours, comparés à vos 30 jours précédents)
                    SectionHeaderRow(title: "Vos indicateurs · 30 derniers jours", icon: "circle.dashed")
                    ForEach(Array(indicators.enumerated()), id: \.element.id) { index, snapshot in
                        NavigationLink {
                            IndicatorDetailView(
                                snapshot: snapshot,
                                vehicleType: vehicleType,
                                trips: tripManager.recentTrips
                            )
                        } label: {
                            IndicatorCard(snapshot: snapshot, animate: hasAppeared)
                        }
                        .buttonStyle(PressableButtonStyle())
                        .staggeredAppear(hasAppeared, index: 2 + index)
                    }

                    // 4. Tous les trajets (la liste vit dans « Mes trajets », pas en double ici)
                    NavigationLink {
                        TripsListView()
                    } label: {
                        ViimLinkRow(icon: "list.bullet", title: "Mes trajets", detail: tripManager.recentTrips.isEmpty ? nil : "\(tripManager.recentTrips.count)")
                    }
                    .buttonStyle(PressableButtonStyle())

                    // 5. Autres repères et budget
                    SectionHeaderRow(title: "Autres repères", icon: "chart.bar.fill")
                    DrivingStatsGrid(summary: summary)
                        .staggeredAppear(hasAppeared, index: 6)

                    FuelBudgetCard(
                        summary: summary,
                        fuelSettings: onboardingStore.fuelSettings
                    )
                    .staggeredAppear(hasAppeared, index: 7)

                    // 7. Pour des trajets bien enregistrés
                    SectionHeaderRow(title: "Pour des trajets bien enregistrés", icon: "lightbulb.fill")
                    RecordingTipsCarousel()

                    // 8. Conseil du moment
                    DynamicAdviceCard(advice: advice)

                    // 9. Bons plans partenaires (optionnel, tout en bas)
                    if let offer = sponsoredService.offer(for: "conduite", region: region) {
                        SponsoredSlotCard(
                            offer: offer,
                            onHide30Days: { sponsoredService.hideOfferFor30Days(id: offer.id) }
                        )
                    }

                    // 10. Méthode de calcul
                    NavigationLink {
                        CalculationMethodView()
                    } label: {
                        ViimLinkRow(icon: "function", title: "Méthode de calcul")
                    }
                    .buttonStyle(PressableButtonStyle())
                }
                .padding(.horizontal, 14)
                .padding(.top, 12)
                .padding(.bottom, 32)
            }
            .background(ViimColors.sandBackground.ignoresSafeArea())
            .navigationTitle("driving.title")
            .onAppear {
                sponsoredService.refreshIfNeeded()
                guard !hasAppeared else { return }
                if reduceMotion {
                    hasAppeared = true
                } else {
                    withAnimation(.spring(response: ViimMotion.entranceResponse, dampingFraction: ViimMotion.entranceDamping)) {
                        hasAppeared = true
                    }
                }
            }
        }
    }
}

private struct SectionHeaderRow: View {
    let title: String
    let icon: String

    var body: some View {
        HStack(spacing: 6) {
            Image(systemName: icon)
                .font(.footnote.weight(.bold))
                .foregroundStyle(ViimColors.indigoPagne)
            Text(title)
                .font(.system(size: 16, weight: .bold))
                .foregroundStyle(ViimColors.inkNight)
            Spacer()
        }
        .padding(.horizontal, 2)
        .padding(.top, 2)
    }
}

/// Synthèse des 30 derniers jours : trois chiffres sûrs, sans note globale.
private struct DrivingSummaryHero: View {
    let summary: DrivingSummary
    let vehicleType: VehicleType

    private var sentence: String {
        guard summary.tripsCount > 0 else {
            return "Vos chiffres apparaîtront après votre premier trajet confirmé."
        }
        return "Trajets \(vehicleType.driverRoleLabel.lowercased()) uniquement : les trajets passager sont exclus."
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("30 DERNIERS JOURS")
                .font(.caption.weight(.bold))
                .tracking(0.8)
                .foregroundStyle(.white.opacity(0.7))
            HStack(alignment: .firstTextBaseline, spacing: 0) {
                heroValue("\(summary.tripsCount)", summary.tripsCount > 1 ? "trajets" : "trajet")
                heroValue(DrivingValueFormatter.distanceText(kilometers: summary.totalKm), "parcourus")
                heroValue(DrivingValueFormatter.durationText(seconds: summary.totalDurationSec), vehicleType == .voiture ? "au volant" : "au guidon")
            }
            ViimRoadLine()
                .stroke(ViimColors.soleilFaso.opacity(0.85), style: StrokeStyle(lineWidth: 2.5, lineCap: .round, dash: [2, 7]))
                .frame(height: 3)
            Text(sentence)
                .font(.footnote.weight(.medium))
                .foregroundStyle(.white.opacity(0.85))
        }
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            LinearGradient(colors: [ViimColors.indigoPagne, Color(hex: 0x202868)], startPoint: .topLeading, endPoint: .bottomTrailing)
        )
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .accessibilityElement(children: .combine)
    }

    private func heroValue(_ value: String, _ label: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value)
                .font(.system(size: 24, weight: .heavy, design: .rounded).monospacedDigit())
                .foregroundStyle(.white)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            Text(label)
                .font(.caption.weight(.semibold))
                .foregroundStyle(.white.opacity(0.7))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct ViimRoadLine: Shape {
    func path(in rect: CGRect) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: rect.minX, y: rect.midY))
        p.addLine(to: CGPoint(x: rect.maxX, y: rect.midY))
        return p
    }
}

private struct RecentTripRoleCard: View {
    let trip: TripRecord
    let onSelectRole: (TripRole) -> Void
    @Namespace private var rolePillNamespace
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var selectedIsPassenger: Bool {
        trip.role == .passagerTransport
    }

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text("Dernier trajet · \(DrivingValueFormatter.distanceText(kilometers: trip.distanceKm))")
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(ViimColors.inkNight)
                    Spacer()
                    Text(trip.endDate.formatted(date: .omitted, time: .shortened))
                        .font(.footnote)
                        .foregroundStyle(ViimColors.slateMuted)
                }

                Text("Vous étiez…")
                    .font(.footnote)
                    .foregroundStyle(ViimColors.slateMuted)

                HStack(spacing: 6) {
                    roleButton(
                        title: trip.vehicleType.driverRoleLabel,
                        icon: trip.vehicleType.symbolName,
                        isSelected: !selectedIsPassenger
                    ) {
                        triggerSelectionHaptic()
                        onSelectRole(.conducteur)
                    }

                    roleButton(
                        title: "Passager (taxi, bus)",
                        icon: "person.fill",
                        isSelected: selectedIsPassenger
                    ) {
                        triggerSelectionHaptic()
                        onSelectRole(.passagerTransport)
                    }
                }
                .padding(4)
                .background(ViimColors.sandBackground)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))

                if selectedIsPassenger {
                    Text("Trajet passager exclu de votre note et du carburant.")
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(ViimColors.slateMuted)
                }
            }
        }
    }

    private func roleButton(
        title: String,
        icon: String,
        isSelected: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            if reduceMotion {
                action()
            } else {
                withAnimation(.spring(response: 0.25, dampingFraction: 0.8)) {
                    action()
                }
            }
        } label: {
            HStack(spacing: 5) {
                Image(systemName: icon)
                    .font(.footnote.weight(.bold))
                Text(title)
                    .font(.footnote.weight(.bold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
            }
            .foregroundStyle(isSelected ? .white : ViimColors.inkNight)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 8)
            .background {
                if isSelected {
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .fill(ViimColors.indigoPagne)
                        .matchedGeometryEffect(id: "rolePill", in: rolePillNamespace)
                }
            }
        }
        .buttonStyle(.plain)
    }

    private func triggerSelectionHaptic() {
        UISelectionFeedbackGenerator().selectionChanged()
    }
}

private struct DrivingStatsGrid: View {
    let summary: DrivingSummary

    private var avgSpeedText: String {
        guard let avgSpeed = DrivingInsights.averageSpeedKmh(summary: summary) else {
            return "—"
        }
        return String(format: "%.0f km/h", avgSpeed.rounded())
    }

    private var avgDistanceText: String {
        guard let avgDist = DrivingInsights.averageDistanceKm(summary: summary) else {
            return "—"
        }
        return DrivingValueFormatter.distanceText(kilometers: avgDist)
    }

    private var nightText: String {
        guard let pct = DrivingInsights.nightSharePercent(summary: summary) else {
            return "—"
        }
        return "\(pct) %"
    }

    var body: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
            StatTile(value: avgSpeedText, label: "Vitesse moyenne")
            StatTile(value: avgDistanceText, label: "Distance par trajet")
            StatTile(value: nightText, label: "De nuit")
        }
    }
}

private struct FuelBudgetCard: View {
    let summary: DrivingSummary
    let fuelSettings: FuelSettings

    private var litersPer100KmText: String {
        guard let l100 = DrivingInsights.litersPer100Km(summary: summary) else {
            return "—"
        }
        let formatted = l100.formatted(.number.precision(.fractionLength(1)).locale(Locale(identifier: "fr_FR")))
        return "≈ \(formatted) L pour 100 km"
    }

    private var costPerTripText: String {
        guard let minor = DrivingInsights.averageCostPerTripMinorUnits(summary: summary),
              let currency = summary.fuelCurrency else {
            return "—"
        }
        return "≈ \(DrivingValueFormatter.moneyText(minorUnits: minor, currency: currency)) / trajet"
    }

    private var costPer100KmText: String {
        guard let minor = DrivingInsights.averageCostPer100KmMinorUnits(summary: summary),
              let currency = summary.fuelCurrency else {
            return "—"
        }
        return "≈ \(DrivingValueFormatter.moneyText(minorUnits: minor, currency: currency)) / 100 km"
    }

    private var sourceFooterText: String {
        let locality = (fuelSettings.locality?.isEmpty == false ? fuelSettings.locality! : "Secteur local")
        let sourceText: String = switch fuelSettings.source {
        case .officialPublicData: "Prix officiel"
        case .userProvided: "Prix saisi par vous"
        case .unverifiedDefault, nil: "Prix à confirmer"
        }
        let dateText = fuelSettings.capturedAt?.formatted(date: .abbreviated, time: .omitted) ?? ""
        if dateText.isEmpty {
            return "\(sourceText) · \(locality)"
        }
        return "\(sourceText) · \(locality) · \(dateText)"
    }

    private var hasCost: Bool {
        DrivingInsights.averageCostPerTripMinorUnits(summary: summary) != nil && summary.fuelCurrency != nil
    }

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Label("Budget carburant", systemImage: "fuelpump.fill")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(ViimColors.inkNight)
                    Spacer()
                    NavigationLink {
                        ProfilView()
                    } label: {
                        Text("Prix du litre")
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(ViimColors.indigoPagne)
                    }
                }

                if hasCost {
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(costPerTripText)
                                .font(.system(size: 20, weight: .heavy, design: .rounded).monospacedDigit())
                                .foregroundStyle(ViimColors.inkNight)
                            Text("Coût moyen par trajet")
                                .font(.caption)
                                .foregroundStyle(ViimColors.slateMuted)
                        }
                        Spacer(minLength: 8)
                        VStack(alignment: .trailing, spacing: 2) {
                            Text(costPer100KmText)
                                .font(.footnote.weight(.bold))
                                .foregroundStyle(ViimColors.inkNight)
                            Text("Aux 100 km")
                                .font(.caption)
                                .foregroundStyle(ViimColors.slateMuted)
                        }
                    }
                    Text(sourceFooterText)
                        .font(.caption)
                        .foregroundStyle(ViimColors.slateMuted)
                } else {
                    Text("Renseignez le prix du litre pour estimer ce que vos trajets vous coûtent.")
                        .font(.footnote)
                        .foregroundStyle(ViimColors.slateMuted)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }
}

private struct DynamicAdviceCard: View {
    let advice: DrivingAdviceResult

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Label(advice.title, systemImage: "sun.max.fill")
                .font(.footnote.weight(.bold))
                .foregroundStyle(ViimColors.soleilText)
            Text(advice.message)
                .font(.footnote.weight(.medium))
                .foregroundStyle(ViimColors.inkNight)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(hex: 0xFFF7E2))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(ViimColors.soleilFaso.opacity(0.6), lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}
