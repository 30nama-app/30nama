import Foundation
import SwiftUI
import MobileVLCKit

/// Alternate engine for Matroska and compatible streams unsupported by AVFoundation.
@MainActor
final class VLCEngine: MediaEngine {
    private let player = VLCMediaPlayer(options: ["--quiet", "--no-video-title-show", "--no-metadata-network-access"])
    private var generation = UUID()
    private var lastDuration: Double = 0
    private var lastPosition: Double = 0
    private var lastRaw: Double = 0
    private var lastAdvance = Date()
    private var seekTarget: Double?
    private var seekDeadline = Date.distantPast
    private var started = false
    private var shouldPlay = false
    private var ahead: ReadAhead?

    /// Reads VLC's clock once and keeps the last useful position across seeks and stops.
    private func sample() {
        let raw = Double(player.time.intValue) / 1000
        if raw != lastRaw { lastRaw = raw; lastAdvance = Date() }
        if let target = seekTarget, abs(raw - target) < 4 || Date() > seekDeadline { seekTarget = nil }
        if seekTarget == nil, raw > 0 { lastPosition = raw }
    }

    var time: Double {
        sample()
        if let seekTarget { return seekTarget }
        return ended && lastDuration > 0 ? lastDuration : lastPosition
    }

    var duration: Double {
        let length = Double(player.media?.length.intValue ?? 0) / 1000
        if length > 0 { lastDuration = length }
        else {
            let remaining = Double((player.remainingTime as VLCTime?)?.intValue ?? 0) / 1000
            if remaining < 0 { lastDuration = max(lastDuration, lastPosition - remaining) }
        }
        return lastDuration
    }

    /// VLC can keep reporting its "buffering" state while the picture is moving,
    /// so buffering means that the playback clock has actually stopped.
    var buffering: Bool {
        sample()
        return shouldPlay && !finished && Date().timeIntervalSince(lastAdvance) > 1
    }
    var playing: Bool { player.isPlaying }
    private var finished: Bool { started && (player.state == .ended || player.state == .stopped) }
    /// VLC also reports a dropped connection as the end of the file.
    private var reachedEnd: Bool { lastDuration <= 0 || lastPosition >= lastDuration - max(20, lastDuration * 0.02) }
    var failure: Bool { player.state == .error || (finished && !reachedEnd) }
    var ended: Bool { finished && reachedEnd }
    var actualHeight: Int { Int(exactly: player.videoSize.height.rounded(.towardZero)) ?? 0 }
    var audio: [MediaTrack] { tracks(ids: player.audioTrackIndexes, names: player.audioTrackNames) }
    var subtitles: [MediaTrack] { tracks(ids: player.videoSubTitlesIndexes, names: player.videoSubTitlesNames) }
    var selectedAudio: String { String(player.currentAudioTrackIndex) }

    func attach(_ view: UIView) {
        if (player.drawable as? UIView) !== view { player.drawable = view }
    }
    func detach(_ view: UIView) {
        if player.drawable as? UIView === view { player.drawable = nil }
    }

    func load(_ source: MediaSource, at position: Double) async throws {
        let current = UUID()
        generation = current
        if player.media != nil { player.stop() }
        if ahead?.status.bad == true { ReadAhead.misses += 1 }
        ahead?.stop(); ahead = nil
        started = false
        shouldPlay = true
        lastDuration = 0
        lastRaw = 0
        lastPosition = max(0, position)
        lastAdvance = Date()
        seekTarget = nil
        for _ in 0..<60 where player.drawable == nil {
            try await Task.sleep(for: .milliseconds(50))
            guard generation == current else { throw CancellationError() }
        }
        guard player.drawable != nil else { throw ProviderError.unavailable }
        if source.direct && !source.url.isFileURL && ReadAhead.misses < 2, let helper = await ReadAhead.open(source.url) {
            guard generation == current, !Task.isCancelled else { helper.stop(); throw CancellationError() }
            ahead = helper
            do { try await open(source, from: helper.local, at: position, within: 30, current); return }
            catch {
                guard generation == current, !Task.isCancelled else { throw error }
                ReadAhead.misses += 1
                player.stop()
                helper.stop(); ahead = nil
            }
        }
        guard generation == current, !Task.isCancelled else { throw CancellationError() }
        try await open(source, from: source.url, at: position, within: 45, current)
    }

    private func open(_ source: MediaSource, from url: URL, at position: Double, within limit: Double, _ current: UUID) async throws {
        lastAdvance = Date()
        let media = VLCMedia(url: url)
        if source.url.isFileURL {
            media.addOption(":file-caching=300")
        } else {
            media.addOption(":network-caching=3000")
            // Read well ahead (KiB) so a short network dip does not starve the audio output,
            // and read through small gaps (bytes) instead of opening another connection.
            media.addOption(":prefetch-buffer-size=" + (ahead == nil ? "65536" : "16384"))
            media.addOption(":prefetch-seek-threshold=262144")
            media.addOption(":http-reconnect")
        }
        // Open at the resume point instead of buffering the beginning and seeking afterwards.
        if position > 1 { media.addOption(":start-time=" + String(Int(position))) }
        if source.container == "HLS" && source.adaptive {
            // libVLC 3.0's explicit highest policy avoids a bandwidth-driven downgrade.
            if source.ceiling > 0 || StartQuality.current != .auto { media.addOption(":adaptive-logic=highest") }
            if source.ceiling > 0 && source.height > 0 { media.addOption(":adaptive-maxheight=" + String(source.height)) }
        }
        player.media = media
        player.play()

        // VLC opens a direct file asynchronously; wait until playback reaches actual media.
        let deadline = Date().addingTimeInterval(limit)
        while Date() < deadline {
            try Task.checkCancellation()
            guard generation == current else { throw CancellationError() }
            // A new file can still show the end of the one before it for a moment.
            if player.state == .error || player.state == .ended && Date() > deadline.addingTimeInterval(1 - limit) { throw ProviderError.unavailable }
            if playing && (player.hasVideoOut || player.numberOfVideoTracks > 1) {
                started = true
                lastAdvance = Date()
                let raw = Double(player.time.intValue) / 1000
                if position > 1, raw > 0, raw < position - 15 { await seek(position) }
                player.currentVideoSubTitleIndex = -1
                return
            }
            try await Task.sleep(for: .milliseconds(100))
        }
        throw ProviderError.unavailable
    }

    func play(speed: Float) {
        shouldPlay = true
        lastAdvance = Date()
        // Reapplying an unchanged rate can disturb VLC's audio clock.
        if abs(player.rate - speed) > 0.01 { player.rate = speed }
        player.play()
    }
    func pause() {
        shouldPlay = false
        if player.media != nil { player.pause() }
    }
    func seek(_ seconds: Double) async {
        guard player.isSeekable, seconds.isFinite else { return }
        let target = max(0, duration > 0 ? min(duration, seconds) : seconds)
        player.time = VLCTime(int: Int32(clamping: Int64(target * 1000)))
        seekTarget = target
        seekDeadline = Date().addingTimeInterval(4)
        lastPosition = target
        lastAdvance = Date()
    }
    func selectAudio(_ id: String) {
        // Selecting the current track again would restart its decoder and drop the sound.
        if let index = Int32(id), index != player.currentAudioTrackIndex { player.currentAudioTrackIndex = index }
    }
    func selectSubtitle(_ id: String) {
        player.currentVideoSubTitleIndex = Int32(id) ?? -1
    }
    func stop() {
        generation = UUID()
        started = false
        shouldPlay = false
        seekTarget = nil
        if player.media != nil { player.stop(); player.media = nil }
        ahead?.stop(); ahead = nil
    }
    func readAhead(waiting: Bool) -> Ready {
        guard let ahead, started else { return Ready() }
        ahead.update(time: time, duration: duration, waiting: waiting)
        return Ready(ahead.status, duration: duration)
    }

    private func tracks(ids: [Any], names: [Any]) -> [MediaTrack] {
        zip(ids, names).compactMap { rawID, rawName in
            guard let id = rawID as? NSNumber, id.intValue >= 0 else { return nil }
            return MediaTrack(id: String(id.intValue), name: rawName as? String ?? "Track " + String(id.intValue))
        }
    }

    static func verifyLocalVideo(_ url: URL) async -> Bool {
        let media = VLCMedia(url: url)
        guard media.parse(options: VLCMediaParsingOptions(rawValue: 0), timeout: 8_000) == 0 else { return false }
        let deadline = Date().addingTimeInterval(9)
        while Date() < deadline, !Task.isCancelled {
            if media.parsedStatus == .done {
                return !media.tracksInformation.isEmpty && media.length.intValue > 0
            }
            if media.parsedStatus == .failed || media.parsedStatus == .timeout || media.parsedStatus == .skipped { return false }
            try? await Task.sleep(for: .milliseconds(100))
        }
        media.parseStop()
        return false
    }
}

struct VLCVideoView: UIViewRepresentable {
    let engine: VLCEngine
    func makeCoordinator() -> VLCEngine { engine }
    func makeUIView(context: Context) -> UIView {
        let surface = UIView()
        surface.backgroundColor = .black
        engine.attach(surface)
        return surface
    }
    func updateUIView(_ uiView: UIView, context: Context) { engine.attach(uiView) }
    static func dismantleUIView(_ uiView: UIView, coordinator: VLCEngine) { coordinator.detach(uiView) }
}
