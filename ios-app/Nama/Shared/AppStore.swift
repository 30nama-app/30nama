import SwiftUI
import CryptoKit

@MainActor
final class AppStore: ObservableObject {
    /// One for the screens, the connection to the TV and Siri.
    static let shared = AppStore()
    let provider = Provider()
    @Published private(set) var session: SessionRecord?
    @Published private(set) var data = AccountData()
    @Published private(set) var taste = TasteData()
    @Published private(set) var picks: PickList?
    /// What else AI has for this profile, see AIMine.
    @Published private(set) var mine = AIMine()
    /// The title whose rating is saved here but did not reach 30nama's Favorites.
    @Published private(set) var listProblem: String?
    private var favoriteWork: Task<Void, Never>?
    @Published var language: String { didSet { UserDefaults.standard.set(language, forKey: "language"); Task { await configure() } } }
    @Published var loginPresented = false
    /// Who is watching: empty for the account's own profile, whose lists live on 30nama.
    @Published private(set) var profileID = ""
    @Published private var book = ProfileBook()
    @Published var choosingProfile = false
    @Published var accountError: String?
    @Published var persistenceError: String?
    private var reportTail: Task<Void, Never>?
    private var reportCount = 0
    private var accountEpoch = 0
    private var sessionCheck: Task<Bool, Never>?

    init() {
        language = UserDefaults.standard.string(forKey: "language") ?? "en"
        session = KeychainStore.load(SessionRecord.self, key: "provider-session-v1")
        openBook()
        profileID = book.list.contains { $0.id == book.last } ? book.last : ""
        choosingProfile = signedIn && (!book.list.isEmpty || !book.seen)
        loadData()
    }
    var fa: Bool { language == "fa" }
    var signedIn: Bool { session != nil }
    func tr(_ en: String, _ fa: String) -> String { self.fa ? fa : en }
    private var scope: String { session?.scope ?? "guest" }
    /// The account and the profile. The account's own profile keeps the names used before there were profiles.
    var viewer: String { Self.viewer(scope, profileID) }
    private static func viewer(_ scope: String, _ profile: String) -> String { profile.isEmpty ? scope : scope + "-p-" + profile }
    private func file(_ kind: String, _ name: String) -> URL {
        URL.applicationSupportDirectory.appending(path: "Nama", directoryHint: .isDirectory).appending(path: "\(kind)-\(name).json")
    }

    // MARK: Profiles

    /// 30nama has one list per account. Any other profile keeps its own here and on the TV, and never reports to 30nama.
    var onDeviceOnly: Bool { !profileID.isEmpty }
    var profiles: [Profile] {
        [book.main ?? Profile(name: session?.account.name.nilIfEmpty ?? tr("Me", "من"))] + book.list
    }
    var profile: Profile { profiles.first { $0.id == profileID } ?? profiles[0] }
    /// A colour nobody has yet.
    var freeProfileColor: String {
        let used = profiles.map(\.color)
        return Profile.colors.first { !used.contains($0) } ?? Profile.colors[0]
    }
    private func openBook() {
        book = signedIn ? (try? JSONDecoder().decode(ProfileBook.self, from: Data(contentsOf: file("profiles", scope)))) ?? ProfileBook() : ProfileBook()
    }
    private func saveBook() {
        do { try write(book, "profiles", scope) } catch { persistenceError = tr("Unable to save profiles.", "ذخیره پروفایل‌ها ممکن نیست.") }
    }
    private func write(_ value: some Encodable, _ kind: String, _ name: String) throws {
        let url = file(kind, name)
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(value).write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }
    func use(_ id: String) {
        if id != profileID {
            profileID = id
            loadData()
            Discover.shared.profileChanged()
        }
        book.last = id
        book.seen = true
        saveBook()
        choosingProfile = false
    }
    func saveProfile(_ profile: Profile) {
        var profile = profile
        profile.changed = Date()
        if profile.id.isEmpty { book.main = profile }
        else if let index = book.list.firstIndex(where: { $0.id == profile.id }) { book.list[index] = profile }
        else if profiles.count < Profile.limit { book.list.append(profile) }
        saveBook()
    }
    /// `at`: when it was deleted, if that was on the TV.
    func removeProfile(_ id: String, at: Date = Date()) {
        guard !id.isEmpty else { return }
        if let profile = book.list.first(where: { $0.id == id }) { book.gone = (book.gone ?? [:]).merging([profile.mark: at]) { $1 } }
        book.list.removeAll { $0.id == id }
        if book.last == id { book.last = "" }
        saveBook()
        if profileID == id {
            profileID = ""
            loadData()
            Discover.shared.profileChanged()
        }
        for kind in ["account", "taste", "picks", "ai"] { try? FileManager.default.removeItem(at: file(kind, Self.viewer(scope, id))) }
    }
    /// Which lists hold this title. Nothing when 30nama did not answer.
    func membership(_ id: String) async -> (watchlist: Bool, favorite: Bool)? {
        if onDeviceOnly {
            func has(_ group: String) -> Bool { data.lists?[group]?.contains { $0.id == id } == true }
            return (has("watchlist"), has("favorite"))
        }
        guard signedIn, let list = try? await request("user_mylist", retry: false) else { return nil }
        func has(_ group: String) -> Bool { list[group]["post"].array.contains { $0.text == id } }
        return (has("watchlist"), has("favorite"))
    }
    func setListed(_ post: Post, group: String, on: Bool) async throws {
        if onDeviceOnly {
            keepListed(post, group: group, on: on)
        } else {
            _ = try await request("user_list", ["action": "add", "group": group, "post_id": post.id], retry: false) // the same call adds and removes
        }
        noteList(post, group: group, on: on)
    }
    private func keepListed(_ post: Post, group: String, on: Bool) {
        data.keepListed(post, group: group, on: on)
        saveData()
    }
    /// 30nama moves its own list on to the next episode. Here a series whose last seen episode is finished stays, so the next one can start.
    func readyForNext(_ id: String) -> ProgressRecord? {
        guard onDeviceOnly, let record = data.history[id], record.finished, record.post.isSeries,
              !isWatched(id), !data.dismissed.contains(id) else { return nil }
        return record
    }
    /// Everything that is kept for one profile.
    private struct Person { var id: String, data: AccountData, taste: TasteData, picks: PickList?, mine: AIMine }
    private func person(_ id: String) -> Person {
        if id == profileID { return Person(id: id, data: data, taste: taste, picks: picks, mine: mine) }
        return read(id)
    }
    private func read(_ id: String) -> Person {
        let name = Self.viewer(scope, id)
        func open<T: Decodable>(_ kind: String, _ name: String) -> T? { (try? Data(contentsOf: file(kind, name))).flatMap { try? JSONDecoder().decode(T.self, from: $0) } }
        // Titles picked as a guest move along with the first sign-in.
        func guest() -> TasteData? { signedIn && id.isEmpty ? open("taste", "guest").map { (old: TasteData) in TasteData(marks: old.marks, asked: old.asked, hide: old.hide, titles: old.titles) } : nil }
        var person = Person(id: id, data: open("account", name) ?? AccountData(), taste: open("taste", name) ?? guest() ?? TasteData(), picks: open("picks", name), mine: open("ai", name) ?? AIMine())
        guard person.taste.imported != true else { return person }
        // Once: titles finished before the app kept watched marks.
        for record in person.data.history.values where record.finished && person.taste.marks[record.id]?.watched != true
            && (!record.post.isSeries || Date().timeIntervalSince(record.updated) > 14 * 86400) {
            var mark = person.taste.marks[record.id] ?? TasteMark(post: record.post, date: record.updated)
            mark.watchedOn = nil
            mark.watched = true
            person.taste.marks[record.id] = mark
        }
        person.taste.imported = true
        do { try write(person.taste, "taste", name) } catch { persistenceError = tr("Unable to save your taste.", "ذخیره سلیقه ممکن نیست.") }
        return person
    }
    private func loadData() {
        let person = read(profileID)
        (data, taste, picks, mine) = (person.data, person.taste, person.picks, person.mine)
    }
    func keep(_ list: PickList) {
        picks = list
        try? write(list, "picks", viewer)
    }
    func change(_ edit: (inout AIMine) -> Void) {
        var new = mine
        edit(&new)
        new.trim()
        mine = new
        try? write(new, "ai", viewer)
    }
    /// Finished or marked as watched: the ones you liked first, then the latest. A rewatch in progress is under Continue Watching.
    var watchAgain: [Post] {
        func liked(_ mark: TasteMark) -> Int { mark.opinion == .love ? 2 : mark.opinion == .like ? 1 : 0 }
        return taste.marks.values.filter { mark in
            guard mark.watched && mark.rating >= 0 else { return false }
            guard !data.dismissed.contains(mark.post.id), let current = resume(mark.post.id) else { return true }
            return current.updated < mark.date || Date().timeIntervalSince(current.updated) > 14 * 86400
        }.sorted { (liked($0), $0.date) > (liked($1), $1.date) }.map(\.post)
    }
    private func saveTaste() {
        do { try write(taste, "taste", viewer) } catch { persistenceError = tr("Unable to save your taste.", "ذخیره سلیقه ممکن نیست.") }
    }
    private func mark(_ post: Post, _ change: (inout TasteMark) -> Void) {
        let old = taste.marks[post.id], off = taste.off?[post.id] ?? .distantPast, times: TasteMark.Times = old?.times ?? (off, off, off), now = Date()
        var mark = old ?? TasteMark(post: post)
        if !(post.genreSlugs ?? []).isEmpty { mark.post = post }
        mark.date = now
        change(&mark)
        mark.rated = mark.rating != old?.rating ?? 0 || mark.favorite != old?.favorite ?? false ? now : times.opinion
        mark.watchedOn = mark.watched != old?.watched ?? false ? now : times.watched
        mark.listedOn = mark.watchlist != old?.watchlist ?? false ? now : times.watchlist
        taste.marks[post.id] = mark.empty ? nil : mark
        taste.off = (taste.off ?? [:]).merging([post.id: mark.date]) { $1 }.filter { !($0.key == post.id && !mark.empty) }
        saveTaste()
    }
    /// The one opinion about a title, or nil to take it back. Love is also 30nama's own Favorites list, which follows in the background.
    func rate(_ post: Post, _ opinion: Opinion?) {
        let loved = self.opinion(post.id, listed: Discover.shared.favorites(self).contains { $0.id == post.id }) == .love
        mark(post) { $0.rating = opinion == .dislike ? -1 : opinion == .like ? 1 : 0; $0.favorite = opinion == .love }
        if opinion != .love { Discover.shared.forget(post.id, self) }
        listProblem = nil
        followFavorites([post], telling: opinion == .love || loved)
    }
    /// Makes 30nama's Favorites say the same as the opinions about these titles. After a sync nothing is added: whoever loved a title has
    /// done that already, and it may have been taken off on 30nama's own site since.
    private func followFavorites(_ posts: [Post], adding: Bool = true, telling: Bool = false) {
        if onDeviceOnly { for post in posts { data.follow(taste.marks[post.id], post) }; saveData(); return }
        guard signedIn, !posts.isEmpty else { return }
        let viewer = viewer, before = favoriteWork
        favoriteWork = Task {
            await before?.value // one 30nama call both adds and removes, so two must never overlap
            guard viewer == self.viewer else { return }
            let list = try? await request("user_mylist", retry: false), listed = Set(list?["favorite"]["post"].array.map(\.text) ?? [])
            for post in posts {
                guard viewer == self.viewer else { return }
                let love = opinion(post.id) == .love
                if love && !adding || list != nil && listed.contains(post.id) == love { continue }
                var done = false
                if list != nil { done = (try? await request("user_list", ["action": "add", "group": "favorite", "post_id": post.id], retry: false)) != nil }
                if !done && telling && viewer == self.viewer { listProblem = post.id }
            }
        }
    }
    /// What the viewer thinks of a title. `listed`: it is in 30nama's Favorites, perhaps from another app.
    func opinion(_ id: String, listed: Bool = false) -> Opinion? { taste.marks[id]?.opinion ?? (listed ? .love : nil) }
    /// Hidden titles and genres leave every suggestion. A hidden title is then only found by searching, dimmed; a hidden genre stays in Browse, dimmed.
    func hidden(_ post: Post) -> Hidden? {
        if titleHidden(post.id) { return .title }
        guard let hide = taste.hide, !hide.isEmpty, let slugs = post.genreSlugs, let index = slugs.firstIndex(where: { hide[$0] != nil }) else { return nil }
        return .genre(slugs.count == post.genres.count ? post.genres[index] : hide[slugs[index]]?.name ?? "")
    }
    func titleHidden(_ id: String) -> Bool { taste.titles?[id] != nil }
    /// Not for a list of picks: hidden, or disliked. Other lists still show what is only disliked.
    func unwanted(_ post: Post) -> Bool { hidden(post) != nil || taste.marks[post.id]?.opinion == .dislike }
    func hideTitle(_ post: Post, _ on: Bool) {
        var titles = taste.titles ?? [:]
        titles[post.id] = on ? HiddenTitle(post: post) : nil
        taste.titles = titles
        taste.off = (taste.off ?? [:]).merging(["t:" + post.id: Date()]) { $1 }.filter { !($0.key == "t:" + post.id && on) }
        saveTaste()
    }
    func genreHidden(_ slug: String) -> Bool { taste.hide?[slug] != nil }
    func hideGenre(_ slug: String, _ name: String, _ on: Bool) {
        var hide = taste.hide ?? [:]
        hide[slug] = on ? HiddenGenre(name: name) : nil
        taste.hide = hide
        taste.off = (taste.off ?? [:]).merging(["g:" + slug: Date()]) { $1 }.filter { !($0.key == "g:" + slug && on) }
        saveTaste()
    }
    /// Brings back a title, and its genres when one of those is hidden.
    func show(_ post: Post) {
        if titleHidden(post.id) { hideTitle(post, false) }
        for slug in post.genreSlugs ?? [] where genreHidden(slug) { hideGenre(slug, "", false) }
    }
    func isWatched(_ id: String) -> Bool { taste.marks[id]?.watched == true }
    func setWatched(_ post: Post, _ value: Bool) {
        mark(post) { $0.watched = value }
        if value && (data.history[post.id] != nil || data.serverProgress[post.id] != nil) && resume(post.id) != nil {
            Task { try? await dismiss(post) }
        }
    }
    /// Finished before, but it could not be told that nothing follows: a downloaded last episode, for example. A mark that was taken off since stays off.
    func noteFinished(_ post: Post, _ catalogue: PlaybackCatalogue) {
        guard !isWatched(post.id), !catalogue.partial, let last = catalogue.episodes.last, let record = data.history[post.id], record.finished,
              !post.isSeries || last.matches(record), record.updated > taste.marks[post.id]?.times.watched ?? taste.off?[post.id] ?? .distantPast else { return }
        setWatched(post, true)
    }
    func noteList(_ post: Post, group: String, on: Bool) {
        mark(post) { if group == "favorite" { $0.favorite = on } else { $0.watchlist = on } }
        if !on { Discover.shared.forget(post.id, from: group == "favorite" ? "favorites" : "watchlist", self) }
    }
    func finishTastePicker(_ posts: [Post]) {
        for post in posts { mark(post) { $0.rating = 1 } }
        taste.asked = true
        saveTaste()
    }
    func resetTaste() {
        var marks = taste.marks, off = taste.off ?? [:]
        for (id, mark) in marks where mark.rating > 0 || mark.favorite || mark.watchlist {
            // Newer than what the TV has, or the next sync would bring the likes back.
            let now = Date(), times = mark.times
            if mark.watched || mark.rating < 0 {
                marks[id] = TasteMark(post: mark.post, rating: min(0, mark.rating), watched: mark.watched, date: now,
                                      rated: mark.rating < 0 ? times.opinion : now, watchedOn: times.watched, listedOn: now)
            }
            else { marks[id] = nil; off[id] = Date() }
        }
        taste = TasteData(marks: marks, asked: true, imported: true, hide: taste.hide, titles: taste.titles, off: off)
        saveTaste()
    }
    private func saveData() {
        do { try write(data, "account", viewer) } catch { persistenceError = tr("Unable to save local history.", "ذخیره تاریخچه ممکن نیست.") }
    }
    private func configure() async {
        await provider.configure(token: session?.token ?? "", language: language)
    }
    func request(_ action: String, _ params: [String: String] = [:], ttl: TimeInterval = 0,
                 retry: Bool = true, guest: Bool = false, background: Bool = false) async throws -> JSONValue {
        // What 30nama keeps belongs to the account's own profile.
        let personal = ["user_mylist", "user_list", "continue_watching", "continue_watching_dismiss"].contains(action), viewer = viewer
        if personal && onDeviceOnly { return .null }
        let epoch = accountEpoch, token = session?.token
        await configure()
        do {
            let value = try await provider.request(action, params, ttl: ttl, retry: retry, guest: guest, background: background)
            guard epoch == accountEpoch, !personal || viewer == self.viewer else { throw ProviderError.sessionChanged }
            return value
        } catch ProviderError.expired {
            guard token != nil, epoch == accountEpoch, !guest else { throw ProviderError.sessionChanged }
            // A stream may require a subscription; confirm token invalidation with the profile.
            if action == "user" {
                await clearSession()
                throw ProviderError.expired
            }
            let expired = await confirmSessionExpired(epoch: epoch)
            if expired && epoch == accountEpoch {
                await clearSession()
                throw ProviderError.expired
            }
            throw ProviderError.accessRequired
        }
    }
    private func confirmSessionExpired(epoch: Int) async -> Bool {
        if let sessionCheck { return await sessionCheck.value }
        let provider = provider
        let task = Task {
            do {
                _ = try await provider.request("user", retry: false, background: true)
                return false
            } catch ProviderError.expired { return true }
            catch { return false }
        }
        sessionCheck = task
        let expired = await task.value
        if epoch == accountEpoch { sessionCheck = nil }
        return expired
    }
    func signIn(_ response: JSONValue) async throws {
        let user = response["user"].isNull ? response : response["user"]
        guard let token = user.first("user_session", "token").text.nilIfEmpty ?? response["token"].text.nilIfEmpty else {
            throw ProviderError.invalidResponse
        }
        let account = Account(user)
        let digest = SHA256.hash(data: Data((account.id.nilIfEmpty ?? token).utf8)).map { String(format: "%02x", $0) }.joined()
        let record = SessionRecord(token: token, account: account, scope: digest)
        try KeychainStore.save(record, key: "provider-session-v1")
        accountEpoch += 1
        sessionCheck?.cancel(); sessionCheck = nil
        choosingProfile = true
        profileID = ""
        session = record
        openBook()
        loadData()
        await configure()
        loginPresented = false
        await validateAccount()
    }
    func validateAccount() async {
        guard var current = session else { return }
        do {
            let dto = try await request("user", retry: false, background: true)
            guard session?.token == current.token else { return }
            let profile = Account(dto)
            if !profile.id.isEmpty {
                let newScope = SHA256.hash(data: Data(profile.id.utf8)).map { String(format: "%02x", $0) }.joined()
                current.scope = newScope
                current.account = profile
                try KeychainStore.save(current, key: "provider-session-v1")
                let priorScope = session?.scope
                let changed = priorScope != newScope
                session = current
                if changed {
                    if let priorScope { OfflineDownloads.shared.migrateScope(from: priorScope, to: newScope) }
                    let known = book.list
                    if let priorScope {
                        func bring(_ kind: String, _ profile: String = "") {
                            let new = file(kind, Self.viewer(newScope, profile))
                            if !FileManager.default.fileExists(atPath: new.path) { try? FileManager.default.copyItem(at: file(kind, Self.viewer(priorScope, profile)), to: new) }
                        }
                        bring("profiles")
                        for profile in [""] + known.map(\.id) { for kind in ["account", "taste", "picks", "ai"] { bring(kind, profile) } }
                    }
                    openBook()
                    if !book.list.contains(where: { $0.id == profileID }) { profileID = "" }
                    if known.isEmpty && !book.list.isEmpty { choosingProfile = true }
                    loadData()
                }
            }
            if let scope = session?.scope { OfflineDownloads.shared.resumeEligibleSubtitles(scope: scope) }
            accountError = nil
        } catch {
            if session != nil { accountError = error.localizedDescription }
        }
    }
    func logout() async {
        let old = session?.token
        _ = try? await request("logout", retry: false)
        if session?.token == old { await clearSession() }
    }
    private func clearSession() async {
        if let scope = session?.scope { OfflineDownloads.shared.pause(scope: scope) }
        KeychainStore.remove("provider-session-v1")
        accountEpoch += 1
        sessionCheck?.cancel(); sessionCheck = nil
        session = nil
        profileID = ""
        choosingProfile = false
        openBook()
        loadData()
        await configure()
    }

    func rememberSearch(_ query: String) {
        data.recentSearches.removeAll { $0.caseInsensitiveCompare(query) == .orderedSame }
        data.recentSearches.insert(query, at: 0)
        data.recentSearches = Array(data.recentSearches.prefix(20))
        data.searchedOn = (data.searchedOn ?? [:]).merging([query.lowercased(): Date()]) { $1 }.filter { item in data.recentSearches.contains { $0.lowercased() == item.key } }
        data.clearedOn?[query.lowercased()] = nil
        saveData()
    }
    func clearSearches() {
        for term in data.recentSearches { data.clearedOn = (data.clearedOn ?? [:]).merging([term.lowercased(): Date()]) { $1 } }
        data.recentSearches = []; data.searchedOn = nil
        saveData()
    }
    /// Searches saved by an earlier version have no time of their own, and count as older than any other.
    private static func searches(_ data: AccountData) -> [(term: String, date: Date)] {
        data.recentSearches.enumerated().map { ($1, data.searchedOn?[$1.lowercased()] ?? Date(timeIntervalSince1970: Double(20 - min($0, 19)) / 1000)) }
    }

    func observeServer(post: Post, value: JSONValue, observedAt: Date = Date()) {
        guard !onDeviceOnly else { return }
        let info = value["info"]
        let file = value["file_id"].text.nilIfEmpty ?? info["file_id"].text
        let time = value.first("time", "position").double
        let duration = value["duration"].double
        guard !file.isEmpty, time.isFinite, duration.isFinite, time >= 0, duration > 0 else { return }
        let old = data.serverProgress[post.id]
        guard old?.fileID != file || abs((old?.time ?? -1) - time) >= 1 else { return }
        let local = data.history[post.id]
        let matchesLocal = local?.fileID == file && abs((local?.time ?? -1) - time) < 2
        data.serverProgress[post.id] = ProgressRecord(post: post, fileID: file,
            season: value["season"].text.nilIfEmpty ?? info["season"].text,
            episode: value["episode"].text.nilIfEmpty ?? info["episode"].text, time: time, duration: duration,
            updated: matchesLocal ? (local?.updated ?? .distantPast) : (old == nil ? .distantPast : observedAt))
        if data.serverProgress.count > 300,
           let oldest = data.serverProgress.min(by: { $0.value.updated < $1.value.updated })?.key {
            data.serverProgress.removeValue(forKey: oldest)
        }
        saveData()
    }
    /// What 30nama says about a removed title is still its old place, and nobody watched further on another device.
    private func removed(_ id: String, file: String, time: Double) -> Bool {
        guard data.dismissed.contains(id) else { return false }
        guard data.pendingDismissals?.contains(id) != true, let old = data.dismissedAt?[id], !file.isEmpty else { return true }
        return file == old.fileID && abs(time - old.time) <= 90
    }
    func resume(_ postID: String) -> ProgressRecord? {
        // Right after a removal the record is still there, until the last report has gone out.
        let local = data.dismissed.contains(postID) ? nil : data.history[postID], server = data.serverProgress[postID]
        if let local, local.updated >= (server?.updated ?? .distantPast) { return local.finished ? nil : local }
        guard let server, !server.finished, !removed(postID, file: server.fileID, time: server.time) else { return nil }
        return server
    }
    /// For one title: tells of an episode how far it was watched, or nil when it was never opened.
    func marks(_ post: Post) -> (Episode) -> EpisodeMark? {
        let own = data.episodes?[post.id] ?? [:], last = lastPlayed(post.id)
        return { episode in
            let mark = own[episode.key]
            // Played before episodes had their own place, or on another device: only the last one is known.
            guard let last, last.updated > mark?.updated.addingTimeInterval(1) ?? .distantPast || mark == nil, episode.matches(last) else { return mark }
            return EpisodeMark(time: last.time, duration: last.duration, updated: last.updated, watched: mark?.watched == true || last.finished, said: mark?.said ?? .distantPast)
        }
    }
    private func lastPlayed(_ id: String) -> ProgressRecord? { resume(id) ?? (data.dismissed.contains(id) ? nil : data.history[id]) }
    /// The second at which this film or episode goes on.
    func place(_ post: Post, _ episode: Episode) -> Double {
        if post.isSeries && !episode.key.isEmpty { return marks(post)(episode)?.place ?? 0 }
        return resume(post.id).flatMap { episode.matches($0) ? $0.time : nil } ?? 0
    }
    /// Where a title goes on: what was played last, or the episode after it when that one is done. Nil: from the start.
    func goesOn(_ post: Post, _ episodes: [Episode]) -> (index: Int, time: Double)? {
        guard let last = lastPlayed(post.id), let index = episodes.firstIndex(where: { $0.matches(last) }) else { return nil }
        let mark = post.isSeries ? marks(post)(episodes[index]) : nil
        // Without a place it was marked as watched by hand.
        if !last.finished && !(mark?.watched == true && mark?.time == 0) { return (index, last.time) }
        guard post.isSeries, index + 1 < episodes.count else { return nil }
        return (index + 1, place(post, episodes[index + 1]))
    }
    func setWatched(_ post: Post, _ episode: Episode, _ value: Bool) {
        guard !episode.key.isEmpty else { return }
        let duration = marks(post)(episode)?.duration ?? 0, now = Date()
        keepEpisode(post.id, episode.key, EpisodeMark(duration: duration, updated: now, watched: value, said: now))
        saveData()
    }
    private func keepEpisode(_ id: String, _ key: String, _ mark: EpisodeMark) {
        data.episodes = data.episodes ?? [:]
        data.episodes?[id, default: [:]][key] = mark
        data.trimEpisodes(keeping: id)
    }
    /// Whether the title is in Continue Watching.
    func started(_ id: String) -> Bool { resume(id) != nil || readyForNext(id) != nil }
    /// Removes a title from Continue Watching, as if it was never played: also from History, and from what the suggestions and the AI read.
    /// What was rated or marked as watched stays. It disappears at once; 30nama is told right after, and again later if that fails.
    func dismiss(_ post: Post) async throws {
        let last = [data.serverProgress[post.id], data.history[post.id]].compactMap { $0 }.max { $0.updated < $1.updated }
        data.dismissed.insert(post.id)
        data.dismissedAt = (data.dismissedAt ?? [:]).merging(last.map { [post.id: DismissedPosition(fileID: $0.fileID, time: $0.time)] } ?? [:]) { _, new in new }
        data.dismissedOn = (data.dismissedOn ?? [:]).merging([post.id: Date()]) { $1 }
        data.pendingDismissals = (data.pendingDismissals ?? []).union(signedIn && !onDeviceOnly ? [post.id] : [])
        saveData()
        let viewer = viewer
        // Let earlier reports finish first so a final heartbeat cannot revive the removed title.
        await reportTail?.value
        guard viewer == self.viewer, data.dismissed.contains(post.id) else { return }
        // A title marked as watched keeps its place in History.
        if data.history[post.id]?.finished != true || !isWatched(post.id) { data.history.removeValue(forKey: post.id) }
        data.serverProgress.removeValue(forKey: post.id)
        saveData()
        Discover.shared.tasteChanged(self, home: .null)
        await sendDismissals()
    }
    func sendDismissals() async {
        guard signedIn, !onDeviceOnly else { return }
        let epoch = accountEpoch, viewer = viewer
        for id in data.pendingDismissals ?? [] {
            do { _ = try await request("continue_watching_dismiss", ["id": id], retry: false) } catch ProviderError.rejected {
                // 30nama refuses a title that is not on its list, and then there is nothing to remove. Left waiting, the title could
                // never return here after it was watched on another device. One that is on the list is tried again later.
                guard let list = try? await request("continue_watching", retry: false) else { return }
                if list.entries.contains(where: { Post($0["post"].isNull ? $0 : $0["post"])?.id == id }) { continue }
            } catch { return }
            guard epoch == accountEpoch, viewer == self.viewer else { return }
            data.pendingDismissals?.remove(id)
            saveData()
        }
    }
    func report(post: Post, episode: Episode, time: Double, duration: Double, final: Bool, offline: Bool = false, last: Bool = false) {
        guard time.isFinite, duration.isFinite, time >= 1, duration > 0 else { return }
        let record = ProgressRecord(post: post, fileID: episode.fileID, season: episode.season, episode: episode.number,
                                    time: time.rounded(.down), duration: duration.rounded(.down), updated: Date())
        if post.isSeries && !episode.key.isEmpty {
            let old = data.episodes?[post.id]?[episode.key]
            keepEpisode(post.id, episode.key, EpisodeMark(time: record.time, duration: record.duration, updated: record.updated,
                                                          watched: record.finished || old?.watched == true, said: record.finished ? record.updated : old?.said ?? .distantPast))
        }
        data.history[post.id] = record
        data.dismissed.remove(post.id)
        data.dismissedAt?.removeValue(forKey: post.id)
        data.dismissedOn?.removeValue(forKey: post.id)
        data.pendingDismissals?.remove(post.id)
        if data.history.count > 300, let oldest = data.history.min(by: { $0.value.updated < $1.value.updated })?.key {
            data.history.removeValue(forKey: oldest)
        }
        saveData()
        if last && record.finished && !isWatched(post.id) { setWatched(post, true) }
        guard !offline, !onDeviceOnly, let session, !episode.fileID.isEmpty, !session.account.id.isEmpty,
              final || reportCount == 0 else { return }
        let previous = reportTail
        let epoch = accountEpoch
        reportCount += 1
        reportTail = Task { [weak self] in
            await previous?.value
            guard let self else { return }
            defer { reportCount -= 1 }
            guard accountEpoch == epoch else { return }
            if let stream = try? await request("stream", ["post_id": post.id, "free_stream": "0"], retry: false, background: true),
               accountEpoch == epoch, !onDeviceOnly {
                observeServer(post: post, value: stream["continue_watching"], observedAt: record.updated.addingTimeInterval(-0.001))
            }
            guard accountEpoch == epoch else { return }
            _ = try? await request("observer", ["post_id": episode.postID.nilIfEmpty ?? post.id,
                "file_id": episode.fileID, "user_id": session.account.id, "time": String(Int(record.time)),
                "duration": String(Int(record.duration)), "token": episode.reportToken], retry: false, background: true)
        }
    }
    /// 30nama had this position, so a title it leaves out was removed or finished there. Otherwise the report got lost and the title stays.
    private func reached(_ record: ProgressRecord) -> Bool {
        guard let server = data.serverProgress[record.id] else { return false }
        return server.fileID == record.fileID && abs(server.time - record.time) <= 90
    }
    func continueWatching(_ result: JSONValue) -> [ProgressRecord] {
        var records: [ProgressRecord] = []
        var seen = Set<String>()
        for raw in result.entries {
            guard let post = Post(raw["post"].isNull ? raw : raw["post"]) else { continue }
            seen.insert(post.id)
            let position = raw["continue_watching"].isNull ? raw : raw["continue_watching"]
            if data.dismissed.contains(post.id) {
                let file = position["file_id"].text.nilIfEmpty ?? position["info"]["file_id"].text
                guard !removed(post.id, file: file, time: position.first("time", "position").double) else { continue }
                data.dismissed.remove(post.id) // Watched further on another device.
                data.dismissedAt?.removeValue(forKey: post.id)
            }
            observeServer(post: post, value: position)
            if let progress = resume(post.id), !data.dismissed.contains(post.id) { records.append(progress) }
        }
        let locals = data.history.values.filter {
            !seen.contains($0.id) && !reached($0) && (!$0.finished || readyForNext($0.id) != nil) &&
            !data.dismissed.contains($0.id) && (onDeviceOnly || Date().timeIntervalSince($0.updated) < 14 * 86400)
        }
        return (records + locals).sorted { $0.updated > $1.updated }
    }

    // MARK: Sync with the TV

    /// The same number as on the TV for the same account behind the same code. It does not say whose account it is.
    private func accountMark(_ key: String) -> String {
        let hash = (key + ":" + (session?.account.id ?? "")).utf8.reduce(UInt32(2166136261)) { ($0 ^ UInt32($1)) &* 16777619 }
        return String(hash, radix: 16)
    }
    private func ms(_ date: Date) -> Int64 { Int64((date.timeIntervalSince1970 * 1000).rounded()) }
    /// Turns the TV's times into this device's. One of the two clocks may be wrong.
    private func clock(_ value: JSONValue) -> (JSONValue) -> Date {
        let now = Date(), apart = now.timeIntervalSince1970 - value["now"].double / 1000, shift = abs(apart) < 60 ? 0 : apart
        return { min(now, Date(timeIntervalSince1970: $0.double / 1000 + shift)) }
    }
    /// The profile in use, then the others.
    var everyone: [String] { [profileID] + profiles.map(\.id).filter { $0 != profileID } }
    /// The profiles of this device, for a TV that puts them together with its own (`P.meet` in tizen-app/js/profiles.js).
    func peopleOut(key: String) -> [String: Any] {
        // When something last happened in a profile: what was used after it was deleted elsewhere stays.
        func last(_ profile: Profile) -> Date {
            let person = person(profile.id)
            return [profile.changed, person.data.history.values.map(\.updated).max(), person.taste.marks.values.map(\.date).max(),
                    person.taste.titles?.values.map(\.date).max(), person.taste.hide?.values.map(\.date).max()].compactMap { $0 }.max() ?? Date(timeIntervalSince1970: 0)
        }
        func wire(_ profile: Profile) -> [String: Any] { ["k": profile.mark, "name": profile.name, "color": profile.color, "t": profile.changed.map(ms) ?? 0, "last": ms(last(profile))] }
        let people: [String: Any] = ["main": book.main.map { ["name": $0.name, "color": $0.color, "t": $0.changed.map(ms) ?? 0] as [String: Any] } ?? NSNull() as Any,
                                     "list": book.list.map(wire), "gone": (book.gone ?? [:]).mapValues(ms)]
        return ["now": ms(Date()), "acct": accountMark(key), "people": people]
    }
    /// Takes over what is newer among the TV's profiles, as the TV just did with the ones from here. Returns how many changed.
    func meet(_ value: JSONValue) -> Int {
        let when = clock(value), people = value["people"], never = Date(timeIntervalSince1970: 0)
        var count = 0
        for (mark, date) in people["gone"].object {
            let at = when(date)
            if let own = book.list.first(where: { $0.mark == mark }) {
                // Somebody who is watching is not thrown out. What was used since stays, and the TV has taken it back already.
                if own.id != profileID { removeProfile(own.id, at: at); count += 1 }
            } else { book.gone = (book.gone ?? [:]).merging([mark: at]) { max($0, $1) } }
        }
        func take(_ own: inout Profile, _ item: JSONValue) {
            let at = when(item["t"]), name = String(item["name"].text.trimmingCharacters(in: .whitespaces).prefix(20)), color = item["color"].text
            guard !name.isEmpty, at > own.changed ?? never || own.name.isEmpty else { return }
            if own.name != name || own.color != color && Profile.colors.contains(color) { count += 1 }
            own.name = name
            if Profile.colors.contains(color) { own.color = color }
            own.changed = at
        }
        if !people["main"].isNull {
            var main = book.main ?? Profile(name: "")
            take(&main, people["main"])
            if !main.name.isEmpty { book.main = main }
        }
        var met = Set<String>(), rest: [JSONValue] = []
        for item in people["list"].array.prefix(10) {
            let mark = item["k"].text
            guard !mark.isEmpty, !item["name"].text.isEmpty else { continue }
            if let gone = book.gone?[mark] {
                guard max(when(item["t"]), when(item["last"])) > gone else { continue }
                book.gone?[mark] = nil
            }
            if let index = book.list.firstIndex(where: { $0.mark == mark }) { met.insert(book.list[index].id); take(&book.list[index], item) } else { rest.append(item) }
        }
        for item in rest {
            let mark = item["k"].text, name = item["name"].text.trimmingCharacters(in: .whitespaces)
            // Made on both before they met: the same name is the same person.
            if let index = book.list.firstIndex(where: { !met.contains($0.id) && $0.name.trimmingCharacters(in: .whitespaces).lowercased() == name.lowercased() }) {
                met.insert(book.list[index].id)
                if mark < book.list[index].mark { book.list[index].key = mark }
                take(&book.list[index], item)
            } else if profiles.count < Profile.limit {
                let at = when(item["t"]), color = item["color"].text
                let new = Profile(id: UUID().uuidString.lowercased(), name: String(name.prefix(20)), color: Profile.colors.contains(color) ? color : freeProfileColor, key: mark, changed: at > never ? at : nil)
                met.insert(new.id)
                book.list.append(new)
                count += 1
            }
        }
        if let gone = book.gone, gone.count > 50 { book.gone = Dictionary(uniqueKeysWithValues: gone.sorted { $0.value > $1.value }.prefix(50).map { ($0.key, $0.value) }) }
        saveBook()
        return count
    }
    /// What this phone knows about a profile: where titles were left, marks, and what was taken back. See tizen-app/js/sync.js.
    func syncOut(_ id: String, key: String, tap: Bool) -> [String: Any] {
        let person = person(id), profile = profiles.first { $0.id == id } ?? profiles[0]
        let data = person.data, taste = person.taste, picks = person.picks, mine = person.mine
        var items: [[String: Any]] = []
        // Older history kept only the names of genres. The TV learns from their identifiers, which newer titles tell.
        var slugs: [String: String] = [:]
        for post in data.history.values.map(\.post) + taste.marks.values.map(\.post) {
            if let known = post.genreSlugs, known.count == post.genres.count { slugs.merge(zip(post.genres, known)) { $1 } }
        }
        // Newest first: the TV takes the first 900.
        func date(_ id: String) -> Date { max(data.history[id]?.updated ?? .distantPast, taste.marks[id]?.date ?? .distantPast) }
        let ids = Set(data.history.keys).union(taste.marks.keys).map { ($0, date($0)) }.sorted { $0.1 > $1.1 }.prefix(900).map(\.0)
        let never = Date(timeIntervalSince1970: 0)
        for id in ids {
            let record = data.history[id], mark = taste.marks[id]
            guard let post = record?.post ?? mark?.post else { continue }
            var item: [String: Any] = ["id": id, "p": post.card(slugs)]
            if let record, !data.dismissed.contains(id) {
                item["r"] = ["f": record.fileID, "s": record.season, "e": record.episode, "t": record.time, "d": record.duration, "at": ms(record.updated)] as [String: Any]
            }
            if let mark { item["m"] = ["r": mark.rating.signum(), "w": mark.watched ? 1 : 0, "f": mark.favorite ? 1 : 0, "l": mark.watchlist ? 1 : 0, "t": ms(mark.date),
                                       "to": ms(max(mark.times.opinion, never)), "tw": ms(max(mark.times.watched, never)), "tl": ms(max(mark.times.watchlist, never))] as [String: Any] }
            if item.count > 2 { items.append(item) }
        }
        var ai: Any = NSNull()
        if let picks { ai = ["t": ms(picks.date), "about": picks.about, "past": picks.past, "items": picks.items.map { ["p": $0.post.card(slugs), "w": $0.reason] as [String: Any] }] as [String: Any] }
        let episodes = (data.episodes ?? [:]).mapValues { $0.mapValues { [$0.time, $0.duration, ms(max($0.updated, never)), $0.watched ? 1 : 0, ms(max($0.said, never))] as [Any] } }
        return ["ai": ai, "eps": episodes, "me": mine.wire(ms) { $0.card(slugs) },
                "find": ["on": Self.searches(data).map { ["q": $0.term, "t": ms($0.date)] as [String: Any] }, "off": (data.clearedOn ?? [:]).mapValues(ms)] as [String: Any],
                "now": ms(Date()), "acct": accountMark(key), "tap": tap, "make": true,
                "who": ["main": id.isEmpty, "k": profile.mark, "name": profile.name, "color": profile.color] as [String: Any], "items": items,
                "gone": (data.dismissedOn ?? [:]).mapValues(ms), "off": (taste.off ?? [:]).mapValues(ms),
                "hide": (taste.hide ?? [:]).mapValues { ["n": $0.name, "t": ms($0.date)] as [String: Any] }, "asked": taste.asked,
                "titles": (taste.titles ?? [:]).values.sorted { $0.date > $1.date }.prefix(300).map { ["p": $0.post.card(slugs), "t": ms($0.date)] as [String: Any] }]
    }
    /// Takes over what is newer on the TV. Returns how many titles changed here.
    func syncIn(_ value: JSONValue, _ id: String) -> Int {
        guard id.isEmpty || book.list.contains(where: { $0.id == id }) else { return 0 }
        let now = Date(), when = clock(value), person = person(id), kept = !id.isEmpty // a profile that 30nama does not know
        var data = person.data, taste = person.taste, changed = Set<String>(), hearts: [String: Post] = [:]
        for item in value["items"].array {
            guard let post = Post(item["p"]) else { continue }
            let id = post.id, place = item["r"], mark = item["m"]
            if !place.isNull, place["d"].double > 0 {
                let at = when(place["at"]), removed = data.dismissed.contains(id) ? data.dismissedOn?[id] ?? now : .distantPast
                if at > (data.history[id]?.updated ?? .distantPast).addingTimeInterval(1), at > removed {
                    data.history[id] = ProgressRecord(post: data.history[id]?.post ?? post, fileID: place["f"].text, season: place["s"].text, episode: place["e"].text,
                                                      time: place["t"].double, duration: place["d"].double, updated: at)
                    data.dismissed.remove(id); data.dismissedAt?[id] = nil; data.dismissedOn?[id] = nil; data.pendingDismissals?.remove(id)
                    changed.insert(id)
                }
            }
            if !mark.isNull {
                // The newest of each part: the opinion, watched, and the watchlist.
                func said(_ key: String, _ on: Bool) -> Date { mark[key].isNull ? on ? when(mark["t"]) : .distantPast : mark[key].double > 0 ? when(mark[key]) : .distantPast }
                let own = taste.marks[id], off = taste.off?[id] ?? .distantPast, mine: TasteMark.Times = own?.times ?? (off, off, off)
                let rating = mark["r"].int.signum(), love = mark["f"].truth
                let opinion = said("to", rating != 0 || love), watched = said("tw", mark["w"].truth), listed = said("tl", mark["l"].truth)
                var new = own ?? TasteMark(post: post), took = false
                (new.rated, new.watchedOn, new.listedOn) = (mine.opinion, mine.watched, mine.watchlist)
                if opinion > mine.opinion.addingTimeInterval(0.002) { new.rating = rating; new.favorite = love; new.rated = opinion; took = true }
                if watched > mine.watched.addingTimeInterval(0.002) { new.watched = mark["w"].truth; new.watchedOn = watched; took = true }
                if listed > mine.watchlist.addingTimeInterval(0.002) { new.watchlist = mark["l"].truth; new.listedOn = listed; took = true }
                if took {
                    new.date = max(new.times.opinion, new.times.watched, new.times.watchlist)
                    if (own?.rating ?? 0, own?.watched ?? false, own?.favorite ?? false, own?.watchlist ?? false) != (new.rating, new.watched, new.favorite, new.watchlist) { changed.insert(id) }
                    taste.marks[id] = new.empty ? nil : new
                    taste.off = (taste.off ?? [:]).merging([id: new.date]) { $1 }.filter { $0.key != id || new.empty }
                }
                // 30nama's Favorites hold the loved titles, and may still have what the older of the two answers put there.
                let loved = taste.marks[id]?.opinion == .love
                if loved != (own?.opinion == .love) || !took && loved != (rating >= 0 && love) { hearts[id] = own?.post ?? post }
                if kept && took { hearts[id] = own?.post ?? post }
            }
        }
        for (id, marks) in value["eps"].object {
            for (key, item) in marks.object {
                let item = item.array
                guard item.count == 5, key.contains("x"), key.count < 30 else { continue }
                // The place and the mark each have their own newest.
                let old = data.episodes?[id]?[key], at = item[2].double > 0 ? when(item[2]) : .distantPast, said = item[4].double > 0 ? when(item[4]) : .distantPast
                var new = old ?? EpisodeMark()
                if at > new.updated.addingTimeInterval(1) { new.time = item[0].double; new.duration = item[1].double; new.updated = at }
                if said > new.said.addingTimeInterval(1) { new.watched = item[3].truth; new.said = said }
                guard new != old ?? EpisodeMark() else { continue }
                data.episodes = data.episodes ?? [:]
                data.episodes?[id, default: [:]][key] = new
                changed.insert(id)
            }
        }
        data.trimEpisodes(keeping: "")
        for (id, date) in value["gone"].object {
            let at = when(date), last = [data.serverProgress[id], data.history[id]].compactMap { $0 }.max { $0.updated < $1.updated }
            guard !data.dismissed.contains(id), (data.history[id]?.updated ?? .distantPast) < at else { continue }
            data.dismissed.insert(id)
            data.dismissedOn = (data.dismissedOn ?? [:]).merging([id: at]) { $1 }
            if let last {
                data.dismissedAt = (data.dismissedAt ?? [:]).merging([id: DismissedPosition(fileID: last.fileID, time: last.time)]) { $1 }
                changed.insert(id)
            }
            if data.history[id]?.finished != true || taste.marks[id]?.watched != true { data.history[id] = nil }
            data.serverProgress[id] = nil
        }
        for (slug, genre) in value["hide"].object {
            let at = when(genre["t"])
            guard at > (taste.hide?[slug]?.date ?? .distantPast).addingTimeInterval(0.002), at > taste.off?["g:" + slug] ?? .distantPast else { continue }
            taste.hide = (taste.hide ?? [:]).merging([slug: HiddenGenre(name: genre["n"].text, date: at)]) { $1 }
            taste.off?["g:" + slug] = nil
        }
        for item in value["titles"].array.prefix(400) {
            guard let post = Post(item["p"]), item["t"].double > 0 else { continue }
            let at = when(item["t"]), own = taste.titles?[post.id]
            guard at > (own?.date ?? .distantPast).addingTimeInterval(0.002), at > taste.off?["t:" + post.id] ?? .distantPast else { continue }
            taste.titles = (taste.titles ?? [:]).merging([post.id: HiddenTitle(post: own?.post ?? post, date: at)]) { $1 }
            taste.off?["t:" + post.id] = nil
            if own == nil { changed.insert(post.id) }
        }
        for (key, date) in value["off"].object {
            let at = when(date), slug = key.hasPrefix("g:") ? String(key.dropFirst(2)) : nil
            guard at > taste.off?[key] ?? .distantPast else { continue }
            if key.hasPrefix("t:") {
                let id = String(key.dropFirst(2))
                guard at > taste.titles?[id]?.date ?? .distantPast else { continue }
                if taste.titles?[id] != nil { changed.insert(id) }
                taste.titles?[id] = nil
            } else if let slug {
                guard at > taste.hide?[slug]?.date ?? .distantPast else { continue }
                taste.hide?[slug] = nil
            } else if let own = taste.marks[key] {
                // What was said after it was taken back stays.
                var new = own
                (new.rated, new.watchedOn, new.listedOn) = (max(own.times.opinion, at), max(own.times.watched, at), max(own.times.watchlist, at))
                if own.times.opinion <= at { new.rating = 0; new.favorite = false }
                if own.times.watched <= at { new.watched = false }
                if own.times.watchlist <= at { new.watchlist = false }
                if (own.rating, own.watched, own.favorite, own.watchlist) != (new.rating, new.watched, new.favorite, new.watchlist) { changed.insert(key) }
                if own.opinion == .love && new.opinion != .love || kept { hearts[key] = own.post }
                taste.marks[key] = new.empty ? nil : new
                if !new.empty { continue }
            }
            taste.off = (taste.off ?? [:]).merging([key: at]) { $1 }
        }
        var picks = person.picks, mine = person.mine
        let ai = value["ai"], at = when(ai["t"])
        if !ai.isNull, at > (picks?.date ?? .distantPast).addingTimeInterval(1) {
            let items = ai["items"].array.compactMap { item in Post(item["p"]).map { PickList.Item(post: $0, reason: item["w"].text) } }
            if !items.isEmpty { picks = PickList(date: at, about: ai["about"].text, items: items, past: ai["past"].array.map(\.text)) }
        }
        if !value["me"].isNull { _ = mine.take(value["me"], when) }
        let find = value["find"]
        if !find.isNull {
            var terms = Dictionary(Self.searches(data).map { ($0.term.lowercased(), $0) }) { a, _ in a }, off = data.clearedOn ?? [:]
            for item in find["on"].array.prefix(50) {
                let term = String(item["q"].text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(100)), key = term.lowercased(), at = when(item["t"])
                guard !term.isEmpty, item["t"].double > 0, at > off[key] ?? .distantPast, at > (terms[key]?.date ?? .distantPast).addingTimeInterval(1) else { continue }
                terms[key] = (term, at); off[key] = nil
            }
            for (key, date) in find["off"].object {
                let at = when(date)
                guard at > off[key] ?? .distantPast, at > terms[key]?.date ?? .distantPast else { continue }
                terms[key] = nil; off[key] = at
            }
            let list = terms.values.sorted { $0.date > $1.date }.prefix(20)
            data.recentSearches = list.map(\.term)
            data.searchedOn = Dictionary(uniqueKeysWithValues: list.map { ($0.term.lowercased(), $0.date) })
            data.clearedOn = Dictionary(uniqueKeysWithValues: off.sorted { $0.value > $1.value }.prefix(100).map { ($0.key, $0.value) })
        }
        if value["asked"].truth { taste.asked = true } // titles were picked there, so they are not asked for here again
        for old in data.history.sorted(by: { $0.value.updated > $1.value.updated }).dropFirst(300) { data.history[old.key] = nil }
        // Its lists follow its marks.
        if kept { for post in hearts.values { data.follow(taste.marks[post.id], post) } }
        if id == profileID {
            self.data = data
            saveData()
            if taste != self.taste { self.taste = taste; saveTaste() }
            if let picks, picks != self.picks { keep(picks) }
            if mine != self.mine { change { $0 = mine } }
            if !kept { followFavorites(Array(hearts.values), adding: false) }
        } else {
            mine.trim()
            let name = Self.viewer(scope, id)
            do {
                try write(data, "account", name)
                if taste != person.taste { try write(taste, "taste", name) }
                if let picks, picks != person.picks { try write(picks, "picks", name) }
                if mine != person.mine { try write(mine, "ai", name) }
            } catch { persistenceError = tr("Unable to save local history.", "ذخیره تاریخچه ممکن نیست.") }
        }
        return changed.count
    }
}

private extension Post {
    /// Enough for a card on the TV, in 30nama's own form.
    func card(_ known: [String: String]) -> [String: Any] {
        let own = genreSlugs ?? [], pairs = own.count == genres.count ? Array(zip(genres, own)) : genres.compactMap { name in known[name].map { (name, $0) } }
        return ["id": id, "title": ["english": title.english, "local": title.persian], "info": ["year": year],
                "image": ["poster": ["jpg": ["medium": poster?.absoluteString ?? ""]], "cover": ["jpg": cover?.absoluteString ?? ""]] as [String: Any],
                "options": ["is_series": isSeries, "title_type": anime == true ? "anime" : "", "free_stream": freeStream, "coming_soon": comingSoon] as [String: Any],
                "genre": pairs.map { ["name": $0.0, "slug": $0.1] },
                "score": ["imdb": ["score": imdb, "votes": votes ?? 0, "link": imdbID.map { "https://www.imdb.com/title/" + $0 } ?? ""] as [String: Any]]]
    }
}
