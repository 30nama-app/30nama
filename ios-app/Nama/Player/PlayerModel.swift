import SwiftUI
import AVFoundation

struct PlaybackRequest: Identifiable {
    let id = UUID()
    let post: Post
    let catalogue: PlaybackCatalogue
    let index: Int
    let position: Double
    var offline: Bool = false
    /// A quality chosen on the title page, for this playback only.
    var source: MediaSource? = nil
}

@MainActor
final class PlayerModel: ObservableObject {
    let post: Post
    let store: AppStore
    let offline: Bool
    let nativeEngine = NativeEngine()
    lazy var vlcEngine = VLCEngine()
    @Published private(set) var engineKind: PlayerEngineKind = .native
    var engine: any MediaEngine { engineKind == .native ? nativeEngine : vlcEngine }
    @Published var episodes: [Episode]
    @Published var index: Int
    @Published var sources: [MediaSource] = []
    @Published var selected: MediaSource?
    @Published var elapsed: Double = 0
    @Published var duration: Double = 0
    /// The second up to which the film is downloaded.
    var buffered: Double { ready.seconds > 0 ? elapsed + ready.seconds : 0 }
    @Published private(set) var ready = Ready()
    /// Set while the film waits until this many seconds are ready.
    @Published private(set) var goal: Double?
    @Published var actualHeight = 0
    @Published var loading = true
    @Published var waiting = false
    @Published var paused = false
    @Published var problem: String?
    @Published var subtitleText = ""
    @Published var subtitleError: String?
    @Published var importedSubtitleName: String?
    @Published var speed: Float = 1
    @Published var subtitle = ""
    @Published var offset: Double = 0
    @Published var audioTracks: [MediaTrack] = []
    @Published var embeddedTracks: [MediaTrack] = []
    @Published var activeAudio = ""
    @Published var partial: Bool
    private var track = SubtitleTrack()
    private var importedTrack: SubtitleTrack?
    private var skippedSegments = Set<Double>()
    private var loadTask: Task<Void, Never>?
    private var subtitleTask: Task<Void, Never>?
    private var ticker: Task<Void, Never>?
    private var lastReport = Date.distantPast
    private var generation = UUID()
    private var ended = false
    private let initialPosition: Double
    private var pendingPosition: Double = 0
    private var wantPlaying = true
    private var closed = false
    private var attempted = Set<String>()
    private var automaticSource = true
    private var wanted: MediaSource?
    private var fetched: Date
    private var autoRefreshed = false
    private var checkTask: Task<Void, Never>?
    private var choicesTask: Task<Void, Never>?
    private var observers: [Task<Void, Never>] = []
    /// Direct files whose embedded episode was already checked, keyed by source.
    private var verified: [String: MediaSource] = [:]
    private var brokenDownloads = Set<String>()
    private var opened = Date.distantPast
    private var resumeAfterInterruption = false
    private var ticks = 0
    private var goalEnds = Date.distantPast, goalLast = Date.distantPast, goalNext = PlayerModel.shortest, calm = Date.distantPast
    private static let shortest = 20.0, longest = 60.0

    init(_ request: PlaybackRequest, store: AppStore) {
        post = request.post
        offline = request.offline
        episodes = request.catalogue.episodes
        index = request.index
        initialPosition = request.position
        wanted = request.source
        partial = request.catalogue.partial
        fetched = request.catalogue.fetched
        self.store = store
        subtitle = UserDefaults.standard.string(forKey: "subtitle-language") ?? "off"
    }
    var episode: Episode { episodes[index] }
    var playingDownload: Bool { selected?.url.isFileURL == true }
    /// The copy saved on this device, which is always played before any stream.
    private var savedSource: MediaSource? {
        guard !brokenDownloads.contains(episode.id) else { return nil }
        return OfflineDownloads.shared.saved(scope: store.session?.scope ?? "guest", post: post, episode: episode,
                                             only: episodes.count == 1)?.localSource
    }
    var highest: MediaSource? { best(of: sources) }
    /// What a title starts with: the highest, unless Settings says otherwise.
    private var starting: MediaSource? { best(of: StartQuality.current.order(sources)) }
    private func best(of sources: [MediaSource]) -> MediaSource? {
        guard let best = MediaSource.preferred(sources, mix: AudioMix(rawValue: UserDefaults.standard.string(forKey: "preferred-audio-mix") ?? "")) else { return nil }
        if let selected, let current = sources.first(where: { $0.id == selected.id }), current.supported, current.sameRendition(as: best) { return current }
        return best
    }
    var availableSubtitles: [String: URL] { episode.subtitles(for: selected) }
    var availableMixes: [MediaSource] {
        guard let selected else { return [] }
        var seen = Set<AudioMix>()
        return sources.filter { source in
            guard source.supported, source.sameRendition(as: selected), let mix = source.mix else { return false }
            return seen.insert(mix).inserted
        }
    }
    private var offsetKey: String {
        let base = "subtitle-offset:" + post.id + ":" + episode.id
        guard let selected, selected.direct else { return base }
        let identity = selected.downloadID.nilIfEmpty ?? selected.url.lastPathComponent
        return base + ":file:" + identity
    }
    var skip: (String, Double)? {
        if elapsed >= episode.introStart && elapsed < episode.introEnd - 1 { return (store.tr("Skip Intro", "رد کردن مقدمه"), episode.introEnd) }
        if elapsed >= episode.recapStart && elapsed < episode.recapEnd - 1 { return (store.tr("Skip Recap", "رد کردن خلاصه"), episode.recapEnd) }
        return nil
    }
    func begin() {
        guard ticker == nil, !closed else { return }
        activateAudio()
        observeAudioSession()
        start(index, position: initialPosition, refresh: false)
        ticker = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(250))
                guard let self, !Task.isCancelled else { return }
                tick()
            }
        }
    }
    private func activateAudio() {
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
    }

    /// Calls, alarms and unplugged headphones pause playback and keep the controls in step with it.
    private func observeAudioSession() {
        observers.append(Task { [weak self] in
            for await note in NotificationCenter.default.notifications(named: AVAudioSession.interruptionNotification) {
                guard let self else { return }
                let type = (note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt).flatMap(AVAudioSession.InterruptionType.init)
                if type == .began {
                    resumeAfterInterruption = wantPlaying
                    setPlaying(false)
                } else if type == .ended, resumeAfterInterruption {
                    resumeAfterInterruption = false
                    let raw = note.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
                    if AVAudioSession.InterruptionOptions(rawValue: raw).contains(.shouldResume) {
                        activateAudio()
                        setPlaying(true)
                    }
                }
            }
        })
        observers.append(Task { [weak self] in
            for await note in NotificationCenter.default.notifications(named: AVAudioSession.routeChangeNotification) {
                guard let self else { return }
                let reason = (note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt).flatMap(AVAudioSession.RouteChangeReason.init)
                if reason == .oldDeviceUnavailable { setPlaying(false) }
            }
        })
    }

    private func setPlaying(_ value: Bool) {
        guard !closed, wantPlaying != value else { return }
        wantPlaying = value
        paused = !value
        goal = nil // pausing, and playing again, ends the wait
        guard !loading, problem == nil else { return }
        if value { engine.play(speed: speed) } else { engine.pause(); report(final: true) }
    }

    /// VLC cannot draw in the background, so it pauses there. AVPlayer manages this itself.
    func enteredBackground() {
        report(final: true)
        if engineKind == .vlc { setPlaying(false) }
    }

    func start(_ next: Int, position: Double = 0, refresh: Bool = true) {
        guard episodes.indices.contains(next), !closed else { return }
        if !loading { report(final: true) }
        loadTask?.cancel()
        subtitleTask?.cancel(); checkTask?.cancel(); choicesTask?.cancel(); choicesTask = nil
        generation = UUID()
        let current = generation
        engine.stop()
        index = next
        selected = nil
        sources = []
        attempted.removeAll()
        automaticSource = true
        autoRefreshed = false
        problem = nil
        loading = true
        elapsed = position
        pendingPosition = position
        duration = 0
        ready = Ready()
        goalNext = Self.shortest
        ended = false
        wantPlaying = true
        paused = false
        track = SubtitleTrack(); subtitleText = ""
        importedTrack = nil; importedSubtitleName = nil
        skippedSegments.removeAll()
        if subtitle == "imported" { subtitle = UserDefaults.standard.string(forKey: "subtitle-language") ?? "off" }
        offset = UserDefaults.standard.double(forKey: "subtitle-offset:" + post.id + ":" + episode.id)
        let wanted = wanted
        self.wanted = nil
        loadTask = Task { [weak self] in
            guard let self else { return }
            if wanted == nil, let saved = savedSource {
                sources = [saved]
                await open(saved, position: position, generation: current)
                return
            }
            if refresh && !offline && (partial || Date().timeIntervalSince(fetched) >= 300) {
                let requested = episode
                if let fresh = try? await store.playback(post), generation == current, !Task.isCancelled,
                   let match = fresh.episodes.firstIndex(where: { $0.sameEpisode(as: requested) }) {
                    episodes = fresh.episodes; index = match; partial = fresh.partial; fetched = fresh.fetched
                }
            }
            guard generation == current, !Task.isCancelled, !closed else { return }
            let choices = await compatibleSources(episode.sources)
            guard !Task.isCancelled, generation == current else { return }
            sources = choices
            let chosen = wanted.flatMap { wanted in choices.first { $0.supported && $0.id == wanted.id } ?? choices.first { $0.supported && $0.sameKind(as: wanted) } }
            automaticSource = chosen == nil
            guard let best = chosen ?? starting else {
                problem = store.tr("30nama returned no compatible playback sources for this episode.", "منبع سازگار برای پخش این قسمت موجود نیست.")
                loading = false
                return
            }
            await open(best, position: position, generation: current)
        }
    }
    /// A downloaded title plays without contacting 30nama. Its stream choices load only when Quality is opened.
    func loadStreamChoices() {
        guard !closed, !offline, playingDownload, choicesTask == nil, let saved = selected else { return }
        let id = episode.id, remote = episode.sources.filter { !$0.url.isFileURL }
        choicesTask = Task {
            let choices = await compatibleSources(remote)
            guard !Task.isCancelled, !closed, episode.id == id else { return }
            sources = [saved] + choices
        }
    }

    private func compatibleSources(_ choices: [MediaSource]) async -> [MediaSource] {
        NativeCompatibility.ranked(await ManifestInspector.inspect(choices))
    }
    private func preferredEngine(for source: MediaSource) -> PlayerEngineKind {
        source.engine(preference: UserDefaults.standard.string(forKey: "player-engine") ?? "auto")
    }

    private func attemptKey(_ source: MediaSource, _ kind: PlayerEngineKind) -> String {
        source.id + "|" + kind.rawValue
    }

    private func open(_ source: MediaSource, position: Double, generation current: UUID,
                      forcedEngine: PlayerEngineKind? = nil) async {
        guard !closed, !Task.isCancelled, generation == current else { return }
        let kind = forcedEngine ?? preferredEngine(for: source)
        attempted.insert(attemptKey(source, kind))
        let priorAudio = audioTracks.first { $0.id == activeAudio }?.name
        let priorSubtitle = embeddedTracks.first { "embedded:" + $0.id == subtitle }?.name
        checkTask?.cancel()
        if kind != engineKind { engine.stop(); engineKind = kind }
        activateAudio()
        let activeEngine = engine
        selected = source
        offset = UserDefaults.standard.object(forKey: offsetKey) == nil
            ? UserDefaults.standard.double(forKey: "subtitle-offset:" + post.id + ":" + episode.id)
            : UserDefaults.standard.double(forKey: offsetKey)
        loading = true
        waiting = false
        goal = nil
        pendingPosition = position
        problem = nil
        let item = episode
        let catalogue = episodes
        do {
            // Check the file's embedded episode while it opens, so the check never delays playback.
            if verified[source.id] == nil && source.direct && !source.url.isFileURL {
                checkTask = Task { [weak self] in
                    let result = await EpisodeFileInspector.resolve(source, episode: item, all: catalogue)
                    guard !Task.isCancelled else { return }
                    self?.checked(source, result: result, position: position, generation: current)
                }
            }
            try await activeEngine.load(verified[source.id] ?? source, at: position)
            guard !Task.isCancelled, generation == current, !closed else { return }
            audioTracks = activeEngine.audio
            embeddedTracks = activeEngine.subtitles
            if let priorAudio, let track = audioTracks.first(where: { $0.name == priorAudio }) {
                activeEngine.selectAudio(track.id)
            }
            activeAudio = activeEngine.selectedAudio
            if let priorSubtitle, let track = embeddedTracks.first(where: { $0.name == priorSubtitle }) {
                subtitle = "embedded:" + track.id
            }
            loading = false
            opened = Date()
            calm = Date().addingTimeInterval(4)
            lastReport = Date()
            if wantPlaying { activeEngine.play(speed: speed) }
            else { activeEngine.pause() }
            paused = !wantPlaying
            chooseSubtitle(subtitle)
        } catch NativeMediaError.noPlayableAudio {
            guard !Task.isCancelled, generation == current, !closed else { return }
            if source.mix != .stereo, let stereo = sources.first(where: {
                $0.supported && $0.sameRendition(as: source) && $0.mix == .stereo &&
                !attempted.contains(attemptKey($0, preferredEngine(for: $0)))
            }) {
                await open(stereo, position: position, generation: current)
            } else {
                await recover(source, position: position, generation: current,
                              message: store.tr("This source has no playable audio.", "صدای این منبع قابل پخش نیست."))
            }
        } catch {
            guard !Task.isCancelled, generation == current, !closed else { return }
            await recover(source, position: position, generation: current,
                          message: store.tr("The selected source could not play.", "پخش این منبع ممکن نیست."))
        }
    }

    private func checked(_ source: MediaSource, result: MediaSource?, position: Double, generation current: UUID) {
        guard generation == current, !closed, selected?.id == source.id else { return }
        if let result, result.url == source.url { verified[source.id] = result; return }
        // The provider linked a different episode under this name.
        loadTask?.cancel()
        generation = UUID()
        let next = generation
        engine.stop()
        loading = true
        waiting = false
        if let result {
            verified[source.id] = result
            loadTask = Task { await open(source, position: position, generation: next) }
        } else {
            attempted.insert(attemptKey(source, .native)); attempted.insert(attemptKey(source, .vlc))
            pendingPosition = position
            loadTask = Task { await recover(source, position: position, generation: next,
                message: store.tr("This source contains a different episode.", "این منبع قسمت دیگری است.")) }
        }
    }

    private func recover(_ source: MediaSource, position: Double, generation current: UUID, message: String) async {
        guard generation == current, !closed, !Task.isCancelled else { return }
        let alternativeEngine: PlayerEngineKind = engineKind == .native ? .vlc : .native
        let canSwitch = alternativeEngine == .vlc ? source.vlcSupported : source.nativeSupported
        if canSwitch && !attempted.contains(attemptKey(source, alternativeEngine)) {
            await open(source, position: position, generation: current, forcedEngine: alternativeEngine)
            return
        }
        if source.url.isFileURL && !offline {
            // The saved copy is unreadable, so fall back to streaming this episode.
            brokenDownloads.insert(episode.id)
            start(index, position: position)
            return
        }
        // Retry alternatives of equal or greater resolution, as the TV app does.
        // A slow connection must never silently reduce quality.
        if automaticSource, attempted.count < 6, let next = StartQuality.current.order(sources).first(where: {
            $0.supported && $0.height >= source.height && !attempted.contains(attemptKey($0, preferredEngine(for: $0)))
        }) {
            await open(next, position: position, generation: current)
            return
        }
        // Stream links expire. Ask for new ones once before showing an error.
        if !offline, !autoRefreshed, Date().timeIntervalSince(fetched) > 60 {
            autoRefreshed = true
            pendingPosition = position
            loading = true
            retry()
            return
        }
        loading = false
        waiting = false
        problem = message + " " + store.tr("Retry or select a different quality.", "دوباره تلاش کنید یا کیفیت دیگری انتخاب کنید.")
    }

    func select(_ source: MediaSource) {
        guard !closed, source.supported, source.id != selected?.id || problem != nil else { return }
        let position = loading || problem != nil ? pendingPosition : engine.time
        if !loading && problem == nil { report(final: true) }
        loadTask?.cancel()
        generation = UUID()
        attempted.removeAll()
        automaticSource = false
        let current = generation
        loadTask = Task { await open(source, position: position, generation: current) }
    }

    func switchEngine(_ kind: PlayerEngineKind) {
        guard let source = selected, kind != engineKind,
              kind == .native ? source.nativeSupported : source.vlcSupported else { return }
        let position = problem == nil && !loading ? engine.time : pendingPosition
        loadTask?.cancel()
        generation = UUID()
        attempted.removeAll()
        automaticSource = false
        let current = generation
        loadTask = Task { await open(source, position: position, generation: current, forcedEngine: kind) }
    }

    func retry() {
        guard !closed else { return }
        let previous = selected
        let position = problem == nil && !loading ? elapsed : pendingPosition
        let old = episode
        loadTask?.cancel()
        generation = UUID()
        attempted.removeAll()
        let current = generation
        loading = true
        waiting = false
        problem = nil
        if offline || previous?.url.isFileURL == true {
            if let source = previous ?? starting {
                loadTask = Task { await open(source, position: position, generation: current) }
            } else { loading = false; problem = store.tr("The downloaded file is unavailable.", "فایل دانلود شده در دسترس نیست.") }
            return
        }
        loadTask = Task {
            do {
                let fresh = try await store.playback(post)
                guard generation == current, !Task.isCancelled, !closed else { return }
                guard let freshIndex = fresh.episodes.firstIndex(where: { $0.sameEpisode(as: old) }) else {
                    loading = false
                    problem = store.tr("30nama no longer returned this episode. Choose an episode again.", "این قسمت دیگر در پاسخ موجود نیست. قسمت دیگری انتخاب کنید.")
                    return
                }
                episodes = fresh.episodes; index = freshIndex; partial = fresh.partial; fetched = fresh.fetched
                verified.removeAll()
                let inspected = await compatibleSources(episode.sources)
                guard generation == current, !Task.isCancelled, !closed else { return }
                sources = inspected
                let match = automaticSource ? nil : inspected.first { source in source.supported && previous.map(source.sameKind) == true }
                guard let source = match ?? starting else {
                    loading = false
                    problem = store.tr("30nama returned sources that neither player can open.", "منابع موجود با پخش‌کننده‌ها سازگار نیستند.")
                    return
                }
                await open(source, position: position, generation: current)
            } catch {
                guard generation == current, !Task.isCancelled, !closed else { return }
                problem = (error as? ProviderError)?.localizedDescription ??
                    store.tr("Could not contact 30nama to refresh these sources.", "دسترسی به ۳۰نما برای به‌روزرسانی منابع ممکن نیست.")
                loading = false
            }
        }
    }
    func selectAudio(_ id: String) { engine.selectAudio(id); activeAudio = engine.selectedAudio }
    func chooseSubtitle(_ id: String) {
        subtitleTask?.cancel()
        subtitle = id
        track = SubtitleTrack(); subtitleText = ""; subtitleError = nil
        if id == "imported" {
            engine.selectSubtitle("")
            track = importedTrack ?? SubtitleTrack()
            return
        }
        if id.hasPrefix("embedded:") {
            engine.selectSubtitle(String(id.dropFirst("embedded:".count)))
            return
        }
        engine.selectSubtitle("")
        if ["off", "fa", "en"].contains(id) { UserDefaults.standard.set(id, forKey: "subtitle-language") }
        guard let url = availableSubtitles[id] else { return }
        subtitleTask = Task {
            let text: String?
            if url.isFileURL {
                text = (try? Data(contentsOf: url)).flatMap(SubtitleCue.text)
            } else { text = try? await ManifestInspector.boundedText(url, limit: 4_194_304) }
            if let text, !Task.isCancelled {
                track = SubtitleTrack(SubtitleCue.parse(text))
                if track.isEmpty { subtitleError = store.tr("No subtitle cues found", "زیرنویس خالی است") }
            } else if !Task.isCancelled {
                subtitleError = store.tr("Subtitle unavailable", "زیرنویس در دسترس نیست")
            }
        }
    }
    func importSubtitle(_ url: URL) {
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }
        do {
            let values = try url.resourceValues(forKeys: [.fileSizeKey])
            guard (values.fileSize ?? 0) <= 4_194_304, let text = SubtitleCue.text(try Data(contentsOf: url)) else {
                throw ProviderError.invalidResponse
            }
            let parsed = SubtitleTrack(SubtitleCue.parse(text))
            guard !parsed.isEmpty else { throw ProviderError.invalidResponse }
            importedTrack = parsed
            importedSubtitleName = url.lastPathComponent
            chooseSubtitle("imported")
        } catch { subtitleError = store.tr("Could not read this subtitle file.", "خواندن فایل زیرنویس ممکن نیست.") }
    }
    func setOffset(_ value: Double) {
        offset = value
        UserDefaults.standard.set(value, forKey: offsetKey)
    }
    func toggle() {
        guard !loading else { return }
        if ended { start(index); return }
        setPlaying(!wantPlaying)
    }
    func changeSpeed(_ value: Float) { speed = value; if wantPlaying && !loading { engine.play(speed: value) } }
    func seek(_ value: Double) {
        guard !loading else { return }
        let value = max(0, duration > 0 ? min(duration, value) : value)
        if ended { start(index, position: value); return }
        elapsed = value
        if goal != nil { release() }
        calm = Date().addingTimeInterval(4); goalNext = Self.shortest
        Task { await engine.seek(value); report(final: true) }
    }

    /// The download is slower than the film. One longer wait is better than a stop every few seconds, and each further
    /// one is longer. The same rule as on the TV. Apple's player already waits like this by itself, and while it is paused
    /// it does not tell how much it has.
    private func holdIfNeeded(_ stalled: Bool) {
        guard engineKind == .vlc, goal == nil, stalled, wantPlaying, ready.helped, Date() >= calm,
              Double(ready.bytes) <= max(8_388_608, ready.need * 2), elapsed + ready.seconds < duration - 1 else { return }
        if Date().timeIntervalSince(goalLast) > 300 { goalNext = Self.shortest }
        // Not more than fits, and not beyond the end of the film.
        goal = min(goalNext, Double(ready.limit) * 0.8 / ready.need, duration - elapsed)
        goalNext = min(Self.longest, goalNext + 20)
        goalEnds = Date().addingTimeInterval(90)
        engine.pause()
    }
    private func release() {
        goal = nil
        goalLast = Date(); calm = Date().addingTimeInterval(8)
        if wantPlaying { engine.play(speed: speed) }
    }
    private func tick() {
        guard !closed, !loading, problem == nil else { return }
        if engine.failure {
            pendingPosition = elapsed
            if let selected {
                loading = true
                let current = generation
                if Date().timeIntervalSince(opened) > 10 {
                    // It was playing, so the connection dropped. Reopen it at the same position.
                    attempted.removeAll()
                    let kind = engineKind, position = pendingPosition
                    loadTask = Task { await open(selected, position: position, generation: current, forcedEngine: kind) }
                    return
                }
                loadTask = Task { await recover(selected, position: pendingPosition, generation: current,
                    message: store.tr("Playback stopped.", "پخش متوقف شد.")) }
            } else { problem = store.tr("Playback stopped.", "پخش متوقف شد.") }
            return
        }
        // Publish only real changes. Redrawing the whole player four times a second made it stutter.
        let time = engine.time, length = engine.duration, height = engine.actualHeight, stalled = !paused && goal == nil && engine.buffering
        if abs(elapsed - time) >= 0.05 { elapsed = time }
        if duration != length { duration = length }
        if actualHeight != height { actualHeight = height }
        if waiting != (stalled || goal != nil) { waiting = stalled || goal != nil }
        keepAwake(!paused)
        ticks += 1
        if ticks % 8 == 0 { refreshTracks() }
        if ticks % 4 == 0 {
            let now = engine.readAhead(waiting: goal != nil)
            if abs(ready.seconds - now.seconds) >= 1 || ready.helped != now.helped || abs(ready.speed - now.speed) > now.need * 0.02 { ready = now }
            if let goal {
                if !now.helped || now.seconds >= goal || elapsed + now.seconds >= duration - 1 || Date() > goalEnds { release() }
            } else { holdIfNeeded(stalled) }
        }
        let text = track.text(at: elapsed - offset)
        if subtitleText != text { subtitleText = text }
        if UserDefaults.standard.bool(forKey: "auto-skip"), engine.playing,
           let skip, skippedSegments.insert(skip.1).inserted { seek(skip.1) }
        if Date().timeIntervalSince(lastReport) >= 10 && !paused { report(final: false) }
        if (engine.ended || (duration > 0 && elapsed >= duration - 0.5)) && !ended {
            ended = true
            report(final: true)
            if UserDefaults.standard.object(forKey: "autoplay") as? Bool ?? true, index + 1 < episodes.count { start(index + 1) }
            else { paused = true; wantPlaying = false; keepAwake(false) }
        }
    }
    private func keepAwake(_ value: Bool) {
        if UIApplication.shared.isIdleTimerDisabled != value { UIApplication.shared.isIdleTimerDisabled = value }
    }
    private func refreshTracks() {
        if audioTracks.map(\.id) != engine.audio.map(\.id) { audioTracks = engine.audio; activeAudio = engine.selectedAudio }
        if embeddedTracks.map(\.id) != engine.subtitles.map(\.id) { embeddedTracks = engine.subtitles }
    }
    func report(final: Bool) {
        guard !loading, engine.duration > 0 else { return }
        lastReport = Date()
        // A series counts as watched after its last episode; a download or a partial list cannot tell which one that is.
        let last = !post.isSeries || (!offline && !partial && index == episodes.count - 1)
        store.report(post: post, episode: episode, time: engine.time, duration: engine.duration, final: final, offline: offline, last: last)
    }
    func close() {
        guard !closed else { return }
        closed = true
        report(final: true)
        // Left during the credits of the last episode: the series is done.
        if post.isSeries, !loading, !offline, !partial, index == episodes.count - 1, engine.duration > 0, engine.time / engine.duration >= 0.9, !store.isWatched(post.id) { store.setWatched(post, true) }
        generation = UUID()
        loadTask?.cancel(); subtitleTask?.cancel(); ticker?.cancel(); checkTask?.cancel(); choicesTask?.cancel()
        observers.forEach { $0.cancel() }
        keepAwake(false)
        let active = engine
        // Let the presentation dismiss even if the decoder is still opening a network file.
        Task { @MainActor in await Task.yield(); active.stop() }
    }
}

extension AppStore {
    func playback(_ post: Post) async throws -> PlaybackCatalogue {
        let streamAllowed = signedIn || post.freeStream
        let downloadAllowed = signedIn || post.freeDownload
        let free = signedIn ? "0" : "1"
        async let stream = playbackResponse("stream", ["post_id": post.id, "free_stream": free], allowed: streamAllowed)
        async let download = playbackResponse("download", ["post_id": post.id, "free_download": free], allowed: downloadAllowed)
        let (s, d) = await (stream, download)
        try Task.checkCancellation()
        let streamValue = try? s.get()
        let downloadValue = try? d.get()
        var catalogue = PlaybackCatalogue(stream: streamValue ?? .null, download: downloadValue ?? .null, series: post.isSeries)
        // "Not offered for this title" is a normal answer. Only a failed request is worth retrying.
        catalogue.partial = Self.retryable(s) || Self.retryable(d)
        if catalogue.episodes.isEmpty {
            if case .failure(let error) = s { throw error }
            if case .failure(let error) = d { throw error }
            throw ProviderError.noPlaybackSources
        }
        observeServer(post: post, value: catalogue.serverProgress)
        return catalogue
    }

    private static func retryable(_ result: Result<JSONValue, Error>) -> Bool {
        guard case .failure(let error) = result else { return false }
        switch error {
        case ProviderError.rejected, ProviderError.accessRequired: return false
        default: return true
        }
    }

    private func playbackResponse(_ action: String, _ fields: [String: String], allowed: Bool) async -> Result<JSONValue, Error> {
        guard allowed else { return .success(.null) }
        do { return .success(try await request(action, fields)) }
        catch { return .failure(error) }
    }
}
