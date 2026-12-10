import Foundation

/// Indicateurs affichés dans « Votre conduite ». Contrat des données
/// (blueprints/2026-12-09-refonte-premium-viim.md §2) : chaque libellé ne
/// promet que ce que la valeur mesure.
enum DrivingIndicator: String, CaseIterable, Identifiable {
    /// Score vitesse estimé /100 : durée et ampleur au-dessus du seuil
    /// technique Viim du véhicule. Jamais une limite légale.
    case speed
    /// Score estimé des variations de vitesse (freinages, accélérations).
    case smoothness
    /// Consommation estimée en L/100 km (modèle, pas une mesure à la pompe).
    case consumption

    var id: String { rawValue }

    /// Un score plus haut est meilleur ; une consommation plus basse est meilleure.
    var higherIsBetter: Bool { self != .consumption }
}

/// Repère d'un trajet pour un indicateur.
enum TripMarkerState: Equatable {
    case reached
    case notReached
    case unavailable
}

struct IndicatorComparison: Equatable {
    enum Outcome: Equatable {
        case insufficientData
        case stable
        case better
        case worse
    }

    let current: Double?
    let previous: Double?
    /// Écart en points (scores) ou en % (consommation), signé courant − précédent.
    let delta: Double?
    let outcome: Outcome
}

enum DrivingIndicators {
    static let windowDays = 30
    static let minimumTrips = 5
    static let minimumKm = 20.0
    static let stablePoints = 3.0
    static let stablePercent = 5.0
    /// Seuil du repère par trajet (score estimé /100).
    static let markerThreshold = 80

    /// Trajets éligibles : au volant ou au guidon, fiables, même véhicule.
    static func eligibleTrips(_ trips: [TripRecord], vehicleType: VehicleType) -> [TripRecord] {
        trips.filter {
            $0.role == .conducteur && $0.isTrustedForDisplay && !$0.isCalibration && $0.vehicleType == vehicleType
        }
    }

    static func value(_ indicator: DrivingIndicator, for trip: TripRecord) -> Double? {
        switch indicator {
        case .speed:
            return trip.scoreVitesse.map(Double.init)
        case .smoothness:
            return trip.scoreFluidite.map(Double.init)
        case .consumption:
            guard let liters = trip.fuelLiters, liters > 0, trip.distanceKm > 0 else { return nil }
            return liters / trip.distanceKm * 100
        }
    }

    static func formulaVersion(_ indicator: DrivingIndicator, for trip: TripRecord) -> String {
        indicator == .consumption ? trip.fuelFormulaVersion : trip.scoreFormulaVersion
    }

    /// Moyenne pondérée par la distance, ou nil sous les seuils minimaux.
    static func weightedAverage(_ indicator: DrivingIndicator, trips: [TripRecord], requireMinimum: Bool = true) -> Double? {
        let valued = trips.compactMap { trip -> (Double, Double)? in
            guard let value = value(indicator, for: trip), trip.distanceKm > 0 else { return nil }
            return (value, trip.distanceKm)
        }
        let km = valued.reduce(0) { $0 + $1.1 }
        guard !valued.isEmpty, km > 0 else { return nil }
        if requireMinimum, valued.count < minimumTrips || km < minimumKm { return nil }
        return valued.reduce(0) { $0 + $1.0 * $1.1 } / km
    }

    /// Valeur affichée des 30 derniers jours : mêmes trajets éligibles, même
    /// véhicule, même version de formule et même pondération que la
    /// comparaison, sans seuil minimal (la comparaison garde le sien).
    static func currentValue(
        _ indicator: DrivingIndicator,
        trips: [TripRecord],
        vehicleType: VehicleType,
        now: Date = Date(),
        calendar: Calendar = .current
    ) -> Double? {
        guard let startA = calendar.date(byAdding: .day, value: -windowDays, to: now) else { return nil }
        let windowA = eligibleTrips(trips, vehicleType: vehicleType).filter { $0.endDate >= startA && $0.endDate < now }
        guard let latestVersion = windowA
            .filter({ value(indicator, for: $0) != nil })
            .max(by: { $0.endDate < $1.endDate })
            .map({ formulaVersion(indicator, for: $0) }) else { return nil }
        return weightedAverage(
            indicator,
            trips: windowA.filter { formulaVersion(indicator, for: $0) == latestVersion },
            requireMinimum: false
        )
    }

    /// Fenêtre A = [J-30, J[ ; fenêtre B = [J-60, J-30[ ; même version de formule
    /// (celle du trajet le plus récent de la fenêtre A).
    static func comparison(
        _ indicator: DrivingIndicator,
        trips: [TripRecord],
        vehicleType: VehicleType,
        now: Date = Date(),
        calendar: Calendar = .current
    ) -> IndicatorComparison {
        let eligible = eligibleTrips(trips, vehicleType: vehicleType)
        guard let startA = calendar.date(byAdding: .day, value: -windowDays, to: now),
              let startB = calendar.date(byAdding: .day, value: -2 * windowDays, to: now) else {
            return IndicatorComparison(current: nil, previous: nil, delta: nil, outcome: .insufficientData)
        }
        let windowA = eligible.filter { $0.endDate >= startA && $0.endDate < now }
        let latestVersion = windowA
            .filter { value(indicator, for: $0) != nil }
            .max { $0.endDate < $1.endDate }
            .map { formulaVersion(indicator, for: $0) }
        guard let latestVersion else {
            return IndicatorComparison(current: nil, previous: nil, delta: nil, outcome: .insufficientData)
        }
        let sameVersion: (TripRecord) -> Bool = { formulaVersion(indicator, for: $0) == latestVersion }
        let current = weightedAverage(indicator, trips: windowA.filter(sameVersion))
        let previous = weightedAverage(
            indicator,
            trips: eligible.filter { $0.endDate >= startB && $0.endDate < startA && sameVersion($0) }
        )
        guard let current, let previous else {
            return IndicatorComparison(current: current, previous: previous, delta: nil, outcome: .insufficientData)
        }

        let delta: Double
        let stable: Bool
        if indicator == .consumption {
            guard previous > 0 else {
                return IndicatorComparison(current: current, previous: previous, delta: nil, outcome: .insufficientData)
            }
            delta = (current - previous) / previous * 100
            stable = abs(delta) < stablePercent
        } else {
            delta = current - previous
            stable = abs(delta) < stablePoints
        }
        let outcome: IndicatorComparison.Outcome
        if stable {
            outcome = .stable
        } else if (delta > 0) == indicator.higherIsBetter {
            outcome = .better
        } else {
            outcome = .worse
        }
        return IndicatorComparison(current: current, previous: previous, delta: delta, outcome: outcome)
    }

    /// Repère d'un trajet pour les scores. La consommation n'a pas de repère
    /// par trajet (aucune référence mesurée pour juger un trajet isolé).
    static func marker(_ indicator: DrivingIndicator, for trip: TripRecord) -> TripMarkerState {
        guard indicator != .consumption,
              trip.role == .conducteur,
              trip.isTrustedForDisplay,
              let value = value(indicator, for: trip) else {
            return .unavailable
        }
        return value >= Double(markerThreshold) ? .reached : .notReached
    }
}
