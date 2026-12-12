import Foundation
import Security

enum FridaySecretKey: String, CaseIterable {
    case geminiApiKey = "gemini_api_key"
    case openAiApiKey = "openai_api_key"
    case elevenLabsApiKey = "elevenlabs_api_key"
}

/// Hardware-backed iOS Keychain vault for user-supplied BYOK keys.
/// Zero keys are ever compiled into the app binary or stored in plaintext.
final class KeychainSecretVault: @unchecked Sendable {
    static let shared = KeychainSecretVault()
    private let service = "com.friday.assistant.ios.vault"

    private init() {}

    func get(_ key: FridaySecretKey) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key.rawValue,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func set(_ value: String, for key: FridaySecretKey) {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            delete(key)
            return
        }
        guard let data = trimmed.data(using: .utf8) else { return }
        delete(key)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key.rawValue,
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        SecItemAdd(query as CFDictionary, nil)
    }

    func delete(_ key: FridaySecretKey) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key.rawValue,
        ]
        SecItemDelete(query as CFDictionary)
    }

    func hasKey(_ key: FridaySecretKey) -> Bool {
        guard let v = get(key) else { return false }
        return !v.isEmpty
    }
}
