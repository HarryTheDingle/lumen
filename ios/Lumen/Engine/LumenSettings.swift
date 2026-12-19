import Foundation
import LumosEngine

/**
 * Lumen's settings, kept on this device. Which there are, their wording and defaults come from the engine's list
 * (LumenSettingDefs), the same one the TV and Android phones show. The screens read them as Lumen 2's (key, type, label, description, group, options, value);
 * Page.applySettings hands Playback's to the engine.
 */
enum LumenSettings {
    struct Def {
        var key: String
        var type: String
        var group: String
        var page: String = ""
        var label: String
        var description: String
        var value: Any
        var options: [(Any, String)] = []
    }

    /** The list itself is the engine's (LumenSettingDefs in ../engine), shared with the TV and Android: change it there */
    static let defs: [Def] = {
        let raw = LumenSettingDefs.shared.json(platform: LumenSettingDefs.shared.IOS)
        let list = (try? JSONSerialization.jsonObject(with: Data(raw.utf8))) as? [[String: Any]] ?? []
        return list.map { d in
            Def(key: d["key"] as? String ?? "", type: d["type"] as? String ?? "", group: d["group"] as? String ?? "",
                page: d["page"] as? String ?? "", label: d["label"] as? String ?? "", description: d["description"] as? String ?? "", value: d["default"] ?? NSNull(),
                options: (d["options"] as? [[String: Any]] ?? []).map { ($0["value"] ?? "", $0["label"] as? String ?? "") })
        }
    }()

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
        // (Christmas: the touches change at once)
        if key.hasPrefix("christmas") { Festive.shared.refresh() }
    }

    /** As Lumen's page listed them; [addons]: the stream addons' names, for Preferred addon */
    static func list(addons: [String]) -> [JSON] {
        defs.map { d in
            let options = d.key == "quickPlayAddon" ? [("" as Any, "Any")] + addons.map { ($0 as Any, $0) } : d.options
            return ["key": d.key, "type": d.type, "group": d.group, "page": d.page, "label": d.label, "description": d.description,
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
