import Foundation
import CoreFoundation

struct SubtitleCue: Sendable {
    let start: Double
    let end: Double
    let text: String

    static func parse(_ input: String) -> [SubtitleCue] {
        let normalized = input.replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n").replacingOccurrences(of: "\u{FEFF}", with: "")
        let blocks = normalized.replacingOccurrences(of: #"\n[ \t]*\n+"#, with: "\n\n", options: .regularExpression)
        let cues: [SubtitleCue] = blocks.components(separatedBy: "\n\n").compactMap { block in
            let lines = block.components(separatedBy: "\n")
            guard let index = lines.firstIndex(where: { $0.contains("-->") }) else { return nil }
            let times = lines[index].components(separatedBy: "-->")
            guard times.count == 2, let start = timestamp(times[0]),
                  let stop = times[1].split(whereSeparator: \.isWhitespace).first, let end = timestamp(String(stop)),
                  end > start else { return nil }
            let text = lines.dropFirst(index + 1).joined(separator: "\n")
                .replacingOccurrences(of: "<[^>]+>|\\{\\\\an?\\d+\\}", with: "", options: .regularExpression)
                .replacingOccurrences(of: "&amp;", with: "&").replacingOccurrences(of: "&lt;", with: "<")
                .replacingOccurrences(of: "&gt;", with: ">").replacingOccurrences(of: "&nbsp;", with: " ")
                .replacingOccurrences(of: "&lrm;", with: "").replacingOccurrences(of: "&rlm;", with: "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty else { return nil }
            return SubtitleCue(start: start, end: end, text: text)
        }
        return correctDirection(cues).sorted { $0.start < $1.start }
    }

    static func text(_ data: Data) -> String? {
        if let utf8 = String(data: data, encoding: .utf8) { return utf8 }
        if data.starts(with: [0xFF, 0xFE]) || data.starts(with: [0xFE, 0xFF]) {
            return String(data: data, encoding: .utf16)
        }
        let arabic = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(
            CFStringEncoding(CFStringEncodings.windowsArabic.rawValue)))
        return String(data: data, encoding: arabic)
    }

    private static func timestamp(_ value: String) -> Double? {
        let parts = value.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: ".").split(separator: ":")
        guard (2...3).contains(parts.count), parts.allSatisfy({ (Double($0) ?? -1) >= 0 }) else { return nil }
        let time = parts.reduce(0) { $0 * 60 + (Double($1) ?? 0) }
        return time.isFinite ? time : nil
    }

    // Adapted from thesaikodelik/30nama-apps (MIT), Core/Subtitles.swift.
    // Detect old subtitles whose punctuation was typed for a left-to-right player.
    private static func correctDirection(_ cues: [SubtitleCue]) -> [SubtitleCue] {
        func hasRTL(_ line: Substring) -> Bool {
            line.unicodeScalars.contains { scalar in
                (0x0590...0x08FF).contains(scalar.value) || (0xFB1D...0xFDFF).contains(scalar.value) ||
                    (0xFE70...0xFEFC).contains(scalar.value)
            }
        }
        let persianLetters: Set<Unicode.Scalar> = ["پ", "چ", "ژ", "گ"]
        let persian = cues.contains { $0.text.unicodeScalars.contains(where: persianLetters.contains) }
        let lines = cues.flatMap { $0.text.split(separator: "\n") }.filter(hasRTL)
        guard !lines.isEmpty else { return cues }
        let punctuation: Set<Character> = [".", "!", "?", "…", ":"]
        var leading = 0, trailing = 0
        for line in lines {
            let text = line.trimmingCharacters(in: .whitespaces)
            if let first = text.first, punctuation.contains(first) { leading += 1 }
            if let last = text.last, punctuation.contains(last) { trailing += 1 }
        }
        let isolateStart = leading > trailing ? "\u{2066}" : "\u{2067}"
        let replacements: [Unicode.Scalar: Unicode.Scalar] = ["ي": "ی", "ى": "ی", "ك": "ک"]
        return cues.map { cue in
            let text = cue.text.split(separator: "\n", omittingEmptySubsequences: false).map { line -> String in
                guard hasRTL(line) else { return String(line) }
                var result = String.UnicodeScalarView()
                for scalar in line.unicodeScalars { result.append(persian ? replacements[scalar] ?? scalar : scalar) }
                return isolateStart + String(result) + "\u{2069}"
            }.joined(separator: "\n")
            return SubtitleCue(start: cue.start, end: cue.end, text: text)
        }
    }
}

struct SubtitleTrack {
    private let cues: [SubtitleCue]
    private let latestEnds: [Double]

    init(_ cues: [SubtitleCue] = []) {
        self.cues = cues
        var end = 0.0
        latestEnds = cues.map { cue in end = max(end, cue.end); return end }
    }

    func text(at time: Double) -> String {
        var lower = 0, upper = cues.count
        while lower < upper {
            let middle = (lower + upper) / 2
            if cues[middle].start <= time { lower = middle + 1 } else { upper = middle }
        }
        var index = lower - 1
        while index >= 0 && latestEnds[index] > time {
            if cues[index].end > time { return cues[index].text }
            index -= 1
        }
        return ""
    }
    var isEmpty: Bool { cues.isEmpty }
}
