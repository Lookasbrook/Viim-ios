import CoreLocation
import Foundation

/// Synchronise automatiquement la devise et le tarif carburant officiel
/// en fonction de la localité GPS (Burkina Faso → FCFA SONABHY, Canada → CAD).
/// L'utilisateur n'a plus besoin d'ouvrir Profil pour que ses trajets aient
/// un coût estimatif fiable.
@MainActor
final class AutoFuelPriceService: ObservableObject {
    @Published private(set) var lastResolvedLocalityLabel: String?

    private let onboardingStore: OnboardingStore
    private let coordinator: OfficialFuelPriceLookupCoordinator
    private var lastSyncedCountryCode: String?
    private var lastSyncedAt: Date?
    private var syncTask: Task<Void, Never>?

    private static let refreshInterval: TimeInterval = 6 * 60 * 60

    init(
        onboardingStore: OnboardingStore,
        coordinator: OfficialFuelPriceLookupCoordinator = .shared
    ) {
        self.onboardingStore = onboardingStore
        self.coordinator = coordinator
        if let loc = onboardingStore.fuelSettings.locality {
            lastResolvedLocalityLabel = loc
        }
    }

    func synchronizeIfNeeded(
        location: CLLocation?,
        now: Date = Date()
    ) {
        guard let profile = onboardingStore.profile,
              profile.vehicleType != .velo else {
            return
        }
        let fuelType = profile.fuelType ?? .gasoline
        guard fuelType.supportsLiquidFuelEstimate else { return }

        guard let location,
              location.horizontalAccuracy >= 0,
              location.horizontalAccuracy <= 10_000,
              abs(now.timeIntervalSince(location.timestamp)) <= 24 * 60 * 60 else {
            return
        }

        let detectedRegion = PreventionRegion.classifyForAmbientServices(location: location, now: now)
        let fastCountryCode: String? = switch detectedRegion {
        case .burkina: "BF"
        case .canada: "CA"
        case .outsideKnownRegions, .unknown: nil
        }

        guard let fastCountryCode else { return }

        let currentSettings = onboardingStore.fuelSettings
        let currentCountry = currentSettings.locationEvidence?.countryCode.uppercased()
        let countryChanged = currentCountry != fastCountryCode

        // Si l'utilisateur a saisi son propre prix dans le même pays, on le respecte.
        if currentSettings.source == .userProvided, !countryChanged, currentSettings.canSnapshotCost(at: now) {
            return
        }

        if !countryChanged,
           currentSettings.source == .officialPublicData,
           currentSettings.canSnapshotCost(at: now),
           let lastSyncedAt,
           now.timeIntervalSince(lastSyncedAt) < Self.refreshInterval,
           lastSyncedCountryCode == fastCountryCode {
            return
        }

        guard syncTask == nil else { return }

        syncTask = Task { [weak self] in
            guard let self else { return }
            defer { self.syncTask = nil }

            do {
                let (country, region, locality): (String, String, String)
                if fastCountryCode == "BF" {
                    // Au Burkina Faso, le tarif SONABHY est national ; le géocodage est
                    // un plus pour afficher la ville mais ne bloque jamais l'automatisation.
                    let placemarks = try? await CLGeocoder().reverseGeocodeLocation(
                        location,
                        preferredLocale: Locale(identifier: "fr_FR")
                    )
                    let p = placemarks?.first
                    country = "BF"
                    region = p?.administrativeArea ?? "BF"
                    locality = p?.locality ?? p?.administrativeArea ?? "Burkina Faso"
                } else {
                    let placemarks = try await CLGeocoder().reverseGeocodeLocation(
                        location,
                        preferredLocale: Locale(identifier: "fr_CA")
                    )
                    guard let placemark = placemarks.first,
                          let isoCountry = placemark.isoCountryCode,
                          let adminArea = placemark.administrativeArea,
                          let coarseLocality = FuelPriceLookupRequest.coarseLocality(
                            locality: placemark.locality,
                            regionCode: adminArea
                          ) else {
                        return
                    }
                    country = isoCountry.uppercased()
                    region = adminArea
                    locality = coarseLocality
                }

                let quote = try await self.coordinator.fetchCurrentPrice(
                    countryCode: country,
                    regionCode: region,
                    locality: locality,
                    fuelType: fuelType,
                    now: now
                )

                let updated = FuelSettings(
                    currency: quote.currency,
                    pricePerLiter: quote.pricePerLiter,
                    source: .officialPublicData,
                    capturedAt: quote.observedAt,
                    fuelType: quote.fuelType,
                    sourceIdentifier: quote.source,
                    sourceURL: quote.sourceURL,
                    locality: quote.locality,
                    locationEvidence: FuelPriceLocationEvidence(
                        countryCode: country,
                        regionCode: region,
                        locality: locality,
                        resolvedAt: now
                    )
                )

                try self.onboardingStore.updateFuelConfiguration(
                    fuelType: fuelType,
                    settings: updated
                )
                self.lastSyncedCountryCode = country
                self.lastSyncedAt = now
                self.lastResolvedLocalityLabel = quote.locality
            } catch {
                // Silencieux en arrière-plan ; ne jamais perturber l'expérience utilisateur.
            }
        }
    }
}
