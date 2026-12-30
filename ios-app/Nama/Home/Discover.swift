import Foundation

/// Themes and award winners bundled with the app; the TV app carries the same list.
struct Catalogue: Decodable {
    struct Theme: Decodable {
        let id: String, en: String, fa: String, type: String
        let genre: [String]?, lang: String?, channel: String?, slug: String?
        let min: Int?, max: Int?, score: Double?, gems: Bool?
    }
    struct Award: Decodable, Hashable, Identifiable {
        struct Item: Codable, Hashable {
            /// `honored` is the award's own year: the film year for the Oscars, the festival year for Cannes.
            var title: String, year: Int, imdb: String, honored: Int, won: Bool
            /// Who was honored for it: an actor or a director.
            var person: String?
            init(title: String, year: Int, imdb: String, honored: Int, won: Bool, person: String? = nil) {
                self.title = title; self.year = year; self.imdb = imdb; self.honored = honored; self.won = won; self.person = person
            }
            init(from decoder: Decoder) throws {
                var values = try decoder.unkeyedContainer()
                title = try values.decode(String.self); year = try values.decode(Int.self); imdb = try values.decode(String.self)
                honored = try values.decode(Int.self); won = try values.decode(Int.self) == 1
                person = values.isAtEnd ? nil : try values.decode(String.self)
            }
            func encode(to encoder: Encoder) throws {
                var values = encoder.unkeyedContainer()
                try values.encode(title); try values.encode(year); try values.encode(imdb); try values.encode(honored); try values.encode(won ? 1 : 0)
                if let person { try values.encode(person) }
            }
        }
        private enum CodingKeys: String, CodingKey { case id, en, fa, kind, page, items, ceremony = "in", cat, catFa, sub, who, wins }
        let id: String, en: String, fa: String, kind: String, page: String
        let items: [Item]
        /// Where it is given, and its name there.
        let ceremony: String, cat: String, catFa: String
        private let sub: Int?, who: Int?, wins: Int?
        /// The best films and series. Acting, directing and the like are read again only when they are opened.
        var main: Bool { sub == nil }
        var personal: Bool { who != nil }
        var series: Bool { kind == "series" }
        /// Festivals are listed with their winners only.
        var hasNominees: Bool { wins == nil }
        static func == (a: Self, b: Self) -> Bool { a.id == b.id }
        func hash(into hasher: inout Hasher) { hasher.combine(id) }
    }
    struct Ceremony: Decodable, Hashable, Identifiable { let id: String, en: String, fa: String }
    /// A streaming service (with its JustWatch code) or a film studio (with its best films).
    struct Shelf: Decodable, Hashable, Identifiable {
        struct Film: Codable, Hashable {
            let title: String, year: Int, imdb: String
            init(title: String, year: Int, imdb: String) { self.title = title; self.year = year; self.imdb = imdb }
            func encode(to encoder: Encoder) throws {
                var values = encoder.unkeyedContainer()
                try values.encode(title); try values.encode(year); try values.encode(imdb)
            }
            init(from decoder: Decoder) throws {
                var values = try decoder.unkeyedContainer()
                title = try values.decode(String.self); year = try values.decode(Int.self); imdb = try values.decode(String.self)
            }
        }
        let id: String, en: String, fa: String
        let pack: String?, items: [Film]?, codes: [String]?
    }
    let themes: [Theme], ceremonies: [Ceremony], awards: [Award], services: [Shelf], studios: [Shelf]
    var mainAwards: [Award] { awards.filter(\.main) }
    func awards(_ ceremony: String) -> [Award] { awards.filter { $0.ceremony == ceremony } }
    static let shared: Catalogue = {
        guard let url = Bundle.main.url(forResource: "Catalogue", withExtension: "json"), let data = try? Data(contentsOf: url),
              let value = try? JSONDecoder().decode(Catalogue.self, from: data) else { return Catalogue() }
        return value
    }()
    private init() { themes = []; ceremonies = []; awards = []; services = []; studios = [] }
}

/// One filtered 30nama list.
struct TitleQuery {
    var kind: String
    var genres: [String] = []
    var language = ""
    var channel = ""
    var from = 0
    var to = 0
    var score = 0.0
    var sort = "favorite"

    @MainActor func run(_ store: AppStore, page: Int, background: Bool = false) async throws -> [Post] {
        var fields: [String: Any] = ["type": [kind], "stream": "true"]
        if !genres.isEmpty { fields["genre"] = genres }
        if !language.isEmpty { fields["language"] = language }
        if !channel.isEmpty { fields["channel"] = channel }
        if from > 0 { fields["min_year"] = String(from) }
        if to > 0 { fields["max_year"] = String(to) }
        if score > 0 { fields["imdb_rate"] = score }
        let data = try JSONSerialization.data(withJSONObject: fields, options: [.sortedKeys])
        let posts = try await store.request("advanced_search", ["parameters": String(decoding: data, as: UTF8.self), "orderby": sort, "order": "DESC", "page": String(page)],
                                            background: background).posts
        // 30nama ignores a filter it does not know, so check what came back.
        return posts.filter { post in
            !post.comingSoon && post.poster != nil && (kind == "movie" ? !post.isSeries : kind == "series" ? post.isSeries : post.anime == true)
                && Set(genres).isSubset(of: post.genreSlugs ?? [])
                && (channel.isEmpty || (post.networks ?? []).contains { $0.localizedCaseInsensitiveContains(channel) })
        }
    }
}

struct DiscoverRow: Identifiable {
    let id: String
    let title: LocalizedTitle
    let posts: [Post]
    var more: Route? = nil
}

struct HeroSlide: Identifiable {
    let id: String
    let label: LocalizedTitle
    let post: Post
}

/// Builds the changing part of Home. Lists are kept on disk for the week, so Home opens at once and only
/// a new week (or a new day, for trending and this month) asks 30nama again.
@MainActor
final class Discover: ObservableObject {
    static let shared = Discover()
    @Published private(set) var rows: [DiscoverRow] = []
    @Published private(set) var heroes: [HeroSlide] = []

    private struct Entry: Codable { var date: Date; var posts: [Post] }
    private struct Found: Codable { var date: Date; var post: Post? }
    private struct Cache: Codable {
        init(found: [String: Found] = [:]) { self.found = found }
        init(from decoder: Decoder) throws {
            let values = try decoder.container(keyedBy: CodingKeys.self)
            looked = try values.decodeIfPresent(Int.self, forKey: .looked)
            version = try values.decode(Int.self, forKey: .version); week = try values.decode(Int.self, forKey: .week)
            slot = try values.decodeIfPresent(Int.self, forKey: .slot) ?? 0
            lists = try values.decode([String: Entry].self, forKey: .lists); found = try values.decode([String: Found].self, forKey: .found)
            heroes = try values.decode([String: String].self, forKey: .heroes); lastHeroes = try values.decode([String].self, forKey: .lastHeroes)
        }
        var version = 3
        /// Raised when titles are looked up in a better way: what was not found before is then asked for again.
        static let lookup = 2
        var looked: Int? = Cache.lookup
        var week = 0
        var slot = 0
        var lists: [String: Entry] = [:]
        var found: [String: Found] = [:]
        /// The carousel's titles by slide for these two hours, and the ones before, which are not repeated.
        var heroes: [String: String] = [:]
        var lastHeroes: [String] = []
    }
    private struct Allowed { var genres = Set<String>(), languages = Set<String>(), channels = Set<String>() }

    private var cache = Cache()
    private var language = ""
    private var home: JSONValue = .null
    private var task: Task<Void, Never>?
    private var again = false
    private var allowed: Allowed?
    private var failures = 0
    private let day = 86400.0
    private let picksPerRow = 14, keep = 40, themesPerWeek = 6, studiosPerWeek = 4

    private var cacheURL: URL { URL.cachesDirectory.appending(path: "discover-\(language).json") }

    private var builtSlot = 0
    /// Every two hours the same lists give other titles, and lists of a new day are fetched.
    func turnIfDue(_ store: AppStore) { if !language.isEmpty && builtSlot != Week.slot { start(store, home: .null) } }

    /// Shows what is known at once, then fills in the rest without blocking Home.
    /// A new like, favorite, watched mark or hidden title counts at once.
    func tasteChanged(_ store: AppStore, home: JSONValue) {
        cache.heroes["picks"] = nil
        start(store, home: home)
    }
    /// Somebody else is watching: their own pick, from the lists that are already here.
    func profileChanged() { cache.heroes["picks"] = nil; rows = []; heroes = [] }
    func start(_ store: AppStore, home: JSONValue) {
        if !home.isNull { self.home = home }
        open(store)
        if cache.week != Week.current {
            cache.week = Week.current
            let month = Self.month
            cache.lists = cache.lists.filter {
                $0.key.hasPrefix("month:\(month):") || $0.key.hasPrefix("favorites:") || $0.key.hasPrefix("watchlist:")
                    || ($0.key.hasPrefix("service:") && Date().timeIntervalSince($0.value.date) < 21 * day) // stays up until its next list is ready
            }
            cache.found = cache.found.filter { Date().timeIntervalSince($0.value.date) < ($0.value.post == nil ? 7 : 60) * day }
        }
        rebuild(store)
        if task != nil { again = true; return }
        task = Task { [weak self] in
            repeat {
                self?.again = false
                await self?.load(store)
            } while !Task.isCancelled && self?.again == true
            if !Task.isCancelled { self?.task = nil }
        }
    }

    private func open(_ store: AppStore) {
        guard language != store.language else { return }
        task?.cancel(); task = nil
        language = store.language
        cache = (try? JSONDecoder().decode(Cache.self, from: Data(contentsOf: cacheURL))) ?? Cache()
        if cache.version != Cache().version { cache = Cache(found: cache.found); cache.looked = nil } // shorter lists of an earlier version
        if cache.looked != Cache.lookup { cache.found = cache.found.filter { $0.value.post != nil }; cache.looked = Cache.lookup }
    }

    // MARK: Loading

    private static var month: String {
        let parts = Calendar(identifier: .gregorian).dateComponents([.year, .month], from: Date())
        return "\(parts.year ?? 0)-\(parts.month ?? 0)"
    }
    private var year: Int { Calendar(identifier: .gregorian).component(.year, from: Date()) }
    /// In January and February "this year" still includes last year's titles.
    private var season: Int { year - (Calendar(identifier: .gregorian).component(.month, from: Date()) < 3 ? 1 : 0) }
    private func fresh(_ key: String, _ age: Double) -> Bool {
        cache.lists[key].map { Date().timeIntervalSince($0.date) < age } ?? false
    }
    private func keep(_ key: String, _ posts: [Post], _ store: AppStore) {
        var ids = Set<String>()
        cache.lists[key] = Entry(date: Date(), posts: Array(posts.filter { ids.insert($0.id).inserted }.prefix(keep)))
        rebuild(store)
    }
    private var saving: Task<Void, Never>?
    /// Once for many titles that come in one by one.
    private func saveSoon() {
        guard saving == nil else { return }
        saving = Task { try? await Task.sleep(for: .seconds(2)); saving = nil; save() }
    }
    private func save() {
        if let data = try? JSONEncoder().encode(cache) { try? data.write(to: cacheURL, options: .atomic) }
    }

    /// Runs one list. Two failures in a row end this round; the rest is tried the next time Home opens.
    private func step(_ key: String, _ store: AppStore, age: Double = 8 * 86400, _ work: () async throws -> [Post]) async {
        guard failures < 2, !Task.isCancelled, !fresh(key, age) else { return }
        do {
            let posts = try await work()
            guard !Task.isCancelled else { return }
            failures = 0
            keep(key, posts, store)
            save()
        } catch is CancellationError {} catch { failures += 1 }
    }
    private func page(_ query: TitleQuery, _ store: AppStore, _ page: Int) async throws -> [Post] {
        let posts = try await query.run(store, page: page, background: true)
        return posts.isEmpty && page > 1 ? try await query.run(store, page: 1, background: true) : posts
    }

    /// Two pages when one is short, so a list lasts the week.
    private func twoPages(_ query: TitleQuery, _ store: AppStore, _ number: Int) async throws -> [Post] {
        let posts = try await page(query, store, number)
        guard (8..<32).contains(posts.count) else { return posts }
        return posts + ((try? await query.run(store, page: number + 1, background: true)) ?? [])
    }

    private func load(_ store: AppStore) async {
        failures = 0
        let week = Week.current
        if let scope = store.session?.scope, !store.onDeviceOnly {
            for (key, group) in [("favorites", "favorite"), ("watchlist", "watchlist")] {
                await step("\(key):\(scope)", store, age: day) {
                    try await store.request("user_list", ["action": "list", "group": group, "orderby": "add_list", "order": "DESC", "page": "1"], background: true).posts
                }
            }
        }
        for (kind, from) in [("movie", season), ("series", 0)] {
            let key = "month:\(Self.month):\(kind)"
            await step(key, store, age: day) {
                // Added to over the month, so the row grows into the best of everything that arrived.
                var pool = cache.lists[key]?.posts ?? []
                for number in 1...3 {
                    let posts = try await TitleQuery(kind: kind, from: from, sort: "update").run(store, page: number, background: true)
                    let ids = Set(posts.map(\.id))
                    pool = pool.filter { !ids.contains($0.id) } + posts
                }
                return Array(pool.sorted { Self.buzz($0) > Self.buzz($1) }.prefix(40))
            }
        }
        for kind in ["movie", "series"] {
            await step("year:\(kind)", store) {
                var posts: [Post] = []
                for number in 1...2 { posts += try await TitleQuery(kind: kind, from: season, to: year, score: 7).run(store, page: number, background: true) }
                return posts.sorted { $0.acclaim > $1.acclaim }
            }
        }
        await step("trending", store, age: day) { try await trending(store) }
        for query in pickQueries(store) {
            await step(query.key, store) { try await page(query.query, store, 1 + week % 3) }
        }
        for anchor in anchors(store) {
            await step("because:\(anchor.post.id)", store) { try await similar(anchor.post, store) }
        }
        for award in awards { await step("award:\(award.id)", store) { try await winners(award, store) } }
        await step("nominees:\(News.shared.yearOfDay)", store) { try await match(News.shared.nominees(News.shared.yearOfDay).map(Self.listed), limit: 30, store) }
        for service in Catalogue.shared.services where failures < 2 && !Task.isCancelled && !fresh("service:\(service.id)", 2 * day) {
            // JustWatch being away must not hold up the lists that come from 30nama.
            guard let chart = try? await Self.chart(service) else { break }
            let mixed = (0..<16).flatMap { index in [chart.series, chart.movies].compactMap { $0.indices.contains(index) ? $0[index] : nil } }
            await step("service:\(service.id)", store, age: 2 * day) { try await match(mixed, limit: 26, store) }
        }
        for studio in studios { await step("studio:\(studio.id)", store) { try await films(studio, store) } }
        await step("imdb:movie", store) { try await topRated("movie", votes: 25000, store) }
        await step("imdb:series", store) { try await topRated("series", votes: 10000, store) }
        await loadAllowed(store)
        for theme in themePool(store) where themeCount(store) < themesPerWeek { await step(themeKey(theme), store) { try await run(theme, store) } }
        save()
        // Last, so it never holds up a row: anything newer than the bundled lists.
        await News.shared.refresh(4, studios: studios)
    }

    private func loadAllowed(_ store: AppStore) async {
        guard allowed == nil, let value = try? await store.request("advanced_search_parameters", ttl: 21600, background: true) else { return }
        func list(_ key: String) -> Set<String> { Set(value[key].array.map { $0.object.isEmpty ? $0.text : $0["value"].text }) }
        allowed = Allowed(genres: list("genre"), languages: list("language"), channels: list("channel"))
    }

    /// The public weekly TMDB trending list, matched to 30nama titles. No account detail is sent.
    private func trending(_ store: AppStore) async throws -> [Post] {
        guard let url = URL(string: "https://raw.githubusercontent.com/thesaikodelik/30nama-apps/data/trending.json") else { return [] }
        var request = URLRequest(url: url); request.timeoutInterval = 12
        let (data, _) = try await URLSession.shared.data(for: request)
        let lists = try JSONDecoder().decode(JSONValue.self, from: data)["lists"].object.values
        var posts: [Post] = []
        for item in lists.flatMap(\.array).prefix(20) {
            let series = item["media_type"].text == "tv"
            let title = item.first("title", "name").text
            let year = Int(item.first("release_date", "first_air_date").text.prefix(4)) ?? 0
            if !title.isEmpty, let post = try await find(title, year: year, series: series, store) { posts.append(post) }
        }
        return posts
    }

    /// One title by name, checked against its IMDb number when both sides have one.
    private func find(_ title: String, year: Int, series: Bool, imdb: String = "", now: Bool = false, again: Bool = false, _ store: AppStore) async throws -> Post? {
        let key = Self.key(title, year, series)
        if !again, let known = cache.found[key], known.post != nil || Date().timeIntervalSince(known.date) < 2 * day { return known.post }
        let wanted = Self.plain(title)
        func best(_ posts: [Post], exact: Bool = false) -> Post? { posts.filter { post in
            guard post.isSeries == series, !post.comingSoon, post.poster != nil else { return false }
            if !imdb.isEmpty, let known = post.imdbID { return known == imdb }
            let known = Int(post.year.prefix(4)) ?? 0
            guard year == 0 || known == 0 || abs(known - year) <= 1 else { return false }
            let name = Self.plain(post.bareTitle)
            return name == wanted || Self.plain(post.title.english) == wanted || !exact && Self.overlap(name, wanted) >= 0.8
        }.max { a, b in
            (Self.plain(a.bareTitle) == wanted ? 1 : 0, a.likes ?? 0) < (Self.plain(b.bareTitle) == wanted ? 1 : 0, b.likes ?? 0)
        } }
        func ask(_ query: String) async throws -> [Post] {
            try Task.checkCancellation()
            return try await store.request("search", ["query": query, "streamonly": "false", "page": "1"], background: !now).posts
        }
        let first = try await ask(title)
        var match = best(first)
        if match == nil {
            for query in Self.otherNames(title, year: year, many: first.count >= 20) where match == nil { match = best(try await ask(query), exact: true) }
        }
        cache.found[key] = Found(date: Date(), post: match)
        return match
    }
    /// What to ask 30nama when a title is not among the first results. Its names end with the year ("Frankenstein 2025"), which helps
    /// when many share the name. It may also write one differently: "500 Days of Summer", "The Godfather: Part II", "Ford v. Ferrari".
    static func otherNames(_ title: String, year: Int, many: Bool) -> [String] {
        let parts = title.components(separatedBy: CharacterSet(charactersIn: "():")).map { $0.trimmingCharacters(in: .whitespaces) }
        let words = plain(title).split(separator: " ").map(String.init)
        var names = many && year > 0 ? ["\(title) \(year)"] : []
        if parts.count > 1 { names += parts.filter { $0.count > 3 } }
        if words.count > 1, let long = words.max(by: { $0.count < $1.count }), long.count > 5 { names.append(long) }
        // Other signs in the name: "WALL·E 2008" for WALL-E has "E 2008" in it, and "Thunderbolts" has no star.
        if let last = words.last, words.joined(separator: " ") != title.lowercased() {
            if year > 0 { names.append("\(last) \(year)") }
            if words.count == 1 { names.append(last) }
        }
        return names
    }
    private static func key(_ title: String, _ year: Int, _ series: Bool) -> String { "\(title)|\(year)|\(series)" }
    nonisolated static func plain(_ text: String) -> String {
        text.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en")).lowercased()
            .replacingOccurrences(of: "&", with: " and ").components(separatedBy: CharacterSet.alphanumerics.inverted).filter { !$0.isEmpty }.joined(separator: " ")
    }
    private static func overlap(_ a: String, _ b: String) -> Double {
        let first = Set(a.split(separator: " ")), second = Set(b.split(separator: " "))
        return first.isEmpty || second.isEmpty ? 0 : 2 * Double(first.intersection(second).count) / Double(first.count + second.count)
    }

    private static func buzz(_ post: Post) -> Double { post.quality + 0.75 * log10(1 + Double(post.likes ?? 0)) }

    private func topRated(_ kind: String, votes: Int, _ store: AppStore) async throws -> [Post] {
        let posts = try await twoPages(TitleQuery(kind: kind, score: 8), store, 1 + Week.current % 4)
        let known = posts.filter { ($0.votes ?? 0) >= votes }
        return (known.count >= 6 ? known : posts).sorted { (Double($0.imdb) ?? 0) > (Double($1.imdb) ?? 0) }
    }

    // MARK: Streaming services and studios

    struct Listed: Hashable { let title: String, year: Int, series: Bool, imdb: String }

    /// For Search: every title kept from Home's lists.
    func posts(_ store: AppStore) -> [Post] {
        open(store)
        return cache.lists.values.flatMap(\.posts) + cache.found.values.compactMap(\.post)
    }
    /// For Search: the bundled award and studio titles, which 30nama is asked for only when one is chosen.
    static let bundled: [Listed] = {
        var seen = Set<String>()
        let films = Catalogue.shared.studios.flatMap { ($0.items ?? []).map { Listed(title: $0.title, year: $0.year, series: false, imdb: $0.imdb) } }
        let honored = Catalogue.shared.awards.flatMap { award in award.items.map { Listed(title: $0.title, year: $0.year, series: award.series, imdb: $0.imdb) } }
        return (films + honored).filter { seen.insert($0.imdb).inserted }
    }()
    func lookup(_ item: Listed, _ store: AppStore) async throws -> Post? {
        let post = try await match(item, now: true, store)
        save()
        return post
    }
    private typealias Chart = (series: [Listed], movies: [Listed])
    private static var charts: [String: (date: Date, chart: Chart)] = [:]

    /// Well-rated titles trending on a service in the US, from JustWatch's public list. No account detail is sent.
    /// `all`: up to 300 of each kind for the service's own screen, otherwise the first 60 for Home.
    private static func chart(_ service: Catalogue.Shelf, all: Bool = false) async throws -> Chart {
        let key = service.id + (all ? ":all" : ""), starts = all ? [0, 100, 200] : [0]
        if let known = charts[key], Date().timeIntervalSince(known.date) < 21600 { return known.chart }
        guard let url = URL(string: "https://apis.justwatch.com/graphql"), let pack = service.pack else { throw URLError(.badURL) }
        func list(_ name: String) -> String {
            starts.map {
                "\(name)\($0):popularTitles(country:US,filter:$\(name),first:\(all ? 100 : 60),offset:\($0),sortBy:TRENDING){edges{node{content(country:US,language:en){title originalReleaseYear externalIds{imdbId} scoring{imdbVotes}}}}}"
            }.joined(separator: " ")
        }
        func filter(_ type: String) -> [String: Any] { ["packages": [pack], "objectTypes": [type], "imdbScore": ["min": 7]] }
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: [
            "query": "query($movie:TitleFilter,$series:TitleFilter){" + list("movie") + " " + list("series") + "}",
            "variables": ["movie": filter("MOVIE"), "series": filter("SHOW")]])
        let (data, response) = try await URLSession.shared.data(for: request)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        let value = try JSONDecoder().decode(JSONValue.self, from: data)["data"]
        func titles(_ name: String) -> [Listed] {
            var seen = Set<Listed>()
            return starts.flatMap { value["\(name)\($0)"]["edges"].array }.map { $0["node"]["content"] }
                .filter { !$0["title"].text.isEmpty && $0["scoring"]["imdbVotes"].double >= 3000 } // a high score from a handful of votes says nothing
                .map { Listed(title: $0["title"].text, year: $0["originalReleaseYear"].int, series: name == "series", imdb: $0["externalIds"]["imdbId"].text) }
                .filter { seen.insert($0).inserted }
        }
        let chart = (series: titles("series"), movies: titles("movie"))
        guard !chart.series.isEmpty || !chart.movies.isEmpty else { throw URLError(.cannotParseResponse) }
        charts[key] = (Date(), chart)
        return chart
    }

    /// A list from outside names hundreds of titles, and searching 30nama finds one title per request. So its most saved
    /// well-rated titles are read first, a whole page per request, and only what they lack is searched by name. In memory only.
    private final class Pool {
        let date = Date()
        var next = 1, ids: [String: Post] = [:], names: [String: [Post]] = [:]
    }
    private var pools: [String: Pool] = [:]
    private let poolPages = 12
    private func pool(series: Bool) -> Pool {
        let key = language + (series ? ":series" : ":movie")
        if let known = pools[key], Date().timeIntervalSince(known.date) < 21600 { return known }
        let new = Pool()
        pools[key] = new
        return new
    }
    private func learn(series: Bool, _ store: AppStore) async throws {
        let pool = pool(series: series), number = pool.next
        pool.next += 1
        let posts = try await TitleQuery(kind: series ? "series" : "movie", score: 7).run(store, page: number)
        if posts.isEmpty { pool.next = poolPages + 1 }
        for post in posts {
            if let id = post.imdbID { pool.ids[id] = post }
            pool.names[Self.plain(post.bareTitle), default: []].append(post)
        }
    }
    private func pooled(_ item: Listed) -> Post? {
        let pool = pool(series: item.series)
        if !item.imdb.isEmpty, let post = pool.ids[item.imdb] { return post }
        return pool.names[Self.plain(item.title)]?.first {
            let year = Int($0.year.prefix(4)) ?? 0
            return ($0.imdbID == nil || item.imdb.isEmpty) && year > 0 && item.year > 0 && abs(year - item.year) <= 1
        }
    }
    /// By the listed name, then by the English name (JustWatch lists some anime under the Japanese one).
    private func match(_ item: Listed, now: Bool = false, again: Bool = false, _ store: AppStore) async throws -> Post? {
        if let known = pooled(item) { return known }
        if let post = try await find(item.title, year: item.year, series: item.series, imdb: item.imdb, now: now, again: again, store) { return post }
        let key = Self.key(item.title, item.year, item.series)
        guard !item.imdb.isEmpty, let url = URL(string: "https://v3-cinemeta.strem.io/meta/\(item.series ? "series" : "movie")/\(item.imdb).json") else { return nil }
        let answer = try? await URLSession.shared.data(for: URLRequest(url: url, timeoutInterval: 10))
        // Stopped halfway: it is not known yet that 30nama lacks the title.
        if Task.isCancelled { cache.found[key] = nil; throw CancellationError() }
        guard let data = answer?.0, let name = (try? JSONDecoder().decode(JSONValue.self, from: data))?["meta"]["name"].text.nilIfEmpty,
              Self.plain(name) != Self.plain(item.title) else { return nil }
        do {
            let post = try await find(name, year: item.year, series: item.series, imdb: item.imdb, now: now, again: again, store)
            if post != nil { cache.found[key] = Found(date: Date(), post: post) }
            return post
        } catch { cache.found[key] = nil; throw error }
    }
    private func match(_ items: [Listed], limit: Int, _ store: AppStore) async throws -> [Post] {
        var posts: [Post] = []
        for item in items where posts.count < limit {
            if let post = try await match(item, store) { posts.append(post) }
        }
        return posts
    }
    private static func listed(_ item: News.Nominee) -> Listed { Listed(title: item.title, year: item.year, series: item.series, imdb: item.imdb) }
    /// A new film counts once viewers rate it well; the bundled ones already passed.
    private func good(_ studio: Catalogue.Shelf, _ posts: [Post]) -> [Post] {
        let new = Set(News.shared.films(studio).map { Self.plain($0.title) })
        return posts.filter { !new.contains(Self.plain($0.bareTitle)) || (Double($0.imdb) ?? 0) >= 6.8 }
    }
    private static func listed(_ studio: Catalogue.Shelf) -> [Listed] {
        (News.shared.films(studio) + (studio.items ?? [])).map { Listed(title: $0.title, year: $0.year, series: false, imdb: $0.imdb) }
    }
    /// A few studios a week, each time with the next part of its best films.
    private var studios: [Catalogue.Shelf] {
        let all = Catalogue.shared.studios
        return all.isEmpty ? [] : (0..<min(studiosPerWeek, all.count)).map { all[(Week.current * studiosPerWeek + $0) % all.count] }
    }
    private func films(_ studio: Catalogue.Shelf, _ store: AppStore) async throws -> [Post] {
        let new = News.shared.films(studio).count, all = Array(Self.listed(studio).dropFirst(new)), size = 24
        let start = Week.current * studiosPerWeek / max(1, Catalogue.shared.studios.count) * size
        let films = Self.listed(studio).prefix(min(new, 12)) + (0..<min(size, all.count)).map { all[(start + $0) % all.count] }
        return good(studio, try await match(Array(films), limit: 34, store))
    }
    private final class ShelfList {
        let date = Date()
        var left: [Listed], ids = Set<String>(), dry = false, parts: [[Post]] = []
        init(_ items: [Listed]) { left = items }
    }
    private var shelves: [String: ShelfList] = [:]
    /// The next part of a service or studio for its own screen, given as soon as anything is found; the screen asks on until it is full.
    func page(_ shelf: Catalogue.Shelf, series: Bool, number: Int, _ store: AppStore) async throws -> (posts: [Post], more: Bool) {
        open(store)
        let key = "\(language):\(shelf.id):\(series)"
        let list: ShelfList
        if let known = shelves[key], Date().timeIntervalSince(known.date) < 21600, number <= known.parts.count { list = known } else {
            if shelf.items != nil { list = ShelfList(Self.listed(shelf)) } else {
                let chart = try await Self.chart(shelf, all: true)
                list = ShelfList(series ? chart.series : chart.movies)
            }
            shelves[key] = list
        }
        if !list.parts.indices.contains(number) {
            let posts = try await nextPart(list, shelf, series: shelf.items == nil && series, store)
            list.parts.append(posts)
            save()
            return (posts, !list.left.isEmpty)
        }
        return (list.parts[number], number + 1 < list.parts.count || !list.left.isEmpty)
    }
    private func nextPart(_ list: ShelfList, _ shelf: Catalogue.Shelf, series: Bool, _ store: AppStore) async throws -> [Post] {
        func give(_ found: [(item: Listed, post: Post?)]) -> [Post] {
            let done = Set(found.map(\.item))
            list.left.removeAll { done.contains($0) }
            let posts = found.compactMap(\.post)
            return (shelf.items == nil ? posts : good(shelf, posts)).filter { list.ids.insert($0.id).inserted }
        }
        for _ in 0..<4 {
            let known = list.left.lazy.compactMap { item in (self.cache.found[Self.key(item.title, item.year, item.series)]?.post ?? self.pooled(item)).map { (item: item, post: Optional($0)) } }
            let ready = give(Array(known.prefix(42)))
            if !ready.isEmpty || list.left.isEmpty { return ready }
            if !list.dry && pool(series: series).next <= poolPages {
                do {
                    async let first: Void = learn(series: series, store)
                    async let second: Void = learn(series: series, store)
                    _ = try await (first, second)
                    list.dry = list.left.filter { pooled($0) != nil }.count < 3
                } catch is CancellationError { throw CancellationError() } catch { list.dry = true }
                try Task.checkCancellation()
                continue
            }
            var found: [(item: Listed, post: Post?)] = [], failure: Error?
            await withTaskGroup(of: (Listed, Result<Post?, Error>).self) { group in
                for item in list.left.prefix(6) {
                    group.addTask { @MainActor in
                        do { return (item, .success(try await self.match(item, now: true, store))) } catch { return (item, .failure(error)) }
                    }
                }
                for await (item, result) in group {
                    switch result { case .success(let post): found.append((item, post)); case .failure(let error): failure = error }
                }
            }
            try Task.checkCancellation()
            if found.isEmpty, let failure { throw failure }
            let posts = give(found)
            if !posts.isEmpty { return posts }
        }
        return []
    }
    /// What is known about an award title: its post, or none when 30nama does not have it. `old`: worth asking for again.
    struct Known { var post: Post?; var old = false }
    func known(_ item: News.Nominee, _ store: AppStore) -> Known? {
        open(store)
        return cache.found[Self.key(item.title, item.year, item.series)].map {
            Known(post: $0.post, old: Date().timeIntervalSince($0.date) > ($0.post == nil ? 2 : 30) * day)
        }
    }
    /// Asks 30nama for one award title. The answer is kept on the device.
    func look(_ item: News.Nominee, again: Bool, _ store: AppStore) async throws -> Post? {
        open(store)
        let post = try await match(Self.listed(item), now: !again, again: again, store)
        saveSoon()
        return post
    }
    /// One page of winners or nominees by genre or score, which only 30nama knows.
    func page(_ query: AwardQuery, number: Int, _ store: AppStore) async throws -> (posts: [Post], people: [String: [String]], more: Bool) {
        open(store)
        let all = News.shared.rows(query), size = 6
        let items = Array(all.dropFirst(number * size).prefix(size))
        var found: [Int: Post?] = [:], failed: Error?
        await withTaskGroup(of: (Int, Result<Post?, Error>).self) { group in
            for (index, row) in items.enumerated() {
                group.addTask { @MainActor in
                    do { return (index, .success(try await self.match(Self.listed(row.item), now: true, store))) } catch { return (index, .failure(error)) }
                }
            }
            for await (index, result) in group {
                switch result {
                case .success(let post): found.updateValue(post, forKey: index)
                case .failure(let error): failed = error
                }
            }
        }
        try Task.checkCancellation()
        // One title that 30nama fails on must not hold back the rest.
        if found.isEmpty, let failed { throw failed }
        save()
        var people: [String: [String]] = [:], posts: [Post] = []
        for index in items.indices {
            guard let post = found[index] ?? nil, query.matches(post) else { continue }
            people[post.id, default: []] += items[index].people
            posts.append(post)
        }
        return (posts, people, all.count > (number + 1) * size)
    }

    // MARK: Awards

    /// The Oscars every week, then one more film award and one series award by turns.
    private var awards: [Catalogue.Award] {
        let all = Catalogue.shared.mainAwards
        return all.filter { $0.id == "oscar-picture" } + ["movie", "series"].compactMap { kind in
            let list = all.filter { $0.kind == kind && $0.id != "oscar-picture" }
            return list.isEmpty ? nil : list[Week.current % list.count]
        }
    }
    private func winners(_ award: Catalogue.Award, _ store: AppStore) async throws -> [Post] {
        let all = News.shared.titles(AwardQuery(award: award.id, winners: true)), size = 24, start = Week.current * size
        return try await match((0..<min(size, all.count)).map { Self.listed(all[(start + $0) % all.count]) }, limit: size, store)
    }

    // MARK: Themes

    private func themePool(_ store: AppStore) -> [Catalogue.Theme] {
        let all = Catalogue.shared.themes
        guard !all.isEmpty else { return [] }
        let start = Week.current * themesPerWeek
        return (0..<min(all.count, themesPerWeek + 4)).map { all[(start + $0) % all.count] }.filter { !($0.genre ?? []).contains { store.genreHidden($0) } }.filter { theme in
            guard let allowed else { return true }
            func ok(_ value: String?, _ list: Set<String>) -> Bool { value == nil || list.isEmpty || list.contains(value ?? "") }
            return (theme.genre ?? []).allSatisfy { ok($0, allowed.genres) } && ok(theme.lang, allowed.languages) && ok(theme.channel, allowed.channels)
        }
    }
    private func themeKey(_ theme: Catalogue.Theme) -> String { "theme:\(theme.id)" }
    private func themeCount(_ store: AppStore) -> Int { themePool(store).filter { (cache.lists[themeKey($0)]?.posts.count ?? 0) >= 6 }.count }
    private func run(_ theme: Catalogue.Theme, _ store: AppStore) async throws -> [Post] {
        // Each time a theme returns it shows the next page of titles.
        let number = 1 + Week.current * themesPerWeek / max(1, Catalogue.shared.themes.count) % 3
        if let slug = theme.slug {
            return try await store.request("archive", ["slugs": slug, "streamonly": "true", "orderby": "favorite", "order": "desc", "page": String(number)], background: true)
                .posts.filter { !$0.comingSoon && $0.poster != nil }
        }
        let query = TitleQuery(kind: theme.type, genres: theme.genre ?? [], language: theme.lang ?? "", channel: theme.channel ?? "",
                               from: theme.min ?? 0, to: theme.max ?? 0, score: theme.score ?? 0)
        guard theme.gems == true else { return try await twoPages(query, store, number) }
        // Rated highly by few people: found past the most saved titles.
        var posts: [Post] = []
        for offset in 0..<3 { posts += try await query.run(store, page: 4 + number * 3 + offset, background: true) }
        return posts.filter { (2000...90000).contains($0.votes ?? 0) }.sorted { $0.quality > $1.quality }
    }

    // MARK: Taste

    /// The account's favorites on 30nama. Another profile's are in its taste.
    func favorites(_ store: AppStore) -> [Post] { store.onDeviceOnly ? [] : cache.lists["favorites:\(store.session?.scope ?? "")"]?.posts ?? [] }
    /// The account's watchlist on 30nama, also what was saved on its site or before this app.
    func saved(_ store: AppStore) -> [Post] { store.onDeviceOnly ? [] : cache.lists["watchlist:\(store.session?.scope ?? "")"]?.posts ?? [] }
    /// Not loved or saved any more, so the list from this morning must not say so.
    func forget(_ id: String, from list: String = "favorites", _ store: AppStore) {
        let key = "\(list):\(store.session?.scope ?? "")"
        guard !store.onDeviceOnly, cache.lists[key]?.posts.contains(where: { $0.id == id }) == true else { return }
        cache.lists[key]?.posts.removeAll { $0.id == id }
        save()
    }
    private func profile(_ store: AppStore) -> TasteProfile { TasteProfile(store: store, favorites: favorites(store)) }
    private func pickQueries(_ store: AppStore) -> [(key: String, query: TitleQuery)] {
        let profile = profile(store)
        guard profile.ready else { return [] }
        let kinds = ["movie", "series"] + ((profile.kinds["anime"] ?? 0) > 0.15 ? ["anime"] : [])
        return profile.topGenres(3, hidden: store.genreHidden).flatMap { genre in
            kinds.map { ("pick:\($0):\(genre)", TitleQuery(kind: $0, genres: [genre], score: 7)) }
        }
    }
    private func anchors(_ store: AppStore) -> [(post: Post, liked: Bool)] {
        let list = Array(profile(store).anchors.prefix(8))
        guard list.count > 1 else { return list }
        // The newest title you liked, and one of the seven before it by turns.
        return [list[0], list[1 + Week.current % (list.count - 1)]]
    }
    /// What people who watch this title also watch, from JustWatch's public list. Only the title is sent.
    private static func alike(_ post: Post) async throws -> [Listed] {
        let name = post.bareTitle, year = Int(post.year.prefix(4)) ?? 0
        guard !name.isEmpty, let url = URL(string: "https://apis.justwatch.com/graphql") else { return [] }
        let more = "similarTitlesV2(country:US,first:40){edges{node{...x}}}"
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: [
            "query": "query($q:String!,$t:[ObjectType!]){popularTitles(country:US,filter:{searchQuery:$q,objectTypes:$t},first:5){edges{node{...x ...on Movie{\(more)} ...on Show{\(more)}}}}} fragment x on MovieOrShow{objectType content(country:US,language:en){title originalReleaseYear externalIds{imdbId} scoring{imdbVotes}}}",
            "variables": ["q": name, "t": [post.isSeries ? "SHOW" : "MOVIE"]] as [String: Any]])
        let (data, response) = try await URLSession.shared.data(for: request)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        let found = try JSONDecoder().decode(JSONValue.self, from: data)["data"]["popularTitles"]["edges"].array.map { $0["node"] }
        func number(_ node: JSONValue) -> String { node["content"]["externalIds"]["imdbId"].text }
        let match = found.first { post.imdbID != nil && number($0) == post.imdbID } ?? found.first {
            let known = $0["content"]["originalReleaseYear"].int
            return (post.imdbID == nil || number($0).isEmpty) && plain($0["content"]["title"].text) == plain(name) && (year == 0 || known == 0 || abs(known - year) < 2)
        }
        let thisYear = Calendar(identifier: .gregorian).component(.year, from: Date())
        return (match?["similarTitlesV2"]["edges"].array ?? []).map { $0["node"] }
            .filter { !$0["content"]["title"].text.isEmpty && $0["content"]["originalReleaseYear"].int <= thisYear && $0["content"]["scoring"]["imdbVotes"].double >= 3000 }
            .map { Listed(title: $0["content"]["title"].text, year: $0["content"]["originalReleaseYear"].int, series: $0["objectType"].text == "SHOW", imdb: number($0)) }
    }
    private func similar(_ post: Post, _ store: AppStore) async throws -> [Post] {
        var posts = try await match(Array(((try? await Self.alike(post)) ?? []).prefix(30)), limit: 16, store)
        if posts.count < 10 { posts += try await sameGenres(post, store) }
        return posts.filter { $0.id != post.id }
    }
    /// The same for a title's own page: looked up six at a time, and the ones that suit your taste come first.
    func moreLike(_ post: Post, _ store: AppStore) async -> [Post] {
        open(store)
        var items = Array(((try? await Self.alike(post)) ?? []).prefix(26)), posts: [Post] = []
        while !items.isEmpty && posts.count < 18 && !Task.isCancelled {
            let part = Array(items.prefix(6))
            items.removeFirst(part.count)
            posts += await withTaskGroup(of: (Int, Post?).self) { group in
                for (index, item) in part.enumerated() { group.addTask { @MainActor in (index, (try? await self.match(item, now: true, store)) ?? nil) } }
                var found: [(Int, Post)] = []
                for await (index, post) in group { if let post { found.append((index, post)) } }
                return found.sorted { $0.0 < $1.0 }.map(\.1)
            }
        }
        if posts.count < 6 { posts += (try? await sameGenres(post, store)) ?? [] }
        save()
        let taste = profile(store)
        var ids: Set<String> = [post.id]
        let fitting = posts.filter { ids.insert($0.id).inserted && !store.unwanted($0) && !store.isWatched($0.id) }
        return fitting.enumerated().map { ($1, taste.fit($1.genreSlugs ?? []) + 0.1 * ($1.quality - 7) - 0.06 * Double($0)) }
            .sorted { $0.1 > $1.1 }.prefix(14).map(\.0)
    }
    /// Titles by the same genres, for when JustWatch knows too few.
    private func sameGenres(_ post: Post, _ store: AppStore) async throws -> [Post] {
        let genres = post.genreSlugs ?? []
        var result: [Post] = []
        for count in [2, 1] where result.count < 12 {
            guard genres.count >= count else { continue }
            // The less common genres describe a title best, so drama goes last.
            let main = Array((genres.filter { $0 != "drama" } + genres.filter { $0 == "drama" }).prefix(count))
            let more = try await page(TitleQuery(kind: post.kind, genres: main, score: 6.5), store, 1)
            let known = Set(result.map(\.id))
            result += more.filter { $0.id != post.id && !known.contains($0.id) }
        }
        func likeness(_ other: Post) -> Double {
            let mine = Set(genres), theirs = Set(other.genreSlugs ?? [])
            let shared = Double(mine.intersection(theirs).count) / Double(max(1, mine.union(theirs).count))
            let years = abs((Double(post.year.prefix(4)) ?? 0) - (Double(other.year.prefix(4)) ?? 0))
            return 2 * shared + 0.12 * other.quality - min(years, 40) / 100
        }
        return result.sorted { likeness($0) > likeness($1) }
    }

    // MARK: The two-hour change

    /// The next part of a list every two hours, best first. Once all parts were shown they are mixed anew.
    private static func turn(_ posts: [Post], _ size: Int) -> [Post] {
        let slot = Week.slot
        func mixed(_ seed: Int) -> [Post] { posts.map { ($0, Week.random($0.id, seed)) }.sorted { $0.1 > $1.1 }.map(\.0) }
        guard posts.count > size else { return mixed(slot) } // too short to split: another order
        let parts = (posts.count + size - 1) / size, mix = mixed(slot / parts), start = slot % parts * size
        let chosen = Set((0..<size).map { mix[(start + $0) % mix.count].id })
        return posts.filter { chosen.contains($0.id) }
    }
    private func shown(_ key: String, _ store: AppStore) -> [Post] { (cache.lists[key]?.posts ?? []).filter { store.hidden($0) == nil } }
    /// Everything known, ranked by your taste.
    private func ranked(_ profile: TasteProfile, _ store: AppStore) -> [Post] {
        guard profile.ready else { return [] }
        let queried = pickQueries(store).flatMap { shown($0.key, store) }
        let others = cache.lists.keys.filter { !$0.hasPrefix("favorites:") && !$0.hasPrefix("watchlist:") && !$0.hasPrefix("pick:") }.sorted().flatMap { shown($0, store) } + home["suggested"].posts
        let near = Set(anchors(store).flatMap { shown("because:\($0.post.id)", store) }.map(\.id)) // close to what you just liked
        var unique = Set<String>()
        let ranked = (queried + others).filter { unique.insert($0.id).inserted && !profile.seen.contains($0.id) && store.hidden($0) == nil && !$0.comingSoon }
            .map { ($0, profile.score($0, week: Week.current) + (near.contains($0.id) ? 0.25 : 0)) }.sorted { $0.1 > $1.1 }.map(\.0)
        // Keep a mix: no more than two thirds from one kind.
        var counts: [String: Int] = [:]
        return Array(ranked.filter { counts[$0.kind, default: 0] += 1; return counts[$0.kind, default: 0] <= picksPerRow * 8 / 3 }.prefix(picksPerRow * 4))
    }

    // MARK: Carousel

    /// One well-reviewed title per slide. It stays for two hours and is swapped early only if you watched or hid it.
    private func chooseHeroes(_ profile: TasteProfile, _ picks: [Post], _ store: AppStore) {
        let slot = Week.slot
        if cache.slot != slot { cache.lastHeroes = Array(cache.heroes.values); cache.heroes = [:]; cache.slot = slot }
        func ready<T>(_ list: [T], _ key: (T) -> String) -> T? {
            list.indices.lazy.map { list[(slot + $0) % list.count] }.first { self.shown(key($0), store).count >= 5 }
        }
        var slides: [(id: String, posts: [Post], en: String, fa: String)] = [("picks", Array(picks.prefix(24)), "Picked for You", "پیشنهاد ویژه شما")]
        let series = slot % 2 == 1
        slides.append(series ? ("imdb", shown("imdb:series", store), "Top Rated Series on IMDb", "برترین سریال‌های IMDb")
                             : ("imdb", shown("imdb:movie", store), "Top Rated Movies on IMDb", "برترین فیلم‌های IMDb"))
        if let service = ready(Catalogue.shared.services, { "service:\($0.id)" }) {
            slides.append(("service", shown("service:\(service.id)", store), "Top on \(service.en)", "برترین‌های \(service.fa)"))
        }
        let oscars = awards.first.flatMap { series && !shown("award:\($0.id)", store).isEmpty ? $0 : nil }
        if let award = oscars ?? ready(awards, { "award:\($0.id)" }) {
            slides.append(("award", shown("award:\(award.id)", store), award.en + " Winners", "برندگان " + award.fa))
        }
        slides += [
            ("month:movie", shown("month:\(Self.month):movie", store), "Popular Movie This Month", "فیلم محبوب این ماه"),
            ("month:series", shown("month:\(Self.month):series", store), "Popular Series This Month", "سریال محبوب این ماه"),
            ("year:movie", shown("year:movie", store), "Popular Movie This Year", "فیلم محبوب امسال"),
            ("year:series", shown("year:series", store), "Popular Series This Year", "سریال محبوب امسال"),
            ("trending", shown("trending", store), "Trending This Week", "پرطرفدار این هفته")]
        var taken = Set<String>(), result: [HeroSlide] = []
        for slide in slides {
            let posts = slide.posts.filter { !profile.seen.contains($0.id) && !taken.contains($0.id) }
            var chosen = posts.first { $0.id == cache.heroes[slide.id] }
            if chosen == nil {
                let new = posts.filter { !cache.lastHeroes.contains($0.id) && $0.cover != nil }
                let best = (new.isEmpty ? posts : new).sorted { $0.acclaim > $1.acclaim }.prefix(12)
                chosen = best.max { Week.random($0.id, slot) < Week.random($1.id, slot) }
                if let chosen { cache.heroes[slide.id] = chosen.id }
            }
            guard let chosen else { continue }
            taken.insert(chosen.id)
            result.append(HeroSlide(id: slide.id, label: LocalizedTitle(english: slide.en, persian: slide.fa), post: chosen))
        }
        heroes = result
    }

    // MARK: Rows

    private func rebuild(_ store: AppStore) {
        let profile = profile(store), picks = ranked(profile, store)
        builtSlot = Week.slot
        chooseHeroes(profile, picks, store)
        func list(_ key: String) -> [Post] { shown(key, store) }
        func fromHome(_ key: String) -> [Post] { home[key].posts.filter { store.hidden($0) == nil } }
        var result: [DiscoverRow] = [], used = Set<String>()
        func add(_ id: String, _ en: String, _ fa: String, _ posts: [Post], minimum: Int = 5, avoidRepeats: Bool = false, fixed: Bool = false, more: Route? = nil) {
            var unique = Set<String>()
            var posts = posts.filter { unique.insert($0.id).inserted }
            if avoidRepeats {
                let new = posts.filter { !used.contains($0.id) }
                if new.count >= 8 { posts = new }
            }
            guard posts.count >= minimum else { return }
            posts = Array((fixed ? posts : Self.turn(posts, picksPerRow)).prefix(picksPerRow))
            used.formUnion(posts.map(\.id))
            result.append(DiscoverRow(id: id, title: LocalizedTitle(english: en, persian: fa), posts: posts, more: more))
        }

        if profile.ready {
            add("picks", "Picked for You", "پیشنهاد ویژه شما", picks)
        } else {
            add("suggested", "Popular on 30nama", "محبوب در ۳۰نما", fromHome("suggested"), minimum: 1)
        }
        let because = anchors(store).map { anchor in
            (anchor, list("because:\(anchor.post.id)").filter { !profile.seen.contains($0.id) })
        }
        func addBecause(_ index: Int) {
            guard because.indices.contains(index) else { return }
            let (anchor, posts) = because[index]
            let fa = anchor.post.title.persian.nilIfEmpty ?? anchor.post.bareTitle
            add("because:\(anchor.post.id)", (anchor.liked ? "Because You Liked " : "Because You Watched ") + anchor.post.bareTitle,
                anchor.liked ? "چون «\(fa)» را دوست داشتید" : "چون «\(fa)» را دیدید", posts, avoidRepeats: true)
        }
        // This week's themes; the order changes daily and leans toward your taste.
        let themes = themePool(store).filter { list(themeKey($0)).count >= 6 }.prefix(themesPerWeek)
            .map { ($0, profile.fit($0.genre ?? []) + 0.6 * Week.random($0.id, Week.day)) }.sorted { $0.1 > $1.1 }.map(\.0)
        func addTheme(_ index: Int) {
            guard themes.indices.contains(index) else { return }
            add(themeKey(themes[index]), themes[index].en, themes[index].fa, list(themeKey(themes[index])), avoidRepeats: true)
        }
        func addAward(_ index: Int) {
            guard awards.indices.contains(index) else { return }
            let award = awards[index]
            add("award:\(award.id)", award.en + " Winners", "برندگان " + award.fa, list("award:\(award.id)"), minimum: 4, more: .award(AwardQuery(award: award.id, winners: true)))
        }

        func addStudio(_ index: Int) {
            guard studios.indices.contains(index) else { return }
            let studio = studios[index]
            add("studio:\(studio.id)", "Best of \(studio.en)", "بهترین‌های \(studio.fa)", list("studio:\(studio.id)"), more: .shelf(studio))
        }

        add("trending", "Trending This Week", "پرطرفدارهای این هفته", list("trending"), minimum: 4)
        add("month:movie", "Top Movies This Month", "برترین فیلم‌های این ماه", list("month:\(Self.month):movie"))
        add("month:series", "Top Series This Month", "برترین سریال‌های این ماه", list("month:\(Self.month):series"))
        add("again", "Watch Again", "تماشای دوباره", store.watchAgain.filter { store.hidden($0) == nil }, minimum: 1, fixed: true, more: .watched)
        addAward(0)
        let year = News.shared.yearOfDay
        add("nominees:\(year)", "Award Nominees of \(year)", "نامزدهای جوایز \(year)", list("nominees:\(year)"), more: .award(AwardQuery(year: year)))
        var onService = Set<String>()
        for service in Catalogue.shared.services {
            var posts = list("service:\(service.id)")
            let new = posts.filter { !onService.contains($0.id) } // the same film is often on several services
            if new.count >= 8 { posts = new }
            onService.formUnion(posts.map(\.id))
            add("service:\(service.id)", "Top on \(service.en)", "برترین‌های \(service.fa)", posts, more: .shelf(service))
        }
        addBecause(0)
        add("new_releases", "New Releases", "تازه‌ها", fromHome("new_releases"), minimum: 1)
        addTheme(0)
        addStudio(0)
        addAward(1)
        add("top_10", "Top 10 on 30nama", "۱۰ برتر ۳۰نما", Array(fromHome("top_10").prefix(10)), minimum: 1, fixed: true)
        addTheme(1)
        add("imdb:movie", "Top Rated Movies on IMDb", "برترین فیلم‌های IMDb", list("imdb:movie"))
        addStudio(1)
        addBecause(1)
        addTheme(2)
        add("imdb:series", "Top Rated Series on IMDb", "برترین سریال‌های IMDb", list("imdb:series"))
        addTheme(3)
        addStudio(2)
        addAward(2)
        addTheme(4)
        add("year:movie", "Best Movies of the Year", "بهترین فیلم‌های سال", list("year:movie"))
        addStudio(3)
        addTheme(5)
        add("year:series", "Best Series of the Year", "بهترین سریال‌های سال", list("year:series"))
        rows = result
    }
}
