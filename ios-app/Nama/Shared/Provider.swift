import Foundation

enum ProviderError: LocalizedError {
    case unavailable, blocked, invalidResponse, rejected, accessRequired, expired, sessionChanged, noPlaybackSources, rateLimited(Double), server
    var errorDescription: String? {
        switch self {
        case .unavailable: return "30nama is currently unreachable. Please try again."
        case .blocked: return "30nama rejected the connection (HTTP 403). Please retry later."
        case .invalidResponse: return "30nama returned an unexpected response."
        case .rejected: return "30nama could not complete this request."
        case .accessRequired: return "This action requires an eligible 30nama account or subscription. Please retry if necessary."
        case .expired: return "Your 30nama session has expired. Please sign in."
        case .sessionChanged: return "The account changed. Please try again."
        case .rateLimited: return "30nama is busy. Please try again shortly."
        case .server: return "30nama is temporarily unavailable."
        case .noPlaybackSources: return "30nama did not return any playback sources for this title."
        }
    }
}

final class RedirectGuard: NSObject, URLSessionTaskDelegate, Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

actor Provider {
    private static let hosts = ["https://world.hana-api.com/api/v2", "https://ir.kazem-api.com/api/v2"]
    private static let discovery = [
        "https://pub-ac69cf865ce145f8b4c1ed87dc2a9fb7.r2.dev/sdk-endpoint.json",
        "https://30update.s3.ir-thr-at1.arvanstorage.ir/sdk-endpoint.json"
    ]
    // Public upstream WebTV client identifier, separate from account credentials.
    private static let publicKey = "83hRzBabjDnuv9SmV2GFaftpxjhZSHXYe7UnBuX5DdANdpzPvXu46jvKZHPb97As"
    private let http: URLSession
    private var host: String?
    private var discoveryTask: Task<String, Error>?
    private var active = 0
    private var activeBackground = 0
    private var coreWaiters: [CheckedContinuation<Void, Never>] = []
    private var backgroundWaiters: [CheckedContinuation<Void, Never>] = []
    private var nextRequest = Date.distantPast
    private var cache: [String: (Date, JSONValue)] = [:]
    private var language = "en"
    private var token = ""
    private var generation = 0

    init() {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 20
        config.timeoutIntervalForResource = 25
        config.httpCookieStorage = nil
        config.urlCache = nil
        http = URLSession(configuration: config, delegate: RedirectGuard(), delegateQueue: nil)
    }
    func configure(token: String, language: String) {
        if self.token != token || self.language != language {
            self.token = token
            self.language = language
            generation += 1
            cache.removeAll()
        }
    }
    func clearCache() { cache.removeAll() }

    private func acquire(background: Bool) async {
        if active < 2 && coreWaiters.isEmpty && (!background || activeBackground < 1) {
            active += 1
            if background { activeBackground += 1 }
        } else {
            await withCheckedContinuation { continuation in
                if background { backgroundWaiters.append(continuation) }
                else { coreWaiters.append(continuation) }
            }
        }
    }
    private func release(background: Bool) {
        active -= 1
        if background { activeBackground -= 1 }
        if !coreWaiters.isEmpty {
            active += 1
            coreWaiters.removeFirst().resume()
        } else if activeBackground < 1 && !backgroundWaiters.isEmpty {
            active += 1
            activeBackground += 1
            backgroundWaiters.removeFirst().resume()
        }
    }

    private static func form(_ fields: [String: String]) -> Data {
        let allowed = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~")
        return Data(fields.sorted { $0.key < $1.key }.map {
            ($0.key.addingPercentEncoding(withAllowedCharacters: allowed) ?? "") + "=" +
            ($0.value.addingPercentEncoding(withAllowedCharacters: allowed) ?? "")
        }.joined(separator: "&").utf8)
    }

    /// 30nama answers a search with an apostrophe in it with a server error, and finds names by any part of them.
    /// So it is asked for the longest part without one: "s Speech" finds The King's Speech.
    static func searchable(_ query: String) -> String {
        let parts = query.components(separatedBy: CharacterSet(charactersIn: "'’‘ʼ`´\"“”"))
        guard parts.count > 1 else { return query }
        func weight(_ part: String) -> Int { part.replacingOccurrences(of: #"^\s*(the|an?)\s+"#, with: "", options: [.regularExpression, .caseInsensitive]).count }
        let trimmed = parts.map { $0.trimmingCharacters(in: .whitespaces) }
        // Of two equal parts the later one says more: "Speech" rather than "King".
        return trimmed.reversed().max { weight($0) < weight($1) }?.nilIfEmpty ?? query
    }

    private static func raw(_ http: URLSession, host: String, action: String,
                            fields: [String: String], token: String, language: String) async throws -> JSONValue {
        guard hosts.contains(host), let url = URL(string: host + "/action/" + action) else { throw ProviderError.unavailable }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        request.setValue(publicKey, forHTTPHeaderField: "c-api-key")
        request.setValue(token, forHTTPHeaderField: "c-token")
        request.setValue("1.0.0", forHTTPHeaderField: "c-version-number")
        request.setValue(language, forHTTPHeaderField: "c-language")
        request.httpBody = form(fields)
        let (data, response) = try await http.data(for: request)
        guard let response = response as? HTTPURLResponse else { throw ProviderError.invalidResponse }
        if response.statusCode == 403 { throw ProviderError.blocked }
        if response.statusCode == 429 {
            throw ProviderError.rateLimited(min(10, Double(response.value(forHTTPHeaderField: "Retry-After") ?? "") ?? 1))
        }
        if response.statusCode >= 500 { throw ProviderError.server }
        guard (200..<300).contains(response.statusCode), let envelope = try? JSONDecoder().decode(JSONValue.self, from: data) else {
            throw ProviderError.invalidResponse
        }
        if !envelope["success"].truth {
            let message = envelope["msg"].text.lowercased()
            if !token.isEmpty && (message.contains("login required") || message.contains("وارد حساب کاربری")) {
                throw ProviderError.expired
            }
            throw ProviderError.rejected
        }
        return envelope["result"]
    }

    private static func discover(_ http: URLSession, language: String) async throws -> String {
        let discovered = await withTaskGroup(of: [String].self) { group in
            for address in discovery {
                group.addTask {
                    guard let url = address.secureURL else { return [] }
                    var request = URLRequest(url: url); request.timeoutInterval = 6
                    guard let (data, _) = try? await http.data(for: request),
                          let value = try? JSONDecoder().decode(JSONValue.self, from: data) else { return [] }
                    return value.array.map { $0["host"].text }.filter { hosts.contains($0) }
                }
            }
            for await value in group where !value.isEmpty { group.cancelAll(); return value }
            return []
        }
        let candidates = (discovered + hosts).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        return try await withThrowingTaskGroup(of: (String?, Bool).self) { group in
            for candidate in candidates {
                group.addTask {
                    do { _ = try await raw(http, host: candidate, action: "test", fields: [:], token: "", language: language); return (candidate, false) }
                    catch ProviderError.blocked { return (nil, true) }
                    catch { return (nil, false) }
                }
            }
            var blocked = false
            for try await outcome in group {
                if let candidate = outcome.0 { group.cancelAll(); return candidate }
                blocked = blocked || outcome.1
            }
            throw blocked ? ProviderError.blocked : ProviderError.unavailable
        }
    }

    private func endpoint() async throws -> String {
        if let host { return host }
        if let discoveryTask { return try await discoveryTask.value }
        let http = http, language = language
        let task = Task { try await Self.discover(http, language: language) }
        discoveryTask = task
        defer { discoveryTask = nil }
        let resolved = try await task.value
        host = resolved
        return resolved
    }

    func request(_ action: String, _ fields: [String: String] = [:], ttl: TimeInterval = 0,
                 retry: Bool = true, guest: Bool = false, background: Bool = false) async throws -> JSONValue {
        var fields = fields
        if action == "search", let query = fields["query"] { fields["query"] = Self.searchable(query) }
        let epoch = generation
        let credential = guest ? "" : token
        let cacheKey = (guest ? "guest:" : "account:") + action + "?" + String(decoding: Self.form(fields), as: UTF8.self)
        if ttl > 0, let entry = cache[cacheKey], Date().timeIntervalSince(entry.0) < ttl { return entry.1 }
        let endpoint = try await endpoint()
        for attempt in 0...(retry ? 2 : 0) {
            try Task.checkCancellation()
            await acquire(background: background)
            // Scrolled past while it waited: it takes no turn.
            if Task.isCancelled { release(background: background); throw CancellationError() }
            let start = max(nextRequest, Date())
            nextRequest = start.addingTimeInterval(0.1)
            do {
                try await Task.sleep(for: .seconds(max(0, start.timeIntervalSinceNow)))
                guard generation == epoch else { throw ProviderError.sessionChanged }
                let result = try await Self.raw(http, host: endpoint, action: action, fields: fields, token: credential, language: language)
                guard generation == epoch else { throw ProviderError.sessionChanged }
                if ttl > 0 {
                    if cache.count >= 100, let oldest = cache.min(by: { $0.value.0 < $1.value.0 })?.key { cache.removeValue(forKey: oldest) }
                    cache[cacheKey] = (Date(), result)
                }
                release(background: background)
                return result
            } catch {
                release(background: background)
                if error is CancellationError { throw error }
                guard generation == epoch else { throw ProviderError.sessionChanged }
                let delay: Double
                switch error {
                case ProviderError.rateLimited(let wait):
                    delay = max(wait, attempt == 0 ? 1 : 3)
                    nextRequest = max(nextRequest, Date().addingTimeInterval(delay))
                case ProviderError.server, is URLError: delay = attempt == 0 ? 1 : 3
                default: throw error
                }
                guard retry && attempt < 2 else {
                    if retry && error is URLError { host = nil }
                    throw error
                }
                nextRequest = max(nextRequest, Date().addingTimeInterval(delay))
                try await Task.sleep(for: .seconds(delay))
            }
        }
        throw ProviderError.unavailable
    }
}
