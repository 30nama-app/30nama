import SafariServices
import SwiftUI

/// Official trailers. The IMDb number of a title is looked up in Stremio's public Cinemeta list; YouTube then says who
/// uploaded each video, and only official ones count. Same rules as tizen-app/js/trailer.js. No account detail is sent.
@MainActor
enum Trailers {
    private static var known: [String: URL?] = [:]
    private static let studios = #"warner|universal|netflix|\bhbo\b|\bmax\b|marvel|sony|paramount|20th century|disney|\ba24\b|\bneon\b|lionsgate|focus features|searchlight|\bmgm\b|amazon|prime video|apple tv|hulu|\bamc\b|\bfx\b|crunchyroll|\bbbc\b|showtime|peacock|starz|magnolia|\bifc\b|studiocanal|path[eé]|miramax|\bdc\b|pixar|dreamworks|illumination|funimation|aniplex|\bviz\b|syfy|\btoho\b|yash raj|\bcbs\b|\bnbc\b|\babc\b|\bitv\b|channel 4|madman|gkids|roadside|bleecker|\bstx"#

    static func find(_ post: Post) async -> URL? {
        if let answer = known[post.id] { return answer }
        let type = post.isSeries ? "series" : "movie"
        guard let id = await imdb(post, type), let meta = await json("https://v3-cinemeta.strem.io/meta/\(type)/\(id).json") else { return nil }
        var videos: [String] = []
        for item in meta["meta"]["trailers"].array {
            let video = item["source"].text
            if has(video, #"^[\w-]{11}$"#) && !videos.contains(video) { videos.append(video) }
        }
        let best = await withTaskGroup(of: (String, Double).self) { group in
            for (index, video) in videos.prefix(8).enumerated() {
                group.addTask {
                    // No answer: removed, private or not allowed in other apps.
                    guard let info = await json("https://www.youtube.com/oembed?format=json&url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D\(video)") else { return (video, 0) }
                    return (video, await score(info["title"].text, info["author_name"].text, index))
                }
            }
            var best = ("", 0.0)
            for await result in group where result.1 > best.1 { best = result }
            return best.0
        }
        if Task.isCancelled { return nil }
        let url = best.isEmpty ? nil : URL(string: "https://www.youtube.com/watch?v=\(best)")
        known[post.id] = .some(url)
        return url
    }
    /// The IMDb number 30nama gives, else the title with the same name and year.
    static func imdb(_ post: Post, _ type: String) async -> String? {
        if let id = post.imdbID { return id }
        let name = post.bareTitle, year = Int(post.year.prefix(4)) ?? 0
        guard !plain(name).isEmpty, year > 0, let text = name.addingPercentEncoding(withAllowedCharacters: .alphanumerics),
              let found = await json("https://v3-cinemeta.strem.io/catalog/\(type)/top/search=\(text).json") else { return nil }
        return found["metas"].array.first {
            plain($0["name"].text) == plain(name) && abs((Int($0["releaseInfo"].text.prefix(4)) ?? 0) - year) <= 1 && has($0["id"].text, #"^tt\d+$"#)
        }?["id"].text
    }
    private static func plain(_ text: String) -> String {
        text.lowercased().replacingOccurrences(of: "&", with: " and ").replacingOccurrences(of: "[^a-z0-9]+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespaces)
    }
    static func json(_ address: String) async -> JSONValue? {
        guard let url = URL(string: address),
              let (data, response) = try? await URLSession.shared.data(for: URLRequest(url: url, timeoutInterval: 10)),
              (response as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return try? JSONDecoder().decode(JSONValue.self, from: data)
    }
    private static func has(_ text: String, _ pattern: String) -> Bool {
        text.range(of: pattern, options: [.regularExpression, .caseInsensitive]) != nil
    }
    private static func score(_ title: String, _ author: String, _ index: Int) -> Double {
        let official = has(title, "official"), studio = has(author, studios)
        guard official || studio, !has(title + " " + author, "fan[- ]?made|reaction|concept|parody") else { return 0 }
        var score = -0.1 * Double(index)
        if has(title, "trailer") { score += 3 }
        if official { score += 2 }
        if studio { score += 3 }
        if has(title, "teaser") { score -= 1 }
        if has(title, #"(trailer\s*#?|#)\s*[2-9]\b"#) { score -= 0.5 }
        if has(title, #"season\s*([2-9]|\d\d)"#) { score -= 2 }
        if has(title, #"sign language|audio descri|\bspot\b|\bclip\b|featurette|behind the scenes|review|tickets|encore|re-?release|b&w|policy|anniversary|restor(ed|ation)|remaster"#) { score -= 4 }
        return score
    }
}

/// Appears on the title picture once an official trailer is found. Opens the YouTube app, or YouTube inside this app without it.
struct TrailerButton: View {
    @EnvironmentObject private var store: AppStore
    let post: Post
    @State private var trailer: URL?
    @State private var showing = false
    var body: some View {
        ZStack {
            if let trailer {
                Button {
                    UIApplication.shared.open(trailer, options: [.universalLinksOnly: true]) { opened in if !opened { showing = true } }
                } label: {
                    Label(store.tr("Trailer", "پیش‌نمایش"), systemImage: "play.rectangle.fill")
                        .font(.footnote.weight(.semibold)).padding(.horizontal, 12).frame(height: 32)
                        .foregroundStyle(.white).background(.black.opacity(0.7), in: Capsule())
                        .contentShape(Rectangle().inset(by: -6))
                }.buttonStyle(.plain).padding(12)
                    .sheet(isPresented: $showing) { SafariView(url: trailer).ignoresSafeArea() }
            }
        }
        .task(id: "\(post.id)-\(post.imdbID ?? "")") {
            let found = await Trailers.find(post)
            if !Task.isCancelled { withAnimation { trailer = found } }
        }
    }
}

private struct SafariView: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> SFSafariViewController { SFSafariViewController(url: url) }
    func updateUIViewController(_ controller: SFSafariViewController, context: Context) {}
}

/// Where the intro, the recap and the end credits of an episode are, for a file of which 30nama does not say so. IntroDB first, then TheIntroDB.
/// They get the IMDb number, season and episode, nothing else. Same rules as `D.skips` in tizen-app/js/discover.js.
struct SkipTimes: Sendable {
    var intro: ClosedRange<Double>?
    var recap: ClosedRange<Double>?
    var credits: Credits?
    /// The second they start and, when something follows them, the second they stop.
    struct Credits: Sendable { var start: Double; var end = 0.0; var more = false }
    @MainActor private static var known: [String: SkipTimes] = [:]

    @MainActor
    static func find(_ post: Post, _ episodes: [Episode], _ index: Int) async -> SkipTimes? {
        guard post.isSeries, episodes.indices.contains(index),
              let number = Int(episodes[index].number.trimmingCharacters(in: .whitespaces).prefix { $0.isNumber }), number > 0 else { return nil }
        let key = post.id + ":" + episodes[index].season + "x\(number)"
        if let answer = known[key] { return answer }
        guard let id = await Trailers.imdb(post, "series") else { return nil }
        let still = await EpisodeStills.load(post, episodes)[index]
        let query = "?imdb_id=\(id)&season=\(still?.season ?? Int(episodes[index].season) ?? 1)&episode=\(still?.episode ?? number)"
        let first = await Trailers.json("https://api.introdb.app/segments" + query)
        var answer = SkipTimes(intro: span(first?["intro"]), recap: span(first?["recap"]), credits: tail(first?["outro"]))
        if let scene = first?["post_credits"], !scene.isNull, !scene.array.isEmpty || !scene["start_ms"].isNull { answer.credits?.more = true }
        let noIntro = first?["no_intro"].truth == true
        if (answer.intro == nil && !noIntro) || (answer.credits == nil && first?["no_outro"].truth != true) {
            let second = await Trailers.json("https://api.theintrodb.org/v4/media" + query)
            if first == nil && second == nil { return nil }
            if !noIntro { answer.intro = answer.intro ?? span(second?["intro"]) }
            answer.credits = answer.credits ?? tail(second?["credits"]); answer.recap = answer.recap ?? span(second?["recap"])
        }
        known[key] = answer
        return answer
    }
    /// The last part that is long enough. Its end can be missing: then the credits run to the end.
    private static func tail(_ value: JSONValue?) -> Credits? {
        guard let value else { return nil }
        return (value.array.isEmpty ? [value] : value.array).compactMap { part in
            let start = part["start_ms"].double / 1000, end = part["end_ms"].double / 1000
            return start > 0 && (end <= 0 || end - start >= 5) ? Credits(start: start, end: max(0, end)) : nil
        }.max { $0.start < $1.start }
    }
    /// One part or a list of them; the longest counts. More than five minutes is not an intro but a mistake.
    private static func span(_ value: JSONValue?) -> ClosedRange<Double>? {
        guard let value else { return nil }
        return (value.array.isEmpty ? [value] : value.array).compactMap { part in
            let start = max(0, part["start_ms"].double / 1000), end = part["end_ms"].double / 1000
            return end - start >= 5 && end - start <= 300 ? start...end : nil
        }.max { $0.upperBound - $0.lowerBound < $1.upperBound - $1.lowerBound }
    }
}

/// Episode pictures and names from Cinemeta, by the IMDb number of the series. 30nama has no pictures of episodes.
struct EpisodeStill: Sendable { let url: URL?; let name: String; let season: Int; let episode: Int }
@MainActor
enum EpisodeStills {
    private static var known: [String: JSONValue] = [:]

    /// One for each position in `episodes` that Cinemeta knows.
    static func load(_ post: Post, _ episodes: [Episode]) async -> [Int: EpisodeStill] {
        guard post.isSeries, !episodes.isEmpty else { return [:] }
        if known[post.id] == nil {
            guard let number = await Trailers.imdb(post, "series"), let value = await Trailers.json("https://v3-cinemeta.strem.io/meta/series/\(number).json") else { return [:] }
            known[post.id] = value["meta"]["videos"]
        }
        let videos = (known[post.id] ?? .null).array.filter { $0["season"].int > 0 }
            .map { (season: $0["season"].int, episode: $0.first("episode", "number").int, value: $0) }.sorted { ($0.season, $0.episode) < ($1.season, $1.episode) }
        func still(_ value: JSONValue) -> EpisodeStill {
            let name = value["name"].text
            return EpisodeStill(url: URL(string: value["thumbnail"].text.replacingOccurrences(of: #"/w\d+\.jpg$"#, with: "/w500.jpg", options: .regularExpression)),
                                name: name.range(of: #"^episode \d+$"#, options: [.regularExpression, .caseInsensitive]) == nil ? name : "",
                                season: value["season"].int, episode: value.first("episode", "number").int)
        }
        var result: [Int: EpisodeStill] = [:]
        for (season, items) in Dictionary(grouping: Array(episodes.enumerated()), by: { Int($0.element.season) ?? 1 }) {
            let own = videos.filter { $0.season == season }
            // Some long anime are one single season on 30nama and many there: count straight through.
            let through = season == 1 && Double(items.count) > Double(own.count) * 1.5
            let byNumber = Dictionary(own.map { ($0.episode, $0.value) }, uniquingKeysWith: { first, _ in first })
            for (index, episode) in items {
                guard let number = Int(episode.number.trimmingCharacters(in: .whitespaces).prefix { $0.isNumber }) else { continue }
                if through { if videos.indices.contains(number - 1) { result[index] = still(videos[number - 1].value) } }
                else if let value = byNumber[number] { result[index] = still(value) }
            }
        }
        return result
    }
    /// The same episodes with the names that were found, where 30nama has none.
    static func named(_ episodes: [Episode], _ stills: [Int: EpisodeStill]) -> [Episode] {
        episodes.enumerated().map { index, episode in
            guard episode.title.value(false).isEmpty, let name = stills[index]?.name.nilIfEmpty else { return episode }
            var episode = episode
            episode.title = LocalizedTitle(english: name, persian: "")
            return episode
        }
    }
}

/// One episode in a list: its picture, name and number, a tick when it was watched, and how far you got.
struct EpisodeLabel: View {
    @EnvironmentObject private var store: AppStore
    let episode: Episode
    let still: EpisodeStill?
    var mark: EpisodeMark? = nil
    /// Set for the one episode where the viewer is: "Now playing", "You are here" or "Up next".
    var here: String? = nil
    var body: some View {
        HStack(spacing: 12) {
            let part = mark?.part ?? 0, watched = mark?.watched == true
            Artwork(url: still?.url).frame(width: 124, height: 70).opacity(watched && part == 0 ? 0.45 : 1)
                .overlay(alignment: .bottomLeading) {
                    if part > 0 {
                        ZStack(alignment: .leading) { Color.white.opacity(0.3); Theme.red.frame(width: max(4, 124 * part)) }.frame(height: 3)
                    }
                }.clipShape(RoundedRectangle(cornerRadius: 7))
            VStack(alignment: .leading, spacing: 4) {
                let name = episode.title.value(store.fa).nilIfEmpty ?? still?.name.nilIfEmpty
                HStack(spacing: 6) {
                    Text(name == nil ? store.tr("Season", "فصل") + " " + episode.season : "\u{2066}" + episode.episodeLabel + "\u{2069}")
                    if watched { Image(systemName: "checkmark").imageScale(.small).accessibilityLabel(store.tr("Watched", "دیده شده")) }
                }.font(.caption).foregroundStyle(.secondary)
                Text(name ?? store.tr("Episode", "قسمت") + " " + (episode.number.nilIfEmpty ?? "1")).font(.subheadline.weight(.semibold)).lineLimit(2)
                    .foregroundStyle(watched && part == 0 && here == nil ? .secondary : .primary)
                let left = part > 0 ? mark.map { max(1, Int(($0.duration - $0.time) / 60)) } : nil
                if here != nil || left != nil {
                    HStack(spacing: 6) {
                        if let here { Text(here).foregroundStyle(Theme.red).fontWeight(.semibold) }
                        if let left { Text(store.tr("\(left) min left", "\(left) دقیقه مانده")).foregroundStyle(.secondary) }
                    }.font(.caption)
                }
            }
        }
    }
}
