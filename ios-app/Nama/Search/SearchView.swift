import SwiftUI

/// Titles whose name contains the typed letters, wherever they are. Same rules as tizen-app/js/screens.js.
@MainActor
private final class TitleNames {
    struct Match: Identifiable {
        let id: String, name: String, year: Int, post: Post?, listed: Discover.Listed?
    }
    private struct Known {
        let id: String, english: String, persian: String, keys: (english: String, persian: String), year: Int, weight: Double
        let post: Post?, listed: Discover.Listed?
    }
    private static let bundled = Discover.bundled.map {
        Known(id: $0.imdb, english: $0.title, persian: "", keys: (key($0.title), ""), year: $0.year, weight: 4, post: nil, listed: $0)
    }
    private var pool: [Known] = []
    private var ids = Set<String>()

    func add(_ posts: [Post]) {
        for post in posts where ids.insert(post.id).inserted {
            // The year is shown beside the name.
            let year = Int(post.year.prefix(4)) ?? 0
            let english = post.title.english.hasSuffix(String(year)) || post.title.english.hasSuffix("(\(year))") ? post.bareTitle : post.title.english
            pool.append(Known(id: "p" + post.id, english: english, persian: post.title.persian, keys: (Self.key(english), Self.key(post.title.persian)),
                              year: year, weight: log10(1 + Double(post.votes ?? 0)), post: post, listed: nil))
        }
    }
    /// The start of a name comes first, then the start of a word, then the inside of one.
    func matches(_ text: String, fa: Bool, limit: Int = 6) -> [Match] {
        let wanted = Self.key(text)
        guard !wanted.isEmpty else { return [] }
        var hits: [(known: Known, rank: Int, name: String, key: String)] = []
        for known in pool + Self.bundled {
            let names = [(known.english, known.keys.english), (known.persian, known.keys.persian)]
            for (name, key) in fa ? names.reversed() : names {
                if let rank = Self.rank(key, wanted) { hits.append((known, rank, name, key)); break }
            }
        }
        hits.sort { ($0.rank, -$0.known.weight) < ($1.rank, -$1.known.weight) }
        // The same film from the bundled list is left out when 30nama's own entry is there.
        var seen = Set(hits.filter { $0.known.post != nil }.map { "\($0.key)|\($0.known.year)" })
        let shown = hits.filter { hit in
            guard hit.known.post == nil else { return true }
            guard !(-1...1).contains(where: { seen.contains("\(hit.key)|\(hit.known.year + $0)") }) else { return false }
            return seen.insert("\(hit.key)|\(hit.known.year)").inserted
        }
        return shown.prefix(limit).map { Match(id: $0.known.id, name: $0.name, year: $0.known.year, post: $0.known.post, listed: $0.known.listed) }
    }
    /// `posts` with `extra` put in by how well the name fits, each title once.
    func placed(_ extra: [Post], in posts: [Post], for text: String, fa: Bool) -> [Post] {
        let wanted = Self.key(text), concerned = Set((extra + posts).map { "p" + $0.id })
        var ranks: [String: Int] = [:]
        for known in pool where concerned.contains(known.id) {
            let keys = fa ? [known.keys.persian, known.keys.english] : [known.keys.english, known.keys.persian]
            ranks[known.id] = keys.lazy.compactMap { Self.rank($0, wanted) }.first
        }
        func rank(_ post: Post) -> Int { ranks["p" + post.id] ?? 9 }
        var out = posts, have = Set(posts.map(\.id))
        for post in extra where have.insert(post.id).inserted {
            out.insert(post, at: out.firstIndex { rank($0) > rank(post) } ?? out.count)
        }
        return out
    }
    private static func rank(_ key: String, _ wanted: String) -> Int? {
        if key.isEmpty { return nil }
        if key == wanted { return 0 }
        if key.hasPrefix(wanted) { return 1 }
        if key.contains(" " + wanted) { return 2 }
        if key.contains(wanted) { return 3 }
        let words = wanted.split(separator: " ")
        if words.count > 1 && words.allSatisfy({ (" " + key).contains(" " + $0) }) { return 4 }
        // "spiderman"
        return wanted.count > 3 && key.replacingOccurrences(of: " ", with: "").contains(wanted.replacingOccurrences(of: " ", with: "")) ? 4 : nil
    }
    /// "Pride & Prejudice" and "pride and prejudice" become the same text; so do Arabic and Persian letters.
    private static func key(_ text: String) -> String {
        let letters = text.compactMap { letter -> Character? in
            switch letter {
            case "'", "’", "`": return nil
            case "ي", "ى": return "ی"
            case "ك": return "ک"
            default:
                if !letter.isASCII, let digit = letter.wholeNumberValue, (0...9).contains(digit) { return Character(String(digit)) }
                return letter
            }
        }
        return Discover.plain(String(letters))
    }
}

private struct AdvancedSearchCard: View {
    @EnvironmentObject private var store: AppStore
    var body: some View {
        NavigationLink(value: Route.advancedSearch) {
            HStack(spacing: 14) {
                Image(systemName: "slider.horizontal.3").font(.title3).foregroundStyle(Theme.red)
                VStack(alignment: .leading, spacing: 3) {
                    Text(store.tr("Advanced Search", "جستجوی پیشرفته")).font(.headline)
                    Text(store.tr("By genre, year, country, rating or award", "بر اساس ژانر، سال، کشور، امتیاز یا جایزه")).font(.footnote).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.forward").font(.footnote.weight(.semibold)).foregroundStyle(.secondary)
            }.padding(14).background(Theme.card, in: RoundedRectangle(cornerRadius: 12)).contentShape(Rectangle())
        }.buttonStyle(.plain).padding(.horizontal)
    }
}

struct SearchView: View {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var links = AppLinks.shared
    @State private var query = ""
    @State private var results: [Post] = []
    @State private var popular: [Post] = []
    @State private var loading = false
    @State private var error: String?
    @State private var page = 1
    @State private var pages = 1
    @State private var refresh = UUID()
    @State private var known = TitleNames()
    @State private var names: [TitleNames.Match] = []
    @State private var opened: Post?
    @State private var opening: String?
    @State private var shown: String?
    private var asked: String { "\(query)-\(store.language)-\(store.viewer)-\(refresh)" }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    VStack(spacing: 10) { AskCard(); AdvancedSearchCard() }
                    if !store.data.recentSearches.isEmpty {
                        HStack {
                            Text(store.tr("Recent Searches", "جستجوهای اخیر")).font(.headline)
                            Spacer()
                            Button(store.tr("Clear", "پاک کردن")) { store.clearSearches() }
                        }.padding(.horizontal)
                        ForEach(store.data.recentSearches, id: \.self) { term in
                            Button { query = term } label: {
                                HStack { Image(systemName: "clock"); Text(term); Spacer(); Image(systemName: "arrow.up.left") }
                                    .padding(.horizontal).frame(minHeight: 44)
                            }.buttonStyle(.plain)
                        }
                    }
                    PosterRail(title: store.tr("Popular Now", "محبوب‌ترین‌ها"), posts: popular)
                } else {
                    if !names.isEmpty { nameList }
                    if !results.isEmpty { PosterGrid(posts: results) }
                    if loading || error == nil && page < pages { MoreLoader(loading: loading) { if shown == asked { await search(query, nextPage: true) } } }
                    else if error == nil && results.isEmpty {
                        EmptyViewMessage(text: store.tr("No matching titles", "عنوانی یافت نشد"), icon: "magnifyingglass")
                        VStack(spacing: 10) { AskCard(text: query.trimmingCharacters(in: .whitespacesAndNewlines)); AdvancedSearchCard() }
                    }
                }
                if let error { RetryView(message: error) { if results.isEmpty { refresh = UUID() } else { Task { await search(query, nextPage: true) } } } }
            }.padding(.vertical)
        }
        .onChange(of: links.query, initial: true) { _, text in if let text { query = text; links.query = nil } }
        .navigationDestination(item: $opened) { DetailView(initial: $0) }
        .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: store.tr("Movies, series, people", "فیلم، سریال، افراد"))
        .onSubmit(of: .search) {
            let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
            if !term.isEmpty { store.rememberSearch(term) }
        }
        .task(id: asked) {
            // Also runs on coming back from a title, when the results are already there.
            if shown == asked && !results.isEmpty { return }
            shown = asked
            results = []; page = 1; pages = 1; error = nil; opening = nil
            showNames()
            if query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                if let home = try? await store.request("home_stream", ttl: 90), !Task.isCancelled {
                    known.add(home.object.values.flatMap(\.posts))
                    popular = Array((home["suggested"].posts.isEmpty ? home["movies"].posts : home["suggested"].posts).filter { store.hidden($0) == nil }.prefix(15))
                }
            } else {
                loading = true
                do { try await Task.sleep(for: .milliseconds(400)); await search(query, nextPage: false) }
                catch {}
            }
        }
    }
    /// Names under the search field; choosing one opens the title.
    private var nameList: some View {
        VStack(spacing: 0) {
            ForEach(names) { match in
                Button { Task { await open(match) } } label: {
                    HStack(spacing: 12) {
                        Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
                        Text(marked(match.name)).lineLimit(1)
                        Spacer(minLength: 8)
                        if opening == match.id { ProgressView() }
                        else if match.year > 0 { Text(String(match.year)).font(.subheadline).foregroundStyle(.secondary) }
                    }.padding(.horizontal).frame(minHeight: 44).contentShape(Rectangle())
                }.buttonStyle(.plain)
            }
        }
    }
    private func marked(_ name: String) -> AttributedString {
        var text = AttributedString(name)
        if let range = text.range(of: query.trimmingCharacters(in: .whitespacesAndNewlines), options: [.caseInsensitive, .diacriticInsensitive]) {
            text[range].foregroundColor = Theme.red
            text[range].font = .body.bold()
        }
        return text
    }
    private func showNames() {
        if !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { known.add(Discover.shared.posts(store)) }
        names = known.matches(query, fa: store.fa)
    }
    private func open(_ match: TitleNames.Match) async {
        guard opening == nil else { return }
        store.rememberSearch(match.name)
        if let post = match.post { opened = post; return }
        guard let listed = match.listed else { return }
        opening = match.id
        let post = try? await Discover.shared.lookup(listed, store)
        guard opening == match.id else { return } // something else was typed meanwhile
        opening = nil
        if let post { opened = post } else { query = match.name } // not found under this exact name: search for it
    }
    private func search(_ term: String, nextPage: Bool) async {
        let normalized = term.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "ي", with: "ی").replacingOccurrences(of: "ك", with: "ک")
        guard !normalized.isEmpty else { return }
        loading = true; error = nil
        let requestedPage = nextPage ? page + 1 : 1
        do {
            // "streamonly" would also hide titles that 30nama has only as files, and the app plays those too.
            let result = try await store.request("search", ["query": normalized, "streamonly": "false", "page": String(requestedPage)], ttl: 600)
            guard !Task.isCancelled, term == query else { return }
            page = requestedPage; pages = max(1, result["pages"].int)
            if nextPage {
                var seen = Set(results.map(\.id)); results += result.posts.filter { seen.insert($0.id).inserted }
            } else { results = result.posts }
            known.add(result.posts)
            showNames()
            // A title that is known by name has its picture here too, also when 30nama has it on a later page.
            if !nextPage { results = known.placed(names.compactMap(\.post), in: results, for: term, fa: store.fa) }
            if !results.isEmpty { store.rememberSearch(term.trimmingCharacters(in: .whitespacesAndNewlines)) }
            if !nextPage {
                // Names from the bundled lists have no picture yet: ask 30nama for them.
                loading = results.isEmpty
                for listed in names.compactMap(\.listed) {
                    guard let post = try? await Discover.shared.lookup(listed, store) else { continue }
                    guard !Task.isCancelled, term == query else { return }
                    known.add([post])
                    results = known.placed([post], in: results, for: term, fa: store.fa)
                }
                guard !Task.isCancelled, term == query else { return }
                showNames()
                if !results.isEmpty { return } // "loading" may belong to the next page by now
            }
        } catch is CancellationError {} catch { if term == query && !Task.isCancelled { self.error = error.localizedDescription } }
        if term == query && !Task.isCancelled { loading = false }
    }
}
