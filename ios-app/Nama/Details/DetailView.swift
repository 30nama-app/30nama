import SwiftUI

struct DetailView: View {
    @EnvironmentObject private var store: AppStore
    @EnvironmentObject private var downloads: OfflineDownloads
    let initial: Post
    var autoPlay = false
    @State private var detail: Post?
    @State private var catalogue: PlaybackCatalogue?
    @State private var season = "1"
    @State private var watchlist = false
    @State private var favorite = false
    @State private var membershipLoaded = false
    @State private var changing = false
    @State private var fetching = true
    @State private var error: String?
    @State private var playbackError: String?
    @State private var playback: PlaybackRequest?
    @State private var showDownloads = false
    @State private var showQualities = false
    @State private var chosen: (index: Int, source: MediaSource)?
    @State private var removing: [DownloadRecord] = []
    @State private var forgetting = false
    @State private var refresh = UUID()
    @State private var autoStarted = false
    /// The episodes before the one where the viewer is are shown too.
    @State private var earlier = false
    @State private var stills: [Int: EpisodeStill] = [:]
    @State private var similar: [Post] = []
    /// What the eye button just did, shown for a moment.
    @State private var wording: String?
    var post: Post { detail ?? initial }
    var episodes: [Episode] { catalogue?.episodes ?? [] }
    var seasons: [String] { Array(Set(episodes.map(\.season))).sorted { $0.localizedStandardCompare($1) == .orderedAscending } }
    var resume: ProgressRecord? { store.resume(post.id) }
    var resumeIndex: Int { store.goesOn(post, episodes)?.index ?? 0 }
    /// What Play does, and for a series with which episode.
    private var playWords: (verb: String, episode: String) {
        let resuming = store.tr("Resume", "ادامه"), play = store.tr("Play", "پخش")
        func apart(_ label: String) -> String { "\u{2066}" + label + "\u{2069}" } // stays in this order in Persian too
        guard !episodes.isEmpty else { return resume.map { (resuming, post.isSeries && !$0.episode.isEmpty ? apart(Episode.label($0.season, $0.episode)) : "") } ?? (play, "") }
        guard let next = store.goesOn(post, episodes) else { return (play, "") }
        return (next.time > 0 ? resuming : play, post.isSeries && !episodes[next.index].number.isEmpty ? apart(episodes[next.index].episodeLabel) : "")
    }

    private var scope: String { store.session?.scope ?? "guest" }
    private var saved: [DownloadRecord] { downloads.saved(scope: scope, post: post) }
    private func savedRecord(_ episode: Episode) -> DownloadRecord? {
        downloads.saved(scope: scope, post: post, episode: episode, only: episodes.count == 1)
    }
    /// A download that can start before (or without) an answer from 30nama.
    private var instantDownload: DownloadRecord? {
        guard episodes.isEmpty else { return nil }
        let records = saved
        if !post.isSeries { return records.first }
        if let resume, let match = records.first(where: { $0.localEpisode()?.matches(resume) == true }) { return match }
        guard !fetching else { return nil }
        return store.goesOn(post, records.compactMap { $0.localEpisode() }).flatMap { records.indices.contains($0.index) ? records[$0.index] : nil } ?? records.first
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                ZStack(alignment: .bottomLeading) {
                    Artwork(url: post.cover ?? post.poster, title: post.title.value(store.fa)).aspectRatio(16/9, contentMode: .fit)
                    LinearGradient(colors: [.clear, Theme.background], startPoint: .center, endPoint: .bottom)
                    Text(post.title.value(store.fa)).font(.largeTitle.bold()).padding()
                }.overlay(alignment: .topTrailing) { TrailerButton(post: post) }
                VStack(alignment: .leading, spacing: 15) {
                    let other = post.title.value(!store.fa)
                    if other != post.title.value(store.fa) && !other.isEmpty { Text(other).font(.title3).foregroundStyle(.secondary) }
                    if post.hasScores { ScoreBadges(post: post) }
                    let facts = post.facts(fa: store.fa)
                    if !facts.isEmpty { Text(facts).font(.subheadline).foregroundStyle(.secondary) }
                    if !post.genres.isEmpty { Text(post.genres.joined(separator: " · ")).font(.subheadline).foregroundStyle(.secondary) }
                    actions
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 8) { qualities; PlayOnTV(post: post, style: .pill) }
                        VStack(alignment: .leading, spacing: 10) { qualities; PlayOnTV(post: post, style: .pill) }
                    }
                    if store.listProblem == post.id {
                        Label(store.tr("Your rating is saved, but your Favorites on 30nama could not be updated.", "نظر شما ذخیره شد، ولی علاقه‌مندی‌های شما در ۳۰نما به‌روز نشد."), systemImage: "exclamationmark.triangle")
                            .font(.subheadline).foregroundStyle(.secondary)
                    }
                    if let hidden = store.hidden(post) {
                        HStack {
                            Label(hidden.note(store), systemImage: "nosign").font(.subheadline).foregroundStyle(.secondary)
                            Spacer()
                            Button(store.tr("Show Again", "نمایش دوباره")) { store.show(post) }.font(.subheadline).buttonStyle(.borderless).frame(minHeight: 44)
                        }
                    }
                    if !saved.isEmpty {
                        HStack {
                            Label(post.isSeries ? store.tr("\(saved.count) downloaded", "\(saved.count) قسمت دانلود شده")
                                    : store.tr("Downloaded. Plays from this device.", "دانلود شده؛ از همین دستگاه پخش می‌شود."),
                                  systemImage: "checkmark.circle.fill").font(.subheadline).foregroundStyle(.green)
                            Spacer()
                            Button(role: .destructive) { removing = saved } label: {
                                Label(post.isSeries ? store.tr("Delete All", "حذف همه") : store.tr("Delete", "حذف"), systemImage: "trash")
                                    .font(.subheadline).frame(minHeight: 44)
                            }.buttonStyle(.borderless)
                        }
                    }
                    if fetching { ProgressView().frame(maxWidth: .infinity) }
                    if let error { RetryView(message: error) { refresh = UUID() } }
                    if let playbackError { RetryView(message: playbackError) { refresh = UUID() } }
                    if store.started(post.id) {
                        VStack(alignment: .leading, spacing: 4) {
                            if let resume { ProgressView(value: resume.fraction).tint(Theme.red) }
                            Button { forgetting = true } label: {
                                Label(store.tr("Remove from Continue Watching", "حذف از ادامه تماشا"), systemImage: "xmark")
                                    .font(.subheadline).foregroundStyle(.secondary).frame(minHeight: 44).contentShape(Rectangle())
                            }.buttonStyle(.plain)
                        }
                    }
                    Text(post.plot.value(store.fa)).font(.body)
                    TitleVerdict(post: post)
                    if !post.cast.isEmpty {
                        Text(store.tr("Cast", "بازیگران")).font(.headline)
                        Text(post.cast.joined(separator: " · ")).foregroundStyle(.secondary)
                    }
                    if post.isSeries && !episodes.isEmpty {
                        let mark = store.marks(post), watched = Dictionary(grouping: episodes.filter { mark($0)?.watched == true }, by: \.season).mapValues(\.count)
                        HStack(alignment: .firstTextBaseline) {
                            Text(store.tr("Episodes", "قسمت‌ها")).font(.title2.bold())
                            Spacer()
                            let count = watched.values.reduce(0, +)
                            if count > 0 { Text(store.tr("\(count) of \(episodes.count) watched", "\(count) از \(episodes.count) دیده شده")).font(.footnote).foregroundStyle(.secondary) }
                        }
                        if seasons.count > 1 {
                            Picker(store.tr("Season", "فصل"), selection: $season) {
                                ForEach(seasons, id: \.self) { season in
                                    let all = episodes.count { $0.season == season }, seen = watched[season] ?? 0
                                    Text(store.tr("Season", "فصل") + " " + season + (seen == 0 ? "" : seen == all ? "  ✓" : "  ·  \u{2066}\(seen)/\(all)\u{2069}")).tag(season)
                                }
                            }.pickerStyle(.menu)
                        }
                        // Opens where the viewer is: the ones before it wait behind one row.
                        let list = episodes.indices.filter { episodes[$0].season == season }, goes = store.goesOn(post, episodes)
                        let at = goes.flatMap { list.firstIndex(of: $0.index) } ?? 0, hidden = earlier || at < 3 ? 0 : at - 1
                        if hidden > 0 {
                            Button { withAnimation { earlier = true } } label: {
                                Label(store.tr("Episodes \(episodes[list[0]].number)–\(episodes[list[hidden - 1]].number)", "قسمت‌های \(episodes[list[0]].number) تا \(episodes[list[hidden - 1]].number)"), systemImage: "chevron.up")
                                    .font(.subheadline.weight(.medium)).foregroundStyle(.secondary).frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle())
                            }.buttonStyle(.plain)
                        }
                        ForEach(list.dropFirst(hidden), id: \.self) { index in
                            episodeRow(index, mark(episodes[index]), here: goes?.index == index ? (goes?.time ?? 0) > 0 ? store.tr("You are here", "اینجا هستید") : store.tr("Up next", "بعدی") : nil)
                        }
                    }
                }.padding(.horizontal, 16)
                PosterRail(title: store.tr("More Like This", "مشابه این عنوان"), posts: similar)
            }.padding(.bottom, 24)
        }
        .navigationBarTitleDisplayMode(.inline)
        .task(id: "\(post.id)-\(detail == nil)-\(episodes.count)") {
            guard detail != nil else { return }
            let found = await EpisodeStills.load(post, episodes)
            guard !Task.isCancelled else { return } // another list of episodes came meanwhile
            stills = found
            if let catalogue { self.catalogue = catalogue.named(like: EpisodeStills.named(episodes, stills)) } // for the player and the lists of episodes
        }
        .task(id: "\(post.id)-\(detail == nil)-\(store.language)") {
            guard detail != nil, similar.isEmpty else { return }
            let posts = await Discover.shared.moreLike(post, store)
            if !Task.isCancelled { similar = posts.count < 3 ? [] : posts }
        }
        .task(id: "\(refresh)-\(store.viewer)-\(store.language)") { await load() }
        .sheet(isPresented: $showDownloads) {
            DownloadPickerView(post: post, initialEpisode: episodes.indices.contains(resumeIndex) ? episodes[resumeIndex].id : "")
        }
        .sheet(isPresented: $showQualities, onDismiss: {
            guard let choice = chosen else { return }
            chosen = nil
            Task { await play(index: choice.index, source: choice.source) }
        }) {
            QualityPickerView(episodes: episodes, index: resumeIndex) { chosen = ($0, $1); showQualities = false }.environmentObject(store)
        }
        .confirmationDialog(removing.count > 1 ? store.tr("Delete \(removing.count) downloads?", "\(removing.count) دانلود حذف شود؟")
                                : store.tr("Delete this download?", "این دانلود حذف شود؟"),
                            isPresented: Binding(get: { !removing.isEmpty }, set: { if !$0 { removing = [] } }), titleVisibility: .visible) {
            Button(store.tr("Delete", "حذف"), role: .destructive) { downloads.remove(removing); removing = [] }
        }
        .confirmationDialog(store.tr("Remove from Continue Watching?", "از ادامه تماشا حذف شود؟"), isPresented: $forgetting, titleVisibility: .visible) {
            Button(store.tr("Remove", "حذف"), role: .destructive) { Task { try? await store.dismiss(post) } }
        } message: {
            Text(store.tr("Your place is forgotten, and it leaves History and the AI picks. Your rating stays, and so do the marks on episodes.",
                          "جای شما فراموش می‌شود و از تاریخچه و پیشنهادهای هوش مصنوعی هم می‌رود. نظر شما و علامت قسمت‌ها می‌ماند."))
        }
        .onChange(of: season) { earlier = false }
        .onChange(of: playback == nil) { _, closed in
            // Back from the player: the list goes to where it stopped, perhaps in the next season.
            if closed, episodes.indices.contains(resumeIndex) { earlier = false; season = episodes[resumeIndex].season }
        }
        .fullScreenCover(item: $playback) { request in PlayerView(request: request, store: store) { playback = nil }.environmentObject(store) }
    }
    /// What this title is available in. Play itself is not changed: it starts with the quality from Settings.
    @ViewBuilder private var qualities: some View {
        let sources = episodes.indices.contains(resumeIndex) ? episodes[resumeIndex].sources.filter { !$0.url.isFileURL } : []
        if !sources.isEmpty {
            let top = sources.map(\.height).max() ?? 0
            Button { showQualities = true } label: {
                HStack(spacing: 6) {
                    Image(systemName: "4k.tv")
                    Text(store.tr("Quality", "کیفیت") + (top > 0 ? store.tr(" · up to \(top)p", " · تا \(top)p") : ""))
                    Image(systemName: "chevron.forward").font(.caption2.weight(.semibold)).foregroundStyle(.secondary)
                }.font(.footnote.weight(.semibold)).padding(.horizontal, 14).frame(height: 32)
                    .background(.white.opacity(0.12), in: Capsule()).contentShape(Rectangle().inset(by: -6))
            }.buttonStyle(.plain)
        }
    }
    /// One compact row: Play, then round icon buttons. On a narrow phone the episode goes under the word, or Play shows only its icon.
    private var actions: some View {
        ViewThatFits(in: .horizontal) { actionRow(.line); actionRow(.stacked); actionRow(.icon) }
    }
    private enum PlayStyle { case line, stacked, icon }
    private func actionRow(_ style: PlayStyle) -> some View {
        let words = playWords, whole = words.verb + (words.episode.isEmpty ? "" : " " + words.episode)
        return HStack(spacing: 7) {
            Button { Task { await play() } } label: {
                HStack(spacing: 6) {
                    Image(systemName: "play.fill")
                    if style == .line { Text(whole) }
                    else if style == .stacked {
                        VStack(alignment: .leading, spacing: 0) {
                            Text(words.verb).font(.footnote.weight(.semibold))
                            if !words.episode.isEmpty { Text(words.episode).font(.caption2.weight(.medium)).opacity(0.85) }
                        }
                    }
                }
                    .accessibilityElement(children: .ignore).accessibilityLabel(whole)
                    .font(.subheadline.weight(.semibold)).lineLimit(1).padding(.horizontal, 16).frame(height: 36)
                    .foregroundStyle(.white).background(Theme.red, in: Capsule())
            }.buttonStyle(.plain).fixedSize()
                .disabled(waitingToPlay).opacity(waitingToPlay ? 0.5 : 1)
            Button { Task { await toggleWatchlist() } } label: { ActionIcon(name: watchlist ? "bookmark.fill" : "bookmark", on: watchlist) }
                .disabled(changing || store.signedIn && !membershipLoaded)
                .accessibilityLabel(store.tr("Watchlist", "لیست تماشا"))
            RateButton(post: post, listed: $favorite)
            if store.signedIn || post.freeDownload {
                Button { showDownloads = true } label: { ActionIcon(name: "arrow.down.to.line", on: false) }
                    .accessibilityLabel(store.tr("Download", "دانلود"))
            }
            Button {
                store.setWatched(post, !store.isWatched(post.id))
                withAnimation { wording = store.isWatched(post.id) ? store.tr("Watched", "دیده شده") : store.tr("Not watched", "دیده نشده") }
            } label: { ActionIcon(name: store.isWatched(post.id) ? "eye.fill" : "eye", on: store.isWatched(post.id)) }
                .accessibilityLabel(store.isWatched(post.id) ? store.tr("Watched", "دیده شده") : store.tr("Mark as Watched", "علامت‌گذاری به عنوان دیده شده"))
            .overlay(alignment: .top) {
                if let wording {
                    Text(wording).font(.caption2.bold()).foregroundStyle(.white).fixedSize()
                        .padding(.horizontal, 8).padding(.vertical, 5).background(Theme.card, in: Capsule())
                        .offset(y: -30).transition(.opacity).allowsHitTesting(false)
                }
            }
            .task(id: wording) {
                guard wording != nil, (try? await Task.sleep(for: .seconds(2))) != nil else { return }
                withAnimation { wording = nil }
            }
            Spacer(minLength: 0)
        }.buttonStyle(.plain)
    }
    private var waitingToPlay: Bool { fetching && store.signedIn && instantDownload == nil }
    private func load() async {
        fetching = true; error = nil; playbackError = nil; membershipLoaded = false
        defer { fetching = false }
        async let metadata = try? store.request("single", ["post_id": initial.id], ttl: 600)
        async let membership = store.membership(initial.id)
        async let early = store.signedIn ? try? store.playback(initial) : nil
        if let value = await metadata, let post = Post(value) { detail = post }
        let list = await membership
        if let list {
            watchlist = list.watchlist
            favorite = list.favorite
            membershipLoaded = true
        }
        if Task.isCancelled { return }
        if let result = await early, !result.episodes.isEmpty { catalogue = result }
        else if store.signedIn || post.freeStream || post.freeDownload {
            do { catalogue = try await store.playback(post) }
            catch { playbackError = error.localizedDescription }
        }
        if let result = catalogue, result.episodes.indices.contains(resumeIndex) { season = result.episodes[resumeIndex].season }
        if let catalogue { store.noteFinished(post, catalogue) }
        if detail == nil { error = store.tr("Some title details are unavailable.", "برخی جزئیات در دسترس نیست.") }
        if autoPlay && !autoStarted {
            autoStarted = true
            await play()
        }
    }
    private func episodeRow(_ index: Int, _ mark: EpisodeMark?, here: String?) -> some View {
        let episode = episodes[index]
        return Button { Task { await play(index: index) } } label: {
            HStack {
                EpisodeLabel(episode: episode, still: stills[index], mark: mark, here: here)
                Spacer()
                if savedRecord(episode) != nil {
                    Image(systemName: "arrow.down.circle.fill").foregroundStyle(.green)
                        .accessibilityLabel(store.tr("Downloaded", "دانلود شده"))
                }
                Image(systemName: "chevron.forward")
            }.frame(minHeight: 52).padding(12).background(Theme.card, in: RoundedRectangle(cornerRadius: 10))
                .overlay { if here != nil { RoundedRectangle(cornerRadius: 10).strokeBorder(Theme.red.opacity(0.7), lineWidth: 1.5) } }
        }.buttonStyle(.plain)
            .contextMenu {
                PlayOnTV(post: post, episode: episode)
                let done = mark?.watched == true
                Button { store.setWatched(post, episode, !done) } label: {
                    Label(done ? store.tr("Mark as Not Watched", "این قسمت را ندیده‌ام") : store.tr("Mark as Watched", "این قسمت را دیده‌ام"), systemImage: done ? "eye.slash" : "eye")
                }
                if let record = savedRecord(episode) {
                    Button(role: .destructive) { removing = [record] } label: {
                        Label(store.tr("Delete Download", "حذف دانلود"), systemImage: "trash")
                    }
                }
            }
    }
    private func play(index: Int? = nil, source: MediaSource? = nil) async {
        // A saved copy starts at once, without asking 30nama for stream links.
        if let record = instantDownload, index == nil {
            playbackError = nil
            playback = downloads.playback(record, store: store)
            return
        }
        let wanted = index ?? resumeIndex
        if let catalogue, episodes.indices.contains(wanted),
           (source == nil && savedRecord(episodes[wanted]) != nil) || (catalogue.fresh && !catalogue.partial) {
            playbackError = nil
            let position = store.place(post, episodes[wanted])
            playback = PlaybackRequest(post: post, catalogue: catalogue, index: wanted, position: position, source: source)
            return
        }
        if !store.signedIn && !post.freeStream && !post.freeDownload { store.loginPresented = true; return }
        let oldEpisode = index.flatMap { episodes.indices.contains($0) ? episodes[$0] : nil }
        fetching = true; playbackError = nil
        defer { fetching = false }
        do {
            let result = try await store.playback(post).named(like: episodes)
            catalogue = result
            guard !result.episodes.isEmpty else { throw ProviderError.unavailable }
            let chosen = oldEpisode.flatMap { old in result.episodes.firstIndex { $0.sameEpisode(as: old) } } ??
                store.goesOn(post, result.episodes)?.index ?? 0
            let position = store.place(post, result.episodes[chosen])
            playback = PlaybackRequest(post: post, catalogue: result, index: chosen, position: position, source: source)
        } catch { playbackError = error.localizedDescription }
    }
    private func toggleWatchlist() async {
        guard store.signedIn else { store.loginPresented = true; return }
        changing = true
        defer { changing = false }
        do {
            try await store.setListed(post, group: "watchlist", on: !watchlist)
            watchlist.toggle()
        } catch { self.error = error.localizedDescription }
    }
}

/// The qualities of a movie or an episode. Choosing one plays it, for this time only.
private struct QualityPickerView: View {
    @EnvironmentObject private var store: AppStore
    @Environment(\.dismiss) private var dismiss
    let episodes: [Episode]
    @State var index: Int
    let onPick: (Int, MediaSource) -> Void
    @State private var sources: [MediaSource] = []
    @State private var loading = true

    var body: some View {
        let best = MediaSource.preferred(sources, mix: AudioMix(rawValue: UserDefaults.standard.string(forKey: "preferred-audio-mix") ?? ""))
        NavigationStack {
            List {
                if episodes.count > 1 {
                    Picker(store.tr("Episode", "قسمت"), selection: $index) {
                        ForEach(Array(episodes.enumerated()), id: \.offset) { Text($1.episodeLabel + " " + $1.title.value(store.fa)).tag($0) }
                    }
                }
                Section {
                    if loading { HStack { Spacer(); ProgressView(); Spacer() } }
                    else if sources.isEmpty { EmptyViewMessage(text: store.tr("No compatible source is available for this title.", "منبع سازگار برای این عنوان وجود ندارد.")) }
                    ForEach(sources) { source in
                        Button { onPick(index, source) } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 4) {
                                    if source.id == best?.id { Text(store.tr("Highest", "بالاترین")).font(.caption.bold()).foregroundStyle(Theme.red) }
                                    Text(source.label).foregroundStyle(.primary)
                                }
                                Spacer()
                                Image(systemName: "play.fill").foregroundStyle(.secondary)
                            }
                        }
                    }
                } footer: {
                    Text(store.tr("Play starts with the quality chosen in Settings. One chosen here is used this time only.",
                                  "دکمهٔ پخش با کیفیتی که در تنظیمات انتخاب شده شروع می‌کند. کیفیتی که اینجا انتخاب کنید فقط برای همین بار است."))
                }
            }
            .navigationTitle(store.tr("Quality", "کیفیت"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(store.tr("Close", "بستن")) { dismiss() } } }
            .task(id: index) {
                loading = true; sources = []
                let found = NativeCompatibility.ranked(await ManifestInspector.inspect(episodes[index].sources.filter { !$0.url.isFileURL }))
                guard !Task.isCancelled else { return }
                sources = found.filter(\.supported); loading = false
            }
        }
        .presentationDetents([.medium, .large])
    }
}

struct ActionIcon: View {
    let name: String
    let on: Bool
    @Environment(\.isEnabled) private var enabled
    var body: some View {
        Image(systemName: name).font(.system(size: 15, weight: .semibold))
            .foregroundStyle(on ? Theme.red : .white)
            .frame(width: 36, height: 36).background(.white.opacity(0.12), in: Circle())
            .opacity(enabled ? 1 : 0.5)
            .contentShape(Rectangle().inset(by: -4))
    }
}

/// One button for what you think of a title. It opens three choices; pressing the current one again takes it back.
struct RateButton: View {
    @EnvironmentObject private var store: AppStore
    let post: Post
    /// The title is in 30nama's Favorites.
    @Binding var listed: Bool
    @State private var open = false
    private var opinion: Opinion? { store.opinion(post.id, listed: listed) }
    var body: some View {
        Button { open = true } label: { ActionIcon(name: opinion.map { $0.icon + ".fill" } ?? "hand.thumbsup", on: opinion != nil) }
            .accessibilityLabel(store.tr("Rate", "نظر شما")).accessibilityValue(opinion?.name(store) ?? "")
            .sensoryFeedback(.selection, trigger: opinion)
            .popover(isPresented: $open, arrowEdge: .bottom) {
                VStack(spacing: 14) {
                    HStack(alignment: .top, spacing: 6) { ForEach(Opinion.allCases, id: \.self) { choice($0) } }
                    Divider()
                    HStack(spacing: 8) {
                        Button { open = false; store.hideTitle(post, !store.titleHidden(post.id)) } label: { extra(HideTitle.words(post, store), HideTitle.icon(post, store)) }.buttonStyle(.plain)
                        if !(post.genreSlugs ?? []).isEmpty {
                            Menu { GenreButtons(post: post) } label: { extra(store.tr("Hide a Genre", "پنهان کردن ژانر"), "nosign") }.buttonStyle(.plain)
                        }
                    }
                }
                .padding(16).fixedSize(horizontal: true, vertical: true)
                .presentationCompactAdaptation(.popover)
                .environment(\.layoutDirection, store.fa ? .rightToLeft : .leftToRight)
            }
    }
    private func extra(_ words: String, _ icon: String) -> some View {
        Label(words, systemImage: icon).font(.footnote).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.8).frame(maxWidth: .infinity, minHeight: 36).contentShape(Rectangle())
    }
    private func choice(_ value: Opinion) -> some View {
        let on = opinion == value
        return Button {
            store.rate(post, on ? nil : value)
            listed = false // from here on this device's own answer counts
            open = false
        } label: {
            VStack(spacing: 8) {
                Image(systemName: on ? value.icon + ".fill" : value.icon).font(.system(size: 22, weight: .semibold))
                    .foregroundStyle(.white).frame(width: 54, height: 54)
                    .background(on ? Theme.red : .white.opacity(0.12), in: Circle())
                Text(value.name(store)).font(.caption.weight(on ? .semibold : .regular)).multilineTextAlignment(.center).lineLimit(2)
            }.frame(width: 84).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// The same three choices in the long-press menu on posters.
struct RateMenu: View {
    @EnvironmentObject private var store: AppStore
    let post: Post
    var body: some View {
        ForEach([Opinion.love, .like, .dislike], id: \.self) { value in
            Toggle(isOn: Binding { store.opinion(post.id) == value } set: { store.rate(post, $0 ? value : nil) }) {
                Label(value.name(store), systemImage: value.icon)
            }
        }
    }
}

/// Hides one title for good, or brings it back. Apart from the rating: a disliked title is still shown.
struct HideTitle: View {
    @EnvironmentObject private var store: AppStore
    let post: Post
    var body: some View {
        Button { store.hideTitle(post, !store.titleHidden(post.id)) } label: { Label(Self.words(post, store), systemImage: Self.icon(post, store)) }
    }
    static func words(_ post: Post, _ store: AppStore) -> String { store.titleHidden(post.id) ? store.tr("Show Again", "نمایش دوباره") : store.tr("Hide This Title", "پنهان کردن این عنوان") }
    static func icon(_ post: Post, _ store: AppStore) -> String { store.titleHidden(post.id) ? "arrow.uturn.backward" : "eye.slash" }
}

/// Hides a whole genre, or brings it back.
struct GenreMenu: View {
    @EnvironmentObject private var store: AppStore
    let post: Post
    var body: some View {
        if !(post.genreSlugs ?? []).isEmpty {
            Menu { GenreButtons(post: post) } label: { Label(store.tr("Hide a Genre", "پنهان کردن یک ژانر"), systemImage: "nosign") }
        }
    }
}

struct GenreButtons: View {
    @EnvironmentObject private var store: AppStore
    let post: Post
    var body: some View {
        let slugs = post.genreSlugs ?? []
        ForEach(Array(slugs.enumerated()), id: \.element) { index, slug in
            let name = slugs.count == post.genres.count ? post.genres[index] : slug, hidden = store.genreHidden(slug)
            Button { store.hideGenre(slug, name, !hidden) } label: {
                Label(hidden ? store.tr("Show \(name) Again", "\(name) دوباره نشان داده شود") : store.tr("Hide All \(name)", "همهٔ \(name) را پنهان کن"),
                      systemImage: hidden ? "arrow.uturn.backward" : "nosign")
            }
        }
    }
}
