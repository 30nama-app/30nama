import SwiftUI

struct HomeView: View {
    @EnvironmentObject private var store: AppStore
    @State private var home: JSONValue = .null
    @State private var continueRecords: [ProgressRecord] = []
    @State private var error: String?
    @State private var loading = true
    @State private var refresh = UUID()
    @ObservedObject private var discover = Discover.shared
    @State private var choosingTaste = false
    @Environment(\.scenePhase) private var phase
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                if loading && home.isNull { ProgressView().frame(maxWidth: .infinity).padding(60) }
                if let error { RetryView(message: error) { refresh = UUID() } }
                HeroCarousel(slides: slides)
                PosterRail(title: store.tr("Continue Watching", "ادامه تماشا"), posts: continueRecords.map(\.post),
                           progress: Dictionary(continueRecords.map { ($0.id, $0.fraction) }, uniquingKeysWith: { a, _ in a }),
                           onRemove: { post in
                               withAnimation { continueRecords.removeAll { $0.id == post.id } }
                               Task { try? await store.dismiss(post) }
                           }, own: true)
                PickRail(filler: Array(discover.rows.flatMap(\.posts).prefix(6)))
                ForEach(discover.rows) { row in
                    PosterRail(title: row.title.value(store.fa), posts: row.posts, more: row.more)
                }
                if !home.isNull && !store.taste.marks.values.contains(where: { $0.opinion == .like || $0.opinion == .love }) {
                    Button { choosingTaste = true } label: {
                        Label(store.tr("Pick titles you like for better suggestions", "برای پیشنهاد بهتر، عنوان‌های محبوبتان را انتخاب کنید"), systemImage: "hand.thumbsup")
                            .font(.subheadline.weight(.medium)).frame(maxWidth: .infinity, minHeight: 44)
                    }.buttonStyle(.bordered).padding(.horizontal, 16)
                }
                if !loading && error == nil && home.object.isEmpty { EmptyViewMessage(text: store.tr("No titles available", "عنوانی یافت نشد")) }
            }.padding(.bottom, 24)
        }
        .task(id: "\(store.viewer)-\(store.language)-\(refresh)") { await load() }
        .refreshable { await load() }
        .onAppear { discover.turnIfDue(store) }
        .onChange(of: phase) { _, value in if value == .active { discover.turnIfDue(store) } }
        .onChange(of: store.taste) { _, _ in discover.tasteChanged(store, home: home) }
        .sheet(isPresented: $choosingTaste) { TastePickerView().environmentObject(store) }
        .onChange(of: store.data.dismissed) { _, gone in continueRecords.removeAll { gone.contains($0.id) } }
        .onChange(of: store.data.history.mapValues(\.updated)) { _, _ in
            var seen = Set<String>()
            let current = continueRecords.compactMap { record -> ProgressRecord? in
                guard !store.data.dismissed.contains(record.id) else { return nil }
                seen.insert(record.id)
                return store.resume(record.id) ?? store.readyForNext(record.id)
            }
            let local = store.data.history.values.filter { !seen.contains($0.id) && (!$0.finished || store.readyForNext($0.id) != nil) && !store.data.dismissed.contains($0.id) && store.data.serverProgress[$0.id] == nil }
            continueRecords = (current + local).sorted { $0.updated > $1.updated }
        }
    }
    /// What you were watching, then this week's popular titles. 30nama's own picks fill in until those are ready.
    private var slides: [HeroSlide] {
        var result: [HeroSlide] = []
        if let current = continueRecords.first(where: { !$0.finished && !store.data.dismissed.contains($0.id) }) {
            result.append(HeroSlide(id: "continue", label: LocalizedTitle(english: "Continue Watching", persian: "ادامه تماشا"), post: current.post))
        }
        result += discover.heroes.filter { $0.post.id != result.first?.post.id }
        for post in home["hero_header"].posts where result.count < 5 && store.hidden(post) == nil && !result.contains(where: { $0.post.id == post.id }) {
            result.append(HeroSlide(id: "featured:" + post.id, label: LocalizedTitle(english: "Featured", persian: "ویژه"), post: post))
        }
        return result
    }
    private func load() async {
        loading = true; error = nil
        defer { loading = false }
        discover.start(store, home: home)
        Task { await store.sendDismissals() }
        async let cw = store.signedIn ? try? store.request("continue_watching", retry: false) : nil
        do {
            let value = try await store.request("home_stream")
            try Task.checkCancellation()
            home = value
            discover.start(store, home: value)
            // Asked once, when Home opens for the first time.
            if !store.taste.asked && !store.loginPresented { choosingTaste = true }
        } catch is CancellationError {} catch { self.error = error.localizedDescription }
        let progress = await cw
        if !Task.isCancelled {
            if let progress { continueRecords = store.continueWatching(progress) }
            else { continueRecords = store.data.history.values.filter { !$0.finished }.sorted { $0.updated > $1.updated } }
        }
    }
}

struct HeroCarousel: View {
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
    @AppStorage("reduce-motion") private var reduceMotion = false
    let slides: [HeroSlide]
    @State private var current: String?
    var body: some View {
        if !slides.isEmpty {
            VStack(spacing: 10) {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(spacing: 0) {
                        ForEach(slides) { slide in
                            HeroView(slide: slide).containerRelativeFrame(.horizontal)
                        }
                    }.scrollTargetLayout()
                }
                .scrollTargetBehavior(.paging)
                .scrollPosition(id: $current)
                .frame(height: 380)
                HStack(spacing: 6) {
                    ForEach(slides) { slide in
                        let on = slide.id == (current ?? slides.first?.id)
                        Capsule().fill(on ? Theme.red : .white.opacity(0.3)).frame(width: on ? 18 : 6, height: 6)
                    }
                }.animation(.easeOut(duration: 0.2), value: current).accessibilityHidden(true)
            }
            .task(id: "\(current ?? "")-\(slides.map(\.id).joined())") {
                // Moves on by itself; a swipe starts the wait again.
                guard slides.count > 1, !reduceMotion, !systemReduceMotion, !UIAccessibility.isVoiceOverRunning else { return }
                do { try await Task.sleep(for: .seconds(7)) } catch { return }
                let index = slides.firstIndex { $0.id == current } ?? 0
                withAnimation(.easeInOut(duration: 0.5)) { current = slides[(index + 1) % slides.count].id }
            }
        }
    }
}

struct HeroView: View {
    @EnvironmentObject private var store: AppStore
    let slide: HeroSlide
    private var post: Post { slide.post }
    var body: some View {
        ZStack(alignment: .bottomLeading) {
            NavigationLink(value: post) {
                ZStack {
                    Artwork(url: post.cover ?? post.poster, title: post.title.value(store.fa))
                    LinearGradient(colors: [.clear, .black.opacity(0.92)], startPoint: .center, endPoint: .bottom)
                }
            }.buttonStyle(.plain).accessibilityLabel(post.title.value(store.fa))
            VStack(alignment: .leading, spacing: 8) {
                Text(slide.label.value(store.fa)).font(.caption.weight(.bold)).foregroundStyle(Theme.red)
                Text(post.title.value(store.fa)).font(.title.bold()).lineLimit(2)
                let facts = Text(post.facts(fa: store.fa)).font(.footnote.monospacedDigit()).foregroundStyle(.white.opacity(0.85)).lineLimit(1)
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 10) { ScoreBadges(post: post); facts }
                    VStack(alignment: .leading, spacing: 8) { ScoreBadges(post: post); facts }
                }
                Text(post.plot.value(store.fa)).font(.footnote).lineLimit(2)
                NavigationLink(value: Route.play(post)) {
                    Label(store.resume(post.id) != nil ? store.tr("Resume", "ادامه") : store.tr("Play", "پخش"), systemImage: "play.fill")
                        .font(.subheadline.weight(.semibold)).padding(.horizontal, 16).frame(height: 36)
                        .foregroundStyle(.white).background(Theme.red, in: Capsule())
                }.buttonStyle(.plain).padding(.top, 2)
            }.padding(18).foregroundStyle(.white)
        }.clipShape(RoundedRectangle(cornerRadius: 12)).padding(.horizontal, 16)
    }
}

struct BrowseView: View {
    @EnvironmentObject private var store: AppStore
    @State private var categories: [Category] = []
    @State private var genres: [Category] = []
    @State private var error: String?
    @State private var loading = true
    @State private var refresh = UUID()
    var body: some View {
        List {
            NavigationLink(value: Route.advancedSearch) {
                Label(store.tr("Advanced Search", "جستجوی پیشرفته"), systemImage: "line.3.horizontal.decrease.circle")
            }
            if loading { ProgressView() }
            if let error { RetryView(message: error) { refresh = UUID() } }
            Section(store.tr("Categories", "دسته‌ها")) { links(categories) }
            Section(store.tr("Streaming Services", "سرویس‌های پخش")) { links(Catalogue.shared.services) }
            Section(store.tr("Studios", "استودیوها")) { links(Catalogue.shared.studios) }
            Section(store.tr("Awards", "جوایز")) {
                ForEach(Catalogue.shared.ceremonies) { ceremony in
                    if let first = Catalogue.shared.awards(ceremony.id).first {
                        NavigationLink(store.fa ? ceremony.fa : ceremony.en, value: Route.award(AwardQuery(award: first.id, winners: true)))
                    }
                }
                DisclosureGroup(store.tr("Nominees by Year", "نامزدها بر اساس سال")) {
                    ForEach(News.shared.years(), id: \.self) { year in NavigationLink(String(year), value: Route.award(AwardQuery(year: year))) }
                }
            }
            Section {
                ForEach(genres) { genre in
                    let hidden = store.genreHidden(genre.id)
                    NavigationLink(value: Route.category(genre)) {
                        HStack {
                            Text(genre.name).foregroundStyle(hidden ? .tertiary : .primary)
                            if hidden { Spacer(); Label(store.tr("Hidden by you", "پنهان شده"), systemImage: "nosign").font(.caption).foregroundStyle(.secondary) }
                        }
                    }
                    .swipeActions {
                        Button(hidden ? store.tr("Show Again", "نمایش دوباره") : store.tr("Don't Show", "نشان نده")) { store.hideGenre(genre.id, genre.name, !hidden) }.tint(hidden ? .gray : Theme.red)
                    }
                }
            } header: { Text(store.tr("Genres", "ژانرها")) } footer: { Text(store.tr("Swipe a genre to hide it from suggestions.", "برای پنهان کردن از پیشنهادها، ژانر را بکشید.")) }
        }.scrollContentBackground(.hidden)
            .task(id: "\(refresh)-\(store.language)") {
                loading = true; error = nil
                defer { loading = false }
                do {
                    let value = try await store.request("menu", ttl: 21600)
                    categories = value["categories"].array.compactMap(Category.init)
                    genres = value["genres"].array.compactMap(Category.init)
                } catch is CancellationError {} catch { self.error = error.localizedDescription }
            }
    }
    private func links(_ list: [Catalogue.Shelf]) -> some View {
        ForEach(list) { shelf in NavigationLink(store.fa ? shelf.fa : shelf.en, value: Route.shelf(shelf)) }
    }
    private func links(_ list: [Category]) -> some View {
        ForEach(list) { category in NavigationLink(category.name, value: Route.category(category)) }
    }
}

/// One streaming service or studio.
struct ShelfView: View {
    @EnvironmentObject private var store: AppStore
    let shelf: Catalogue.Shelf
    @State private var series = true
    @State private var posts: [Post] = []
    @State private var page = 0
    @State private var more = true
    @State private var loading = false
    @State private var error: String?
    private var studio: Bool { shelf.items != nil }
    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                if !studio {
                    Picker(store.tr("Type", "نوع"), selection: $series) {
                        Text(store.tr("Series", "سریال‌ها")).tag(true)
                        Text(store.tr("Movies", "فیلم‌ها")).tag(false)
                    }.pickerStyle(.segmented).padding(.horizontal, 16)
                }
                PosterGrid(posts: posts.filter { !store.titleHidden($0.id) })
                if let error { RetryView(message: error) { Task { await load() } } }
                else if loading || more && page > 0 { MoreLoader(loading: loading) { await load() } }
                else if posts.isEmpty && page > 0 { EmptyViewMessage(text: store.tr("No titles", "عنوانی یافت نشد")) }
            }.padding(.vertical)
        }
        .background(Theme.background)
        .navigationTitle(store.fa ? shelf.fa : shelf.en)
        .task(id: series) {
            // Also runs on coming back from a title, when the list is already there.
            if shown != series { posts = []; page = 0; more = true }
            if page == 0 { await load() }
        }
    }
    @State private var shown: Bool?
    private func load() async {
        let kind = series
        shown = kind; loading = true; error = nil
        let before = posts.count
        do {
            // Titles come in small parts and show at once; go on until there are enough of them.
            while more && posts.count - before < 30 {
                let result = try await Discover.shared.page(shelf, series: kind, number: page, store)
                guard kind == series else { return }
                try Task.checkCancellation()
                var seen = Set(posts.map(\.id))
                posts += result.posts.filter { seen.insert($0.id).inserted }
                page += 1; more = result.more
            }
        } catch is CancellationError {} catch { if kind == series && !Task.isCancelled { self.error = error.localizedDescription } }
        if kind == series { loading = false }
    }
}

struct ArchiveView: View {
    @EnvironmentObject private var store: AppStore
    let category: Category
    @State private var sort = "date"
    var body: some View {
        VStack {
            Picker(store.tr("Sort", "مرتب‌سازی"), selection: $sort) {
                Text(store.tr("Newest", "جدیدترین")).tag("date")
                Text(store.tr("Popular", "محبوب‌ترین")).tag("favorite")
                Text(store.tr("Updated", "به‌روز شده")).tag("update")
            }.pickerStyle(.segmented).padding(.horizontal)
            PagedPosts(action: "archive", fields: ["slugs": category.id, "streamonly": "true", "orderby": sort, "order": "desc"])
                .id(sort)
        }.navigationTitle(category.name)
    }
}

struct PagedPosts: View {
    @EnvironmentObject private var store: AppStore
    let action: String
    let fields: [String: String]
    var own = false
    @State private var posts: [Post] = []
    @State private var page = 0
    @State private var pages = 1
    @State private var loading = false
    @State private var error: String?
    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                PosterGrid(posts: own ? posts : posts.filter { !store.titleHidden($0.id) }, own: own)
                if let error { RetryView(message: error) { Task { await load() } } }
                else if loading || page > 0 && page < pages { MoreLoader(loading: loading) { await load() } }
                else if posts.isEmpty && page > 0 { EmptyViewMessage(text: store.tr("No titles", "عنوانی یافت نشد")) }
            }.padding(.vertical)
        }
        .task { if page == 0 { await load() } }
        .refreshable {
            // A page that is still on its way belongs to the old list.
            while loading && !Task.isCancelled { try? await Task.sleep(for: .milliseconds(100)) }
            page = 0; posts = []; await load()
        }
    }
    private func load() async {
        guard !loading else { return }
        loading = true; error = nil
        defer { loading = false }
        var params = fields; params["page"] = String(page + 1)
        do {
            let result = try await store.request(action, params)
            try Task.checkCancellation()
            page += 1; pages = max(1, result["pages"].int)
            var seen = Set(posts.map(\.id))
            posts += result.posts.filter { seen.insert($0.id).inserted }
        } catch is CancellationError {} catch { self.error = error.localizedDescription }
    }
}
