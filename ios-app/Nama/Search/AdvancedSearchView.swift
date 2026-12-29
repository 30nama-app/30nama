import SwiftUI

struct CatalogueFilters {
    struct Choice: Identifiable {
        let id: String
        let name: String
    }
    let genres: [Choice]
    let types: [Choice]
    let countries: [Choice]
    let languages: [Choice]
    let scores: [Choice]
    let decades: [Int]

    init(_ dto: JSONValue) {
        func choices(_ key: String) -> [Choice] {
            var seen = Set<String>()
            return dto[key].array.compactMap { value in
                let id = value.object.isEmpty ? value.text : value["value"].text
                let name = value.object.isEmpty ? value.text : value["name"].text
                guard !id.isEmpty, seen.insert(id).inserted else { return nil }
                return Choice(id: id, name: name.nilIfEmpty ?? id)
            }
        }
        genres = choices("genre")
        types = choices("type").filter { $0.id != "movie_anime" }
        countries = choices("country")
        languages = choices("language")
        scores = choices("imdb_rate").filter { (Double($0.id) ?? 0) > 0 }
        let upper = dto["max_year"].int
        let current = Calendar(identifier: .gregorian).component(.year, from: Date())
        let newest = (upper > 0 ? min(upper, current + 10) : current) / 10 * 10
        let lower = dto["min_year"].int
        let oldest = min(newest, max(1950, lower / 10 * 10))
        decades = Array(stride(from: newest, through: oldest, by: -10))
    }
}

struct CatalogueQuery {
    var genre = ""
    var type = ""
    var country = ""
    var language = ""
    var score = ""
    var decade = 0
    var sort = "relevant"
    /// "all" for every main award. Award lists are the app's own, so 30nama's country, language and order do not apply.
    var award = ""
    var awardYear = 0
    var winners = false

    var route: Route {
        guard !award.isEmpty else { return .results(request) }
        return .award(AwardQuery(award: award == "all" ? "" : award, year: awardYear, winners: winners, type: type, genre: genre,
                                 score: Double(score) ?? 0, decade: awardYear > 0 ? 0 : decade))
    }
    var request: [String: String] {
        // The API expects type and genre as arrays; a scalar type can be ignored.
        var fields: [String: Any] = [:]
        if !genre.isEmpty { fields["genre"] = [genre] }
        if !type.isEmpty { fields["type"] = [type] }
        if !country.isEmpty { fields["country"] = country }
        if !language.isEmpty { fields["language"] = language }
        if let rating = Double(score), rating > 0 { fields["imdb_rate"] = rating }
        if decade > 0 {
            fields["min_year"] = String(decade)
            fields["max_year"] = String(decade + 9)
        }
        let data = try? JSONSerialization.data(withJSONObject: fields, options: [.sortedKeys])
        let parameters = data.flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
        return ["parameters": parameters, "orderby": sort, "order": "DESC"]
    }
}

struct AdvancedSearchView: View {
    @EnvironmentObject private var store: AppStore
    @State private var filters: CatalogueFilters?
    @State private var query = CatalogueQuery()
    @State private var problem: String?
    @State private var refresh = UUID()

    var body: some View {
        Form {
            if let problem { RetryView(message: problem) { refresh = UUID() } }
            else if let filters {
                Section {
                    Picker(store.tr("Award", "جایزه"), selection: $query.award) {
                        Text(store.tr("Any", "همه")).tag("")
                        Text(store.tr("All Main Awards", "همه جوایز اصلی")).tag("all")
                        ForEach(Catalogue.shared.ceremonies) { ceremony in
                            Section(store.fa ? ceremony.fa : ceremony.en) {
                                ForEach(Catalogue.shared.awards(ceremony.id)) { Text(store.fa ? $0.fa : $0.en).tag($0.id) }
                            }
                        }
                    }.onChange(of: query.award) { _, _ in query.awardYear = 0 }
                    if !query.award.isEmpty {
                        Picker(store.tr("Award Year", "سال جایزه"), selection: $query.awardYear) {
                            Text(store.tr("Any", "همه")).tag(0)
                            ForEach(News.shared.years(query.award == "all" ? "" : query.award), id: \.self) { Text(String($0)).tag($0) }
                        }
                        Toggle(store.tr("Winners only", "فقط برندگان"), isOn: $query.winners)
                    }
                } header: { Text(store.tr("Awards", "جوایز")) }
                Section(store.tr("Filters", "فیلترها")) {
                    picker(store.tr("Type", "نوع"), values: filters.types, selection: $query.type)
                    picker(store.tr("Genre", "ژانر"), values: filters.genres, selection: $query.genre)
                    if query.award.isEmpty {
                        picker(store.tr("Country", "کشور"), values: filters.countries, selection: $query.country)
                        picker(store.tr("Language", "زبان"), values: filters.languages, selection: $query.language)
                    }
                    picker(store.tr("IMDb Rating", "امتیاز IMDb"), values: filters.scores, selection: $query.score)
                    if query.awardYear == 0 { Picker(store.tr("Decade", "دهه"), selection: $query.decade) {
                        Text(store.tr("Any", "همه")).tag(0)
                        ForEach(filters.decades, id: \.self) { Text(String($0) + "–" + String($0+9)).tag($0) }
                    } }
                }
                Section {
                    if query.award.isEmpty { Picker(store.tr("Sort", "مرتب‌سازی"), selection: $query.sort) {
                        Text(store.tr("Relevant", "مرتبط")).tag("relevant")
                        Text(store.tr("Updated", "به‌روز شده")).tag("update")
                        Text(store.tr("Release Year", "سال ساخت")).tag("year")
                        Text(store.tr("IMDb Rating", "امتیاز IMDb")).tag("imdb-rate")
                        Text(store.tr("Popular", "محبوب‌ترین")).tag("favorite")
                    } }
                    NavigationLink(value: query.route) { Label(store.tr("Find Titles", "جستجوی عناوین"), systemImage: "magnifyingglass") }
                    Button(store.tr("Reset Filters", "بازنشانی فیلترها")) { query = CatalogueQuery() }
                }
            } else { ProgressView().frame(maxWidth: .infinity) }
        }
        .navigationTitle(store.tr("Advanced Search", "جستجوی پیشرفته"))
        .task(id: refresh) {
            problem = nil
            do {
                let value = try await store.request("advanced_search_parameters", ttl: 21600)
                try Task.checkCancellation()
                filters = CatalogueFilters(value)
            } catch is CancellationError {} catch { problem = error.localizedDescription }
        }
    }

    @ViewBuilder private func picker(_ title: String, values: [CatalogueFilters.Choice], selection: Binding<String>) -> some View {
        if !values.isEmpty {
            Picker(title, selection: selection) {
                Text(store.tr("Any", "همه")).tag("")
                ForEach(values) { Text(store.genreHidden($0.id) ? $0.name + store.tr(" (hidden)", " (پنهان)") : $0.name).tag($0.id) }
            }
        }
    }
}
