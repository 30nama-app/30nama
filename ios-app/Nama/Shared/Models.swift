import Foundation

/// Tolerant transport representation. The WebTV result shape varies by endpoint.
enum JSONValue: Codable, Sendable {
    case object([String: JSONValue]), array([JSONValue]), string(String), integer(Int64), unsigned(UInt64), number(Double), bool(Bool), null

    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if c.decodeNil() { self = .null }
        else if let v = try? c.decode([String: JSONValue].self) { self = .object(v) }
        else if let v = try? c.decode([JSONValue].self) { self = .array(v) }
        else if let v = try? c.decode(Bool.self) { self = .bool(v) }
        else if let v = try? c.decode(Int64.self) { self = .integer(v) }
        else if let v = try? c.decode(UInt64.self) { self = .unsigned(v) }
        else if let v = try? c.decode(Double.self) { self = .number(v) }
        else { self = .string(try c.decode(String.self)) }
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        switch self {
        case .object(let v): try c.encode(v)
        case .array(let v): try c.encode(v)
        case .string(let v): try c.encode(v)
        case .integer(let v): try c.encode(v)
        case .unsigned(let v): try c.encode(v)
        case .number(let v): try c.encode(v)
        case .bool(let v): try c.encode(v)
        case .null: try c.encodeNil()
        }
    }

    subscript(_ key: String) -> JSONValue { object[key] ?? .null }
    var object: [String: JSONValue] { if case .object(let v) = self { return v }; return [:] }
    var array: [JSONValue] { if case .array(let v) = self { return v }; return [] }
    var text: String {
        switch self {
        case .string(let s): return s
        case .integer(let n): return String(n)
        case .unsigned(let n): return String(n)
        case .number(let n): return String(n)
        default: return ""
        }
    }
    var double: Double { Double(text) ?? 0 }
    var int: Int { Int(exactly: double.rounded(.towardZero)) ?? 0 }
    var truth: Bool { if case .bool(let v) = self { return v }; return ["1", "true", "yes"].contains(text.lowercased()) }
    var isNull: Bool { if case .null = self { return true }; return false }
    func first(_ keys: String...) -> JSONValue {
        keys.map { self[$0] }.first { !$0.isNull && !$0.text.isEmpty || !$0.object.isEmpty || !$0.array.isEmpty } ?? .null
    }
    var localized: LocalizedTitle {
        LocalizedTitle(english: (self["english"].text.nilIfEmpty ?? text).unescaped, persian: self["local"].text.unescaped)
    }
    var entries: [JSONValue] {
        let v = first("posts", "items", "list")
        return v.isNull ? array : v.array
    }
    var posts: [Post] { entries.compactMap { Post($0["post"].isNull ? $0 : $0["post"]) } }
}

extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
    /// "England&#039;s" as "England's".
    var unescaped: String {
        guard contains("&") else { return self }
        var text = self
        while let match = text.range(of: "&#(x[0-9a-fA-F]+|[0-9]+);", options: .regularExpression) {
            let code = text[match].dropFirst(2).dropLast(), hex = code.first == "x"
            let scalar = UInt32(hex ? code.dropFirst() : code, radix: hex ? 16 : 10).flatMap(Unicode.Scalar.init)
            text.replaceSubrange(match, with: scalar.map { String(Character($0)) } ?? "")
        }
        for (name, value) in [("&nbsp;", " "), ("&quot;", "\""), ("&lt;", "<"), ("&gt;", ">"), ("&amp;", "&")] { text = text.replacingOccurrences(of: name, with: value) }
        return text
    }
    var secureURL: URL? {
        guard let url = URL(string: trimmingCharacters(in: .whitespacesAndNewlines)),
              url.scheme?.lowercased() == "https", url.host != nil, url.user == nil, url.password == nil else { return nil }
        return url
    }
    func matching(_ pattern: String) -> [String]? {
        guard let regex = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive),
              let match = regex.firstMatch(in: self, range: NSRange(startIndex..., in: self)) else { return nil }
        return (0..<match.numberOfRanges).map { Range(match.range(at: $0), in: self).map { String(self[$0]) } ?? "" }
    }
}

struct LocalizedTitle: Codable, Hashable, Sendable {
    var english: String
    var persian: String
    func value(_ fa: Bool) -> String {
        fa ? (persian.nilIfEmpty ?? english) : (english.nilIfEmpty ?? persian)
    }
}
extension LocalizedTitle {
    private enum Part: String, CodingKey { case english, persian }
    /// What was saved before web codes were taken out is cleaned when it is read.
    init(from decoder: Decoder) throws {
        let box = try decoder.container(keyedBy: Part.self)
        self.init(english: try box.decode(String.self, forKey: .english).unescaped, persian: try box.decode(String.self, forKey: .persian).unescaped)
    }
}

struct Post: Identifiable, Codable, Hashable, Sendable {
    let id: String
    let title: LocalizedTitle
    let plot: LocalizedTitle
    let poster: URL?
    let cover: URL?
    let isSeries: Bool
    let freeStream: Bool
    let freeDownload: Bool
    let comingSoon: Bool
    let year: String
    let runtime: String
    let age: String
    let imdb: String
    let rottenTomatoes: String
    let metacritic: String
    let genres: [String]
    let cast: [String]
    // Optional: absent in history and downloads saved by earlier versions.
    let genreSlugs: [String]?
    let votes: Int?
    let likes: Int?
    let networks: [String]?
    let anime: Bool?
    let imdbID: String?

    init?(_ dto: JSONValue) {
        guard let id = dto["id"].text.nilIfEmpty else { return nil }
        self.id = id
        title = dto["title"].localized
        plot = dto["plot"].localized
        let p = dto["image"]["poster"], c = dto["image"]["cover"]
        poster = p["jpg"].first("medium", "large").text.secureURL ?? p["webp"].first("medium", "large").text.secureURL
        let backdrop = c.first("jpg", "webp").text.secureURL
        cover = backdrop?.lastPathComponent.lowercased().contains("none-cover_30nama") == true ? nil : backdrop
        let options = dto["options"], info = dto["info"]
        isSeries = options["is_series"].truth
        freeStream = options["free_stream"].truth
        freeDownload = options["free_download"].truth
        comingSoon = options["coming_soon"].truth
        year = info["year"].text
        runtime = info["time"].first("default").text.nilIfEmpty ?? info["time"].text
        age = info["age"].text
        imdb = dto["score"]["imdb"]["score"].text
        rottenTomatoes = dto["score"]["rottentomatoes"]["score"].text
        metacritic = dto["score"]["metacritic"]["score"].text
        genres = dto["genre"].array.map { $0["name"].text }.filter { !$0.isEmpty }
        cast = dto["cast"].array.map { $0["name"].text }.filter { !$0.isEmpty }
        genreSlugs = dto["genre"].array.map { $0["slug"].text }.filter { !$0.isEmpty }
        votes = dto["score"]["imdb"]["votes"].isNull ? nil : dto["score"]["imdb"]["votes"].int
        likes = dto["list"].isNull ? nil : dto["list"]["watchlist"].int + dto["list"]["favorite"].int
        networks = dto["network"].array.map { $0.text.nilIfEmpty ?? $0["name"].text }.filter { !$0.isEmpty }
        anime = options["title_type"].text == "anime"
        let link = dto["score"]["imdb"]["link"].text
        imdbID = link.range(of: #"tt\d{6,10}"#, options: .regularExpression).map { String(link[$0]) }
    }

    /// Year, length and age rating. The scores are drawn by `ScoreBadges`.
    func facts(fa: Bool) -> String {
        var length = runtime.nilIfEmpty
        if let minutes = Int(runtime) {
            let (h, m) = (minutes / 60, minutes % 60)
            length = [h > 0 ? "\(h)" + (fa ? " ساعت" : "h") : nil, m > 0 ? "\(m)" + (fa ? " دقیقه" : "m") : nil].compactMap { $0 }.joined(separator: " ").nilIfEmpty
        }
        return [year.nilIfEmpty, length, age.nilIfEmpty].compactMap { $0 }.joined(separator: " · ")
    }
}

struct Account: Codable, Sendable {
    var id: String
    var name: String
    var email: String
    var type: String
    var expires: String
    init(_ dto: JSONValue) {
        let user = dto["user"].isNull ? dto : dto["user"]
        id = user.first("user_id", "id").text
        name = user["user_name"].text
        email = user["user_email"].text
        type = user["user_type"].text
        expires = user["user_expire"].text
    }
}

struct SessionRecord: Codable, Sendable {
    var token: String
    var account: Account
    var scope: String
}

struct ProgressRecord: Codable, Sendable, Identifiable {
    let post: Post
    let fileID: String
    let season: String
    let episode: String
    let time: Double
    let duration: Double
    let updated: Date
    var id: String { post.id }
    /// A film's credits start earlier than an episode's.
    var finished: Bool { duration > 0 && time / duration >= (post.isSeries ? 0.95 : 0.9) }
    var fraction: Double { duration > 0 ? min(1, max(0, time / duration)) : 0 }
}

/// One episode's own place, and whether it was watched: an episode that is started again stays watched. Each has its own time, for the sync.
struct EpisodeMark: Codable, Equatable, Sendable {
    var time: Double = 0
    var duration: Double = 0
    var updated = Date.distantPast
    var watched = false
    var said = Date.distantPast
    /// The second at which it goes on.
    var place: Double { duration > 0 && time / duration < 0.95 ? time : 0 }
    var part: Double { place > 0 ? place / duration : 0 }
}

struct Category: Identifiable, Hashable {
    let id: String
    let name: String
    init?(_ value: JSONValue) {
        guard let slug = value["slug"].text.nilIfEmpty else { return nil }
        id = slug
        name = value["name"].text.nilIfEmpty ?? slug
    }
}
