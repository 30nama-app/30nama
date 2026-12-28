import SwiftUI
import CoreImage.CIFilterBuiltins

struct LoginView: View {
    @EnvironmentObject private var store: AppStore
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var phase
    @State private var code = ""
    @State private var link: URL?
    @State private var expires = Date.distantPast
    @State private var status = ""
    @State private var refresh = UUID()

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 24) {
                    Image("Brand").resizable().scaledToFit().frame(width: 112, height: 112).accessibilityLabel("30nama")
                    Text(store.tr("Easy Login", "ورود آسان")).font(.largeTitle.bold())
                    Text(store.tr("Sign in on 30nama.com on this device, or scan the QR code with another device.",
                                  "در همین دستگاه وارد ۳۰نما شوید یا کد را با دستگاه دیگری اسکن کنید."))
                        .multilineTextAlignment(.center).foregroundStyle(.secondary)
                    if let link, let image = qr(link) {
                        Image(uiImage: image).interpolation(.none).resizable().scaledToFit().frame(maxWidth: 200)
                            .padding(12).background(.white, in: RoundedRectangle(cornerRadius: 12))
                            .accessibilityLabel(store.tr("Sign-in QR code", "کد ورود"))
                        Text(code).font(.system(.title, design: .monospaced).bold()).textSelection(.enabled)
                        TimelineView(.periodic(from: .now, by: 1)) { context in
                            Text("\(max(0, Int(expires.timeIntervalSince(context.date)))) s").monospacedDigit().foregroundStyle(.secondary)
                        }
                        Button { openURL(link) } label: {
                            Label(store.tr("Sign in on 30nama.com", "ورود در 30nama.com"), systemImage: "safari")
                                .frame(maxWidth: .infinity).padding(8)
                        }.buttonStyle(.borderedProminent)
                    }
                    if !status.isEmpty { Text(status).multilineTextAlignment(.center).foregroundStyle(.secondary) }
                    Button(store.tr("Refresh Code", "کد جدید")) { refresh = UUID() }.buttonStyle(.bordered)
                    Button(store.tr("Continue as Guest", "ادامه به عنوان مهمان")) { dismiss() }.frame(minHeight: 44)
                }.frame(maxWidth: 440).padding(24).frame(maxWidth: .infinity)
            }
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(store.tr("Close", "بستن")) { dismiss() } } }
            .task(id: refresh) { await login() }
        }
    }
    private func login() async {
        code = ""; link = nil; status = store.tr("Requesting a sign-in code…", "دریافت کد ورود…")
        do {
            let result = try await store.request("qrlogin_code", retry: false, guest: true)
            try Task.checkCancellation()
            guard let value = result["code"].text.nilIfEmpty else { throw ProviderError.invalidResponse }
            code = value
            let candidate = result["url"].text.secureURL
            if let candidate, candidate.host?.lowercased() == "30nama.com",
               candidate.path == "/auth" || candidate.path.hasPrefix("/auth/"), candidate.port == nil || candidate.port == 443 {
                link = candidate
            } else {
                link = URL(string: "https://30nama.com/auth/")?.appendingPathComponent(value)
            }
            expires = Date().addingTimeInterval(60)
            status = store.tr("Waiting for authorization", "در انتظار تأیید")
            while Date() < expires {
                try await Task.sleep(for: .seconds(5))
                try Task.checkCancellation()
                // The browser may briefly background this app. Expiry is based on wall time.
                if Date() >= expires { break }
                if phase == .background { continue }
                do {
                    let response = try await store.request("qrlogin_login", ["auth_code": code], retry: false, guest: true)
                    try Task.checkCancellation()
                    try await store.signIn(response)
                    return
                } catch ProviderError.rejected { continue }
                catch is CancellationError { return }
                catch { status = error.localizedDescription }
            }
            link = nil
            status = store.tr("Code expired. Refresh to try again.", "کد منقضی شد. کد جدید دریافت کنید.")
        } catch is CancellationError {} catch { status = error.localizedDescription }
    }
    private func qr(_ url: URL) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(url.absoluteString.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage, let cgImage = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}
