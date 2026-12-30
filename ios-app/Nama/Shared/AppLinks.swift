import SwiftUI

/// What opens a page from outside: the TV's code, a title shared from another app, and Siri.
@MainActor
final class AppLinks: ObservableObject {
    static let shared = AppLinks()
    /// The page to open next, on the Home tab.
    @Published var page: Page?
    /// Something to search for, on the Search tab.
    @Published var query: String?
    @Published private(set) var looking: String?
    enum Page: Hashable { case title(Post), route(Route) }
    private var task: Task<Void, Never>?

    func open(_ url: URL) {
        guard url.scheme == "nama30", let parts = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return }
        func value(_ name: String) -> String { String((parts.queryItems?.first { $0.name == name }?.value ?? "").prefix(2000)) }
        switch url.host {
        case "tv": TVLink.shared.offered = TVAddress(value("at")) // the viewer is asked first
        case "share": find(link: value("url"), text: value("text"))
        default: break
        }
    }
    /// A film page of IMDb or any other site: its title is looked up in 30nama, and its page opens here and on the TV. Nothing plays by itself.
    private func find(link: String, text: String) {
        let store = AppStore.shared, guess = SharedTitle(link: link, text: text)
        guard guess.usable else { return }
        task?.cancel()
        looking = guess.name.nilIfEmpty ?? "IMDb"
        task = Task {
            defer { if !Task.isCancelled { looking = nil } }
            let post = await guess.find(store)
            guard !Task.isCancelled else { return }
            guard let post else { query = guess.name.nilIfEmpty; return }
            page = .title(post)
            if let state = TVLink.shared.state, state.open, state.play == nil, state.who.isEmpty { try? await TVLink.shared.send(["do": "open", "id": post.id]) }
        }
    }
}

/// The film or series a shared page is about, from its address and its headline.
struct SharedTitle {
    let imdb: String
    private(set) var name = ""
    private(set) var year = 0
    private(set) var series: Bool?

    init(link: String, text: String) {
        imdb = (link + " " + text).range(of: #"tt\d{6,10}"#, options: .regularExpression).map { String((link + " " + text)[$0]) } ?? ""
        var line = text.replacingOccurrences(of: #"https?://\S+"#, with: "", options: .regularExpression)
            .components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.first { !$0.isEmpty } ?? ""
        // "Half Man (TV Mini Series 2026) ⭐ 8.1 | Drama", "Project Hail Mary (2026) - IMDb", "Watch Half Man | Netflix"
        if let found = line.matching(#"\(([^()]*?)((?:19|20)\d\d)[^()]*\)"#) {
            year = Int(found[2]) ?? 0
            if found[1].range(of: "series", options: .caseInsensitive) != nil { series = true } else if found[1].isEmpty == false { series = false }
            line = line.components(separatedBy: found[0])[0]
        }
        line = line.replacingOccurrences(of: #"\s*(\||•|⭐|★|\s[-–—]\s*(IMDb|Netflix|Rotten Tomatoes|Metacritic|Letterboxd|Wikipedia|JustWatch|Apple TV\+?|Prime Video|Disney\+|HBO Max|Max|Hulu|Trakt|TMDB|The Movie Database|YouTube|Google Search)|\sdirected by\s|\sofficial trailer).*$"#, with: "", options: [.regularExpression, .caseInsensitive])
        line = line.replacingOccurrences(of: #"^(watch|stream)\s+"#, with: "", options: [.regularExpression, .caseInsensitive])
        line = line.replacingOccurrences(of: #"\s+\((film|movie|tv series|miniseries|\d{4} film)\)$"#, with: "", options: [.regularExpression, .caseInsensitive])
        name = String(line.trimmingCharacters(in: CharacterSet(charactersIn: " \"“”'-–:")).prefix(80))
    }
    var usable: Bool { !imdb.isEmpty || !name.isEmpty }

    @MainActor func find(_ store: AppStore) async -> Post? {
        if !imdb.isEmpty {
            for kind in series == true ? ["series", "movie"] : ["movie", "series"] {
                let meta = await Trailers.json("https://v3-cinemeta.strem.io/meta/\(kind)/\(imdb).json")?["meta"] ?? .null
                guard let known = meta["name"].text.nilIfEmpty else { continue }
                let first = Int(meta.first("year", "releaseInfo").text.prefix(4)) ?? year
                if let post = try? await Discover.shared.lookup(Discover.Listed(title: known, year: first, series: kind == "series", imdb: imdb), store) { return post }
            }
        }
        guard !name.isEmpty else { return nil }
        for kind in series.map({ [$0] }) ?? [false, true] {
            if let post = try? await Discover.shared.lookup(Discover.Listed(title: name, year: year, series: kind, imdb: ""), store) { return post }
        }
        return nil
    }
}
