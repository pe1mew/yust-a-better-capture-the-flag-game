import CoreBluetooth
import CryptoKit
import Foundation

/// The formats of the draft PROTOCOL.md that this trial needs, with made-up contents. The same as Formats.java.
enum Formats {
    // MARK: Join code

    private static let base45 = Array("0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:")
    static let codeSize = 328, teams = 7

    /// The largest hunters' code. The token file key is replaced by a check over the bytes before it.
    static func code(_ now: Int) -> String {
        let big = { (number: Int) in withUnsafeBytes(of: UInt32(number).bigEndian) { Array($0) } }
        var code: [UInt8] = [2, 1, 2, 3, 4] + big(now) + [1, 0]
        code += big(now + 3600) + big(now + 10800) + random(16)
        code += sha256(code).prefix(16)
        code += random(33) + [UInt8(teams)] + (1...teams).map(UInt8.init)
        code += random(33 * (teams - 1)) + [37, 4]
        code += [UInt8](repeating: UInt8(ascii: "x"), count: codeSize - code.count)
        return "CTF6:" + toBase45(code)
    }

    /// Seconds since the code was made, or nil if it is not a good code.
    static func age(_ text: String, _ now: Int) -> Int? {
        guard text.hasPrefix("CTF6:"), let code = fromBase45(text.dropFirst(5)), code.count == codeSize, code[0] == 2,
              code[84] == teams, Array(code[35..<51]) == Array(sha256(Array(code[..<35])).prefix(16)) else { return nil }
        return now - code[5..<9].reduce(0) { $0 << 8 | Int($1) }
    }

    private static func toBase45(_ data: [UInt8]) -> String {
        var out = ""
        for i in stride(from: 0, to: data.count, by: 2) {
            let pair = i + 1 < data.count
            var n = pair ? Int(data[i]) << 8 | Int(data[i + 1]) : Int(data[i])
            for _ in 0..<(pair ? 3 : 2) {
                out.append(base45[n % 45])
                n /= 45
            }
        }
        return out
    }

    private static func fromBase45(_ text: Substring) -> [UInt8]? {
        let digits = text.compactMap { base45.firstIndex(of: $0) }
        guard digits.count == text.count, digits.count % 3 != 1 else { return nil }
        var out: [UInt8] = []
        for i in stride(from: 0, to: digits.count, by: 3) {
            let part = digits[i..<min(i + 3, digits.count)], n = part.reversed().reduce(0) { 45 * $0 + $1 }
            guard n < (part.count == 3 ? 65536 : 256) else { return nil }
            out += part.count == 3 ? [UInt8(n >> 8), UInt8(n & 0xFF)] : [UInt8(n)]
        }
        return out
    }

    // MARK: Bluetooth

    /// Announcement of a leader who receives: kind 3, team 1, game 01020304, score 0.
    static let announced = CBUUID(string: "7c9e0010-5a1d-4c3b-0301-010203040000")
    static let service = CBUUID(string: "7c9e0011-5a1d-4c3b-9f27-c7fde3000001")
    static let message = CBUUID(string: "7c9e0012-5a1d-4c3b-9f27-c7fde3000001")
    static let select = CBUUID(string: "7c9e0013-5a1d-4c3b-9f27-c7fde3000001")
    static let answer = CBUUID(string: "7c9e0014-5a1d-4c3b-9f27-c7fde3000001")

    static let part = 500, maxMessage = 64 * 1024
    /// As large as handing in 500 tokens, and its answer.
    static let handIn = 44737, receiptSize = 12 + 3 + 6 * 500 + 16

    /// Everything of the announcement except the score.
    static func isReceiver(_ uuid: CBUUID) -> Bool {
        uuid.data.count == 16 && uuid.data.prefix(14) == announced.data.prefix(14)
    }

    static func parts(_ data: [UInt8], _ size: Int) -> Int {
        (data.count + size - 5) / (size - 4)
    }

    /// Part n: number, count, data; in total at most size bytes.
    static func part(_ data: [UInt8], _ n: Int, _ size: Int) -> [UInt8] {
        let start = n * (size - 4), count = parts(data, size)
        return [UInt8(n >> 8), UInt8(n & 0xFF), UInt8(count >> 8), UInt8(count & 0xFF)]
            + data[start..<min(start + size - 4, data.count)]
    }

    /// Puts together a message or answer that comes in parts.
    struct Joiner {
        private var received: [UInt8] = []
        private var next = 0
        private(set) var broken = false

        /// Everything once the last part is in, and nil before that.
        mutating func add(_ part: [UInt8]) -> [UInt8]? {
            guard part.count >= 5, !broken else { broken = true; return nil }
            let n = Int(part[0]) << 8 | Int(part[1]), count = Int(part[2]) << 8 | Int(part[3])
            guard n == next, n < count, received.count + part.count <= maxMessage else { broken = true; return nil }
            received += part[4...]
            next += 1
            return next == count ? received : nil
        }
    }

    /// In this trial the answer starts with the hash of the message, so that the sender knows that it came in whole.
    static func receipt(_ message: [UInt8]) -> [UInt8] {
        sha256(message) + random(receiptSize - 32)
    }

    static func matches(_ answer: [UInt8], _ message: [UInt8]) -> Bool {
        answer.count == receiptSize && Array(answer.prefix(32)) == sha256(message)
    }

    static func random(_ size: Int) -> [UInt8] {
        (0..<size).map { _ in UInt8.random(in: 0...255) }
    }

    static func sha256(_ data: [UInt8]) -> [UInt8] {
        Array(SHA256.hash(data: data))
    }
}
