import UIKit
import UniformTypeIdentifiers

/// "30nama" in the share sheet of Safari, IMDb and others. Hands the page's address and headline to the app and closes.
final class ShareViewController: UIViewController {
    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        Task { await pass() }
    }
    private func pass() async {
        let items = (extensionContext?.inputItems as? [NSExtensionItem]) ?? []
        var link = "", texts = items.flatMap { [$0.attributedTitle?.string, $0.attributedContentText?.string].compactMap { $0 } }
        for provider in items.flatMap({ $0.attachments ?? [] }) {
            if link.isEmpty, provider.hasItemConformingToTypeIdentifier(UTType.url.identifier),
               let url = try? await provider.loadItem(forTypeIdentifier: UTType.url.identifier) as? URL, url.scheme?.hasPrefix("http") == true { link = url.absoluteString }
            else if provider.hasItemConformingToTypeIdentifier(UTType.plainText.identifier),
                    let text = try? await provider.loadItem(forTypeIdentifier: UTType.plainText.identifier) as? String { texts.append(text) }
        }
        var parts = URLComponents()
        parts.scheme = "nama30"; parts.host = "share"
        parts.queryItems = [URLQueryItem(name: "url", value: String(link.prefix(1000))), URLQueryItem(name: "text", value: String((texts.first { !$0.isEmpty } ?? "").prefix(500)))]
        if let url = parts.url { open(url) }
        extensionContext?.completeRequest(returningItems: nil)
    }
    /// An extension has no direct way to open its app; the application object is found through the responders.
    private func open(_ url: URL) {
        var responder: UIResponder? = self
        while let current = responder {
            if let application = current as? UIApplication { application.open(url, options: [:], completionHandler: nil); return }
            responder = current.next
        }
    }
}
