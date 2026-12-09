import Foundation
import Security

enum SupportedCountry: String, CaseIterable, Codable, Hashable, Identifiable {
    case burkinaFaso = "BF"
    case canada = "CA"
    case other = "OTHER"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .burkinaFaso:
            return String(localized: "country.burkinaFaso")
        case .canada:
            return String(localized: "country.canada")
        case .other:
            return String(localized: "country.other")
        }
    }

    var phonePrefix: String {
        switch self {
        case .burkinaFaso: "+226 "
        case .canada: "+1 "
        case .other: "+"
        }
    }

    static func preferred(for locale: Locale = .current) -> SupportedCountry {
        switch locale.region?.identifier {
        case "BF": .burkinaFaso
        case "CA": .canada
        default: .other
        }
    }

    func matches(phoneNumber: String) -> Bool {
        switch self {
        case .burkinaFaso:
            return phoneNumber.hasPrefix("+226")
        case .canada:
            return phoneNumber.hasPrefix("+1")
        case .other:
            return !phoneNumber.hasPrefix("+226") && !phoneNumber.hasPrefix("+1")
        }
    }
}

struct EmergencyNumbers: Equatable {
    let firefighters: String?
    let police: String?
    let sourceIdentifier: String
}

enum EmergencyNumberCatalog {
    static func numbers(for country: SupportedCountry) -> EmergencyNumbers {
        switch country {
        case .burkinaFaso:
            return EmergencyNumbers(
                firefighters: "18",
                police: "17",
                sourceIdentifier: "police.gov.bf"
            )
        case .canada:
            return EmergencyNumbers(
                firefighters: "911",
                police: "911",
                sourceIdentifier: "canada.ca"
            )
        case .other:
            return EmergencyNumbers(
                firefighters: nil,
                police: nil,
                sourceIdentifier: "unavailable"
            )
        }
    }
}

enum SupportedCurrency: String, CaseIterable, Codable, Hashable, Identifiable {
    case xof = "XOF"
    case cad = "CAD"
    case usd = "USD"
    case eur = "EUR"

    var id: String { rawValue }

    var fractionDigits: Int {
        self == .xof ? 0 : 2
    }

    var minorUnitScale: Double {
        fractionDigits == 0 ? 1 : 100
    }

    var defaultFuelPricePerLiter: Double {
        switch self {
        case .xof: 850
        case .cad: 1.70
        case .usd: 1.00
        case .eur: 1.80
        }
    }

    var displayName: String {
        if self == .xof {
            return "Franc CFA (FCFA)"
        }
        let localizedName = Locale.current.localizedString(forCurrencyCode: rawValue) ?? rawValue
        return "\(localizedName) (\(rawValue))"
    }

    var shortUnitSymbol: String {
        switch self {
        case .xof: "FCFA"
        case .cad: "$ CAD"
        case .usd: "$ USD"
        case .eur: "€"
        }
    }

    static func preferred(for locale: Locale) -> SupportedCurrency {
        let code = (locale as NSLocale).object(forKey: .currencyCode) as? String
        return code.flatMap(SupportedCurrency.init(rawValue:)) ?? .xof
    }
}

enum FuelPriceSource: String, Codable, Hashable {
    case userProvided
    case officialPublicData
    case unverifiedDefault
}

enum OfficialFuelPriceEvidenceContract {
    static let ontarioIdentifier = "government_of_ontario_fuel_price_survey"
    static let ontarioURL = URL(
        string: "https://www.ontario.ca/v1/files/fuel-prices/fueltypesall.csv"
    )!
    static let statisticsCanadaIdentifier = "statistics_canada_table_18_10_0001_01"
    static let statisticsCanadaURL = URL(
        string: "https://www150.statcan.gc.ca/t1/tbl1/en/tv.action?pid=1810000101"
    )!
    static let burkinaIdentifier = "sonabhy_burkina_regulated_tariff"
    static let burkinaURL = URL(
        string: "https://www.sonabhy.bf"
    )!
    static let ontarioMaximumAge: TimeInterval = 14 * 24 * 60 * 60
    // La table StatCan est mensuelle et parait apres la fin du mois observe.
    // Une fenetre distincte evite de presenter une source mensuelle comme
    // hebdomadaire tout en la rendant inutilisable avant sa prochaine parution.
    // Le prix est une moyenne du mois civil. La date conservee est la fin de
    // cette periode, pas la date de publication. Soixante jours couvrent le
    // calendrier mensuel sans prolonger indefiniment une valeur obsolete.
    static let statisticsCanadaMaximumAge: TimeInterval = 60 * 24 * 60 * 60
    // Au Burkina Faso, le tarif SONABHY est fixe par arrete national sans variation
    // hebdomadaire ; une fenetre annuelle couvre les periodes entre revisions officielles.
    static let burkinaMaximumAge: TimeInterval = 365 * 24 * 60 * 60

    static func maximumAge(for identifier: String?) -> TimeInterval? {
        switch identifier {
        case ontarioIdentifier:
            ontarioMaximumAge
        case statisticsCanadaIdentifier:
            statisticsCanadaMaximumAge
        case burkinaIdentifier:
            burkinaMaximumAge
        default:
            nil
        }
    }

    static func hasTrustedSource(identifier: String?, url: URL?) -> Bool {
        guard let identifier, let url else { return false }
        switch identifier {
        case ontarioIdentifier:
            return url == ontarioURL
        case statisticsCanadaIdentifier:
            return url == statisticsCanadaURL
        case burkinaIdentifier:
            return url == burkinaURL
        default:
            return false
        }
    }

    static func supportsEvidence(
        identifier: String?,
        fuelType: VehicleFuelType,
        locality: String
    ) -> Bool {
        if identifier == burkinaIdentifier {
            return fuelType.supportsLiquidFuelEstimate
        }
        guard identifier == statisticsCanadaIdentifier else { return true }
        let normalizedLocality = locality
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .folding(options: [.caseInsensitive, .diacriticInsensitive], locale: Locale(identifier: "fr_CA"))
            .lowercased()
        if normalizedLocality == "canada" {
            return fuelType == .gasoline || fuelType == .gasolineHybrid
        }
        return true
    }
}

enum VehicleFuelType: String, CaseIterable, Codable, Hashable, Identifiable {
    case gasoline
    case diesel
    case gasolineHybrid
    case dieselHybrid
    case electric

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .gasoline: String(localized: "vehicle.fuelType.gasoline")
        case .diesel: String(localized: "vehicle.fuelType.diesel")
        case .gasolineHybrid: String(localized: "vehicle.fuelType.gasolineHybrid")
        case .dieselHybrid: String(localized: "vehicle.fuelType.dieselHybrid")
        case .electric: String(localized: "vehicle.fuelType.electric")
        }
    }

    var supportsLiquidFuelEstimate: Bool {
        self != .electric
    }
}

struct FuelSettings: Codable, Equatable, Hashable {
    /// Un prix plus ancien n'est plus utilise pour figer un cout de trajet.
    /// L'utilisateur peut toujours le voir et le confirmer a nouveau.
    static let maximumSnapshotAge: TimeInterval = 30 * 24 * 60 * 60
    /// Les sources publiques hebdomadaires doivent être rafraîchies plus souvent
    /// qu'un prix directement confirmé par l'utilisateur.
    static let maximumOfficialSnapshotAge = OfficialFuelPriceEvidenceContract.ontarioMaximumAge
    static let maximumFutureClockSkew: TimeInterval = 5 * 60

    let currency: SupportedCurrency
    let pricePerLiter: Double
    let source: FuelPriceSource?
    let capturedAt: Date?
    let fuelType: VehicleFuelType?
    let sourceIdentifier: String?
    let sourceURL: URL?
    let locality: String?
    let locationEvidence: FuelPriceLocationEvidence?

    init(
        currency: SupportedCurrency,
        pricePerLiter: Double,
        source: FuelPriceSource = .userProvided,
        capturedAt: Date? = nil,
        fuelType: VehicleFuelType? = nil,
        sourceIdentifier: String? = nil,
        sourceURL: URL? = nil,
        locality: String? = nil,
        locationEvidence: FuelPriceLocationEvidence? = nil
    ) {
        self.currency = currency
        self.pricePerLiter = pricePerLiter
        self.source = source
        self.capturedAt = capturedAt
        self.fuelType = fuelType
        self.sourceIdentifier = sourceIdentifier
        self.sourceURL = sourceURL
        self.locality = locality
        self.locationEvidence = locationEvidence
    }

    static func defaults(for locale: Locale = .current) -> FuelSettings {
        let currency = SupportedCurrency.preferred(for: locale)
        return FuelSettings(
            currency: currency,
            pricePerLiter: currency.defaultFuelPricePerLiter,
            source: .unverifiedDefault
        )
    }

    var canSnapshotCost: Bool {
        switch source {
        case .userProvided:
            return true
        case .officialPublicData:
            return hasTrustedOfficialEvidence
        case .unverifiedDefault, nil:
            return false
        }
    }

    func canSnapshotCost(at date: Date) -> Bool {
        guard canSnapshotCost, let capturedAt else {
            return false
        }

        if source == .officialPublicData {
            guard let sourceIdentifier,
                  !sourceIdentifier.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                  let sourceURL,
                  sourceURL.scheme?.lowercased() == "https",
                  sourceURL.host != nil,
                  let locality,
                  !locality.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                return false
            }
        }

        let age = date.timeIntervalSince(capturedAt)
        let maximumAge: TimeInterval
        if source == .officialPublicData {
            guard let officialMaximumAge = OfficialFuelPriceEvidenceContract.maximumAge(
                for: sourceIdentifier
            ) else {
                return false
            }
            maximumAge = officialMaximumAge
        } else {
            maximumAge = Self.maximumSnapshotAge
        }
        return age >= -Self.maximumFutureClockSkew && age <= maximumAge
    }

    private var hasTrustedOfficialEvidence: Bool {
        guard let fuelType,
              fuelType.supportsLiquidFuelEstimate,
              pricePerLiter.isFinite,
              OfficialFuelPriceEvidenceContract.hasTrustedSource(
                  identifier: sourceIdentifier,
                  url: sourceURL
              ),
              let locality else {
            return false
        }
        let currencyAndPriceValid: Bool = {
            if sourceIdentifier == OfficialFuelPriceEvidenceContract.burkinaIdentifier {
                return currency == .xof && (300.0...2500.0).contains(pricePerLiter)
            }
            return currency == .cad && (0.20...5.00).contains(pricePerLiter)
        }()
        guard currencyAndPriceValid else {
            return false
        }
        let normalizedLocality = locality.trimmingCharacters(in: .whitespacesAndNewlines)
        return OfficialFuelPriceEvidenceContract.supportsEvidence(
                identifier: sourceIdentifier,
                fuelType: fuelType,
                locality: normalizedLocality
            ) &&
            !normalizedLocality.isEmpty &&
            normalizedLocality.count <= 80 &&
            normalizedLocality.rangeOfCharacter(from: .controlCharacters) == nil
    }

    func costMinorUnits(for liters: Double?) -> Int? {
        guard canSnapshotCost,
              let liters,
              liters.isFinite,
              liters >= 0,
              pricePerLiter.isFinite,
              pricePerLiter >= 0 else {
            return nil
        }

        // Un prix aberrant ne doit pas faire planter la conversion (`Int(_:)` sur infini ou hors plage).
        let minorUnits = (liters * pricePerLiter * currency.minorUnitScale).rounded()
        guard minorUnits.isFinite, minorUnits < Double(Int32.max) else { return nil }
        return Int(minorUnits)
    }
}

struct UserProfile: Codable, Equatable {
    let firstName: String
    let phoneNumber: String
    let vehicleType: VehicleType
    let vehicleBrand: String
    let vehicleModel: String
    let vehicleYear: String
    let synced: Bool
    // Odometre declare par l'utilisateur (km) et date de la declaration.
    // Le kilometrage courant = base + km des trajets valides depuis cette
    // date ; il progresse donc automatiquement avec la conduite.
    var odometerBaselineKm: Double? = nil
    var odometerBaselineDate: Date? = nil
    var countryCode: String? = nil
    /// Choix explicite de l'utilisateur. `nil` conserve la compatibilite des
    /// profils crees avant l'ajout de cette information.
    var fuelType: VehicleFuelType? = nil
    /// Variante officielle selectionnee explicitement. Elle reste optionnelle
    /// pour decoder sans perte les profils historiques. Toute discordance avec
    /// l'annee, la marque, le modele ou le carburant invalide cette preuve.
    var vehicleSpecification: VerifiedVehicleSpecification? = nil

    var vehicleDisplayName: String {
        let parts = [vehicleBrand, vehicleModel, vehicleYear]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        return parts.isEmpty ? vehicleType.fallbackDisplayName : parts.joined(separator: " ")
    }

    var country: SupportedCountry {
        if let countryCode,
           let country = SupportedCountry(rawValue: countryCode) {
            return country
        }
        if phoneNumber.hasPrefix("+226") {
            return .burkinaFaso
        }
        if phoneNumber.hasPrefix("+1") {
            return .canada
        }
        return .other
    }
}

struct EmergencyContact: Codable, Equatable {
    let name: String
    let phoneNumber: String
}

final class OnboardingStore: ObservableObject {
    private enum Keys {
        static let profile = "viim.userProfile.v1"
        static let fuelSettings = "viim.fuelSettings.v1"
    }

    @Published private(set) var profile: UserProfile?
    @Published private(set) var fuelSettings: FuelSettings

    private let userDefaults: UserDefaults
    private let secureStore: SecureEmergencyContactStore

    init(
        userDefaults: UserDefaults = .standard,
        secureStore: SecureEmergencyContactStore = .shared,
        locale: Locale = .current
    ) {
        self.userDefaults = userDefaults
        self.secureStore = secureStore
        self.profile = Self.loadProfile(from: userDefaults)
        self.fuelSettings = Self.loadFuelSettings(from: userDefaults) ?? .defaults(for: locale)
    }

    var isCompleted: Bool {
        profile != nil
    }

    func complete(profile: UserProfile, emergencyContact: EmergencyContact?) throws {
        var validatedProfile = profile
        if let specification = profile.vehicleSpecification,
           specification.matched(to: profile) == nil {
            validatedProfile.vehicleSpecification = nil
        }
        let encodedProfile = try JSONEncoder().encode(validatedProfile)

        // Le profil persisté vaut « inscription terminée » au relancement : il n'est écrit
        // qu'après le succès du trousseau, sinon un échec laissait un profil sans son contact.
        if let emergencyContact {
            try secureStore.saveAll([emergencyContact])
        } else {
            try secureStore.delete()
        }
        userDefaults.set(encodedProfile, forKey: Keys.profile)

        self.profile = validatedProfile
    }

    /// Redeclare l'odometre : la nouvelle valeur devient la base et les
    /// trajets valides posterieurs a cette date s'y additionnent.
    func updateOdometer(baselineKm: Double, date: Date = Date()) throws {
        guard var updatedProfile = profile else {
            return
        }
        guard baselineKm.isFinite, baselineKm >= 0, baselineKm < 3_000_000 else {
            throw OdometerError.invalidValue
        }

        updatedProfile.odometerBaselineKm = baselineKm
        updatedProfile.odometerBaselineDate = date
        let encodedProfile = try JSONEncoder().encode(updatedProfile)
        userDefaults.set(encodedProfile, forKey: Keys.profile)
        profile = updatedProfile
    }

    func updateFuelSettings(_ settings: FuelSettings) throws {
        guard settings.pricePerLiter.isFinite, settings.pricePerLiter >= 0 else {
            throw FuelSettingsError.invalidPrice
        }

        let encodedSettings = try JSONEncoder().encode(settings)
        userDefaults.set(encodedSettings, forKey: Keys.fuelSettings)
        fuelSettings = settings
    }

    /// Applique la motorisation et sa preuve de prix comme une seule mutation
    /// logique. Les encodages sont valides avant toute ecriture, ce qui evite
    /// un profil modifie avec un prix reste sur l'ancien carburant.
    func updateFuelConfiguration(
        fuelType: VehicleFuelType,
        settings: FuelSettings
    ) throws {
        guard var updatedProfile = profile, updatedProfile.vehicleType != .velo else {
            return
        }
        guard settings.fuelType == fuelType,
              settings.pricePerLiter.isFinite,
              settings.pricePerLiter >= 0 else {
            throw FuelSettingsError.invalidPrice
        }

        updatedProfile.fuelType = fuelType
        if updatedProfile.vehicleSpecification?.fuelType != fuelType {
            updatedProfile.vehicleSpecification = nil
        }
        let encodedProfile = try JSONEncoder().encode(updatedProfile)
        let encodedSettings = try JSONEncoder().encode(settings)
        userDefaults.set(encodedProfile, forKey: Keys.profile)
        userDefaults.set(encodedSettings, forKey: Keys.fuelSettings)
        profile = updatedProfile
        fuelSettings = settings
    }

    func updateVehicleFuelType(_ fuelType: VehicleFuelType) throws {
        guard var updatedProfile = profile, updatedProfile.vehicleType != .velo else {
            return
        }

        updatedProfile.fuelType = fuelType
        if updatedProfile.vehicleSpecification?.fuelType != fuelType {
            updatedProfile.vehicleSpecification = nil
        }
        userDefaults.set(try JSONEncoder().encode(updatedProfile), forKey: Keys.profile)
        profile = updatedProfile

        guard fuelSettings.fuelType != fuelType else {
            return
        }

        // Un prix saisi pour l'essence ne doit jamais etre reutilise pour le
        // diesel apres un changement de motorisation.
        let resetSettings = FuelSettings(
            currency: fuelSettings.currency,
            pricePerLiter: fuelSettings.currency.defaultFuelPricePerLiter,
            source: .unverifiedDefault,
            fuelType: fuelType
        )
        userDefaults.set(try JSONEncoder().encode(resetSettings), forKey: Keys.fuelSettings)
        fuelSettings = resetSettings
    }

    func updateVehicleSpecification(_ specification: VerifiedVehicleSpecification) throws {
        guard var updatedProfile = profile,
              specification.matched(to: updatedProfile) != nil else {
            throw VehicleSpecificationError.identityMismatch
        }

        updatedProfile.vehicleSpecification = specification
        userDefaults.set(try JSONEncoder().encode(updatedProfile), forKey: Keys.profile)
        profile = updatedProfile
    }

    private static func loadProfile(from userDefaults: UserDefaults) -> UserProfile? {
        guard let data = userDefaults.data(forKey: Keys.profile) else {
            return nil
        }
        return try? JSONDecoder().decode(UserProfile.self, from: data)
    }

    private static func loadFuelSettings(from userDefaults: UserDefaults) -> FuelSettings? {
        guard let data = userDefaults.data(forKey: Keys.fuelSettings) else {
            return nil
        }
        return try? JSONDecoder().decode(FuelSettings.self, from: data)
    }
}

enum FuelSettingsError: Error {
    case invalidPrice
}

enum OdometerError: Error {
    case invalidValue
}

enum VehicleSpecificationError: Error {
    case identityMismatch
}

final class SecureEmergencyContactStore {
    static let shared = SecureEmergencyContactStore()

    /// Nombre maximal de proches a prevenir en cas de besoin.
    static let maximumContacts = 4

    private let service = "com.yamstack.viim.secure"
    private let legacyAccount = "emergency-contact-v1"
    private let account = "emergency-contacts-v2"

    private init() {}

    func saveAll(_ contacts: [EmergencyContact]) throws {
        guard contacts.count <= Self.maximumContacts else {
            throw EmergencyContactStoreError.tooManyContacts
        }
        guard !contacts.isEmpty else {
            try delete()
            return
        }

        let data = try JSONEncoder().encode(contacts)
        try write(data, account: account)
        // L'ancien emplacement mono-contact ne doit plus faire autorite.
        _ = deleteIgnoringMissing(account: legacyAccount)
    }

    func save(_ contact: EmergencyContact) throws {
        var contacts = (try? loadAll()) ?? []
        if let existingIndex = contacts.firstIndex(where: { $0.phoneNumber == contact.phoneNumber }) {
            contacts[existingIndex] = contact
        } else {
            contacts.insert(contact, at: 0)
        }
        try saveAll(Array(contacts.prefix(Self.maximumContacts)))
    }

    func delete() throws {
        for accountKey in [account, legacyAccount] {
            let status = deleteIgnoringMissing(account: accountKey)
            guard status == errSecSuccess || status == errSecItemNotFound else {
                throw KeychainError.unhandledStatus(status)
            }
        }
    }

    func loadAll() throws -> [EmergencyContact] {
        if let data = try read(account: account) {
            return try JSONDecoder().decode([EmergencyContact].self, from: data)
        }

        // Migration : un contact enregistre avant la v2 reste disponible.
        if let legacyData = try read(account: legacyAccount) {
            let contact = try JSONDecoder().decode(EmergencyContact.self, from: legacyData)
            return [contact]
        }

        return []
    }

    func load() throws -> EmergencyContact? {
        try loadAll().first
    }

    private func write(_ data: Data, account: String) throws {
        try KeychainItemWriter.upsert(data, service: service, account: account)
    }

    private func read(account: String) throws -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]

        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        if status == errSecItemNotFound {
            return nil
        }
        guard status == errSecSuccess,
              let data = item as? Data else {
            throw KeychainError.unhandledStatus(status)
        }

        return data
    }

    private func deleteIgnoringMissing(account: String) -> OSStatus {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        return SecItemDelete(query as CFDictionary)
    }
}

enum EmergencyContactStoreError: Error {
    case tooManyContacts
}

enum KeychainError: Error {
    case unhandledStatus(OSStatus)
}
