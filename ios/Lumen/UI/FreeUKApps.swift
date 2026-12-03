import SwiftUI

/**
 * No addon has it: the free UK apps that do, as the TV offers them (BBC iPlayer, Channel 4, ITVX, My5, U), from TMDB's
 * GB watch providers. Each opens its app through its web link (the app takes the link when it's installed, else Safari
 * opens the site): iPlayer and Channel 4 straight to a search for the title, the others at their front page.
 */
struct FreeUKApps: View {
    var type: String
    var id: String
    var name: String
    @State private var apps: [App] = []
    @Environment(\.openURL) private var openURL

    struct App: Identifiable {
        var id: String
        var name: String
        var providers: Set<Int>
        var names: Set<String>
        var link: (String) -> URL?
    }

    private static func search(_ base: String) -> (String) -> URL? {
        { q in URL(string: base + (q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "")) }
    }

    static let registry: [App] = [
        App(id: "bbc", name: "BBC iPlayer", providers: [38], names: ["bbc iplayer", "bbc"], link: search("https://www.bbc.co.uk/iplayer/search?q=")),
        App(id: "c4", name: "Channel 4", providers: [103], names: ["channel 4", "all 4"], link: search("https://www.channel4.com/search?q=")),
        App(id: "itv", name: "ITVX", providers: [41], names: ["itvx", "itv", "itv hub"], link: { _ in URL(string: "https://www.itv.com/watch") }),
        App(id: "my5", name: "My5", providers: [333], names: ["my5", "channel 5"], link: { _ in URL(string: "https://www.channel5.com") }),
        App(id: "u", name: "U", providers: [137], names: ["u", "uktv play", "u&dave"], link: { _ in URL(string: "https://u.co.uk") }),
    ]

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if !apps.isEmpty {
                Text("Free to watch on").font(.subheadline.weight(.semibold)).foregroundStyle(Dx.muted)
                ForEach(apps) { app in
                    Button {
                        if let url = app.link(name) { openURL(url) }
                    } label: {
                        Label("Watch on \(app.name)", systemImage: "arrow.up.forward.app")
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .frame(height: 30)
                    }
                    .buttonStyle(.glass)
                }
            }
        }
        .task(id: id) { apps = await Self.find(type: type, id: id) }
    }

    /** The registry's apps among the title's GB providers (free, with ads, or included), in TMDB's order */
    static func find(type: String, id: String) async -> [App] {
        guard id.hasPrefix("tt"), let tmdb = await Extras.tmdbId(type, id) else { return [] }
        guard let gb = await Extras.tmdb("/\(type == "movie" ? "movie" : "tv")/\(tmdb)/watch/providers")?.object("results")?.object("GB") else { return [] }
        var found: [App] = []
        for bucket in ["free", "ads", "flatrate"] {
            for p in gb.objects(bucket) {
                let pid = p.int("provider_id")
                let pname = (p.text("provider_name") ?? "").trimmingCharacters(in: .whitespaces).lowercased()
                guard let app = registry.first(where: { $0.providers.contains(pid) || $0.names.contains(pname) }),
                      !found.contains(where: { $0.id == app.id }) else { continue }
                found.append(app)
            }
        }
        return found
    }
}
