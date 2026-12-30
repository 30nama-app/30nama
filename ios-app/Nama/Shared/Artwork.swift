import SwiftUI

actor ImageRepository {
    static let shared = ImageRepository()
    private let memory = NSCache<NSURL, UIImage>()
    private let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.urlCache = URLCache(memoryCapacity: 24 * 1024 * 1024, diskCapacity: 100 * 1024 * 1024)
        config.requestCachePolicy = .returnCacheDataElseLoad
        config.timeoutIntervalForRequest = 15
        return URLSession(configuration: config)
    }()
    func clear() { memory.removeAllObjects(); session.configuration.urlCache?.removeAllCachedResponses() }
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
                if let image {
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
            GenreMenu(post: post)
            Button { store.setWatched(post, !store.isWatched(post.id)); if progress != nil && store.isWatched(post.id) { onRemove?(post) } } label: {
                Label(store.isWatched(post.id) ? store.tr("Mark as Not Watched", "دیده نشده") : store.tr("Mark as Watched", "دیده شده"),
                      systemImage: store.isWatched(post.id) ? "eye.slash" : "eye")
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

struct PosterGrid: View {
    let posts: [Post]
    var own = false
    /// Lines under the title, by title.
    var notes: [String: [String]] = [:]
    var body: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 112, maximum: 190), spacing: 14, alignment: .top)], alignment: .leading, spacing: 20) {
            ForEach(posts, id: \.id) { PosterCard(post: $0, own: own, note: notes[$0.id]?.joined(separator: "\n")) }
        }.padding(.horizontal, 16)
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
