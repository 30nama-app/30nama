import SwiftUI
import UIKit

/// What AI has for one profile, besides the picks. It stays on this device until it is asked for again, and is shared with the TV
/// (tizen-app/js/ai.js, A.mine). The key is never part of it.
struct AIMine: Codable, Equatable {
    /// The viewer's own words: a hint beside what they rated and watched.
    struct Words: Codable, Equatable { var text: String, date: Date }
    /// What their choices say. Their own words have no part in it.
    struct Portrait: Codable, Equatable { var date: Date, headline: String, summary: String, likes: [String], avoids: [String], surprise: String }
    /// "Will I like it?" for one title. A score of 0 means that nothing is known about the viewer.
    struct Verdict: Codable, Equatable { var date: Date, score: Int, why: String, feel: String, story: String, world: String, suits: String, sure: Bool, sources: [String] }
    struct Turn: Codable, Equatable { var question: String, titles: [String] }
    /// The last question and its answer. An empty question means that it was closed.
    struct Chat: Codable, Equatable { var question: String, items: [PickList.Item], talk: [Turn], date: Date? }
    /// Whether this person's taste may be used.
    struct Choice: Codable, Equatable { var on: Bool, date: Date }
    var words: Words?
    var portrait: Portrait?
    var verdicts: [String: Verdict] = [:]
    var chat: Chat?
    var taste: Choice?

    /// When something here last changed that the TV should have too.
    var newest: Date? { ([words?.date, portrait?.date, chat?.date, taste?.date] + verdicts.values.map(\.date)).compactMap { $0 }.max() }

    mutating func trim() {
        for old in verdicts.sorted(by: { $0.value.date > $1.value.date }).dropFirst(300) { verdicts[old.key] = nil }
    }
    static func links(_ list: [String]) -> [String] {
        var out: [String] = []
        for text in list {
            let link = text.replacingOccurrences(of: #"[?&]utm_source=openai$"#, with: "", options: .regularExpression)
            if link.count < 300, let url = URL(string: link), url.scheme == "https", url.host != nil, !out.contains(link) { out.append(link) }
        }
        return Array(out.prefix(3))
    }
    private static func text(_ value: JSONValue, _ limit: Int) -> String { String(value.text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(limit)) }
    private static func list(_ value: JSONValue, _ limit: Int) -> [String] { Array(value.array.map { text($0, 200) }.filter { !$0.isEmpty }.prefix(limit)) }

    /// `short` are the names used between the phone and the TV.
    static func portrait(_ value: JSONValue, _ date: Date, short: Bool = false) -> Portrait? {
        let new = Portrait(date: date, headline: text(value[short ? "head" : "headline"], 120), summary: text(value[short ? "sum" : "summary"], 1200),
                           likes: list(value["likes"], 5), avoids: list(value["avoids"], 3), surprise: text(value[short ? "odd" : "surprise"], 400))
        return new.summary.isEmpty ? nil : new
    }
    static func verdict(_ value: JSONValue, _ date: Date, short: Bool = false, sources: [String] = []) -> Verdict? {
        let new = Verdict(date: date, score: min(10, max(0, value[short ? "s" : "score"].int)), why: text(value["why"], 900), feel: text(value["feel"], 900), story: text(value["story"], 900),
                          world: text(value["world"], 900), suits: text(value["suits"], 900), sure: value["sure"].truth, sources: short ? links(value["src"].array.map(\.text)) : sources)
        return new.feel.isEmpty && new.story.isEmpty ? nil : new
    }
    func wire(_ ms: (Date) -> Int64, card: (Post) -> [String: Any]) -> [String: Any] {
        var out: [String: Any] = [:], said: [String: Any] = [:]
        if let words { out["w"] = ["s": words.text, "t": ms(words.date)] as [String: Any] }
        if let portrait { out["k"] = ["t": ms(portrait.date), "head": portrait.headline, "sum": portrait.summary, "likes": portrait.likes, "avoids": portrait.avoids, "odd": portrait.surprise] as [String: Any] }
        for (id, v) in verdicts.sorted(by: { $0.value.date > $1.value.date }).prefix(150) {
            said[id] = ["t": ms(v.date), "s": v.score, "why": v.why, "feel": v.feel, "story": v.story, "world": v.world, "suits": v.suits, "sure": v.sure, "src": v.sources] as [String: Any]
        }
        out["v"] = said
        if let taste { out["o"] = ["v": taste.on, "t": ms(taste.date)] as [String: Any] }
        if let chat, let date = chat.date {
            out["c"] = ["t": ms(date), "q": chat.question, "talk": chat.talk.map { ["q": $0.question, "a": $0.titles] as [String: Any] },
                        "items": chat.items.map { ["p": card($0.post), "w": $0.reason] as [String: Any] }] as [String: Any]
        }
        return out
    }
    /// Takes over what is newer on the TV.
    mutating func take(_ value: JSONValue, _ when: (JSONValue) -> Date) -> Bool {
        let was = self
        func newer(_ item: JSONValue, _ own: Date?) -> Date? {
            guard !item.isNull, item["t"].double > 0 else { return nil }
            let at = when(item["t"])
            return at > (own ?? .distantPast).addingTimeInterval(1) ? at : nil
        }
        if let at = newer(value["w"], words?.date) { words = Words(text: Self.text(value["w"]["s"], 600), date: at) }
        if let at = newer(value["k"], portrait?.date), let new = Self.portrait(value["k"], at, short: true) { portrait = new }
        for (id, item) in value["v"].object {
            if let at = newer(item, verdicts[id]?.date), let new = Self.verdict(item, at, short: true) { verdicts[id] = new }
        }
        let choice = value["o"], talk = value["c"]
        if let at = newer(choice, taste?.date), !choice["v"].isNull { taste = Choice(on: choice["v"].truth, date: at) }
        if let at = newer(talk, chat?.date) {
            chat = Chat(question: Self.text(talk["q"], 500), items: talk["items"].array.prefix(12).compactMap { item in Post(item["p"]).map { PickList.Item(post: $0, reason: Self.text(item["w"], 240)) } },
                        talk: talk["talk"].array.suffix(4).map { Turn(question: Self.text($0["q"], 500), titles: $0["a"].array.prefix(12).map(\.text)) }, date: at)
        }
        return self != was
    }
}

/// Asks about a title or about the viewer's taste. Only when they tap, and the answer is kept even when its page was left.
@MainActor
final class AIReader: ObservableObject {
    static let shared = AIReader()
    @Published private(set) var busy: Set<String> = []
    @Published private(set) var problems: [String: String] = [:]
    private static let text: [String: Any] = ["type": "string"], texts: [String: Any] = ["type": "array", "items": ["type": "string"]]

    func thinking(_ what: String, _ store: AppStore) -> Bool { busy.contains(store.viewer + "|" + what) }
    func problem(_ what: String, _ store: AppStore) -> String? { problems[store.viewer + "|" + what] }
    /// A problem was read once its page is left.
    func forget(_ what: String, _ store: AppStore) { problems[store.viewer + "|" + what] = nil }
    private func run(_ what: String, _ store: AppStore, _ work: @escaping @MainActor () async throws -> (inout AIMine) -> Void) {
        let viewer = store.viewer, id = viewer + "|" + what
        guard !busy.contains(id) else { return }
        busy.insert(id); problems[id] = nil
        let background = UIApplication.shared.beginBackgroundTask()
        Task {
            do {
                let edit = try await work()
                if viewer == store.viewer { withAnimation { store.change(edit) } }
            } catch { problems[id] = error.localizedDescription }
            busy.remove(id)
            UIApplication.shared.endBackgroundTask(background)
        }
    }
    func judge(_ post: Post, _ store: AppStore) {
        run(post.id, store) {
            let about = AskOpenAI.usesTaste ? AskOpenAI.known(store) : ""
            var input: [[String: Any]] = []
            if !about.isEmpty { input.append(["role": "user", "content": "What I have liked and watched:\n" + about]) }
            input.append(["role": "user", "content": "The title:\n" + Self.page(post)])
            // A new title may be too new for the model to know, so it may look that one up.
            let recent = (Int(post.year.prefix(4)) ?? 9999) >= Calendar(identifier: .gregorian).component(.year, from: Date()) - 1
            let answer = try await AskOpenAI.raw(.luna, AskOpenAI.titleRules, input, name: "verdict", properties: ["sure": ["type": "boolean"], "score": ["type": "integer"], "why": Self.text, "feel": Self.text, "story": Self.text, "world": Self.text, "suits": Self.text],
                                                 effort: "medium", limit: 8000, web: recent, persian: store.fa)
            guard var new = AIMine.verdict(answer.value, Date(), sources: answer.sources) else { throw AskError.unclear }
            if about.isEmpty { new.score = 0; new.why = "" }
            return { [new] in $0.verdicts[post.id] = new }
        }
    }
    /// What the choices of this profile say. Never from what the viewer wrote.
    func learn(_ store: AppStore) {
        run("know", store) {
            guard AskOpenAI.usesTaste else { throw AskError.tasteOff }
            let about = AskOpenAI.person(store)
            guard !about.isEmpty else { throw AskError.noTaste }
            let answer = try await AskOpenAI.raw(.luna, AskOpenAI.knowRules, [["role": "user", "content": about]], name: "taste",
                                                 properties: ["headline": Self.text, "summary": Self.text, "likes": Self.texts, "avoids": Self.texts, "surprise": Self.text], effort: "medium", limit: 8000, persian: store.fa)
            guard let new = AIMine.portrait(answer.value, Date()) else { throw AskError.unclear }
            return { $0.portrait = new }
        }
    }
    /// What 30nama's page says about a title, in the same form as on the TV.
    private static func page(_ post: Post) -> String {
        let plot = post.plot.value(false).nilIfEmpty ?? post.plot.value(true)
        let lines = [("Kind", post.isSeries ? "series" : "film"), ("Genres", post.genres.joined(separator: ", ")), ("Length", post.runtime), ("Age rating", post.age), ("IMDb", post.imdb),
                     ("Cast", post.cast.prefix(8).joined(separator: ", ")), ("Plot", String(plot.prefix(1500)))]
        return ([AskOpenAI.called(post).nilIfEmpty ?? post.title.value(false)] + lines.filter { !$0.1.isEmpty }.map { $0.0 + ": " + $0.1 }).joined(separator: "\n")
    }
}

private struct Heading: View {
    let text: String
    var body: some View { Text(text).font(.footnote.weight(.semibold)).foregroundStyle(.secondary) }
}

/// "Will I like it?", under the description on a title's page.
struct TitleVerdict: View {
    let post: Post
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var key = AskKey.shared
    @ObservedObject private var reader = AIReader.shared
    @State private var open = true
    var body: some View {
        let busy = reader.thinking(post.id, store), verdict = store.mine.verdicts[post.id]
        if key.saved || verdict != nil {
            VStack(alignment: .leading, spacing: 10) {
                if let verdict { card(verdict, busy) } else {
                    Button { reader.judge(post, store) } label: {
                        HStack(spacing: 8) {
                            if busy { ProgressView().controlSize(.small) } else { Image(systemName: "sparkles").foregroundStyle(Theme.red) }
                            Text(busy ? store.tr("Thinking…", "در حال فکر کردن…") : store.tr("Will I Like It?", "خوشم می‌آید؟"))
                        }.font(.subheadline.weight(.semibold)).padding(.horizontal, 16).frame(minHeight: 44).background(.white.opacity(0.12), in: Capsule()).contentShape(Capsule())
                    }.buttonStyle(.plain).disabled(busy)
                }
                if let problem = reader.problem(post.id, store) { Label(problem, systemImage: "exclamationmark.circle").font(.footnote).foregroundStyle(.secondary) }
            }.onDisappear { reader.forget(post.id, store) }
        }
    }
    private func card(_ v: AIMine.Verdict, _ busy: Bool) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .top, spacing: 14) {
                if v.score > 0 { ScoreRing(score: v.score) } else { Image(systemName: "sparkles").font(.title2).foregroundStyle(Theme.red) }
                VStack(alignment: .leading, spacing: 4) {
                    Heading(text: store.tr("For you", "برای شما"))
                    Text(v.score > 0 ? v.why : AskOpenAI.usesTaste ? store.tr("Rate or watch a few titles first, then ask again for a score.", "اول چند عنوان را ببینید یا نظر بدهید، بعد برای گرفتن نمره دوباره بپرسید.")
                         : store.tr("No score, because Use My Taste is off.", "نمره ندارد، چون «استفاده از سلیقهٔ من» خاموش است.")).font(.subheadline)
                }
                Spacer(minLength: 0)
            }
            if open {
                part(store.tr("How it feels", "حس و حال"), v.feel)
                part(store.tr("What it is really about", "در اصل دربارهٔ چیست"), v.story)
                part(store.tr("Time and place", "زمان و مکان"), v.world)
                part(store.tr("Who and when", "برای چه کسی و چه وقتی"), v.suits)
                if !v.sure { Text(store.tr("AI does not know this title well yet, so take this with care.", "هوش مصنوعی هنوز این عنوان را خوب نمی‌شناسد؛ با احتیاط بخوانید.")).font(.footnote).foregroundStyle(.secondary) }
                if !v.sources.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        Heading(text: store.tr("Looked up online", "جستجو شده در"))
                        ForEach(v.sources, id: \.self) { link in
                            if let url = URL(string: link), let host = url.host { Link(host.replacingOccurrences(of: "www.", with: ""), destination: url).font(.footnote).tint(Theme.red) }
                        }
                    }
                }
            }
            HStack {
                Button(open ? store.tr("Show Less", "کمتر") : store.tr("Show More", "بیشتر")) { withAnimation { open.toggle() } }
                Spacer()
                if key.saved {
                    if busy { ProgressView().controlSize(.small) }
                    Button(store.tr("Ask Again", "دوباره بپرس")) { reader.judge(post, store) }.disabled(busy)
                }
            }.font(.footnote.weight(.semibold)).foregroundStyle(.secondary).buttonStyle(.borderless).frame(minHeight: 32)
        }.padding(16).background(Theme.card, in: RoundedRectangle(cornerRadius: 14))
    }
    @ViewBuilder private func part(_ title: String, _ text: String) -> some View {
        if !text.isEmpty { VStack(alignment: .leading, spacing: 4) { Heading(text: title); Text(text).font(.subheadline) } }
    }
}

private struct ScoreRing: View {
    let score: Int
    private var color: Color { score >= 7 ? .green : score >= 4 ? .yellow : .gray }
    var body: some View {
        ZStack {
            Circle().stroke(.white.opacity(0.12), lineWidth: 5)
            Circle().trim(from: 0, to: Double(score) / 10).stroke(color, style: StrokeStyle(lineWidth: 5, lineCap: .round)).rotationEffect(.degrees(-90))
            VStack(spacing: -2) { Text("\(score)").font(.title3.bold()); Text("/10").font(.caption2).foregroundStyle(.secondary) }
        }.frame(width: 58, height: 58).environment(\.layoutDirection, .leftToRight).accessibilityElement(children: .ignore).accessibilityLabel("\(score) / 10")
    }
}

/// Everything AI does for the profile in use, in one place.
struct AIView: View {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var key = AskKey.shared
    @ObservedObject private var reader = AIReader.shared
    @State private var words = ""
    @FocusState private var writing: Bool
    private var kept: String { store.mine.words?.text ?? "" }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                if !key.saved { AskKeyForm().padding(16).background(Theme.card, in: RoundedRectangle(cornerRadius: 14)).padding(.horizontal, 16) }
                if key.saved { AskCard() }
                if key.saved || store.mine.portrait != nil { knows.padding(.horizontal, 16) }
                own.padding(.horizontal, 16)
                PickRail()
                VStack(spacing: 0) {
                    link(.taste, store.tr("Your Taste", "سلیقه شما"), "hand.thumbsup")
                    if key.saved { Divider().padding(.leading, 52); link(.askKey, store.tr("OpenAI Key and Use My Taste", "کلید OpenAI و استفاده از سلیقهٔ من"), "key") }
                }.background(Theme.card, in: RoundedRectangle(cornerRadius: 14)).padding(.horizontal, 16)
            }.padding(.vertical, 16)
        }
        .scrollDismissesKeyboard(.interactively)
        .background(Theme.background)
        .navigationTitle(store.tr("AI", "هوش مصنوعی") + (store.profiles.count > 1 ? " · " + store.profile.name : "")).navigationBarTitleDisplayMode(.inline)
        .onAppear { if words.isEmpty { words = kept } }
        .onDisappear { reader.forget("know", store) }
        // What is being written stays when the TV sends other words meanwhile.
        .onChange(of: kept) { old, new in if !writing, words == old { words = new } }
        .onChange(of: store.viewer) { _, _ in words = kept }
    }
    private func link(_ route: Route, _ title: String, _ icon: String) -> some View {
        NavigationLink(value: route) {
            HStack(spacing: 14) {
                Image(systemName: icon).foregroundStyle(Theme.red).frame(width: 24)
                Text(title)
                Spacer(minLength: 0)
                Image(systemName: "chevron.forward").font(.footnote.weight(.semibold)).foregroundStyle(.secondary)
            }.padding(.horizontal, 14).frame(minHeight: 50).contentShape(Rectangle())
        }.buttonStyle(.plain)
    }
    private var knows: some View {
        let busy = reader.thinking("know", store), portrait = store.mine.portrait
        return VStack(alignment: .leading, spacing: 14) {
            Text(store.tr("What AI Knows About You", "هوش مصنوعی از شما چه می‌داند")).font(.title3.bold())
            if let portrait {
                if !portrait.headline.isEmpty { Text(portrait.headline).font(.headline).foregroundStyle(Theme.red) }
                Text(portrait.summary).font(.subheadline)
                points(store.tr("You are drawn to", "به این‌ها کشش دارید"), portrait.likes, "heart.fill")
                points(store.tr("You tend to avoid", "از این‌ها دوری می‌کنید"), portrait.avoids, "hand.thumbsdown.fill")
                if !portrait.surprise.isEmpty {
                    VStack(alignment: .leading, spacing: 4) { Heading(text: store.tr("You may not have noticed", "شاید متوجه نشده باشید")); Text(portrait.surprise).font(.subheadline) }
                }
            }
            Text(store.tr("Read only from what this profile loved, liked, disliked and watched. What you write below has no part in it.",
                          "فقط از روی آنچه این پروفایل دوست دارد، دوست ندارد یا دیده است. نوشتهٔ پایین در آن نقشی ندارد.")).font(.footnote).foregroundStyle(.secondary)
            if key.saved {
                Button { reader.learn(store) } label: {
                    HStack(spacing: 8) {
                        if busy { ProgressView().controlSize(.small).tint(.white) }
                        Text(busy ? store.tr("Thinking…", "در حال فکر کردن…") : portrait == nil ? store.tr("Find Out", "ببینید") : store.tr("Look Again", "دوباره نگاه کن"))
                    }.font(.subheadline.weight(.semibold)).foregroundStyle(.white).padding(.horizontal, 18).frame(minHeight: 44)
                        .background(portrait == nil ? Theme.red : .white.opacity(0.12), in: Capsule()).contentShape(Capsule())
                }.buttonStyle(.plain).disabled(busy)
            }
            if let problem = reader.problem("know", store) { Label(problem, systemImage: "exclamationmark.circle").font(.footnote).foregroundStyle(.secondary) }
        }.padding(16).frame(maxWidth: .infinity, alignment: .leading).background(Theme.card, in: RoundedRectangle(cornerRadius: 14))
    }
    @ViewBuilder private func points(_ title: String, _ list: [String], _ icon: String) -> some View {
        if !list.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                Heading(text: title)
                ForEach(list, id: \.self) { text in
                    HStack(alignment: .firstTextBaseline, spacing: 10) { Image(systemName: icon).font(.caption2).foregroundStyle(Theme.red); Text(text).font(.subheadline) }
                }
            }
        }
    }
    private var own: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(store.tr("What You Tell AI", "آنچه شما می‌گویید")).font(.title3.bold())
            TextField(store.tr("I like slow films with a clever ending. No horror. With the kids on weekends, something light.", "فیلم‌های آرام با پایان هوشمندانه دوست دارم. ترسناک نه. آخر هفته با بچه‌ها، چیزی سبک."), text: $words, axis: .vertical)
                .lineLimit(3...10).focused($writing).padding(12).background(.black.opacity(0.35), in: RoundedRectangle(cornerRadius: 10))
                .onChange(of: words) { _, new in if new.count > 600 { words = String(new.prefix(600)) } }
            if words.trimmingCharacters(in: .whitespacesAndNewlines) != kept {
                HStack(spacing: 18) {
                    Button(store.tr("Save", "ذخیره")) {
                        writing = false
                        words = words.trimmingCharacters(in: .whitespacesAndNewlines)
                        store.change { [words] in $0.words = .init(text: words, date: Date()) }
                    }.buttonStyle(.borderedProminent)
                    Button(store.tr("Cancel", "لغو")) { writing = false; words = kept }.foregroundStyle(.secondary)
                }
            }
            Text(store.tr("A hint for picks, questions and Will I Like It. What you rate and watch counts more. It is sent to OpenAI with your titles, and is kept for this profile only.",
                          "راهنمایی برای پیشنهادها، پرسش‌ها و «خوشم می‌آید؟». نظرها و دیده‌های شما مهم‌ترند. همراه عنوان‌هایتان برای OpenAI فرستاده می‌شود و فقط برای همین پروفایل است.")).font(.footnote).foregroundStyle(.secondary)
        }.padding(16).background(Theme.card, in: RoundedRectangle(cornerRadius: 14))
    }
}
