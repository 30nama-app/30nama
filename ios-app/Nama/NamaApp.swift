import SwiftUI

@main
struct NamaApp: App {
    @UIApplicationDelegateAdaptor(DownloadAppDelegate.self) private var downloadDelegate
    @StateObject private var store = AppStore()
    @StateObject private var downloads = OfflineDownloads.shared
    @Environment(\.scenePhase) private var phase
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
    @AppStorage("reduce-motion") private var reduceMotion = false
    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(store)
                .environmentObject(downloads)
                .environment(\.layoutDirection, store.fa ? .rightToLeft : .leftToRight)
                .environment(\.locale, Locale(identifier: store.language))
                .preferredColorScheme(.dark)
                .tint(Theme.red)
                .transaction { if reduceMotion || systemReduceMotion { $0.animation = nil; $0.disablesAnimations = true } }
                .task { await store.validateAccount() }
                .onChange(of: phase) { _, value in
                    if value == .active { Task { await store.validateAccount() } }
                }
        }
    }
}

enum Theme {
    static let background = Color(red: 0.045, green: 0.045, blue: 0.055)
    static let card = Color(red: 0.11, green: 0.11, blue: 0.13)
    static let red = Color(red: 0.93, green: 0.09, blue: 0.16)
}

enum Destination: String, CaseIterable, Identifiable {
    case home, browse, search, library, settings
    var id: String { rawValue }
    var icon: String {
        switch self {
        case .home: "house.fill"
        case .browse: "square.grid.2x2"
        case .search: "magnifyingglass"
        case .library: "bookmark"
        case .settings: "gearshape"
        }
    }
    @MainActor func title(_ store: AppStore) -> String {
        switch self {
        case .home: store.tr("Home", "خانه")
        case .browse: store.tr("Browse", "مرور")
        case .search: store.tr("Search", "جستجو")
        case .library: store.tr("My List", "فهرست من")
        case .settings: store.tr("Settings", "تنظیمات")
        }
    }
}

/// Every page below a tab. All links use values: a value link inside a page opened by a view link
/// (Advanced Search → Results → title) drops the new page and falls back to the one before it.
enum Route: Hashable {
    case play(Post), advancedSearch, results([String: String]), category(Category), shelf(Catalogue.Shelf), award(AwardQuery), watched, taste, downloads

    @MainActor @ViewBuilder func page(_ store: AppStore) -> some View {
        switch self {
        case .play(let post): DetailView(initial: post, autoPlay: true)
        case .advancedSearch: AdvancedSearchView()
        case .results(let fields): PagedPosts(action: "advanced_search", fields: fields).navigationTitle(store.tr("Results", "نتایج"))
        case .category(let category): ArchiveView(category: category)
        case .shelf(let shelf): ShelfView(shelf: shelf)
        case .award(let query): AwardView(query: query)
        case .watched: WatchedView()
        case .taste: TasteView()
        case .downloads: DownloadsView()
        }
    }
}

struct RootView: View {
    @EnvironmentObject private var store: AppStore
    @Environment(\.horizontalSizeClass) private var size
    @State private var tab: Destination = .home
    @State private var selection: Destination? = .home
    var body: some View {
        Group {
            if store.choosingProfile && store.signedIn { ProfilesView() }
            else if size == .regular {
                NavigationSplitView {
                    List(Destination.allCases, selection: $selection) { item in
                        Label(item.title(store), systemImage: item.icon).tag(item)
                    }
                    .navigationTitle("30nama")
                    .toolbar { ToolbarItem(placement: .topBarLeading) { BrandMark() } }
                } detail: {
                    navigation(selection ?? .home).id(selection)
                }
            } else {
                TabView(selection: $tab) {
                    ForEach(Destination.allCases) { item in
                        navigation(item).tabItem { Label(item.title(store), systemImage: item.icon) }.tag(item)
                    }
                }
            }
        }
        .sheet(isPresented: $store.loginPresented) { LoginView().environmentObject(store) }
    }
    private func navigation(_ destination: Destination) -> some View {
        NavigationStack {
            Group {
                switch destination {
                case .home: HomeView()
                case .browse: BrowseView()
                case .search: SearchView()
                case .library: LibraryView()
                case .settings: SettingsView()
                }
            }
            .background(Theme.background)
            .navigationTitle(destination.title(store))
            .navigationDestination(for: Post.self) { DetailView(initial: $0) }
            .navigationDestination(for: Route.self) { $0.page(store) }
            .toolbar {
                if destination == .home {
                    ToolbarItem(placement: .topBarLeading) { BrandMark() }
                    ToolbarItem(placement: .topBarTrailing) {
                        NavigationLink(value: Route.downloads) {
                            Image(systemName: "arrow.down.circle")
                        }.accessibilityLabel(store.tr("Downloads", "دانلودها"))
                    }
                    ToolbarItem(placement: .topBarTrailing) {
                        if store.signedIn {
                            Button { store.choosingProfile = true } label: { ProfileFace(profile: store.profile, size: 28) }
                                .accessibilityLabel(store.tr("Profile", "پروفایل") + ": " + store.profile.name)
                        } else { Button(store.tr("Sign In", "ورود")) { store.loginPresented = true } }
                    }
                }
            }
        }
        // Another account or profile starts again from the first page.
        .id(store.viewer)
    }
}

struct BrandMark: View {
    var body: some View {
        Image("Brand").resizable().scaledToFit().frame(width: 44, height: 44)
            .accessibilityLabel("30nama")
    }
}

struct RetryView: View {
    let message: String
    let retry: () -> Void
    @EnvironmentObject private var store: AppStore
    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: "exclamationmark.circle").font(.largeTitle).foregroundStyle(.secondary)
            Text(message).multilineTextAlignment(.center).foregroundStyle(.secondary)
            Button(store.tr("Retry", "تلاش دوباره"), action: retry).buttonStyle(.borderedProminent)
        }
        .frame(maxWidth: .infinity).padding(30)
    }
}

struct EmptyViewMessage: View {
    let text: String
    var icon: String = "film"
    var body: some View {
        ContentUnavailableView { Label(text, systemImage: icon) }
    }
}
