import AVFoundation
import AVKit
import SwiftUI
import Combine
import VideoToolbox

enum NativeCompatibility {
    static func ranked(_ sources: [MediaSource]) -> [MediaSource] {
        var choices = sources
        #if !targetEnvironment(simulator)
        if !VTIsHardwareDecodeSupported(kCMVideoCodecType_AV1) {
            for index in choices.indices where choices[index].codec == "AV1" { choices[index].knownIncompatible = true }
        }
        #endif
        return MediaSource.ranked(choices, hdrEligible: AVPlayer.eligibleForHDRPlayback)
    }
}

enum NativeMediaError: Error { case noPlayableAudio }

struct MediaTrack: Identifiable {
    let id: String
    let name: String
}

/// What is downloaded ahead of the picture.
struct Ready {
    /// Seconds of film. Counted from the bytes, because the place in the file does not tell the time: some scenes are larger.
    var seconds = 0.0
    /// The rest is only known when the app itself downloads ahead: bytes ready, at most, and bytes a second that arrive and that the film needs.
    var bytes = 0, limit = 0, speed = 0.0, need = 0.0
    var helped: Bool { need > 0 }
    var slow: Bool { helped && speed > 0 && speed < need }

    init(seconds: Double = 0) { self.seconds = seconds }
    init(_ status: ReadAhead.Status, duration: Double, loaded: Double = 0) {
        guard duration > 0 else { return }
        need = Double(status.size) / duration; speed = status.speed
        bytes = status.ready + Int(loaded * need); limit = status.limit; seconds = Double(bytes) / need
    }
}

@MainActor
protocol MediaEngine: AnyObject {
    var time: Double { get }
    var duration: Double { get }
    var buffering: Bool { get }
    var playing: Bool { get }
    var failure: Bool { get }
    var ended: Bool { get }
    var actualHeight: Int { get }
    var audio: [MediaTrack] { get }
    var selectedAudio: String { get }
    var subtitles: [MediaTrack] { get }
    func load(_ source: MediaSource, at position: Double) async throws
    func play(speed: Float)
    func pause()
    func seek(_ seconds: Double) async
    func selectAudio(_ id: String)
    func selectSubtitle(_ id: String)
    func stop()
    /// Called every second while a film is open, also while paused. Downloads ahead, five minutes at most but only one
    /// right after a jump. `waiting`: the film stands still only until enough is ready.
    func readAhead(waiting: Bool) -> Ready
}

@MainActor
final class NativeEngine: ObservableObject, MediaEngine {
    let player = AVPlayer()
    /// While it jumps, the place it jumps to.
    var time: Double { target ?? finite(player.currentTime().seconds) }
    private var target: Double?
    var duration: Double { finite(player.currentItem?.duration.seconds ?? 0) }
    var buffering: Bool { player.timeControlStatus == .waitingToPlayAtSpecifiedRate }
    var playing: Bool { player.rate != 0 || switching }
    var actualHeight: Int { Int(player.currentItem?.presentationSize.height ?? 0) }
    private var audioGroup: AVMediaSelectionGroup?
    private var subtitleGroup: AVMediaSelectionGroup?
    private var audioOptions: [String: AVMediaSelectionOption] = [:]
    private var subtitleOptions: [String: AVMediaSelectionOption] = [:]
    var audio: [MediaTrack] = []
    var subtitles: [MediaTrack] = []
    var selectedAudio = ""
    var selectedSubtitle = ""
    private var loadID = UUID()
    private var request = UUID()
    private var jumped = Date()
    private var ahead: ReadAhead?
    /// Seconds that the player keeps itself while the helper downloads ahead.
    private var own = 30.0
    private var source: MediaSource?
    private var external: NSKeyValueObservation?
    private var switching = false
    var failure: Bool { !switching && (player.currentItem?.status == .failed || player.status == .failed) }
    var ended: Bool { finished || duration > 0 && time >= duration - 0.5 }
    /// The player says so itself: a stream can stop a little before the length it gave.
    private var finished = false
    private var finish: NSObjectProtocol?
    /// While the small window shows, an episode stays until the next one is ready: without one iOS closes the window.
    var keep = false

    deinit { if let finish { NotificationCenter.default.removeObserver(finish) } }
    init() {
        player.automaticallyWaitsToMinimizeStalling = true
        player.allowsExternalPlayback = true
        player.preventsDisplaySleepDuringVideoPlayback = true
        finish = NotificationCenter.default.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: nil, queue: .main) { [weak self] note in
            let item = note.object as? AVPlayerItem
            MainActor.assumeIsolated { if let self, let item, item === self.player.currentItem { self.finished = true } }
        }
        external = player.observe(\.isExternalPlaybackActive, options: [.new]) { [weak self] _, _ in
            Task { @MainActor in await self?.openDirectly() }
        }
    }
    /// AirPlay makes the television fetch the film itself, and it cannot reach the server inside this app.
    private func openDirectly() async {
        guard player.isExternalPlaybackActive, ahead != nil, let source, !switching else { return }
        switching = true
        defer { switching = false }
        let place = time, moving = player.timeControlStatus != .paused
        try? await open(source, from: source.url, at: place, within: nil)
        ahead?.stop(); ahead = nil
        if moving { player.play() }
    }
    private func finite(_ value: Double) -> Double { value.isFinite ? max(0, value) : 0 }
    func load(_ source: MediaSource, at position: Double) async throws {
        let id = UUID()
        request = id
        loadID = UUID()
        self.source = source
        player.pause()
        player.isMuted = false
        player.allowsExternalPlayback = true
        target = nil
        if !keep { player.replaceCurrentItem(with: nil) }
        if ahead?.status.bad == true { ReadAhead.misses += 1 }
        ahead?.stop(); ahead = nil
        let airplay = AVAudioSession.sharedInstance().currentRoute.outputs.contains { $0.portType == .airPlay }
        if source.direct && !source.url.isFileURL && !airplay && !player.isExternalPlaybackActive && ReadAhead.misses < 2, let helper = await ReadAhead.open(source.url) {
            guard request == id, !Task.isCancelled else { helper.stop(); throw CancellationError() }
            ahead = helper
            do { try await open(source, from: helper.local, at: position, within: 30); return }
            catch {
                helper.stop()
                if ahead === helper { ahead = nil }
                guard request == id, !Task.isCancelled, !(error is CancellationError), !(error is NativeMediaError) else { throw error }
                ReadAhead.misses += 1
            }
        }
        guard request == id, !Task.isCancelled else { throw CancellationError() }
        try await open(source, from: source.url, at: position, within: nil)
    }
    private func open(_ source: MediaSource, from url: URL, at position: Double, within limit: Double?) async throws {
        let id = UUID()
        loadID = id
        let asset = AVURLAsset(url: url)
        if let limit {
            // Nothing else stops a load that never answers.
            let old = player.currentItem
            Task { try? await Task.sleep(for: .seconds(limit)); if loadID == id, player.currentItem === old { asset.cancelLoading() } }
        }
        guard try await asset.load(.isPlayable), loadID == id, !Task.isCancelled else { throw ProviderError.unavailable }
        let item = AVPlayerItem(asset: asset)
        // This is only a ceiling on adaptive streams, never an exact bitrate lock.
        item.preferredPeakBitRate = Double(source.ceiling)
        if let ahead {
            // The film waits in the helper. The player has about 30 MB of its own; when it is asked to keep more, it throws
            // parts away, asks for them again in hundreds of small pieces and stops all the time.
            let length = finite(((try? await asset.load(.duration)) ?? .zero).seconds)
            own = length > 0 ? min(30, max(2, 16_777_216 * length / Double(ahead.size))) : 30
            guard loadID == id, !Task.isCancelled else { throw CancellationError() }
        }
        item.preferredForwardBufferDuration = ahead == nil ? 60 : own
        jumped = Date()
        finished = false
        player.replaceCurrentItem(with: item)
        let a = try? await asset.loadMediaSelectionGroup(for: .audible)
        let s = try? await asset.loadMediaSelectionGroup(for: .legible)
        guard loadID == id, !Task.isCancelled else { throw CancellationError() }
        audioGroup = a
        subtitleGroup = s
        audioOptions.removeAll()
        subtitleOptions.removeAll()
        audio = tracks(a, into: &audioOptions)
        subtitles = tracks(s, into: &subtitleOptions)
        if let a, !a.options.isEmpty, audio.isEmpty { throw NativeMediaError.noPlayableAudio }
        if audioOptions[selectedAudio] != nil { selectAudio(selectedAudio) }
        else if let a, let current = item.currentMediaSelection.selectedMediaOption(in: a) {
            selectedAudio = audioOptions.first(where: { $0.value == current })?.key ?? ""
            if selectedAudio.isEmpty, let first = audio.first { selectAudio(first.id) }
        }
        selectSubtitle(selectedSubtitle)
        if position > 1 {
            // Starting near the resume point is much faster than decoding to an exact frame.
            let tolerance = CMTime(seconds: 2, preferredTimescale: 600)
            await player.seek(to: CMTime(seconds: position, preferredTimescale: 600), toleranceBefore: tolerance, toleranceAfter: tolerance)
        }
    }
    private func tracks(_ group: AVMediaSelectionGroup?, into dictionary: inout [String: AVMediaSelectionOption]) -> [MediaTrack] {
        (group?.options ?? []).filter(\.isPlayable).enumerated().map { index, option in
            let id = (option.extendedLanguageTag ?? "") + "|" + option.displayName + "|" + String(index)
            dictionary[id] = option
            return MediaTrack(id: id, name: option.displayName)
        }
    }
    func play(speed: Float) { player.defaultRate = speed; player.play() }
    func pause() { player.pause() }
    func seek(_ seconds: Double) async {
        let target = max(0, duration > 0 ? min(duration, seconds) : seconds)
        jumped = Date()
        finished = false
        self.target = target
        await player.seek(to: CMTime(seconds: target, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero)
        if self.target == target { self.target = nil }
    }
    func readAhead(waiting: Bool) -> Ready {
        guard let item = player.currentItem else { return Ready() }
        // With the helper, the film waits there and not in the player.
        let wanted: Double = ahead != nil ? own : Date().timeIntervalSince(jumped) < 20 ? 60 : 300
        if item.preferredForwardBufferDuration != wanted { item.preferredForwardBufferDuration = wanted }
        let now = time
        let loaded = item.loadedTimeRanges.map(\.timeRangeValue).first { $0.start.seconds <= now + 0.5 && $0.end.seconds >= now }.map { finite($0.end.seconds - now) } ?? 0
        guard let ahead else { return Ready(seconds: loaded) }
        ahead.update(time: now, duration: duration, waiting: waiting)
        // The player takes a part into its own memory, also while it stands still.
        return Ready(ahead.status, duration: duration, loaded: loaded)
    }
    func selectAudio(_ id: String) {
        guard let audioGroup, let option = audioOptions[id] else { return }
        player.currentItem?.select(option, in: audioGroup)
        selectedAudio = id
    }
    func selectSubtitle(_ id: String) {
        if let subtitleGroup { player.currentItem?.select(subtitleOptions[id], in: subtitleGroup) }
        selectedSubtitle = id
    }
    func stop() {
        loadID = UUID()
        request = UUID()
        player.pause()
        target = nil
        if !keep { finished = false; player.replaceCurrentItem(with: nil) }
        ahead?.stop(); ahead = nil
        source = nil
    }

    // Behind VLC, which iOS cannot show in the small window. A light stream of the same film stands ready here, without sound
    // and nearly still. It has to run a little: iOS opens the window by itself only for a player that plays.

    private static let still: Float = 0.01
    func stand(_ url: URL, at position: Double) async -> Bool {
        let id = UUID()
        request = id; loadID = id
        player.pause()
        player.isMuted = true
        player.allowsExternalPlayback = false
        let item = AVPlayerItem(url: url)
        item.preferredMaximumResolution = CGSize(width: 1280, height: 720)
        item.preferredForwardBufferDuration = 5
        audio = []; subtitles = []; audioGroup = nil; subtitleGroup = nil; audioOptions = [:]; subtitleOptions = [:]
        finished = false; target = nil
        player.replaceCurrentItem(with: item)
        for _ in 0..<100 where item.status == .unknown {
            try? await Task.sleep(for: .milliseconds(200))
            guard loadID == id else { return false }
        }
        guard item.status == .readyToPlay else { player.replaceCurrentItem(with: nil); return false }
        await follow(position)
        return loadID == id
    }
    var standing: Bool { player.currentItem?.status == .readyToPlay }
    func follow(_ position: Double) async {
        let near = CMTime(seconds: 6, preferredTimescale: 600)
        await player.seek(to: CMTime(seconds: position, preferredTimescale: 600), toleranceBefore: near, toleranceAfter: near)
    }
    func breathe(_ value: Bool) {
        let rate = value ? Self.still : 0
        if player.rate != rate { player.rate = rate }
    }
    /// The window opens: this one plays from here on.
    func takeOver(at position: Double, speed: Float) {
        player.isMuted = false
        player.currentItem?.preferredForwardBufferDuration = 0
        play(speed: speed)
        Task { await seek(position) }
    }
    func standBack() { player.isMuted = true; player.currentItem?.preferredForwardBufferDuration = 5; breathe(true) }
}

final class VideoSurface: UIView {
    override static var layerClass: AnyClass { AVPlayerLayer.self }
    var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
}

struct VideoView: UIViewRepresentable {
    let player: AVPlayer
    let pip: PiPState
    func makeUIView(context: Context) -> VideoSurface {
        let view = VideoSurface()
        view.backgroundColor = .black
        view.playerLayer.player = player
        view.playerLayer.videoGravity = .resizeAspect
        pip.attach(view.playerLayer)
        return view
    }
    func updateUIView(_ uiView: VideoSurface, context: Context) {}
}

@MainActor
final class PiPState: NSObject, ObservableObject, AVPictureInPictureControllerDelegate {
    private var controller: AVPictureInPictureController?
    private var observation: NSKeyValueObservation?
    @Published var possible = false
    var onStart: () -> Void = {}, onStop: () -> Void = {}
    func attach(_ layer: AVPlayerLayer) {
        guard AVPictureInPictureController.isPictureInPictureSupported(),
              let controller = AVPictureInPictureController(playerLayer: layer) else { return }
        controller.delegate = self
        controller.canStartPictureInPictureAutomaticallyFromInline = true
        self.controller = controller
        observation = controller.observe(\.isPictureInPicturePossible, options: [.initial, .new]) { [weak self] value, _ in
            let possible = value.isPictureInPicturePossible
            Task { @MainActor in self?.possible = possible }
        }
    }
    func pictureInPictureControllerWillStartPictureInPicture(_ controller: AVPictureInPictureController) { onStart() }
    func pictureInPictureControllerDidStopPictureInPicture(_ controller: AVPictureInPictureController) { onStop() }
    func pictureInPictureController(_ controller: AVPictureInPictureController, failedToStartPictureInPictureWithError error: Error) { onStop() }
    /// The player is still open behind the window, so there is nothing to bring back.
    func pictureInPictureController(_ controller: AVPictureInPictureController, restoreUserInterfaceForPictureInPictureStopWithCompletionHandler done: @escaping (Bool) -> Void) { done(true) }
    /// The app is in front again: the film goes back to its full size.
    func close() {
        guard let controller, controller.isPictureInPictureActive else { return }
        controller.stopPictureInPicture()
        Task {
            try? await Task.sleep(for: .milliseconds(700)) // asked too early, iOS ignores it
            if controller.isPictureInPictureActive, UIApplication.shared.applicationState == .active { controller.stopPictureInPicture() }
        }
    }
    func toggle() {
        guard let controller else { return }
        if controller.isPictureInPictureActive { controller.stopPictureInPicture() }
        else if controller.isPictureInPicturePossible { controller.startPictureInPicture() }
    }
}

struct RoutePicker: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let view = AVRoutePickerView()
        view.tintColor = .white
        view.activeTintColor = .systemRed
        view.prioritizesVideoDevices = true
        return view
    }
    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}
