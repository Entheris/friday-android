import Foundation
import FridayCore

struct FridayLocalSnapshot: Codable {
    var settings: FridaySettings = FridaySettings()
    var sessions: [FridayChatSession] = []
    var messagesBySession: [String: [FridayChatMessage]] = [:]
    var activeSessionId: String = "default"
    var memoryFacts: [FridayMemoryFact] = []
    var notes: [FridayNoteItem] = []
}

/// Lightweight local JSON persistence inside iOS Application Support (excluded from iCloud backups).
final class LocalPersistenceStore {
    static let shared = LocalPersistenceStore()
    private let fileURL: URL

    private init() {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let folder = dir.appendingPathComponent("FridayAssistant", isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var target = folder.appendingPathComponent("friday_state.json")
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? target.setResourceValues(values)
        self.fileURL = target
    }

    func load() -> FridayLocalSnapshot {
        guard let data = try? Data(contentsOf: fileURL),
              let decoded = try? JSONDecoder().decode(FridayLocalSnapshot.self, from: data) else {
            return FridayLocalSnapshot()
        }
        return decoded
    }

    func save(_ snapshot: FridayLocalSnapshot) {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted]
        guard let data = try? encoder.encode(snapshot) else { return }
        try? data.write(to: fileURL, options: .atomic)
    }
}
