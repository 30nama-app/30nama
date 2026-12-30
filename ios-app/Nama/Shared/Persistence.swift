import Foundation
import Security

enum KeychainStore {
    // Follows the app identifier, so an update signed with the same identifier keeps the login.
    private static let service = Bundle.main.bundleIdentifier ?? "app.nama30.ios"
    private static func query(_ account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
         kSecAttrAccount as String: account]
    }
    static func load<T: Decodable>(_ type: T.Type, key: String) -> T? {
        var attributes = query(key)
        attributes[kSecReturnData as String] = true
        attributes[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(attributes as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else { return nil }
        return try? JSONDecoder().decode(type, from: data)
    }
    /// `whenUnlocked`: readable only while the phone is unlocked. Neither kind ever leaves this device.
    static func save<T: Encodable>(_ value: T, key: String, whenUnlocked: Bool = false) throws {
        let data = try JSONEncoder().encode(value)
        let attributes = query(key)
        var status = SecItemUpdate(attributes as CFDictionary, [kSecValueData as String: data] as CFDictionary)
        if status == errSecItemNotFound {
            var new = attributes
            new[kSecValueData as String] = data
            new[kSecAttrAccessible as String] = whenUnlocked ? kSecAttrAccessibleWhenUnlockedThisDeviceOnly : kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            status = SecItemAdd(new as CFDictionary, nil)
        }
        guard status == errSecSuccess else { throw NSError(domain: NSOSStatusErrorDomain, code: Int(status)) }
    }
    static func remove(_ key: String) { SecItemDelete(query(key) as CFDictionary) }
}

struct AccountData: Codable {
    var schema = 1
    var recentSearches: [String] = []
    var history: [String: ProgressRecord] = [:]
    var serverProgress: [String: ProgressRecord] = [:]
    var dismissed: Set<String> = []
    // Optional: absent in files saved by earlier versions.
    /// Where a removed title stood, so watching it further on another device brings it back.
    var dismissedAt: [String: DismissedPosition]?
    /// When it was removed, for a TV that still has it.
    var dismissedOn: [String: Date]?
    /// Removals 30nama has not confirmed yet.
    var pendingDismissals: Set<String>?
    /// Watchlist and favorites of a profile kept on this device only, newest first.
    var lists: [String: [Post]]?
}

struct DismissedPosition: Codable {
    let fileID: String
    let time: Double
}
