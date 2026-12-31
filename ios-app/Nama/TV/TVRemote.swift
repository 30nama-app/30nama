import SwiftUI

/// The TV on the phone, all in one place: turning it on and off, what it plays, titles to play there, and the buttons of its own remote.
struct TVRemoteView: View {
    private enum Side { case titles, buttons }
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var tv = TVLink.shared
    @State private var scrub: Double?
    @State private var side = Side.titles
    /// Titles are described to AI instead of searched by name.
    @State private var asking = false
    /// "Watch Here": the film goes on on this device.
    @State private var here: PlaybackRequest?

    var body: some View {
        ScrollView {
            VStack(spacing: 22) {
                if !tv.connected { ConnectTV().padding(.horizontal, 20) }
                else {
                    VStack(spacing: 14) {
                        PowerCard()
                        status
                        if tv.power == true && tv.samsung && tv.state?.open == true {
                            Picker(store.tr("Show", "نمایش"), selection: $side) {
                                Text(tv.state?.play == nil ? store.tr("Titles", "عنوان‌ها") : store.tr("Playing", "در حال پخش")).tag(Side.titles)
                                Text(store.tr("Buttons", "دکمه‌ها")).tag(Side.buttons)
                            }.pickerStyle(.segmented)
                        }
                    }.padding(.horizontal, 20).frame(maxWidth: 560)
                    content
                }
            }.padding(.vertical, 16).frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .navigationBarTitleDisplayMode(.inline) // the buttons need the room
        .toolbar {
            if tv.connected {
                ToolbarItem(placement: .topBarTrailing) {
                    NavigationLink(value: Route.tv) { Image(systemName: "gearshape") }.accessibilityLabel(store.tr("TV Settings", "تنظیمات تلویزیون"))
                }
            }
        }
        .animation(.easeOut(duration: 0.2), value: tv.step)
        .animation(.easeOut(duration: 0.2), value: tv.power)
        .onAppear { tv.remote = true }
        .onDisappear { tv.remote = false }
        .fullScreenCover(item: $here) { request in PlayerView(request: request, store: store) { here = nil }.environmentObject(store) }
    }

    @ViewBuilder private var content: some View {
        if let state = tv.state, state.open {
            if side == .buttons && tv.samsung { TVButtons().padding(.horizontal, 20) }
            else {
                if !state.who.isEmpty { people(state.who).padding(.horizontal, 20) }
                else {
                    if let film = state.play { playing(film, state).padding(.horizontal, 20).frame(maxWidth: 560) }
                    else if let last = state.last { resume(last).padding(.horizontal, 20).frame(maxWidth: 560) }
                    TVTitles(playing: state.play != nil, asking: $asking)
                }
            }
        } else if tv.power == true {
            if tv.step == nil {
                Button(action: open) {
                    Label(store.tr("Open 30nama", "باز کردن 30nama"), systemImage: "play.tv").font(.headline).frame(maxWidth: .infinity, minHeight: 52)
                }.buttonStyle(.borderedProminent).padding(.horizontal, 20).frame(maxWidth: 560)
            }
            if tv.samsung { TVButtons().padding(.horizontal, 20) }
        } else if tv.power == false && tv.step == nil {
            Button(action: open) {
                VStack(spacing: 14) {
                    Image(systemName: "power").font(.system(size: 46, weight: .medium)).foregroundStyle(.white).frame(width: 118, height: 118).background(Theme.red, in: Circle())
                    Text(store.tr("Turn On and Open 30nama", "روشن کردن و باز کردن 30nama")).font(.headline)
                }.padding(.top, 34).contentShape(Rectangle())
            }.buttonStyle(.plain)
            // Without the TV's permission it can only be woken, which works for a while after it was turned off.
            if tv.samsung && !tv.allowed {
                Text(store.tr("The TV has not allowed this phone yet. Turn it on with its own remote and open this page: you can allow it here.",
                              "تلویزیون هنوز به این گوشی اجازه نداده است. با کنترل خودش روشنش کنید و همین صفحه را باز کنید تا بتوانید اجازه بگیرید."))
                    .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center).padding(.horizontal, 36)
            }
        }
    }
    private func open() { tv.run(store.tr("Opening 30nama on the TV", "باز کردن 30nama در تلویزیون")) { try await tv.bring() } }

    @ViewBuilder private var status: some View {
        if let step = tv.step {
            HStack(spacing: 12) { ProgressView(); Text(step + "…").font(.subheadline.weight(.medium)); Spacer(minLength: 0) }
                .padding(14).background(Theme.card, in: RoundedRectangle(cornerRadius: 12))
        } else if let problem = tv.problem {
            Label(problem, systemImage: "exclamationmark.circle").font(.subheadline).foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading).padding(14).background(Theme.card, in: RoundedRectangle(cornerRadius: 12))
        }
    }
    private func people(_ people: [TVState.Person]) -> some View {
        VStack(spacing: 18) {
            Text(store.tr("Who Is Watching?", "چه کسی تماشا می‌کند؟")).font(.title2.bold())
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 96, maximum: 130), spacing: 16)], spacing: 20) {
                ForEach(people) { person in
                    Button { tv.press("who", id: person.id) } label: {
                        VStack(spacing: 8) {
                            ProfileFace(profile: Profile(id: person.id, name: person.name, color: person.color), size: 88)
                            Text(person.name).font(.subheadline).lineLimit(1)
                        }
                    }.buttonStyle(.plain)
                }
            }
        }
    }
    private func resume(_ last: TVState.Last) -> some View {
        Button { tv.run(store.tr("Continuing on the TV", "ادامه در تلویزیون")) { try await tv.resumeLast() } } label: {
            HStack(spacing: 14) {
                Artwork(url: last.picture).frame(width: 64, height: 96).clipShape(RoundedRectangle(cornerRadius: 8))
                VStack(alignment: .leading, spacing: 4) {
                    Text(store.tr("Continue on the TV", "ادامه در تلویزیون")).font(.caption.weight(.semibold)).foregroundStyle(Theme.red)
                    Text(last.name).font(.headline).lineLimit(2).multilineTextAlignment(.leading)
                    Text([last.sub, last.left > 0 ? store.tr("\(last.left) min left", "\(last.left) دقیقه مانده") : ""].filter { !$0.isEmpty }.joined(separator: " · "))
                        .font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Image(systemName: "play.fill").foregroundStyle(.white).frame(width: 48, height: 48).background(Theme.red, in: Circle())
            }.padding(14).background(Theme.card, in: RoundedRectangle(cornerRadius: 16)).contentShape(Rectangle())
        }.buttonStyle(.plain).disabled(tv.step != nil)
    }
    private func playing(_ film: TVState.Film, _ state: TVState) -> some View {
        VStack(spacing: 20) {
            HStack(spacing: 16) {
                Artwork(url: film.picture).frame(width: 92, height: 138).clipShape(RoundedRectangle(cornerRadius: 10)).shadow(color: .black.opacity(0.5), radius: 12, y: 6)
                VStack(alignment: .leading, spacing: 6) {
                    Text(film.name).font(.title2.bold()).lineLimit(3)
                    if !film.sub.isEmpty && film.broken.isEmpty { Text(film.sub).font(.subheadline).foregroundStyle(.secondary).lineLimit(2) }
                    if film.loading { Label(store.tr("Loading on the TV", "در حال بارگیری در تلویزیون"), systemImage: "hourglass").font(.footnote).foregroundStyle(.secondary) }
                }
                Spacer(minLength: 0)
            }
            if film.broken.isEmpty { controls(film, state) } else { broken(film) }
            HStack(spacing: 10) { buttons(film, state) }
            if tv.samsung { VolumeRow() }
            if !film.subtitles.isEmpty && film.broken.isEmpty {
                Picker(store.tr("Subtitles", "زیرنویس"), selection: Binding(get: { film.subtitle }, set: { tv.press("sub", id: $0) })) {
                    Text(store.tr("Subtitles Off", "بدون زیرنویس")).tag("off")
                    ForEach(film.subtitles, id: \.self) { Text($0 == "fa" ? "فارسی" : "English").tag($0) }
                }.pickerStyle(.segmented)
                if film.subtitle != "off", let look = film.look { SubtitleLook(look: look) }
            }
        }
        .sensoryFeedback(.impact(weight: .light), trigger: film.paused)
    }
    @ViewBuilder private func controls(_ film: TVState.Film, _ state: TVState) -> some View {
        TimelineView(.periodic(from: .now, by: 0.5)) { context in
            SeekBar(time: state.time(at: context.date), length: film.duration, scrub: $scrub) { tv.press("seek", time: $0.rounded()) } step: { tv.skip($0) }
        }
        HStack(spacing: 34) {
            round("gobackward.10", store.tr("Back 10 seconds", "۱۰ ثانیه عقب")) { tv.skip(-10) }
            Button { tv.press("toggle") } label: {
                Group {
                    if film.loading { ProgressView().tint(.black) } else { Image(systemName: film.paused ? "play.fill" : "pause.fill").font(.system(size: 30)) }
                }.foregroundStyle(.black).frame(width: 78, height: 78).background(.white, in: Circle())
            }.disabled(film.loading).accessibilityLabel(film.paused ? store.tr("Play", "پخش") : store.tr("Pause", "مکث"))
            round("goforward.10", store.tr("Forward 10 seconds", "۱۰ ثانیه جلو")) { tv.skip(10) }
        }.buttonStyle(.plain).environment(\.layoutDirection, .leftToRight)
        if !film.skip.isEmpty {
            Button(film.skip) { tv.press("skip") }.buttonStyle(.borderedProminent)
        }
    }
    /// None of its files plays on the TV. This phone can often play them, because it does not depend on the TV's hardware.
    private func broken(_ film: TVState.Film) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Label(film.broken, systemImage: "exclamationmark.triangle.fill").font(.subheadline)
            Button { tv.press("toggle") } label: { Label(store.tr("Try Again", "دوباره"), systemImage: "arrow.clockwise").frame(maxWidth: .infinity, minHeight: 34) }.buttonStyle(.borderedProminent)
        }.padding(16).frame(maxWidth: .infinity, alignment: .leading).background(Theme.card, in: RoundedRectangle(cornerRadius: 14))
    }
    @ViewBuilder private func buttons(_ film: TVState.Film, _ state: TVState) -> some View {
        if !film.next.isEmpty { pill(store.tr("Next Episode", "قسمت بعد"), "forward.end.fill") { tv.press("next") } }
        pill(store.tr("Watch Here", "تماشا اینجا"), UIDevice.current.userInterfaceIdiom == .pad ? "ipad" : "iphone") { watchHere(film, state) }.disabled(tv.step != nil || film.loading)
        pill(store.tr("Stop", "پایان"), "stop.fill") { tv.press("stop") }
    }
    private func pill(_ title: String, _ icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: icon).font(.body.weight(.semibold)).frame(height: 20)
                Text(title).font(.caption.weight(.semibold)).lineLimit(1).minimumScaleFactor(0.7)
            }.padding(.horizontal, 6).padding(.vertical, 11).frame(maxWidth: .infinity)
                .background(.white.opacity(0.12), in: RoundedRectangle(cornerRadius: 14)).contentShape(RoundedRectangle(cornerRadius: 14))
        }.buttonStyle(.plain)
    }
    /// Held down, it goes on jumping.
    private func round(_ icon: String, _ label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: icon).font(.title2).frame(width: 60, height: 60).background(.white.opacity(0.12), in: Circle()) }
            .buttonRepeatBehavior(.enabled).accessibilityLabel(label)
    }
    /// The other way round: the film goes on here, at the same second, and stops on the TV.
    private func watchHere(_ film: TVState.Film, _ state: TVState) {
        tv.run(store.tr("Bringing it to this device", "آوردن به این دستگاه")) {
            let value = try await store.request("single", ["post_id": film.id], ttl: 600)
            guard let post = Post(value) else { throw ProviderError.unavailable }
            let catalogue = try await store.playback(post)
            guard !catalogue.episodes.isEmpty else { throw ProviderError.noPlaybackSources }
            let index = film.episode.isEmpty ? 0 : catalogue.episodes.firstIndex {
                Episode.sameNumber($0.number, film.episode) && $0.season == Episode.seasonNumber(film.season)
            }
            guard let index else { throw ProviderError.noPlaybackSources }
            // A film that never opened on the TV has no second there; then this device's own place counts.
            let time = film.duration > 0 ? (tv.state ?? state).time(at: Date()) : store.place(post, catalogue.episodes[index])
            try? await tv.send(["do": "stop"])
            here = PlaybackRequest(post: post, catalogue: catalogue, index: index, position: time)
        }
    }
}

/// What the TV is doing, and its power button.
private struct PowerCard: View {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var tv = TVLink.shared
    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: tv.power == true ? "tv.fill" : "tv").font(.title2).foregroundStyle(tv.power == true ? Theme.red : .secondary).frame(width: 34)
            VStack(alignment: .leading, spacing: 2) {
                Text(store.tr("Your TV", "تلویزیون شما")).font(.headline)
                Text(words).font(.subheadline).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            if tv.power == true && tv.samsung {
                Button {
                    if tv.allowed { tv.run(store.tr("Turning off the TV", "خاموش کردن تلویزیون")) { try await tv.turnOff() } } else { askTV(store) }
                } label: {
                    Image(systemName: "power").font(.title3.weight(.semibold)).foregroundStyle(Theme.red).frame(width: 46, height: 46).background(.white.opacity(0.1), in: Circle())
                }.buttonStyle(.plain).disabled(tv.step != nil).accessibilityLabel(store.tr("Turn Off the TV", "خاموش کردن تلویزیون"))
            }
        }.padding(14).background(Theme.card, in: RoundedRectangle(cornerRadius: 16))
    }
    private var words: String {
        guard let power = tv.power else { return store.tr("Looking for it…", "در حال جستجو…") }
        guard power else { return store.tr("Off, or not on this Wi-Fi", "خاموش است یا در این وای‌فای نیست") }
        guard let state = tv.state, state.open else { return store.tr("On · 30nama is closed", "روشن · 30nama بسته است") }
        guard let film = state.play else { return store.tr("On · 30nama is open", "روشن · 30nama باز است") }
        return !film.broken.isEmpty ? store.tr("This title did not open", "این عنوان باز نشد") : film.paused ? store.tr("Paused", "مکث شده") : store.tr("Playing", "در حال پخش")
    }
}

@MainActor private func askTV(_ store: AppStore) {
    let tv = TVLink.shared
    tv.run(store.tr("Choose Allow on the TV", "در تلویزیون «اجازه» را بزنید")) { try await tv.allowPower() }
}

/// Shown instead of the TV's own buttons until the TV has allowed this phone.
private struct AllowCard: View {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var tv = TVLink.shared
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(store.tr("Volume, arrows and power need the TV's permission, once.", "صدا، جهت‌ها و خاموش و روشن کردن، یک بار اجازهٔ تلویزیون را لازم دارند.")).font(.subheadline)
            Button { askTV(store) } label: { Text(store.tr("Allow This Phone", "اجازه گرفتن از تلویزیون")).frame(maxWidth: .infinity, minHeight: 34) }.buttonStyle(.borderedProminent).disabled(tv.step != nil)
        }.padding(16).background(Theme.card, in: RoundedRectangle(cornerRadius: 16))
    }
}

private struct VolumeRow: View {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var tv = TVLink.shared
    var body: some View {
        if tv.allowed {
            HStack(spacing: 0) {
                key("speaker.slash.fill", store.tr("Mute", "بی‌صدا"), "KEY_MUTE", held: false)
                Divider().frame(height: 26)
                key("speaker.minus.fill", store.tr("Volume Down", "کم کردن صدا"), "KEY_VOLDOWN", held: true)
                Divider().frame(height: 26)
                key("speaker.plus.fill", store.tr("Volume Up", "زیاد کردن صدا"), "KEY_VOLUP", held: true)
            }.background(.white.opacity(0.12), in: Capsule()).environment(\.layoutDirection, .leftToRight)
        } else { AllowCard() }
    }
    private func key(_ icon: String, _ label: String, _ name: String, held: Bool) -> some View {
        Button { tv.button(name) } label: { Image(systemName: icon).font(.title3).frame(maxWidth: .infinity, minHeight: 52).contentShape(Rectangle()) }
            .buttonStyle(.plain).buttonRepeatBehavior(held ? .enabled : .disabled).accessibilityLabel(label)
    }
}

/// Timing, size, color and brightness of the subtitles on the TV. Folded away until it is asked for.
private struct SubtitleLook: View {
    let look: TVState.Look
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var tv = TVLink.shared
    @State private var open = false
    var body: some View {
        VStack(spacing: 0) {
            Button { withAnimation(.snappy) { open.toggle() } } label: {
                HStack {
                    Label(store.tr("Subtitle Options", "تنظیم زیرنویس"), systemImage: "textformat.size")
                    Spacer()
                    Image(systemName: "chevron.down").font(.footnote.weight(.semibold)).foregroundStyle(.secondary).rotationEffect(.degrees(open ? 180 : 0))
                }.font(.subheadline.weight(.semibold)).padding(.horizontal, 16).frame(minHeight: 50).contentShape(Rectangle())
            }.buttonStyle(.plain).accessibilityValue(open ? store.tr("Open", "باز") : store.tr("Closed", "بسته"))
            if open {
                VStack(spacing: 16) {
                    row(store.tr("Timing", "زمان")) {
                        HStack(spacing: 0) {
                            step("minus", store.tr("Subtitles Sooner", "زیرنویس زودتر")) { $0.later = near($0.later - 0.5) }
                            Button { tv.dress { $0.later = 0 } } label: {
                                Text((look.later > 0 ? "+" : "") + String(format: "%.1f s", look.later)).monospacedDigit().frame(maxWidth: .infinity, minHeight: 40).contentShape(Rectangle())
                            }.accessibilityHint(store.tr("Back to the original timing", "بازگشت به زمان اصلی"))
                            step("plus", store.tr("Subtitles Later", "زیرنویس دیرتر")) { $0.later = near($0.later + 0.5) }
                        }.buttonStyle(.plain).background(.white.opacity(0.1), in: Capsule()).environment(\.layoutDirection, .leftToRight)
                    }
                    row(store.tr("Size", "اندازه")) {
                        Picker(store.tr("Size", "اندازه"), selection: Binding(get: { look.size }, set: { new in tv.dress { $0.size = new } })) {
                            Text(store.tr("Small", "کوچک")).tag(38); Text(store.tr("Medium", "متوسط")).tag(46); Text(store.tr("Large", "بزرگ")).tag(54)
                        }.pickerStyle(.segmented)
                    }
                    row(store.tr("Color", "رنگ")) {
                        HStack(spacing: 0) {
                            swatch("#ffffff", store.tr("White", "سفید")); swatch("#ffeb3b", store.tr("Yellow", "زرد"))
                            swatch("#4dd0e1", store.tr("Cyan", "فیروزه‌ای")); swatch("#81c784", store.tr("Green", "سبز"))
                        }
                    }
                    row(store.tr("Brightness", "روشنایی")) {
                        Slider(value: Binding(get: { look.light }, set: { new in tv.dress { $0.light = near(new) } }), in: 0.1...1, step: 0.1) { Text(store.tr("Brightness", "روشنایی")) }
                    }
                }.padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 16).transition(.opacity)
            }
        }.background(Theme.card, in: RoundedRectangle(cornerRadius: 14)).clipShape(RoundedRectangle(cornerRadius: 14))
    }
    private func near(_ value: Double) -> Double { (value * 10).rounded() / 10 }
    private func row(_ name: String, @ViewBuilder _ control: () -> some View) -> some View {
        HStack(spacing: 12) { Text(name).font(.subheadline).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.8).frame(width: 84, alignment: .leading); control().frame(maxWidth: .infinity) }
    }
    private func step(_ icon: String, _ label: String, _ change: @escaping (inout TVState.Look) -> Void) -> some View {
        Button { tv.dress(change) } label: { Image(systemName: icon).frame(width: 52, height: 40).contentShape(Rectangle()) }.buttonRepeatBehavior(.enabled).accessibilityLabel(label)
    }
    private func swatch(_ color: String, _ name: String) -> some View {
        Button { tv.dress { $0.color = color } } label: {
            Circle().fill(Profile.tint(color)).frame(width: 26, height: 26).padding(5)
                .overlay { if look.color == color { Circle().strokeBorder(.white, lineWidth: 2) } }
                .frame(maxWidth: .infinity, minHeight: 40).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityLabel(name).accessibilityAddTraits(look.color == color ? .isSelected : [])
    }
}

/// The TV's own remote: arrows, OK, Back, Home and volume. Works in every app on the TV.
private struct TVButtons: View {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var tv = TVLink.shared
    @State private var presses = 0
    var body: some View {
        VStack(spacing: 24) {
            if tv.allowed {
                ZStack {
                    Circle().fill(Theme.card)
                    arrow("chevron.up", store.tr("Up", "بالا"), "KEY_UP", 0, -94)
                    arrow("chevron.down", store.tr("Down", "پایین"), "KEY_DOWN", 0, 94)
                    arrow("chevron.left", store.tr("Left", "چپ"), "KEY_LEFT", -94, 0)
                    arrow("chevron.right", store.tr("Right", "راست"), "KEY_RIGHT", 94, 0)
                    Button { press("KEY_ENTER") } label: { Text("OK").font(.title3.bold()).frame(width: 96, height: 96).background(.white.opacity(0.14), in: Circle()) }.buttonStyle(.plain)
                }.frame(width: 272, height: 272).environment(\.layoutDirection, .leftToRight)
                HStack(spacing: 14) {
                    wide("arrow.uturn.backward", store.tr("Back", "برگشت"), "KEY_RETURN")
                    wide("house.fill", store.tr("TV Home", "خانهٔ تلویزیون"), "KEY_HOME")
                }
            }
            VolumeRow()
        }.frame(maxWidth: 420).sensoryFeedback(.impact(weight: .light), trigger: presses)
    }
    private func press(_ name: String) { presses += 1; tv.button(name) }
    private func arrow(_ icon: String, _ label: String, _ name: String, _ x: CGFloat, _ y: CGFloat) -> some View {
        Button { press(name) } label: { Image(systemName: icon).font(.title2.weight(.bold)).frame(width: 78, height: 78).contentShape(Circle()) }
            .buttonStyle(.plain).buttonRepeatBehavior(.enabled).accessibilityLabel(label).offset(x: x, y: y)
    }
    private func wide(_ icon: String, _ label: String, _ name: String) -> some View {
        Button { press(name) } label: {
            Label(label, systemImage: icon).font(.subheadline.weight(.semibold)).frame(maxWidth: .infinity, minHeight: 50).background(.white.opacity(0.12), in: Capsule()).contentShape(Capsule())
        }.buttonStyle(.plain)
    }
}

/// A line that can be touched anywhere and pulled to any second. Sliding the finger away from it makes the steps finer.
struct SeekBar: View {
    @EnvironmentObject private var store: AppStore
    let time: Double
    let length: Double
    @Binding var scrub: Double?
    let done: (Double) -> Void
    let step: (Double) -> Void
    @State private var last: CGFloat?
    @State private var fine = false
    var body: some View {
        let at = min(max(0, scrub ?? time), max(1, length)), held = scrub != nil
        VStack(spacing: 6) {
            GeometryReader { box in
                let width = box.size.width, x = width * at / max(1, length)
                ZStack(alignment: .leading) {
                    Capsule().fill(.white.opacity(0.2)).frame(height: held ? 12 : 7)
                    Capsule().fill(Theme.red).frame(width: max(held ? 12 : 7, x), height: held ? 12 : 7)
                    Circle().fill(.white).frame(width: held ? 28 : 18, height: held ? 28 : 18).shadow(color: .black.opacity(0.4), radius: 4).offset(x: x - (held ? 14 : 9))
                    if held {
                        Text(clock(at)).font(.title3.bold()).monospacedDigit().fixedSize().padding(.horizontal, 14).padding(.vertical, 7)
                            .background(.white, in: Capsule()).foregroundStyle(.black)
                            .frame(width: 120).offset(x: min(max(0, x - 60), max(0, width - 120)), y: -44)
                    }
                }.frame(maxHeight: .infinity).contentShape(Rectangle().inset(by: -8))
                    .highPriorityGesture(DragGesture(minimumDistance: 0).onChanged { move($0, width, x) }.onEnded(end))
            }.frame(height: 40)
            HStack {
                Text(clock(at)); Spacer()
                if held { Text(fine ? store.tr("Fine steps", "گام‌های ریز") : store.tr("Slide away for finer steps", "برای گام ریزتر انگشت را دور کنید")).lineLimit(1) }
                Spacer(); Text("-" + clock(max(0, length - at)))
            }.font(.caption).monospacedDigit().foregroundStyle(.secondary)
        }
        .opacity(length > 0 ? 1 : 0.4).disabled(length <= 0)
        .environment(\.layoutDirection, .leftToRight)
        .animation(.easeOut(duration: 0.15), value: held)
        .sensoryFeedback(.selection, trigger: held)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(store.tr("Playback position", "موقعیت پخش")).accessibilityValue(clock(at))
        .accessibilityAdjustableAction { step($0 == .increment ? 10 : -10) }
    }
    private func move(_ value: DragGesture.Value, _ width: CGFloat, _ knob: CGFloat) {
        guard length > 0, width > 0 else { return }
        if let last {
            let away = abs(value.translation.height), speed: CGFloat = away > 130 ? 0.1 : away > 60 ? 0.3 : 1
            fine = speed < 1
            scrub = min(max(0, (scrub ?? time) + Double((value.location.x - last) / width * speed) * length), length)
        } else {
            // The knob is taken where it is; anywhere else the line jumps to the finger.
            scrub = abs(value.location.x - knob) < 26 ? time : min(max(0, Double(value.location.x / width) * length), length)
        }
        last = value.location.x
    }
    private func end(_ value: DragGesture.Value) {
        // A finger that only passed over the line to scroll the page has not chosen anything.
        let scrolled = abs(value.translation.height) > 40 && abs(value.translation.width) < 12
        if let scrub, !scrolled { done(min(scrub, max(0, length - 2))) }
        scrub = nil; last = nil; fine = false
    }
}

/// Something to play on the TV: a search by name, a description for AI, and the lists the viewer is most likely to choose from.
private struct TVTitles: View {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var discover = Discover.shared
    let playing: Bool
    @Binding var asking: Bool
    @State private var text = ""
    @State private var found: [Post] = []
    @State private var looking = false
    @State private var problem: String?
    @State private var records: [ProgressRecord] = []
    @FocusState private var typing: Bool
    private var wanted: String { text.trimmingCharacters(in: .whitespacesAndNewlines) }
    var body: some View {
        VStack(alignment: .leading, spacing: asking ? 16 : 24) {
            HStack(spacing: 8) {
                way(store.tr("By Title", "با نام"), "magnifyingglass", on: !asking) { asking = false }
                way(store.tr("Ask AI", "از هوش مصنوعی"), "sparkles", on: asking) { asking = true }
            }.padding(.horizontal, 20).padding(.bottom, asking ? 0 : -10)
            if asking { AskPanel(text: $text, typing: $typing, remote: true).padding(.horizontal, 20) } else { titles }
        }
        .task(id: "\(wanted)-\(asking)-\(store.viewer)") { if !asking { await search() } }
        .onChange(of: store.data.dismissed) { _, gone in records.removeAll { gone.contains($0.id) } }
        .onChange(of: playing) { _, on in if on { typing = false; if !asking { text = "" } } } // found and started
        .task(id: store.viewer) {
            let progress = store.signedIn ? try? await store.request("continue_watching", ttl: 90, retry: false) : nil
            guard !Task.isCancelled else { return }
            records = progress.map(store.continueWatching) ?? store.data.history.values.filter { !$0.finished && !store.data.dismissed.contains($0.id) }.sorted { $0.updated > $1.updated }
        }
    }
    /// One of the two ways to find something.
    private func way(_ name: String, _ icon: String, on: Bool, _ choose: @escaping () -> Void) -> some View {
        Button { withAnimation(.easeOut(duration: 0.2), choose) } label: {
            Label(name, systemImage: icon).font(.subheadline.weight(.semibold)).foregroundStyle(on ? .black : .white).padding(.horizontal, 14).frame(height: 36)
                .background(on ? Color.white : .white.opacity(0.1), in: Capsule()).contentShape(Rectangle().inset(by: -4))
        }.buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
    @ViewBuilder private var titles: some View {
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
                TextField(playing ? store.tr("Play something else on the TV", "پخش چیز دیگری در تلویزیون") : store.tr("Find something to play on the TV", "پیدا کردن عنوانی برای پخش در تلویزیون"), text: $text)
                    .focused($typing).autocorrectionDisabled().submitLabel(.search)
                if !text.isEmpty {
                    Button { text = "" } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary) }.buttonStyle(.plain).accessibilityLabel(store.tr("Clear", "پاک کردن"))
                }
            }.padding(.horizontal, 14).frame(minHeight: 48).background(Theme.card, in: RoundedRectangle(cornerRadius: 14)).padding(.horizontal, 20)
            if !wanted.isEmpty {
                VStack(alignment: .leading, spacing: 14) {
                    ForEach(found, id: \.id) { row($0) }
                    if looking { ProgressView().frame(maxWidth: .infinity) }
                    else if let problem { Text(problem).foregroundStyle(.secondary) }
                    else if found.isEmpty { Text(store.tr("No matching titles", "عنوانی یافت نشد")).foregroundStyle(.secondary) }
                    if !looking { describe }
                }.padding(.horizontal, 20)
            } else {
                rail(store.tr("Continue Watching", "ادامه تماشا"), records.filter { !$0.finished }.map(\.post), own: true, Dictionary(records.map { ($0.id, $0.fraction) }) { a, _ in a })
                rail(store.tr("Picked by AI", "انتخاب هوش مصنوعی"), store.picks?.items.map(\.post) ?? [])
                rail(store.tr("Watchlist", "فهرست تماشا"), watchlist, own: true)
                ForEach(discover.rows.prefix(2)) { rail($0.title.value(store.fa), $0.posts) }
            }
    }
    /// What was typed is a description rather than a name.
    private var describe: some View {
        Button {
            let question = wanted
            typing = false
            withAnimation(.easeOut(duration: 0.2)) { asking = true }
            guard AskKey.shared.saved else { return } // the words wait while the key is added
            text = ""
            AskModel.shared.restart(store); AskModel.shared.ask(question, store)
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "sparkles").foregroundStyle(Theme.red)
                Text(store.tr("Ask AI for “\(wanted)”", "از هوش مصنوعی بپرسید: «\(wanted)»")).font(.subheadline.weight(.medium)).lineLimit(2).multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }.padding(14).background(Theme.card, in: RoundedRectangle(cornerRadius: 12)).contentShape(Rectangle())
        }.buttonStyle(.plain)
    }
    private var watchlist: [Post] {
        let own = store.taste.marks.values.filter(\.watchlist).sorted { $0.date > $1.date }.map(\.post)
        var seen = Set<String>()
        return (own + discover.saved(store)).filter { seen.insert($0.id).inserted && !store.isWatched($0.id) }
    }
    private func row(_ post: Post) -> some View {
        HStack(spacing: 14) {
            NavigationLink(value: post) {
                HStack(spacing: 14) {
                    Artwork(url: post.poster).frame(width: 54, height: 81).clipShape(RoundedRectangle(cornerRadius: 7))
                    VStack(alignment: .leading, spacing: 4) {
                        Text(store.fa ? post.title.value(true) : post.bareTitle).font(.headline).lineLimit(2).multilineTextAlignment(.leading)
                        Text([String(post.year.prefix(9)), post.isSeries ? store.tr("Series", "سریال") : store.tr("Movie", "فیلم")].filter { !$0.isEmpty }.joined(separator: " · ")).font(.subheadline).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                }.contentShape(Rectangle())
            }.buttonStyle(.plain)
            PlayBadge(post: post, size: 44)
        }
    }
    @ViewBuilder private func rail(_ title: String, _ posts: [Post], own: Bool = false, _ progress: [String: Double] = [:]) -> some View {
        let posts = posts.filter { !$0.comingSoon && (own || store.hidden($0) == nil) }.prefix(20)
        if !posts.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                Text(title).font(.title3.bold()).padding(.horizontal, 20)
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 12) {
                        ForEach(posts, id: \.id) { post in
                            PosterCard(post: post, progress: progress[post.id], own: own).frame(width: 112)
                                .overlay(alignment: .top) { PlayBadge(post: post, size: 40).padding(6).frame(width: 112, height: 168, alignment: .bottomLeading) }
                        }
                    }.padding(.horizontal, 20)
                }
            }
        }
    }
    private func search() async {
        let term = wanted
        problem = nil
        guard !term.isEmpty else { found = []; looking = false; return }
        looking = true
        do {
            try await Task.sleep(for: .milliseconds(350))
            let posts = try await store.request("search", ["query": term.replacingOccurrences(of: "ي", with: "ی").replacingOccurrences(of: "ك", with: "ک"), "streamonly": "false", "page": "1"], ttl: 600).posts
            guard !Task.isCancelled else { return }
            found = Array(posts.filter { !$0.comingSoon }.prefix(12)); looking = false
        } catch { if !Task.isCancelled { found = []; problem = error.localizedDescription; looking = false } }
    }
}

/// Plays a title on the TV at once.
struct PlayBadge: View {
    @EnvironmentObject private var store: AppStore
    let post: Post
    let size: CGFloat
    var body: some View {
        Button { TVLink.shared.playTitle(post, store) } label: {
            Image(systemName: "play.fill").font(.system(size: size * 0.38)).foregroundStyle(.white).frame(width: size, height: size).background(Theme.red, in: Circle()).contentShape(Circle())
        }.buttonStyle(.plain).accessibilityLabel(store.tr("Play \(post.title.value(store.fa)) on the TV", "پخش «\(post.title.value(store.fa))» در تلویزیون"))
    }
}

func clock(_ seconds: Double) -> String {
    let s = seconds.isFinite ? max(0, Int(seconds)) : 0
    return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String(format: "%d:%02d", s / 60, s % 60)
}

/// How to connect a TV: scanning its code, or typing the address below it.
private struct ConnectTV: View {
    @EnvironmentObject private var store: AppStore
    @State private var text = ""
    var body: some View {
        VStack(alignment: .leading, spacing: 22) {
            Image(systemName: "tv").font(.system(size: 54, weight: .light)).foregroundStyle(Theme.red).frame(maxWidth: .infinity)
            Text(store.tr("Connect Your TV", "تلویزیون را وصل کنید")).font(.title2.bold()).frame(maxWidth: .infinity)
            step(1, store.tr("On the TV, open 30nama and choose Phone in the side menu.", "در تلویزیون 30nama را باز کنید و از منوی کنار «گوشی» را بزنید."))
            step(2, store.tr("Scan the code with this phone's camera.", "کد را با دوربین همین گوشی اسکن کنید."))
            step(3, store.tr("On the page that opens, tap Connect the 30nama app.", "در صفحه‌ای که باز می‌شود، وصل کردن برنامه 30nama را بزنید."))
            VStack(alignment: .leading, spacing: 8) {
                Text(store.tr("Or type the address under the code", "یا نشانی زیر کد را بنویسید")).font(.footnote).foregroundStyle(.secondary)
                HStack {
                    TextField("192.168.1.20:8131/abcd2345", text: $text).textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                        .environment(\.layoutDirection, .leftToRight).padding(12).background(Theme.card, in: RoundedRectangle(cornerRadius: 10)).onSubmit(connect)
                    Button(store.tr("Connect", "وصل کردن"), action: connect).buttonStyle(.borderedProminent).disabled(TVAddress(text) == nil)
                }
            }
            Text(store.tr("The phone and the TV must be on the same Wi-Fi. Only titles, positions and remote buttons pass between them, never your account.",
                          "گوشی و تلویزیون باید به یک وای‌فای وصل باشند. فقط نام عنوان‌ها، زمان‌ها و دکمه‌های کنترل رد و بدل می‌شود، نه حساب شما."))
                .font(.footnote).foregroundStyle(.secondary)
        }
    }
    private func connect() { if let address = TVAddress(text) { TVLink.shared.connect(address) } }
    private func step(_ number: Int, _ text: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Text(number.formatted()).font(.footnote.bold()).frame(width: 26, height: 26).background(.white.opacity(0.14), in: Circle())
            Text(text)
        }
    }
}

struct TVSettingsView: View {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var tv = TVLink.shared
    @State private var working: String?
    @State private var result: String?
    @State private var confirm = false
    var body: some View {
        Form {
            if let address = tv.address {
                Section {
                    LabeledContent(store.tr("TV", "تلویزیون"), value: tv.state.map { $0.open ? store.tr("Connected", "وصل است") : store.tr("30nama is closed there", "30nama در آن بسته است") } ?? store.tr("Off, or 30nama is closed", "خاموش است یا 30nama بسته است"))
                    LabeledContent(store.tr("Address", "نشانی"), value: address.host)
                }
                Section {
                    Button { act(store.tr("Syncing", "همگام‌سازی")) { () async throws -> String in
                        let count = try await tv.sync(tap: true)
                        return count == 0 ? store.tr("Both are already the same.", "هر دو یکی هستند.") : store.tr("Done. \(count) things brought up to date.", "انجام شد. \(count) مورد به‌روز شد.")
                    } } label: { Label(store.tr("Sync Now", "همگام‌سازی"), systemImage: "arrow.triangle.2.circlepath") }.disabled(working != nil)
                    if let date = tv.synced { LabeledContent(store.tr("Last Sync", "آخرین همگام‌سازی"), value: date.formatted(date: .omitted, time: .shortened)) }
                    else if let problem = tv.syncProblem, result == nil { Text(problem).font(.footnote).foregroundStyle(.secondary) }
                } footer: {
                    Text(store.tr("Where you left each title, ratings, lists, hidden titles, recent searches and everything AI has for you become the same on both, for every profile. Profiles made, renamed or deleted on one follow on the other. Only the OpenAI key stays on each device. It happens by itself whenever both apps are open. Sync Now does it at once.",
                                  "جای هر عنوان، نظرها، فهرست‌ها، پنهان‌ها، جستجوهای اخیر و هر چه هوش مصنوعی برای شما دارد، برای همهٔ پروفایل‌ها در هر دو یکی می‌شوند. ساختن، تغییر نام یا حذف پروفایل در یکی، در دیگری هم انجام می‌شود. فقط کلید OpenAI در هر دستگاه جدا می‌ماند. هر وقت هر دو برنامه باز باشند خودکار انجام می‌شود. این دکمه همان لحظه انجامش می‌دهد."))
                }
                Section {
                    if tv.allowed { Label(store.tr("The TV allowed this device", "تلویزیون به این دستگاه اجازه داده است"), systemImage: "checkmark.circle.fill").foregroundStyle(.green) }
                    Button { act(store.tr("Choose Allow on the TV", "در تلویزیون «اجازه» را بزنید")) { () async throws -> String in
                        try await tv.allowPower()
                        return store.tr("Done. Power, volume and arrows work from here now.", "انجام شد. از این به بعد روشن و خاموش کردن، صدا و جهت‌ها از اینجا کار می‌کنند.")
                    } } label: { Label(tv.allowed ? store.tr("Ask the TV Again", "اجازه گرفتن دوباره") : store.tr("Allow This Phone", "اجازه گرفتن از تلویزیون"), systemImage: "power") }.disabled(working != nil)
                } footer: {
                    Text(store.tr("For power, volume and arrows on a Samsung TV. Do this once while the TV is on: it asks there whether to allow 30nama.", "برای خاموش و روشن کردن، صدا و جهت‌ها در تلویزیون سامسونگ. یک بار وقتی تلویزیون روشن است انجام دهید؛ تلویزیون برای 30nama اجازه می‌خواهد."))
                }
                if let working { HStack(spacing: 12) { ProgressView(); Text(working + "…") } } else if let result { Text(result).foregroundStyle(.secondary) }
                Section {
                    Button(store.tr("Disconnect", "قطع اتصال"), role: .destructive) { confirm = true }
                }
            } else {
                Section { Button(store.tr("Connect a TV", "وصل کردن تلویزیون")) { tv.remote = true } }
            }
        }
        .scrollContentBackground(.hidden).background(Theme.background)
        .navigationTitle(store.tr("TV Settings", "تنظیمات تلویزیون")).navigationBarTitleDisplayMode(.inline)
        .confirmationDialog(store.tr("Disconnect this TV?", "اتصال این تلویزیون قطع شود؟"), isPresented: $confirm, titleVisibility: .visible) {
            Button(store.tr("Disconnect", "قطع اتصال"), role: .destructive) { tv.disconnect() }
        }
    }
    private func act(_ words: String, _ work: @escaping () async throws -> String) {
        working = words; result = nil
        Task {
            do { result = try await work() } catch { result = error.localizedDescription }
            working = nil
        }
    }
}

/// A line above the tab bar while the TV plays; a tap opens the remote.
struct TVBar: View {
    @EnvironmentObject private var store: AppStore
    @ObservedObject private var tv = TVLink.shared
    var body: some View {
        if let film = tv.state?.play {
            HStack(spacing: 12) {
                Button { tv.remote = true } label: {
                    HStack(spacing: 12) {
                        Artwork(url: film.picture).frame(width: 32, height: 46).clipShape(RoundedRectangle(cornerRadius: 5))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(film.name).font(.subheadline.weight(.semibold)).lineLimit(1)
                            Label(store.tr("On the TV", "در تلویزیون") + (film.sub.isEmpty ? "" : " · " + film.sub), systemImage: "tv").font(.caption).foregroundStyle(.secondary).lineLimit(1)
                        }
                        Spacer(minLength: 0)
                    }.contentShape(Rectangle())
                }.accessibilityHint(store.tr("Opens the remote", "کنترل را باز می‌کند"))
                Button { tv.press("toggle") } label: { Image(systemName: film.paused ? "play.fill" : "pause.fill").font(.title3).frame(width: 44, height: 44).contentShape(Rectangle()) }
                    .accessibilityLabel(film.paused ? store.tr("Play", "پخش") : store.tr("Pause", "مکث"))
            }.buttonStyle(.plain).padding(.leading, 10).padding(.trailing, 4).padding(.vertical, 6)
                .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14)).padding(.horizontal, 10).padding(.bottom, 6)
        }
    }
}

/// "Play on TV": a line in a menu, a pill on the title's page or a round button. Only there when a TV is connected.
struct PlayOnTV: View {
    enum Style { case menu, pill, icon }
    @EnvironmentObject private var store: AppStore
    let post: Post
    var episode: Episode? = nil
    var style = Style.menu
    @ObservedObject private var tv = TVLink.shared
    var body: some View {
        if tv.connected && !post.comingSoon {
            let words = store.tr("Play on TV", "پخش در تلویزیون")
            switch style {
            case .menu: Button(action: play) { Label(words, systemImage: "tv") }
            case .pill:
                Button(action: play) {
                    Label(words, systemImage: "tv").font(.footnote.weight(.semibold)).lineLimit(1).fixedSize().padding(.horizontal, 14).frame(height: 32)
                        .background(.white.opacity(0.12), in: Capsule()).contentShape(Rectangle().inset(by: -6))
                }.buttonStyle(.plain)
            case .icon: Button(action: play) { ActionIcon(name: "tv", on: false) }.buttonStyle(.plain).accessibilityLabel(words)
            }
        }
    }
    private func play() { tv.playTitle(post, store, episode: episode) }
}
