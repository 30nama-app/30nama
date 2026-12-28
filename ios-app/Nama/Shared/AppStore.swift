import SwiftUI
import CryptoKit

@MainActor
final class AppStore: ObservableObject {
    let provider = Provider()
    @Published private(set) var session: SessionRecord?
    @Published private(set) var data = AccountData()
    @Published private(set) var taste = TasteData()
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
        for kind in ["account", "taste"] { try? FileManager.default.removeItem(at: file(kind, Self.viewer(scope, id))) }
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
            let others = (data.lists?[group] ?? []).filter { $0.id != post.id }
            data.lists = (data.lists ?? [:]).merging([group: on ? [post] + others : others]) { _, new in new }
            saveData()
        } else {
            _ = try await request("user_list", ["action": "add", "group": group, "post_id": post.id], retry: false) // the same call adds and removes
        }
        noteList(post, group: group, on: on)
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
    private func loadTaste() {
        func read(_ scope: String) -> TasteData? { try? JSONDecoder().decode(TasteData.self, from: Data(contentsOf: file("taste", scope))) }
        // Titles picked as a guest move along with the first sign-in.
        taste = read(viewer) ?? (signedIn && !onDeviceOnly ? read("guest") : nil).map { TasteData(marks: $0.marks, asked: $0.asked, hide: $0.hide) } ?? TasteData()
        guard taste.imported != true else { return }
        // Once: titles finished before the app kept watched marks.
        for record in data.history.values where record.finished && !isWatched(record.id)
            && (!record.post.isSeries || Date().timeIntervalSince(record.updated) > 14 * 86400) {
            var mark = taste.marks[record.id] ?? TasteMark(post: record.post, date: record.updated)
            mark.watched = true
            taste.marks[record.id] = mark
        }
        taste.imported = true
        saveTaste()
    }
    /// Finished or marked as watched: the ones you liked first, then the latest. A rewatch in progress is under Continue Watching.
    var watchAgain: [Post] {
        func liked(_ mark: TasteMark) -> Bool { mark.rating > 0 || mark.favorite }
        return taste.marks.values.filter { mark in
            guard mark.watched && mark.rating >= 0 else { return false }
            guard !data.dismissed.contains(mark.post.id), let current = resume(mark.post.id) else { return true }
            return current.updated < mark.date || Date().timeIntervalSince(current.updated) > 14 * 86400
        }.sorted { liked($0) != liked($1) ? liked($0) : $0.date > $1.date }.map(\.post)
    }
    private func saveTaste() {
        do {
            try FileManager.default.createDirectory(at: dataURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            try JSONEncoder().encode(taste).write(to: file("taste", viewer), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch { persistenceError = tr("Unable to save your taste.", "ذخیره سلیقه ممکن نیست.") }
    }
    private func mark(_ post: Post, _ change: (inout TasteMark) -> Void) {
        var mark = taste.marks[post.id] ?? TasteMark(post: post)
        if !(post.genreSlugs ?? []).isEmpty { mark.post = post }
        mark.date = Date()
        change(&mark)
        taste.marks[post.id] = mark.empty ? nil : mark
        saveTaste()
    }
    /// 1 = like, -1 = hidden, 0 = no opinion.
    func rate(_ post: Post, _ value: Int) { mark(post) { $0.rating = value } }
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
        saveTaste()
    }
    /// Brings back a title, and its genres when one of those is hidden.
    func show(_ post: Post) {
        if (taste.marks[post.id]?.rating ?? 0) < 0 { rate(post, 0) }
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
    }
    func finishTastePicker(_ posts: [Post]) {
        for post in posts { mark(post) { $0.rating = 1 } }
        taste.asked = true
        saveTaste()
    }
    func resetTaste() { taste = TasteData(marks: taste.marks.compactMapValues { $0.watched || $0.rating < 0 ? TasteMark(post: $0.post, rating: min(0, $0.rating), watched: $0.watched, date: $0.date) : nil }, asked: true, imported: true, hide: taste.hide); saveTaste() }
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
                        for profile in [""] + known.map(\.id) { bring("account", profile); bring("taste", profile) }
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
    func resume(_ postID: String) -> ProgressRecord? {
        let local = data.history[postID], server = data.serverProgress[postID]
        if let local, local.updated >= (server?.updated ?? .distantPast) { return local.finished ? nil : local }
        return server?.finished == false ? server : nil
    }
    /// Removes a title from Continue Watching. It disappears at once; 30nama is told right after, and again later if that fails.
    func dismiss(_ post: Post) async throws {
        let last = [data.serverProgress[post.id], data.history[post.id]].compactMap { $0 }.max { $0.updated < $1.updated }
        data.dismissed.insert(post.id)
        data.dismissedAt = (data.dismissedAt ?? [:]).merging(last.map { [post.id: DismissedPosition(fileID: $0.fileID, time: $0.time)] } ?? [:]) { _, new in new }
        data.pendingDismissals = (data.pendingDismissals ?? []).union(signedIn && !onDeviceOnly ? [post.id] : [])
        saveData()
        let viewer = viewer
        // Let earlier reports finish first so a final heartbeat cannot revive the removed title.
        await reportTail?.value
        guard viewer == self.viewer, data.dismissed.contains(post.id) else { return }
        // A finished title keeps its place in History and in what the app knows about your taste.
        if data.history[post.id]?.finished != true { data.history.removeValue(forKey: post.id) }
        data.serverProgress.removeValue(forKey: post.id)
        saveData()
        await sendDismissals()
    }
    func sendDismissals() async {
        guard signedIn, !onDeviceOnly else { return }
        let epoch = accountEpoch, viewer = viewer
        for id in data.pendingDismissals ?? [] {
            guard (try? await request("continue_watching_dismiss", ["id": id], retry: false)) != nil, epoch == accountEpoch, viewer == self.viewer else { return }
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
                guard data.pendingDismissals?.contains(post.id) != true, let old = data.dismissedAt?[post.id], !file.isEmpty,
                      file != old.fileID || abs(position.first("time", "position").double - old.time) > 90 else { continue }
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
}
