import CommonCrypto
import Foundation

/// The connection to a card: Core NFC on a phone, a simulated card in tests. Throws CardError.lost when the card is gone.
protocol CardLink {
    func transceive(_ command: [UInt8]) throws -> [UInt8]
}

enum CardError: Error {
    /// The connection broke: tap the same card again.
    case lost(String)
    /// The card answered, but refused the command or gave a wrong reply.
    case card(String, status: Int)
    /// The token or card was refused; the message is meant for the player. `empty` is not a problem: there is no token.
    case refused(String, empty: Bool)
    /// Something else is wrong, such as a key of the wrong size.
    case problem(String)

    var message: String {
        switch self {
        case .lost(let text), .card(let text, _), .refused(let text, _), .problem(let text): return text
        }
    }
}

/// Login and encrypted file access for NTAG424 DNA. Same protocol as prototype/ntag424.py.
final class Ntag424 {
    private static let select = hex("00A4040C07D276000085010100")!
    private static let zero = [UInt8](repeating: 0, count: 16)

    private let link: CardLink
    private var encKey: [UInt8] = [], macKey: [UInt8] = [], ti: [UInt8] = []
    private var counter = 0

    init(_ link: CardLink) {
        self.link = link
    }

    func select() throws {
        _ = try send(Self.select, expected: 0x9000)
    }

    /// Needs no login.
    func keyVersion(_ keyNo: UInt8) throws -> Int {
        guard let version = try command(0x64, [keyNo], expected: 0x9100).first else {
            throw CardError.card("card reply is too short", status: 0)
        }
        return Int(version)
    }

    func login(_ keyNo: UInt8, _ key: [UInt8]) throws {
        let first = try command(0x71, [keyNo, 0], expected: 0x91AF)
        guard first.count == 16 else { throw CardError.card("card reply is too short", status: 0) }
        let b = try cbc(key, Self.zero, first, encrypt: false)
        let a = randomBytes(16)
        let answer = try cbc(key, Self.zero, a + rotate(b), encrypt: true)
        let second = try command(0xAF, answer, expected: 0x9100)
        guard second.count == 32 else { throw CardError.card("card reply is too short", status: 0) }
        let plain = try cbc(key, Self.zero, second, encrypt: false)
        guard Array(plain[4..<20]) == rotate(a) else {
            throw CardError.card("card did not prove it knows the key", status: 0)
        }
        ti = Array(plain[0..<4])
        counter = 0
        let mix = Array(a[0..<2]) + (0..<6).map { a[2 + $0] ^ b[$0] } + Array(b[6..<16]) + Array(a[8..<16])
        encKey = try cmac(key, [0xA5, 0x5A, 0, 1, 0, 0x80] + mix)
        macKey = try cmac(key, [0x5A, 0xA5, 0, 1, 0, 0x80] + mix)
    }

    func read(_ file: UInt8, length: Int) throws -> [UInt8] {
        let data = try secure(0xAD, header(file, 0, length), nil)
        guard data.count == length else {
            throw CardError.card("read \(data.count) bytes, expected \(length)", status: 0)
        }
        return data
    }

    func write(_ file: UInt8, offset: Int = 0, _ data: [UInt8]) throws {
        _ = try secure(0x8D, header(file, offset, data.count), data)
    }

    /// Reads from a file that is open to everyone. Needs no login; call it before one.
    func readPublic(_ file: UInt8, offset: Int, length: Int) throws -> [UInt8] {
        try command(0xAD, header(file, offset, length), expected: 0x9100)
    }

    private func header(_ file: UInt8, _ offset: Int, _ length: Int) -> [UInt8] {
        [file] + [offset, length].flatMap { [UInt8($0 & 0xFF), UInt8($0 >> 8 & 0xFF), UInt8($0 >> 16 & 0xFF)] }
    }

    private func secure(_ cmd: UInt8, _ header: [UInt8], _ data: [UInt8]?) throws -> [UInt8] {
        var body = header
        if let data {
            body += try cbc(encKey, iv(0xA5, 0x5A), pad(data), encrypt: true)
        }
        let reply = try command(cmd, body + mac(cmd, body), expected: 0x9100)
        counter += 1
        guard reply.count >= 8 else { throw CardError.card("card reply is too short", status: 0) }
        let encrypted = Array(reply.dropLast(8))
        guard try Array(reply.suffix(8)) == mac(0, encrypted), encrypted.count % 16 == 0 else {
            throw CardError.card("card reply failed its integrity check", status: 0)
        }
        return encrypted.isEmpty ? [] : try unpad(cbc(encKey, iv(0x5A, 0xA5), encrypted, encrypt: false))
    }

    private var count: [UInt8] { [UInt8(counter & 0xFF), UInt8(counter >> 8 & 0xFF)] }

    private func iv(_ first: UInt8, _ second: UInt8) throws -> [UInt8] {
        try cbc(encKey, Self.zero, [first, second] + ti + count + [UInt8](repeating: 0, count: 8), encrypt: true)
    }

    /// The card uses every second byte of the CMAC.
    private func mac(_ first: UInt8, _ body: [UInt8]) throws -> [UInt8] {
        let full = try cmac(macKey, [first] + count + ti + body)
        return (0..<8).map { full[2 * $0 + 1] }
    }

    private func command(_ cmd: UInt8, _ data: [UInt8], expected: Int) throws -> [UInt8] {
        try send([0x90, cmd, 0, 0, UInt8(data.count)] + data + [0], expected: expected)
    }

    private func send(_ apdu: [UInt8], expected: Int) throws -> [UInt8] {
        let reply = try link.transceive(apdu)
        guard reply.count >= 2 else { throw CardError.lost("no reply from the card") }
        let status = Int(reply[reply.count - 2]) << 8 | Int(reply[reply.count - 1])
        guard status == expected else {
            throw CardError.card(String(format: "card answered %04X", status), status: status)
        }
        return Array(reply.dropLast(2))
    }
}

// MARK: - Helpers for bytes and AES

func hex(_ text: String) -> [UInt8]? {
    let digits = Array(text.utf8)
    guard digits.count % 2 == 0 else { return nil }
    var out: [UInt8] = []
    for i in stride(from: 0, to: digits.count, by: 2) {
        guard let high = Character(UnicodeScalar(digits[i])).hexDigitValue,
              let low = Character(UnicodeScalar(digits[i + 1])).hexDigitValue else { return nil }
        out.append(UInt8(high << 4 | low))
    }
    return out
}

func hex(_ data: [UInt8]) -> String {
    data.map { String(format: "%02x", $0) }.joined()
}

/// Reads a big-endian number.
func number(_ data: [UInt8], at offset: Int, size: Int = 4) -> Int {
    data[offset..<offset + size].reduce(0) { $0 << 8 | Int($1) }
}

func randomBytes(_ count: Int) -> [UInt8] {
    var random = SystemRandomNumberGenerator()
    return (0..<count).map { _ in UInt8.random(in: 0...255, using: &random) }
}

func cbc(_ key: [UInt8], _ iv: [UInt8], _ data: [UInt8], encrypt: Bool) throws -> [UInt8] {
    guard key.count == kCCKeySizeAES128, data.count % 16 == 0 else { throw CardError.problem("wrong size for AES") }
    var out = [UInt8](repeating: 0, count: data.count), written = 0
    let result = CCCrypt(CCOperation(encrypt ? kCCEncrypt : kCCDecrypt), CCAlgorithm(kCCAlgorithmAES), 0,
                         key, key.count, iv, data, data.count, &out, out.count, &written)
    guard result == kCCSuccess, written == data.count else { throw CardError.problem("AES failed") }
    return out
}

/// AES-CMAC (RFC 4493); iOS has no standard implementation.
func cmac(_ key: [UInt8], _ data: [UInt8]) throws -> [UInt8] {
    let zero = [UInt8](repeating: 0, count: 16)
    var subkey = shift(try cbc(key, zero, zero, encrypt: true))
    let whole = !data.isEmpty && data.count % 16 == 0
    var padded = whole ? data : pad(data)
    if !whole {
        subkey = shift(subkey)
    }
    for i in 0..<16 {
        padded[padded.count - 16 + i] ^= subkey[i]
    }
    return Array(try cbc(key, zero, padded, encrypt: true).suffix(16))
}

private func shift(_ block: [UInt8]) -> [UInt8] {
    var out = (0..<16).map { block[$0] << 1 | ($0 < 15 ? block[$0 + 1] >> 7 : 0) }
    if block[0] & 0x80 != 0 {
        out[15] ^= 0x87
    }
    return out
}

private func pad(_ data: [UInt8]) -> [UInt8] {
    let padded = data + [0x80]
    return padded + [UInt8](repeating: 0, count: (16 - padded.count % 16) % 16)
}

private func unpad(_ data: [UInt8]) throws -> [UInt8] {
    guard let end = data.lastIndex(where: { $0 != 0 }), data[end] == 0x80 else {
        throw CardError.card("bad padding in card reply", status: 0)
    }
    return Array(data[..<end])
}

private func rotate(_ block: [UInt8]) -> [UInt8] {
    Array(block[1..<16]) + [block[0]]
}
