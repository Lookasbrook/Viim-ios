import SwiftUI
import UIKit

/// « Mes trajets » : tous les trajets, filtrés par rôle, avec totaux 30 jours.
struct TripsListView: View {
    enum Filter: String, CaseIterable, Identifiable {
        case driver
        case passenger
        var id: String { rawValue }
        var title: String { self == .driver ? "Au volant / guidon" : "Passager et transport" }
    }

    @EnvironmentObject private var tripManager: TripManager
    @EnvironmentObject private var onboardingStore: OnboardingStore
    @StateObject private var places = TripPlaceResolver.shared
    @State private var filter: Filter = .driver

    private var filtered: [TripRecord] {
        tripManager.recentTrips.filter {
            filter == .driver ? $0.role == .conducteur : $0.role == .passagerTransport
        }
    }

    private var last30: [TripRecord] {
        let cutoff = Date().addingTimeInterval(-30 * 86_400)
        return filtered.filter { $0.endDate >= cutoff && $0.isTrustedForDisplay }
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 10, pinnedViews: []) {
                Picker("Rôle", selection: $filter) {
                    ForEach(Filter.allCases) { Text($0.title).tag($0) }
                }
                .pickerStyle(.segmented)

                totalsCard

                NavigationLink {
                    MissingTripHelpView()
                } label: {
                    HStack(spacing: 10) {
                        Image(systemName: "questionmark.circle.fill")
                            .foregroundStyle(ViimColors.indigoPagne)
                        Text("Un trajet manque ?")
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(ViimColors.inkNight)
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(ViimColors.slateMuted)
                    }
                    .padding(12)
                    .background(ViimColors.indigoPagne.opacity(0.06))
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .buttonStyle(PressableButtonStyle())

                if filtered.isEmpty {
                    ViimCard {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(filter == .driver ? "Aucun trajet au volant pour l'instant" : "Aucun trajet passager")
                                .font(.subheadline.weight(.bold))
                            Text(filter == .driver
                                 ? "Vos trajets apparaîtront ici dès que Viim aura confirmé un déplacement."
                                 : "Les trajets que vous marquez « Passager » sont rangés ici, hors de vos chiffres.")
                                .font(.footnote)
                                .foregroundStyle(ViimColors.slateMuted)
                        }
                    }
                } else {
                    ForEach(filtered) { trip in
                        NavigationLink {
                            TripDetailView(trip: trip, fuelSettings: onboardingStore.fuelSettings)
                        } label: {
                            TripListRow(trip: trip, places: places.places[trip.id])
                        }
                        .buttonStyle(PressableButtonStyle())
                        .onAppear { places.request(trip) }
                    }
                }
            }
            .padding(14)
        }
        .background(ViimColors.sandBackground.ignoresSafeArea())
        .navigationTitle("Mes trajets")
        .navigationBarTitleDisplayMode(.inline)
        .animation(.easeInOut(duration: ViimMotion.microDuration), value: filter)
    }

    private var totalsCard: some View {
        let km = last30.reduce(0) { $0 + $1.distanceKm }
        let seconds = last30.reduce(0) { $0 + $1.durationSec }
        return ViimCard {
            VStack(alignment: .leading, spacing: 10) {
                Text("30 derniers jours")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(ViimColors.slateMuted)
                    .textCase(.uppercase)
                HStack(spacing: 0) {
                    total(value: "\(last30.count)", label: last30.count > 1 ? "trajets" : "trajet")
                    total(value: DrivingValueFormatter.distanceText(kilometers: km), label: "parcourus")
                    total(value: DrivingValueFormatter.durationText(seconds: seconds), label: "en route")
                }
                if filter == .passenger {
                    Label("Exclus de vos chiffres de conduite", systemImage: "info.circle")
                        .font(.caption)
                        .foregroundStyle(ViimColors.slateMuted)
                }
            }
        }
    }

    private func total(value: String, label: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value)
                .font(.system(size: 20, weight: .heavy, design: .rounded).monospacedDigit())
                .foregroundStyle(ViimColors.inkNight)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            Text(label)
                .font(.caption)
                .foregroundStyle(ViimColors.slateMuted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct TripListRow: View {
    let trip: TripRecord
    let places: TripPlaceResolver.Places?

    var body: some View {
        ViimCard {
            HStack(spacing: 12) {
                TripRoutePreview(trip: trip)
                    .frame(width: 74, height: 74)

                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text(DrivingValueFormatter.tripDateText(trip.endDate))
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(ViimColors.inkNight)
                            .lineLimit(1)
                        Spacer(minLength: 4)
                        Text(trip.isTrustedForDisplay ? DrivingValueFormatter.distanceText(kilometers: trip.distanceKm) : "—")
                            .font(.footnote.weight(.heavy).monospacedDigit())
                            .foregroundStyle(ViimColors.indigoPagne)
                    }
                    TripPlacesLine(places: places, compact: true)
                    HStack(spacing: 10) {
                        Label(
                            trip.isTrustedForDisplay ? DrivingValueFormatter.durationText(seconds: trip.durationSec) : "—",
                            systemImage: "clock"
                        )
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(ViimColors.slateMuted)
                        Spacer(minLength: 0)
                        if trip.role == .conducteur {
                            TripMarkerDot(state: DrivingIndicators.marker(.speed, for: trip), symbol: DrivingIndicator.speed.symbol, label: "", size: 22)
                            TripMarkerDot(state: DrivingIndicators.marker(.smoothness, for: trip), symbol: DrivingIndicator.smoothness.symbol, label: "", size: 22)
                        } else {
                            Text("Exclu de vos chiffres")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(ViimColors.slateMuted)
                        }
                    }
                }
            }
        }
    }
}

/// Départ → arrivée, ou « Lieu indisponible ».
struct TripPlacesLine: View {
    let places: TripPlaceResolver.Places?
    var compact = false

    var body: some View {
        VStack(alignment: .leading, spacing: compact ? 2 : 6) {
            row(symbol: "circle.circle", text: places?.start)
            row(symbol: "mappin.circle.fill", text: places?.end)
        }
    }

    private func row(symbol: String, text: String?) -> some View {
        Label {
            Text(text ?? "Lieu indisponible")
                .lineLimit(1)
                .foregroundStyle(text == nil ? ViimColors.slateMuted : ViimColors.inkNight)
        } icon: {
            Image(systemName: symbol)
                .foregroundStyle(ViimColors.laterite)
        }
        .font(compact ? .caption : .footnote.weight(.semibold))
    }
}

/// Carrousel « Derniers trajets » de l'écran Votre conduite.
struct RecentTripsCarousel: View {
    let trips: [TripRecord]
    let fuelSettings: FuelSettings

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                ForEach(trips) { trip in
                    NavigationLink {
                        TripDetailView(trip: trip, fuelSettings: fuelSettings)
                    } label: {
                        VStack(alignment: .leading, spacing: 8) {
                            TripRoutePreview(trip: trip)
                                .frame(height: 92)
                            Text(DrivingValueFormatter.tripDateText(trip.endDate))
                                .font(.footnote.weight(.bold))
                                .foregroundStyle(ViimColors.inkNight)
                                .lineLimit(1)
                            HStack {
                                Text(trip.isTrustedForDisplay ? DrivingValueFormatter.distanceText(kilometers: trip.distanceKm) : "—")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(ViimColors.slateMuted)
                                Spacer()
                                Text(trip.role == .conducteur ? "Au volant" : "Passager")
                                    .font(.caption2.weight(.bold))
                                    .foregroundStyle(trip.role == .conducteur ? ViimColors.vertNere : ViimColors.slateMuted)
                            }
                        }
                        .padding(10)
                        .frame(width: 170)
                        .background(ViimColors.cardWarm)
                        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 16, style: .continuous)
                                .stroke(ViimColors.borderWarm, lineWidth: 1)
                        )
                    }
                    .buttonStyle(PressableButtonStyle())
                }
            }
            .padding(.horizontal, 1)
        }
    }
}

/// Aide locale « Un trajet manque ? » : vérifie les réglages sur l'appareil.
/// Rien n'est stocké ni envoyé.
struct MissingTripHelpView: View {
    @EnvironmentObject private var locationService: LocationService

    private struct Check: Identifiable {
        let id: String
        let ok: Bool
        let title: String
        let fix: String
    }

    private var checks: [Check] {
        let readiness = locationService.collectionReadiness
        return [
            Check(
                id: "always",
                ok: locationService.authorizationState == .authorizedAlways,
                title: "Localisation « Toujours »",
                fix: "Réglages → Viim → Position → Toujours."
            ),
            Check(
                id: "auto",
                ok: locationService.trackingMode == .automaticBackground,
                title: "Détection automatique activée",
                fix: "Profil → Suivi des trajets → Automatique."
            ),
            Check(
                id: "precise",
                ok: readiness != .preciseLocationDisabled,
                title: "Position exacte",
                fix: "Réglages → Viim → Position → Position exacte."
            ),
            Check(
                id: "refresh",
                ok: readiness != .backgroundRefreshDisabled && readiness != .backgroundRefreshRestricted,
                title: "Actualisation en arrière-plan",
                fix: "Réglages → Général → Actualisation en arrière-plan → Viim."
            ),
            Check(
                id: "power",
                ok: !ProcessInfo.processInfo.isLowPowerModeEnabled,
                title: "Mode économie d'énergie désactivé",
                fix: "Centre de contrôle ou Réglages → Batterie."
            )
        ]
    }

    private let causes = [
        "Vous avez fermé Viim en le balayant vers le haut : iOS ne le relance pas toujours.",
        "Le trajet était très court (moins de 2 minutes ou quelques centaines de mètres).",
        "Le départ a été détecté tard : le début du trajet peut manquer.",
        "Le téléphone était éteint, sans batterie ou très chaud."
    ]

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                ViimCard {
                    VStack(alignment: .leading, spacing: 10) {
                        Label("Vérifications sur ce téléphone", systemImage: "checklist")
                            .font(.subheadline.weight(.bold))
                        ForEach(checks) { check in
                            HStack(alignment: .top, spacing: 10) {
                                Image(systemName: check.ok ? "checkmark.circle.fill" : "exclamationmark.circle.fill")
                                    .foregroundStyle(check.ok ? ViimColors.vertNere : ViimColors.laterite)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(check.title)
                                        .font(.footnote.weight(.semibold))
                                    if !check.ok {
                                        Text(check.fix)
                                            .font(.caption)
                                            .foregroundStyle(ViimColors.slateMuted)
                                    }
                                }
                            }
                        }
                        Button {
                            if let url = URL(string: UIApplication.openSettingsURLString) {
                                UIApplication.shared.open(url)
                            }
                        } label: {
                            Text("Ouvrir les Réglages")
                                .font(.footnote.weight(.bold))
                                .foregroundStyle(.white)
                                .frame(maxWidth: .infinity)
                                .frame(height: 42)
                                .background(ViimColors.indigoPagne)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                        .buttonStyle(PressableButtonStyle())
                    }
                }

                ViimCard {
                    VStack(alignment: .leading, spacing: 8) {
                        Label("Autres causes possibles", systemImage: "lightbulb")
                            .font(.subheadline.weight(.bold))
                        ForEach(causes, id: \.self) { cause in
                            HStack(alignment: .firstTextBaseline, spacing: 8) {
                                Circle().fill(ViimColors.laterite).frame(width: 5, height: 5)
                                Text(cause)
                                    .font(.footnote)
                                    .foregroundStyle(ViimColors.slateMuted)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        Text("Viim ne peut pas reconstituer un trajet qui n'a pas été enregistré. Cette page ne stocke et n'envoie rien.")
                            .font(.caption)
                            .foregroundStyle(ViimColors.slateMuted)
                            .padding(.top, 4)
                    }
                }
            }
            .padding(14)
        }
        .background(ViimColors.sandBackground.ignoresSafeArea())
        .navigationTitle("Un trajet manque ?")
        .navigationBarTitleDisplayMode(.inline)
    }
}
