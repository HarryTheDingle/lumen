import SwiftUI
import LumosEngine

/**
 * Christmas: small touches, each a switch of its own in Profile → Christmas (the engine's list), on from 1 December
 * to 6 January when the look is Automatic. The rules are the engine's ChristmasLook, as on the TV and Android phones.
 */
@Observable
final class Festive {
    static let shared = Festive()

    var snow = false
    var lights = false
    var colours = false
    var marks = false
    var page = false
    var countdown = false
    var hats = false

    private init() { refresh() }

    /** Today, as the engine counts it (month 1–12, day) */
    static var today: (month: Int32, day: Int32) {
        let c = Calendar.current.dateComponents([.month, .day], from: Date())
        return (Int32(c.month ?? 1), Int32(c.day ?? 1))
    }

    /** Reads the switches again (after one is changed, and at start) */
    func refresh() {
        let look = ChristmasLook.shared
        let (m, d) = Festive.today
        let mode = LumenSettings.text(look.MODE)
        func on(_ key: String) -> Bool { look.touchOn(mode: mode, touch: LumenSettings.on(key), month: m, day: d) }
        snow = on(look.SNOW)
        lights = on(look.LIGHTS)
        colours = on(look.COLOURS)
        marks = on(look.MARKS)
        page = on(look.PAGE)
        countdown = on(look.COUNTDOWN) && look.adventDay(month: m, day: d) != nil
        hats = on(look.HATS)
    }

    /** The countdown row's name: "Countdown to Christmas · 9 days to go" */
    static var countdownName: String { ChristmasLook.shared.countdownName(month: today.month, day: today.day) }

    /** One film for each day of Advent so far, today's first */
    static func countdown(_ titles: [Title]) -> [Title] {
        let ids = ChristmasLook.shared.countdown(titles: titles.map(\.id), month: today.month, day: today.day).compactMap { $0 as? String }
        let byId = Dictionary(titles.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        return ids.compactMap { byId[$0] }
    }

    static func looksFestive(_ text: String?) -> Bool { ChristmasLook.shared.looksFestive(text: text) }

    static let gold = Color(red: 0xF2 / 255, green: 0xC4 / 255, blue: 0x6D / 255)
}

/** A string of fairy lights: a wire swagging across, warm bulbs that twinkle (12 times a second is plenty) */
struct FairyLights: View {
    private let colours: [Color] = [Color(red: 1, green: 0.914, blue: 0.69), Festive.gold, Color(red: 0.878, green: 0.278, blue: 0.357), Color(red: 0.31, green: 0.698, blue: 0.478)]
    var body: some View {
        TimelineView(.animation(minimumInterval: 1 / 12)) { t in
            Canvas { ctx, size in
                let time = t.date.timeIntervalSinceReferenceDate
                let span: CGFloat = 180
                let sag: CGFloat = 14
                var x: CGFloat = 0
                var n = 0
                while x < size.width {
                    var wire = Path()
                    wire.move(to: CGPoint(x: x, y: 4))
                    wire.addQuadCurve(to: CGPoint(x: x + span, y: 4), control: CGPoint(x: x + span / 2, y: 4 + sag * 2))
                    ctx.stroke(wire, with: .color(.black.opacity(0.55)), lineWidth: 1.2)
                    for i in 1...5 {
                        let f = CGFloat(i) / 6
                        let bx = x + span * f
                        let by = 4 + sag * 4 * f * (1 - f) + 5
                        let c = colours[(n + i) % colours.count]
                        let twinkle = 0.55 + 0.45 * (0.5 + 0.5 * sin(time * 2.2 + Double(n * 5 + i) * 1.7))
                        ctx.fill(Path(ellipseIn: CGRect(x: bx - 9, y: by - 9, width: 18, height: 18)), with: .radialGradient(Gradient(colors: [c.opacity(0.45 * twinkle), .clear]), center: CGPoint(x: bx, y: by), startRadius: 0, endRadius: 9))
                        ctx.fill(Path(ellipseIn: CGRect(x: bx - 3, y: by - 4, width: 6, height: 8)), with: .color(c.opacity(twinkle)))
                    }
                    x += span
                    n += 1
                }
            }
        }
        .frame(height: 34)
        .allowsHitTesting(false)
    }
}

/** A soft cranberry wash at the top right and pine at the left, fading out before the bottom */
struct FestiveTint: View {
    var body: some View {
        GeometryReader { g in
            ZStack {
                RadialGradient(colors: [Color(red: 0.62, green: 0.08, blue: 0.16).opacity(0.30), .clear], center: UnitPoint(x: 0.84, y: 0.10), startRadius: 0, endRadius: g.size.height * 0.82)
                RadialGradient(colors: [Color(red: 0.05, green: 0.36, blue: 0.2).opacity(0.30), .clear], center: UnitPoint(x: 0.10, y: 0.58), startRadius: 0, endRadius: g.size.height * 0.40)
            }
        }
        .allowsHitTesting(false)
    }
}

/** Gold "Christmas", with a snowflake, for a Christmas film's facts */
struct ChristmasMark: View {
    var body: some View {
        Label("Christmas", systemImage: "snowflake").font(.subheadline.weight(.semibold)).foregroundStyle(Festive.gold).lineLimit(1)
    }
}

/** A Santa hat on a profile's circle (the mock-up's: red, a white brim and bobble), tipped to one side */
private struct SantaHat: View {
    var size: CGFloat
    var body: some View {
        Canvas { ctx, s in
            let k = s.width / 56
            func p(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: x * k, y: y * k) }
            var hat = Path()
            hat.move(to: p(14, 18))
            hat.addQuadCurve(to: p(44, 2), control: p(26, -2))
            hat.addQuadCurve(to: p(44, 14), control: p(50, 6))
            hat.addLine(to: p(42, 18))
            hat.closeSubpath()
            ctx.fill(hat, with: .color(Color(red: 0.85, green: 0.13, blue: 0.2)))
            ctx.fill(Path(roundedRect: CGRect(x: 10 * k, y: 15 * k, width: 36 * k, height: 8 * k), cornerRadius: 4 * k), with: .color(.white))
            ctx.fill(Path(ellipseIn: CGRect(x: 42 * k, y: 10 * k, width: 9 * k, height: 9 * k)), with: .color(.white))
        }
        .frame(width: size, height: size)
        .rotationEffect(.degrees(12))
        .offset(x: size * 0.14, y: -size * 0.34)
        .allowsHitTesting(false)
    }
}

extension View {
    /** Christmas: a Santa hat on a profile picture, when that switch is on */
    func santaHat(size: CGFloat) -> some View {
        overlay { if Festive.shared.hats { SantaHat(size: size) } }
    }
}
