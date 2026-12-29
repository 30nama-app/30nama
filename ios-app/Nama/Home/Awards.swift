import SwiftUI

/// What an awards page shows: one award, one year, or all of them, with the Advanced Search filters on top.
struct AwardQuery: Hashable {
    /// Empty for all main awards.
    var award = ""
    /// 0 for every year.
    var year = 0
    var winners = false
    var type = "", genre = "", score = 0.0, decade = 0

    func matches(_ post: Post) -> Bool {
        (type.isEmpty || (type == "movie" ? !post.isSeries : type == "series" ? post.isSeries : post.kind == type))
            && (genre.isEmpty || (post.genreSlugs ?? []).contains(genre)) && (Double(post.imdb) ?? 0) >= score
    }
}

/// Keeps awards and studio films current. The bundled lists go up to `known`; later winners and nominees come from
/// Wikipedia's award tables and new studio films from Wikidata, a few at a time in the background. No account detail is sent.
@MainActor
final class News {
    static let shared = News()
    struct Nominee { var title: String, year: Int, series: Bool, imdb: String, honored: Int, won: Bool, person: String? = nil, count = 1 }
    typealias Item = Catalogue.Award.Item
    typealias Film = Catalogue.Shelf.Film
    private struct Block<T: Codable>: Codable { var date: Date; var items: [T] }
    private struct Saved: Codable { var awards: [String: Block<Item>] = [:]; var studios: [String: Block<Film>] = [:] }

    nonisolated private static let known = 2025
    private var saved: Saved
    private var merged: [String: [Item]] = [:]
    private var url: URL { URL.cachesDirectory.appending(path: "award-news.json") }
    private init() {
        saved = (try? JSONDecoder().decode(Saved.self, from: Data(contentsOf: URL.cachesDirectory.appending(path: "award-news.json")))) ?? Saved()
    }

    // MARK: Reading the lists

    /// Bundled entries plus what was read later, newest year first, winners first.
    private func entries(_ award: Catalogue.Award) -> [Item] {
        if let list = merged[award.id] { return list }
        var list = award.items
        if let new = saved.awards[award.id]?.items, !new.isEmpty {
            func key(_ item: Item) -> String { "\(item.honored)" + Discover.plain(item.title) + Discover.plain(item.person ?? "") }
            var at: [String: Int] = [:]
            for (index, item) in list.enumerated() where item.honored >= Self.known - 1 { at[key(item)] = index }
            for item in new {
                if let index = at[key(item)] { if item.won { list[index].won = true } }
                else {
                    at[key(item)] = list.count
                    list.append(Item(title: item.title, year: award.series ? 0 : item.honored, imdb: "", honored: item.honored, won: item.won, person: item.person))
                }
            }
            list = list.enumerated().sorted { a, b in
                a.element.honored != b.element.honored ? a.element.honored > b.element.honored
                    : a.element.won != b.element.won ? a.element.won : a.offset < b.offset
            }.map(\.element)
        }
        merged[award.id] = list
        return list
    }
    private func nominee(_ item: Item, _ award: Catalogue.Award) -> Nominee {
        Nominee(title: item.title, year: item.year, series: award.series, imdb: item.imdb, honored: item.honored, won: item.won, person: item.person)
    }
    /// Everything nominated in one year (0 for all years), winners first; each title once.
    func nominees(_ year: Int) -> [Nominee] {
        var at: [String: Int] = [:], list: [Nominee] = []
        for award in Catalogue.shared.mainAwards {
            for item in entries(award) where year == 0 || item.honored == year {
                let key = Discover.plain(item.title) + (award.series ? "|s" : "") + (year == 0 && !award.series ? "|\(item.year / 3)" : "")
                if let index = at[key] {
                    list[index].won = list[index].won || item.won
                    list[index].count += 1
                    if list[index].imdb.isEmpty { list[index].imdb = item.imdb }
                } else { at[key] = list.count; list.append(nominee(item, award)) }
            }
        }
        return list.enumerated().sorted { a, b in
            let (x, y) = (a.element, b.element)
            if year == 0 && x.honored != y.honored { return x.honored > y.honored }
            return x.won != y.won ? x.won : x.count != y.count ? x.count > y.count : a.offset < b.offset
        }.map(\.element)
    }
    func titles(_ query: AwardQuery) -> [Nominee] {
        let award = Catalogue.shared.awards.first { $0.id == query.award }
        let list = award.map { award in entries(award).filter { query.year == 0 || $0.honored == query.year }.map { nominee($0, award) } } ?? nominees(query.year)
        return list.filter { item in
            let year = item.year > 0 ? item.year : item.honored
            return (!query.winners || item.won) && (query.type != "movie" || !item.series) && (query.type != "series" || item.series)
                && (query.decade == 0 || (query.decade...query.decade + 9).contains(year))
        }
    }
    /// The years with enough nominees for a row; for one award, every year it has.
    func years(_ id: String = "") -> [Int] {
        var count: [Int: Int] = [:]
        for award in Catalogue.shared.awards where id.isEmpty ? award.hasNominees && award.main : award.id == id {
            for item in entries(award) where !id.isEmpty || !item.won { count[item.honored, default: 0] += 1 }
        }
        return count.filter { !id.isEmpty || $0.key >= 1990 && $0.value >= 8 }.keys.sorted(by: >)
    }
    /// Another year every day, in an order that visits all of them.
    var yearOfDay: Int {
        let years = years()
        guard !years.isEmpty else { return 0 }
        let round = Week.day / years.count
        return years.sorted { Week.random("y\($0)", round) < Week.random("y\($1)", round) }[Week.day % years.count]
    }
    /// Films of a studio newer than the bundled list.
    func films(_ studio: Catalogue.Shelf) -> [Film] { saved.studios[studio.id]?.items ?? [] }

    // MARK: Staying current

    /// At most `limit` old pages are read again each time Home loads.
    func refresh(_ limit: Int, studios: [Catalogue.Shelf]) async {
        func old(_ date: Date?, _ days: Double) -> Bool { date.map { Date().timeIntervalSince($0) > days * 86400 } ?? true }
        var left = limit
        for award in Catalogue.shared.mainAwards where left > 0 && old(saved.awards[award.id]?.date, 7) {
            left -= 1
            guard !Task.isCancelled else { return }
            await update(award)
        }
        for studio in studios where left > 0 && old(saved.studios[studio.id]?.date, 14) {
            left -= 1
            guard !Task.isCancelled else { return }
            guard let films = try? await Self.read(studio) else { continue }
            saved.studios[studio.id] = Block(date: Date(), items: films); save()
        }
    }
    private func update(_ award: Catalogue.Award) async {
        guard let items = try? await Self.read(award) else { return }
        saved.awards[award.id] = Block(date: Date(), items: items); merged = [:]; save()
    }
    /// Reads the later winners of an award that was just opened, for the next time.
    func opened(_ id: String) {
        guard let award = Catalogue.shared.awards.first(where: { $0.id == id }), !award.main,
              saved.awards[id].map({ Date().timeIntervalSince($0.date) > 7 * 86400 }) ?? true else { return }
        Task { await update(award) }
    }
    private func save() { if let data = try? JSONEncoder().encode(saved) { try? data.write(to: url, options: .atomic) } }

    nonisolated private static func json(_ base: String, _ query: [String: String]) async throws -> JSONValue {
        guard var parts = URLComponents(string: base) else { throw URLError(.badURL) }
        parts.queryItems = query.map { URLQueryItem(name: $0.key, value: $0.value) }
        // A plus sign would be read as a space.
        parts.percentEncodedQuery = parts.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        guard let url = parts.url else { throw URLError(.badURL) }
        let (data, response) = try await URLSession.shared.data(for: URLRequest(url: url, timeoutInterval: 30))
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        return try JSONDecoder().decode(JSONValue.self, from: data)
    }
    nonisolated private static func wiki(_ page: String) async throws -> String {
        try await json("https://en.wikipedia.org/w/api.php", ["action": "parse", "prop": "text", "redirects": "1", "format": "json", "formatversion": "2", "page": page])["parse"]["text"].text
    }
    nonisolated private static func read(_ award: Catalogue.Award) async throws -> [Item] {
        let year = Calendar(identifier: .gregorian).component(.year, from: Date())
        var page = try await wiki(award.page)
        if award.id == "venice-director", let old = page.range(of: "id=\"Defunct") { page = String(page[..<old.lowerBound]) } // older prizes of the same name
        var items = AwardTables.rows(page, people: award.personal).filter { $0.honored >= known }
        if !award.hasNominees || award.id == "cannes" { for index in items.indices { items[index].won = true } } // a page of winners only
        if award.id == "cannes", let page = try? await wiki("\(year) Cannes Film Festival") {
            items += AwardTables.rows(AwardTables.competition(page), year: year).map { var item = $0; item.won = false; return item }
        }
        return items
    }
    nonisolated private static func read(_ studio: Catalogue.Shelf) async throws -> [Film] {
        let codes = (studio.codes ?? []).map { "wd:" + $0 }.joined(separator: " ")
        guard !codes.isEmpty else { return [] }
        let made = studio.id == "a24" ? "wdt:P272|wdt:P750" : "wdt:P272"
        let query = "SELECT ?i ?t (MIN(YEAR(?d)) AS ?y) WHERE{VALUES ?c{\(codes)} ?f \(made) ?c; wdt:P345 ?i; wdt:P577 ?d. FILTER(?d>=\"\(known + 1)-01-01T00:00:00Z\"^^xsd:dateTime && ?d<=NOW()) ?f rdfs:label ?t FILTER(lang(?t)=\"en\")} GROUP BY ?i ?t LIMIT 60"
        let have = Set((studio.items ?? []).map(\.imdb))
        return try await json("https://query.wikidata.org/sparql", ["format": "json", "query": query])["results"]["bindings"].array
            .map { Film(title: $0["t"]["value"].text, year: $0["y"]["value"].int, imdb: $0["i"]["value"].text) }.filter { !have.contains($0.imdb) }
    }
}

/// Reads titles, years and winners out of Wikipedia's award tables.
enum AwardTables {
    /// `year` is given for a festival's own page, which lists titles without years.
    /// With `people`, the first cell of a row names the person, also for the rows it spans.
    static func rows(_ html: String, year: Int? = nil, people: Bool = false) -> [Catalogue.Award.Item] {
        var result: [Catalogue.Award.Item] = []
        for table in year == nil ? tables(html) : [html] {
            var current = year ?? 0, person: String?, span = 0
            if people, table.range(of: #"<th[\s\S]*?</th>"#, options: .regularExpression).map({ plain(String(table[$0])).lowercased().hasPrefix("year") }) != true { continue } // tables of records
            let text = year == nil ? table : table.replacingOccurrences(of: "<li", with: "<tr")
            for row in text.components(separatedBy: "<tr").dropFirst() {
                let start = [row.range(of: "<i>"), row.range(of: "<i ")].compactMap { $0?.lowerBound }.min()
                let end = start.flatMap { row.range(of: "</i>", range: $0..<row.endIndex)?.upperBound }
                let before = start != nil && end != nil ? String(row[..<start!]) : row
                if year == nil, let match = plain("<" + before).range(of: #"\b(19|20)\d\d\b"#, options: .regularExpression) {
                    current = Int(plain("<" + before)[match]) ?? current
                }
                if people {
                    var cells = Array(before.components(separatedBy: "<td").dropFirst())
                    if start != nil && end != nil { cells = cells.dropLast() }
                    cells.removeAll { plain("<td" + $0).range(of: "^(19|20)[0-9][0-9]", options: .regularExpression) != nil }
                    if span > 0 { span -= 1 }
                    else if let first = cells.first {
                        person = plain("<td" + first).trimmingCharacters(in: CharacterSet(charactersIn: " ‡†*§#^"))
                        let tag = first.prefix { $0 != ">" }
                        span = (tag.range(of: #"rowspan="?\d+"#, options: .regularExpression).flatMap { Int(tag[$0].filter(\.isNumber)) } ?? 1) - 1
                    }
                }
                guard let start, let end, current > 0 else { continue }
                let cell = String(row[start..<end]), title = plain(cell)
                guard !title.isEmpty else { continue }
                // Winners have a coloured background or bold text.
                let coloured = before.range(of: #"background(-color)?:\s*#?(FAEB86|B0C4DE|EEDD82)"#, options: [.regularExpression, .caseInsensitive]) != nil
                let open = before.range(of: "<b>", options: .backwards)?.lowerBound, closed = before.range(of: "</b>", options: .backwards)?.lowerBound
                let bold = open.map { open in closed.map { open > $0 } ?? true } ?? false
                result.append(.init(title: title, year: 0, imdb: "", honored: current, won: coloured || bold || cell.contains("<b>"), person: person))
            }
        }
        return result
    }
    /// The longest "Competition" part of a festival page.
    static func competition(_ html: String) -> String {
        var best = "", most = 0
        let marked = html.replacingOccurrences(of: #"<h[2345](?=[ >])"#, with: "\u{1}", options: .regularExpression)
        for part in marked.components(separatedBy: "\u{1}").dropFirst() {
            let count = part.components(separatedBy: "<i").count
            let heading = plain("<" + (part.range(of: "</h").map { String(part[..<$0.lowerBound]) } ?? ""))
            if count > most, heading.range(of: "^(main |in |feature film |official )*competition", options: [.regularExpression, .caseInsensitive]) != nil {
                most = count; best = part
            }
        }
        return best
    }
    private static func tables(_ html: String) -> [String] {
        var result: [String] = [], from = html.startIndex
        while let open = html.range(of: "<table", range: from..<html.endIndex) {
            guard let tag = html.range(of: ">", range: open.upperBound..<html.endIndex) else { break }
            guard html[open.upperBound..<tag.lowerBound].contains("wikitable") else { from = tag.upperBound; continue }
            guard let close = html.range(of: "</table>", range: tag.upperBound..<html.endIndex) else { break }
            result.append(String(html[open.lowerBound..<close.upperBound]))
            from = close.upperBound
        }
        return result
    }
    static func plain(_ html: String) -> String {
        var text = html.replacingOccurrences(of: #"<sup[\s\S]*?</sup>"#, with: "", options: .regularExpression)
            .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        while let match = text.range(of: "&#x?[0-9a-fA-F]+;", options: .regularExpression) {
            let code = text[match].dropFirst(2).dropLast(), hex = code.first == "x"
            let scalar = UInt32(hex ? code.dropFirst() : code, radix: hex ? 16 : 10).flatMap(Unicode.Scalar.init)
            text.replaceSubrange(match, with: scalar.map { String(Character($0)) } ?? "")
        }
        for (name, value) in [("&nbsp;", " "), ("&quot;", "\""), ("&lt;", "<"), ("&gt;", ">"), ("&amp;", "&")] { text = text.replacingOccurrences(of: name, with: value) }
        return text.components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " ")
    }
}

/// Winners and nominees of one ceremony (its best films or series first, the other categories to choose from), one year, or an Advanced Search.
struct AwardView: View {
    @EnvironmentObject private var store: AppStore
    @State var query: AwardQuery
    @State private var posts: [Post] = []
    /// Who was honored, by title.
    @State private var people: [String: [String]] = [:]
    @State private var page = 0
    @State private var more = true
    @State private var loading = false
    @State private var error: String?
    @State private var shown: AwardQuery?
    private var award: Catalogue.Award? { Catalogue.shared.awards.first { $0.id == query.award } }
    private var ceremony: Catalogue.Ceremony? { Catalogue.shared.ceremonies.first { $0.id == award?.ceremony } }
    private var name: String {
        ceremony.map { store.fa ? $0.fa : $0.en } ?? store.tr("Main Awards", "جوایز اصلی")
    }
    private func choose(_ award: Catalogue.Award) {
        // The year stays when the other category has it too.
        if !News.shared.years(award.id).contains(query.year) { query.year = 0 }
        query.award = award.id
    }
    private var categories: some View {
        ScrollViewReader { reader in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(ceremony.map { Catalogue.shared.awards($0.id) } ?? []) { item in
                        let on = item.id == query.award
                        Button { choose(item) } label: {
                            Text(store.fa ? item.catFa : item.cat).font(.subheadline.weight(.medium)).padding(.horizontal, 14).padding(.vertical, 8)
                                .foregroundStyle(on ? .white : .primary)
                                .background(on ? AnyShapeStyle(Theme.red) : AnyShapeStyle(.quaternary), in: Capsule())
                        }.buttonStyle(.plain).id(item.id).accessibilityAddTraits(on ? .isSelected : [])
                    }
                }.padding(.horizontal, 16)
            }
            .onAppear { reader.scrollTo(query.award, anchor: .center) }
            .onChange(of: query.award) { _, id in withAnimation { reader.scrollTo(id, anchor: .center) } }
        }
    }
    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                if award != nil { categories }
                if award?.hasNominees != false {
                    Picker(store.tr("Show", "نمایش"), selection: $query.winners) {
                        Text(store.tr("Winners", "برندگان")).tag(true)
                        Text(store.tr("Nominees", "نامزدها")).tag(false)
                    }.pickerStyle(.segmented).padding(.horizontal, 16)
                }
                PosterGrid(posts: posts, notes: people)
                if loading { ProgressView().padding() }
                else if let error { RetryView(message: error) { Task { await load() } } }
                else if more && page > 0 {
                    Button(store.tr("Load More", "نمایش بیشتر")) { Task { await load() } }.buttonStyle(.bordered)
                } else if posts.isEmpty && page > 0 { EmptyViewMessage(text: store.tr("No titles", "عنوانی یافت نشد")) }
            }.padding(.vertical)
        }
        .background(Theme.background)
        .navigationTitle(query.year > 0 ? "\(name) \(String(query.year))" : name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Picker(store.tr("Year", "سال"), selection: $query.year) {
                        Text(store.tr("All Years", "همه سال‌ها")).tag(0)
                        ForEach(News.shared.years(query.award), id: \.self) { Text(String($0)).tag($0) }
                    }
                } label: { Label(store.tr("Year", "سال"), systemImage: "calendar") }
            }
        }
        .task(id: query) {
            // Also runs on coming back from a title, when the list is already there.
            if shown != query { posts = []; people = [:]; page = 0; more = true }
            News.shared.opened(query.award)
            if page == 0 { await load() }
        }
    }
    private func load() async {
        let wanted = query
        shown = wanted; loading = true; error = nil
        let before = posts.count
        do {
            // Filters can empty a page, so go on until there is something to see.
            for _ in 0..<8 where more && posts.count - before < 18 {
                let result = try await Discover.shared.page(wanted, number: page, store)
                guard wanted == query, !Task.isCancelled else { return }
                var seen = Set(posts.map(\.id))
                posts += result.posts.filter { seen.insert($0.id).inserted }
                people.merge(result.people) { $0 + $1 }
                page += 1; more = result.more
            }
        } catch is CancellationError {} catch { if wanted == query { self.error = error.localizedDescription } }
        if wanted == query { loading = false }
    }
}
