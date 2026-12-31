import SwiftUI
import AVFoundation

struct DownloadPickerView: View {
    @EnvironmentObject private var store: AppStore
    @EnvironmentObject private var downloads: OfflineDownloads
    @Environment(\.dismiss) private var dismiss
    @AppStorage("download-wifi-only") private var wifiOnly = true
    let post: Post
    var initialEpisode = ""
    @State private var episodes: [Episode] = []
    @State private var selectedEpisode = ""
    @State private var choices: [MediaSource] = []
    @State private var selectedSource = ""
    @State private var loading = true
    @State private var partial = false
    @State private var problem: String?
    @State private var refresh = UUID()

    var episode: Episode? { episodes.first { $0.id == selectedEpisode } }
    var existing: DownloadRecord? {
        episode.flatMap { downloads.existing(scope: store.session?.scope ?? "guest", post: post, episode: $0) }
    }

    var body: some View {
        NavigationStack {
            List {
                if episodes.count > 1 {
                    Picker(store.tr("Episode", "قسمت"), selection: $selectedEpisode) {
                        ForEach(episodes) { episode in
                            Text(episode.episodeLabel + " " + episode.title.value(store.fa)).tag(episode.id)
                        }
                    }
                }
                if partial && !loading {
                    Button(store.tr("Some sources are unavailable. Refresh", "برخی منابع در دسترس نیستند. به‌روزرسانی")) { refresh = UUID() }
                        .font(.caption)
                }
                if let existing {
                    Label(existing.available ? store.tr("Already downloaded", "دانلود شده") : store.tr("Already in Downloads", "در فهرست دانلودها"), systemImage: "checkmark.circle")
                    Button(role: .destructive) { downloads.remove(existing) } label: {
                        Label(existing.available ? store.tr("Delete Download", "حذف دانلود") : store.tr("Cancel and Delete", "لغو و حذف"), systemImage: "trash")
                    }
                } else if loading {
                    HStack { Spacer(); ProgressView(); Spacer() }
                } else if let problem {
                    RetryView(message: problem) { refresh = UUID() }
                } else if choices.isEmpty {
                    EmptyViewMessage(text: store.tr("No compatible offline source is available for this title.", "منبع سازگار برای دانلود این عنوان وجود ندارد."))
                } else {
                    Section(store.tr("Download quality", "کیفیت دانلود")) {
                        ForEach(choices) { source in
                            Button {
                                selectedSource = source.id
                            } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 4) {
                                        if source.id == choices.first?.id {
                                            Text(store.tr("Highest", "بالاترین")).font(.caption.bold()).foregroundStyle(Theme.red)
                                        }
                                        Text(source.label).foregroundStyle(.primary)
                                    }
                                    Spacer()
                                    if source.id == selectedSource { Image(systemName: "checkmark") }
                                }
                            }
                        }
                    }
                    Section {
                        Toggle(store.tr("Wi-Fi only", "فقط وای‌فای"), isOn: $wifiOnly)
                        Button {
                            guard let episode, let source = choices.first(where: { $0.id == selectedSource }) else { return }
                            downloads.enqueue(scope: store.session?.scope ?? "guest", post: post,
                                episode: episode, source: source, all: episodes, wifiOnly: wifiOnly)
                            dismiss()
                        } label: {
                            Label(store.tr("Download", "دانلود"), systemImage: "arrow.down.circle.fill")
                                .frame(maxWidth: .infinity, minHeight: 44)
                        }.buttonStyle(.borderedProminent)
                    }
                }
            }
            .navigationTitle(store.tr("Download", "دانلود"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(store.tr("Close", "بستن")) { dismiss() } } }
            .task(id: refresh) { await load() }
            .task(id: selectedEpisode) { await loadChoices() }
        }
    }

    private func load() async {
        loading = true; problem = nil; choices = []
        do {
            let catalogue = try await store.playback(post)
            try Task.checkCancellation()
            episodes = catalogue.episodes
            partial = catalogue.partial
            let chosen = episodes.contains(where: { $0.id == initialEpisode }) ? initialEpisode : (episodes.first?.id ?? "")
            if chosen.isEmpty { loading = false }
            else if selectedEpisode == chosen { await loadChoices() }
            else { selectedEpisode = chosen }
            let named = EpisodeStills.named(catalogue.episodes, await EpisodeStills.load(post, catalogue.episodes)) // the download keeps the name
            if !Task.isCancelled, episodes.count == named.count { episodes = named }
        } catch is CancellationError {} catch { loading = false; problem = error.localizedDescription }
    }

    private func loadChoices() async {
        guard let episode else { return }
        let requested = episode.id
        loading = true; choices = []; selectedSource = ""
        let eligible = downloads.downloadChoices(episode)
        let inspected = await ManifestInspector.inspect(eligible)
        guard !Task.isCancelled, selectedEpisode == requested else { return }
        choices = NativeCompatibility.ranked(inspected).filter { $0.supported && ($0.direct || $0.nativeSupported) }
        selectedSource = choices.first?.id ?? ""
        loading = false
    }
}

struct DownloadsView: View {
    @EnvironmentObject private var store: AppStore
    @EnvironmentObject private var downloads: OfflineDownloads
    @AppStorage("download-wifi-only") private var wifiOnly = true
    @State private var playing: PlaybackRequest?
    @State private var pendingRemoval: [DownloadRecord] = []
    @State private var selecting = false
    @State private var selection = Set<UUID>()
    @State private var sizes: [UUID: Int64] = [:]
    var records: [DownloadRecord] { downloads.forScope(store.session?.scope ?? "guest") }

    private var selected: [DownloadRecord] { records.filter { selection.contains($0.id) } }
    private func sizeText(_ items: [DownloadRecord]) -> String? {
        let total = items.reduce(0) { $0 + (sizes[$1.id] ?? 0) }
        return total > 0 ? ByteCountFormatter.string(fromByteCount: total, countStyle: .file) : nil
    }
    private var removalTitle: String {
        let size = sizeText(pendingRemoval).map { " (" + $0 + ")" } ?? ""
        if pendingRemoval.count == 1 { return store.tr("Delete this download?", "این دانلود حذف شود؟") + size }
        return store.tr("Delete \(pendingRemoval.count) downloads?", "\(pendingRemoval.count) دانلود حذف شود؟") + size
    }
    private func measure() async {
        let files = records.filter(\.available).compactMap { record in record.localURL.map { (record.id, $0) } }
        let measured = await Task.detached { files.map { ($0.0, DownloadPaths.size($0.1)) } }.value
        if !Task.isCancelled { sizes = Dictionary(uniqueKeysWithValues: measured) }
    }
    private func stopSelecting() { selecting = false; selection = [] }

    var body: some View {
        List(selection: $selection) {
            if let size = sizeText(records) {
                LabeledContent(store.tr("Storage Used", "فضای استفاده شده"), value: size).selectionDisabled()
            }
            if records.isEmpty {
                EmptyViewMessage(text: store.tr("No downloads yet", "هنوز دانلودی وجود ندارد"), icon: "arrow.down.circle")
                Text(store.tr("Open a movie or episode and select Download to save it for offline viewing.",
                              "یک فیلم یا قسمت را باز کنید و برای تماشای آفلاین دانلود کنید."))
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            if let error = downloads.error { Text(error).foregroundStyle(.secondary) }
            ForEach(records) { record in
                VStack(alignment: .leading, spacing: 10) {
                    HStack(alignment: .top) {
                        Artwork(url: record.post.poster, title: record.post.title.value(store.fa))
                            .frame(width: 56, height: 84).clipShape(RoundedRectangle(cornerRadius: 7))
                        VStack(alignment: .leading, spacing: 5) {
                            Text(record.post.title.value(store.fa)).font(.headline)
                            if record.post.isSeries { Text("\u{2066}" + Episode.label(record.season, record.episode) + "\u{2069}" + (record.title.value(store.fa).nilIfEmpty.map { "  " + $0 } ?? "")).font(.caption).lineLimit(1) }
                            Text([record.quality, record.available ? sizeText([record]) : nil].compactMap { $0 }.joined(separator: " · ")).font(.caption).foregroundStyle(.secondary)
                            Text(status(record)).font(.caption).foregroundStyle(record.available ? .green : .secondary)
                        }
                        Spacer()
                        if !selecting {
                            action(record)
                            Button(role: .destructive) { pendingRemoval = [record] } label: {
                                Image(systemName: "trash").frame(width: 44, height: 44)
                            }.buttonStyle(.borderless).accessibilityLabel(store.tr("Delete Download", "حذف دانلود"))
                        }
                    }
                    if record.status == .downloading || record.status == .paused {
                        ProgressView(value: record.progress)
                    }
                    if let error = record.error { Text(error).font(.footnote).foregroundStyle(.secondary) }
                }.padding(.vertical, 4)
                    .swipeActions {
                        Button { pendingRemoval = [record] } label: { Label(store.tr("Delete", "حذف"), systemImage: "trash") }.tint(.red)
                    }
            }
        }
        .environment(\.editMode, .constant(selecting ? .active : .inactive))
        .scrollContentBackground(.hidden)
        .task(id: records.filter(\.available).map(\.id)) { await measure() }
        .toolbar {
            if selecting {
                ToolbarItem(placement: .topBarTrailing) { Button(store.tr("Done", "تمام")) { stopSelecting() } }
                ToolbarItemGroup(placement: .bottomBar) {
                    Button(selected.count == records.count ? store.tr("Deselect All", "لغو انتخاب") : store.tr("Select All", "انتخاب همه")) {
                        selection = selected.count == records.count ? [] : Set(records.map(\.id))
                    }
                    Spacer()
                    Button(store.tr("Delete", "حذف") + " (\(selected.count))", role: .destructive) { pendingRemoval = selected }
                        .disabled(selected.isEmpty)
                }
            } else if !records.isEmpty {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button { selecting = true } label: { Label(store.tr("Select", "انتخاب"), systemImage: "checkmark.circle") }
                        Button(role: .destructive) { pendingRemoval = records } label: { Label(store.tr("Delete All", "حذف همه"), systemImage: "trash") }
                    } label: { Image(systemName: "ellipsis.circle") }
                        .accessibilityLabel(store.tr("Manage Downloads", "مدیریت دانلودها"))
                }
            }
        }
        .toolbar(selecting ? .hidden : .automatic, for: .tabBar)
        .navigationTitle(store.tr("Downloads", "دانلودها"))
        .fullScreenCover(item: $playing) { PlayerView(request: $0, store: store) { playing = nil }.environmentObject(store) }
        .confirmationDialog(removalTitle, isPresented: Binding(get: { !pendingRemoval.isEmpty }, set: { if !$0 { pendingRemoval = [] } }),
                            titleVisibility: .visible) {
            Button(store.tr("Delete", "حذف"), role: .destructive) {
                downloads.remove(pendingRemoval)
                pendingRemoval = []
                stopSelecting()
            }
        }
    }

    @ViewBuilder private func action(_ record: DownloadRecord) -> some View {
        switch record.status {
        case .ready where record.available:
            Button { playing = downloads.playback(record, store: store) } label: {
                Image(systemName: "play.circle.fill").font(.title2).frame(width: 44, height: 44)
            }.buttonStyle(.borderless).accessibilityLabel(store.tr("Play Offline", "پخش آفلاین"))
        case .downloading:
            Button { downloads.pause(record.id) } label: {
                Image(systemName: "pause.circle").font(.title2).frame(width: 44, height: 44)
            }.buttonStyle(.borderless).accessibilityLabel(store.tr("Pause Download", "مکث دانلود"))
        case .paused:
            Button { downloads.resume(record.id) } label: {
                Image(systemName: "arrow.down.circle").font(.title2).frame(width: 44, height: 44)
            }.buttonStyle(.borderless).accessibilityLabel(store.tr("Resume Download", "ادامه دانلود"))
        case .failed, .ready:
            Button { Task { await downloads.retry(record, store: store, wifiOnly: wifiOnly) } } label: {
                Image(systemName: "arrow.clockwise.circle").font(.title2).frame(width: 44, height: 44)
            }.buttonStyle(.borderless).accessibilityLabel(store.tr("Retry Download", "تلاش دوباره"))
        default:
            ProgressView().frame(width: 44, height: 44)
        }
    }

    private func status(_ record: DownloadRecord) -> String {
        switch record.status {
        case .ready: return record.available ? store.tr("Available offline", "آماده پخش آفلاین") : store.tr("File missing", "فایل موجود نیست")
        case .preparing: return store.tr("Preparing…", "در حال آماده‌سازی…")
        case .validating: return store.tr("Checking saved video…", "بررسی ویدیو…")
        case .downloading: return store.tr("Downloading", "در حال دانلود") + " \(Int(record.progress * 100))%"
        case .paused: return store.tr("Paused", "متوقف شده") + " \(Int(record.progress * 100))%"
        case .failed: return store.tr("Download unavailable", "دانلود در دسترس نیست")
        }
    }
}
