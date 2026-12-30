import SwiftUI

/// What the viewer thinks of a title. There is only ever one answer.
enum Opinion: CaseIterable {
    case dislike, like, love
    var icon: String { switch self { case .dislike: "hand.thumbsdown"; case .like: "hand.thumbsup"; case .love: "heart" } }
    @MainActor func name(_ store: AppStore) -> String {
        switch self {
        case .dislike: store.tr("I Don’t Like This", "دوستش ندارم")
        case .like: store.tr("I Like This", "دوستش دارم")
        case .love: store.tr("Love This", "عاشقشم")
        }
    }
}

struct TasteMark: Codable, Equatable {
    var post: Post
    /// 1 = like, -1 = dislike, 0 = neither. A dislike never hides a title: `TasteData.titles` does. Love is `favorite`, so it is also in 30nama's own Favorites.
    var rating = 0
    var watched = false
    var favorite = false
    var watchlist = false
    var date = Date()
    /// When each part was said. A sync with the TV keeps the newest of each, so a like there does not undo a watched mark from here.
    /// Marks from before this have only `date`, which counts for what they do say.
    var rated: Date?
    var watchedOn: Date?
    var listedOn: Date?
    typealias Times = (opinion: Date, watched: Date, watchlist: Date)
    var times: Times {
        (rated ?? (rating != 0 || favorite ? date : .distantPast), watchedOn ?? (watched ? date : .distantPast), listedOn ?? (watchlist ? date : .distantPast))
    }
    var empty: Bool { rating == 0 && !watched && !favorite && !watchlist }
    /// Titles that were both liked and a favorite, from before there was one button, count as loved.
    var opinion: Opinion? { rating < 0 ? .dislike : favorite ? .love : rating > 0 ? .like : nil }
}

struct TasteData: Codable, Equatable {
    var marks: [String: TasteMark] = [:]
    /// The "pick a few titles you like" question has been answered or skipped.
    var asked = false
    /// Titles finished in earlier versions have been marked as watched.
    var imported: Bool?
    /// Hidden genres, by identifier.
    var hide: [String: HiddenGenre]?
    /// Hidden titles, by identifier. They have nothing to do with the opinion about a title.
    var titles: [String: HiddenTitle]?
    /// When a mark, a hidden genre ("g:" and its identifier) or a hidden title ("t:" and its identifier) was taken back, for a TV that still has it.
    var off: [String: Date]?
}

struct HiddenGenre: Codable, Equatable {
    var name: String
    var date = Date()
}

struct HiddenTitle: Codable, Equatable {
    var post: Post
    var date = Date()
}

/// Why a title is not shown.
enum Hidden: Equatable {
    case title, genre(String)
    @MainActor func note(_ store: AppStore) -> String {
        switch self {
        case .title: store.tr("You hid this title", "این عنوان را پنهان کرده‌اید")
        case .genre(let name): store.tr("You hid \(name)", "\(name) را پنهان کرده‌اید")
        }
    }
}

/// What the app has learned: how much each genre and kind of title is liked, from -1 to 1.
struct TasteProfile {
    private(set) var genres: [String: Double] = [:]
    private(set) var kinds: [String: Double] = [:]
    /// Titles not to suggest: watched, rated, favorites, or already started.
    private(set) var seen = Set<String>()
    /// Titles that say something good about the user's taste, newest first.
    private(set) var anchors: [(post: Post, liked: Bool)] = []

    @MainActor init(store: AppStore, favorites: [Post] = []) {
        var signals: [String: (post: Post, weight: Double, date: Date, liked: Bool)] = [:]
        for record in store.data.history.values {
            seen.insert(record.id)
            let days = Date().timeIntervalSince(record.updated) / 86400
            let weight = record.fraction >= 0.6 || record.post.isSeries && record.fraction >= 0.3 ? 1.5
                : record.fraction < 0.1 && days > 14 && !record.post.isSeries ? -0.5 : 0.3
            signals[record.id] = (record.post, weight, record.updated, false)
        }
        for record in store.data.serverProgress.values { seen.insert(record.id) }
        seen.formUnion((store.taste.titles ?? [:]).keys) // hiding says nothing about genres
        for (index, post) in favorites.enumerated() {
            seen.insert(post.id)
            signals[post.id] = (post, 3, Date().addingTimeInterval(-Double(index + 1) * 7 * 86400), true)
        }
        for (id, mark) in store.taste.marks {
            if mark.rating != 0 || mark.watched || mark.favorite { seen.insert(id) }
            let weight: Double, liked: Bool
            switch mark.opinion {
            case .dislike: (weight, liked) = (-3, false)
            case .like: (weight, liked) = (2, true)
            case .love: (weight, liked) = (3, true)
            case nil: (weight, liked) = (max(signals[id]?.weight ?? 0, 1), signals[id]?.liked ?? false)
            }
            signals[id] = (mark.post, weight, mark.date, liked)
        }
        // Older history kept only genre names; learn their identifiers from newer titles.
        var slugs: [String: String] = [:]
        for signal in signals.values {
            if let known = signal.post.genreSlugs, known.count == signal.post.genres.count {
                for (name, slug) in zip(signal.post.genres, known) { slugs[name] = slug }
            }
        }
        var sum: [String: Double] = [:], count: [String: Double] = [:], kindSum: [String: Double] = [:], kindCount: [String: Double] = [:]
        for signal in signals.values {
            // Recent opinions count more; old ones fade but never disappear.
            let age = max(0, Date().timeIntervalSince(signal.date) / 86400)
            let weight = signal.weight / 3 * max(0.35, pow(0.5, age / 180))
            for genre in signal.post.genreSlugs?.nilIfEmpty ?? signal.post.genres.compactMap({ slugs[$0] }) {
                sum[genre, default: 0] += weight; count[genre, default: 0] += 1
            }
            kindSum[signal.post.kind, default: 0] += weight; kindCount[signal.post.kind, default: 0] += 1
        }
        // Dividing by (n + 2) keeps one title from deciding everything.
        for (genre, total) in sum { genres[genre] = total / ((count[genre] ?? 0) + 2) }
        for (kind, total) in kindSum { kinds[kind] = total / ((kindCount[kind] ?? 0) + 2) }
        anchors = signals.values.filter { $0.weight >= 1.5 && !($0.post.genreSlugs ?? []).isEmpty }
            .sorted { $0.date > $1.date }.map { ($0.post, $0.liked) }
    }

    var ready: Bool { genres.values.contains { $0 > 0 } }
    func topGenres(_ limit: Int, hidden: (String) -> Bool) -> [String] {
        genres.filter { !hidden($0.key) }.map { ($0.key, $0.value * Self.weight($0.key)) }.filter { $0.1 > 0 }
            .sorted { ($0.1, $0.0) > ($1.1, $1.0) }.prefix(limit).map(\.0)
    }
    // Nearly every title is tagged drama, so it says the least about taste.
    private static func weight(_ genre: String) -> Double { genre == "drama" ? 0.6 : 1 }
    func fit(_ list: [String]) -> Double {
        list.isEmpty ? 0 : list.reduce(0) { $0 + (genres[$1] ?? 0) * Self.weight($1) } / Double(list.count)
    }
    func score(_ post: Post, week: Int) -> Double {
        1.6 * fit(post.genreSlugs ?? []) + 0.4 * (kinds[post.kind] ?? 0) + 0.12 * (post.quality - 7) + 0.15 * Week.random(post.id, week)
    }
}

extension Array { var nilIfEmpty: Self? { isEmpty ? nil : self } }

extension Post {
    var kind: String { anime == true ? "anime" : isSeries ? "series" : "movie" }
    /// IMDb score pulled toward average when few people voted, plus how many 30nama members saved it.
    var quality: Double {
        let count = Double(votes ?? 0)
        return (count * (Double(imdb) ?? 0) + 3000 * 6.3) / (count + 3000) + 0.25 * log10(1 + Double(likes ?? 0))
    }
    /// What viewers and critics think together: IMDb, Rotten Tomatoes and Metacritic, then how many members saved it.
    var acclaim: Double {
        let count = Double(votes ?? 0)
        var scores = [(count * (Double(imdb) ?? 0) + 3000 * 6.3) / (count + 3000)]
        if let value = Double(rottenTomatoes), value > 0 { scores.append(value / 10) }
        if let value = Double(metacritic), value > 0 { scores.append(value / 10) }
        return scores.reduce(0, +) / Double(scores.count) + 0.5 * log10(1 + Double(likes ?? 0))
    }
    var bareTitle: String { title.english.replacingOccurrences(of: #"\s*[\(\[]?\b(19|20)\d\d[\)\]]?\s*$"#, with: "", options: .regularExpression).nilIfEmpty ?? title.english }
}

enum Week {
    /// Weeks since 1970, starting on Monday.
    static var current: Int { (Int(floor((Date().timeIntervalSince1970 + Double(TimeZone.current.secondsFromGMT())) / 86400)) + 3) / 7 }
    /// Changes every two hours.
    static var slot: Int { Int(floor((Date().timeIntervalSince1970 + Double(TimeZone.current.secondsFromGMT())) / 7200)) }
    static var day: Int { Int(floor((Date().timeIntervalSince1970 + Double(TimeZone.current.secondsFromGMT())) / 86400)) }
    /// The same 0...1 value for the same title and period.
    static func random(_ text: String, _ seed: Int) -> Double {
        var hash: UInt32 = 2166136261
        for byte in (text + ":" + String(seed)).utf8 { hash = (hash ^ UInt32(byte)) &* 16777619 }
        hash ^= hash >> 15; hash = hash &* 2246822519; hash ^= hash >> 13
        return Double(hash) / Double(UInt32.max)
    }
}

/// "Pick at least three titles you like."
struct TastePickerView: View {
    @EnvironmentObject private var store: AppStore
    @Environment(\.dismiss) private var dismiss
    @State private var popular: [Post] = []
    @State private var results: [Post] = []
    @State private var picked: [Post] = []
    /// Titles picked from search; they follow the popular ones and stay listed.
    @State private var extra: [Post] = []
    @State private var query = ""
    @State private var loading = true
    @State private var problem: String?
    @State private var refresh = UUID()
    private var term: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var shown: [Post] {
        if !term.isEmpty { return results }
        var ids = Set<String>()
        return (popular + extra).filter { ids.insert($0.id).inserted }
    }
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(store.tr("Pick 3 or more movies or series you love. Home will suggest more like them, and it keeps learning as you watch and rate.",
                                  "۳ فیلم یا سریال یا بیشتر که دوست دارید انتخاب کنید. خانه عنوان‌های مشابه پیشنهاد می‌دهد و با تماشا و امتیاز شما دقیق‌تر می‌شود."))
                        .font(.subheadline).foregroundStyle(.secondary).padding(.horizontal, 16)
                    if let problem, shown.isEmpty { RetryView(message: problem) { refresh = UUID() } }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 100, maximum: 160), spacing: 12, alignment: .top)], spacing: 16) {
                        ForEach(shown) { post in cell(post) }
                        if loading && shown.isEmpty {
                            ForEach(0..<12, id: \.self) { _ in
                                RoundedRectangle(cornerRadius: 10).fill(Theme.card).aspectRatio(2/3, contentMode: .fit).overlay { ProgressView() }
                            }
                        }
                    }.padding(.horizontal, 16)
                    if !loading && !term.isEmpty && results.isEmpty { EmptyViewMessage(text: store.tr("No matching titles", "عنوانی یافت نشد"), icon: "magnifyingglass") }
                }.padding(.vertical, 12)
            }
            .background(Theme.background)
            .navigationTitle(store.tr("What do you like?", "چه دوست دارید؟"))
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: store.tr("Search any title", "جستجوی هر عنوان"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(store.taste.asked ? store.tr("Cancel", "انصراف") : store.tr("Skip", "رد کردن")) { store.finishTastePicker([]); dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(picked.count < 3 ? "\(picked.count)/3" : store.tr("Done (\(picked.count))", "تمام (\(picked.count))")) { store.finishTastePicker(picked); dismiss() }
                        .disabled(picked.count < 3)
                }
            }
            .task(id: refresh) { await loadPopular() }
            .task(id: "\(term)-\(refresh)") {
                results = []
                guard !term.isEmpty else { return }
                loading = true
                do {
                    try await Task.sleep(for: .milliseconds(400))
                    results = try await store.request("search", ["query": term, "streamonly": "false", "page": "1"], ttl: 600).posts
                } catch { if !Task.isCancelled { problem = error.localizedDescription } }
                if !Task.isCancelled { loading = false }
            }
        }.interactiveDismissDisabled()
    }
    private func cell(_ post: Post) -> some View {
        let on = picked.contains { $0.id == post.id }
        return Button {
            if on { picked.removeAll { $0.id == post.id } } else {
                picked.append(post)
                if !extra.contains(where: { $0.id == post.id }) && !term.isEmpty { extra.append(post) }
            }
        } label: {
            VStack(alignment: .leading, spacing: 6) {
                Artwork(url: post.poster, title: post.title.value(store.fa)).aspectRatio(2/3, contentMode: .fit)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                    .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(on ? Theme.red : .clear, lineWidth: 3) }
                    .overlay(alignment: .bottomTrailing) {
                        if on { Image(systemName: "checkmark.circle.fill").font(.title2).foregroundStyle(.white, Theme.red).padding(6) }
                    }
                Text(post.title.value(store.fa)).font(.caption).lineLimit(2).foregroundStyle(.primary)
            }
        }.buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
    private func loadPopular() async {
        loading = true; problem = nil
        defer { loading = false }
        var lists: [[Post]] = []
        do {
            // A mix of kinds, so the answer says something about each of them.
            for query in [TitleQuery(kind: "movie", score: 7.5), TitleQuery(kind: "series", score: 7.5), TitleQuery(kind: "anime", score: 8)] {
                lists.append(try await Array(query.run(store, page: 1).filter { store.hidden($0) == nil }.prefix(query.kind == "anime" ? 8 : 24)))
            }
        } catch is CancellationError { return } catch { problem = error.localizedDescription }
        // Shown once all lists are in, so no title changes place.
        popular = (0..<24).flatMap { index in lists.compactMap { $0.indices.contains(index) ? $0[index] : nil } }
    }
}

/// Settings page listing everything the suggestions are based on.
struct TasteView: View {
    @EnvironmentObject private var store: AppStore
    @State private var choosing = false
    @State private var confirming = false
    private func marks(_ test: (TasteMark) -> Bool) -> [TasteMark] { store.taste.marks.values.filter(test).sorted { $0.date > $1.date } }
    var body: some View {
        List {
            Section {
                Button { choosing = true } label: { Label(store.tr("Choose Titles You Like", "انتخاب عنوان‌های محبوب"), systemImage: "plus.circle") }
            } footer: {
                Text(store.tr("Suggestions also use your 30nama favorites and what you watch in this app. Swipe a title to remove it.",
                              "پیشنهادها از علاقه‌مندی‌های ۳۰نما و تماشای شما در این برنامه هم استفاده می‌کنند. برای حذف، عنوان را بکشید."))
            }
            section(store.tr("You Love", "عاشقشان هستید"), marks { $0.opinion == .love }) { store.rate($0, nil) }
            section(store.tr("You Like", "دوست دارید"), marks { $0.opinion == .like }) { store.rate($0, nil) }
            section(store.tr("You Don’t Like", "دوست ندارید"), marks { $0.opinion == .dislike }) { store.rate($0, nil) }
            let titles = (store.taste.titles ?? [:]).values.sorted { $0.date > $1.date }
            if !titles.isEmpty {
                Section(store.tr("Hidden Titles", "عنوان‌های پنهان")) {
                    ForEach(titles, id: \.post.id) { hidden in
                        HStack {
                            Text(hidden.post.title.value(store.fa)); Spacer()
                            Button(store.tr("Show Again", "نمایش دوباره")) { store.hideTitle(hidden.post, false) }.buttonStyle(.borderless)
                        }
                    }
                }
            }
            let genres = (store.taste.hide ?? [:]).sorted { $0.value.date > $1.value.date }
            if !genres.isEmpty {
                Section(store.tr("Hidden Genres", "ژانرهای پنهان")) {
                    ForEach(genres, id: \.key) { slug, genre in
                        HStack {
                            Text(genre.name); Spacer()
                            Button(store.tr("Show Again", "نمایش دوباره")) { store.hideGenre(slug, genre.name, false) }.buttonStyle(.borderless)
                        }
                    }
                }
            }
            section(store.tr("Watched", "دیده شده"), marks { $0.watched }) { store.setWatched($0, false) }
            Section {
                Button(store.tr("Reset Taste", "بازنشانی سلیقه"), role: .destructive) { confirming = true }
            } footer: { Text(store.tr("Clears what you like and love. Watched marks, dislikes and hidden titles stay.", "عنوان‌هایی که دوست دارید پاک می‌شوند. علامت‌های دیده شده، عنوان‌هایی که دوست ندارید و عنوان‌های پنهان می‌مانند.")) }
        }
        .scrollContentBackground(.hidden).background(Theme.background)
        .navigationTitle(store.tr("Your Taste", "سلیقه شما"))
        .sheet(isPresented: $choosing) { TastePickerView().environmentObject(store) }
        .confirmationDialog(store.tr("Reset your taste?", "سلیقه بازنشانی شود؟"), isPresented: $confirming, titleVisibility: .visible) {
            Button(store.tr("Reset Taste", "بازنشانی سلیقه"), role: .destructive) { store.resetTaste() }
        }
    }
    @ViewBuilder private func section(_ title: String, _ marks: [TasteMark], remove: @escaping (Post) -> Void) -> some View {
        if !marks.isEmpty {
            Section(title) {
                ForEach(marks, id: \.post.id) { mark in
                    NavigationLink(value: mark.post) { Text(mark.post.title.value(store.fa)) }
                        .swipeActions { Button(store.tr("Remove", "حذف"), role: .destructive) { remove(mark.post) } }
                }
            }
        }
    }
}
