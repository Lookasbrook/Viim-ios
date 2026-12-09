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
                    // 1. Hero Soleil
                    DrivingSunHeroCard(
                        summary: summary,
                        vehicleType: vehicleType,
                        globalScore: globalScoreMetric.value,
                        scoreDelta: weeklyComparison?.scoreDelta,
                        animate: hasAppeared
                    )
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

                    // 3. Grille 3x2 Vos chiffres
                    SectionHeaderRow(title: "Vos chiffres · 30 derniers jours", icon: "chart.bar.fill")
                    DrivingStatsGrid(summary: summary)
                        .staggeredAppear(hasAppeared, index: 2)

                    // 4. Carburant & Budget
                    FuelBudgetCard(
                        summary: summary,
                        fuelSettings: onboardingStore.fuelSettings
                    )
                    .staggeredAppear(hasAppeared, index: 3)

                    // 5. Cette semaine vs la precedente
                    WeeklyTrendCard(comparison: weeklyComparison)
                        .staggeredAppear(hasAppeared, index: 4)

                    // 6. Ce qui compte dans votre note
                    SectionHeaderRow(title: "Ce qui compte dans votre note", icon: "gauge.medium")
                    CriteriaBreakdownSection(
                        summary: summary,
                        speedMetric: speedMetric,
                        highlightedCriterion: advice.highlightedCriterion,
                        animate: hasAppeared
                    )
                    .staggeredAppear(hasAppeared, index: 5)

                    // 7. Conseil du moment (dynamique)
                    DynamicAdviceCard(advice: advice)
                        .staggeredAppear(hasAppeared, index: 6)

                    // 8. Bons plans partenaires (optionnel, 0 animation, tout en bas)
                    if let offer = sponsoredService.offer(for: "conduite", region: region) {
                        SponsoredSlotCard(
                            offer: offer,
                            onHide30Days: { sponsoredService.hideOfferFor30Days(id: offer.id) }
                        )
                    }

                    // 9. Comprendre ma note
                    NavigationLink {
                        DrivingStyleDetailView(
                            summary: summary,
                            vehicleType: vehicleType,
                            speedMetric: speedMetric,
                            advice: advice
                        )
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: "info.circle.fill")
                            Text("Comprendre ma note")
                        }
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .frame(height: 46)
                        .background(ViimColors.indigoPagne)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                    .buttonStyle(PressableButtonStyle())
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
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

private struct DrivingSunHeroCard: View {
    let summary: DrivingSummary
    let vehicleType: VehicleType
    let globalScore: Int?
    let scoreDelta: Int?
    let animate: Bool

    private var statusInfo: (label: String, color: Color) {
        guard let globalScore else {
            return ("En attente", ViimColors.slateMuted)
        }
        if globalScore >= 80 { return ("Bonne conduite", ViimColors.vertNere) }
        if globalScore >= 60 { return ("À travailler", ViimColors.warningText) }
        return ("Attention", ViimColors.dangerRed)
    }

    private var subtitleText: String {
        guard globalScore != nil else {
            return "Effectuez vos premiers trajets pour voir votre note"
        }
        if summary.scoreEligibleTripCount < summary.includedTripCount {
            return "Calculée sur \(summary.scoreEligibleTripCount) trajets sur \(summary.includedTripCount)"
        }
        return "Basée sur \(summary.scoreEligibleTripCount) trajet\(summary.scoreEligibleTripCount > 1 ? "s" : "") au volant"
    }

    var body: some View {
        ZStack(alignment: .leading) {
            LinearGradient(
                colors: [ViimColors.indigoPagne, Color(hex: 0x202868)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )

            SunriseHorizon(vehicleType: vehicleType, animate: animate)

            HStack(spacing: 14) {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Votre note")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.white.opacity(0.88))

                    Text(subtitleText)
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(.white.opacity(0.82))
                        .fixedSize(horizontal: false, vertical: true)

                    if let scoreDelta {
                        TrendChip(delta: scoreDelta, label: "vs sem. dernière")
                            .padding(.top, 2)
                    }
                }

                Spacer(minLength: 8)

                SunScoreGauge(
                    score: globalScore,
                    statusLabel: statusInfo.label,
                    accentColor: statusInfo.color,
                    animate: animate
                )
            }
            .padding(16)
        }
        .frame(minHeight: 146)
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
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
                        title: "Au volant",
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
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
            StatTile(value: "\(summary.tripsCount)", label: "Trajets enregistrés", valueColor: ViimColors.indigoPagne)
            StatTile(value: DrivingValueFormatter.distanceText(kilometers: summary.totalKm), label: "Distance totale")
            StatTile(value: DrivingValueFormatter.durationText(seconds: summary.totalDurationSec), label: "Temps au volant")
            StatTile(value: avgSpeedText, label: "Vitesse moyenne")
            StatTile(value: avgDistanceText, label: "Distance par trajet")
            StatTile(value: nightText, label: "De nuit (19 h – 6 h)")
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

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Label("Carburant & Budget", systemImage: "fuelpump.fill")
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

                Text(litersPer100KmText)
                    .font(.system(size: 24, weight: .heavy, design: .rounded).monospacedDigit())
                    .foregroundStyle(ViimColors.vertNere)
                    .contentTransition(.numericText())

                HStack(spacing: 12) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(costPerTripText)
                            .font(.footnote.weight(.bold))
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
                    .font(.footnote)
                    .foregroundStyle(ViimColors.slateMuted)
            }
        }
    }
}

private struct WeeklyTrendCard: View {
    let comparison: DrivingWeeklyComparison?

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 8) {
                Label("Cette semaine vs la précédente", systemImage: "calendar")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(ViimColors.inkNight)

                if let comparison {
                    HStack(spacing: 8) {
                        TrendDeltaItem(label: "Trajets", value: signedInt(comparison.tripsDelta))
                        TrendDeltaItem(label: "Distance", value: "\(signedInt(comparison.kmDelta)) km")
                        if let scoreDelta = comparison.scoreDelta {
                            TrendDeltaItem(label: "Note", value: "\(signedInt(scoreDelta)) pt")
                        }
                        if let costDelta = comparison.costDeltaMinorUnits,
                           let currency = comparison.currency {
                            TrendDeltaItem(
                                label: "Budget",
                                value: "\(costDelta >= 0 ? "+" : "-")\(DrivingValueFormatter.moneyText(minorUnits: abs(costDelta), currency: currency))"
                            )
                        }
                    }
                } else {
                    Text("Effectuez au moins 3 trajets par semaine pour comparer votre évolution.")
                        .font(.footnote)
                        .foregroundStyle(ViimColors.slateMuted)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }

    private func signedInt(_ value: Int) -> String {
        value >= 0 ? "+\(value)" : "\(value)"
    }
}

private struct TrendDeltaItem: View {
    let label: String
    let value: String

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value)
                .font(.footnote.weight(.heavy).monospacedDigit())
                .foregroundStyle(ViimColors.inkNight)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Text(label)
                .font(.caption)
                .foregroundStyle(ViimColors.slateMuted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(8)
        .background(ViimColors.sandBackground)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}

private struct CriteriaBreakdownSection: View {
    let summary: DrivingSummary
    let speedMetric: ReliableMetric<Int>
    let highlightedCriterion: DrivingCriterionKind?
    let animate: Bool

    var body: some View {
        VStack(spacing: 10) {
            CriterionBarCard(
                icon: "speedometer",
                title: "Vitesse",
                detail: "Respect des allures adaptées aux rues et axes rapides.",
                score: speedMetric.value,
                isHighlighted: highlightedCriterion == .speed,
                animate: animate
            )

            if let fluidity = summary.avgScoreFluidite {
                CriterionBarCard(
                    icon: "waveform.path.ecg",
                    title: "Douceur",
                    detail: "Freinages progressifs et transitions sans à-coups.",
                    score: fluidity,
                    isHighlighted: highlightedCriterion == .smoothness,
                    animate: animate
                )
            }

            if let eco = summary.avgScoreEco {
                CriterionBarCard(
                    icon: "leaf.fill",
                    title: "Économie de carburant",
                    detail: "Accélérations souples pour limiter la consommation.",
                    score: eco,
                    isHighlighted: highlightedCriterion == .eco,
                    animate: animate
                )
            }
        }
    }
}

private struct CriterionBarCard: View {
    let icon: String
    let title: String
    let detail: String
    let score: Int?
    let isHighlighted: Bool
    let animate: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var pulseStep = 0

    private var chipStyle: ViimChip.Style {
        guard let score else { return .neutral }
        if score >= 80 { return .success }
        if score >= 60 { return .warning }
        return .danger
    }

    private var badgeKey: LocalizedStringKey {
        guard let score else { return "En attente" }
        if score >= 80 { return "Bien" }
        if score >= 60 { return "À travailler" }
        return "Attention"
    }

    private var barColor: Color {
        guard let score else { return ViimColors.slateMuted }
        if score >= 80 { return ViimColors.vertNere }
        if score >= 60 { return ViimColors.warning }
        return ViimColors.dangerRed
    }

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Label(title, systemImage: icon)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(ViimColors.inkNight)
                    Spacer()
                    ViimChip(titleKey: badgeKey, style: chipStyle)
                }

                if let score {
                    HStack(alignment: .firstTextBaseline, spacing: 4) {
                        Text("\(score)")
                            .font(.system(size: 26, weight: .heavy, design: .rounded).monospacedDigit())
                            .foregroundStyle(barColor)
                            .contentTransition(.numericText())
                        Text("/100")
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(ViimColors.slateMuted)
                    }

                    AnimatedProgressBar(
                        progress: CGFloat(score) / 100,
                        color: barColor,
                        animate: animate
                    )
                } else {
                    Text("— / 100")
                        .font(.system(size: 22, weight: .heavy, design: .rounded))
                        .foregroundStyle(ViimColors.slateMuted)
                }

                Text(detail)
                    .font(.footnote)
                    .foregroundStyle(ViimColors.slateMuted)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(ViimColors.soleilFaso, lineWidth: (isHighlighted && pulseStep % 2 == 1) ? 2.5 : 0)
        )
        .task(id: isHighlighted) {
            guard isHighlighted, !reduceMotion else {
                pulseStep = 0
                return
            }
            for step in 1...4 {
                try? await Task.sleep(nanoseconds: 260_000_000)
                withAnimation(.easeInOut(duration: ViimMotion.microDuration)) {
                    pulseStep = step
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

private struct DrivingStyleDetailView: View {
    let summary: DrivingSummary
    let vehicleType: VehicleType
    let speedMetric: ReliableMetric<Int>
    let advice: DrivingAdviceResult

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                DrivingSunHeroCard(
                    summary: summary,
                    vehicleType: vehicleType,
                    globalScore: TripMetricsCalculator.summaryScoreMetric(summary).value,
                    scoreDelta: nil,
                    animate: true
                )

                ViimCard {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Comment votre note est calculée")
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(ViimColors.inkNight)
                        Text("Viim évalue uniquement vos trajets fiables au volant ou au guidon selon trois repères simples : régularité de vitesse, douceur des freinages et économie de carburant.")
                            .font(.footnote)
                            .foregroundStyle(ViimColors.slateMuted)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }

                CriteriaBreakdownSection(
                    summary: summary,
                    speedMetric: speedMetric,
                    highlightedCriterion: advice.highlightedCriterion,
                    animate: true
                )

                DynamicAdviceCard(advice: advice)
            }
            .padding(14)
        }
        .background(ViimColors.sandBackground.ignoresSafeArea())
        .navigationTitle("Comprendre ma note")
        .navigationBarTitleDisplayMode(.inline)
    }
}
