import Foundation

/**
 * A film's series as TMDB keeps it ("Harry Potter Collection"), for More from the series on a film's page: the series' name
 * and its other films, oldest first, each with its IMDb id and poster. nil for a film of no series, or without a TMDB key.
 */
actor TmdbCollection {
    static let shared = TmdbCollection()
    private var cache: [String: (name: String, films: [Title])] = [:]
    private var none: Set<String> = []

    private func get(_ path: String) async -> [String: Any]? {
        let key = Page.tmdbKey
        guard !key.isEmpty, let url = URL(string: "https://api.themoviedb.org/3\(path)\(path.contains("?") ? "&" : "?")api_key=\(key)&language=en-US") else { return nil }
        var req = URLRequest(url: url)
        req.timeoutInterval = 10
        guard let (data, resp) = try? await URLSession.shared.data(for: req), (resp as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
    }

    func series(of imdb: String) async -> (name: String, films: [Title])? {
        guard imdb.hasPrefix("tt"), !none.contains(imdb) else { return nil }
        if let c = cache[imdb] { return (c.name, c.films.filter { $0.id != imdb }) }
        guard let found = await get("/find/\(imdb)?external_source=imdb_id"),
              let tmdb = (found["movie_results"] as? [[String: Any]])?.first?["id"] as? Int,
              let cid = ((await get("/movie/\(tmdb)"))?["belongs_to_collection"] as? [String: Any])?["id"] as? Int,
              let col = await get("/collection/\(cid)"),
              let parts = col["parts"] as? [[String: Any]]
        else { none.insert(imdb); return nil }
        let dated = parts.filter { ($0["release_date"] as? String)?.isEmpty == false && $0["poster_path"] is String }
            .sorted { ($0["release_date"] as? String ?? "") < ($1["release_date"] as? String ?? "") }
        // (each part's IMDb id, asked together, kept in release order)
        let films: [Title] = await withTaskGroup(of: (Int, Title?).self) { group in
            for (i, p) in dated.enumerated() {
                group.addTask {
                    guard let id = p["id"] as? Int, let name = p["title"] as? String,
                          let tt = (await self.get("/movie/\(id)/external_ids"))?["imdb_id"] as? String, tt.hasPrefix("tt") else { return (i, nil) }
                    var t = Title(id: tt, type: "movie", name: name)
                    t.poster = (p["poster_path"] as? String).map { "https://image.tmdb.org/t/p/w342\($0)" }
                    t.year = (p["release_date"] as? String).map { String($0.prefix(4)) }
                    return (i, t)
                }
            }
            var out: [(Int, Title)] = []
            for await (i, t) in group { if let t { out.append((i, t)) } }
            return out.sorted { $0.0 < $1.0 }.map(\.1)
        }
        guard films.count >= 2 else { none.insert(imdb); return nil }
        var name = (col["name"] as? String ?? "the series").trimmingCharacters(in: .whitespaces)
        for suffix in [" - Collection", " Collection"] where name.hasSuffix(suffix) { name = String(name.dropLast(suffix.count)) }
        for f in films { cache[f.id] = (name, films) }
        cache[imdb] = (name, films)
        return (name, films.filter { $0.id != imdb })
    }
}
