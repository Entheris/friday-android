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
                renderCore(in: &ctx, canvasSize: canvasSize, t: t)
            }
            .frame(width: size, height: size)
            .contentShape(Circle())
            .onTapGesture(perform: onTap)
            .accessibilityLabel("FRIDAY Living Neural Core")
            .accessibilityHint("Tap to start or stop listening")
        }
    }

    private func renderCore(in ctx: inout GraphicsContext, canvasSize: CGSize, t: TimeInterval) {
        let center = CGPoint(x: canvasSize.width * 0.5, y: canvasSize.height * 0.5)
        let radius = min(canvasSize.width, canvasSize.height) * 0.31
        let activeColor: Color = state == .listening ? palette.listenCyan : palette.primary
        let secondaryColor: Color = state == .listening ? palette.listenGreen : palette.secondary
        let energy = computeEnergy()

        drawAura(in: &ctx, center: center, radius: radius, primary: activeColor, secondary: secondaryColor, energy: energy)
        if state == .listening {
            drawListeningSonar(in: &ctx, center: center, radius: radius, t: t)
        }
        drawTelemetryArcs(in: &ctx, center: center, radius: radius, primary: activeColor, secondary: secondaryColor, t: t)
        drawInnerDashedRing(in: &ctx, center: center, radius: radius, secondary: secondaryColor, t: t)

        let coreR = radius * CGFloat(0.94 + sin(t * 2.2) * 0.04 + energy * 0.14)
        drawPlasmaFilaments(in: &ctx, center: center, coreR: coreR, primary: activeColor, secondary: secondaryColor, energy: energy, t: t)
        drawNucleus(in: &ctx, center: center, coreR: coreR, primary: activeColor, secondary: secondaryColor)
    }

    private func computeEnergy() -> Double {
        switch state {
        case .listening: return max(0.35, Double(amplitude) * 1.45)
        case .speaking: return 0.55
        case .thinking: return 0.72
        case .idle, .error: return 0.16
        }
    }

    private func drawAura(
        in ctx: inout GraphicsContext,
        center: CGPoint,
        radius: CGFloat,
        primary: Color,
        secondary: Color,
        energy: Double
    ) {
        let r = radius * 1.9
        let rect = CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)
        let gradient = Gradient(colors: [
            primary.opacity(0.38 + energy * 0.25),
            secondary.opacity(0.14),
            Color.clear,
        ])
        ctx.fill(
            Path(ellipseIn: rect),
            with: .radialGradient(gradient, center: center, startRadius: radius * 0.25, endRadius: radius * 1.85)
        )
    }

    private func drawListeningSonar(in ctx: inout GraphicsContext, center: CGPoint, radius: CGFloat, t: TimeInterval) {
        for w in 0..<3 {
            let phase = (t * 0.95 + Double(w) / 3.0).truncatingRemainder(dividingBy: 1.0)
            let r = radius * CGFloat(1.05 + phase * 0.85)
            let rect = CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)
            let ring = Path(ellipseIn: rect)
            ctx.stroke(ring, with: .color(palette.listenCyan.opacity((1.0 - phase) * 0.72)), lineWidth: 2.2)
        }
    }

    private func drawTelemetryArcs(
        in ctx: inout GraphicsContext,
        center: CGPoint,
        radius: CGFloat,
        primary: Color,
        secondary: Color,
        t: TimeInterval
    ) {
        let outerR = radius * 1.38
        let speed: Double = state == .thinking ? 2.4 : (state == .listening ? 1.5 : 0.45)
        let style = StrokeStyle(lineWidth: 2.2, lineCap: .round)
        for idx in 0..<4 {
            let startRad = t * speed + Double(idx) * (.pi * 0.5)
            let endRad = startRad + .pi * 0.34
            var arc = Path()
            arc.addArc(center: center, radius: outerR, startAngle: .radians(startRad), endAngle: .radians(endRad), clockwise: false)
            let col = (idx % 2 == 0) ? primary : secondary
            ctx.stroke(arc, with: .color(col.opacity(0.70)), style: style)
        }
    }

    private func drawInnerDashedRing(in ctx: inout GraphicsContext, center: CGPoint, radius: CGFloat, secondary: Color, t: TimeInterval) {
        let midR = radius * 1.15
        var ring = Path()
        ring.addArc(center: center, radius: midR, startAngle: .radians(-t * 0.8), endAngle: .radians(-t * 0.8 + .pi * 1.45), clockwise: false)
        ctx.stroke(ring, with: .color(secondary.opacity(0.45)), style: StrokeStyle(lineWidth: 1.3, dash: [6, 5]))
    }

    private func drawPlasmaFilaments(
        in ctx: inout GraphicsContext,
        center: CGPoint,
        coreR: CGFloat,
        primary: Color,
        secondary: Color,
        energy: Double,
        t: TimeInterval
    ) {
        let steps = 44
        for f in 0..<7 {
            let offset = Double(f) * 0.9
            let freq = 1.8 + Double(f) * 0.25
            let ampScale = Double(coreR) * (0.09 + energy * 0.10)
            let baseR = Double(coreR) * 0.84
            var wave = Path()
            for s in 0...steps {
                let angle = (Double(s) / Double(steps)) * .pi * 2.0
                let wobble = sin(angle * 3.0 + t * freq + offset) * ampScale
                let r = baseR + wobble
                let pt = CGPoint(x: center.x + CGFloat(cos(angle) * r), y: center.y + CGFloat(sin(angle) * r))
                if s == 0 { wave.move(to: pt) } else { wave.addLine(to: pt) }
            }
            wave.closeSubpath()
            let col = (f % 2 == 0) ? primary : secondary
            ctx.stroke(wave, with: .color(col.opacity(0.28 + Double(f) * 0.05)), lineWidth: 1.4)
        }
    }

    private func drawNucleus(
        in ctx: inout GraphicsContext,
        center: CGPoint,
        coreR: CGFloat,
        primary: Color,
        secondary: Color
    ) {
        let r = coreR * 0.68
        let rect = CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)
        let highlight = CGPoint(x: center.x - coreR * 0.14, y: center.y - coreR * 0.16)
        let grad = Gradient(colors: [
            Color.white.opacity(0.95),
            primary.opacity(0.88),
            secondary.opacity(0.35),
        ])
        ctx.fill(
            Path(ellipseIn: rect),
            with: .radialGradient(grad, center: highlight, startRadius: 2, endRadius: coreR * 0.72)
        )
    }
}
