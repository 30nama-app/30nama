import CryptoKit
import Network
import SwiftUI

/// Where the TV app listens at home. The same address is in the code the TV shows. Kept in the Keychain.
struct TVAddress: Codable, Equatable {
    var host: String
    var port: Int
    /// The TV's own random key: the address answers only with it.
    var key: String
    /// For turning the TV on: its Wi-Fi number, the permission it gave this phone, and the fingerprint of its certificate.
    var mac: String?
    var token: String?
    var pin: String?

    /// "192.168.1.20:8131/abcd2345", with or without http://. Only addresses that exist inside a home are taken.
    init?(_ text: String) {
        let text = text.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard let part = text.matching(#"^(?:http://)?(\d{1,3}(?:\.\d{1,3}){3}):(\d{2,5})/([a-z2-9]{8})/?(?:#[a-z2-9]*)?$"#),
              let port = Int(part[2]), (1024...65535).contains(port), Self.home(part[1]) else { return nil }
        host = part[1]; self.port = port; key = part[3]
    }
    static func home(_ host: String) -> Bool {
        let n = host.split(separator: ".").compactMap { UInt8($0) }
        guard n.count == 4 else { return false }
        #if targetEnvironment(simulator)
        if n[0] == 127 { return true }
        #endif
        return n[0] == 10 || n[0] == 192 && n[1] == 168 || n[0] == 172 && (16...31).contains(n[1])
    }
}

/// What the TV shows and plays, as it tells it to a phone: names, pictures and positions.
struct TVState {
    /// How subtitles look on the TV: seconds later than the film, letter size, color and brightness.
    struct Look: Equatable { var later: Double, size: Int, color: String, light: Double }
    struct Film {
        let id: String, name: String, sub: String, picture: URL?, season: String, episode: String
        var time: Double, paused: Bool, subtitle: String
        var still: Bool
        let duration: Double, loading: Bool, next: String, subtitles: [String], skip: String
        /// Why no file of it plays, in the TV's own words.
        let broken: String
        /// Nil when the TV's version cannot change it from a phone.
        var look: Look?
    }
    struct Last { let id: String, name: String, sub: String, picture: URL?, left: Int }
    struct Person: Identifiable { let id: String, name: String, color: String }
    let open: Bool
    /// When the TV asked for a sync, in its own time.
    let sync: Double
    var play: Film?
    let last: Last?
    let who: [Person]
    let date = Date()

    init(_ value: JSONValue) {
        open = value["open"].truth
        sync = value["sync"].double
        let film = value["play"], old = value["last"]
        play = film["id"].text.nilIfEmpty.map {
            Film(id: $0, name: film["name"].text, sub: film["sub"].text, picture: film["pic"].text.secureURL, season: film["s"].text, episode: film["e"].text,
                 time: film["t"].double, paused: film["paused"].truth, subtitle: film["cc"].text, still: film["still"].truth, duration: film["d"].double,
                 loading: film["load"].truth, next: film["next"].text, subtitles: film["subs"].array.map(\.text), skip: film["skip"].text, broken: film["bad"].text,
                 look: film["look"]["size"].int > 0 ? Look(later: film["look"]["off"].double, size: film["look"]["size"].int, color: film["look"]["color"].text, light: film["look"]["dim"].double) : nil)
        }
        last = old["id"].text.nilIfEmpty.map { Last(id: $0, name: old["name"].text, sub: old["sub"].text, picture: old["pic"].text.secureURL, left: old["left"].int) }
        who = value["who"].array.map { Person(id: $0["id"].text, name: $0["name"].text, color: $0["color"].text) }
    }
    /// The second the film is at by now.
    func time(at now: Date) -> Double {
        guard let play, play.duration > 0 else { return 0 }
        let time = play.time + (play.still || play.paused ? 0 : max(0, now.timeIntervalSince(date)))
        return min(time, play.duration)
    }
}

enum TVError: LocalizedError {
    case notConnected, away, closed, starting, needsPermission, denied, failed, notStarted, idle, otherAccount, otherProfile
    var errorDescription: String? {
        let fa = UserDefaults.standard.string(forKey: "language") == "fa"
        switch self {
        case .notConnected: return fa ? "هنوز تلویزیونی وصل نیست. در منو، تلویزیون را باز کنید." : "No TV is connected yet. Open TV in the menu."
        case .away: return fa ? "تلویزیون جواب نمی‌دهد. روشنش کنید و ببینید گوشی به همان وای‌فای وصل است." : "The TV does not answer. Turn it on, and check that this phone is on the same Wi-Fi."
        case .closed: return fa ? "30nama در تلویزیون بسته است." : "30nama is closed on the TV."
        case .starting: return fa ? "تلویزیون هنوز در حال روشن شدن است. کمی بعد دوباره امتحان کنید." : "The TV is still starting. Try again in a moment."
        case .needsPermission: return fa ? "تلویزیون به این گوشی اجازه نداده است. با کنترل روشنش کنید و در بخش تلویزیون «اجازه گرفتن از تلویزیون» را بزنید." : "The TV has not allowed this phone yet. Turn it on with its own remote, then tap Allow This Phone under TV in the menu."
        case .denied: return fa ? "تلویزیون اجازه نداد. دوباره امتحان کنید و در تلویزیون «اجازه» را بزنید." : "The TV did not allow it. Try again and choose Allow on the TV."
        case .otherAccount: return fa ? "تلویزیون با حساب دیگری وارد شده است. برای همگام‌سازی، در هر دو با یک حساب وارد شوید." : "The TV is signed in to another account. Sign in to the same one on both to sync."
        case .otherProfile: return fa ? "این پروفایل در تلویزیون نیست: آنجا حذف شده یا تلویزیون جای پروفایل دیگری ندارد." : "This profile is not on the TV: it was deleted there, or the TV has no room for another one."
        case .notStarted: return fa ? "هنوز در تلویزیون شروع نشده است. به صفحهٔ تلویزیون نگاه کنید." : "It has not started on the TV yet. Have a look at the TV."
        case .idle: return fa ? "چیزی در تلویزیون پخش نمی‌شود." : "Nothing is playing on the TV."
        case .failed: return fa ? "انجام نشد. دوباره امتحان کنید." : "That did not work. Try again."
        }
    }
}

/// The 30nama app on the TV, reached over the home Wi-Fi: the same door the phone page uses (tizen-app/service/phone.js).
/// Titles, positions and orders pass here. The account and the OpenAI key never do.
@MainActor
final class TVLink: ObservableObject {
    static let shared = TVLink()
    private static let store = "tv-address-v1", app = "Nama30TvAp.Nama30TV"
    @Published private(set) var address: TVAddress?
    @Published private(set) var state: TVState?
    /// What is being done for the viewer right now, and what went wrong with it.
    @Published private(set) var step: String?
    @Published var problem: String?
    /// A sync from the logo: whether it runs, and what it says.
    @Published private(set) var pressed = false
    @Published private(set) var said: String?
    /// The remote is on the screen. Setting it brings the viewer there.
    @Published var remote = false { didSet { if remote != oldValue { due = due || remote; watch(); if !remote { hangUp() } } } }
    /// Whether the TV itself is on, asked only while the remote is open. Nothing until it is known.
    @Published private(set) var power: Bool?
    /// A TV from a link that the viewer has not agreed to yet.
    @Published var offered: TVAddress?
    private var active = false
    private var poll: Task<Void, Never>?
    private var job: Task<Void, Never>?
    private var misses = 0
    /// When the histories of both were last the same.
    @Published private(set) var synced: Date?
    @Published private(set) var syncProblem: String?
    private var syncing = false, asked = 0.0, tried = Date.distantPast
    /// A chance to sync: this app, the remote or the TV's app was just opened, or something was watched there.
    private var due = true
    /// The profile that was synced last, and when all of them were.
    private var viewer: String?, allSynced = Date.distantPast
    private var orders = 0
    /// Where the film was sent to. The TV needs a moment to get there, and until then it still tells the old second.
    private var aim: (id: String, time: Double, until: Date)?
    private var jump: Task<Void, Never>?
    private var dress: Task<Void, Never>?
    private var dressed: TVState.Look?
    /// Samsung's remote channel stays open while the remote is, so that every button answers at once.
    private var channel: (socket: URLSessionWebSocketTask, session: URLSession, host: String)?
    private var typed: Task<Void, Never>?
    private var typing = 0
    /// Just turned off: its helper answers for some seconds more, as if nothing had happened.
    private var dozing = Date.distantPast
    private let http: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.urlCache = nil
        config.timeoutIntervalForRequest = 4
        return URLSession(configuration: config, delegate: RedirectGuard(), delegateQueue: nil)
    }()

    init() { address = KeychainStore.load(TVAddress.self, key: Self.store) }
    var connected: Bool { address != nil }
    /// The TV allowed this phone to be its remote.
    var allowed: Bool { address?.token != nil }
    /// Only Samsung TVs tell their Wi-Fi number and take the buttons of a remote.
    var samsung: Bool { allowed || address?.mac != nil }
    private func tr(_ en: String, _ fa: String) -> String { AppStore.shared.tr(en, fa) }

    // MARK: Connecting

    func connect(_ new: TVAddress) {
        var new = new
        // The key belongs to the TV, so a new address with the same key is the same TV.
        if let address, address.key == new.key { new.mac = address.mac; new.token = address.token; new.pin = address.pin }
        save(new)
        hangUp()
        state = nil; power = nil; aim = nil; misses = 0; offered = nil; problem = nil; synced = nil; syncProblem = nil; tried = .distantPast; asked = 0; due = true
        watch()
        Task { _ = await info() }
    }
    func disconnect() {
        KeychainStore.remove(Self.store)
        poll?.cancel(); job?.cancel(); jump?.cancel(); dress?.cancel(); dress = nil; hangUp()
        address = nil; state = nil; power = nil; step = nil; problem = nil
    }
    private func save(_ new: TVAddress) {
        address = new
        try? KeychainStore.save(new, key: Self.store)
    }

    // MARK: What the TV is doing

    /// Asks once a second while the remote is open or a film plays, seldom otherwise, and never in the background.
    func watch(_ active: Bool? = nil) {
        if let active, active != self.active {
            self.active = active
            if active { due = true } else { leave() }
        }
        poll?.cancel()
        guard self.active, address != nil else { hangUp(); return }
        poll = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                if Date() < dozing { try? await Task.sleep(for: .seconds(1)); continue }
                await refresh(timeout: remote ? 2.5 : 4)
                if remote, step == nil {
                    if state?.open == true { if power != true { power = true } }
                    else {
                        let answer = await info()
                        guard !Task.isCancelled else { return }
                        let on = answer.map { $0["device"]["PowerState"].text != "standby" } ?? (state != nil)
                        if step == nil && power != on { power = on }
                    }
                }
                try? await Task.sleep(for: .seconds(remote || state?.play != nil ? 1 : 8))
            }
        }
    }
    @discardableResult
    private func refresh(timeout: Double = 4) async -> Bool {
        guard let address, let url = URL(string: "http://\(address.host):\(address.port)/\(address.key)/state") else { return false }
        let sent = orders
        let answer = try? await call(url, timeout: timeout)
        guard !Task.isCancelled, address.key == self.address?.key else { return false }
        guard let answer, answer.code == 200, let value = try? JSONDecoder().decode(JSONValue.self, from: answer.data) else {
            misses += 1
            if misses > 1 { state = nil }
            return false
        }
        misses = 0
        if sent == orders { // not when something was asked for meanwhile
            var new = TVState(value)
            if let to = aim, var film = new.play, film.id == to.id, film.broken.isEmpty, Date() < to.until, jump != nil || abs(film.time - to.time) > 6 {
                film.time = to.time; film.still = true
                new.play = film
            } else { aim = nil }
            if dress != nil, let look = state?.play?.look, new.play?.id == state?.play?.id { new.play?.look = look }
            if new.open && state?.open != true || state?.play != nil && new.play?.id != state?.play?.id { due = true }
            state = new
        }
        if state?.open == true, remote, power != true { power = true }
        syncIfDue()
        return true
    }

    // MARK: The same history on both

    /// When something last changed here that the TV should have too.
    private var newest: Date {
        let store = AppStore.shared, taste = store.taste
        return ([store.picks?.date, store.mine.newest] + [store.data.history.values.map(\.updated).max(), store.data.dismissedOn?.values.max(), store.data.episodes?.values.flatMap { $0.values.map(\.said) }.max(), store.data.searchedOn?.values.max(), store.data.clearedOn?.values.max(), taste.marks.values.map(\.date).max(), taste.off?.values.max(), taste.hide?.values.map(\.date).max(), taste.titles?.values.map(\.date).max()]).compactMap { $0 }.max() ?? .distantPast
    }
    private var changed: Bool { newest > synced ?? .distantPast }
    /// By itself, at every chance while both apps are open: see `due`, when the TV asks, after a change here, when somebody else is
    /// watching, and every five minutes. While a film plays here its place changes all the time, so then once a minute.
    private func syncIfDue() {
        let store = AppStore.shared
        guard let state, state.open, !syncing, !store.choosingProfile else { return }
        let wait: Double = due || viewer != store.viewer ? 10 : syncProblem != nil ? 60 : !changed ? 300 : Date().timeIntervalSince(newest) > 12 ? 15 : 60
        let since = Date().timeIntervalSince(tried)
        guard since > wait || state.sync > asked && since > 2 else { return }
        // The other profiles change seldom: they go along at every chance, but not after each change in this one.
        let all = due || viewer != store.viewer || state.sync > asked || Date().timeIntervalSince(allSynced) > 300
        asked = max(asked, state.sync)
        Task { _ = try? await sync(all: all) }
    }
    /// This app is being left: what changed since the last sync still goes out.
    private func leave() {
        guard state?.open == true, changed, !syncing else { return }
        let background = UIApplication.shared.beginBackgroundTask()
        Task {
            _ = try? await sync(all: false, timeout: 5)
            UIApplication.shared.endBackgroundTask(background)
        }
    }
    /// Before something that needs both to be the same, for three seconds or so at most. Nothing fails when it does not work.
    private func catchUp() async {
        for _ in 0..<15 where syncing { try? await Task.sleep(for: .milliseconds(200)) }
        if due || changed || viewer != AppStore.shared.viewer { _ = try? await sync(all: false, timeout: 3) }
    }
    /// Both ways in one go: the TV gets what this phone knows and answers with what it knew. The newest of each stays.
    /// `all`: first both get the same profiles, and after the one in use the others follow.
    @discardableResult
    func sync(tap: Bool = false, all: Bool = true, timeout: Double = 15) async throws -> Int {
        guard let address, let url = URL(string: "http://\(address.host):\(address.port)/\(address.key)/sync") else { throw TVError.notConnected }
        guard !syncing else { return 0 }
        let store = AppStore.shared, account = store.session?.scope, started = Date()
        syncing = true; tried = started; viewer = store.viewer
        if all { due = false }
        defer { syncing = false }
        func swap(_ order: [String: Any]) async throws -> JSONValue {
            let answer: (data: Data, code: Int)
            do { answer = try await call(url, body: try JSONSerialization.data(withJSONObject: order), timeout: timeout) } catch { throw TVError.away }
            if answer.code == 409 { throw TVError.closed }
            guard answer.code == 200, account == store.session?.scope, let value = try? JSONDecoder().decode(JSONValue.self, from: answer.data) else { throw TVError.failed }
            switch value["error"].text {
            case "": return value
            case "account": throw TVError.otherAccount
            case "profile": throw TVError.otherProfile
            default: throw TVError.failed
            }
        }
        func share(_ profile: String, tap: Bool) async throws -> Int {
            let value = try await swap(store.syncOut(profile, key: address.key, tap: tap))
            return store.syncIn(value, profile) + value["n"].int
        }
        do {
            var count = 0, met = false
            if all && store.signedIn {
                // A TV app from before this answers that it does not know the profile.
                do {
                    let value = try await swap(store.peopleOut(key: address.key))
                    if !value["people"].isNull { count = store.meet(value) + value["met"].int; met = true }
                } catch TVError.otherProfile {}
            }
            let everyone = store.everyone
            // The one in use can have been deleted on the TV. The others go on then.
            var missing: Error?
            do { count += try await share(everyone[0], tap: tap) } catch TVError.otherProfile where met { missing = TVError.otherProfile }
            if missing == nil { synced = started; syncProblem = nil }
            if met {
                for profile in everyone.dropFirst() {
                    // There is no room for it on the TV: the rest still goes on.
                    do { count += try await share(profile, tap: false) } catch TVError.otherProfile { continue } catch { return count }
                }
            }
            if all { allSynced = Date() }
            if let missing { throw missing }
            return count
        } catch { syncProblem = error.localizedDescription; throw error }
    }
    /// The logo was tapped. Says what happens, and for a moment how it ended.
    func syncNow() {
        guard !pressed else { return }
        pressed = true; said = tr("Syncing with the TV…", "همگام‌سازی با تلویزیون…")
        Task {
            for _ in 0..<25 where syncing { try? await Task.sleep(for: .milliseconds(200)) }
            do {
                let count = try await sync(tap: true)
                said = count == 0 ? tr("Phone and TV are the same", "گوشی و تلویزیون یکی هستند") : tr("Synced with the TV", "با تلویزیون همگام شد")
            } catch { said = error.localizedDescription }
            pressed = false
            try? await Task.sleep(for: .seconds(4))
            if !pressed { said = nil }
        }
    }
    private func call(_ url: URL, body: Data? = nil, timeout: Double = 4) async throws -> (data: Data, code: Int) {
        var request = URLRequest(url: url, timeoutInterval: timeout)
        if let body { request.httpMethod = "POST"; request.httpBody = body }
        let (data, response) = try await http.data(for: request)
        return (data, (response as? HTTPURLResponse)?.statusCode ?? 0)
    }

    // MARK: Orders

    func send(_ order: [String: Any]) async throws {
        guard let address, let url = URL(string: "http://\(address.host):\(address.port)/\(address.key)") else { throw TVError.notConnected }
        orders += 1
        defer { orders += 1 }
        let answer: (data: Data, code: Int)
        do { answer = try await call(url, body: try JSONSerialization.data(withJSONObject: order)) } catch { throw TVError.away }
        if answer.code == 409 { throw TVError.closed }
        guard answer.code == 200 else { throw TVError.failed }
    }
    /// A button of the remote. What it changes shows at once; the TV confirms it a moment later.
    func press(_ name: String, time: Double? = nil, id: String? = nil) {
        guard let state else { return }
        var order: [String: Any] = ["do": name], film = state.play
        let now = state.time(at: Date())
        if let time { order["t"] = time }
        if let id { order["id"] = id }
        film?.time = name == "seek" ? time ?? now : now
        if name == "seek", let film { aim = (film.id, film.time, Date().addingTimeInterval(8)) } else if name != "sub" { aim = nil }
        if name == "toggle" { film?.paused.toggle() }
        if name == "sub", let id { film?.subtitle = id }
        self.state = state.with(name == "stop" ? nil : film)
        problem = nil
        Task {
            do {
                try await send(order)
                try? await Task.sleep(for: .milliseconds(450))
                await refresh()
            } catch { problem = error.localizedDescription }
        }
    }
    /// Ten seconds on or back. Several taps in a row become one jump, or the TV would stop to load after each.
    func skip(_ seconds: Double) {
        guard let state, var film = state.play, film.duration > 0 else { return }
        film.time = min(max(0, state.time(at: Date()) + seconds), max(0, film.duration - 2))
        film.still = true
        aim = (film.id, film.time, Date().addingTimeInterval(8))
        self.state = state.with(film)
        jump?.cancel()
        jump = Task {
            guard (try? await Task.sleep(for: .milliseconds(400))) != nil else { return }
            jump = nil
            press("seek", time: film.time.rounded())
        }
    }
    /// Subtitles on the TV. Shows at once; several taps in a row are sent as one.
    func dress(_ change: (inout TVState.Look) -> Void) {
        guard let state, var film = state.play, var look = film.look else { return }
        let old = look
        change(&look)
        guard look != old else { return }
        if dress == nil { dressed = old }
        film.look = look; film.time = state.time(at: Date())
        self.state = state.with(film)
        dress?.cancel()
        dress = Task {
            guard (try? await Task.sleep(for: .milliseconds(300))) != nil else { return }
            var orders: [[String: Any]] = []
            if look.later != dressed?.later { orders.append(["do": "look", "id": "off", "v": look.later]) }
            if look.size != dressed?.size { orders.append(["do": "look", "id": "size", "v": look.size]) }
            if look.color != dressed?.color { orders.append(["do": "look", "id": "color", "v": look.color]) }
            if look.light != dressed?.light { orders.append(["do": "look", "id": "dim", "v": look.light]) }
            do {
                for order in orders { try await send(order) }
                try await Task.sleep(for: .milliseconds(450))
            } catch { if Task.isCancelled { return }; problem = error.localizedDescription }
            guard !Task.isCancelled else { return }
            dress = nil
            await refresh()
        }
    }
    /// Longer work: shows what is happening on the remote, and what went wrong.
    func run(_ words: String, _ work: @escaping () async throws -> Void) {
        job?.cancel()
        step = words; problem = nil
        job = Task {
            do { try await work() }
            catch is CancellationError { return }
            catch { if !Task.isCancelled { problem = error.localizedDescription } }
            if !Task.isCancelled { step = nil }
        }
    }
    /// Turns the TV on and opens 30nama when needed, then plays. Without a place, the TV starts where the title was left.
    func play(_ id: String, season: String = "", episode: String = "", at time: Double? = nil) async throws {
        try await bring()
        await catchUp() // the TV starts where this phone left the title
        var order: [String: Any] = ["do": "play", "id": id]
        if !episode.isEmpty { order["s"] = season; order["e"] = episode }
        if let time { order["t"] = time.rounded(.down) }
        try await send(order)
        guard await settle({ $0.play?.id == id }) else { throw TVError.notStarted }
    }
    func resumeLast() async throws {
        try await bring()
        await catchUp()
        try await send(["do": "continue"])
        guard await settle({ $0.play != nil }) else { throw TVError.notStarted }
    }
    /// Waits a little for what was asked to be seen on the TV.
    private func settle(_ done: (TVState) -> Bool) async -> Bool {
        for _ in 0..<12 {
            try? await Task.sleep(for: .milliseconds(500))
            if await refresh(), let state, done(state) { return true }
        }
        return false
    }
    /// For Siri: pause or resume, when there is something to pause.
    func hold(_ pause: Bool) async throws {
        guard connected else { throw TVError.notConnected }
        guard await refresh(), let state else { throw TVError.away }
        guard state.open else { throw TVError.closed }
        guard state.play != nil else { throw TVError.idle }
        try await send(["do": pause ? "pause" : "resume"])
    }
    /// From a title in this app. Only a profile kept on this phone alone knows its place better than the TV.
    func playTitle(_ post: Post, _ store: AppStore, episode: Episode? = nil) {
        remote = true
        let place = store.onDeviceOnly ? store.resume(post.id) : nil
        let known = episode == nil || place.map { episode!.matches($0) } == true ? place : nil
        run(tr("Starting \(post.title.value(store.fa)) on the TV", "شروع «\(post.title.value(store.fa))» در تلویزیون")) { [self] in
            try await play(post.id, season: episode?.season ?? known?.season ?? "", episode: episode?.number ?? known?.episode ?? "", at: known?.time)
        }
    }

    // MARK: Turning on and opening

    /// 30nama open on the TV, from any state the TV can be woken from. Siri waits for no more than 30 seconds.
    func bring() async throws {
        guard address != nil else { throw TVError.notConnected }
        if Date() > dozing, await refresh(timeout: 2.5), state?.open == true { await choose(); return }
        dozing = .distantPast
        let end = Date().addingTimeInterval(23)
        var asked = false, seen = false, woken = false, resting: Date?, launched = Date.distantPast
        while Date() < end {
            try Task.checkCancellation()
            if let info = await info() {
                seen = true
                if info["device"]["PowerState"].text == "standby" {
                    if step != nil { step = tr("Turning on the TV", "روشن کردن تلویزیون") }
                    // The power key switches, so it would turn off a TV that is already starting from the wake-up packet.
                    // That one gets a moment to finish; a TV that answers at once only needs the key.
                    let since = resting ?? Date()
                    resting = since
                    if !asked, !woken || Date().timeIntervalSince(since) > 4 {
                        asked = true
                        guard allowed else { throw TVError.needsPermission }
                        _ = try await key("KEY_POWER")
                    }
                } else if Date().timeIntervalSince(launched) > 8 {
                    if step != nil { step = tr("Opening 30nama on the TV", "باز کردن 30nama در تلویزیون") }
                    launched = Date()
                    await launch()
                }
            } else {
                if step != nil { step = tr("Turning on the TV", "روشن کردن تلویزیون") }
                wake(); woken = true
            }
            try await Task.sleep(for: .milliseconds(600))
            if await refresh(timeout: 1.5), state?.open == true { await choose(); return }
        }
        throw seen ? TVError.starting : TVError.away
    }
    /// The TV asks who is watching: this phone's own profile, when the TV knows somebody by that name.
    private func choose() async {
        guard let who = state?.who, !who.isEmpty else { return }
        let name = AppStore.shared.profile.name.trimmingCharacters(in: .whitespaces)
        guard let person = who.first(where: { $0.name.trimmingCharacters(in: .whitespaces).caseInsensitiveCompare(name) == .orderedSame }) else { return }
        try? await send(["do": "who", "id": person.id])
    }
    /// The power key switches, so it is pressed only when the TV says that it is on. A film is closed first, which keeps its place.
    func turnOff() async throws {
        guard address != nil else { throw TVError.notConnected }
        guard allowed else { throw TVError.needsPermission }
        guard let before = await info() else { throw TVError.away }
        let says = before["device"]["PowerState"].text
        if says != "standby" {
            if await refresh(timeout: 2), state?.open == true {
                if state?.play != nil {
                    try? await send(["do": "stop"])
                    try? await Task.sleep(for: .milliseconds(900))
                    due = true
                }
                await catchUp() // so that it can go on here
            }
            try await key("KEY_POWER")
            try? await Task.sleep(for: .milliseconds(400)) // the press has to get out first
            hangUp()
            if !says.isEmpty { // older TVs do not tell
                var off = false
                for _ in 0..<12 where !off {
                    try await Task.sleep(for: .milliseconds(500))
                    off = await info().map { $0["device"]["PowerState"].text == "standby" } ?? true
                }
                guard off else { throw TVError.failed }
            }
        }
        state = nil; aim = nil; power = false; dozing = Date().addingTimeInterval(8)
    }
    /// A button of the TV's own remote: volume, arrows, Back. They reach the TV in the order they were pressed.
    func button(_ name: String) {
        guard typing < 6 else { return } // held down while the TV does not answer
        typing += 1; problem = nil
        let before = typed
        typed = Task {
            await before?.value
            do { try await key(name) } catch { problem = error.localizedDescription }
            typing -= 1
        }
    }
    private func hangUp() {
        channel?.session.invalidateAndCancel()
        channel = nil
    }
    /// What the TV itself says about its power. Also remembers its Wi-Fi number, for when it is off.
    private func info() async -> JSONValue? {
        guard let host = address?.host, let url = URL(string: "http://\(host):8001/api/v2/"),
              let answer = try? await call(url, timeout: 2), answer.code == 200,
              let value = try? JSONDecoder().decode(JSONValue.self, from: answer.data) else { return nil }
        if var new = address, new.host == host, let mac = value["device"]["wifiMac"].text.nilIfEmpty, mac != new.mac { new.mac = mac; save(new) }
        return value
    }
    private func launch() async {
        guard let host = address?.host, let url = URL(string: "http://\(host):8001/api/v2/applications/\(Self.app)") else { return }
        _ = try? await call(url, body: Data(), timeout: 3)
    }
    /// The packet that wakes a sleeping network card: six times FF, then its number sixteen times.
    private func wake() {
        guard let address, let mac = address.mac else { return }
        let bytes = mac.split(whereSeparator: { ":-".contains($0) }).compactMap { UInt8($0, radix: 16) }
        guard bytes.count == 6 else { return }
        let packet = Data(repeating: 0xff, count: 6) + Data((0..<16).flatMap { _ in bytes })
        let line = NWConnection(host: NWEndpoint.Host(address.host), port: 9, using: .udp)
        line.start(queue: .global())
        for _ in 0..<3 { line.send(content: packet, completion: .contentProcessed { _ in }) }
        DispatchQueue.global().asyncAfter(deadline: .now() + 2) { line.cancel() }
    }
    /// Once, while the TV is on: it asks there whether this phone may be a remote.
    func allowPower() async throws {
        guard address != nil else { throw TVError.notConnected }
        guard let info = await info(), info["device"]["TokenAuthSupport"].truth else { throw TVError.away }
        guard let old = address else { throw TVError.notConnected }
        var new = old
        new.token = nil; new.pin = nil
        save(new)
        do { guard try await key(nil, patience: 40) else { throw TVError.denied } } catch {
            // A second try that fails does not take away the permission that worked.
            if var now = address, now.key == old.key, now.token == nil { now.token = old.token; now.pin = old.pin; save(now) }
            throw error
        }
    }
    /// Samsung's own remote channel. The TV signs it itself, so its certificate is remembered the first time and must stay the same.
    @discardableResult
    private func key(_ name: String?, patience: Double = 6) async throws -> Bool {
        guard let address else { throw TVError.notConnected }
        if let name, let channel {
            if channel.host == address.host, channel.socket.state == .running, channel.socket.closeCode == .invalid,
               (try? await channel.socket.send(.string(Self.click(name)))) != nil { return true }
            hangUp()
        }
        var parts = URLComponents()
        parts.scheme = "wss"; parts.host = address.host; parts.port = 8002; parts.path = "/api/v2/channels/samsung.remote.control"
        parts.queryItems = [URLQueryItem(name: "name", value: Data("30nama".utf8).base64EncodedString())] + (address.token.map { [URLQueryItem(name: "token", value: $0)] } ?? [])
        guard let url = parts.url else { throw TVError.failed }
        let trust = PinnedTrust(address.host, address.pin)
        let session = URLSession(configuration: .ephemeral, delegate: trust, delegateQueue: nil)
        let socket = session.webSocketTask(with: url)
        var kept = false
        defer { if !kept { session.invalidateAndCancel() } }
        socket.resume()
        let late = Task { try await Task.sleep(for: .seconds(patience)); socket.cancel() }
        defer { late.cancel() }
        while true {
            let message: URLSessionWebSocketTask.Message
            do { message = try await socket.receive() } catch { throw name == nil ? TVError.denied : TVError.away }
            let data: Data = switch message { case .string(let text): Data(text.utf8); case .data(let data): data; @unknown default: Data() }
            guard let value = try? JSONDecoder().decode(JSONValue.self, from: data) else { continue }
            switch value["event"].text {
            case "ms.channel.connect":
                if var new = self.address, new.host == address.host {
                    if let token = value["data"]["token"].text.nilIfEmpty { new.token = token }
                    new.pin = new.pin ?? trust.seen
                    if new != self.address { save(new) }
                }
                if let name {
                    do { try await socket.send(.string(Self.click(name))) } catch { throw TVError.away }
                    if remote && name != "KEY_POWER" { hangUp(); channel = (socket, session, address.host); kept = true }
                    else { try? await Task.sleep(for: .milliseconds(400)) }
                }
                return self.address?.token != nil
            case "ms.channel.unauthorized", "ms.channel.timeOut": throw TVError.denied
            default: continue
            }
        }
    }
    private static func click(_ name: String) -> String {
        #"{"method":"ms.remote.control","params":{"Cmd":"Click","DataOfCmd":"\#(name)","Option":"false","TypeOfRemote":"SendRemoteKey"}}"#
    }
}

private extension TVState {
    func with(_ film: Film?) -> TVState { TVState(open: open, sync: sync, play: film, last: last, who: who) }
    init(open: Bool, sync: Double, play: Film?, last: Last?, who: [Person]) { self.open = open; self.sync = sync; self.play = play; self.last = last; self.who = who }
}

/// Trusts one self-signed certificate of one address: the one seen first.
private final class PinnedTrust: NSObject, URLSessionDelegate, @unchecked Sendable {
    private let host: String, pin: String?
    private(set) var seen: String?
    init(_ host: String, _ pin: String?) { self.host = host; self.pin = pin }
    func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge) async -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        guard challenge.protectionSpace.host == host, let trust = challenge.protectionSpace.serverTrust,
              let leaf = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first else { return (.cancelAuthenticationChallenge, nil) }
        let print = SHA256.hash(data: SecCertificateCopyData(leaf) as Data).map { String(format: "%02x", $0) }.joined()
        guard pin == nil || pin == print else { return (.cancelAuthenticationChallenge, nil) }
        seen = print
        return (.useCredential, URLCredential(trust: trust))
    }
}
