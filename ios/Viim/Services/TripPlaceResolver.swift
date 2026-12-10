import CoreLocation
import Foundation

/// Noms de lieux de départ et d'arrivée d'un trajet, obtenus par géocodage
/// inverse des premier et dernier points valides du tracé (jamais la localité
/// de prix carburant). Résultat gardé sur l'appareil uniquement ; hors ligne
/// ou en cas d'échec : « Lieu indisponible ».
@MainActor
final class TripPlaceResolver: ObservableObject {
    static let shared = TripPlaceResolver()

    struct Places: Codable, Equatable {
        let start: String?
        let end: String?
    }

    @Published private(set) var places: [UUID: Places] = [:]

    private let defaults: UserDefaults
    private let storageKey = "viim.tripPlaces.v1"
    private let geocoder = CLGeocoder()
    private var queue: [TripRecord] = []
    private var inFlight: Set<UUID> = []
    private var isRunning = false

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        if let data = defaults.data(forKey: storageKey),
           let stored = try? JSONDecoder().decode([String: Places].self, from: data) {
            places = Dictionary(uniqueKeysWithValues: stored.compactMap { key, value in
                UUID(uuidString: key).map { ($0, value) }
            })
        }
    }

    func request(_ trip: TripRecord) {
        guard places[trip.id] == nil, !inFlight.contains(trip.id), trip.isTrustedForDisplay else { return }
        let points = TripMetricsCalculator.validRoutePoints(from: trip.routePoints)
        guard points.count >= 2 else { return }
        inFlight.insert(trip.id)
        queue.append(trip)
        runIfNeeded()
    }

    private func runIfNeeded() {
        guard !isRunning, !queue.isEmpty else { return }
        isRunning = true
        let trip = queue.removeFirst()
        Task { [weak self] in
            guard let self else { return }
            let points = TripMetricsCalculator.validRoutePoints(from: trip.routePoints)
            let start = await self.name(for: points.first)
            let end = await self.name(for: points.last)
            self.inFlight.remove(trip.id)
            // Un échec réseau n'est pas mémorisé : nouvel essai à la prochaine ouverture.
            if start != nil || end != nil {
                self.places[trip.id] = Places(start: start, end: end)
                self.persist()
            }
            self.isRunning = false
            self.runIfNeeded()
        }
    }

    private func name(for point: TripRoutePoint?) async -> String? {
        guard let point else { return nil }
        let location = CLLocation(latitude: point.latitude, longitude: point.longitude)
        guard let placemark = try? await geocoder.reverseGeocodeLocation(location).first else { return nil }
        return placemark.subLocality ?? placemark.locality ?? placemark.administrativeArea
    }

    private func persist() {
        let stored = Dictionary(uniqueKeysWithValues: places.map { ($0.key.uuidString, $0.value) })
        if let data = try? JSONEncoder().encode(stored) {
            defaults.set(data, forKey: storageKey)
        }
    }
}
