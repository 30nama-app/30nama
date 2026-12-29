import SwiftUI
import UniformTypeIdentifiers

struct PlayerView: View {
    @EnvironmentObject private var store: AppStore
    private let onClose: () -> Void
    @State private var closing = false
    @Environment(\.scenePhase) private var phase
    @StateObject private var model: PlayerModel
    @StateObject private var pip = PiPState()
    @State private var chrome = true
    @State private var importingSubtitle = false
    @State private var panel: Panel?
    @State private var scrub: Double?
    @State private var scrubbing = false
    @State private var stills: [Int: EpisodeStill] = [:]
    @State private var hideToken = UUID()
    @AppStorage("subtitle-size") private var subtitleSize = 22.0
    @AppStorage("subtitle-color") private var subtitleColor = "white"
    @AppStorage("subtitle-brightness") private var subtitleBrightness = 1.0
    private enum Panel: String, Identifiable { case quality, episodes, subtitles, audio, speed; var id: String { rawValue } }
    init(request: PlaybackRequest, store: AppStore, onClose: @escaping () -> Void) {
        self.onClose = onClose
        _model = StateObject(wrappedValue: PlayerModel(request, store: store))
    }
    private struct HideClock: Equatable { let token: UUID; let running: Bool }
    private var canHide: Bool {
        chrome && !model.paused && !model.loading && model.problem == nil && panel == nil && !scrubbing && !UIAccessibility.isVoiceOverRunning
    }
    private var controlsVisible: Bool { chrome || model.loading || model.problem != nil }
    private func closePlayer() {
        guard !closing else { return }
        closing = true
        panel = nil
        onClose()
        model.close()
    }
    var body: some View {
        GeometryReader { geometry in
            ZStack {
                Color.black.ignoresSafeArea()
                Group {
                    if model.engineKind == .native {
                        VideoView(player: model.nativeEngine.player, pip: pip)
                    } else {
                        VLCVideoView(engine: model.vlcEngine)
                    }
                }.ignoresSafeArea().allowsHitTesting(false)
                Color.clear.contentShape(Rectangle()).onTapGesture {
                    chrome.toggle()
                    hideToken = UUID()
                }
                if !model.subtitleText.isEmpty {
                    Text(model.subtitleText)
                        .font(.system(size: subtitleSize, weight: .semibold))
                        .foregroundStyle(color.opacity(subtitleBrightness))
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 10).padding(.vertical, 5).background(.black.opacity(0.60), in: RoundedRectangle(cornerRadius: 4))
                        .padding(.bottom, chrome ? min(geometry.size.height * 0.28, 150) : 32)
                        .frame(maxHeight: .infinity, alignment: .bottom)
                        .allowsHitTesting(false)
                }
                if controlsVisible {
                    LinearGradient(colors: [.black.opacity(0.8), .clear, .clear, .black.opacity(0.88)], startPoint: .top, endPoint: .bottom)
                        .ignoresSafeArea() // as wide as the picture, also beside the camera
                        .allowsHitTesting(false)
                    controls
                }
                if model.loading || model.waiting {
                    ProgressView().scaleEffect(1.4).tint(.white)
                        .accessibilityLabel(store.tr("Buffering", "در حال بارگیری")).allowsHitTesting(false)
                }
                if let problem = model.problem {
                    VStack(spacing: 18) {
                        Text(problem).multilineTextAlignment(.center)
                        HStack {
                            Button(store.tr("Retry", "تلاش دوباره")) { model.retry() }.buttonStyle(.borderedProminent)
                            Button(store.tr("Quality", "کیفیت")) { panel = .quality }.buttonStyle(.bordered)
                        }
                        Button(store.tr("Close Player", "بستن پخش‌کننده"), action: closePlayer)
                            .frame(minHeight: 44)
                    }.padding(22).background(.black.opacity(0.9), in: RoundedRectangle(cornerRadius: 14)).padding()
                }
            }
            .foregroundStyle(.white)
            .overlay(alignment: .topLeading) {
                if controlsVisible {
                    Button(action: closePlayer) {
                        Image(systemName: "xmark")
                            .font(.title2.weight(.semibold))
                            .frame(width: 48, height: 48)
                            .background(.black.opacity(0.65), in: Circle())
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(.white)
                    .accessibilityLabel(store.tr("Close Player", "بستن پخش‌کننده"))
                    .padding(16)
                    .zIndex(10)
                }
            }
        }
        .statusBarHidden(!controlsVisible)
        .persistentSystemOverlays(controlsVisible ? .automatic : .hidden)
        .task { model.begin() }
        .task(id: HideClock(token: hideToken, running: canHide)) {
            // Starts again whenever playback resumes, loading ends, a panel closes or a control is used.
            guard canHide else { return }
            do { try await Task.sleep(for: .seconds(3.5)) } catch { return }
            withAnimation(.easeOut(duration: 0.25)) { chrome = false }
        }
        .onChange(of: phase) { _, phase in 
            if phase == .background { model.enteredBackground() }
            else if phase == .inactive { model.report(final: true) }
         }
        .onChange(of: panel?.id) { _, id in if id == Panel.quality.rawValue { model.loadStreamChoices() } }
        .onDisappear { model.close() }
        .sheet(item: $panel) { panel in
            NavigationStack {
                panelContent(panel)
                    .navigationTitle(title(panel))
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .confirmationAction) { Button(store.tr("Done", "تمام")) { self.panel = nil; hideToken = UUID() } } }
            }.presentationDetents([.medium, .large])
        }
    }
    private var controls: some View {
        VStack(spacing: 8) {
            HStack {
                Color.clear.frame(width: 48, height: 48).allowsHitTesting(false)
                VStack(alignment: .leading) {
                    Text(model.post.title.value(store.fa)).font(.headline).lineLimit(1)
                    if model.post.isSeries { Text(model.episode.episodeLabel).font(.caption).environment(\.layoutDirection, .leftToRight) }
                    if model.offline || model.playingDownload { Text(store.tr("Downloaded", "دانلود شده")).font(.caption).foregroundStyle(.secondary) }
                }
                Spacer()
                if model.engineKind == .native {
                    if pip.possible { icon("pip.enter", "Picture in Picture") { pip.toggle() } }
                    RoutePicker().frame(width: 44, height: 44).accessibilityLabel("AirPlay")
                }
            }
            Spacer(minLength: 4)
            if model.problem == nil && !model.loading {
                HStack(spacing: 32) {
                    icon("gobackward.10", store.tr("Back 10 seconds", "۱۰ ثانیه عقب")) { model.seek(model.elapsed - 10) }
                    Button { model.toggle(); hideToken = UUID() } label: {
                        Image(systemName: model.paused ? "play.fill" : "pause.fill")
                            .font(.system(size: 32)).frame(width: 68, height: 68).background(.ultraThinMaterial, in: Circle())
                    }.accessibilityLabel(model.paused ? store.tr("Play", "پخش") : store.tr("Pause", "مکث"))
                    icon("goforward.10", store.tr("Forward 10 seconds", "۱۰ ثانیه جلو")) { model.seek(model.elapsed + 10) }
                }
            }
            Spacer(minLength: 4)
            HStack {
                if let skip = model.skip { Button(skip.0) { model.seek(skip.1) }.buttonStyle(.borderedProminent) }
                Spacer()
                if model.index + 1 < model.episodes.count {
                    Button(model.episode.credits > 0 && model.elapsed >= model.episode.credits ? store.tr("Up Next", "قسمت بعد") : store.tr("Next Episode", "قسمت بعد")) {
                        model.start(model.index + 1)
                    }.buttonStyle(.bordered)
                }
            }
            HStack {
                Text(time(scrub ?? model.elapsed)).monospacedDigit()
                Slider(value: Binding(get: { min(max(0, scrub ?? model.elapsed), max(1, model.duration)) },
                                      // Only a finger on the bar counts; the slider also reports its own range changes here.
                                      set: { if scrubbing { scrub = $0 } }), in: 0...max(1, model.duration),
                       onEditingChanged: { editing in
                           scrubbing = editing
                           if !editing, let value = scrub { model.seek(value) }
                           if !editing { scrub = nil; hideToken = UUID() }
                       })
                    .background(alignment: .leading) {
                        // How far the film is downloaded.
                        GeometryReader { box in
                            Capsule().fill(.white.opacity(0.35)).frame(width: box.size.width * min(1, model.buffered / max(1, model.duration)), height: 4)
                                .frame(maxHeight: .infinity)
                        }.accessibilityHidden(true)
                    }
                    .accessibilityAdjustableAction { direction in model.seek(model.elapsed + (direction == .increment ? 10 : -10)) }
                    .accessibilityLabel(store.tr("Playback position", "موقعیت پخش"))
                Text(time(model.duration)).monospacedDigit()
            }.font(.caption).environment(\.layoutDirection, .leftToRight)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 16) {
                    toolbar(.quality, icon: "4k.tv", label: model.actualHeight > 0 ? "\(model.actualHeight)p" : store.tr("Quality", "کیفیت"))
                    toolbar(.subtitles, icon: "captions.bubble", label: store.tr("Subtitles", "زیرنویس"))
                    toolbar(.audio, icon: "waveform", label: store.tr("Audio", "صدا"))
                    toolbar(.speed, icon: "speedometer", label: "\(model.speed.formatted())×")
                    if model.post.isSeries { toolbar(.episodes, icon: "list.bullet", label: store.tr("Episodes", "قسمت‌ها")) }
                }
            }
            // A horizontal ScrollView otherwise takes a share of the free height and lifts the bar off the bottom edge.
            .fixedSize(horizontal: false, vertical: true)
        }
        .padding([.horizontal, .top], 16).padding(.bottom, 8)
        .ignoresSafeArea(.container, edges: .bottom)
    }
    private func icon(_ name: String, _ label: String, action: @escaping () -> Void) -> some View {
        Button { action(); hideToken = UUID() } label: { Image(systemName: name).font(.title2).frame(width: 44, height: 44).contentShape(Rectangle()) }
            .accessibilityLabel(label).buttonStyle(.plain)
    }
    private func toolbar(_ panel: Panel, icon: String, label: String) -> some View {
        Button { self.panel = panel } label: {
            Label(label, systemImage: icon).font(.subheadline.weight(.medium)).frame(minHeight: 44).padding(.horizontal, 4)
        }.buttonStyle(.plain).accessibilityLabel(title(panel))
    }
    private func title(_ panel: Panel) -> String {
        switch panel {
        case .quality: store.tr("Quality", "کیفیت")
        case .episodes: store.tr("Episodes", "قسمت‌ها")
        case .subtitles: store.tr("Subtitles", "زیرنویس")
        case .audio: store.tr("Audio", "صدا")
        case .speed: store.tr("Speed", "سرعت")
        }
    }
    @ViewBuilder private func panelContent(_ panel: Panel) -> some View {
        switch panel {
        case .quality:
            List {
                Section {
                    if model.actualHeight > 0 { LabeledContent(store.tr("Currently Playing", "در حال پخش"), value: "\(model.actualHeight)p") }
                    if !model.playingDownload, model.buffered > model.elapsed {
                        LabeledContent(store.tr("Ready", "آماده"), value: Duration.seconds(model.buffered - model.elapsed).formatted(.time(pattern: .minuteSecond)))
                    }
                    LabeledContent(store.tr("Engine", "پخش‌کننده"), value: model.engineKind.label)
                    if let selected = model.selected {
                        if model.engineKind == .native && selected.vlcSupported {
                            Button(store.tr("Play This Source with VLC", "پخش این منبع با VLC")) { model.switchEngine(.vlc); self.panel = nil }
                        } else if model.engineKind == .vlc && selected.nativeSupported {
                            Button(store.tr("Play This Source with AVPlayer", "پخش این منبع با AVPlayer")) { model.switchEngine(.native); self.panel = nil }
                        }
                        if model.engineKind == .vlc {
                            Text(store.tr("VLC playback uses the app's controls. AirPlay and Picture in Picture are available with compatible AVPlayer sources.", "VLC از کنترل‌های برنامه استفاده می‌کند. AirPlay و تصویر در تصویر با منابع سازگار AVPlayer در دسترس هستند.")).font(.footnote)
                        }
                    }
                    if model.selected?.adaptive == true {
                        Text(store.tr("Adaptive HLS. Actual quality can vary with network conditions.", "پخش تطبیقی HLS؛ کیفیت واقعی با شبکه تغییر می‌کند.")).font(.footnote)
                    }
                    if model.partial && !model.playingDownload { Button(store.tr("Refresh Sources", "به‌روزرسانی منابع")) { model.retry(); self.panel = nil } }
                }
                Section {
                    ForEach(model.sources) { source in
                        Button { model.select(source); self.panel = nil } label: {
                            HStack {
                                VStack(alignment: .leading) {
                                    if source.url.isFileURL {
                                        Text(store.tr("Downloaded", "دانلود شده")).font(.caption.bold()).foregroundStyle(.green)
                                    } else if model.highest?.id == source.id {
                                        Text(store.tr("Highest", "بالاترین")).font(.caption.bold()).foregroundStyle(Theme.red)
                                    }
                                    Text(source.label).foregroundStyle(.primary)
                                    if !source.supported { Text(store.tr("Unavailable", "در دسترس نیست")).font(.caption).foregroundStyle(.secondary) }
                                    else if !source.nativeSupported { Text("VLC").font(.caption).foregroundStyle(.secondary) }
                                    else if source.ceiling > 0 { Text(store.tr("Adaptive bitrate ceiling", "سقف نرخ بیت تطبیقی")).font(.caption).foregroundStyle(.secondary) }
                                }
                                Spacer()
                                if model.selected?.id == source.id { Image(systemName: "checkmark").foregroundStyle(Theme.red) }
                            }
                        }.disabled(!source.supported)
                    }
                }
            }
        case .episodes:
            List(Array(model.episodes.enumerated()), id: \.offset) { index, episode in
                Button { model.start(index); self.panel = nil } label: {
                    HStack {
                        EpisodeLabel(episode: episode, still: stills[index]).foregroundStyle(.primary)
                        Spacer()
                        if model.index == index { Image(systemName: "checkmark") }
                    }
                }
            }.task { stills = await EpisodeStills.load(model.post, model.episodes) }
        case .subtitles:
            Form {
                Section {
                    Button { model.chooseSubtitle("off") } label: { row(store.tr("Off", "خاموش"), selected: model.subtitle == "off") }
                    ForEach(model.availableSubtitles.keys.sorted(), id: \.self) { language in
                        Button { model.chooseSubtitle(language) } label: {
                            row(language == "fa" ? "فارسی" : "English", selected: model.subtitle == language)
                        }
                    }
                    if let name = model.importedSubtitleName {
                        Button { model.chooseSubtitle("imported") } label: { row(name, selected: model.subtitle == "imported") }
                    }
                    Button { importingSubtitle = true } label: {
                        Label(store.tr("Import Subtitle File", "افزودن فایل زیرنویس"), systemImage: "doc.badge.plus")
                    }
                    ForEach(model.embeddedTracks) { track in
                        Button { model.chooseSubtitle("embedded:" + track.id) } label: {
                            row(track.name, selected: model.subtitle == "embedded:" + track.id)
                        }
                    }
                }
                Section(store.tr("External Subtitle Style", "ظاهر زیرنویس")) {
                    if let error = model.subtitleError { Text(error).foregroundStyle(.secondary) }
                    Stepper(store.tr("Sync", "هماهنگی") + String(format: " %+.1f s", model.offset),
                            value: Binding(get: { model.offset }, set: { model.setOffset($0) }), in: -60...60, step: 0.5)
                    Stepper(store.tr("Size", "اندازه") + " \(Int(subtitleSize))", value: $subtitleSize, in: 14...40, step: 2)
                    Picker(store.tr("Color", "رنگ"), selection: $subtitleColor) {
                        ForEach(["white", "yellow", "cyan", "green"], id: \.self) { Text($0.capitalized).tag($0) }
                    }
                    Slider(value: $subtitleBrightness, in: 0.1...1, step: 0.1)
                        .accessibilityLabel(store.tr("Brightness", "روشنایی"))
                }
            }
            .fileImporter(isPresented: $importingSubtitle,
                          allowedContentTypes: [.plainText, UTType(filenameExtension: "srt") ?? .plainText, UTType(filenameExtension: "vtt") ?? .plainText]) { result in
                if case .success(let url) = result { model.importSubtitle(url) }
            }
        case .audio:
            List {
                if !model.availableMixes.isEmpty {
                    Section(store.tr("Audio Mix", "میکس صدا")) {
                        ForEach(model.availableMixes) { source in
                            Button { model.select(source); self.panel = nil } label: {
                                row(source.mix?.label ?? "", selected: model.selected?.id == source.id)
                            }
                        }
                    }
                }
                if model.audioTracks.isEmpty { Text(store.tr("Default audio", "صدای پیش‌فرض")) }
                ForEach(model.audioTracks) { track in
                    Button { model.selectAudio(track.id); self.panel = nil } label: { row(track.name, selected: model.activeAudio == track.id) }
                }
            }
        case .speed:
            List([Float(0.75), 1, 1.25, 1.5, 2], id: \.self) { speed in
                Button { model.changeSpeed(speed); self.panel = nil } label: { row("\(speed.formatted())×", selected: model.speed == speed) }
            }
        }
    }
    private func row(_ text: String, selected: Bool) -> some View {
        HStack { Text(text).foregroundStyle(.primary); Spacer(); if selected { Image(systemName: "checkmark") } }
            .frame(minHeight: 44)
    }
    private var color: Color { ["white": .white, "yellow": .yellow, "cyan": .cyan, "green": .green][subtitleColor] ?? .white }
    private func time(_ seconds: Double) -> String {
        guard seconds.isFinite else { return "0:00" }
        let s = max(0, Int(seconds))
        return s >= 3600 ? String(format: "%d:%02d:%02d", s/3600, s/60%60, s%60) : String(format: "%d:%02d", s/60, s%60)
    }
}
