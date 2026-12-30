import SwiftUI

@main
struct NamaApp: App {
    @UIApplicationDelegateAdaptor(DownloadAppDelegate.self) private var downloadDelegate
    @StateObject private var store = AppStore.shared
    @StateObject private var downloads = OfflineDownloads.shared
    @Environment(\.scenePhase) private var phase
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
    @AppStorage("reduce-motion") private var reduceMotion = false
    var body: some Scene {
        WindowGroup {
            RootView()
                .modifier(Outside()) // inside everything below, which it and its sheets need
                .environmentObject(store)
                .environmentObject(downloads)
                .environment(\.layoutDirection, store.fa ? .rightToLeft : .leftToRight)
                .environment(\.locale, Locale(identifier: store.language))
                .preferredColorScheme(.dark)
                .tint(Theme.red)
                .transaction { if reduceMotion || systemReduceMotion { $0.animation = nil; $0.disablesAnimations = true } }
                .task { await store.validateAccount() }
                .onChange(of: phase, initial: true) { _, value in
                    TVLink.shared.watch(value == .active)
                    if value == .active { NamaShortcuts.updateAppShortcutParameters() } // the names Siri knows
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
    case home, browse, search, tv, library, settings
    /// An iPhone has room for five; Settings is behind the gear at the top there.
    static let tabs = allCases.filter { $0 != .settings }
    var id: String { rawValue }
    var icon: String {
        switch self {
        case .home: "house.fill"
        case .browse: "square.grid.2x2"
        case .search: "magnifyingglass"
        case .tv: "tv"
        case .library: "bookmark"
        case .settings: "gearshape"
        }
    }
    @MainActor func title(_ store: AppStore) -> String {
        switch self {
        case .home: store.tr("Home", "خانه")
        case .browse: store.tr("Browse", "مرور")
        case .search: store.tr("Search", "جستجو")
        case .tv: store.tr("TV", "تلویزیون")
        case .library: store.tr("My List", "فهرست من")
        case .settings: store.tr("Settings", "تنظیمات")
        }
    }
}

/// Every page below a tab. All links use values: a value link inside a page opened by a view link
/// (Advanced Search → Results → title) drops the new page and falls back to the one before it.
enum Route: Hashable {
    case play(Post), advancedSearch, results([String: String]), category(Category), shelf(Catalogue.Shelf), award(AwardQuery), watched, taste, downloads, ask(String), ai, askKey, tv, settings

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
        case .ask(let text): AskView(text: text)
        case .ai: AIView()
        case .askKey: AskKeyView()
        case .tv: TVSettingsView()
        case .settings: SettingsView().background(Theme.background).navigationTitle(Destination.settings.title(store))
        }
    }
}

struct RootView: View {
    @EnvironmentObject private var store: AppStore
    @Environment(\.horizontalSizeClass) private var size
    @State private var tab: Destination = .home
    @State private var selection: Destination? = .home
    @State private var home = NavigationPath()
    @State private var remote = NavigationPath()
    /// The language the pages on the screen were made in.
    @State private var shown = AppStore.shared.language
    @ObservedObject private var links = AppLinks.shared
    var body: some View {
        Group {
            // iOS keeps a list mirrored for good if it was made while the screen still read from right to left. So the old pages
            // go first, the direction changes with nothing on the screen, and only then are the new ones made.
            if shown != store.language {
                Theme.background.ignoresSafeArea().task { try? await Task.sleep(for: .milliseconds(80)); shown = store.language }
            } else if store.choosingProfile && store.signedIn { ProfilesView() }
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
                    ForEach(Destination.tabs) { item in
                        navigation(item).tabItem { Label(item.title(store), systemImage: item.icon) }.tag(item)
                    }
                }
            }
        }
        .environment(\.layoutDirection, shown == "fa" ? .rightToLeft : .leftToRight) // pages keep the direction they were made in
        .id(shown)
        .sheet(isPresented: $store.loginPresented) { LoginView().environmentObject(store) }
        .onChange(of: store.viewer) { _, _ in home = NavigationPath(); remote = NavigationPath() }
        // "Play on TV", the line above the tab bar and a new TV lead to the remote.
        .onReceive(TVLink.shared.$remote.removeDuplicates()) { on in if on { tab = .tv; selection = .tv; remote = NavigationPath() } }
        .onChange(of: links.page, initial: true) { _, _ in openLink() }
        .onChange(of: store.choosingProfile) { _, _ in openLink() }
        .onChange(of: links.query, initial: true) { _, query in if query != nil { tab = .search; selection = .search } }
    }
    /// A page asked for from outside. It waits while the app asks who is watching.
    private func openLink() {
        guard let page = links.page, !store.choosingProfile else { return }
        links.page = nil
        tab = .home; selection = .home
        Task { // after a new profile has started Home again
            switch page { case .title(let post): home.append(post); case .route(let route): home.append(route) }
        }
    }
    private func navigation(_ destination: Destination) -> some View {
        stack(destination) {
            Group {
                switch destination {
                case .home: HomeView()
                case .browse: BrowseView()
                case .search: SearchView()
                case .tv: TVRemoteView()
                case .library: LibraryView()
                case .settings: SettingsView()
                }
            }
            .background(Theme.background)
            .navigationTitle(destination.title(store))
            .navigationDestination(for: Post.self) { DetailView(initial: $0) }
            .navigationDestination(for: Route.self) { $0.page(store) }
            .toolbar {
                if size != .regular && [.home, .browse, .search, .library].contains(destination) {
                    ToolbarItem(placement: .topBarTrailing) {
                        NavigationLink(value: Route.settings) { Image(systemName: "gearshape") }.accessibilityLabel(store.tr("Settings", "تنظیمات"))
                    }
                }
                if destination == .home {
                    ToolbarItem(placement: .topBarLeading) { BrandMark() }
                    ToolbarItem(placement: .topBarTrailing) {
                        NavigationLink(value: Route.ai) { Image(systemName: "sparkles") }.accessibilityLabel(store.tr("AI", "هوش مصنوعی"))
                    }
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
        .safeAreaInset(edge: .bottom, spacing: 0) { if destination != .tv { TVBar() } }
        // Another account or profile starts again from the first page.
        .id(store.viewer)
    }
    /// Home also opens pages asked for from outside, and the TV's pages close when the remote is asked for.
    @ViewBuilder private func stack<Content: View>(_ destination: Destination, @ViewBuilder _ content: () -> Content) -> some View {
        if destination == .home { NavigationStack(path: $home, root: content) } else if destination == .tv { NavigationStack(path: $remote, root: content) } else { NavigationStack(root: content) }
    }
}

/// What comes from outside the pages: a TV that asks to be connected, and links from other apps.
private struct Outside: ViewModifier {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var tv = TVLink.shared
    @ObservedObject private var links = AppLinks.shared
    func body(content: Content) -> some View {
        content
            .overlay(alignment: .bottom) {
                if let name = links.looking {
                    HStack(spacing: 10) { ProgressView(); Text(store.tr("Looking for \(name)…", "جستجوی \(name)…")).font(.subheadline.weight(.medium)).lineLimit(1) }
                        .padding(.horizontal, 18).frame(minHeight: 44).background(.regularMaterial, in: Capsule()).padding(.horizontal, 20).padding(.bottom, 90)
                }
            }
            .overlay(alignment: .top) {
                if let said = tv.said {
                    HStack(spacing: 10) {
                        if tv.pressed { ProgressView() } else { Image(systemName: "tv") }
                        Text(said).font(.subheadline.weight(.medium)).multilineTextAlignment(.leading)
                    }.padding(.horizontal, 18).padding(.vertical, 10).frame(minHeight: 44).background(.regularMaterial, in: RoundedRectangle(cornerRadius: 22)).padding(.horizontal, 20).padding(.top, 54)
                        .transition(.move(edge: .top).combined(with: .opacity)).allowsHitTesting(false)
                }
            }
            .animation(.easeOut(duration: 0.25), value: tv.said)
            .onOpenURL { links.open($0) }
            .alert(store.tr("Connect This TV?", "این تلویزیون وصل شود؟"), isPresented: Binding(get: { tv.offered != nil }, set: { if !$0 { tv.offered = nil } }), presenting: tv.offered) { address in
                Button(store.tr("Connect", "وصل کردن")) { tv.connect(address); tv.remote = true }
                Button(store.tr("Cancel", "لغو"), role: .cancel) {}
            } message: { address in
                Text(store.tr("The 30nama app on the TV at \(address.host). You can then play titles there, use this device as its remote and keep your history the same on both.",
                              "برنامه 30nama در تلویزیون با نشانی \(address.host). بعد از آن می‌توانید عنوان‌ها را آنجا پخش کنید، از این دستگاه به جای کنترل استفاده کنید و سابقهٔ تماشا در هر دو یکی می‌ماند."))
            }
    }
}

/// The logo. A tap syncs with the TV.
struct BrandMark: View {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var tv = TVLink.shared
    var body: some View {
        Button { tv.syncNow() } label: {
            Image("Brand").resizable().scaledToFit().frame(width: 44, height: 44).scaleEffect(tv.pressed ? 0.84 : 1).contentShape(Rectangle())
                .animation(tv.pressed ? .easeInOut(duration: 0.45).repeatForever() : .easeOut(duration: 0.2), value: tv.pressed)
        }.buttonStyle(.plain).sensoryFeedback(.impact, trigger: tv.pressed) { _, now in now }
            .accessibilityLabel("30nama").accessibilityHint(store.tr("Syncs with the TV", "با تلویزیون همگام می‌کند"))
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
