import AppIntents
import SwiftUI

/// What Siri, Shortcuts and the Action button can do. All of it works on the TV over the home Wi-Fi, without opening the app.
struct TurnOnTVIntent: AppIntent {
    static let title: LocalizedStringResource = "Open 30nama on the TV"
    static let description = IntentDescription("Turns the TV on when needed and opens 30nama there.")
    @MainActor func perform() async throws -> some IntentResult & ProvidesDialog {
        try await SiriError.wrap { try await TVLink.shared.bring() }
        return .result(dialog: "30nama is open on the TV.")
    }
}

struct TurnOffTVIntent: AppIntent {
    static let title: LocalizedStringResource = "Turn Off the TV"
    static let description = IntentDescription("Closes the film, which keeps its place, and turns a Samsung TV off.")
    @MainActor func perform() async throws -> some IntentResult & ProvidesDialog {
        try await SiriError.wrap { try await TVLink.shared.turnOff() }
        return .result(dialog: "The TV is off.")
    }
}

struct ContinueOnTVIntent: AppIntent {
    static let title: LocalizedStringResource = "Continue on the TV"
    static let description = IntentDescription("Goes on with what was watched last on the TV.")
    @MainActor func perform() async throws -> some IntentResult & ProvidesDialog {
        try await SiriError.wrap { try await TVLink.shared.resumeLast() }
        guard let name = TVLink.shared.state?.play?.name else { return .result(dialog: "Continuing on the TV.") }
        return .result(dialog: "Playing \(name) on the TV.")
    }
}

struct PlayOnTVIntent: AppIntent {
    static let title: LocalizedStringResource = "Play a Title on the TV"
    static let description = IntentDescription("Plays a movie or series on the TV, from where it was left.")
    @Parameter(title: "Title", requestValueDialog: "What should I play?") var item: TitleEntity
    static var parameterSummary: some ParameterSummary { Summary("Play \(\.$item) on the TV") }
    @MainActor func perform() async throws -> some IntentResult & ProvidesDialog {
        let store = AppStore.shared, place = store.onDeviceOnly ? store.resume(item.id) : nil
        try await SiriError.wrap { try await TVLink.shared.play(item.id, season: place?.season ?? "", episode: place?.episode ?? "", at: place?.time) }
        return .result(dialog: "Playing \(item.name) on the TV.")
    }
}

struct PauseTVIntent: AppIntent {
    static let title: LocalizedStringResource = "Pause the TV"
    @MainActor func perform() async throws -> some IntentResult & ProvidesDialog {
        try await SiriError.wrap { try await TVLink.shared.hold(true) }
        return .result(dialog: "Paused.")
    }
}

struct ResumeTVIntent: AppIntent {
    static let title: LocalizedStringResource = "Resume the TV"
    @MainActor func perform() async throws -> some IntentResult & ProvidesDialog {
        try await SiriError.wrap { try await TVLink.shared.hold(false) }
        return .result(dialog: "Playing.")
    }
}

struct AskIntent: AppIntent {
    static let title: LocalizedStringResource = "Ask What to Watch"
    static let description = IntentDescription("Finds titles from a description in your own words.")
    static let openAppWhenRun = true
    @Parameter(title: "Description", requestValueDialog: "What do you feel like watching?") var question: String
    @MainActor func perform() async throws -> some IntentResult {
        AppLinks.shared.page = .route(.ask(question))
        return .result()
    }
}

/// Siri reads these aloud.
struct SiriError: Error, CustomLocalizedStringResourceConvertible {
    let text: String
    var localizedStringResource: LocalizedStringResource { "\(text)" }
    @MainActor static func wrap(_ work: () async throws -> Void) async throws {
        do { try await work() } catch { throw SiriError(text: error.localizedDescription) }
    }
}

struct TitleEntity: AppEntity {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Title"
    static let defaultQuery = TitleQueryForSiri()
    let id: String
    let name: String
    let year: String
    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(name)", subtitle: "\(year)") }
    init(_ post: Post) { id = post.id; name = post.bareTitle; year = String(post.year.prefix(4)) }
}

struct TitleQueryForSiri: EntityStringQuery {
    /// What is being watched and My List, so that Siri knows their names.
    @MainActor private static var known: [Post] {
        let store = AppStore.shared, watching = store.data.history.values.filter { !store.data.dismissed.contains($0.id) }.sorted { $0.updated > $1.updated }.map(\.post)
        let saved = store.taste.marks.values.filter { $0.watchlist || $0.favorite || $0.rating > 0 }.sorted { $0.date > $1.date }.map(\.post)
        var seen = Set<String>()
        return (watching + saved).filter { seen.insert($0.id).inserted }
    }
    @MainActor func suggestedEntities() async throws -> [TitleEntity] { Self.known.prefix(60).map { TitleEntity($0) } }
    @MainActor func entities(for identifiers: [String]) async throws -> [TitleEntity] {
        let known = Dictionary(Self.known.map { ($0.id, $0) }) { a, _ in a }
        var found: [TitleEntity] = []
        for id in identifiers {
            if let post = known[id] { found.append(TitleEntity(post)) }
            else if let value = try? await AppStore.shared.request("single", ["post_id": id], ttl: 600), let post = Post(value) { found.append(TitleEntity(post)) }
        }
        return found
    }
    @MainActor func entities(matching string: String) async throws -> [TitleEntity] {
        let wanted = Discover.plain(string)
        let own = Self.known.filter { Discover.plain($0.bareTitle).contains(wanted) || $0.title.persian.contains(string) }
        if own.contains(where: { Discover.plain($0.bareTitle) == wanted }) { return own.map { TitleEntity($0) } }
        let more = (try? await AppStore.shared.request("search", ["query": string, "streamonly": "false", "page": "1"], ttl: 600).posts) ?? []
        return (own + more.filter { post in !post.comingSoon && !own.contains { $0.id == post.id } }).prefix(12).map { TitleEntity($0) }
    }
}

struct NamaShortcuts: AppShortcutsProvider {
    static let shortcutTileColor: ShortcutTileColor = .red
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: TurnOnTVIntent(), phrases: ["Open \(.applicationName) on the TV", "Open \(.applicationName) on my TV", "Turn on \(.applicationName)", "Turn on the TV with \(.applicationName)", "Start \(.applicationName) on the TV"],
                    shortTitle: "Open on the TV", systemImageName: "power")
        AppShortcut(intent: ContinueOnTVIntent(), phrases: ["Continue on the TV with \(.applicationName)", "Continue watching on \(.applicationName)", "Continue \(.applicationName) on the TV", "Keep watching with \(.applicationName)"],
                    shortTitle: "Continue on the TV", systemImageName: "play.fill")
        AppShortcut(intent: PlayOnTVIntent(), phrases: ["Play \(\.$item) on the TV with \(.applicationName)", "Continue \(\.$item) on the TV with \(.applicationName)", "Play \(\.$item) with \(.applicationName)", "Continue \(\.$item) with \(.applicationName)", "Play something on the TV with \(.applicationName)"],
                    shortTitle: "Play on the TV", systemImageName: "play.tv")
        AppShortcut(intent: PauseTVIntent(), phrases: ["Pause \(.applicationName)", "Pause the TV with \(.applicationName)"], shortTitle: "Pause the TV", systemImageName: "pause.fill")
        AppShortcut(intent: ResumeTVIntent(), phrases: ["Resume \(.applicationName)", "Resume the TV with \(.applicationName)"], shortTitle: "Resume the TV", systemImageName: "playpause.fill")
        AppShortcut(intent: TurnOffTVIntent(), phrases: ["Turn off the TV with \(.applicationName)", "Turn off \(.applicationName)", "Close \(.applicationName) on the TV"], shortTitle: "Turn off the TV", systemImageName: "power.circle")
        AppShortcut(intent: AskIntent(), phrases: ["Ask \(.applicationName)", "Ask \(.applicationName) what to watch", "Find something to watch with \(.applicationName)"], shortTitle: "Ask what to watch", systemImageName: "sparkles")
    }
}
