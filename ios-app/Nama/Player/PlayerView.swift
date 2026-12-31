import SwiftUI
import UniformTypeIdentifiers

struct PlayerView: View {
    @EnvironmentObject private var store: AppStore
    private let onClose: () -> Void
    @State private var closing = false
    @State private var away = false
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
    /// The film is on its way to the TV, or why that did not work.
    @State private var moving = false
    @State private var movingProblem: String?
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
    /// The same film at the same second on the TV. It closes here only once the TV has it.
    private func moveToTV() {
        guard !moving else { return }
        if !model.paused { model.toggle() }
        let post = model.post, episode = model.episode, at = model.elapsed
        moving = true; movingProblem = nil
        Task {
            defer { moving = false }
            do {
                try await TVLink.shared.play(post.id, season: post.isSeries ? episode.season : "", episode: post.isSeries ? episode.number : "", at: at)
                guard !closing else { return }
                closePlayer()
                try? await Task.sleep(for: .milliseconds(700)) // the player has to be gone first
                TVLink.shared.remote = true
            } catch {
                movingProblem = error.localizedDescription
                try? await Task.sleep(for: .seconds(5))
                movingProblem = nil
            }
        }
    }
    var body: some View {
        GeometryReader { geometry in
            ZStack {
                Color.black.ignoresSafeArea()
                Group {
                    // Always there: behind VLC it holds the stream for the small window.
                    VideoView(player: model.nativeEngine.player, pip: pip)
                    if model.engineKind == .vlc || model.behind != nil { VLCVideoView(engine: model.vlcEngine) }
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
                        .padding(.bottom, chrome ? min(geometry.size.height * 0.28, 150) : offers ? 92 : 32)
                        .frame(maxHeight: .infinity, alignment: .bottom)
                        .allowsHitTesting(false)
                }
                if controlsVisible {
                    LinearGradient(colors: [.black.opacity(0.8), .clear, .clear, .black.opacity(0.88)], startPoint: .top, endPoint: .bottom)
                        .ignoresSafeArea() // as wide as the picture, also beside the camera
                        .allowsHitTesting(false)
                    controls
                } else if offers {
                    // Skip and Next show by themselves, also without the rest of the controls.
                    HStack(alignment: .bottom) { skipButton; Spacer(); nextButton }
                        .padding(.horizontal, 24).padding(.bottom, 20)
                        .frame(maxHeight: .infinity, alignment: .bottom)
                        .transition(.opacity)
                }
                if model.loading || model.waiting {
                    ProgressView().scaleEffect(1.4).tint(.white)
                        .accessibilityLabel(store.tr("Buffering", "در حال بارگیری")).allowsHitTesting(false)
                }
                if let goal = model.goal {
                    // One longer wait: how far it is, and why it is needed.
                    VStack(spacing: 4) {
                        Text(store.tr("\(time(min(ahead, goal))) of \(time(goal)) ready", "\(time(min(ahead, goal))) از \(time(goal)) آماده"))
                            .font(.subheadline.weight(.semibold)).monospacedDigit()
                        if model.ready.slow {
                            Text(store.tr("Your download: \(rate(model.ready.speed)). This film needs \(rate(model.ready.need)).",
                                          "سرعت دانلود: \(rate(model.ready.speed))، نیاز این فیلم: \(rate(model.ready.need))"))
                                .font(.caption).multilineTextAlignment(.center)
                        }
                    }
                    .padding(.horizontal, 14).padding(.vertical, 8).background(.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 10))
                    .padding(.horizontal, 16).offset(y: -84).allowsHitTesting(false)
                }
                if moving || movingProblem != nil {
                    HStack(spacing: 10) { if moving { ProgressView().tint(.white) }; Text(movingProblem ?? store.tr("Opening on the TV…", "باز کردن در تلویزیون…")).font(.subheadline.weight(.semibold)) }
                        .padding(.horizontal, 16).padding(.vertical, 11).background(.black.opacity(0.8), in: RoundedRectangle(cornerRadius: 12))
                        .padding(.horizontal, 16).offset(y: 84).allowsHitTesting(false)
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
        .task {
            pip.onStart = { [weak model] in model?.smallStarted() }
            pip.onStop = { [weak model] in model?.smallEnded() }
            model.begin()
        }
        .onChange(of: panel != nil || scrubbing) { _, busy in model.busy = busy }
        .task(id: HideClock(token: hideToken, running: canHide)) {
            // Starts again whenever playback resumes, loading ends, a panel closes or a control is used.
            guard canHide else { return }
            do { try await Task.sleep(for: .seconds(3.5)) } catch { return }
            withAnimation(.easeOut(duration: 0.25)) { chrome = false }
        }
        .onChange(of: phase) { _, phase in 
            if phase == .background { away = true; model.enteredBackground() }
            else if phase == .inactive { model.report(final: true) }
            else {
                if away { away = false; pip.close() } // iOS leaves the small window open beside the app
                model.enteredForeground()
            }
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
                    if model.post.isSeries { 
                        let name = model.episode.title.value(store.fa)
                        Text("\u{2066}" + model.episode.episodeLabel + "\u{2069}" + (name.isEmpty ? "" : "  " + name)).font(.caption).lineLimit(1)
                    }
                    if model.offline || model.playingDownload { Text(store.tr("Downloaded", "دانلود شده")).font(.caption).foregroundStyle(.secondary) }
                }
                Spacer()
                if TVLink.shared.connected && model.problem == nil { icon("tv", store.tr("Play on TV", "پخش در تلویزیون")) { moveToTV() }.disabled(moving) }
                if pip.possible { icon("pip.enter", store.tr("Picture in Picture", "تصویر در تصویر")) { pip.toggle() } }
                if model.engineKind == .native {
                    RoutePicker().frame(width: 44, height: 44).accessibilityLabel("AirPlay")
                }
            }
            Spacer(minLength: 4)
            if model.problem == nil && !model.loading {
                HStack(spacing: 32) {
                    icon("gobackward.10", store.tr("Back 10 seconds", "۱۰ ثانیه عقب")) { model.seek(model.elapsed - 10) }
                    Button { model.toggle(); hideToken = UUID() } label: {
                        Image(systemName: model.paused ? "play.fill" : "pause.fill")
                            .font(.system(size: 32)).opacity(model.waiting ? 0 : 1) // the loading circle is there then
                            .frame(width: 68, height: 68).background(.ultraThinMaterial, in: Circle())
                    }.accessibilityLabel(model.paused ? store.tr("Play", "پخش") : store.tr("Pause", "مکث"))
                    icon("goforward.10", store.tr("Forward 10 seconds", "۱۰ ثانیه جلو")) { model.seek(model.elapsed + 10) }
                }
            }
            Spacer(minLength: 4)
            HStack {
                skipButton
                if !model.playingDownload, !model.loading, ahead >= 1 {
                    // How much is downloaded ahead of the picture, as on the TV.
                    Label(time(ahead) + " " + store.tr("ready", "آماده") + megabytes, systemImage: "arrow.down.circle")
                        .font(.caption.weight(.medium)).monospacedDigit().lineLimit(1).minimumScaleFactor(0.7)
                }
                Spacer()
                nextButton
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
                    .overlay {
                        // How far the film is downloaded, in front of the slider's own line, which would cover it.
                        GeometryReader { box in
                            // The middle of the knob never reaches the ends of the slider.
                            let edge: CGFloat = if #available(iOS 26, *) { 18 } else { 14 }
                            let width = box.size.width - 2 * edge, length = max(1, model.duration)
                            let start = edge + width * min(1, (scrub ?? model.elapsed) / length), end = edge + width * min(1, model.buffered / length)
                            Capsule().fill(.white.opacity(0.7)).frame(width: max(0, end - start), height: 4).offset(x: start)
                                .frame(maxHeight: .infinity)
                        }.allowsHitTesting(false).accessibilityHidden(true)
                    }
                    .accessibilityAdjustableAction { direction in model.seek(model.elapsed + (direction == .increment ? 10 : -10)) }
                    .accessibilityLabel(store.tr("Playback position", "موقعیت پخش"))
                Text(time(model.duration)).monospacedDigit()
            }.font(.caption).environment(\.layoutDirection, .leftToRight)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 16) {
                    HStack(spacing: 6) {
                        if model.index > 0 { small("backward.end", store.tr("Previous Episode", "قسمت قبل")) { model.start(model.index - 1) } }
                        small("arrow.counterclockwise", store.tr("From the Beginning", "از اول")) { model.restart() }
                    }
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
    private var offers: Bool { model.problem == nil && !model.loading && (model.skip != nil || model.upNext != nil) }
    @ViewBuilder private var skipButton: some View {
        if let skip = model.skip { Button(skip.0) { model.seek(skip.1) }.buttonStyle(.borderedProminent) }
    }
    @ViewBuilder private var nextButton: some View {
        if model.index + 1 < model.episodes.count {
            HStack(spacing: 14) {
                if model.upNext?.since != nil {
                    Button { model.watchCredits() } label: { Text(store.tr("Watch Credits", "تماشای تیتراژ")).font(.subheadline.weight(.medium)).frame(minHeight: 44).contentShape(Rectangle()) }
                        .buttonStyle(.plain)
                }
                NextButton(title: store.tr("Next Episode", "قسمت بعد"), since: model.upNext?.since, trailing: store.fa) { model.start(model.index + 1) }
            }
        }
    }
    /// A quiet control under the time bar: only its picture.
    private func small(_ name: String, _ label: String, action: @escaping () -> Void) -> some View {
        Button { action(); hideToken = UUID() } label: { Image(systemName: name).font(.system(size: 17, weight: .medium)).frame(width: 40, height: 44).contentShape(Rectangle()) }
            .buttonStyle(.plain).accessibilityLabel(label).disabled(model.loading)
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
    /// Seconds downloaded ahead of the picture.
    private var ahead: Double { model.ready.seconds }
    private var megabytes: String { model.ready.bytes > 0 ? " (\(model.ready.bytes / 1_048_576) MB)" : "" }
    private func rate(_ bytes: Double) -> String { "\(Int((bytes * 8 / 1_000_000).rounded())) Mbit/s" }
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
                    if !model.playingDownload, ahead > 0 {
                        LabeledContent(store.tr("Ready", "آماده"), value: time(ahead) + megabytes)
                        if model.ready.speed > 0 {
                            LabeledContent(store.tr("Download speed", "سرعت دانلود"), value: rate(model.ready.speed))
                            LabeledContent(store.tr("This film needs", "نیاز این فیلم"), value: rate(model.ready.need))
                        }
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
            let mark = store.marks(model.post)
            ScrollViewReader { list in
            List(Array(model.episodes.enumerated()), id: \.offset) { index, episode in
                Button { model.start(index); self.panel = nil } label: {
                    HStack {
                        EpisodeLabel(episode: episode, still: stills[index], mark: mark(episode),
                                     here: model.index == index ? store.tr("Now playing", "در حال پخش") : nil).foregroundStyle(.primary)
                        Spacer()
                        if model.index == index { Image(systemName: "play.fill").foregroundStyle(Theme.red).accessibilityHidden(true) }
                    }
                }.tint(.white) // a button in a list is red all over
                .listRowBackground(model.index == index ? Theme.red.opacity(0.14) : nil)
            }
            // Opens where the viewer is, with the ones before and after it around.
            .onAppear { list.scrollTo(model.index, anchor: .center) }
            .task { try? await Task.sleep(for: .milliseconds(60)); list.scrollTo(model.index, anchor: .center) }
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

/// Next Episode. During the end credits it fills up with colour, and when it is full the next episode starts.
private struct NextButton: View {
    let title: String
    let since: Date?
    let trailing: Bool
    let action: () -> Void
    @State private var filled = 0.0
    var body: some View {
        Button(action: action) {
            Label(title, systemImage: "forward.end.fill")
                .font(.system(size: 18.7, weight: .semibold)).lineLimit(1) // a tenth larger than the usual button
                .padding(.horizontal, 18).frame(minHeight: 48)
                .background {
                    ZStack {
                        Color.black.opacity(0.45)
                        Color.white.opacity(0.2)
                        Theme.red.scaleEffect(x: filled, anchor: trailing ? .trailing : .leading)
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: 10)).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .task(id: since) {
            var still = Transaction(); still.disablesAnimations = true
            // Also when it appears halfway, because the controls came or went.
            let gone = since.map { min(1, Date().timeIntervalSince($0) / PlayerModel.nextWait) } ?? 0
            withTransaction(still) { filled = gone }
            guard since != nil else { return }
            try? await Task.sleep(for: .milliseconds(20))
            guard !Task.isCancelled else { return }
            withAnimation(.linear(duration: PlayerModel.nextWait * (1 - gone))) { filled = 1 }
        }
    }
}
