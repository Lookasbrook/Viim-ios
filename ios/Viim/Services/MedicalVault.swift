import Foundation
import Security

struct MedicalProfile: Codable, Equatable {
    var bloodType: String
    var allergies: String
    var conditions: String
    var medications: String
    var cnib: String

    static let empty = MedicalProfile(
        bloodType: "",
        allergies: "",
        conditions: "",
        medications: "",
        cnib: ""
    )

    var hasContent: Bool {
        [bloodType, allergies, conditions, medications, cnib]
            .contains { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    }
}

final class SecureMedicalProfileStore {
    static let shared = SecureMedicalProfileStore()

    private let service = "com.yamstack.viim.secure"
    private let account = "medical-profile-v1"

    private init() {}

    func save(_ profile: MedicalProfile) throws {
        let data = try JSONEncoder().encode(profile)
        try KeychainItemWriter.upsert(data, service: service, account: account)
    }

    func load() throws -> MedicalProfile? {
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

        return try JSONDecoder().decode(MedicalProfile.self, from: data)
    }

    func delete() throws {
        let status = deleteIgnoringMissing()
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw KeychainError.unhandledStatus(status)
        }
    }

    private func deleteIgnoringMissing() -> OSStatus {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        return SecItemDelete(query as CFDictionary)
    }
}

/// Écriture atomique d'un élément du trousseau : mise à jour en place, ajout seulement à la première
/// création. L'ancien « supprimer puis ajouter » perdait la valeur précédente si l'ajout échouait.
enum KeychainItemWriter {
    static func upsert(_ data: Data, service: String, account: String) throws {
        let identity: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        let attributes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        ]
        let updateStatus = SecItemUpdate(identity as CFDictionary, attributes as CFDictionary)
        if updateStatus == errSecSuccess { return }
        guard updateStatus == errSecItemNotFound else {
            throw KeychainError.unhandledStatus(updateStatus)
        }
        let addStatus = SecItemAdd(identity.merging(attributes) { $1 } as CFDictionary, nil)
        guard addStatus == errSecSuccess else {
            throw KeychainError.unhandledStatus(addStatus)
        }
    }
}
