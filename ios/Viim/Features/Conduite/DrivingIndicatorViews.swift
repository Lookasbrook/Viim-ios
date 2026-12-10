import SwiftUI

// MARK: - Présentation des indicateurs

struct IndicatorSnapshot: Identifiable, Equatable {
    let indicator: DrivingIndicator
    /// Valeur des 30 derniers jours (score /100 ou L/100 km), nil si indisponible.
    let value: Double?
    let comparison: IndicatorComparison

    var id: String { indicator.rawValue }

    static func make(
        _ indicator: DrivingIndicator,
        summary: DrivingSummary,
        trips: [TripRecord],
        vehicleType: VehicleType
    ) -> IndicatorSnapshot {
        let comparison = DrivingIndicators.comparison(indicator, trips: trips, vehicleType: vehicleType)
        let fallback: Double?
        switch indicator {
        case .speed:
            fallback = TripMetricsCalculator.summarySpeedScoreMetric(summary).value.map(Double.init)
        case .smoothness:
            fallback = summary.avgScoreFluidite.map(Double.init)
        case .consumption:
            fallback = DrivingInsights.litersPer100Km(summary: summary)
        }
        return IndicatorSnapshot(indicator: indicator, value: comparison.current ?? fallback, comparison: comparison)
    }
}

extension DrivingIndicator {
    var title: String {
        switch self {
        case .speed: return "Score vitesse estimé"
        case .smoothness: return "Variations de vitesse"
        case .consumption: return "Consommation estimée"
        }
    }

    var subtitle: String {
        switch self {
        case .speed: return "Durée et ampleur au-dessus du seuil Viim"
        case .smoothness: return "Freinages et accélérations, score estimé"
        case .consumption: return "Litres pour 100 km, d'après votre véhicule"
        }
    }

    var symbol: String {
        switch self {
        case .speed: return "speedometer"
        case .smoothness: return "point.topleft.down.curvedto.point.bottomright.up"
        case .consumption: return "fuelpump.fill"
        }
    }

    var shortLabel: String {
        switch self {
        case .speed: return "Vitesse"
        case .smoothness: return "Variations"
        case .consumption: return "Carburant"
        }
    }

    func valueText(_ value: Double?) -> String {
        guard let value else { return "—" }
        switch self {
        case .speed, .smoothness:
            return "\(Int(value.rounded()))"
        case .consumption:
            return value.formatted(.number.precision(.fractionLength(1)).locale(Locale(identifier: "fr_FR")))
        }
    }

    var unitText: String { self == .consumption ? "L/100 km" : "/100" }

    func tint(for value: Double?) -> Color {
        guard let value else { return ViimColors.slateMuted }
        if self == .consumption { return ViimColors.indigoPagne }
        if value >= 80 { return ViimColors.vertNere }
        if value >= 60 { return ViimColors.warning }
        return ViimColors.laterite
    }

    func comparisonText(_ comparison: IndicatorComparison) -> String {
        switch comparison.outcome {
        case .insufficientData:
            return "Pas encore assez de trajets pour comparer"
        case .stable:
            return "Stable par rapport à vos 30 jours précédents"
        case .better, .worse:
            guard let delta = comparison.delta else { return "" }
            let magnitude = Int(abs(delta).rounded())
            let sign = delta >= 0 ? "+" : "−"
            let unit = self == .consumption ? " %" : " pts"
            return "\(sign)\(magnitude)\(unit) par rapport à vos 30 jours précédents"
        }
    }

    func comparisonColor(_ comparison: IndicatorComparison) -> Color {
        switch comparison.outcome {
        case .better: return ViimColors.vertNere
        case .worse: return ViimColors.laterite
        case .stable, .insufficientData: return ViimColors.slateMuted
        }
    }

    func comparisonSymbol(_ comparison: IndicatorComparison) -> String {
        switch comparison.outcome {
        case .better: return "arrow.up.forward.circle.fill"
        case .worse: return "arrow.down.forward.circle.fill"
        case .stable: return "equal.circle.fill"
        case .insufficientData: return "hourglass"
        }
    }

    /// Ce que l'indicateur mesure, en une phrase simple.
    var explanation: String {
        switch self {
        case .speed:
            return "Viim regarde combien de temps et de combien vous roulez au-dessus d'un seuil fixe propre à votre véhicule (80 km/h moto, 100 km/h voiture, 35 km/h vélo, plus une marge). Viim ne connaît pas la limitation de chaque route : ce score ne dit pas si vous avez respecté le Code de la route."
        case .smoothness:
            return "Viim estime vos changements brusques de vitesse à partir du GPS et des capteurs du téléphone, ramenés à la distance parcourue. La qualité dépend du signal GPS et de la position du téléphone."
        case .consumption:
            return "Viim estime les litres consommés à partir de la fiche de votre véhicule, de la distance et de votre façon de rouler. Ce n'est pas une mesure à la pompe : comparez-la à vos pleins réels."
        }
    }

    func advice(for vehicleType: VehicleType) -> String {
        switch (self, vehicleType) {
        case (.speed, .moto):
            return "Sur les grands axes, gardez une marge sous le seuil : à moto, chaque km/h en plus allonge la distance de freinage."
        case (.speed, _):
            return "Réglez votre allure sur la circulation et gardez de la marge avant les carrefours et les écoles."
        case (.smoothness, .moto):
            return "Relâchez la poignée plus tôt à l'approche des feux et des ralentisseurs : vous freinerez moins fort."
        case (.smoothness, _):
            return "Anticipez les arrêts en levant le pied plus tôt ; vous gagnez en douceur et en carburant."
        case (.consumption, .moto):
            return "Pneus bien gonflés, chaîne graissée et accélérations progressives réduisent la consommation."
        case (.consumption, _):
            return "Évitez les accélérations fortes et le moteur qui tourne à l'arrêt ; vérifiez la pression des pneus chaque mois."
        }
    }
}

// MARK: - Carte d'indicateur (écran Votre conduite)

struct IndicatorCard: View {
    let snapshot: IndicatorSnapshot
    let animate: Bool

    var body: some View {
        let indicator = snapshot.indicator
        let tint = indicator.tint(for: snapshot.value)
        ViimCard {
            HStack(spacing: 14) {
                ViimRing(
                    progress: indicator == .consumption ? nil : snapshot.value.map { $0 / 100 },
                    tint: tint,
                    lineWidth: 7,
                    animate: animate
                ) {
                    VStack(spacing: 0) {
                        if indicator == .consumption, snapshot.value != nil {
                            Image(systemName: indicator.symbol)
                                .font(.caption.weight(.bold))
                                .foregroundStyle(tint)
                        }
                        Text(indicator.valueText(snapshot.value))
                            .font(.system(size: indicator == .consumption ? 17 : 20, weight: .heavy, design: .rounded).monospacedDigit())
                            .foregroundStyle(snapshot.value == nil ? ViimColors.slateMuted : ViimColors.inkNight)
                            .minimumScaleFactor(0.7)
                    }
                }
                .frame(width: 66, height: 66)

                VStack(alignment: .leading, spacing: 4) {
                    Text(indicator.title)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(ViimColors.inkNight)
                    Text(indicator.subtitle)
                        .font(.caption)
                        .foregroundStyle(ViimColors.slateMuted)
                        .fixedSize(horizontal: false, vertical: true)
                    Label(indicator.comparisonText(snapshot.comparison), systemImage: indicator.comparisonSymbol(snapshot.comparison))
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(indicator.comparisonColor(snapshot.comparison))
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.bold))
                    .foregroundStyle(ViimColors.slateMuted.opacity(0.7))
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityHint("Ouvre le détail")
    }
}

// MARK: - Page détail d'un indicateur

struct IndicatorDetailView: View {
    let snapshot: IndicatorSnapshot
    let vehicleType: VehicleType
    let trips: [TripRecord]

    private var recentEligible: [TripRecord] {
        Array(DrivingIndicators.eligibleTrips(trips, vehicleType: vehicleType).prefix(8))
    }

    var body: some View {
        let indicator = snapshot.indicator
        let tint = indicator.tint(for: snapshot.value)
        ScrollView {
            VStack(spacing: 12) {
                ViimCard {
                    VStack(spacing: 12) {
                        Text("30 derniers jours")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(ViimColors.slateMuted)
                            .textCase(.uppercase)
                        ViimRing(
                            progress: indicator == .consumption ? nil : snapshot.value.map { $0 / 100 },
                            tint: tint,
                            lineWidth: 14
                        ) {
                            VStack(spacing: 2) {
                                Image(systemName: indicator.symbol)
                                    .font(.title3.weight(.bold))
                                    .foregroundStyle(tint)
                                Text(indicator.valueText(snapshot.value))
                                    .font(.system(size: 40, weight: .heavy, design: .rounded).monospacedDigit())
                                    .foregroundStyle(ViimColors.inkNight)
                                Text(snapshot.value == nil ? "Pas encore de données" : indicator.unitText)
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(ViimColors.slateMuted)
                            }
                        }
                        .frame(width: 180, height: 180)

                        Label(indicator.comparisonText(snapshot.comparison), systemImage: indicator.comparisonSymbol(snapshot.comparison))
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(indicator.comparisonColor(snapshot.comparison))
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                }

                ViimCard {
                    VStack(alignment: .leading, spacing: 8) {
                        Label("Ce que Viim mesure", systemImage: "eye")
                            .font(.subheadline.weight(.bold))
                        Text(indicator.explanation)
                            .font(.footnote)
                            .foregroundStyle(ViimColors.slateMuted)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }

                if indicator != .consumption, !recentEligible.isEmpty {
                    ViimCard {
                        VStack(alignment: .leading, spacing: 10) {
                            Label("Vos derniers trajets", systemImage: "road.lanes")
                                .font(.subheadline.weight(.bold))
                            Text("Pastille verte : score estimé d'au moins \(DrivingIndicators.markerThreshold)/100 sur ce trajet.")
                                .font(.caption)
                                .foregroundStyle(ViimColors.slateMuted)
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 14) {
                                    ForEach(recentEligible) { trip in
                                        TripMarkerDot(
                                            state: DrivingIndicators.marker(indicator, for: trip),
                                            symbol: indicator.symbol,
                                            label: trip.endDate.formatted(.dateTime.day().month(.abbreviated))
                                        )
                                    }
                                }
                                .padding(.vertical, 2)
                            }
                        }
                    }
                }

                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: vehicleType.symbolName)
                        .font(.headline)
                        .foregroundStyle(ViimColors.soleilText)
                        .frame(width: 34, height: 34)
                        .background(ViimColors.soleilFaso.opacity(0.18))
                        .clipShape(Circle())
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Conseil")
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(ViimColors.soleilText)
                        Text(indicator.advice(for: vehicleType))
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(ViimColors.inkNight)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color(hex: 0xFFF7E2))
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))

                NavigationLink {
                    CalculationMethodView()
                } label: {
                    Label("Méthode de calcul", systemImage: "function")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(ViimColors.indigoPagne)
                        .frame(maxWidth: .infinity)
                        .frame(height: 46)
                        .background(ViimColors.indigoPagne.opacity(0.08))
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(PressableButtonStyle())
            }
            .padding(14)
        }
        .background(ViimColors.sandBackground.ignoresSafeArea())
        .navigationTitle(indicator.shortLabel)
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - Méthode de calcul (page unique partagée)

struct CalculationMethodView: View {
    private struct Section: Identifiable {
        let id = UUID()
        let title: String
        let symbol: String
        let lines: [String]
    }

    private let sections: [Section] = [
        Section(
            title: "Quels trajets comptent",
            symbol: "checkmark.seal",
            lines: [
                "Seuls les trajets au volant ou au guidon, jugés fiables, entrent dans vos chiffres.",
                "Les trajets passager, taxi ou bus sont exclus de vos chiffres.",
                "Les moyennes sont pondérées par la distance : un long trajet compte plus qu'un court."
            ]
        ),
        Section(
            title: "Score vitesse estimé",
            symbol: "speedometer",
            lines: [
                "Seuil Viim : 80 km/h moto, 100 km/h voiture, 35 km/h vélo, plus une marge de tolérance.",
                "Le score baisse avec la durée passée au-dessus du seuil et avec l'ampleur du dépassement.",
                "Viim ne connaît pas les limitations de chaque route : ce n'est pas un contrôle du Code de la route."
            ]
        ),
        Section(
            title: "Variations de vitesse",
            symbol: "point.topleft.down.curvedto.point.bottomright.up",
            lines: [
                "Estimées à partir des accélérations GPS et des capteurs du téléphone, rapportées à la distance.",
                "Un téléphone qui bouge beaucoup ou un GPS faible rendent l'estimation moins sûre."
            ]
        ),
        Section(
            title: "Consommation estimée",
            symbol: "fuelpump",
            lines: [
                "Calculée avec la fiche de consommation de votre véhicule, la distance et votre conduite.",
                "Le coût utilise le prix du litre affiché avec sa source et sa date.",
                "C'est une estimation : vos pleins réels restent la référence."
            ]
        ),
        Section(
            title: "Comparaison avec vos 30 jours précédents",
            symbol: "calendar",
            lines: [
                "Viim compare les 30 derniers jours aux 30 jours d'avant, avec le même véhicule et la même méthode.",
                "Il faut au moins 5 trajets et 20 km dans chaque période ; sinon Viim l'indique.",
                "Écart de moins de 3 points (ou de 5 % pour le carburant) : « stable »."
            ]
        ),
        Section(
            title: "Ce que Viim ne mesure pas",
            symbol: "eye.slash",
            lines: [
                "L'usage du téléphone en roulant, la fatigue ou l'attention ne sont pas mesurés.",
                "Viim ne compare pas vos chiffres à ceux d'autres conducteurs."
            ]
        )
    ]

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                ForEach(sections) { section in
                    ViimCard {
                        VStack(alignment: .leading, spacing: 8) {
                            Label(section.title, systemImage: section.symbol)
                                .font(.subheadline.weight(.bold))
                            ForEach(section.lines, id: \.self) { line in
                                HStack(alignment: .firstTextBaseline, spacing: 8) {
                                    Circle()
                                        .fill(ViimColors.laterite)
                                        .frame(width: 5, height: 5)
                                    Text(line)
                                        .font(.footnote)
                                        .foregroundStyle(ViimColors.slateMuted)
                                        .fixedSize(horizontal: false, vertical: true)
                                }
                            }
                        }
                    }
                }
            }
            .padding(14)
        }
        .background(ViimColors.sandBackground.ignoresSafeArea())
        .navigationTitle("Méthode de calcul")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - Astuces d'enregistrement

struct RecordingTipsCarousel: View {
    private struct Tip: Identifiable {
        let id: Int
        let symbol: String
        let tint: Color
        let title: String
        let text: String
    }

    private let tips: [Tip] = [
        Tip(id: 0, symbol: "battery.50", tint: ViimColors.vertNere, title: "Batterie et chaleur",
            text: "Au-dessous de 20 % de batterie ou en plein soleil, le téléphone limite le GPS. Gardez-le à l'ombre et chargé."),
        Tip(id: 1, symbol: "leaf.circle", tint: ViimColors.soleilText, title: "Mode économie d'énergie",
            text: "Ce mode peut retarder la détection des départs. Désactivez-le si des trajets manquent."),
        Tip(id: 2, symbol: "iphone.gen3", tint: ViimColors.indigoPagne, title: "Téléphone bien placé",
            text: "Dans la poche ou fixé au guidon, mais pas en main : les mesures de variations restent plus justes."),
        Tip(id: 3, symbol: "person.2.fill", tint: ViimColors.laterite, title: "Passager ? Dites-le",
            text: "En taxi, bus ou à l'arrière d'une moto, marquez le trajet « Passager » : il sort de vos chiffres.")
    ]

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                ForEach(tips) { tip in
                    VStack(alignment: .leading, spacing: 8) {
                        Image(systemName: tip.symbol)
                            .font(.headline)
                            .foregroundStyle(tip.tint)
                            .frame(width: 36, height: 36)
                            .background(tip.tint.opacity(0.12))
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        Text(tip.title)
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(ViimColors.inkNight)
                        Text(tip.text)
                            .font(.caption)
                            .foregroundStyle(ViimColors.slateMuted)
                            .fixedSize(horizontal: false, vertical: true)
                        Spacer(minLength: 0)
                    }
                    .padding(14)
                    .frame(width: 230, height: 170, alignment: .topLeading)
                    .background(ViimColors.cardWarm)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .stroke(ViimColors.borderWarm, lineWidth: 1)
                    )
                }
            }
            .padding(.horizontal, 1)
        }
    }
}
