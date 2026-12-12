import SwiftUI
import FridayCore

/// FRIDAY Living Holographic Neural Core for iOS:
/// Animated multi-filament plasma orb + rotating telemetry rings + emerald-cyan 3-wave listening sonar.
struct LivingNeuralCoreView: View {
    let state: FridayAssistantState
    let amplitude: Float
    let palette: FridayPalette
    let size: CGFloat
    let onTap: () -> Void

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0)) { timeline in
            let t = timeline.date.timeIntervalSinceReferenceDate
            Canvas { ctx, canvasSize in
                let center = CGPoint(x: canvasSize.width / 2, y: canvasSize.height / 2)
                let radius = min(canvasSize.width, canvasSize.height) * 0.31
                let activeColor = state == .listening ? palette.listenCyan : palette.primary
                let secondaryColor = state == .listening ? palette.listenGreen : palette.secondary
                let energy = state == .listening
                    ? max(0.35, Double(amplitude) * 1.45)
                    : (state == .speaking ? 0.55 : (state == .thinking ? 0.72 : 0.16))

                // 1. Ambient outer aura
                let glowRect = CGRect(
                    x: center.x - radius * 1.9,
                    y: center.y - radius * 1.9,
                    width: radius * 3.8,
                    height: radius * 3.8
                )
                ctx.fill(
                    Path(ellipseIn: glowRect),
                    with: .radialGradient(
                        Gradient(colors: [
                            activeColor.opacity(0.38 + energy * 0.25),
                            secondaryColor.opacity(0.14),
                            .clear,
                        ]),
                        center: center,
                        startRadius: radius * 0.25,
                        endRadius: radius * 1.85
                    )
                )

                // 2. Listening 3-wave emerald-cyan sonar ripples
                if state == .listening {
                    for w in 0..<3 {
                        let phase = (t * 0.95 + Double(w) / 3.0).truncatingRemainder(dividingBy: 1.0)
                        let r = radius * (1.05 + phase * 0.85)
                        var ring = Path()
                        ring.addEllipse(in: CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2))
                        ctx.stroke(
                            ring,
                            with: .color(palette.listenCyan.opacity((1.0 - phase) * 0.72)),
                            lineWidth: 2.2
                        )
                    }
                }

                // 3. Outer rotating segmented telemetry arcs
                let outerR = radius * 1.38
                let speed = state == .thinking ? 2.4 : (state == .listening ? 1.5 : 0.45)
                for idx in 0..<4 {
                    let startAngle = Angle.radians(t * speed + Double(idx) * (.pi / 2.0))
                    let endAngle = Angle.radians(startAngle.radians + .pi * 0.34)
                    var arc = Path()
                    arc.addArc(center: center, radius: outerR, startAngle: startAngle, endAngle: endAngle, clockwise: false)
                    ctx.stroke(
                        arc,
                        with: .color((idx % 2 == 0 ? activeColor : secondaryColor).opacity(0.70)),
                        style: StrokeStyle(lineWidth: 2.2, lineCap: .round)
                    )
                }

                // 4. Counter-rotating inner orbital ring
                let midR = radius * 1.15
                var innerRing = Path()
                innerRing.addArc(
                    center: center,
                    radius: midR,
                    startAngle: .radians(-t * 0.8),
                    endAngle: .radians(-t * 0.8 + .pi * 1.45),
                    clockwise: false
                )
                ctx.stroke(
                    innerRing,
                    with: .color(secondaryColor.opacity(0.45)),
                    style: StrokeStyle(lineWidth: 1.3, dash: [6, 5])
                )

                // 5. 7 organic plasma wave filaments inside the neural core
                let coreR = radius * (0.94 + sin(t * 2.2) * 0.04 + energy * 0.14)
                for f in 0..<7 {
                    let offset = Double(f) * 0.9
                    var wave = Path()
                    let steps = 48
                    for s in 0...steps {
                        let angle = Double(s) / Double(steps) * .pi * 2.0
                        let wobble = sin(angle * 3.0 + t * (1.8 + Double(f) * 0.25) + offset) * (coreR * (0.09 + energy * 0.10))
                        let r = coreR * 0.84 + wobble
                        let pt = CGPoint(x: center.x + cos(angle) * r, y: center.y + sin(angle) * r)
                        if s == 0 { wave.move(to: pt) } else { wave.addLine(to: pt) }
                    }
                    wave.closeSubpath()
                    ctx.stroke(
                        wave,
                        with: .color((f % 2 == 0 ? activeColor : secondaryColor).opacity(0.28 + Double(f) * 0.05)),
                        lineWidth: 1.4
                    )
                }

                // 6. Luminous inner glass nucleus
                let innerRect = CGRect(
                    x: center.x - coreR * 0.68,
                    y: center.y - coreR * 0.68,
                    width: coreR * 1.36,
                    height: coreR * 1.36
                )
                ctx.fill(
                    Path(ellipseIn: innerRect),
                    with: .radialGradient(
                        Gradient(colors: [
                            Color.white.opacity(0.95),
                            activeColor.opacity(0.88),
                            secondaryColor.opacity(0.35),
                        ]),
                        center: CGPoint(x: center.x - coreR * 0.14, y: center.y - coreR * 0.16),
                        startRadius: 2,
                        endRadius: coreR * 0.72
                    )
                )
            }
            .frame(width: size, height: size)
            .contentShape(Circle())
            .onTapGesture(perform: onTap)
            .accessibilityLabel("FRIDAY Living Neural Core")
            .accessibilityHint("Tap to start or stop listening")
        }
    }
}
