import SwiftUI
import FridayCore

struct FridayPalette {
    let backgroundTop: Color
    let backgroundBottom: Color
    let surfaceCard: Color
    let surfaceBorder: Color
    let primary: Color
    let secondary: Color
    let textPrimary: Color
    let textMuted: Color
    let listenGreen: Color
    let listenCyan: Color
    let danger: Color

    static func forPreset(_ preset: FridayThemePreset) -> FridayPalette {
        switch preset {
        case .cyberViolet:
            return FridayPalette(
                backgroundTop: Color(red: 0.031, green: 0.027, blue: 0.075),     // #080713
                backgroundBottom: Color(red: 0.055, green: 0.043, blue: 0.130),  // #0E0B21
                surfaceCard: Color(red: 0.086, green: 0.075, blue: 0.165).opacity(0.84),
                surfaceBorder: Color(red: 0.655, green: 0.545, blue: 0.980).opacity(0.28),
                primary: Color(red: 0.655, green: 0.545, blue: 0.980),           // #A78BFA
                secondary: Color(red: 0.220, green: 0.741, blue: 0.973),         // #38BDF8
                textPrimary: Color(red: 0.96, green: 0.97, blue: 0.99),
                textMuted: Color(red: 0.65, green: 0.68, blue: 0.78),
                listenGreen: Color(red: 0.063, green: 0.725, blue: 0.506),       // #10B981
                listenCyan: Color(red: 0.133, green: 0.827, blue: 0.933),        // #22D3EE
                danger: Color(red: 0.973, green: 0.443, blue: 0.443)
            )
        case .arcCyan:
            return FridayPalette(
                backgroundTop: Color(red: 0.024, green: 0.043, blue: 0.082),
                backgroundBottom: Color(red: 0.035, green: 0.078, blue: 0.135),
                surfaceCard: Color(red: 0.055, green: 0.105, blue: 0.175).opacity(0.84),
                surfaceBorder: Color(red: 0.133, green: 0.827, blue: 0.933).opacity(0.28),
                primary: Color(red: 0.133, green: 0.827, blue: 0.933),
                secondary: Color(red: 0.376, green: 0.647, blue: 0.980),
                textPrimary: Color(red: 0.95, green: 0.98, blue: 1.0),
                textMuted: Color(red: 0.62, green: 0.72, blue: 0.82),
                listenGreen: Color(red: 0.063, green: 0.725, blue: 0.506),
                listenCyan: Color(red: 0.133, green: 0.827, blue: 0.933),
                danger: Color(red: 0.973, green: 0.443, blue: 0.443)
            )
        case .liquidTitanium:
            return FridayPalette(
                backgroundTop: Color(red: 0.043, green: 0.047, blue: 0.059),
                backgroundBottom: Color(red: 0.082, green: 0.090, blue: 0.110),
                surfaceCard: Color(red: 0.115, green: 0.125, blue: 0.148).opacity(0.85),
                surfaceBorder: Color.white.opacity(0.20),
                primary: Color(red: 0.85, green: 0.88, blue: 0.93),
                secondary: Color(red: 0.58, green: 0.75, blue: 0.95),
                textPrimary: Color(red: 0.97, green: 0.98, blue: 0.99),
                textMuted: Color(red: 0.67, green: 0.70, blue: 0.76),
                listenGreen: Color(red: 0.063, green: 0.725, blue: 0.506),
                listenCyan: Color(red: 0.133, green: 0.827, blue: 0.933),
                danger: Color(red: 0.973, green: 0.443, blue: 0.443)
            )
        case .crimsonTech:
            return FridayPalette(
                backgroundTop: Color(red: 0.063, green: 0.024, blue: 0.039),
                backgroundBottom: Color(red: 0.120, green: 0.035, blue: 0.058),
                surfaceCard: Color(red: 0.145, green: 0.055, blue: 0.082).opacity(0.85),
                surfaceBorder: Color(red: 0.984, green: 0.443, blue: 0.522).opacity(0.30),
                primary: Color(red: 0.984, green: 0.443, blue: 0.522),
                secondary: Color(red: 0.980, green: 0.750, blue: 0.350),
                textPrimary: Color(red: 0.99, green: 0.95, blue: 0.96),
                textMuted: Color(red: 0.76, green: 0.62, blue: 0.66),
                listenGreen: Color(red: 0.063, green: 0.725, blue: 0.506),
                listenCyan: Color(red: 0.133, green: 0.827, blue: 0.933),
                danger: Color(red: 0.99, green: 0.35, blue: 0.35)
            )
        case .emeraldMatrix:
            return FridayPalette(
                backgroundTop: Color(red: 0.020, green: 0.055, blue: 0.047),
                backgroundBottom: Color(red: 0.031, green: 0.098, blue: 0.078),
                surfaceCard: Color(red: 0.050, green: 0.135, blue: 0.105).opacity(0.84),
                surfaceBorder: Color(red: 0.204, green: 0.827, blue: 0.600).opacity(0.30),
                primary: Color(red: 0.204, green: 0.827, blue: 0.600),
                secondary: Color(red: 0.133, green: 0.827, blue: 0.933),
                textPrimary: Color(red: 0.94, green: 0.99, blue: 0.97),
                textMuted: Color(red: 0.60, green: 0.76, blue: 0.70),
                listenGreen: Color(red: 0.204, green: 0.827, blue: 0.600),
                listenCyan: Color(red: 0.133, green: 0.827, blue: 0.933),
                danger: Color(red: 0.973, green: 0.443, blue: 0.443)
            )
        }
    }
}
