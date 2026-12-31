import SwiftUI

struct SettingsView: View {
    @EnvironmentObject private var store: AppStore
    @AppStorage("subtitle-language") private var subtitle = "off"
    @AppStorage("subtitle-size") private var size = 22.0
    @AppStorage("subtitle-color") private var color = "white"
    @AppStorage("subtitle-brightness") private var brightness = 1.0
    @AppStorage(StartQuality.key) private var startQuality = StartQuality.highest.rawValue
    @AppStorage("autoplay") private var autoplay = true
    @AppStorage("auto-skip") private var autoSkip = false
    @AppStorage("preferred-audio-mix") private var preferredMix = "auto"
    @AppStorage("download-wifi-only") private var wifiOnly = true
    @AppStorage("reduce-motion") private var reduceMotion = false
    @AppStorage("player-engine") private var engine = "auto"
    @State private var confirm = false
    var body: some View {
        Form {
            Section(store.tr("Account", "حساب کاربری")) {
                if let account = store.session?.account {
                    if !account.name.isEmpty { Text(account.name).font(.headline) }
                    if !account.email.isEmpty { Text(account.email).foregroundStyle(.secondary) }
                    if !account.type.isEmpty { LabeledContent(store.tr("Account", "حساب"), value: account.type) }
                    if !account.expires.isEmpty { LabeledContent(store.tr("Expires", "انقضا"), value: account.expires) }
                    Button { store.choosingProfile = true } label: {
                        LabeledContent(store.tr("Switch Profile", "تغییر پروفایل"), value: store.profile.name)
                    }
                    if let error = store.accountError {
                        Text(error).foregroundStyle(.secondary)
                        Button(store.tr("Retry", "تلاش دوباره")) { Task { await store.validateAccount() } }
                    }
                    Button(store.tr("Sign Out", "خروج"), role: .destructive) { confirm = true }
                } else { Button(store.tr("Sign In", "ورود")) { store.loginPresented = true } }
            }
            Section(store.tr("Suggestions", "پیشنهادها")) {
                NavigationLink(value: Route.taste) { Label(store.tr("Your Taste", "سلیقه شما"), systemImage: "hand.thumbsup") }
                NavigationLink(value: Route.ai) { Label(store.tr("AI", "هوش مصنوعی"), systemImage: "sparkles") }
            }
            Section(store.tr("TV", "تلویزیون")) {
                NavigationLink(value: Route.tv) { Label(store.tr("TV Connection and Sync", "اتصال و همگام‌سازی تلویزیون"), systemImage: "tv") }
            }
            Section(store.tr("Appearance", "نمایش")) {
                Picker(store.tr("Language", "زبان"), selection: $store.language) {
                    Text("English").tag("en"); Text("فارسی").tag("fa")
                }
                Toggle(store.tr("Reduce Motion", "کاهش حرکت"), isOn: $reduceMotion)
            }
            Section {
                Picker(store.tr("Player", "پخش‌کننده"), selection: $engine) {
                    Text(store.tr("Auto (AVPlayer / VLC)", "خودکار (AVPlayer / VLC)")).tag("auto")
                    Text(store.tr("Prefer AVPlayer", "ترجیح AVPlayer")).tag("native")
                    Text(store.tr("Prefer VLC", "ترجیح VLC")).tag("vlc")
                }
                Toggle(store.tr("Next Episode Autoplay", "پخش خودکار قسمت بعد"), isOn: $autoplay)
                Toggle(store.tr("Automatically Skip Intro and Recap", "رد کردن خودکار مقدمه و خلاصه"), isOn: $autoSkip)
                Picker(store.tr("Preferred Audio Mix", "میکس صدای دلخواه"), selection: $preferredMix) {
                    Text(store.tr("Auto", "خودکار")).tag("auto")
                    ForEach(AudioMix.allCases, id: \.rawValue) { Text($0.label).tag($0.rawValue) }
                }
                Picker(store.tr("Starting Quality", "کیفیت شروع پخش"), selection: $startQuality) {
                    ForEach(StartQuality.allCases, id: \.rawValue) { Text($0.name(store)).tag($0.rawValue) }
                }
            } header: { Text(store.tr("Playback", "پخش")) } footer: {
                Text(store.tr("Every title starts with this quality. Auto lets a stream follow your internet speed. You can still change it while watching.",
                              "همهٔ عنوان‌ها با این کیفیت شروع می‌شوند. «خودکار» کیفیت پخش آنلاین را با سرعت اینترنت هماهنگ می‌کند. هنگام تماشا هم می‌توانید عوضش کنید."))
            }
            Section(store.tr("Subtitles", "زیرنویس")) {
                Picker(store.tr("Default Language", "زبان پیش‌فرض"), selection: $subtitle) {
                    Text(store.tr("Off", "خاموش")).tag("off"); Text("English").tag("en"); Text("فارسی").tag("fa")
                }
                Picker(store.tr("Color", "رنگ"), selection: $color) {
                    ForEach(["white", "yellow", "cyan", "green"], id: \.self) { Text($0.capitalized).tag($0) }
                }
                Stepper(store.tr("Size", "اندازه") + " \(Int(size))", value: $size, in: 14...40, step: 2)
                VStack(alignment: .leading) {
                    Text(store.tr("Brightness", "روشنایی"))
                    Slider(value: $brightness, in: 0.1...1, step: 0.1)
                }
            }
            Section(store.tr("Downloads", "دانلودها")) {
                NavigationLink(value: Route.downloads) { Label(store.tr("Manage Downloads", "مدیریت دانلودها"), systemImage: "arrow.down.circle") }
                Toggle(store.tr("Wi-Fi only", "فقط وای‌فای"), isOn: $wifiOnly)
            }
            Section(store.tr("Storage", "ذخیره‌سازی")) {
                Button(store.tr("Clear Response & Image Cache", "پاک کردن حافظه موقت")) {
                    Task { await store.provider.clearCache(); await ImageRepository.shared.clear() }
                }
                Button(store.tr("Clear Recent Searches", "پاک کردن جستجوهای اخیر")) { store.clearSearches() }
                if let error = store.persistenceError { Text(error).foregroundStyle(.secondary) }
            }
            Section(store.tr("About", "درباره")) {
                LabeledContent("30nama", value: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0.0")
                Text(store.tr("Based on 30nama-tizenos by Rebin Sharifi and 30nama-apps by thesaikodelik (MIT). Skip Intro contains data from IntroDB (introdb.app), and uses TheIntroDB.",
                              "بر اساس 30nama-tizenos و 30nama-apps (MIT). زمان تیتراژها شامل داده‌های IntroDB (introdb.app) و TheIntroDB است."))
                    .font(.footnote).foregroundStyle(.secondary)
            }
        }
        .scrollContentBackground(.hidden)
        .confirmationDialog(store.tr("Sign out of 30nama?", "از حساب خارج شوید؟"), isPresented: $confirm) {
            Button(store.tr("Sign Out", "خروج"), role: .destructive) { Task { await store.logout() } }
        }
    }
}
