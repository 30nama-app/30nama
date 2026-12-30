import Foundation
import Network
#if os(iOS)
import os
import UIKit
#endif

/// Downloads a direct file ahead, because both players by themselves keep a few seconds of a large film and stop while paused.
/// They read from a small server inside the app (this device only). Everything stays in memory and is gone after `stop`.
/// Same rules as the TV helper, `tizen-app/service/service.js`.
final class ReadAhead: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private final class Part {
        var data = Data(), used = Date(), task: URLSessionDataTask?
        let size: Int
        init(size: Int) { self.size = size; data.reserveCapacity(size) }
        var full: Bool { data.count >= size }
    }
    private final class Reader {
        let connection: NWConnection
        var at = 0, end = 0, sent = 0, sending = false, over = false
        init(_ connection: NWConnection) { self.connection = connection }
    }
    struct Status {
        var position = 0, ready = 0, size = 0, bad = false
        /// Bytes a second, measured while downloading; 0 until known.
        var speed = 0.0
        /// How many bytes this film can have ready at most.
        var limit = 0
    }

    private static let part = 4 << 20, slice = 256 << 10
    /// Seconds of the film. After a jump only one minute is fetched until the viewer has stayed there for a while.
    private static let full = 300.0, short = 60.0, settle = 20.0
    /// The server limits each connection, so a very large film needs more of them. Others stay at the first three.
    private static let usual = 3, top = 8
    private static let memory = 1536 << 20

    /// Times that a player could not use a file through here; after two, files are opened directly until the app restarts.
    @MainActor static var misses = 0

    let local: URL
    private let original: URL
    private let queue: DispatchQueue
    private let listener: NWListener
    private let path: String
    let size: Int
    private var session: URLSession!
    // Everything below is used on `queue` only.
    private var address: URL
    private var parts: [Int: Part] = [:]
    private var loads: [Int: Int] = [:] // task identifier: part
    private var readers: [Reader] = []
    private weak var main: Reader?
    private var position = 0, lines = ReadAhead.usual, fails = 0, rest = Date.distantPast
    private var more = Date().addingTimeInterval(2), pause = 5.0 // when to try one more connection, and how long to leave it after a refusal
    private var got = 0, since = Date(), speed = 0.0
    private var time = 0.0, duration = 0.0, jumped = Date()
    private var most = ReadAhead.memory, warned = Date.distantPast, bad = false, lost = false, gone = false, hidden = false, moved = Date.distantPast
    /// In the background with the film standing still. Picture in Picture plays on there, so it must go on downloading.
    private var asleep: Bool { hidden && Date().timeIntervalSince(moved) > 3 }
    private var watchers: [NSObjectProtocol] = []

    /// Returns nil when the server does not hand out pieces of the file; it is then opened directly.
    static func open(_ url: URL) async -> ReadAhead? {
        var request = URLRequest(url: url, timeoutInterval: 12)
        request.setValue("bytes=0-1", forHTTPHeaderField: "Range")
        let probe = URLSession(configuration: .ephemeral)
        defer { probe.invalidateAndCancel() }
        // The server is sometimes busy for a moment, and without the helper the whole film would load slowly.
        var found: HTTPURLResponse?
        for attempt in 0..<3 where found == nil {
            if attempt > 0 { try? await Task.sleep(for: .milliseconds(500)) }
            guard !Task.isCancelled else { return nil }
            guard let (stream, response) = try? await probe.bytes(for: request) else { continue }
            stream.task.cancel()
            guard let answer = response as? HTTPURLResponse else { return nil }
            if answer.statusCode == 206 { found = answer } else if answer.statusCode < 400 { return nil }
        }
        guard let answer = found,
              let total = answer.value(forHTTPHeaderField: "Content-Range")?.split(separator: "/").last.flatMap({ Int($0) }), total > 0 else { return nil }
        let queue = DispatchQueue(label: "read-ahead", qos: .userInitiated)
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        guard let listener = try? NWListener(using: parameters) else { return nil }
        let waiting = Mailbox()
        listener.stateUpdateHandler = { state in
            switch state {
            case .ready: waiting.put(true)
            case .failed, .cancelled: waiting.put(false)
            default: break
            }
        }
        // The connections are taken over once the object exists; nobody knows the address before that.
        listener.newConnectionHandler = { $0.cancel() }
        listener.start(queue: queue)
        guard await waiting.take(), let port = listener.port, !Task.isCancelled else { listener.cancel(); return nil }
        return ReadAhead(url, at: answer.url ?? url, size: total, listener: listener, port: port.rawValue, queue: queue)
    }

    /// One answer that may come before or after it is asked for.
    private final class Mailbox: @unchecked Sendable {
        private let lock = NSLock()
        private var value: Bool?, waiting: CheckedContinuation<Bool, Never>?
        func put(_ new: Bool) {
            lock.lock(); defer { lock.unlock() }
            guard value == nil else { return }
            value = new; waiting?.resume(returning: new); waiting = nil
        }
        func take() async -> Bool {
            await withCheckedContinuation { next in
                lock.lock(); defer { lock.unlock() }
                if let value { next.resume(returning: value) } else { waiting = next }
            }
        }
    }

    private init(_ url: URL, at address: URL, size: Int, listener: NWListener, port: UInt16, queue: DispatchQueue) {
        original = url; self.address = address; self.size = size; self.listener = listener; self.queue = queue
        let name = ["mp4", "m4v", "mov", "avi"].first { $0 == url.pathExtension.lowercased() } ?? "mkv"
        path = "/" + UUID().uuidString + "/film." + name // other apps cannot guess it
        local = URL(string: "http://127.0.0.1:\(port)\(path)")!
        super.init()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.urlCache = nil
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.timeoutIntervalForRequest = 12
        configuration.httpMaximumConnectionsPerHost = Self.top + 2
        let delegates = OperationQueue()
        delegates.underlyingQueue = queue
        session = URLSession(configuration: configuration, delegate: self, delegateQueue: delegates)
        listener.newConnectionHandler = { [weak self] connection in
            guard let self else { connection.cancel(); return }
            self.accept(connection)
        }
        #if os(iOS)
        // iOS closes apps that keep much memory in the background, and the viewer's place with them.
        func watch(_ name: Notification.Name, _ action: @escaping (ReadAhead) -> Void) {
            watchers.append(NotificationCenter.default.addObserver(forName: name, object: nil, queue: nil) { [weak self] _ in
                guard let self else { return }
                self.queue.async { action(self); self.pump() }
            })
        }
        watch(UIApplication.didEnterBackgroundNotification) { ahead in
            ahead.hidden = true
            ahead.queue.asyncAfter(deadline: .now() + 3.1) { [weak ahead] in ahead?.pump() }
        }
        watch(UIApplication.willEnterForegroundNotification) { $0.hidden = false }
        watch(UIApplication.didReceiveMemoryWarningNotification) { $0.most = max(64 << 20, min($0.most, $0.kept) / 2); $0.warned = Date() }
        #endif
        // iOS can take the server away while the app sleeps. The player then fails and the film is opened again where it was.
        listener.stateUpdateHandler = { [weak self] state in
            guard case .failed = state, let self, !self.gone else { return }
            self.lost = true
            self.readers.forEach(self.drop)
        }
        queue.async { self.pump() }
    }

    /// `waiting`: the picture stands still only until enough is ready.
    func update(time: Double, duration: Double, waiting: Bool) {
        queue.async {
            if waiting || time != self.time { self.moved = Date() }
            self.time = time; self.duration = duration
            self.measure()
            self.pump()
        }
    }
    var status: Status {
        queue.sync {
            var index = position / Self.part, end = position
            while let part = parts[index], !part.data.isEmpty {
                end = max(end, index * Self.part + part.data.count)
                if !part.full { break }
                index += 1
            }
            return Status(position: position, ready: end - position, size: size, bad: bad, speed: speed, limit: limit(room))
        }
    }
    private func measure() {
        let passed = Date().timeIntervalSince(since)
        if loads.isEmpty { got = 0; since = Date(); return }
        guard passed >= 1 else { return }
        let now = Double(got) / passed
        speed = speed == 0 ? now : speed * 0.7 + now * 0.3
        got = 0; since = Date()
    }
    func stop() {
        watchers.forEach(NotificationCenter.default.removeObserver)
        queue.async {
            self.gone = true
            self.listener.cancel()
            self.readers.forEach { $0.over = true; $0.connection.cancel() }
            self.readers = []
            self.session.invalidateAndCancel()
            self.parts = [:]
        }
    }

    // MARK: Downloading

    private var kept: Int { parts.values.reduce(0) { $0 + $1.size } }
    /// A third of what the app may still use, up to 1.5 GB, for a while less when iOS asks for memory.
    private var room: Int {
        if asleep { return 64 << 20 }
        if most < Self.memory, Date().timeIntervalSince(warned) > 30 { most = min(Self.memory, most * 2); warned = Date() }
        #if os(iOS) && !targetEnvironment(simulator)
        let free = Int(os_proc_available_memory())
        #else
        let free = 1 << 30
        #endif
        return max(64 << 20, min(most, (free + kept) / 3))
    }
    /// How many bytes to have ready after the place the player reads.
    private func limit(_ room: Int) -> Int {
        let top = Double(room) * 7 / 8
        guard duration > 0 else { return Int(min(top, 64 * 1_048_576)) } // the length is not known yet
        let rate = Double(size) / duration, seconds = Date().timeIntervalSince(jumped) < Self.settle ? Self.short : Self.full
        return Int(min(top, max(Double(4 * Self.part), seconds * rate)))
    }
    /// Decides what to keep and what to download next, starting at the place the player reads.
    private func pump() {
        guard !gone, !bad, !lost else { return }
        let room = room, first = position / Self.part, count = (size + Self.part - 1) / Self.part
        let last = min(count - 1, (position + limit(room)) / Self.part)
        guard first <= last else { return }
        let others = readers.filter { $0 !== main && $0.end > $0.at }.map { $0.at / Self.part }
        // What was downloaded stays until its memory is needed, the longest unused first, so jumping back costs no data.
        let unused = parts.keys.filter { ($0 < first || $0 > last) && !others.contains($0) }
        for index in unused { cancel(index) }
        let over = unused.count + last - first + 1 + others.count - room / Self.part
        if over > 0 {
            for index in unused.sorted(by: { parts[$0]!.used < parts[$1]!.used }).prefix(over) { parts[index] = nil }
        }
        guard !asleep, Date() >= rest else { return }
        if lines < Self.top, Date() >= more, lines < Self.usual || duration > 0 && filled(first, last) < Self.short * Double(size) / duration {
            lines += 1; more = Date().addingTimeInterval(1)
        }
        for index in others + Array(first...last) where loads.count < lines && index < count {
            let part = parts[index]
            if part?.task == nil && part?.full != true { load(index) }
        }
    }
    /// Bytes that are ready in one piece after the place the player reads.
    private func filled(_ first: Int, _ last: Int) -> Double {
        var bytes = 0
        for index in first...last { bytes += parts[index]?.data.count ?? 0; if parts[index]?.full != true { break } }
        return Double(bytes)
    }
    private func cancel(_ index: Int) {
        guard let part = parts[index], let task = part.task else { return }
        part.task = nil; loads[task.taskIdentifier] = nil; task.cancel()
    }
    private func load(_ index: Int) {
        let part = parts[index] ?? Part(size: min(Self.part, size - index * Self.part))
        parts[index] = part
        var request = URLRequest(url: address)
        request.setValue("bytes=\(index * Self.part + part.data.count)-\(index * Self.part + part.size - 1)", forHTTPHeaderField: "Range")
        let task = session.dataTask(with: request)
        part.task = task; part.used = Date(); loads[task.taskIdentifier] = index
        task.resume()
    }
    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        let answer = response as? HTTPURLResponse
        if answer?.statusCode == 206, let url = answer?.url { address = url; completionHandler(.allow) } else { completionHandler(.cancel) }
    }
    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard !gone, let index = loads[dataTask.taskIdentifier], let part = parts[index] else { return }
        part.data.append(data.prefix(part.size - part.data.count))
        got += data.count
        readers.forEach(flow)
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard !gone, let index = loads.removeValue(forKey: task.taskIdentifier) else { return } // not wanted any more
        parts[index]?.task = nil
        if parts[index]?.full == true { fails = 0 }
        else {
            let status = (task.response as? HTTPURLResponse)?.statusCode ?? 206
            // A server that is busy for a moment (502) only gets the same question again. 503 and the 400s mean too many
            // connections, sometimes only until it has noticed that older ones are closed, so one more is tried again later.
            let busy = status >= 500 && status != 503, refused = status != 206 && !busy, alone = loads.isEmpty
            let first = Date() >= rest // several connections that break together are one failure
            if refused {
                lines = max(1, loads.count)
                if first { pause = min(120, pause * 2) }
                more = Date().addingTimeInterval(pause)
                if alone { address = original } // or the link has run out
            }
            if first && (alone || status == 206) { fails += 1 }
            if fails > 8 { bad = true }
            let wait = alone || status == 206 ? min(4, 0.25 * Double(fails + 1)) : 0.3
            rest = max(rest, Date().addingTimeInterval(wait))
            queue.asyncAfter(deadline: .now() + wait + 0.01) { [weak self] in self?.pump() }
        }
        readers.forEach(flow)
        pump()
    }

    // MARK: Serving

    private func accept(_ connection: NWConnection) {
        guard !gone else { connection.cancel(); return }
        let reader = Reader(connection)
        readers.append(reader)
        connection.stateUpdateHandler = { [weak self, weak reader] state in
            guard let self, let reader else { return }
            switch state {
            case .failed, .cancelled: self.drop(reader)
            default: break
            }
        }
        connection.start(queue: queue)
        receive(reader, Data())
    }
    private func receive(_ reader: Reader, _ before: Data) {
        reader.connection.receive(minimumIncompleteLength: 1, maximumLength: 16_384) { [weak self, weak reader] data, _, closed, error in
            guard let self, let reader, !reader.over else { return }
            let text = before + (data ?? Data())
            if reader.end == 0, let head = text.range(of: Data("\r\n\r\n".utf8)) {
                self.answer(reader, String(decoding: text[..<head.lowerBound], as: UTF8.self))
            }
            if closed || error != nil || text.count > 65_536 { self.drop(reader); return }
            self.receive(reader, reader.end == 0 ? text : Data()) // also notices that VLC has hung up
        }
    }
    private func answer(_ reader: Reader, _ head: String) {
        let rows = head.components(separatedBy: "\r\n"), request = rows[0].split(separator: " ")
        func reply(_ status: String, _ fields: [String] = [], then: @escaping @Sendable () -> Void) {
            let text = (["HTTP/1.1 " + status] + fields + ["Connection: close", "", ""]).joined(separator: "\r\n")
            reader.connection.send(content: Data(text.utf8), completion: .contentProcessed { _ in then() })
        }
        let finish: @Sendable () -> Void = { [weak self, weak reader] in if let reader { self?.finish(reader) } }
        guard request.count >= 2, request[1] == path, request[0] == "GET" || request[0] == "HEAD" else { reply("404 Not Found", ["Content-Length: 0"], then: finish); return }
        let range = rows.first { $0.lowercased().hasPrefix("range:") }?.components(separatedBy: "=").last?
            .split(separator: "-", omittingEmptySubsequences: false).map { Int($0.trimmingCharacters(in: .whitespaces)) }
        var from = 0, to = size - 1
        if let range, range.count == 2 {
            if let start = range[0] { from = start; if let end = range[1] { to = min(to, end) } }
            else if let tail = range[1] { from = max(0, size - tail) }
        }
        guard from <= to else { reply("416 Range Not Satisfiable", ["Content-Range: bytes */\(size)", "Content-Length: 0"], then: finish); return }
        let type = path.hasSuffix("mkv") ? "video/x-matroska" : path.hasSuffix("avi") ? "video/x-msvideo" : "video/mp4"
        let fields = ["Content-Type: " + type, "Accept-Ranges: bytes", "Content-Length: \(to - from + 1)"] + (range == nil ? [] : ["Content-Range: bytes \(from)-\(to)/\(size)"])
        if request[0] == "HEAD" { reply(range == nil ? "200 OK" : "206 Partial Content", fields, then: finish); return }
        reader.at = from; reader.end = to + 1; reader.sending = true
        if main == nil { lead(reader) }
        reply(range == nil ? "200 OK" : "206 Partial Content", fields) { [weak self, weak reader] in
            guard let self, let reader else { return }
            reader.sending = false
            self.flow(reader)
        }
        pump()
    }
    /// This read is where the film plays.
    private func lead(_ reader: Reader) {
        // A player also asks again for a place it already had; only a place that is not joined to what is ready is a jump.
        let near = min(reader.at, position) / Self.part, far = max(reader.at, position) / Self.part
        if far - near > 2, !(near..<far).allSatisfy({ parts[$0]?.full == true }) { jumped = Date(); pause = 5 }
        main = reader; position = reader.at
    }
    /// Hands the player what is there. A second, short read (the index at the end) must not move the download place.
    private func flow(_ reader: Reader) {
        guard !reader.sending, !reader.over, reader.end > 0 else { return }
        if bad { drop(reader); return }
        guard reader.at < reader.end else { finish(reader); return }
        let index = reader.at / Self.part, offset = reader.at - index * Self.part
        guard let part = parts[index], part.data.count > offset else { return }
        let count = min(Self.slice, part.data.count - offset, reader.end - reader.at)
        let content = part.data.subdata(in: offset..<(offset + count))
        part.used = Date()
        reader.sending = true; reader.at += count; reader.sent += count
        if main !== reader && (main == nil || reader.sent >= 8 << 20) { lead(reader) }
        if main === reader { position = min(reader.at, size - 1) }
        reader.connection.send(content: content, completion: .contentProcessed { [weak self, weak reader] error in
            guard let self, let reader else { return }
            reader.sending = false
            if error != nil { self.drop(reader); return }
            self.flow(reader)
            self.pump()
        })
    }
    private func finish(_ reader: Reader) {
        guard !reader.over else { return }
        reader.over = true
        readers.removeAll { $0 === reader }
        if main === reader { main = nil }
        reader.connection.send(content: nil, contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { _ in reader.connection.cancel() })
    }
    private func drop(_ reader: Reader) {
        guard !reader.over else { return }
        reader.over = true
        readers.removeAll { $0 === reader }
        if main === reader { main = nil }
        reader.connection.cancel()
    }
}
