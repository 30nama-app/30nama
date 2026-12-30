import SwiftUI

/// Who is watching. The first profile is the 30nama account itself; the others are kept on this device and, after a sync, on the TV.
struct Profile: Codable, Identifiable, Hashable {
    /// Empty for the account's own profile.
    var id = ""
    var name = ""
    var color = Profile.colors[0]
    // Absent in files saved by earlier versions.
    /// The same on every device, while the identifier and the name can differ.
    var key: String?
    /// When the name or color was chosen.
    var changed: Date?
    var mark: String { key ?? id }
    static let limit = 6
    static let colors = ["#e5173f", "#2f7df6", "#17a673", "#f08c1a", "#8b5cf6", "#e0559f", "#0fa3b1", "#6b7785"]
    static func tint(_ hex: String) -> Color {
        let value = Int(hex.dropFirst(), radix: 16) ?? 0xe5173f
        return Color(red: Double(value >> 16 & 255) / 255, green: Double(value >> 8 & 255) / 255, blue: Double(value & 255) / 255)
    }
}

/// The profiles of one account on this device.
struct ProfileBook: Codable {
    /// The account's own profile, once it was renamed.
    var main: Profile?
    var list: [Profile] = []
    var last = ""
    /// Somebody has chosen a profile on this device before.
    var seen = false
    /// When a profile was deleted, by its mark, for a TV that still has it. Absent in files saved by earlier versions.
    var gone: [String: Date]?
}

struct ProfileFace: View {
    let profile: Profile
    var size: CGFloat = 100
    var body: some View {
        Text(profile.name.trimmingCharacters(in: .whitespaces).prefix(1).uppercased())
            .font(.system(size: size * 0.46, weight: .bold)).foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(Profile.tint(profile.color), in: RoundedRectangle(cornerRadius: size * 0.18))
            .accessibilityHidden(true)
    }
}

/// Asked after signing in, when the app starts with more than one profile, and from Home or Settings.
struct ProfilesView: View {
    @EnvironmentObject private var store: AppStore
    @State private var managing = false
    @State private var editing: Profile?
    var body: some View {
        ScrollView {
            VStack(spacing: 36) {
                Text(managing ? store.tr("Edit Profiles", "ویرایش پروفایل‌ها") : store.tr("Who Is Watching?", "چه کسی تماشا می‌کند؟"))
                    .font(.title.bold()).multilineTextAlignment(.center).padding(.top, 60)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 110, maximum: 150), spacing: 20)], spacing: 28) {
                    ForEach(store.profiles) { profile in
                        Button { if managing { editing = profile } else { store.use(profile.id) } } label: {
                            tile(profile.name) {
                                ProfileFace(profile: profile).overlay {
                                    if managing {
                                        RoundedRectangle(cornerRadius: 18).fill(.black.opacity(0.5))
                                        Image(systemName: "pencil").font(.title.weight(.semibold)).foregroundStyle(.white)
                                    }
                                }
                            }
                        }.buttonStyle(.plain)
                            .contextMenu { Button { editing = profile } label: { Label(store.tr("Edit Profile", "ویرایش پروفایل"), systemImage: "pencil") } }
                    }
                    if store.profiles.count < Profile.limit {
                        Button { editing = Profile(id: UUID().uuidString.lowercased(), color: store.freeProfileColor) } label: {
                            tile(store.tr("Add Profile", "پروفایل جدید")) {
                                Image(systemName: "plus").font(.largeTitle).foregroundStyle(.secondary).frame(width: 100, height: 100)
                                    .background(.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 18))
                            }
                        }.buttonStyle(.plain)
                    }
                }.frame(maxWidth: 560)
                Button(managing ? store.tr("Done", "انجام شد") : store.tr("Edit Profiles", "ویرایش پروفایل‌ها")) { managing.toggle() }.buttonStyle(.bordered)
                Text(store.tr("Everyone gets their own suggestions, lists and Continue Watching.", "هر نفر پیشنهادها، فهرست‌ها و ادامه تماشای خودش را دارد."))
                    .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
            }.frame(maxWidth: .infinity).padding(.horizontal, 20).padding(.bottom, 40)
        }
        .background(Theme.background)
        .sheet(item: $editing) { ProfileEditor(profile: $0).environmentObject(store) }
    }
    private func tile(_ name: String, @ViewBuilder _ face: () -> some View) -> some View {
        VStack(spacing: 10) { face(); Text(name).font(.subheadline.weight(.medium)).lineLimit(1) }
            .frame(maxWidth: .infinity).contentShape(Rectangle())
    }
}

private struct ProfileEditor: View {
    @EnvironmentObject private var store: AppStore
    @Environment(\.dismiss) private var dismiss
    @State var profile: Profile
    @State private var confirming = false
    @FocusState private var typing: Bool
    private var isNew: Bool { !store.profiles.contains { $0.id == profile.id } }
    private var name: String { String(profile.name.trimmingCharacters(in: .whitespaces).prefix(20)) }
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    ProfileFace(profile: profile).frame(maxWidth: .infinity).listRowBackground(Color.clear)
                }
                Section {
                    TextField(store.tr("Name", "نام"), text: $profile.name).focused($typing).submitLabel(.done).textContentType(.givenName)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 44))], spacing: 12) {
                        ForEach(Array(Profile.colors.enumerated()), id: \.element) { index, color in
                            Button { profile.color = color } label: {
                                Circle().fill(Profile.tint(color)).frame(width: 36, height: 36)
                                    .overlay { if color == profile.color { Image(systemName: "checkmark").font(.subheadline.bold()).foregroundStyle(.white) } }
                                    .frame(width: 44, height: 44).contentShape(Rectangle())
                            }.buttonStyle(.plain).accessibilityLabel(store.tr("Color", "رنگ") + " \(index + 1)")
                                .accessibilityAddTraits(color == profile.color ? .isSelected : [])
                        }
                    }.padding(.vertical, 6)
                } footer: {
                    Text(profile.id.isEmpty
                         ? store.tr("This profile uses the lists of your 30nama account, so they are the same on your other devices.", "این پروفایل از فهرست‌های حساب ۳۰نمای شما استفاده می‌کند و در دستگاه‌های دیگرتان هم همان است.")
                         : store.tr("The lists, likes and history of this profile are kept on this device and, after a sync, on your TV. They never go to 30nama.", "فهرست‌ها، پسندها و سابقهٔ این پروفایل در این دستگاه و بعد از همگام‌سازی در تلویزیون شما می‌ماند و به ۳۰نما فرستاده نمی‌شود."))
                }
                if !profile.id.isEmpty && !isNew {
                    Section { Button(store.tr("Delete Profile", "حذف پروفایل"), role: .destructive) { confirming = true } }
                }
            }
            .navigationTitle(isNew ? store.tr("New Profile", "پروفایل جدید") : store.tr("Edit Profile", "ویرایش پروفایل"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(store.tr("Cancel", "انصراف")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(store.tr("Save", "ذخیره")) { profile.name = name; store.saveProfile(profile); dismiss() }.disabled(name.isEmpty)
                }
            }
            .confirmationDialog(store.tr("Delete this profile? Its likes, lists and history are deleted from this device, and from your TV the next time they sync.", "این پروفایل حذف شود؟ پسندها، فهرست‌ها و سابقهٔ آن از این دستگاه و در همگام‌سازی بعدی از تلویزیون شما پاک می‌شود."),
                                isPresented: $confirming, titleVisibility: .visible) {
                Button(store.tr("Delete Profile", "حذف پروفایل"), role: .destructive) { store.removeProfile(profile.id); dismiss() }
            }
            .onAppear { if isNew { typing = true } }
        }
    }
}
