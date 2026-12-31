import CryptoKit
import Foundation

enum Role: Int {
    case collector = 1, hunter = 2

    var name: String { self == .hunter ? "Hunter" : "Collector" }
}

/// The phone's own lasting P-256 key pair. A grant is worthless without it.
protocol Identity {
    /// 65 bytes, starting with 04.
    var publicKey: [UInt8] { get }
    /// ECDSA with SHA-256, as r and s of 32 bytes each.
    func sign(_ data: [UInt8]) throws -> [UInt8]
}

/// Why an answer was not accepted. The phone then changes nothing.
struct ExchangeError: Error {
    let message: String

    init(_ message: String) {
        self.message = message
    }
}

/// One encrypted, signed message to the Master and its answer. See PROTOCOL.md.
final class Exchange {
    enum Status: Int {
        case counted = 1, alreadyCounted, refused
    }

    /// Reasons why the Master refuses a whole message.
    static let notUnderstood = 1, notSigned = 2, noGrant = 3, notReadable = 4, masterProblem = 5
    static let maxTokens = 500, chunkSize = 500
    private static let handInKind: UInt8 = 2, joinKind: UInt8 = 3
    private static let grantFields = 72, grantSize = grantFields + 64, maxAnswer = 16 * 1024

    private let message: [UInt8]
    private let answerKey: SymmetricKey

    /// Only tests choose the message key themselves.
    init(masterKey: [UInt8], content: [UInt8], phone: Identity, key: P256.KeyAgreement.PrivateKey = .init()) throws {
        let messageKey = Array(key.publicKey.x963Representation)
        let shared = try key.sharedSecretFromKeyAgreement(with: .init(x963Representation: masterKey))
        let derived = shared.hkdfDerivedSymmetricKey(using: SHA256.self, salt: Data(),
                                                     sharedInfo: Data("ctfdemo-keys-2".utf8) + messageKey + masterKey,
                                                     outputByteCount: 64).withUnsafeBytes { Array($0) }
        answerKey = SymmetricKey(data: derived[32...])
        let signature = try phone.sign(Array("ctfdemo-message-2".utf8) + messageKey + masterKey + content)
        // A nonce of zeros is safe, because this key encrypts exactly one message. Answers bring their own.
        let box = try AES.GCM.seal(content + signature, using: SymmetricKey(data: derived[..<32]),
                                   nonce: .init(data: [UInt8](repeating: 0, count: 12)), authenticating: messageKey)
        let body = messageKey + box.ciphertext + box.tag
        message = withUnsafeBytes(of: UInt32(body.count).bigEndian) { Array($0) } + body
    }

    /// Part n of the message; empty after the end.
    func chunk(_ n: Int) -> [UInt8] {
        let start = min(n * Self.chunkSize, message.count)
        return Array(message[start..<min(start + Self.chunkSize, message.count)])
    }

    /// Puts together an answer that arrives in parts. One per connection.
    final class Answer {
        private let key: SymmetricKey
        private var received: [UInt8] = []
        private var next = 0

        fileprivate init(_ key: SymmetricKey) {
            self.key = key
        }

        /// Returns the decrypted answer once the last part is in, and nil before that.
        func add(_ part: [UInt8]) throws -> [UInt8]? {
            guard part.count >= 5 else { throw ExchangeError("answer part is too short") }
            let index = number(part, at: 0, size: 2), count = number(part, at: 2, size: 2)
            guard index == next, index < count, received.count <= Exchange.maxAnswer else {
                throw ExchangeError("answer part is out of order")
            }
            received += part[4...]
            next += 1
            guard next == count else { return nil }
            guard received.count >= 12 + 16 else { throw ExchangeError("answer is too short") }
            guard let plain = try? AES.GCM.open(.init(combined: received), using: key), !plain.isEmpty else {
                throw ExchangeError("answer is not from this Master, or is empty")
            }
            return Array(plain)
        }
    }

    func newAnswer() -> Answer {
        Answer(answerKey)
    }

    /// Reason if the whole message was refused, or nil for any other answer.
    static func refusal(_ answer: [UInt8]) -> Int? {
        answer.count == 2 && answer[0] == 0 ? Int(answer[1]) : nil
    }

    /// Reason if this part is a refusal without encryption, or nil. The Master sends that when it can't read our
    /// message. Anyone nearby could send it too, so show it, but don't act on it.
    static func plainRefusal(_ part: [UInt8]) -> Int? {
        part.count == 5 && Array(part[..<4]) == [0xFF, 0xFF, 0, 0] && part[4] != 0 ? Int(part[4]) : nil
    }

    // MARK: Joining

    static func joinRequest(invite: [UInt8], phoneKey: [UInt8]) -> [UInt8] {
        [joinKind] + invite + phoneKey
    }

    /// Returns nil if the Master refused the invite.
    static func readJoined(_ answer: [UInt8], phoneKey: [UInt8], role: Role) throws
        -> (grant: [UInt8], tokenFileKey: [UInt8])? {
        guard answer.count >= 2, answer[0] == joinKind else {
            throw ExchangeError("this is not an answer to a request to join")
        }
        guard answer[1] == 1 else { return nil }
        guard answer.count == 2 + grantSize + 16 else { throw ExchangeError("the answer has the wrong length") }
        let grant = Array(answer[2..<2 + grantSize])
        guard Int(grant[2]) == role.rawValue, Array(grant[7..<grantFields]) == phoneKey else {
            throw ExchangeError("the grant is not for this phone")
        }
        return (grant, Array(answer[(2 + grantSize)...]))
    }

    // MARK: Handing in

    static func handIn(grant: [UInt8], tokens: [[UInt8]]) throws -> [UInt8] {
        guard grant.count == grantSize, (1...maxTokens).contains(tokens.count),
              tokens.allSatisfy({ $0.count == Capture.tokenSize }) else {
            throw ExchangeError("nothing to hand in, or too much")
        }
        return [handInKind] + grant + [UInt8(tokens.count >> 8), UInt8(tokens.count & 0xFF)] + tokens.joined()
    }

    /// Result per token number. The answer must list exactly the tokens that were sent.
    static func readReceipt(_ answer: [UInt8], tokens: [[UInt8]]) throws -> [(serial: String, status: Status)] {
        let wrong = ExchangeError("receipt does not match this hand-in")
        guard answer.count == 3 + 6 * tokens.count, answer[0] == handInKind,
              number(answer, at: 1, size: 2) == tokens.count else { throw wrong }
        return try tokens.enumerated().map { index, token in
            let start = 3 + 6 * index
            let serial = "\(answer[start])-\(number(answer, at: start + 1))"
            guard serial == Capture.serial(token), let status = Status(rawValue: Int(answer[start + 5])) else {
                throw wrong
            }
            return (serial, status)
        }
    }
}

/// What is in the setup QR of the Master.
struct Setup {
    let role: Role
    let team: Int
    let teamKey, masterKey, invite: [UInt8]

    /// Nil if this is not a valid setup QR of the version that this app knows.
    init?(_ text: String) {
        guard let json = try? JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any],
              json["ctfdemo"] as? Int == 5,
              let role = (json["role"] as? Int).flatMap(Role.init), let team = json["team"] as? Int,
              let teamKey = (json["pub"] as? String).flatMap({ hex($0) }),
              let masterKey = (json["mk"] as? String).flatMap({ hex($0) }),
              let invite = (json["inv"] as? String).flatMap({ hex($0) }), invite.count == 16,
              (try? P256.Signing.PublicKey(x963Representation: teamKey)) != nil,
              (try? P256.KeyAgreement.PublicKey(x963Representation: masterKey)) != nil else { return nil }
        self.role = role
        self.team = team
        self.teamKey = teamKey
        self.masterKey = masterKey
        self.invite = invite
    }
}
