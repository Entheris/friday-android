import Foundation
import Security

enum FridaySecretKey: String, CaseIterable {
    case geminiApiKey = "gemini_api_key"
    case openAiApiKey = "openai_api_key"
    case elevenLabsApiKey = "elevenlabs_api_key"
    case spotifyClientId = "spotify_client_id"
    case spotifyTokensJson = "spotify_tokens_json"
}

/// Hardware-backed iOS Keychain vault for user-supplied BYOK keys, with automatic
/// app-sandboxed file-protection fallback when free Apple ID sideloads (Sideloadly/AltStore)
/// return `errSecMissingEntitlement (-34018)`.
/// Zero keys are ever compiled into the binary or backed up to iCloud.
final class KeychainSecretVault: @unchecked Sendable {
    static let shared = KeychainSecretVault()
    private let service = "com.friday.assistant.ios.vault"
    private let lock = NSLock()
    private let fallbackURL: URL

    private init() {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let folder = dir.appendingPathComponent("FridayAssistant", isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var target = folder.appendingPathComponent(".friday_secrets.json")
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? target.setResourceValues(values)
        self.fallbackURL = target
    }

    func get(_ key: FridaySecretKey) -> String? {
        lock.lock()
        defer { lock.unlock() }

        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key.rawValue,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        if status == errSecSuccess, let data = item as? Data,
           let val = String(data: data, encoding: .utf8), !val.isEmpty {
            return val
        }

        // Transparent fallback for Sideloadly / unsigned entitlement builds (-34018)
        let map = loadFallbackMap()
        if let val = map[key.rawValue], !val.isEmpty {
            return val
        }
        return nil
    }

    @discardableResult
    func set(_ value: String, for key: FridaySecretKey) -> String {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            delete(key)
            return "Cleared"
        }

        lock.lock()
        defer { lock.unlock() }

        // Always persist in protected sandbox fallback too if Keychain rejects (-34018)
        var storedInKeychain = false
        if let data = trimmed.data(using: .utf8) {
            let delQuery: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: service,
                kSecAttrAccount as String: key.rawValue,
            ]
            SecItemDelete(delQuery as CFDictionary)

            let addQuery: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: service,
                kSecAttrAccount as String: key.rawValue,
                kSecValueData as String: data,
                kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            ]
            let status = SecItemAdd(addQuery as CFDictionary, nil)
            storedInKeychain = (status == errSecSuccess)
        }

        var map = loadFallbackMap()
        if storedInKeychain {
            map.removeValue(forKey: key.rawValue)
            saveFallbackMap(map)
            return "Saved to iOS Keychain"
        } else {
            map[key.rawValue] = trimmed
            saveFallbackMap(map)
            return "Saved to protected iOS app vault"
        }
    }

    func delete(_ key: FridaySecretKey) {
        lock.lock()
        defer { lock.unlock() }

        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key.rawValue,
        ]
        SecItemDelete(query as CFDictionary)

        var map = loadFallbackMap()
        map.removeValue(forKey: key.rawValue)
        saveFallbackMap(map)
    }

    func hasKey(_ key: FridaySecretKey) -> Bool {
        guard let v = get(key) else { return false }
        return !v.isEmpty
    }

    private func loadFallbackMap() -> [String: String] {
        guard let data = try? Data(contentsOf: fallbackURL),
              let decoded = try? JSONDecoder().decode([String: String].self, from: data) else {
            return [:]
        }
        return decoded
    }

    private func saveFallbackMap(_ map: [String: String]) {
        guard let data = try? JSONEncoder().encode(map) else { return }
        try? data.write(to: fallbackURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }
}
