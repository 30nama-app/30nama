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
    private var dataURL: URL { file("account", viewer) }

    // MARK: Profiles

    /// 30nama has one list per account. Any other profile keeps its own here and never reports to 30nama.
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
        do {
            try FileManager.default.createDirectory(at: dataURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            try JSONEncoder().encode(book).write(to: file("profiles", scope), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch { persistenceError = tr("Unable to save profiles.", "ذخیره پروفایل‌ها ممکن نیست.") }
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
        if profile.id.isEmpty { book.main = profile }
        else if let index = book.list.firstIndex(where: { $0.id == profile.id }) { book.list[index] = profile }
        else if profiles.count < Profile.limit { book.list.append(profile) }
        saveBook()
    }
    func removeProfile(_ id: String) {
        guard !id.isEmpty else { return }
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
        let others = (data.lists?[group] ?? []).filter { $0.id != post.id }
        data.lists = (data.lists ?? [:]).merging([group: on ? [post] + others : others]) { _, new in new }
        saveData()
    }
    /// 30nama moves its own list on to the next episode. Here a series whose last seen episode is finished stays, so the next one can start.
    func readyForNext(_ id: String) -> ProgressRecord? {
        guard onDeviceOnly, let record = data.history[id], record.finished, record.post.isSeries,
              !isWatched(id), !data.dismissed.contains(id) else { return nil }
        return record
    }
    private func loadData() {
        data = (try? JSONDecoder().decode(AccountData.self, from: Data(contentsOf: dataURL))) ?? AccountData()
        loadTaste()
    }
    func keep(_ list: PickList) {
        picks = list
        if let bytes = try? JSONEncoder().encode(list) { try? bytes.write(to: file("picks", viewer), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) }
    }
    func change(_ edit: (inout AIMine) -> Void) {
        var new = mine
        edit(&new)
        new.trim()
        mine = new
        if let bytes = try? JSONEncoder().encode(new) { try? bytes.write(to: file("ai", viewer), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) }
    }
    private func loadTaste() {
        mine = (try? JSONDecoder().decode(AIMine.self, from: Data(contentsOf: file("ai", viewer)))) ?? AIMine()
        picks = try? JSONDecoder().decode(PickList.self, from: Data(contentsOf: file("picks", viewer)))
        func read(_ scope: String) -> TasteData? { try? JSONDecoder().decode(TasteData.self, from: Data(contentsOf: file("taste", scope))) }
        // Titles picked as a guest move along with the first sign-in.
        taste = read(viewer) ?? (signedIn && !onDeviceOnly ? read("guest") : nil).map { TasteData(marks: $0.marks, asked: $0.asked, hide: $0.hide) } ?? TasteData()
        guard taste.imported != true else { return }
        // Once: titles finished before the app kept watched marks.
        for record in data.history.values where record.finished && !isWatched(record.id)
            && (!record.post.isSeries || Date().timeIntervalSince(record.updated) > 14 * 86400) {
            var mark = taste.marks[record.id] ?? TasteMark(post: record.post, date: record.updated)
            mark.watchedOn = nil
            mark.watched = true
            taste.marks[record.id] = mark
        }
        taste.imported = true
        saveTaste()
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
        do {
            try FileManager.default.createDirectory(at: dataURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            try JSONEncoder().encode(taste).write(to: file("taste", viewer), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch { persistenceError = tr("Unable to save your taste.", "ذخیره سلیقه ممکن نیست.") }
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
        if onDeviceOnly { for post in posts { followOwnLists(post) }; return }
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
    /// A profile of this device alone keeps its lists here, so they follow its marks.
    private func followOwnLists(_ post: Post) {
        let mark = taste.marks[post.id]
        for (group, on) in [("favorite", mark?.opinion == .love), ("watchlist", mark?.watchlist == true)] where (data.lists?[group]?.contains { $0.id == post.id } == true) != on {
            keepListed(post, group: group, on: on)
        }
    }
    /// What the viewer thinks of a title. `listed`: it is in 30nama's Favorites, perhaps from another app.
    func opinion(_ id: String, listed: Bool = false) -> Opinion? { taste.marks[id]?.opinion ?? (listed ? .love : nil) }
    /// Hidden titles and genres leave every suggestion; Search and Browse show them dimmed.
    func hidden(_ post: Post) -> Hidden? {
        if let mark = taste.marks[post.id], mark.rating < 0 { return .title }
        guard let hide = taste.hide, !hide.isEmpty, let slugs = post.genreSlugs, let index = slugs.firstIndex(where: { hide[$0] != nil }) else { return nil }
        return .genre(slugs.count == post.genres.count ? post.genres[index] : hide[slugs[index]]?.name ?? "")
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
        if opinion(post.id) == .dislike { rate(post, nil) }
        for slug in post.genreSlugs ?? [] where genreHidden(slug) { hideGenre(slug, "", false) }
    }
    func isWatched(_ id: String) -> Bool { taste.marks[id]?.watched == true }
    func setWatched(_ post: Post, _ value: Bool) {
        mark(post) { $0.watched = value }
        if value && (data.history[post.id] != nil || data.serverProgress[post.id] != nil) && resume(post.id) != nil {
            Task { try? await dismiss(post) }
        }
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
        taste = TasteData(marks: marks, asked: true, imported: true, hide: taste.hide, off: off)
        saveTaste()
    }
    private func saveData() {
        do {
            try FileManager.default.createDirectory(at: dataURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            try JSONEncoder().encode(data).write(to: dataURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch { persistenceError = tr("Unable to save local history.", "ذخیره تاریخچه ممکن نیست.") }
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
        saveData()
    }
    func clearSearches() { data.recentSearches = []; saveData() }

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
    /// What this phone knows about the profile in use: where titles were left, marks, and what was taken back. See tizen-app/js/sync.js.
    func syncOut(key: String, tap: Bool) -> [String: Any] {
        func ms(_ date: Date) -> Int64 { Int64((date.timeIntervalSince1970 * 1000).rounded()) }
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
        return ["ai": ai, "me": mine.wire(ms), "now": ms(Date()), "acct": accountMark(key), "tap": tap, "make": tap,
                "who": ["main": profileID.isEmpty, "name": profile.name, "color": profile.color] as [String: Any], "items": items,
                "gone": (data.dismissedOn ?? [:]).mapValues(ms), "off": (taste.off ?? [:]).mapValues(ms),
                "hide": (taste.hide ?? [:]).mapValues { ["n": $0.name, "t": ms($0.date)] as [String: Any] }, "asked": taste.asked]
    }
    /// Takes over what is newer on the TV. Returns how many titles changed here.
    func syncIn(_ value: JSONValue) -> Int {
        let now = Date(), clock = now.timeIntervalSince1970 - value["now"].double / 1000
        let shift = abs(clock) < 60 ? 0 : clock // one of the two clocks may be wrong
        func when(_ value: JSONValue) -> Date { min(now, Date(timeIntervalSince1970: value.double / 1000 + shift)) }
        var data = data, taste = taste, changed = Set<String>(), hearts: [String: Post] = [:]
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
                if onDeviceOnly && took { hearts[id] = own?.post ?? post }
            }
        }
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
        for (key, date) in value["off"].object {
            let at = when(date), slug = key.hasPrefix("g:") ? String(key.dropFirst(2)) : nil
            guard at > taste.off?[key] ?? .distantPast else { continue }
            if let slug {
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
                if own.opinion == .love && new.opinion != .love || onDeviceOnly { hearts[key] = own.post }
                taste.marks[key] = new.empty ? nil : new
                if !new.empty { continue }
            }
            taste.off = (taste.off ?? [:]).merging([key: at]) { $1 }
        }
        let ai = value["ai"], at = when(ai["t"])
        if !ai.isNull, at > (picks?.date ?? .distantPast).addingTimeInterval(1) {
            let items = ai["items"].array.compactMap { item in Post(item["p"]).map { PickList.Item(post: $0, reason: item["w"].text) } }
            if !items.isEmpty { keep(PickList(date: at, about: ai["about"].text, items: items, past: ai["past"].array.map(\.text))) }
        }
        let told = value["me"]
        if !told.isNull {
            var mine = mine
            if mine.take(told, when) { change { $0 = mine } }
        }
        if value["asked"].truth { taste.asked = true } // titles were picked there, so they are not asked for here again
        for old in data.history.sorted(by: { $0.value.updated > $1.value.updated }).dropFirst(300) { data.history[old.key] = nil }
        self.data = data
        saveData()
        if taste != self.taste { self.taste = taste; saveTaste() }
        followFavorites(Array(hearts.values), adding: false)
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
