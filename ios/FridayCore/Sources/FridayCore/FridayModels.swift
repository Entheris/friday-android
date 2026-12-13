import Foundation

public enum FridayThemePreset: String, Codable, CaseIterable, Sendable, Identifiable {
    case cyberViolet = "CYBER_VIOLET"
    case arcCyan = "ARC_CYAN"
    case liquidTitanium = "LIQUID_TITANIUM"
    case crimsonTech = "CRIMSON_TECH"
    case emeraldMatrix = "EMERALD_MATRIX"
    case cyberPink = "CYBER_PINK"

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .cyberViolet: return "Cyber Violet"
        case .arcCyan: return "Arc Cyan"
        case .liquidTitanium: return "Liquid Titanium"
        case .crimsonTech: return "Crimson Tech"
        case .emeraldMatrix: return "Emerald Matrix"
        case .cyberPink: return "Cyber Pink"
        }
    }
}

public enum FridayAiProvider: String, Codable, CaseIterable, Sendable, Identifiable {
    case gemini = "GEMINI"
    case openAiCompatible = "OPENAI_COMPATIBLE"
    case offlineOnly = "OFFLINE_ONLY"

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .gemini: return "Gemini"
        case .openAiCompatible: return "OpenAI-Compat"
        case .offlineOnly: return "Offline Local"
        }
    }
}

public enum FridayVoiceEngine: String, Codable, CaseIterable, Sendable, Identifiable {
    case elevenLabs = "ELEVENLABS_NEURAL"
    case appleSpeech = "SYSTEM_OFFLINE"

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .elevenLabs: return "ElevenLabs Neural"
        case .appleSpeech: return "Apple Speech"
        }
    }
}

public enum FridayAssistantState: String, Sendable {
    case idle
    case listening
    case thinking
    case speaking
    case error
}

public enum FridayMessageRole: String, Codable, Sendable {
    case user
    case assistant
}

public struct FridayToolTrace: Codable, Sendable, Identifiable, Equatable {
    public let id: String
    public let toolName: String
    public let status: String
    public let durationMs: Int
    public let outputPreview: String

    public init(
        id: String = UUID().uuidString,
        toolName: String,
        status: String,
        durationMs: Int = 0,
        outputPreview: String = ""
    ) {
        self.id = id
        self.toolName = toolName
        self.status = status
        self.durationMs = durationMs
        self.outputPreview = outputPreview
    }
}

public struct FridayChatMessage: Codable, Sendable, Identifiable, Equatable {
    public let id: String
    public let sessionId: String
    public let role: FridayMessageRole
    public let content: String
    public let timestampMs: Int64
    public let toolTrace: [FridayToolTrace]
    public let attachmentSummary: String?
    public let modelUsed: String?
    public let isError: Bool

    public init(
        id: String = UUID().uuidString,
        sessionId: String = "default",
        role: FridayMessageRole,
        content: String,
        timestampMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        toolTrace: [FridayToolTrace] = [],
        attachmentSummary: String? = nil,
        modelUsed: String? = nil,
        isError: Bool = false
    ) {
        self.id = id
        self.sessionId = sessionId
        self.role = role
        self.content = content
        self.timestampMs = timestampMs
        self.toolTrace = toolTrace
        self.attachmentSummary = attachmentSummary
        self.modelUsed = modelUsed
        self.isError = isError
    }
}

public struct FridayChatSession: Codable, Sendable, Identifiable, Equatable {
    public let id: String
    public var title: String
    public var updatedAtMs: Int64
    public var messageCount: Int

    public init(id: String = UUID().uuidString, title: String, updatedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000), messageCount: Int = 0) {
        self.id = id
        self.title = title
        self.updatedAtMs = updatedAtMs
        self.messageCount = messageCount
    }
}

public struct FridayMemoryFact: Codable, Sendable, Identifiable, Equatable {
    public let id: String
    public var key: String
    public var value: String
    public var category: String
    public var updatedAtMs: Int64

    public init(
        id: String = UUID().uuidString,
        key: String,
        value: String,
        category: String = "general",
        updatedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) {
        self.id = id
        self.key = key
        self.value = value
        self.category = category
        self.updatedAtMs = updatedAtMs
    }
}

public struct FridayNoteItem: Codable, Sendable, Identifiable, Equatable {
    public let id: String
    public var title: String
    public var body: String
    public var isDone: Bool
    public var dueDateIso: String
    public var dueDateLabel: String
    public var createdAtMs: Int64

    public init(
        id: String = UUID().uuidString,
        title: String,
        body: String = "",
        isDone: Bool = false,
        dueDateIso: String = "",
        dueDateLabel: String = "",
        createdAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) {
        self.id = id
        self.title = title
        self.body = body
        self.isDone = isDone
        self.dueDateIso = dueDateIso
        self.dueDateLabel = dueDateLabel
        self.createdAtMs = createdAtMs
    }
}

public struct FridaySettings: Codable, Sendable, Equatable {
    public static let defaultGeminiModel = "gemini-flash-latest"
    public static let legacyRetiredGeminiModels: Set<String> = [
        "gemini-2.5-flash",
        "models/gemini-2.5-flash",
        "gemini-1.5-flash",
        "gemini-1.5-pro",
        "gemini-1.0-pro",
    ]

    public var userNickname: String = "boss"
    public var defaultCity: String = "Bacolod City"
    public var useDeviceLocationForWeather: Bool = true
    public var provider: FridayAiProvider = .gemini
    public var geminiModel: String = FridaySettings.defaultGeminiModel
    public var openAiBaseUrl: String = "https://api.openai.com/v1"
    public var openAiModel: String = "gpt-4o-mini"
    public var voiceEngine: FridayVoiceEngine = .elevenLabs
    public var autoSpeakReplies: Bool = true
    public var elevenLabsVoiceId: String = "Xb7hH8MSUJpSbSDYk0k2"
    public var elevenLabsVoiceName: String = "Alice"
    public var elevenLabsModelId: String = "eleven_flash_v2_5"
    public var wakeWordEnabled: Bool = false
    public var speechLocale: String = "en-PH"
    public var themePreset: FridayThemePreset = .cyberViolet

    public init() {}

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        userNickname = try c.decodeIfPresent(String.self, forKey: .userNickname) ?? "boss"
        defaultCity = try c.decodeIfPresent(String.self, forKey: .defaultCity) ?? "Bacolod City"
        useDeviceLocationForWeather = try c.decodeIfPresent(Bool.self, forKey: .useDeviceLocationForWeather) ?? true
        provider = try c.decodeIfPresent(FridayAiProvider.self, forKey: .provider) ?? .gemini
        let decodedModel = (try c.decodeIfPresent(String.self, forKey: .geminiModel) ?? Self.defaultGeminiModel)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if decodedModel.isEmpty || Self.legacyRetiredGeminiModels.contains(decodedModel.lowercased()) {
            geminiModel = Self.defaultGeminiModel
        } else {
            geminiModel = decodedModel.replacingOccurrences(of: #"^models/"#, with: "", options: .regularExpression)
        }
        openAiBaseUrl = try c.decodeIfPresent(String.self, forKey: .openAiBaseUrl) ?? "https://api.openai.com/v1"
        openAiModel = try c.decodeIfPresent(String.self, forKey: .openAiModel) ?? "gpt-4o-mini"
        voiceEngine = try c.decodeIfPresent(FridayVoiceEngine.self, forKey: .voiceEngine) ?? .elevenLabs
        autoSpeakReplies = try c.decodeIfPresent(Bool.self, forKey: .autoSpeakReplies) ?? true
        elevenLabsVoiceId = try c.decodeIfPresent(String.self, forKey: .elevenLabsVoiceId) ?? "Xb7hH8MSUJpSbSDYk0k2"
        elevenLabsVoiceName = try c.decodeIfPresent(String.self, forKey: .elevenLabsVoiceName) ?? "Alice"
        elevenLabsModelId = try c.decodeIfPresent(String.self, forKey: .elevenLabsModelId) ?? "eleven_flash_v2_5"
        wakeWordEnabled = try c.decodeIfPresent(Bool.self, forKey: .wakeWordEnabled) ?? false
        speechLocale = try c.decodeIfPresent(String.self, forKey: .speechLocale) ?? "en-PH"
        themePreset = try c.decodeIfPresent(FridayThemePreset.self, forKey: .themePreset) ?? .cyberViolet
    }
}

public struct ElevenLabsVoiceOption: Codable, Sendable, Identifiable, Equatable {
    public let id: String
    public let label: String
    public let tone: String

    public init(id: String, label: String, tone: String) {
        self.id = id
        self.label = label
        self.tone = tone
    }

    public static let defaults: [ElevenLabsVoiceOption] = [
        .init(id: "Xb7hH8MSUJpSbSDYk0k2", label: "Alice", tone: "British · Confident"),
        .init(id: "EXAVITQu4vr4xnSDxMaL", label: "Sarah", tone: "Warm · Natural"),
        .init(id: "JBFqnCBsd6RMkjVDRZzb", label: "George", tone: "British · Warm"),
        .init(id: "CwhRBWXzGAHq8TQ4Fs17", label: "Roger", tone: "Composed · Clear"),
    ]
}

public struct FridayActionEffect: Sendable, Equatable {
    public let openURL: URL?
    public let fallbackURL: URL?
    public let skipAutoSpeak: Bool

    public init(openURL: URL? = nil, fallbackURL: URL? = nil, skipAutoSpeak: Bool = false) {
        self.openURL = openURL
        self.fallbackURL = fallbackURL
        self.skipAutoSpeak = skipAutoSpeak
    }
}

public enum FridayToolName {
    public static let playMusic = "play_music"
    public static let openApp = "open_app"
    public static let runShortcut = "run_shortcut"
    public static let getWeather = "get_weather"
    public static let valorantEsports = "valorant_esports"
    public static let gamingCommunity = "gaming_community"
    public static let musicCharts = "music_charts"
    public static let worldMonitor = "world_monitor"
    public static let webResearch = "web_research"
    public static let calculate = "calculate"
    public static let addNote = "add_note"
    public static let listNotes = "list_notes"
    public static let saveMemory = "save_memory"
    public static let searchMemory = "search_memory"
    public static let deviceStatus = "device_status"
}
