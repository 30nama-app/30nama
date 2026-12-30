import SwiftUI

actor ImageRepository {
    static let shared = ImageRepository()
    nonisolated(unsafe) private let memory = NSCache<NSURL, UIImage>()
    private let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.urlCache = URLCache(memoryCapacity: 24 * 1024 * 1024, diskCapacity: 100 * 1024 * 1024)
        config.requestCachePolicy = .returnCacheDataElseLoad
        config.timeoutIntervalForRequest = 15
        return URLSession(configuration: config)
    }()
    func clear() { memory.removeAllObjects(); session.configuration.urlCache?.removeAllCachedResponses() }
    /// A picture that is already in memory.
    nonisolated func ready(_ url: URL) -> UIImage? { memory.object(forKey: url as NSURL) }
    func image(_ url: URL) async -> UIImage? {
        if let cached = memory.object(forKey: url as NSURL) { return cached }
        guard let (data, response) = try? await session.data(from: url),
              (response as? HTTPURLResponse)?.statusCode == 200, let image = UIImage(data: data) else { return nil }
        memory.setObject(image, forKey: url as NSURL)
        return image
    }
}

struct Artwork: View {
    let url: URL?
    var title: String = ""
    @State private var image: UIImage?
    @State private var finished: URL?
    var body: some View {
        GeometryReader { geometry in
            ZStack {
                Theme.card
                if let image = image ?? url.flatMap({ ImageRepository.shared.ready($0) }) {
                    Image(uiImage: image).resizable().scaledToFill()
                        .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                } else {
                    VStack(spacing: 8) {
                        if url != nil && finished != url { ProgressView() }
                        else { Image(systemName: "film").font(.title2) }
                        if !title.isEmpty { Text(title).font(.caption).lineLimit(3).multilineTextAlignment(.center) }
                    }.foregroundStyle(.secondary).padding(8)
                }
            }
        }
        .accessibilityHidden(true)
        .task(id: url) {
            if image != nil && finished == url { return }
            image = nil; finished = nil
            guard let url else { return }
            let result = await ImageRepository.shared.image(url)
            if !Task.isCancelled { image = result; finished = url }
        }
    }
}

/// A small icon and word close together, for a mark on a poster.
struct BadgeLabel: LabelStyle {
    var wording = true
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 4) { configuration.icon; if wording { configuration.title } }
            .font(.caption2.bold()).foregroundStyle(.white).lineLimit(1)
            .padding(.horizontal, 7).padding(.vertical, 5).background(.black.opacity(0.8), in: Capsule())
    }
}

struct PosterCard: View {
    @EnvironmentObject private var store: AppStore
    let post: Post
    var progress: Double? = nil
    var onRemove: ((Post) -> Void)? = nil
    /// Your own lists (My List, Continue Watching) are never dimmed.
    var own = false
    var note: String? = nil
    /// The word shows for a moment after marking; the eye stays.
    @State private var wording = false
    var body: some View {
        link.overlay(alignment: .topLeading) {
            if let onRemove {
                Button { onRemove(post) } label: {
                    Image(systemName: "xmark").font(.system(size: 11, weight: .bold)).foregroundStyle(.white)
                        .frame(width: 26, height: 26).background(.black.opacity(0.7), in: Circle())
                        .padding(5).contentShape(Rectangle())
                }.buttonStyle(.plain)
                    .accessibilityLabel(store.tr("Remove from Continue Watching", "حذف از ادامه تماشا"))
            }
        }
        .onChange(of: store.isWatched(post.id)) { _, on in wording = on }
        .task(id: wording) {
            guard wording, (try? await Task.sleep(for: .seconds(2))) != nil else { return }
            withAnimation { wording = false }
        }
        .contextMenu {
            PlayOnTV(post: post)
            RateMenu(post: post)
            HideTitle(post: post)
            GenreMenu(post: post)
            Button { store.setWatched(post, !store.isWatched(post.id)); if progress != nil && store.isWatched(post.id) { onRemove?(post) } } label: {
                Label(store.isWatched(post.id) ? store.tr("Mark as Not Watched", "دیده نشده") : store.tr("Mark as Watched", "دیده شده"),
                      systemImage: store.isWatched(post.id) ? "arrow.uturn.backward" : "eye")
            }
            if let onRemove {
                Button(role: .destructive) { onRemove(post) } label: { Label(store.tr("Remove from Continue Watching", "حذف از ادامه تماشا"), systemImage: "xmark") }
            }
        }
    }
    private var hidden: Hidden? { own ? nil : store.hidden(post) }
    private var link: some View {
        NavigationLink(value: post) {
            VStack(alignment: .leading, spacing: 7) {
                ZStack(alignment: .bottom) {
                    Artwork(url: post.poster, title: post.title.value(store.fa)).aspectRatio(2/3, contentMode: .fit)
                        .saturation(hidden == nil ? 1 : 0).opacity(hidden == nil ? 1 : 0.3)
                    if let hidden {
                        VStack(spacing: 6) {
                            Image(systemName: "nosign").font(.title3)
                            Text(hidden.note(store)).font(.caption2.bold()).multilineTextAlignment(.center).lineLimit(3)
                        }.foregroundStyle(.white).padding(8).frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    if let progress {
                        ProgressView(value: progress).tint(Theme.red).padding(5).background(.black.opacity(0.55))
                    }
                    if post.freeStream || post.comingSoon {
                        Text(post.comingSoon ? store.tr("Soon", "به‌زودی") : store.tr("Free", "رایگان"))
                            .font(.caption2.bold()).padding(5).background(.black.opacity(0.8), in: Capsule())
                            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing).padding(6)
                    }
                    if store.isWatched(post.id) {
                        Label(store.tr("Watched", "دیده شده"), systemImage: "eye.fill").labelStyle(BadgeLabel(wording: wording))
                            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing).padding(6)
                    }
                }.clipShape(RoundedRectangle(cornerRadius: 10))
                Text(post.title.value(store.fa)).font(.subheadline.weight(.medium)).lineLimit(2)
                    .foregroundStyle(hidden == nil ? .primary : .secondary)
                if let note { Text(note).font(.caption).foregroundStyle(.secondary).lineLimit(4) }
            }
        }.buttonStyle(.plain)
        .accessibilityLabel(post.title.value(store.fa))
        .accessibilityValue(progress.map { "\(Int($0 * 100))%" } ?? hidden?.note(store) ?? "")
    }
}

extension PosterGrid where Item == Post, Card == PosterCard {
    init(posts: [Post], own: Bool = false) { self.init(items: posts) { PosterCard(post: $0, own: own) } }
}
struct PosterGrid<Item: Identifiable, Card: View>: View {
    let items: [Item]
    @ViewBuilder let card: (Item) -> Card
    var body: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 112, maximum: 190), spacing: 14, alignment: .top)], alignment: .leading, spacing: 20) {
            ForEach(items) { card($0) }
        }.padding(.horizontal, 16)
    }
}

/// The end of a long list: the next titles load by themselves shortly before it comes into view.
/// It stays in place while they load, and goes on when they did not fill the screen.
struct MoreLoader: View {
    let loading: Bool
    let load: () async -> Void
    @State private var near = false
    var body: some View {
        ProgressView().padding().frame(maxWidth: .infinity)
            .background {
                GeometryReader { place in
                    Color.clear.onChange(of: place.frame(in: .global).minY < UIScreen.main.bounds.height + 600, initial: true) { _, now in near = now }
                }
            }
            .onChange(of: near && !loading, initial: true) { _, go in if go { Task { await load() } } }
    }
}

struct PosterRail: View {
    @EnvironmentObject private var store: AppStore
    let title: String
    let posts: [Post]
    var progress: [String: Double] = [:]
    var onRemove: ((Post) -> Void)? = nil
    var own = false
    /// The page behind "See All".
    var more: Route? = nil
    var body: some View {
        if !posts.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .firstTextBaseline) {
                    Text(title).font(.title2.bold())
                    Spacer()
                    if let more {
                        NavigationLink(value: more) { Text(store.tr("See All", "همه")).font(.subheadline.weight(.medium)).foregroundStyle(Theme.red) }
                            .buttonStyle(.plain)
                    }
                }.padding(.horizontal, 16)
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 12) {
                        ForEach(posts, id: \.id) { post in
                            PosterCard(post: post, progress: progress[post.id], onRemove: onRemove, own: own).frame(width: 126)
                        }
                    }.padding(.horizontal, 16)
                }
            }
        }
    }
}

extension Post {
    private static func percent(_ text: String) -> Int? { Double(text).map { Int($0) }.flatMap { $0 > 0 ? $0 : nil } }
    var tomatoes: Int? { Self.percent(rottenTomatoes) }
    var critics: Int? { Self.percent(metacritic) }
    var hasScores: Bool { !imdb.isEmpty || tomatoes != nil || critics != nil }
}

/// IMDb, Rotten Tomatoes and Metacritic in one color with their signs, as on the TV (`ui.scores`).
struct ScoreBadges: View {
    let post: Post
    var body: some View {
        if post.hasScores {
            HStack(spacing: 6) {
                if !post.imdb.isEmpty { badge("IMDb \(post.imdb)", post.imdb) { ScoreIcon(kind: .imdb) } }
                // Rotten below 60%.
                if let value = post.tomatoes { badge("Rotten Tomatoes \(value)%", "\(value)%") { ScoreIcon(kind: value >= 60 ? .tomato : .splat) } }
                if let value = post.critics { badge("Metacritic \(value)", "\(value)") { Text("Metacritic").fontWeight(.heavy) } }
            }.environment(\.layoutDirection, .leftToRight)
        }
    }
    private func badge(_ label: String, _ value: String, @ViewBuilder icon: () -> some View) -> some View {
        HStack(spacing: 4) { icon(); Text(value).fontWeight(.semibold).monospacedDigit() }
            .font(.caption).lineLimit(1).fixedSize().padding(.horizontal, 7).padding(.vertical, 3)
            .overlay(RoundedRectangle(cornerRadius: 5).strokeBorder(.secondary.opacity(0.7), lineWidth: 1))
            .accessibilityElement(children: .ignore).accessibilityLabel(label)
    }
}

/// The same drawings as `i-imdb`, `i-tomato` and `i-splat` of the TV app.
private struct ScoreIcon: View {
    enum Kind { case imdb, tomato, splat }
    let kind: Kind
    @ScaledMetric(relativeTo: .caption) private var height = 13.0
    var body: some View {
        let box = kind == .imdb ? CGSize(width: 44, height: 20) : CGSize(width: 24, height: 24)
        Canvas { context, size in
            context.scaleBy(x: size.width / box.width, y: size.height / box.height)
            switch kind {
            case .splat: context.fill(Self.splat, with: .foreground)
            case .imdb:
                context.drawLayer { layer in
                    layer.fill(Path(roundedRect: CGRect(origin: .zero, size: box), cornerRadius: 3.5), with: .foreground)
                    layer.blendMode = .destinationOut
                    layer.stroke(Self.letters, with: .color(.black), style: StrokeStyle(lineWidth: 2.4, lineJoin: .round))
                }
            case .tomato:
                context.drawLayer { layer in
                    layer.fill(Path(ellipseIn: CGRect(x: 2.5, y: 5.9, width: 19, height: 16.6)), with: .foreground)
                    layer.blendMode = .destinationOut
                    layer.fill(Self.leaf, with: .color(.black))
                    layer.stroke(Self.leaf, with: .color(.black), style: StrokeStyle(lineWidth: 2.4, lineJoin: .round))
                }
                context.fill(Self.leaf, with: .foreground)
                context.stroke(Path { $0.move(to: CGPoint(x: 12, y: 7.6)); $0.addLine(to: CGPoint(x: 12, y: 3.2)) }, with: .foreground, lineWidth: 1.8)
            }
        }.frame(width: height * box.width / box.height, height: height)
    }
    private static let letters = Path { path in
        path.move(to: CGPoint(x: 6.5, y: 5)); path.addLine(to: CGPoint(x: 6.5, y: 15))
        path.move(to: CGPoint(x: 11, y: 15))
        for (x, y) in [(11.0, 5.0), (14.5, 12), (18, 5), (18, 15)] { path.addLine(to: CGPoint(x: x, y: y)) }
        path.move(to: CGPoint(x: 22, y: 5)); path.addLine(to: CGPoint(x: 22, y: 15)); path.addLine(to: CGPoint(x: 24, y: 15))
        path.addArc(center: CGPoint(x: 24, y: 10), radius: 5, startAngle: .degrees(90), endAngle: .degrees(-90), clockwise: true)
        path.closeSubpath()
        path.move(to: CGPoint(x: 32.5, y: 4.5)); path.addLine(to: CGPoint(x: 32.5, y: 15))
        path.addEllipse(in: CGRect(x: 32.5, y: 9, width: 6, height: 6))
    }
    private static let splat = Path { path in
        var at = CGPoint(x: 12, y: 2.8)
        path.move(to: at)
        for (x, y) in [(1.7, 4.1), (3.6, -2.4), (-0.7, 4.3), (4.4, 0.2), (-3.2, 3), (3.4, 2.7), (-4.3, 0.8), (1.2, 4.2), (-3.9, -2.1), (-2.2, 3.8),
                       (-2.2, -3.8), (-3.9, 2.1), (1.2, -4.2), (-4.3, -0.8), (3.4, -2.7), (-3.2, -3), (4.4, -0.2), (-0.7, -4.3), (3.6, 2.4)] {
            at.x += x; at.y += y; path.addLine(to: at)
        }
        path.closeSubpath()
    }
    private static let leaf = Path { path in
        var at = CGPoint(x: 12, y: 7.4)
        path.move(to: at)
        func curve(_ a: Double, _ b: Double, _ c: Double, _ d: Double, _ e: Double, _ f: Double) {
            path.addCurve(to: CGPoint(x: at.x + e, y: at.y + f), control1: CGPoint(x: at.x + a, y: at.y + b), control2: CGPoint(x: at.x + c, y: at.y + d))
            at.x += e; at.y += f
        }
        curve(-1.3, -1.7, -3.5, -2.3, -5.4, -1.6); curve(1.3, 0.4, 2.3, 1.2, 2.8, 2.2); curve(-1.7, -0.3, -3.4, 0.3, -4.4, 1.5); curve(1.9, -0.3, 3.8, 0.2, 5.2, 1.2)
        path.addLine(to: CGPoint(x: 12, y: 9.3)); at = CGPoint(x: 13.8, y: 10.7); path.addLine(to: at)
        curve(1.4, -1, 3.3, -1.5, 5.2, -1.2); curve(-1, -1.2, -2.7, -1.8, -4.4, -1.5); curve(0.5, -1, 1.5, -1.8, 2.8, -2.2); curve(-1.9, -0.7, -4.1, -0.1, -5.4, 1.6)
        path.closeSubpath()
    }
}
