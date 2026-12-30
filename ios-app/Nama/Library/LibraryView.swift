import SwiftUI

/// Everything finished or marked as watched, the ones you liked first.
struct WatchedView: View {
    @EnvironmentObject private var store: AppStore
    var body: some View {
        ScrollView {
            PosterGrid(posts: store.watchAgain, own: true).padding(.vertical)
            if store.watchAgain.isEmpty { EmptyViewMessage(text: store.tr("Nothing here yet", "هنوز موردی وجود ندارد")) }
        }
        .background(Theme.background)
        .navigationTitle(store.tr("Watch Again", "تماشای دوباره"))
    }
}

struct LibraryView: View {
    @EnvironmentObject private var store: AppStore
    @State private var group = "watchlist"
    @State private var records: [ProgressRecord] = []
    @State private var error: String?
    var body: some View {
        VStack {
            Picker(store.tr("My List", "فهرست من"), selection: $group) {
                Text(store.tr("Watchlist", "تماشا")).tag("watchlist")
                Text(store.tr("Favorites", "علاقه‌ها")).tag("favorite")
                Text(store.tr("Continue", "ادامه")).tag("continue")
                Text(store.tr("History", "تاریخچه")).tag("history")
            }.pickerStyle(.segmented).padding(.horizontal)
            if group == "history" || group == "continue" {
                List {
                    if let error { Text(error).foregroundStyle(.secondary) }
                    ForEach(group == "history" ? store.data.history.values.sorted { $0.updated > $1.updated } : records) { record in
                        NavigationLink(value: record.post) {
                            HStack {
                                Artwork(url: record.post.poster, title: record.post.title.value(store.fa)).frame(width: 55, height: 82).clipShape(RoundedRectangle(cornerRadius: 5))
                                VStack(alignment: .leading, spacing: 8) {
                                    Text(record.post.title.value(store.fa)).font(.headline)
                                    if !record.episode.isEmpty { Text("S\(record.season) · E\(record.episode)").font(.caption).foregroundStyle(.secondary) }
                                    ProgressView(value: record.fraction)
                                }
                            }
                        }.swipeActions {
                            if group == "continue" {
                                Button(role: .destructive) { Task { await remove(record) } } label: { Label(store.tr("Dismiss", "حذف"), systemImage: "trash") }
                            }
                        }
                    }
                    if (group == "history" ? store.data.history.isEmpty : records.isEmpty) {
                        EmptyViewMessage(text: store.tr("Nothing here yet", "هنوز موردی وجود ندارد"))
                    }
                }.scrollContentBackground(.hidden).refreshable { await load() }
            } else if store.onDeviceOnly {
                let posts = store.data.lists?[group] ?? []
                ScrollView {
                    PosterGrid(posts: posts, own: true).padding(.vertical)
                    if posts.isEmpty { EmptyViewMessage(text: store.tr("Nothing here yet", "هنوز موردی وجود ندارد")) }
                }
            } else if store.signedIn {
                PagedPosts(action: "user_list", fields: ["action": "list", "group": group, "orderby": "add_list", "order": "DESC"], own: true)
                    .id(group + store.viewer)
            } else {
                VStack(spacing: 20) {
                    EmptyViewMessage(text: store.tr("Sign in to see your library", "برای دیدن فهرست وارد شوید"), icon: "bookmark")
                    Button(store.tr("Sign In", "ورود")) { store.loginPresented = true }.buttonStyle(.borderedProminent)
                }
                Spacer()
            }
        }.toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                NavigationLink(value: Route.downloads) {
                    Label(store.tr("Downloads", "دانلودها"), systemImage: "arrow.down.circle")
                }.accessibilityLabel(store.tr("Downloads", "دانلودها"))
            }
        }.task(id: group + store.viewer) { await load() }
        .onChange(of: store.data.dismissed) { _, gone in records.removeAll { gone.contains($0.id) } }
    }
    private func load() async {
        guard group == "continue" else { return }
        error = nil
        do {
            if store.signedIn { records = store.continueWatching(try await store.request("continue_watching")) }
            else { records = store.data.history.values.filter { !$0.finished }.sorted { $0.updated > $1.updated } }
        } catch {
            records = store.data.history.values.filter { !$0.finished }.sorted { $0.updated > $1.updated }
            self.error = error.localizedDescription
        }
    }
    private func remove(_ record: ProgressRecord) async {
        records.removeAll { $0.id == record.id }
        do { try await store.dismiss(record.post) }
        catch { self.error = error.localizedDescription }
    }
}
