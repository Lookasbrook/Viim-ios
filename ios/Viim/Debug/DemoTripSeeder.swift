#if DEBUG
import CoreLocation
import Foundation

/// Données de démonstration pour vérifier l'interface au simulateur.
/// Activé uniquement en Debug avec l'argument de lancement `-viimDemoTrips`.
@MainActor
enum DemoTripSeeder {
    /// Profil fictif de QA (jamais un vrai contact), pour passer l'accueil au simulateur.
    static func completeOnboardingIfRequested(_ store: OnboardingStore) {
        guard ProcessInfo.processInfo.arguments.contains("-viimDemoTrips"), !store.isCompleted else { return }
        var profile = UserProfile(
            firstName: "Awa", phoneNumber: "+14185550100", vehicleType: .moto,
            vehicleBrand: "Yamaha", vehicleModel: "Crypton", vehicleYear: "2020", synced: false
        )
        profile.countryCode = "BF"
        try? store.complete(profile: profile, emergencyContact: nil)
    }

    static func seedIfRequested(tripManager: TripManager, vehicleType: VehicleType) {
        guard ProcessInfo.processInfo.arguments.contains("-viimDemoTrips"),
              tripManager.recentTrips.isEmpty else { return }
        var generator = SystemRandomNumberGenerator()
        let base = CLLocationCoordinate2D(latitude: 12.3714, longitude: -1.5197)
        for index in 0..<14 {
            let daysAgo = Double(index) * 3.7 + 0.3
            let start = Date().addingTimeInterval(-daysAgo * 86_400)
            let cruise = Double.random(in: 28...46, using: &generator) + (index % 4 == 0 ? 45 : 0)
            var samples: [LocationSample] = []
            var lat = base.latitude + Double(index % 5) * 0.004
            var lon = base.longitude + Double(index % 3) * 0.005
            let heading = Double(index) * 0.7
            for second in stride(from: 0, through: 720, by: 2) {
                let ramp = min(1, Double(second) / 40) * min(1, Double(720 - second) / 40)
                let speed = max(0, cruise * ramp + Double.random(in: -4...4, using: &generator))
                let meters = speed / 3.6 * 2
                lat += cos(heading + Double(second) / 300) * meters / 111_000
                lon += sin(heading + Double(second) / 300) * meters / 108_000
                samples.append(LocationSample(
                    timestamp: start.addingTimeInterval(Double(second)),
                    latitude: lat, longitude: lon, speedKmh: speed,
                    horizontalAccuracy: 6, speedAccuracy: 0.8
                ))
            }
            let distance = zip(samples, samples.dropFirst()).reduce(0.0) { sum, pair in
                sum + CLLocation(latitude: pair.0.latitude, longitude: pair.0.longitude)
                    .distance(from: CLLocation(latitude: pair.1.latitude, longitude: pair.1.longitude))
            }
            let trip = CompletedDetectedTrip(
                id: UUID(),
                startedAt: samples[0].timestamp,
                endedAt: samples[samples.count - 1].timestamp,
                distanceMeters: distance,
                sampleCount: samples.count
            )
            tripManager.persistCompletedTrip(trip, samples: samples, vehicleType: vehicleType)
        }
    }
}
#endif
