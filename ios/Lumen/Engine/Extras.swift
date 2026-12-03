import Foundation

/**
 * What Lumen 2's plugin worked out for the phone besides Stremio's own state, ported from dxbi.plugin.js so Lumen 3's screens
 * get the same answers: cast and person pages, filmmakers, franchises, related titles, reviews, anime seasons, the shows
 * airing soon and Discover's catalog browser. From TMDB (Lumen's key), Cinemeta, Kitsu and Wikipedia; each answer is kept
 * a day, as the plugin kept them.
 */
enum Extras {
    static let cinemeta = "https://v3-cinemeta.strem.io"

    // MARK: - Fetching and keeping

    /** A JSON answer, or nil when it failed (offline, refused, not JSON) */
    static func get(_ address: String, headers: [String: String] = [:], timeout: Double = 10) async -> Any? {
        guard let url = URL(string: address) else { return nil }
        var req = URLRequest(url: url)
        req.timeoutInterval = timeout
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        guard let (data, resp) = try? await URLSession.shared.data(for: req), (resp as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return try? JSONSerialization.jsonObject(with: data)
    }

    /** A TMDB v3 request with Lumen's key; nil when it fails or there's no key */
    static func tmdb(_ path: String) async -> JSON? {
        let key = Page.tmdbKey
        guard !key.isEmpty else { return nil }
        let bearer = key.hasPrefix("eyJ")
        let address = "https://api.themoviedb.org/3\(path)" + (bearer ? "" : "\(path.contains("?") ? "&" : "?")api_key=\(key)")
        return await get(address, headers: bearer ? ["Authorization": "Bearer \(key)"] : [:]) as? JSON
    }

    static var hasTmdb: Bool { !Page.tmdbKey.isEmpty }

    /** Answers kept a day (in memory and on disk), the plugin's readCached/writeCached. A kept nil is an answer too */
    actor Kept {
        static let shared = Kept()
        private let file = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("lumen-extras.json")
        private var data: [String: [String: Any]] = [:]
        private var loaded = false
        private var dirty = false
        static let day: Double = 86_400

        private func load() {
            guard !loaded else { return }
            loaded = true
            if let raw = try? Data(contentsOf: file), let o = try? JSONSerialization.jsonObject(with: raw) as? [String: [String: Any]] { data = o }
        }

        /** .some(value) when kept and fresh (value may be NSNull), nil when not */
        func read(_ key: String, for seconds: Double = day) -> Any?? {
            load()
            guard let e = data[key], let at = e["at"] as? Double, Date().timeIntervalSince1970 - at < seconds else { return nil }
            return .some(e["v"].flatMap { $0 is NSNull ? nil : $0 })
        }

        func write(_ key: String, _ value: Any?) {
            load()
            data[key] = ["at": Date().timeIntervalSince1970, "v": value ?? NSNull()]
            guard !dirty else { return }
            dirty = true
            Task { try? await Task.sleep(for: .seconds(2)); self.flush() }
        }

        private func flush() {
            dirty = false
            // (old answers go: the file stays small)
            let now = Date().timeIntervalSince1970
            data = data.filter { now - (($0.value["at"] as? Double) ?? 0) < Self.day * 3 }
            if JSONSerialization.isValidJSONObject(data), let raw = try? JSONSerialization.data(withJSONObject: data) { try? raw.write(to: file, options: .atomic) }
        }
    }

    // MARK: - People

    private static func kind(_ type: String) -> String { type == "movie" ? "movie" : "tv" }
    private static func isImdb(_ id: String) -> Bool { id.wholeMatch(of: /tt\d+/) != nil }

    /** TMDB's own id for an IMDb title, or nil */
    static func tmdbId(_ type: String, _ imdb: String) async -> Int? {
        guard isImdb(imdb), let found = await tmdb("/find/\(imdb)?external_source=imdb_id") else { return nil }
        return (found["\(kind(type))_results"] as? [JSON])?.first?["id"] as? Int
    }

    /** The cast with their photos: TMDB's, and Wikipedia's for anyone TMDB has none of. [names]: Stremio's cast, when TMDB has nothing */
    static func cast(_ type: String, _ imdb: String, names: [Any]) async -> [JSON] {
        var list = await castFromTmdb(type, imdb) ?? []
        if list.isEmpty {
            list = names.map { n -> JSON in
                if let o = n as? JSON { return ["name": o.string("name"), "role": o.string("role")] }
                return ["name": "\(n)", "role": ""]
            }
        }
        // (Wikipedia's photo for the first few with none)
        let missing = list.indices.filter { list[$0].text("photo") == nil }.prefix(16)
        let photos = await withTaskGroup(of: (Int, String?).self) { group in
            for i in missing { let name = list[i].string("name"); group.addTask { (i, await wikipediaPhoto(name)) } }
            var out: [Int: String] = [:]
            for await (i, p) in group { if let p { out[i] = p } }
            return out
        }
        for (i, p) in photos { list[i]["photo"] = p }
        return list.map { ["name": $0.string("name"), "role": $0.string("role"), "photo": $0["photo"] ?? NSNull(), "id": $0["id"] ?? NSNull()] }
    }

    private static func castFromTmdb(_ type: String, _ imdb: String) async -> [JSON]? {
        guard hasTmdb, isImdb(imdb) else { return nil }
        let key = "cast2:\(type):\(imdb)"
        if let kept = await Kept.shared.read(key) { return kept as? [JSON] }
        guard let id = await tmdbId(type, imdb),
              let credits = await tmdb(kind(type) == "tv" ? "/tv/\(id)/aggregate_credits" : "/movie/\(id)/credits") else { return nil }
        let photo = { (p: Any?) -> Any in (p as? String).map { "https://image.tmdb.org/t/p/w185\($0)" } ?? NSNull() }
        let crew = credits.objects("crew").filter { $0.string("job") == "Director" || $0.objects("jobs").contains { $0.string("job") == "Director" } }
        var seen = Set<Int>()
        let directors: [JSON] = crew.compactMap { c in
            guard let id = c["id"] as? Int, seen.insert(id).inserted else { return nil }
            return ["id": id, "name": c.string("name"), "role": "Director", "photo": photo(c["profile_path"])]
        }.prefix(2).map { $0 }
        let actors: [JSON] = credits.objects("cast").prefix(20).map { c in
            ["id": c["id"] ?? NSNull(), "name": c.string("name"), "role": c.text("character") ?? c.objects("roles").first?.string("character") ?? "", "photo": photo(c["profile_path"])]
        }
        let result = directors + actors
        await Kept.shared.write(key, result)
        return result
    }

    /** A person's picture from Wikipedia: only from a page about someone in film or TV (a name can belong to anyone) */
    static func wikipediaPhoto(_ name: String) async -> String? {
        let key = "person:\(name)"
        if let kept = await Kept.shared.read(key, for: Kept.day * 3) { return kept as? String }
        let page = name.replacingOccurrences(of: " ", with: "_").addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? name
        guard let url = URL(string: "https://en.wikipedia.org/api/rest_v1/page/summary/\(page)?redirect=true") else { return nil }
        var req = URLRequest(url: url)
        req.timeoutInterval = 8
        guard let (data, resp) = try? await URLSession.shared.data(for: req), let status = (resp as? HTTPURLResponse)?.statusCode else { return nil }
        // (busy or refusing, not "no such page": asked again another time)
        if status != 200 && status != 404 { return nil }
        var photo: String?
        if status == 200, let j = (try? JSONSerialization.jsonObject(with: data)) as? JSON, j.string("type") == "standard",
           j.string("description").range(of: #"\b(actor|actress|director|filmmaker|comedian|screenwriter|producer|presenter|voice|television|film)\b"#, options: [.regularExpression, .caseInsensitive]) != nil,
           let src = j.object("thumbnail")?.text("source"), src.hasPrefix("https:") {
            photo = src
        }
        await Kept.shared.write(key, photo)
        return photo
    }

    private static func age(born: String, died: String) -> Any {
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd"
        f.locale = Locale(identifier: "en_US_POSIX")
        guard let b = f.date(from: born) else { return NSNull() }
        let end = f.date(from: died) ?? Date()
        return Calendar(identifier: .gregorian).dateComponents([.year], from: b, to: end).year ?? NSNull()
    }

    /** The IMDb ids of TMDB works ({kind, tmdb}), in batches of 12; false when any lookup failed */
    private static func imdbIds(_ works: inout [JSON]) async -> Bool {
        var failed = false
        for start in stride(from: 0, to: works.count, by: 12) {
            let slice = Array(works[start..<min(start + 12, works.count)])
            let ids: [Int: String?] = await withTaskGroup(of: (Int, String??).self) { group in
                for (i, w) in slice.enumerated() {
                    group.addTask {
                        guard let ext = await tmdb("/\(w.string("kind"))/\(w.int("tmdb"))/external_ids") else { return (i, nil) }
                        let tt = ext.string("imdb_id")
                        return (i, .some(isImdb(tt) ? tt : nil))
                    }
                }
                var out: [Int: String?] = [:]
                for await (i, v) in group {
                    if let v { out[i] = v } else { failed = true }
                }
                return out
            }
            for (i, id) in ids { works[start + i]["id"] = id ?? NSNull() }
        }
        return !failed
    }

    private static func out(_ list: [JSON], role: Bool = false) -> [JSON] {
        list.compactMap { w in
            guard let id = w.text("id") else { return nil }
            var o: JSON = ["id": id, "type": w.string("kind") == "movie" ? "movie" : "series", "name": w.string("name"), "year": String(w.string("date").prefix(4)), "poster": w["poster"] ?? NSNull()]
            if role { o["role"] = w.string("role") }
            return o
        }
    }

    private static func personId(_ id: String, _ name: String, prefer: Bool) async -> String? {
        if id.wholeMatch(of: /\d+/) != nil { return id }
        guard !name.isEmpty, let q = name.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let found = await tmdb("/search/person?query=\(q)&include_adult=false&language=en-US") else { return nil }
        let hits = found.objects("results")
        let hit = prefer ? (hits.first { ["Directing", "Writing"].contains($0.string("known_for_department")) } ?? hits.first) : hits.first
        return (hit?["id"] as? Int).map(String.init)
    }

    /** Someone's page from TMDB: who they are and what they're known for, as titles Lumen can open. nil without a key */
    static func person(id: String, name: String) async -> JSON? {
        guard hasTmdb, let pid = await personId(id, name, prefer: false) else { return nil }
        let key = "person3:\(pid)"
        if let kept = await Kept.shared.read(key) { return kept as? JSON }
        async let infoA = tmdb("/person/\(pid)?language=en-US")
        async let creditsA = tmdb("/person/\(pid)/combined_credits?language=en-US")
        guard let info = await infoA else { return nil }
        let credits = await creditsA ?? [:]
        var seen = Set<String>()
        func credit(_ c: JSON, _ role: String) -> JSON? {
            let k = c.string("media_type")
            guard k == "movie" || k == "tv", let id = c["id"] as? Int, let poster = c.text("poster_path"), seen.insert("\(k):\(id)").inserted else { return nil }
            let genres = (c["genre_ids"] as? [Int]) ?? []
            // (talk shows, news and archive clips are guest spots, not their work)
            if genres.contains(10767) || genres.contains(10763) || c.string("character").range(of: #"archive|\bself\b"#, options: [.regularExpression, .caseInsensitive]) != nil { return nil }
            return ["kind": k, "tmdb": id, "name": c.text("title") ?? c.string("name"), "date": c.text("release_date") ?? c.string("first_air_date"), "role": role, "pop": c.double("popularity"), "poster": "https://image.tmdb.org/t/p/w342\(poster)"]
        }
        let cast = credits.objects("cast").compactMap { credit($0, $0.string("character")) }
        let jobs: Set<String> = ["Director", "Creator", "Writer", "Screenplay", "Executive Producer", "Producer"]
        let crew = credits.objects("crew").filter { jobs.contains($0.string("job")) }.compactMap { credit($0, $0.string("job")) }
        // (an actor's acting first, a director's directing first)
        let works = info.string("known_for_department") == "Acting" ? cast + crew : crew + cast
        let newest = { (k: String) in works.filter { $0.string("kind") == k }.sorted { ($0.text("date") ?? "9999") > ($1.text("date") ?? "9999") }.prefix(30).map { $0 } }
        var todo: [JSON] = []
        var index: [String: Int] = [:]
        for w in Array(works.sorted { $0.double("pop") > $1.double("pop") }.prefix(12)) + newest("movie") + newest("tv") {
            let k = "\(w.string("kind")):\(w.int("tmdb"))"
            if index[k] == nil { index[k] = todo.count; todo.append(w) }
        }
        _ = await imdbIds(&todo)
        let pick = { (list: [JSON]) in list.map { todo[index["\($0.string("kind")):\($0.int("tmdb"))"]!] } }
        let born = info.string("birthday"), died = info.string("deathday")
        let result: JSON = [
            "id": pid, "name": info.text("name") ?? name,
            "photo": info.text("profile_path").map { "https://image.tmdb.org/t/p/h632\($0)" } ?? NSNull(),
            "department": info.string("known_for_department"), "born": born, "died": died, "age": age(born: born, died: died),
            "place": info.string("place_of_birth"), "bio": info.string("biography").trimmingCharacters(in: .whitespacesAndNewlines),
            "known": out(pick(Array(works.sorted { $0.double("pop") > $1.double("pop") }.prefix(12))), role: true),
            "films": out(pick(newest("movie")), role: true), "shows": out(pick(newest("tv")), role: true),
        ]
        await Kept.shared.write(key, result)
        return result
    }

    /** A director's or writer's page: who they are, and their films directed and written, best known and series, as rows */
    static func filmmaker(id: String, name: String) async -> JSON? {
        guard hasTmdb, let pid = await personId(id, name, prefer: true) else { return nil }
        let key = "filmmaker1:\(pid)"
        if let kept = await Kept.shared.read(key) { return kept as? JSON }
        async let infoA = tmdb("/person/\(pid)?language=en-US")
        async let creditsA = tmdb("/person/\(pid)/combined_credits?language=en-US")
        guard let info = await infoA, let credits = await creditsA else { return nil }
        var works: [String: JSON] = [:]
        func pick(_ k: String, _ jobs: Set<String>) -> [String] {
            var out: [String] = []
            for c in credits.objects("crew") {
                // (shorts, music videos and the like have few votes: their films and series are what's wanted)
                guard c.string("media_type") == k, jobs.contains(c.string("job")), let poster = c.text("poster_path"), !c.bool("video"), c.int("vote_count") >= 20, let id = c["id"] as? Int else { continue }
                let key = "\(k):\(id)"
                if works[key] == nil { works[key] = ["kind": k, "tmdb": id, "name": c.text("title") ?? c.string("name"), "date": c.text("release_date") ?? c.string("first_air_date"), "votes": c.int("vote_count"), "poster": "https://image.tmdb.org/t/p/w342\(poster)"] }
                if !out.contains(key) { out.append(key) }
            }
            return out.sorted { (works[$0]?.text("date") ?? "9999") > (works[$1]?.text("date") ?? "9999") }
        }
        let directed = Array(pick("movie", ["Director"]).prefix(40))
        let wrote = pick("movie", ["Screenplay", "Writer", "Story"])
        let writer = info.string("known_for_department") == "Writing"
        let written = Array((writer ? wrote : wrote.filter { !directed.contains($0) }).prefix(30))
        let votes = { (k: String) in works[k]?.int("votes") ?? 0 }
        let shows = Array(pick("tv", ["Creator", "Director", "Writer", "Executive Producer"]).sorted { votes($0) > votes($1) }.prefix(12))
        let known = Array(Array(Set(directed + wrote)).sorted { votes($0) > votes($1) }.prefix(12))
        var todo: [JSON] = []
        var index: [String: Int] = [:]
        for k in known + directed + written + shows where index[k] == nil { index[k] = todo.count; todo.append(works[k]!) }
        let complete = await imdbIds(&todo)
        let rows = { (keys: [String]) in out(keys.map { todo[index[$0]!] }) }
        let born = info.string("birthday"), died = info.string("deathday")
        let result: JSON = [
            "id": pid, "name": info.text("name") ?? name,
            "photo": info.text("profile_path").map { "https://image.tmdb.org/t/p/h632\($0)" } ?? NSNull(),
            "department": info.string("known_for_department"), "born": born, "died": died, "age": age(born: born, died: died),
            "place": info.string("place_of_birth"), "bio": info.string("biography").trimmingCharacters(in: .whitespacesAndNewlines),
            "known": rows(known), "directed": rows(directed), "written": rows(written), "shows": rows(shows),
        ]
        // (kept only when every lookup answered: a row with holes in it isn't)
        if complete { await Kept.shared.write(key, result) }
        return result
    }

    // MARK: - Franchises

    /** What TMDB links a film to: its collection, and who directed and wrote it. nil when it isn't a film TMDB knows */
    static func filmLinks(_ imdb: String) async -> JSON? {
        guard hasTmdb, isImdb(imdb) else { return nil }
        let key = "filmlinks1:\(imdb)"
        if let kept = await Kept.shared.read(key) { return kept as? JSON }
        guard let found = await tmdb("/find/\(imdb)?external_source=imdb_id") else { return nil }
        var result: JSON?
        if let first = found.objects("movie_results").first, let id = first["id"] as? Int {
            guard let film = await tmdb("/movie/\(id)?append_to_response=credits&language=en-US") else { return nil }
            var people: [JSON] = []
            for p in film.object("credits")?.objects("crew") ?? [] {
                let job = p.string("job") == "Director" ? "Director" : ["Screenplay", "Writer"].contains(p.string("job")) ? "Writer" : nil
                guard let job, let pid = p["id"] as? Int else { continue }
                if let i = people.firstIndex(where: { $0.int("id") == pid }) {
                    var jobs = people[i].strings("jobs")
                    if !jobs.contains(job) { jobs.append(job); people[i]["jobs"] = jobs }
                } else {
                    people.append(["id": pid, "name": p.string("name"), "photo": p.text("profile_path").map { "https://image.tmdb.org/t/p/h632\($0)" } ?? NSNull(), "jobs": [job]])
                }
            }
            let c = film.object("belongs_to_collection")
            result = [
                "collection": c.map { c -> Any in ["id": c["id"] ?? 0, "name": collectionName(c.string("name")), "backdrop": c.text("backdrop_path").map { "https://image.tmdb.org/t/p/w780\($0)" } ?? NSNull()] as JSON } ?? NSNull(),
                "people": Array(people.prefix(5)),
            ]
        }
        await Kept.shared.write(key, result)
        return result
    }

    private static func collectionName(_ name: String) -> String {
        name.replacingOccurrences(of: #"\s+collection$"#, with: "", options: [.regularExpression, .caseInsensitive])
    }

    /** A franchise: TMDB's collection [id], or the collections [seeds] are in, with every film oldest first. nil without a key */
    static func franchise(id: String, seeds: [String]) async -> JSON? {
        guard hasTmdb else { return nil }
        var ids = id.wholeMatch(of: /\d+/) != nil ? [id] : []
        for imdb in seeds.prefix(4) {
            if let c = (await filmLinks(imdb))?.object("collection"), let cid = c["id"].map({ "\($0)" }), !ids.contains(cid) { ids.append(cid) }
        }
        guard !ids.isEmpty else { return nil }
        let key = "franchise1:\(ids.joined(separator: ","))"
        if let kept = await Kept.shared.read(key) { return kept as? JSON }
        var found: [JSON] = []
        for c in ids { if let o = await tmdb("/collection/\(c)?language=en-US") { found.append(o) } }
        guard let first = found.first else { return nil }
        let dated: [JSON] = found.flatMap { $0.objects("parts") }.filter { $0.text("release_date") != nil && $0.text("poster_path") != nil }
            .sorted { $0.string("release_date") < $1.string("release_date") }
        var parts: [JSON] = []
        for p in dated.prefix(60) {
            var w: JSON = ["kind": "movie", "name": p.string("title"), "date": p.string("release_date")]
            w["tmdb"] = p["id"] ?? 0
            w["poster"] = "https://image.tmdb.org/t/p/w342" + p.string("poster_path")
            parts.append(w)
        }
        let complete = await imdbIds(&parts) && found.count == ids.count
        let result: JSON = [
            "id": ids.joined(separator: ","),
            "name": collectionName(first.string("name")),
            "overview": found.count == 1 ? first.string("overview").trimmingCharacters(in: .whitespacesAndNewlines) : "",
            "backdrop": first.text("backdrop_path").map { "https://image.tmdb.org/t/p/w1280\($0)" } ?? NSNull(),
            "films": parts.compactMap { p -> JSON? in
                guard let tt = p.text("id") else { return nil }
                return ["id": tt, "type": "movie", "name": p.string("name"), "year": String(p.string("date").prefix(4)), "released": p.string("date"), "poster": p["poster"] ?? NSNull()]
            },
        ]
        if complete { await Kept.shared.write(key, result) }
        return result
    }

    /** Where the films in [ids] lead: the franchises they're in, and whoever directed or wrote two or more of them */
    static func connections(_ ids: [String]) async -> JSON? {
        guard hasTmdb else { return nil }
        var list: [String] = []
        for id in ids where isImdb(id) && !list.contains(id) { list.append(id) }
        list = Array(list.prefix(40))
        var franchises: [String: JSON] = [:], franchiseOrder: [String] = []
        var people: [String: JSON] = [:], peopleOrder: [String] = []
        for start in stride(from: 0, to: list.count, by: 8) {
            let slice = Array(list[start..<min(start + 8, list.count)])
            let links: [Int: JSON] = await withTaskGroup(of: (Int, JSON?).self) { group in
                for (i, imdb) in slice.enumerated() { group.addTask { (i, await filmLinks(imdb)) } }
                var out: [Int: JSON] = [:]
                for await (i, l) in group { if let l { out[i] = l } }
                return out
            }
            for i in slice.indices {
                guard let l = links[i] else { continue }
                let imdb = slice[i]
                if let c = l.object("collection") {
                    let k = "\(c["id"] ?? "")"
                    if franchises[k] == nil { franchises[k] = ["id": k, "name": c.string("name"), "backdrop": c["backdrop"] ?? NSNull(), "films": [String]()]; franchiseOrder.append(k) }
                    franchises[k]!["films"] = franchises[k]!.strings("films") + [imdb]
                }
                for p in l.objects("people") {
                    let k = "\(p["id"] ?? "")"
                    if people[k] == nil { people[k] = ["id": k, "name": p.string("name"), "photo": p["photo"] ?? NSNull(), "jobs": [String](), "films": [String]()]; peopleOrder.append(k) }
                    var jobs = people[k]!.strings("jobs")
                    for j in p.strings("jobs") where !jobs.contains(j) { jobs.append(j) }
                    people[k]!["jobs"] = jobs
                    people[k]!["films"] = people[k]!.strings("films") + [imdb]
                }
            }
        }
        let most = { (a: JSON, b: JSON) in a.strings("films").count > b.strings("films").count }
        return [
            "franchises": Array(franchiseOrder.compactMap { franchises[$0] }.sorted(by: most).prefix(20)),
            "filmmakers": Array(peopleOrder.compactMap { people[$0] }.filter { $0.strings("films").count >= 2 }.sorted(by: most).prefix(12)),
        ]
    }

    /** Photos for Discover's filmmakers ([{key, id, name, wiki}]): TMDB's, else Wikipedia's. {key: photo} */
    static func faces(_ list: [Any]) async -> JSON {
        let people = list.compactMap { $0 as? JSON }.prefix(40)
        return await withTaskGroup(of: (String, String?).self) { group in
            for p in people {
                let name = p.string("name")
                guard !name.isEmpty else { continue }
                group.addTask {
                    let key = "face1:\(name)"
                    var photo = (await Kept.shared.read(key, for: Kept.day * 3)) as? String
                    if photo == nil || (hasTmdb && photo?.contains("tmdb.org") == false) {
                        var fromTmdb: String?
                        if hasTmdb {
                            let id = p.string("id")
                            let info: JSON? = id.wholeMatch(of: /\d+/) != nil ? await tmdb("/person/\(id)?language=en-US") : nil
                            var path = info?.text("profile_path")
                            if path == nil, let pid = await personId("", name, prefer: true) { path = (await tmdb("/person/\(pid)?language=en-US"))?.text("profile_path") }
                            fromTmdb = path.map { "https://image.tmdb.org/t/p/h632\($0)" }
                        }
                        let wiki = p.string("wiki")
                        photo = fromTmdb ?? photo
                        if photo == nil { photo = await wikipediaPhoto(wiki.isEmpty ? name : wiki) }
                        if let photo { await Kept.shared.write(key, photo) }
                    }
                    return (p.text("key") ?? name, photo)
                }
            }
            var out: JSON = [:]
            for await (k, photo) in group { out[k] = photo ?? NSNull() }
            return out
        }
    }

    // MARK: - Titles

    /** A title's page: titles like it, TMDB's recommendations, else popular ones in its genres */
    static func related(_ type: String, _ id: String, genres: [String]) async -> [JSON] {
        guard isImdb(id), type == "movie" || type == "series" else { return [] }
        let key = "related1:\(type):\(id)"
        if let kept = await Kept.shared.read(key) { return kept as? [JSON] ?? [] }
        var items: [JSON] = []
        if let tid = await tmdbId(type, id), let recs = await tmdb("/\(kind(type))/\(tid)/recommendations?language=en-US") {
            var works: [JSON] = recs.objects("results").filter { $0.text("poster_path") != nil }.prefix(20).map {
                ["kind": kind(type), "tmdb": $0["id"] ?? 0, "name": $0.text("title") ?? $0.string("name"), "date": $0.text("release_date") ?? $0.string("first_air_date"), "poster": "https://image.tmdb.org/t/p/w342\($0.string("poster_path"))"]
            }
            _ = await imdbIds(&works)
            items = out(works)
        }
        if items.isEmpty {
            for g in genres.prefix(2) {
                let q = g.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? g
                let metas = ((await get("\(cinemeta)/catalog/\(type)/top/genre=\(q).json")) as? JSON)?.objects("metas") ?? []
                for m in metas.prefix(20) where m.string("id") != id && !items.contains(where: { $0.string("id") == m.string("id") }) {
                    items.append(["id": m.string("id"), "type": type, "name": m.string("name"), "poster": m["poster"] ?? NSNull()])
                }
            }
        }
        let result = Array(items.filter { $0.string("id") != id }.prefix(20))
        if !result.isEmpty { await Kept.shared.write(key, result) }
        return result
    }

    /** Cinemeta's details for a title (description, genres, year, runtime, logo, background, videos) */
    static func meta(_ type: String, _ id: String) async -> JSON? {
        let key = "meta1:\(type):\(id)"
        if let kept = await Kept.shared.read(key, for: 6 * 3600) { return kept as? JSON }
        guard let m = ((await get("\(cinemeta)/meta/\(type)/\(id).json")) as? JSON)?.object("meta") else { return nil }
        await Kept.shared.write(key, m)
        return m
    }

    /** What Continue Watching doesn't keep for the billboard: each title's story, genres, year and length, for [[type, id]] */
    static func describe(_ list: [Any]) async -> JSON {
        let pairs = list.compactMap { $0 as? [Any] }.compactMap { p -> (String, String)? in
            guard p.count >= 2, let t = p[0] as? String, let i = p[1] as? String, isImdb(i) else { return nil }
            return (t, i)
        }.prefix(24)
        return await withTaskGroup(of: (String, JSON?).self) { group in
            for (t, i) in pairs { group.addTask { (i, await meta(t, i)) } }
            var out: JSON = [:]
            for await (i, m) in group {
                guard let m else { continue }
                var o: JSON = [:]
                o["description"] = m["description"] ?? NSNull()
                o["genres"] = Array(m.strings("genres").prefix(3))
                o["year"] = m.text("releaseInfo") ?? NSNull()
                o["runtime"] = m["runtime"] ?? NSNull()
                o["logo"] = m["logo"] ?? NSNull()
                o["background"] = m["background"] ?? NSNull()
                out[i] = o
            }
            return out
        }
    }

    /** The Reviews sheet: scores (MDBList, through the sync server) and TMDB's audience reviews */
    static func reviews(_ type: String, _ id: String, scores: JSON?) async -> JSON {
        var audience: Any = NSNull()
        if hasTmdb, let tid = await tmdbId(type, id) {
            if let r = await tmdb("/\(kind(type))/\(tid)/reviews?language=en-US") {
                let list: [JSON] = r.objects("results").prefix(20).map { x in
                    let rating = x.object("author_details")?["rating"]
                    return ["author": x.text("author") ?? x.object("author_details")?.string("username") ?? "", "rating": rating is NSNumber ? rating! : NSNull(),
                            "when": String(x.string("created_at").prefix(10)), "text": x.string("content"), "url": x["url"] ?? NSNull()]
                }
                audience = ["reviews": list, "total": r.int("total_results"), "url": "https://www.themoviedb.org/\(kind(type))/\(tid)/reviews"] as JSON
            } else {
                audience = ["reviews": [Any](), "total": 0, "error": "TMDB didn't answer just now."] as JSON
            }
        }
        return [
            "scores": scores?.objects("scores") ?? [JSON](),
            "scoresFrom": scores?["scoresFrom"] ?? NSNull(),
            "mdbError": scores?["mdbError"] ?? NSNull(),
            "critics": NSNull(),
            "audience": audience,
            "missing": hasTmdb ? [String]() : ["tmdb"],
        ]
    }

    /** An anime's other seasons (the Kitsu addon keeps each season as a show of its own), in order; [] for one */
    static func animeSeasons(_ id: String) async -> [JSON] {
        guard let m = id.wholeMatch(of: /kitsu:(\d+)/) else { return [] }
        let me = String(m.output.1)
        let mark = { (list: [JSON]) in list.map { var x = $0; x["current"] = x.string("id") == "kitsu:\(me)"; return x } }
        if let kept = await Kept.shared.read("kseasons:\(me)", for: Kept.day * 3) { return mark(kept as? [JSON] ?? []) }
        let h = ["Accept": "application/vnd.api+json"]
        var found: [String: JSON] = [:]
        var queue = [me]
        var failed = false
        while let at = queue.first, found.count < 16 {
            queue.removeFirst()
            if found[at] != nil { continue }
            async let entryA = get("https://kitsu.io/api/edge/anime/\(at)", headers: h) as? JSON
            async let relA = get("https://kitsu.io/api/edge/anime/\(at)/media-relationships?filter[role]=sequel,prequel&include=destination&page[limit]=20", headers: h) as? JSON
            guard let entry = (await entryA)?.object("data") else { failed = true; continue }
            found[at] = entry
            let rel = await relA
            let dest = Dictionary((rel?.objects("included") ?? []).filter { $0.string("type") == "anime" }.map { ($0.string("id"), $0) }, uniquingKeysWith: { a, _ in a })
            for d in rel?.objects("data") ?? [] {
                let to = d.object("relationships")?.object("destination")?.object("data")?.string("id") ?? ""
                if let x = dest[to], x.object("attributes")?.string("subtype") == "TV", found[to] == nil { queue.append(to) }
            }
        }
        let list = found.values.sorted { ($0.object("attributes")?.string("startDate") ?? "") < ($1.object("attributes")?.string("startDate") ?? "") }
        guard list.count >= 2 else {
            if !failed { await Kept.shared.write("kseasons:\(me)", [JSON]()) }
            return []
        }
        let base = list[0].object("attributes")?.string("canonicalTitle") ?? ""
        let out: [JSON] = list.enumerated().map { i, x in
            let a = x.object("attributes") ?? [:]
            let name = a.string("canonicalTitle")
            let rest = name.hasPrefix(base) ? String(name.dropFirst(base.count)).replacingOccurrences(of: #"^[\s:\-–]+"#, with: "", options: .regularExpression).trimmingCharacters(in: .whitespaces) : name
            let label = i == 0 || rest.isEmpty ? "Season 1" : rest.allSatisfy(\.isNumber) ? "Season \(rest)" : rest
            return ["id": "kitsu:\(x.string("id"))", "type": "series", "name": name, "label": label,
                    "poster": a.object("posterImage")?.text("medium") ?? a.object("posterImage")?.text("small") ?? NSNull(),
                    "background": a.object("coverImage")?.text("large") ?? a.object("coverImage")?.text("original") ?? NSNull(),
                    "year": String(a.string("startDate").prefix(4)), "episodes": a.int("episodeCount")]
        }
        for x in out { await Kept.shared.write("kseasons:\(x.string("id").dropFirst(6))", out) }
        return mark(out)
    }

    // MARK: - Airing soon

    private static let iso: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f
    }()

    private static func date(_ s: String) -> Date? { iso.date(from: s) ?? ISO8601DateFormatter().date(from: s) }

    /** Airing this week: each show's next episode (or the one just out), soonest first. [shows]: My List's and Continue Watching's */
    static func airing(_ shows: [JSON]) async -> [JSON] {
        let now = Date()
        let from = now.addingTimeInterval(-2 * 86_400), to = now.addingTimeInterval(7 * 86_400)
        let found: [(JSON, Date, Int)] = await withTaskGroup(of: (JSON, Date, Int)?.self) { group in
            for s in shows.prefix(40) where s.string("type") == "series" && isImdb(s.string("id")) {
                group.addTask {
                    guard let m = await meta("series", s.string("id")) else { return nil }
                    let eps = m.objects("videos").compactMap { v -> (JSON, Date)? in
                        guard v.int("season") > 0, let d = date(v.string("released")), d >= from, d <= to else { return nil }
                        return (v, d)
                    }.sorted { $0.1 < $1.1 }
                    // (the one just out, else the next to come)
                    guard let first = eps.last(where: { $0.1 <= now }) ?? eps.first else { return nil }
                    var v = first.0
                    v["_name"] = m.string("name")
                    v["_background"] = m["background"] ?? NSNull()
                    v["_id"] = s.string("id")
                    return (v, first.1, eps.filter { $0.1 > first.1 }.count)
                }
            }
            var out: [(JSON, Date, Int)] = []
            for await x in group { if let x { out.append(x) } }
            return out
        }
        let day = DateFormatter()
        day.dateFormat = "EEEE"
        return found.sorted { $0.1 < $1.1 }.prefix(12).map { v, d, more in
            let out = d <= now
            let cal = Calendar.current
            let when = cal.isDateInToday(d) ? "Today" : cal.isDateInYesterday(d) ? "Yesterday" : cal.isDateInTomorrow(d) ? "Tomorrow" : day.string(from: d)
            let hours = Int(d.timeIntervalSince(now) / 3600)
            let countdown = out ? "Out now" : hours < 24 ? "In \(max(hours, 1)) hour\(hours == 1 ? "" : "s")" : "In \(hours / 24) day\(hours / 24 == 1 ? "" : "s")"
            let title = v.string("name").range(of: #"^episode\s*\d+$"#, options: [.regularExpression, .caseInsensitive]) == nil ? v.string("name") : ""
            return ["id": v.string("_id"), "name": v.string("_name"), "background": v["_background"] ?? NSNull(), "still": out ? (v["thumbnail"] ?? NSNull()) : NSNull(),
                    "season": v.int("season"), "episode": v.int("episode"), "title": title, "more": more, "time": d.timeIntervalSince1970 * 1000,
                    "when": when, "countdown": countdown, "out": out]
        }
    }

    // MARK: - Christmas

    /** Christmas at Home: films and specials from TMDB's Christmas keyword, as rows. [daysToChristmas], [inSeason] */
    static func christmas() async -> JSON {
        let now = Date()
        let cal = Calendar(identifier: .gregorian)
        let c = cal.dateComponents([.year, .month, .day], from: now)
        let y = c.month == 1 && (c.day ?? 0) <= 6 ? (c.year ?? 0) - 1 : (c.year ?? 0)
        var day = cal.date(from: DateComponents(year: y, month: 12, day: 25))!
        if day.addingTimeInterval(86_400) <= now { day = cal.date(from: DateComponents(year: y + 1, month: 12, day: 25))! }
        let days = max(0, Int(ceil(day.timeIntervalSince(now) / 86_400)))
        let inSeason = (c.month == 11 && (c.day ?? 0) >= 15) || c.month == 12 || (c.month == 1 && (c.day ?? 0) <= 6)
        var rows: [JSON] = []
        if let kept = await Kept.shared.read("christmas1") as? [JSON] {
            rows = kept
        } else if hasTmdb {
            // (TMDB's "christmas" keyword: the most loved, the family ones, and the newest)
            let asks: [(String, String, String)] = [
                ("Christmas Classics", "movie", "/discover/movie?with_keywords=207317&sort_by=vote_count.desc&language=en-US"),
                ("Family Christmas", "movie", "/discover/movie?with_keywords=207317&with_genres=10751&sort_by=popularity.desc&language=en-US"),
                ("New for Christmas", "movie", "/discover/movie?with_keywords=207317&sort_by=primary_release_date.desc&vote_count.gte=20&language=en-US"),
                ("Christmas Specials", "series", "/discover/tv?with_keywords=207317&sort_by=popularity.desc&language=en-US"),
            ]
            for (name, type, path) in asks {
                guard let r = await tmdb(path) else { continue }
                var works: [JSON] = r.objects("results").filter { $0.text("poster_path") != nil }.prefix(20).map {
                    ["kind": type == "movie" ? "movie" : "tv", "tmdb": $0["id"] ?? 0, "name": $0.text("title") ?? $0.string("name"), "date": $0.text("release_date") ?? $0.string("first_air_date"), "poster": "https://image.tmdb.org/t/p/w342\($0.string("poster_path"))"]
                }
                _ = await imdbIds(&works)
                let items = out(works)
                if !items.isEmpty { rows.append(["id": "christmas:\(rows.count)", "name": name, "items": items]) }
            }
            if !rows.isEmpty { await Kept.shared.write("christmas1", rows) }
        }
        return ["daysToChristmas": days, "inSeason": inSeason, "rows": rows]
    }

    // MARK: - Discover (the catalog browser)

    /** A catalog with filters, as Stremio's CatalogWithFilters answered: types, catalogs, genres and a page of items */
    static func discover(request: JSON, addons: [String], skip: Int, items previous: [JSON]) async -> JSON {
        let urls = addons.map { $0.hasSuffix("manifest.json") ? $0 : $0.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/manifest.json" }
        let manifests: [(String, JSON)] = await withTaskGroup(of: (Int, String, JSON?).self) { group in
            for (i, url) in urls.enumerated() { group.addTask { (i, url, await manifest(url)) } }
            var out: [(Int, String, JSON)] = []
            for await (i, url, m) in group { if let m { out.append((i, url, m)) } }
            return out.sorted { $0.0 < $1.0 }.map { ($0.1, $0.2) }
        }
        let path = request.object("path") ?? [:]
        let base = request.string("base")
        let type = path.string("type"), id = path.string("id")
        let extra = ((path["extra"] as? [Any]) ?? []).compactMap { $0 as? [Any] }.compactMap { p -> (String, String)? in
            guard p.count == 2, let k = p[0] as? String, let v = p[1] as? String else { return nil }
            return (k, v)
        }
        let genre = extra.first { $0.0 == "genre" }?.1
        // (catalogs a person can browse: not search-only ones)
        struct Catalog { var base: String; var addon: String; var type: String; var id: String; var name: String; var genres: [String] }
        var catalogs: [Catalog] = []
        for (url, m) in manifests {
            for c in m.objects("catalogs") {
                let required = c.objects("extra").filter { $0.bool("isRequired") }.map { $0.string("name") } + c.strings("extraRequired")
                if required.contains(where: { $0 != "genre" }) { continue }
                let genres = c.objects("extra").first { $0.string("name") == "genre" }?.strings("options") ?? c.strings("genres")
                catalogs.append(Catalog(base: url, addon: m.string("name"), type: c.string("type"), id: c.string("id"), name: c.text("name") ?? c.string("id"), genres: genres))
            }
        }
        let link = { (c: Catalog, g: String?) -> String in
            let enc = { (s: String) in s.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? s }
            return "#/discover/\(enc(c.base))/\(c.type)/\(enc(c.id))" + (g.map { "?genre=\(enc($0))" } ?? "")
        }
        let current = catalogs.first { $0.base == base && $0.type == type && $0.id == id }
        let types = Array(NSOrderedSet(array: catalogs.map(\.type))).compactMap { $0 as? String }
        var answer: JSON = [
            "request": request,
            "types": types.map { t -> JSON in ["type": t, "selected": t == type, "link": catalogs.first { $0.type == t }.map { link($0, nil) } ?? NSNull()] },
            "catalogs": catalogs.filter { $0.type == type }.map { c -> JSON in ["name": c.name, "addon": c.addon, "selected": c.base == base && c.id == id, "link": link(c, nil)] },
            "genres": current?.genres ?? [String](),
        ]
        guard let current else {
            answer["state"] = "Err"
            answer["items"] = [Any]()
            return answer
        }
        var parts: [String] = []
        if let genre { parts.append("genre=\(genre.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? genre)") }
        if skip > 0 { parts.append("skip=\(skip)") }
        let root = current.base.replacingOccurrences(of: "/manifest.json", with: "")
        let address = "\(root)/catalog/\(current.type)/\(current.id.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? current.id)" + (parts.isEmpty ? "" : "/" + parts.joined(separator: "&")) + ".json"
        guard let page = (await get(address, timeout: 15)) as? JSON else {
            answer["state"] = previous.isEmpty ? "Err" : "Ready"
            answer["items"] = previous
            return answer
        }
        let metas = page.objects("metas").map { m -> JSON in
            ["id": m.string("id"), "type": m.text("type") ?? current.type, "name": m.string("name"), "poster": m["poster"] ?? NSNull(), "year": m["releaseInfo"].map { "\($0)" } ?? NSNull(),
             "genres": m.strings("genres"), "description": m["description"] ?? NSNull(), "background": m["background"] ?? NSNull()]
        }
        answer["state"] = "Ready"
        answer["items"] = previous + metas
        answer["nextPage"] = metas.count >= 20
        answer["skip"] = skip + metas.count
        return answer
    }

    static func manifest(_ url: String) async -> JSON? {
        let key = "manifest1:\(url)"
        if let kept = await Kept.shared.read(key, for: 6 * 3600) { return kept as? JSON }
        guard let m = (await get(url)) as? JSON else { return nil }
        await Kept.shared.write(key, m)
        return m
    }
}
