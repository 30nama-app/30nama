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
}

@MainActor
final class NativeEngine: ObservableObject, MediaEngine {
    let player = AVPlayer()
    var time: Double { finite(player.currentTime().seconds) }
    var duration: Double { finite(player.currentItem?.duration.seconds ?? 0) }
    var buffering: Bool { player.timeControlStatus == .waitingToPlayAtSpecifiedRate }
    var playing: Bool { player.rate != 0 }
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
    var failure: Bool { player.currentItem?.status == .failed || player.status == .failed }
    var ended: Bool { duration > 0 && time >= duration - 0.5 }

    init() {
        player.automaticallyWaitsToMinimizeStalling = true
        player.allowsExternalPlayback = true
        player.preventsDisplaySleepDuringVideoPlayback = true
    }
    private func finite(_ value: Double) -> Double { value.isFinite ? max(0, value) : 0 }
    func load(_ source: MediaSource, at position: Double) async throws {
        let id = UUID()
        loadID = id
        player.pause()
        player.replaceCurrentItem(with: nil)
        let asset = AVURLAsset(url: source.url)
        guard try await asset.load(.isPlayable), loadID == id, !Task.isCancelled else { throw ProviderError.unavailable }
        let item = AVPlayerItem(asset: asset)
        // This is only a ceiling on adaptive streams, never an exact bitrate lock.
        item.preferredPeakBitRate = Double(source.ceiling)
        item.preferredForwardBufferDuration = 20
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
        await player.seek(to: CMTime(seconds: target, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero)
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
        player.pause()
        player.replaceCurrentItem(with: nil)
    }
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
