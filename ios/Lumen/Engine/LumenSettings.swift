import Foundation

/**
 * Lumen's settings that mean something with the Lumos engine, the TV's LumosSettings with the same keys, wording and
 * defaults. Kept on this device. The screens read them as Lumen 2's (key, type, label, description, group, options, value);
 * Page.applySettings hands Playback's to the engine.
 */
enum LumenSettings {
    struct Def {
        var key: String
        var type: String
        var group: String
        var label: String
        var description: String
        var value: Any
        var options: [(Any, String)] = []
    }

    static let defs: [Def] = [
        Def(key: "quickPlay", type: "toggle", group: "Playback", label: "Just press Play", description: "Play and episode taps start the best stream straight away, and Lumen remembers what you choose. Skips streams that would start a new debrid download.", value: true),
        Def(key: "quickPlayQuality", type: "select", group: "Playback", label: "Highest quality to pick", description: "The best Just press Play will go to. Choose a stream yourself for anything else.", value: "best",
            options: [("best", "Best available"), ("2160", "4K"), ("1080", "1080p"), ("720", "720p")]),
        Def(key: "quickPlaySpeed", type: "toggle", group: "Playback", label: "Match my internet speed", description: "Before picking, Lumen checks your connection with a short download from Cloudflare's speed test (rechecked every 10 minutes) and skips streams too big for it. If a stream still buffers, Streams in the player has lighter ones.", value: true),
        Def(key: "preferImax", type: "toggle", group: "Playback", label: "Prefer IMAX", description: "When the stream list has an IMAX version at the same quality, the automatic pick takes it.", value: false),
        Def(key: "quickPlayAddon", type: "select", group: "Playback", label: "Preferred addon", description: "Lumen picks from this addon whenever it has a stream that suits, and from the others when it doesn't.", value: "", options: [("", "Any")]),
        Def(key: "quickPlayFallback", type: "select", group: "Playback", label: "If my usual stream is missing", description: "For a title you chose a stream for yourself, when that stream isn't there any more.", value: "best",
            options: [("best", "Play the next best"), ("ask", "Show me the list")]),
        Def(key: "subtitlesStart", type: "select", group: "Subtitles", label: "Subtitles when a video starts", description: "Off works like Netflix: turn them on from the subtitles button when you want them.", value: "off",
            options: [("off", "Off"), ("eng", "On, in English")]),
        Def(key: "skipButtons", type: "toggle", group: "Episodes", label: "Skip intro, recap & credits", description: "Skip Intro and Next Episode buttons. Times come from TheIntroDB (films and series) and AniSkip (anime), both community databases.", value: true),
        Def(key: "autoSkip", type: "select", group: "Episodes", label: "Skip automatically", description: "", value: "off",
            options: [("off", "Never (show the button)"), ("intro", "Intros and recaps"), ("all", "Intros, recaps and credits")]),
        Def(key: "upNext", type: "select", group: "Episodes", label: "Up next countdown", description: "When the credits roll, a card counts down and plays the next episode.", value: "10",
            options: [("5", "5 seconds"), ("10", "10 seconds"), ("15", "15 seconds"), ("20", "20 seconds"), ("off", "Off")]),
        Def(key: "blurUnwatched", type: "toggle", group: "Episodes", label: "Blur unwatched episodes", description: "Episode pictures stay blurred until you've watched or started them, so they don't give anything away.", value: false),
        Def(key: "playTrailers", type: "toggle", group: "Player", label: "Play trailers", description: "A title's page fades its trailer in over the picture after a moment. Off: the picture stays.", value: true),
    ]

    private static var saved: [String: Any] { UserDefaults.standard.dictionary(forKey: "lumenSettings") ?? [:] }

    static func value(_ key: String) -> Any? {
        if let v = saved[key] { return v is NSNull ? nil : v }
        return defs.first { $0.key == key }?.value
    }

    static func text(_ key: String) -> String { value(key).map { "\($0)" } ?? "" }
    static func on(_ key: String) -> Bool { (value(key) as? Bool) ?? ((value(key) as? NSNumber)?.boolValue ?? false) }

    static func save(_ key: String, _ value: Any?) {
        guard defs.contains(where: { $0.key == key }) else { return }
        var copy = saved
        copy[key] = value ?? NSNull()
        UserDefaults.standard.set(copy.filter { !($0.value is NSNull) }, forKey: "lumenSettings")
    }

    /** As Lumen's page listed them; [addons]: the stream addons' names, for Preferred addon */
    static func list(addons: [String]) -> [JSON] {
        defs.map { d in
            let options = d.key == "quickPlayAddon" ? [("" as Any, "Any")] + addons.map { ($0 as Any, $0) } : d.options
            return ["key": d.key, "type": d.type, "group": d.group, "label": d.label, "description": d.description,
                    "value": value(d.key) ?? NSNull(), "options": options.map { ["value": $0.0, "label": $0.1] as JSON }]
        }
    }
}

/** gzip (RFC 1952) for problem reports: the server keeps them as base64 of gzipped text */
enum Gzip {
    static func base64(_ text: String) -> String? {
        let raw = Data(text.utf8)
        // (Apple's zlib algorithm is raw DEFLATE: gzip's header and trailer go around it)
        guard let deflated = try? (raw as NSData).compressed(using: .zlib) as Data else { return nil }
        var out = Data([0x1f, 0x8b, 0x08, 0, 0, 0, 0, 0, 0, 0xff])
        out.append(deflated)
        var crc = crc32(raw).littleEndian
        var size = UInt32(truncatingIfNeeded: raw.count).littleEndian
        out.append(Data(bytes: &crc, count: 4))
        out.append(Data(bytes: &size, count: 4))
        return out.base64EncodedString()
    }

    private static let table: [UInt32] = (0..<256).map { i -> UInt32 in
        var c = UInt32(i)
        for _ in 0..<8 { c = (c & 1) != 0 ? 0xEDB8_8320 ^ (c >> 1) : c >> 1 }
        return c
    }

    private static func crc32(_ data: Data) -> UInt32 {
        var c: UInt32 = 0xFFFF_FFFF
        for b in data { c = table[Int((c ^ UInt32(b)) & 0xFF)] ^ (c >> 8) }
        return c ^ 0xFFFF_FFFF
    }
}
