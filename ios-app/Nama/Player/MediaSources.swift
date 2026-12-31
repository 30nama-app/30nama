import Foundation

enum PlayerEngineKind: String, Sendable {
    case native, vlc

    var label: String { self == .native ? "AVPlayer" : "VLC" }
}

enum AudioMix: String, Codable, CaseIterable, Sendable {
    case original, stereo, surround

    var label: String {
        switch self {
        case .original: return "Original"
        case .stereo: return "Stereo (2ch)"
        case .surround: return "Surround (5.1)"
        }
    }
}

/// The quality a title starts with, chosen in Settings. A quality chosen for one playback is not limited by it.
enum StartQuality: String, CaseIterable {
    case highest, auto, full = "1080", hd = "720", low = "480"
    static let key = "start-quality"
    static var current: StartQuality { UserDefaults.standard.string(forKey: key).flatMap(Self.init) ?? .highest }
    /// The most lines a picture may have, or nil.
    var limit: Int? { Int(rawValue) }
    @MainActor func name(_ store: AppStore) -> String {
        switch self {
        case .highest: store.tr("Highest", "بالاترین")
        case .auto: store.tr("Auto", "خودکار")
        default: store.tr("Up to \(rawValue)p", "تا \(rawValue)p")
        }
    }
    /// Best first, then ordered by this choice: what fits it, what does not say, and the least above it. Nothing is left out, in case the rest fails.
    func order(_ ranked: [MediaSource]) -> [MediaSource] {
        guard let limit else {
            guard self == .auto else { return ranked }
            // A stream that the player may lower and raise with the connection.
            let free = ranked.filter { $0.adaptive && $0.ceiling == 0 }
            return free + ranked.filter { !($0.adaptive && $0.ceiling == 0) }
        }
        let above = ranked.filter { $0.height > limit }
        return ranked.filter { $0.height > 0 && $0.height <= limit } + ranked.filter { $0.height == 0 }
            + above.enumerated().sorted { ($0.element.height, $0.offset) < ($1.element.height, $1.offset) }.map(\.element)
    }
}

struct MediaSource: Identifiable, Hashable, Sendable {
    var url: URL
    var height: Int = 0
    var bandwidth: Int = 0
    var hdr: Bool = false
    var codec: String = ""
    var release: String = ""
    var size: Double = 0
    var container: String = "HLS"
    var adaptive: Bool = false
    var ceiling: Int = 0
    var fileID: String = ""
    var season: String = ""
    var episode: String = ""
    var knownIncompatible: Bool = false
    var mix: AudioMix? = nil
    var mixGroup: String = ""
    var matchedSubtitles: [String: URL] = [:]
    var downloadID: String = ""
    var fromDownload: Bool = false
    var manifestVariantURL: URL? = nil
    var id: String { url.absoluteString + "|" + String(ceiling) }
    var direct: Bool { container != "HLS" }
    var nativeSupported: Bool { !knownIncompatible && ["HLS", "MP4", "M4V", "MOV"].contains(container) }
    /// Saved HLS packages can only be opened by AVFoundation.
    var vlcSupported: Bool { !(url.isFileURL && container == "HLS") && ["HLS", "MKV", "MP4", "M4V", "MOV", "AVI"].contains(container) }
    var supported: Bool { nativeSupported || vlcSupported }
    var preferredEngine: PlayerEngineKind { nativeSupported ? .native : .vlc }
    var label: String {
        var parts = [height > 0 ? "\(height)p" : "Unknown resolution"]
        if hdr { parts.append("HDR") }
        if !codec.isEmpty { parts.append(codec) }
        if !release.isEmpty { parts.append(release) }
        parts.append(direct ? container : (adaptive ? "HLS Adaptive" : "HLS"))
        if let mix { parts.append(mix.label) }
        if size > 0, let count = Int64(exactly: size.rounded(.towardZero)) { parts.append(ByteCountFormatter.string(fromByteCount: count, countStyle: .file)) }
        if bandwidth > 0 { parts.append(String(format: "%.1f Mbps", Double(bandwidth) / 1_000_000)) }
        return parts.joined(separator: " · ")
    }
    private var releaseRank: Int { ["Remux": 4, "BluRay": 3, "WEB-DL": 2, "WEBRip": 1][release] ?? 0 }
    static func ranked(_ sources: [MediaSource], hdrEligible: Bool = true) -> [MediaSource] {
        var unique = Set<String>()
        return sources.filter { unique.insert($0.id).inserted }.sorted { a, b in
            if a.supported != b.supported { return a.supported }
            if a.height != b.height { return a.height > b.height }
            // At the same resolution a fixed native stream starts faster and plays more smoothly than VLC.
            let aSmooth = a.nativeSupported && !a.adaptive, bSmooth = b.nativeSupported && !b.adaptive
            if aSmooth != bSmooth { return aSmooth }
            if a.hdr != b.hdr { return hdrEligible ? a.hdr : !a.hdr }
            if a.bandwidth > 0 && b.bandwidth > 0 && a.bandwidth != b.bandwidth { return a.bandwidth > b.bandwidth }
            if a.direct != b.direct { return a.direct }
            if a.releaseRank != b.releaseRank { return a.releaseRank > b.releaseRank }
            if a.size != b.size { return a.size > b.size }
            if a.adaptive != b.adaptive { return !a.adaptive }
            return a.id < b.id
        }
    }
    func engine(preference: String) -> PlayerEngineKind {
        if preference == "vlc", vlcSupported { return .vlc }
        return preferredEngine
    }

    func sameRendition(as other: MediaSource) -> Bool {
        !mixGroup.isEmpty && mixGroup == other.mixGroup && height == other.height &&
            hdr == other.hdr && adaptive == other.adaptive
    }

    /// The same choice behind another link: links change each time 30nama is asked.
    func sameKind(as other: MediaSource) -> Bool {
        height == other.height && container == other.container && release == other.release && adaptive == other.adaptive && mix == other.mix
    }

    static func preferred(_ ranked: [MediaSource], mix: AudioMix?) -> MediaSource? {
        guard let best = ranked.first(where: \.supported) else { return nil }
        guard let mix else { return best }
        return ranked.first { $0.supported && $0.sameRendition(as: best) && $0.mix == mix } ?? best
    }

    static func from(url: URL, hint: String, context: JSONValue = .null) -> MediaSource {
        let name = url.lastPathComponent.removingPercentEncoding ?? url.lastPathComponent
        let info = (name + " " + hint).replacingOccurrences(of: "[._-]", with: " ", options: .regularExpression)
        var source = MediaSource(url: url)
        source.height = context.first("height", "h").int
        if source.height == 0 { source.height = Int(info.matching("\\b(4320|2160|1440|1080|960|900|720|576|540|480|360|240)(?:p|\\b)")?[1] ?? "") ?? 0 }
        if source.height == 0, info.matching("\\b(4k|uhd)\\b") != nil { source.height = 2160 }
        if source.height == 0, info.matching("\\b8k\\b") != nil { source.height = 4320 }
        if source.height == 0, info.matching("\\b(full hd|fhd)\\b") != nil { source.height = 1080 }
        source.hdr = context["hdr"].truth || info.matching("\\b(HDR(?:10)?|DV|DoVi|Dolby Vision)\\b") != nil
        if info.matching("\\b(x265|hevc|h ?265)\\b") != nil { source.codec = "HEVC" }
        if info.matching("\\b(x264|avc|h ?264)\\b") != nil { source.codec = "H.264" }
        if info.matching("\\bav1\\b") != nil { source.codec = "AV1" }
        for (pattern, label) in [("remux", "Remux"), ("blu ?ray|bdrip|brrip", "BluRay"), ("web ?dl", "WEB-DL"), ("web ?rip", "WEBRip")] {
            if info.matching("\\b(" + pattern + ")\\b") != nil { source.release = label; break }
        }
        let ext = url.pathExtension.uppercased()
        source.container = ["MKV", "MP4", "M4V", "MOV", "AVI"].contains(ext) ? ext : "HLS"
        source.bandwidth = context.first("bitrate", "bandwidth").int
        source.size = context.first("size", "file_size", "filesize", "bytes", "volume").double
        if source.size == 0, let match = context.first("size", "file_size", "filesize", "bytes", "volume").text.matching("([0-9.]+)\\s*(GB|MB)") {
            source.size = (Double(match[1]) ?? 0) * (match[2].uppercased() == "GB" ? 1_073_741_824 : 1_048_576)
        }
        if let match = info.matching("\\bS(\\d{1,2}) ?E(\\d{1,3})\\b") {
            source.season = String(Int(match[1]) ?? 1)
            source.episode = String(Int(match[2]) ?? 0)
        }
        if source.episode.isEmpty {
            source.episode = context["episode"].text
            source.season = context["season"].text
        }
        source.fileID = context["file_id"].text
        source.downloadID = context["id"].text
        if let url = Episode.link(context["persian_subtitle"]) { source.matchedSubtitles["fa"] = url }
        if let url = Episode.link(context["english_subtitle"]) { source.matchedSubtitles["en"] = url }
        source.adaptive = hint.lowercased() == "auto" || hint == "خودکار"
        // Only flag known unsupported direct audio when no alternate compatible track is named.
        source.knownIncompatible = source.direct && info.matching("\\b(DTS|True ?HD|MLP)") != nil &&
            info.matching("\\b(AAC|AC ?3|EAC ?3|DDP|DD|MP3|ALAC)\\b") == nil
        return source
    }
}

private extension LocalizedTitle {
    /// "Season 3 - Episode 5" is not a name. Without it the real one from outside shows.
    var realName: LocalizedTitle {
        func clean(_ text: String) -> String { text.matching(#"^\s*((season|فصل)\s*[0-9۰-۹]+\s*[-–·:,]?\s*)?(episode|قسمت)\s*[0-9۰-۹]+\s*$"#) == nil ? text : "" }
        return LocalizedTitle(english: clean(english), persian: clean(persian))
    }
}

struct Episode: Identifiable, Sendable {
    var fileID: String
    var postID: String
    var season: String
    var number: String
    var title: LocalizedTitle
    var reportToken: String
    var sources: [MediaSource]
    var subtitles: [String: URL]
    var introStart: Double
    var introEnd: Double
    var recapStart: Double
    var recapEnd: Double
    var credits: Double
    var id: String { fileID.nilIfEmpty ?? season + ":" + number }
    var episodeLabel: String { Self.label(season, number) }
    static func label(_ season: String, _ number: String) -> String { "S" + seasonNumber(season) + " · E" + tidy(number) }
    private static func tidy(_ number: String) -> String {
        let number = number.trimmingCharacters(in: .whitespacesAndNewlines)
        return Int(number) != nil ? number : number.replacingOccurrences(of: #"\s*[,&+\-–]\s*"#, with: "–", options: .regularExpression)
    }
    /// Names an episode in `AccountData.episodes` and on the TV (tizen-app/js/progress.js). Empty without a number.
    var key: String {
        let number = Self.tidy(number)
        return number.isEmpty ? "" : Self.seasonNumber(season) + "x" + (Int(number).map(String.init) ?? number)
    }

    static func seasonNumber(_ raw: String) -> String {
        let digits = raw.drop { !$0.isNumber }.prefix { $0.isNumber }
        return Int(digits).map(String.init) ?? "1"
    }

    func subtitles(for source: MediaSource?) -> [String: URL] {
        subtitles.merging(source?.matchedSubtitles ?? [:]) { _, matched in matched }
    }
    static func sameNumber(_ first: String, _ second: String) -> Bool {
        let a = first.trimmingCharacters(in: .whitespacesAndNewlines)
        let b = second.trimmingCharacters(in: .whitespacesAndNewlines)
        if a == b { return true }
        if let lhs = Int(a), let rhs = Int(b) { return lhs == rhs }
        return false
    }

    func sameEpisode(as other: Episode) -> Bool {
        (!fileID.isEmpty && fileID == other.fileID) ||
            (season == other.season && Self.sameNumber(number, other.number))
    }

    func matches(_ progress: ProgressRecord) -> Bool {
        (!fileID.isEmpty && progress.fileID == fileID) ||
        (!number.isEmpty && Self.sameNumber(number, progress.episode) && season == Self.seasonNumber(progress.season)) ||
        (number.isEmpty && progress.episode.isEmpty)
    }
    init(_ dto: JSONValue) {
        let i = dto["info"], o = dto["options"], f = dto["file"]
        fileID = i["file_id"].text; postID = i["post_id"].text
        season = Self.seasonNumber(i["season"].text); number = i.first("episode", "episode_number").text
        let infoTitle = i.first("title", "name", "episode_name")
        title = (infoTitle.isNull ? dto["title"] : infoTitle).localized.realName; reportToken = o["token"].text
        sources = Self.hls(f["m3u8"])
        subtitles = [:]
        for lang in ["en", "fa"] { if let url = Self.link(f["subtitle"][lang]) { subtitles[lang] = url } }
        introStart = Self.seconds(o["intro_start"]); introEnd = Self.seconds(o["intro_end"])
        recapStart = Self.seconds(o["previously_start"]); recapEnd = Self.seconds(o["previously_end"])
        credits = Self.seconds(o["end"])
    }
    static func seconds(_ value: JSONValue) -> Double {
        if value.text.contains(":") { return value.text.split(separator: ":").reduce(0) { $0 * 60 + (Double($1) ?? 0) } }
        return value.double
    }
    static func link(_ value: JSONValue) -> URL? {
        if let url = value.text.secureURL { return url }
        if let first = value.array.first { return link(first) }
        for key in ["default", "file", "url", "src", "link", "m3u8", "path", "source", "vtt", "6ch", "2ch"] {
            if !value[key].isNull, let url = link(value[key]) { return url }
        }
        return nil
    }
    static func hls(_ value: JSONValue) -> [MediaSource] {
        let entries = value.array.isEmpty ? [value] : value.array
        return entries.flatMap { entry -> [MediaSource] in
            let stereo = link(entry["2ch"]), surround = link(entry["6ch"])
            let original = link(entry.first("default", "file", "url", "src", "link", "m3u8", "path", "source"))
            guard let base = original ?? stereo ?? surround ?? link(entry) else { return [] }
            var choices: [(URL, AudioMix)] = []
            if let original { choices.append((original, .original)) }
            if let stereo, !choices.contains(where: { $0.0 == stereo }) { choices.append((stereo, .stereo)) }
            if let surround, !choices.contains(where: { $0.0 == surround }) { choices.append((surround, .surround)) }
            if choices.isEmpty { choices = [(base, .original)] }
            return choices.map { url, mix in
                var source = MediaSource.from(url: url, hint: entry["label"].text, context: entry)
                if choices.count > 1 || original == nil && (stereo != nil || surround != nil) {
                    source.mix = mix
                    source.mixGroup = base.absoluteString
                }
                return source
            }
        }
    }
}

struct PlaybackCatalogue: Sendable {
    var episodes: [Episode]
    var serverProgress: JSONValue
    var partial: Bool = false
    var fetched = Date()
    /// Stream links are reused for a short time to avoid asking the provider twice before playback.
    var fresh: Bool { Date().timeIntervalSince(fetched) < 300 }

    /// The names found for these episodes before; 30nama often has none.
    func named(like old: [Episode]) -> PlaybackCatalogue {
        let names = Dictionary(old.map { ($0.key, $0.title) }) { first, _ in first }
        var new = self
        for index in new.episodes.indices where new.episodes[index].title.value(false).isEmpty && !new.episodes[index].key.isEmpty {
            if let name = names[new.episodes[index].key] { new.episodes[index].title = name }
        }
        return new
    }

    init(offlineEpisodes: [Episode]) {
        episodes = offlineEpisodes
        serverProgress = .null
    }

    init(stream: JSONValue, download: JSONValue, series: Bool) {
        episodes = stream["hls"].array.map(Episode.init)
        serverProgress = stream["continue_watching"]
        let files = Self.downloads(download)
        if series || episodes.contains(where: { !$0.number.isEmpty }) || files.contains(where: { !$0.episode.isEmpty }) {
            for file in files where !file.episode.isEmpty {
                let season = Episode.seasonNumber(file.season)
                if let index = episodes.firstIndex(where: { $0.season == season && Episode.sameNumber($0.number, file.episode) }) {
                    episodes[index].sources.append(file)
                } else {
                    var episode = Episode(.null)
                    episode.season = season; episode.number = file.episode; episode.fileID = file.fileID
                    episode.sources = [file]; episodes.append(episode)
                }
            }
        } else if !files.isEmpty {
            if episodes.isEmpty { episodes = [Episode(.null)]; episodes[0].fileID = files.first?.fileID ?? "" }
            if episodes.count == 1 { episodes[0].sources += files }
        }
        episodes = episodes.filter { !$0.sources.isEmpty }.sorted {
            if $0.season != $1.season { return $0.season.localizedStandardCompare($1.season) == .orderedAscending }
            return $0.number.localizedStandardCompare($1.number) == .orderedAscending
        }
    }
    static func downloads(_ root: JSONValue) -> [MediaSource] {
        var sources: [MediaSource] = [], seen = Set<URL>(), count = 0
        let downloads = root["download"]
        func append(_ entry: JSONValue, pack: JSONValue = .null, season: String? = nil) {
            guard let url = Episode.link(entry["dl"]),
                  ["mkv", "mp4", "m4v", "mov"].contains(url.pathExtension.lowercased()),
                  seen.insert(url).inserted else { return }
            // The provider places quality/size/encoder on the season pack and subtitle/file identity on each link.
            let fields = pack.object.merging(entry.object) { _, linkValue in linkValue }
            let context = JSONValue.object(fields)
            let tags = context["tags"].array.map(\.text).joined(separator: " ")
            let hint = ["quality", "encoder", "label"].map { context[$0].text }.joined(separator: " ") + " " + tags
            var source = MediaSource.from(url: url, hint: hint, context: context)
            if let season { source.season = Episode.seasonNumber(season) }
            if !entry["episode"].text.isEmpty { source.episode = entry["episode"].text }
            source.fileID = entry["file_id"].text // download id alone is not a valid observer id
            source.downloadID = entry["id"].text
            source.fromDownload = true
            sources.append(source)
        }
        for entry in downloads.array { append(entry) }
        for (key, group) in downloads.object {
            for pack in group.array {
                let season = pack.first("season_int", "season").text.nilIfEmpty ?? key
                for link in pack["link"].array { append(link, pack: pack, season: season) }
            }
        }
        if !sources.isEmpty { return sources }
        // Some older endpoints return other shapes, for which the TV's bounded recursive extraction remains useful.
        func walk(_ node: JSONValue, context: JSONValue, key: String, depth: Int) {
            count += 1
            guard depth < 10, count < 5000 else { return }
            if let url = node.text.secureURL, ["mkv", "mp4", "m4v", "mov"].contains(url.pathExtension.lowercased()), seen.insert(url).inserted {
                let hint = ["label", "quality", "title", "name"].map { context[$0].text }.joined(separator: " ") + " " + key
                var source = MediaSource.from(url: url, hint: hint, context: context)
                source.fromDownload = true
                sources.append(source)
            }
            for (key, value) in node.object { walk(value, context: node, key: key, depth: depth + 1) }
            for value in node.array { walk(value, context: context, key: key, depth: depth + 1) }
        }
        walk(root, context: .null, key: "", depth: 0)
        return sources
    }
}

enum ManifestInspector {
    static func boundedText(_ url: URL, limit: Int = 1_048_576) async throws -> String {
        var request = URLRequest(url: url)
        request.timeoutInterval = 6
        let (bytes, response) = try await URLSession.shared.bytes(for: request)
        guard (response as? HTTPURLResponse)?.statusCode == 200,
              response.url?.scheme == "https" else { throw ProviderError.unavailable }
        var data = Data()
        for try await byte in bytes {
            guard data.count < limit else { throw ProviderError.invalidResponse }
            data.append(byte)
        }
        return String(decoding: data, as: UTF8.self)
    }
    static func variants(_ text: String, source: MediaSource) -> [MediaSource] {
        let lines = text.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }
        let requiresMaster = lines.contains { $0.hasPrefix("#EXT-X-MEDIA:") || $0.hasPrefix("#EXT-X-SESSION-KEY:") || $0.hasPrefix("#EXT-X-DEFINE:") || $0.hasPrefix("#EXT-X-CONTENT-STEERING:") }
        var output: [MediaSource] = []
        for (i, line) in lines.enumerated() where line.hasPrefix("#EXT-X-STREAM-INF:") {
            guard i + 1 < lines.count, !lines[i+1].hasPrefix("#"), !lines[i+1].isEmpty,
                  let url = URL(string: lines[i+1], relativeTo: source.url)?.absoluteURL, url.scheme == "https" else { continue }
            var variant = source
            variant.height = Int(line.matching("RESOLUTION=\\d+x(\\d+)")?[1] ?? "") ?? 0
            variant.bandwidth = Int(line.matching("(?:[:,])BANDWIDTH=(\\d+)")?[1] ?? "") ?? 0
            variant.hdr = line.matching("VIDEO-RANGE=(PQ|HLG)") != nil
            if let codecs = line.matching("CODECS=\"([^\"]+)\"")?[1].lowercased() {
                if codecs.contains("av01") { variant.codec = "AV1" }
                else if codecs.contains("hvc1") || codecs.contains("hev1") || codecs.contains("dvhe") { variant.codec = "HEVC" }
                else if codecs.contains("avc1") { variant.codec = "H.264" }
            }
            // External renditions/protection and variable substitution require the original master.
            variant.adaptive = requiresMaster
            variant.manifestVariantURL = url
            if requiresMaster {
                variant.ceiling = variant.bandwidth
            } else {
                variant.url = url
            }
            output.append(variant)
        }
        // Highest adaptive variant uses the uncapped master. Lower entries specify a ceiling.
        let ranked = MediaSource.ranked(output)
        if requiresMaster, var max = ranked.first {
            max.ceiling = 0
            return [max] + ranked.dropFirst()
        }
        guard var fallback = ranked.first else { return [source] }
        // A provider-signed master may contain authorization or relative resolution rules.
        // Preserve it as an explicitly adaptive alternative even when its variants seem independent.
        fallback.url = source.url
        fallback.adaptive = true
        fallback.ceiling = 0
        return ranked + [fallback]
    }
    static func inspect(_ sources: [MediaSource]) async -> [MediaSource] {
        var output: [MediaSource] = []
        for offset in stride(from: 0, to: sources.count, by: 6) {
            if Task.isCancelled { break }
            let batch = sources[offset..<min(offset + 6, sources.count)]
            output += await withTaskGroup(of: [MediaSource].self) { group in
                for source in batch {
                    group.addTask {
                        if source.direct || source.url.isFileURL { return [source] }
                        if let text = try? await boundedText(source.url), text.hasPrefix("#EXTM3U") {
                            return variants(text, source: source)
                        }
                        var unknown = source
                        unknown.adaptive = true
                        return [unknown]
                    }
                }
                var values: [MediaSource] = []
                for await value in group { values += value }
                return values
            }
        }
        return MediaSource.ranked(output)
    }
}

/// Mirrors the TV release-name repair for files whose embedded release title
/// identifies an episode different from the URL. Only a bounded byte range is read.
enum EpisodeFileInspector {
    private static func actualEpisode(_ url: URL) async -> (String, String)? {
        var request = URLRequest(url: url)
        request.timeoutInterval = 6
        request.setValue("bytes=0-262143", forHTTPHeaderField: "Range")
        do {
            let (bytes, response) = try await URLSession.shared.bytes(for: request)
            guard (response as? HTTPURLResponse)?.statusCode == 206 else { return nil }
            var ascii = Data()
            for try await byte in bytes {
                if ascii.count == 262_144 { break }
                ascii.append((32..<127).contains(byte) ? byte : 10)
            }
            let text = String(decoding: ascii, as: UTF8.self)
            guard let match = text.matching("[A-Za-z0-9 ._|-]{5,}S(\\d{1,2})[ ._]?E(\\d{1,3})(?![0-9])") else { return nil }
            return (String(Int(match[1]) ?? 1), String(Int(match[2]) ?? 0))
        } catch { return nil }
    }
    static func resolve(_ source: MediaSource, episode: Episode, all: [Episode]) async -> MediaSource? {
        let digits = episode.number.prefix { $0.isNumber }
        guard source.direct, !source.url.isFileURL, let wanted = Int(digits), wanted > 0,
              let actual = await actualEpisode(source.url), actual != (episode.season, String(wanted)) else { return source }
        let release = source.url.lastPathComponent.replacingOccurrences(of: "(?i)S\\d{1,2}[ ._]?E\\d{1,3}", with: "", options: .regularExpression)
        for candidate in all.filter({ $0.season == episode.season }).flatMap(\.sources) where candidate.direct && candidate.url != source.url {
            let name = candidate.url.lastPathComponent.replacingOccurrences(of: "(?i)S\\d{1,2}[ ._]?E\\d{1,3}", with: "", options: .regularExpression)
            if name == release, let actual = await actualEpisode(candidate.url), actual == (episode.season, String(wanted)) {
                var repaired = source
                repaired.url = candidate.url
                repaired.matchedSubtitles = candidate.matchedSubtitles
                repaired.downloadID = candidate.downloadID
                return repaired
            }
        }
        return nil
    }
}
