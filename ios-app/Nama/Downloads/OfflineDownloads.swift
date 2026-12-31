import AVFoundation
import SwiftUI

enum DownloadStatus: String, Codable {
    case preparing, downloading, paused, validating, ready, failed
}

struct DownloadRecord: Identifiable, Codable {
    var id = UUID()
    var scope: String
    let post: Post
    let episodeID: String
    let fileID: String
    let season: String
    let episode: String
    let title: LocalizedTitle
    var introStart: Double
    var introEnd: Double
    var recapStart: Double
    var recapEnd: Double
    var credits: Double
    let container: String
    let height: Int
    let bandwidth: Int
    let hdr: Bool
    let release: String
    let codec: String
    let mix: AudioMix?
    let downloadID: String
    let quality: String
    var status: DownloadStatus = .preparing
    var progress: Double = 0
    var path: String?
    var subtitlePaths: [String: String] = [:]
    var error: String?
    var created = Date()

    init(scope: String, post: Post, item: Episode, source: MediaSource) {
        self.scope = scope; self.post = post
        episodeID = item.id; fileID = item.fileID; season = item.season
        episode = item.number; title = item.title
        introStart = item.introStart; introEnd = item.introEnd
        recapStart = item.recapStart; recapEnd = item.recapEnd; credits = item.credits
        container = source.container; height = source.height; bandwidth = source.bandwidth
        hdr = source.hdr; release = source.release; codec = source.codec
        mix = source.mix; downloadID = source.downloadID; quality = source.label
    }

    var localURL: URL? { path.flatMap(DownloadPaths.resolve) }
    var available: Bool {
        status == .ready && localURL.map { FileManager.default.fileExists(atPath: $0.path) } == true
    }

    func matches(_ source: MediaSource) -> Bool {
        source.supported && source.container == container && source.height == height &&
            source.hdr == hdr && source.release == release && source.mix == mix &&
            (downloadID.isEmpty || source.downloadID == downloadID)
    }

    func localEpisode() -> Episode? {
        guard let source = localSource else { return nil }
        var item = Episode(.null)
        item.fileID = fileID; item.postID = post.id; item.season = season; item.number = episode
        item.title = title; item.introStart = introStart; item.introEnd = introEnd
        item.recapStart = recapStart; item.recapEnd = recapEnd; item.credits = credits
        item.sources = [source]
        item.subtitles = source.matchedSubtitles
        return item
    }

    var localSource: MediaSource? {
        guard available, let url = localURL else { return nil }
        return MediaSource(url: url, height: height, bandwidth: bandwidth, hdr: hdr, codec: codec, release: release,
                           container: container, mix: mix, matchedSubtitles: subtitlePaths.compactMapValues(DownloadPaths.resolve),
                           downloadID: downloadID)
    }

    /// The provider can return another file ID for the same episode, so the episode number also identifies it.
    func covers(_ item: Episode, only: Bool) -> Bool {
        if episodeID == item.id || (!fileID.isEmpty && fileID == item.fileID) { return true }
        if episode.isEmpty || item.number.isEmpty { return only && !post.isSeries }
        return season == item.season && Episode.sameNumber(episode, item.number)
    }
}

enum DownloadPaths {
    static var root: URL { URL.applicationSupportDirectory.appending(path: "Nama/Downloads", directoryHint: .isDirectory) }
    static var manifest: URL { root.appending(path: "records.json") }
    static var home: URL { URL(fileURLWithPath: NSHomeDirectory(), isDirectory: true).standardizedFileURL.resolvingSymlinksInPath() }
    static func folder(_ id: UUID) -> URL { root.appending(path: id.uuidString, directoryHint: .isDirectory) }

    static func prepare(_ directory: URL) throws {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var url = directory
        var properties = URLResourceValues()
        properties.isExcludedFromBackup = true
        try? url.setResourceValues(properties)
    }

    static func relative(_ url: URL) -> String? {
        let prefix = home.path + "/"
        let path = url.standardizedFileURL.resolvingSymlinksInPath().path
        return path.hasPrefix(prefix) ? String(path.dropFirst(prefix.count)) : nil
    }

    static func resolve(_ path: String) -> URL? {
        guard !path.isEmpty, !path.hasPrefix("/") else { return nil }
        let url = home.appending(path: path).standardizedFileURL
        return url.path.hasPrefix(home.path + "/") ? url : nil
    }

    /// Space used on the device by a file or a saved HLS package.
    static func size(_ url: URL) -> Int64 {
        let keys: Set<URLResourceKey> = [.totalFileAllocatedSizeKey, .isDirectoryKey]
        guard let values = try? url.resourceValues(forKeys: keys) else { return 0 }
        guard values.isDirectory == true else { return Int64(values.totalFileAllocatedSize ?? 0) }
        var total: Int64 = 0
        if let files = FileManager.default.enumerator(at: url, includingPropertiesForKeys: Array(keys)) {
            for case let file as URL in files {
                total += Int64((try? file.resourceValues(forKeys: keys))?.totalFileAllocatedSize ?? 0)
            }
        }
        return total
    }

    static func moveFile(_ temporary: URL, id: UUID, ext: String) throws -> URL {
        let folder = folder(id)
        try prepare(folder)
        let destination = folder.appending(path: "video." + ext)
        if FileManager.default.fileExists(atPath: destination.path) {
            throw CocoaError(.fileWriteFileExists)
        }
        try FileManager.default.moveItem(at: temporary, to: destination)
        return destination
    }
}

@MainActor
final class OfflineDownloads: NSObject, ObservableObject {
    static let shared = OfflineDownloads()
    @Published private(set) var records: [DownloadRecord] = []
    @Published var error: String?
    private var tasks: [UUID: URLSessionTask] = [:]
    private var subtitleTasks: [UUID: [String: URLSessionTask]] = [:]
    private var preparation: [UUID: Task<Void, Never>] = [:]
    private var progressObservers: [UUID: NSKeyValueObservation] = [:]
    private var finished = Set<UUID>()
    private var validating = Set<UUID>()
    private var savedProgress: [UUID: Double] = [:]
    private var backgroundCompletions: [String: () -> Void] = [:]
    private var sessions: [String: URLSession] = [:]

    private override init() {
        super.init()
        if let data = try? Data(contentsOf: DownloadPaths.manifest),
           let restored = try? JSONDecoder().decode([DownloadRecord].self, from: data) {
            records = restored
        }
        Task { await restoreTasks() }
    }

    private func session(hls: Bool, wifiOnly: Bool) -> URLSession {
        let suffix = (hls ? "hls" : "file") + (wifiOnly ? ".wifi" : ".any")
        let id = (Bundle.main.bundleIdentifier ?? "app.nama30.ios") + ".download." + suffix
        if let existing = sessions[id] { return existing }
        let configuration = URLSessionConfiguration.background(withIdentifier: id)
        configuration.sessionSendsLaunchEvents = true
        configuration.isDiscretionary = false
        configuration.allowsCellularAccess = !wifiOnly
        configuration.httpMaximumConnectionsPerHost = 2
        configuration.timeoutIntervalForResource = 7 * 86400
        let queue = OperationQueue()
        queue.maxConcurrentOperationCount = 1
        let result: URLSession
        if hls {
            result = AVAssetDownloadURLSession(configuration: configuration, assetDownloadDelegate: self, delegateQueue: queue)
        } else {
            result = URLSession(configuration: configuration, delegate: self, delegateQueue: queue)
        }
        sessions[id] = result
        return result
    }

    private func allSessions() -> [URLSession] {
        [session(hls: false, wifiOnly: true), session(hls: false, wifiOnly: false),
         session(hls: true, wifiOnly: true), session(hls: true, wifiOnly: false)]
    }

    private func restoreTasks() async {
        var restored = Set<UUID>()
        for session in allSessions() {
            for task in await session.allTasks {
                if let (id, language) = Self.subtitleID(task) {
                    if records.contains(where: { $0.id == id }) { subtitleTasks[id, default: [:]][language] = task }
                    else { task.cancel() }
                    continue
                }
                guard let id = Self.id(task), records.contains(where: { $0.id == id }) else { task.cancel(); continue }
                guard tasks[id] == nil else { restored.insert(id); continue }
                restored.insert(id)
                track(task, id: id)
                update(id) { $0.status = task.state == .suspended ? .paused : .downloading }
            }
        }
        for record in records where !restored.contains(record.id) && tasks[record.id] == nil && preparation[record.id] == nil {
            if record.status == .ready && !record.available { fail(record.id, "The saved video is no longer on this device.") }
            else if record.status != .ready && record.status != .failed {
                if record.localURL != nil { validate(record.id) }
                else { fail(record.id, "The download was interrupted. Retry when connected.") }
            }
        }
    }

    private nonisolated static func id(_ task: URLSessionTask) -> UUID? {
        task.taskDescription.flatMap(UUID.init(uuidString:))
    }

    private nonisolated static func subtitleID(_ task: URLSessionTask) -> (UUID, String)? {
        let parts = (task.taskDescription ?? "").split(separator: ":")
        guard parts.count == 3, parts[0] == "subtitle", let id = UUID(uuidString: String(parts[1])),
              ["fa", "en"].contains(String(parts[2])) else { return nil }
        return (id, String(parts[2]))
    }

    func resumeEligibleSubtitles(scope: String) {
        for record in forScope(scope) where record.status == .ready || record.status == .downloading {
            if let subtitles = subtitleTasks[record.id] {
                for task in subtitles.values where task.state == .suspended { task.resume() }
            }
        }
    }

    func migrateScope(from old: String, to new: String) {
        guard old != new else { return }
        for index in records.indices where records[index].scope == old { records[index].scope = new }
        save()
    }

    func forScope(_ scope: String) -> [DownloadRecord] {
        records.filter { $0.scope == scope }.sorted { $0.created > $1.created }
    }

    func existing(scope: String, post: Post, episode: Episode) -> DownloadRecord? {
        records.first { $0.scope == scope && $0.post.id == post.id && $0.episodeID == episode.id }
    }

    func saved(scope: String, post: Post, episode: Episode, only: Bool) -> DownloadRecord? {
        records.first { $0.scope == scope && $0.post.id == post.id && $0.available && $0.covers(episode, only: only) }
    }

    /// Finished downloads of one title, in episode order.
    func saved(scope: String, post: Post) -> [DownloadRecord] {
        records.filter { $0.scope == scope && $0.post.id == post.id && $0.available }.sorted {
            $0.season == $1.season ? $0.episode.localizedStandardCompare($1.episode) == .orderedAscending
                : $0.season.localizedStandardCompare($1.season) == .orderedAscending
        }
    }

    func downloadChoices(_ episode: Episode) -> [MediaSource] {
        guard episode.sources.contains(where: \.fromDownload) else { return [] }
        return episode.sources.filter { $0.supported && ($0.direct ? $0.fromDownload : $0.nativeSupported) }
    }

    func enqueue(scope: String, post: Post, episode: Episode, source: MediaSource, all: [Episode], wifiOnly: Bool) {
        guard source.supported, !source.url.isFileURL,
              episode.sources.contains(where: \.fromDownload),
              source.direct ? source.fromDownload && episode.sources.contains(where: { $0.url == source.url }) : episode.sources.contains(where: { !$0.direct }),
              existing(scope: scope, post: post, episode: episode) == nil else { return }
        let record = DownloadRecord(scope: scope, post: post, item: episode, source: source)
        records.append(record); save()
        prepare(record.id, episode: episode, source: source, all: all, wifiOnly: wifiOnly)
        if episode.introEnd <= 0 || episode.credits <= 0, let index = all.firstIndex(where: { $0.id == episode.id }) {
            Task { // kept with the file, for watching without internet
                guard let times = await SkipTimes.find(post, all, index), times.intro != nil || times.recap != nil || times.credits != nil else { return }
                update(record.id) {
                    if let credits = times.credits, credits.end == 0, !credits.more, $0.credits <= 0 { $0.credits = credits.start }
                    if let intro = times.intro, $0.introEnd <= 0 { $0.introStart = intro.lowerBound; $0.introEnd = intro.upperBound }
                    if let recap = times.recap, $0.recapEnd <= 0 { $0.recapStart = recap.lowerBound; $0.recapEnd = recap.upperBound }
                }
            }
        }
    }

    private func prepare(_ id: UUID, episode: Episode, source: MediaSource, all: [Episode], wifiOnly: Bool) {
        preparation[id]?.cancel()
        preparation[id] = Task {
            defer { preparation[id] = nil }
            do {
                guard let source = await EpisodeFileInspector.resolve(source, episode: episode, all: all) else { throw ProviderError.unavailable }
                try Task.checkCancellation()
                let task: URLSessionTask
                if source.direct {
                    // MKV download URLs are explicitly entitled by the provider.
                    // AVFoundation cannot preflight Matroska; verify the completed local file using VLC.
                    if source.nativeSupported {
                        let asset = AVURLAsset(url: source.url)
                        guard try await asset.load(.isPlayable), !(try await asset.load(.hasProtectedContent)) else {
                            throw ProviderError.unavailable
                        }
                    }
                    var request = URLRequest(url: source.url)
                    request.allowsCellularAccess = !wifiOnly
                    task = session(hls: false, wifiOnly: wifiOnly).downloadTask(with: request)
                } else {
                    let asset = AVURLAsset(url: source.url)
                    guard source.nativeSupported, try await asset.load(.isPlayable), !(try await asset.load(.hasProtectedContent)) else {
                        throw ProviderError.unavailable
                    }
                    try await verifyVOD(source)
                    let config = AVAssetDownloadConfiguration(asset: asset, title: records.first { $0.id == id }?.post.title.english ?? "30nama")
                    if source.adaptive && source.height > 0 {
                        let variants = try await asset.load(.variants)
                        let choices = variants.filter { Int($0.videoAttributes?.presentationSize.height ?? 0) == source.height }
                        let targetBitrate = Double(source.bandwidth)
                        func bitrateDistance(_ variant: AVAssetVariant) -> Double {
                            abs((variant.peakBitRate ?? variant.averageBitRate ?? 0) - targetBitrate)
                        }
                        let match = choices.min { bitrateDistance($0) < bitrateDistance($1) }
                        guard let match else { throw ProviderError.unavailable }
                        config.primaryContentConfiguration.variantQualifiers = [AVAssetVariantQualifier(variant: match)]
                    }
                    guard let session = session(hls: true, wifiOnly: wifiOnly) as? AVAssetDownloadURLSession else {
                        throw ProviderError.unavailable
                    }
                    task = session.makeAssetDownloadTask(downloadConfiguration: config)
                }
                if Task.isCancelled || !records.contains(where: { $0.id == id }) { task.cancel(); return }
                task.taskDescription = id.uuidString
                track(task, id: id)
                update(id) { $0.status = .downloading; $0.error = nil }
                task.resume()
                queueSubtitles(id, urls: episode.subtitles(for: source), wifiOnly: wifiOnly)
            } catch is CancellationError {} catch {
                fail(id, "This video is unavailable for offline saving. Retry or choose a different quality.")
            }
        }
    }

    private func verifyVOD(_ source: MediaSource) async throws {
        let url = source.manifestVariantURL ?? source.url
        let playlist = try await ManifestInspector.boundedText(url)
        if playlist.contains("#EXT-X-STREAM-INF") {
            let variants = ManifestInspector.variants(playlist, source: source)
            guard let best = variants.first?.manifestVariantURL, best != url else { throw ProviderError.invalidResponse }
            let media = try await ManifestInspector.boundedText(best)
            guard media.contains("#EXT-X-ENDLIST") || media.contains("#EXT-X-PLAYLIST-TYPE:VOD") else { throw ProviderError.unavailable }
        } else {
            guard playlist.contains("#EXT-X-ENDLIST") || playlist.contains("#EXT-X-PLAYLIST-TYPE:VOD") else { throw ProviderError.unavailable }
        }
    }

    private func queueSubtitles(_ id: UUID, urls: [String: URL], wifiOnly: Bool) {
        for (language, url) in urls where ["en", "fa"].contains(language) {
            guard url.scheme == "https", subtitleTasks[id]?[language] == nil else { continue }
            let task = session(hls: false, wifiOnly: wifiOnly).downloadTask(with: url)
            task.taskDescription = "subtitle:" + id.uuidString + ":" + language
            subtitleTasks[id, default: [:]][language] = task
            task.resume()
        }
    }

    private func storeSubtitle(_ id: UUID, language: String, location: URL) {
        guard records.contains(where: { $0.id == id }), let path = DownloadPaths.relative(location) else {
            try? FileManager.default.removeItem(at: location)
            return
        }
        update(id) { $0.subtitlePaths[language] = path }
    }

    private func track(_ task: URLSessionTask, id: UUID) {
        tasks[id] = task
        progressObservers[id] = task.progress.observe(\.fractionCompleted, options: [.initial, .new]) { [weak self] progress, _ in
            let fraction = progress.fractionCompleted
            Task { @MainActor in self?.progress(id, fraction: fraction) }
        }
    }

    private func progress(_ id: UUID, fraction: Double) {
        guard fraction.isFinite, let index = records.firstIndex(where: { $0.id == id }),
              records[index].status == .downloading || records[index].status == .paused else { return }
        let value = min(1, max(0, fraction))
        records[index].progress = value
        if abs(value - (savedProgress[id] ?? 0)) >= 0.05 {
            savedProgress[id] = value; save()
        }
    }

    func pause(_ id: UUID) {
        guard let task = tasks[id], task.state == .running else { return }
        task.suspend()
        if let subtitles = subtitleTasks[id] {
            for subtitle in subtitles.values where subtitle.state == .running { subtitle.suspend() }
        }
        update(id) { $0.status = .paused }
    }

    func pause(scope: String) {
        for record in forScope(scope) {
            preparation[record.id]?.cancel()
            if record.status == .preparing {
                preparation[record.id]?.cancel()
                fail(record.id, "Sign in again to retry this download.")
            } else if record.status == .downloading { pause(record.id) }
            if let subtitles = subtitleTasks[record.id] {
                for subtitle in subtitles.values where subtitle.state == .running { subtitle.suspend() }
            }
        }
    }

    func resume(_ id: UUID) {
        guard let task = tasks[id], task.state == .suspended else { return }
        update(id) { $0.status = .downloading }
        task.resume()
        if let subtitles = subtitleTasks[id] {
            for subtitle in subtitles.values where subtitle.state == .suspended { subtitle.resume() }
        }
    }

    func retry(_ record: DownloadRecord, store: AppStore, wifiOnly: Bool) async {
        guard record.scope == (store.session?.scope ?? "guest"), !record.available,
              let current = records.first(where: { $0.id == record.id }), current.status == .failed || current.status == .ready else { return }
        update(record.id) { $0.status = .preparing; $0.error = nil }
        do {
            let catalogue = try await store.playback(record.post)
            guard record.scope == (store.session?.scope ?? "guest") else { throw ProviderError.sessionChanged }
            guard let episode = catalogue.episodes.first(where: { $0.id == record.episodeID || ($0.season == record.season && $0.number == record.episode) }),
                  episode.sources.contains(where: \.fromDownload) else { throw ProviderError.unavailable }
            let sources = await ManifestInspector.inspect(episode.sources)
            guard let source = sources.first(where: record.matches) else { throw ProviderError.unavailable }
            if let url = current.localURL { try? FileManager.default.removeItem(at: url) }
            update(record.id) { $0.path = nil; $0.progress = 0 }
            prepare(record.id, episode: episode, source: source, all: catalogue.episodes, wifiOnly: wifiOnly)
        } catch { fail(record.id, "Could not refresh this download. Check your connection and account.") }
    }

    func remove(_ selected: [DownloadRecord]) {
        error = nil
        for record in selected { remove(record) }
    }

    func remove(_ record: DownloadRecord) {
        preparation[record.id]?.cancel(); preparation[record.id] = nil
        tasks.removeValue(forKey: record.id)?.cancel()
        if let subtitles = subtitleTasks.removeValue(forKey: record.id) {
            for task in subtitles.values { task.cancel() }
        }
        progressObservers.removeValue(forKey: record.id)?.invalidate()
        finished.remove(record.id); validating.remove(record.id)
        if let url = record.localURL {
            do { if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) } }
            catch {
                self.error = "Could not remove the saved video."
                if record.status != .ready { fail(record.id, "This download was stopped but its file could not be removed.") }
                return
            }
        }
        try? FileManager.default.removeItem(at: DownloadPaths.folder(record.id))
        records.removeAll { $0.id == record.id }
        save()
    }

    func playback(_ record: DownloadRecord, store: AppStore) -> PlaybackRequest? {
        guard record.scope == (store.session?.scope ?? "guest"), record.available else { return nil }
        let episodes = forScope(record.scope).filter { $0.post.id == record.post.id && $0.available }
            .compactMap { $0.localEpisode() }
            .sorted { lhs, rhs in
                lhs.season == rhs.season ? lhs.number.localizedStandardCompare(rhs.number) == .orderedAscending
                    : lhs.season.localizedStandardCompare(rhs.season) == .orderedAscending
            }
        guard let index = episodes.firstIndex(where: { $0.id == record.episodeID || ($0.number == record.episode && $0.season == record.season) }) else { return nil }
        let position = store.place(record.post, episodes[index])
        return PlaybackRequest(post: record.post, catalogue: PlaybackCatalogue(offlineEpisodes: episodes), index: index, position: position, offline: true)
    }

    private func setLocation(_ id: UUID, url: URL) {
        guard records.contains(where: { $0.id == id }) else {
            // Deleted while the download was finishing.
            try? FileManager.default.removeItem(at: url)
            try? FileManager.default.removeItem(at: DownloadPaths.folder(id))
            return
        }
        guard let path = DownloadPaths.relative(url) else { fail(id, "The offline video location was invalid."); return }
        update(id) { $0.path = path }
        if finished.contains(id) { validate(id) }
    }

    private func validate(_ id: UUID) {
        guard validating.insert(id).inserted else { return }
        guard let record = records.first(where: { $0.id == id }), let url = record.localURL else {
            validating.remove(id); return
        }
        update(id) { $0.status = .validating }
        Task {
            defer { validating.remove(id); finished.remove(id) }
            let playable: Bool
            if record.container == "MKV" || record.container == "AVI" {
                playable = await VLCEngine.verifyLocalVideo(url)
            } else {
                let asset = AVURLAsset(url: url)
                let native = (try? await asset.load(.isPlayable)) == true
                if record.container == "HLS" { playable = native && asset.assetCache?.isPlayableOffline == true }
                else if native { playable = true }
                else { playable = await VLCEngine.verifyLocalVideo(url) }
            }
            if playable {
                update(id) { $0.status = .ready; $0.progress = 1; $0.error = nil }
            } else { fail(id, "The downloaded video could not be verified for offline playback.") }
        }
    }

    private func complete(_ id: UUID, failed: Bool) {
        tasks.removeValue(forKey: id)
        progressObservers.removeValue(forKey: id)?.invalidate()
        guard records.contains(where: { $0.id == id }) else { return }
        if failed { fail(id, "Download interrupted. Retry when connected.") }
        else { finished.insert(id); validate(id) }
    }

    private func fail(_ id: UUID, _ message: String) {
        update(id) { $0.status = .failed; $0.error = message }
    }

    private func update(_ id: UUID, _ action: (inout DownloadRecord) -> Void) {
        guard let index = records.firstIndex(where: { $0.id == id }) else { return }
        action(&records[index])
        save()
    }

    private func save() {
        do {
            try DownloadPaths.prepare(DownloadPaths.root)
            try JSONEncoder().encode(records).write(to: DownloadPaths.manifest, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch { self.error = "Could not save download information." }
    }

    func backgroundEvents(_ identifier: String, completion: @escaping () -> Void) {
        backgroundCompletions[identifier] = completion
        _ = allSessions()
    }
}

extension OfflineDownloads: URLSessionDownloadDelegate, AVAssetDownloadDelegate {
    nonisolated func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        if let (id, language) = Self.subtitleID(downloadTask) {
            guard let response = downloadTask.response as? HTTPURLResponse, (200..<300).contains(response.statusCode),
                  response.mimeType?.contains("text/html") != true,
                  let values = try? location.resourceValues(forKeys: [.fileSizeKey]),
                  (values.fileSize ?? 0) <= 4_194_304,
                  let data = try? Data(contentsOf: location), let text = SubtitleCue.text(data),
                  !SubtitleCue.parse(text).isEmpty else { return }
            let folder = DownloadPaths.folder(id)
            let destination = folder.appending(path: language + ".vtt")
            do {
                try DownloadPaths.prepare(folder)
                try text.write(to: destination, atomically: true, encoding: .utf8)
                Task { @MainActor in self.storeSubtitle(id, language: language, location: destination) }
            } catch {}
            return
        }
        guard let id = Self.id(downloadTask) else { return }
        let ext = downloadTask.originalRequest?.url?.pathExtension.lowercased() ?? ""
        guard ["mp4", "m4v", "mov", "mkv", "avi"].contains(ext),
              let response = downloadTask.response as? HTTPURLResponse, (200..<300).contains(response.statusCode),
              response.mimeType?.contains("text/html") != true,
              let url = try? DownloadPaths.moveFile(location, id: id, ext: ext) else {
            Task { @MainActor in self.fail(id, "The downloaded file was incomplete or invalid.") }
            return
        }
        Task { @MainActor in self.setLocation(id, url: url) }
    }

    nonisolated func urlSession(_ session: URLSession, assetDownloadTask: AVAssetDownloadTask, willDownloadTo location: URL) {
        guard let id = Self.id(assetDownloadTask) else { return }
        Task { @MainActor in self.setLocation(id, url: location) }
    }

    nonisolated func urlSession(_ session: URLSession, assetDownloadTask: AVAssetDownloadTask, didFinishDownloadingTo location: URL) {
        guard let id = Self.id(assetDownloadTask) else { return }
        Task { @MainActor in self.setLocation(id, url: location) }
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if let (id, language) = Self.subtitleID(task) {
            Task { @MainActor in
                self.subtitleTasks[id]?.removeValue(forKey: language)
                if self.subtitleTasks[id]?.isEmpty == true { self.subtitleTasks[id] = nil }
            }
            return
        }
        guard let id = Self.id(task) else { return }
        let failed = error != nil
        Task { @MainActor in self.complete(id, failed: failed) }
    }

    nonisolated func urlSessionDidFinishEvents(forBackgroundURLSession session: URLSession) {
        guard let id = session.configuration.identifier else { return }
        Task { @MainActor in self.backgroundCompletions.removeValue(forKey: id)?() }
    }
}

@MainActor
final class DownloadAppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, handleEventsForBackgroundURLSession identifier: String, completionHandler: @escaping () -> Void) {
        OfflineDownloads.shared.backgroundEvents(identifier, completion: completionHandler)
    }
}
