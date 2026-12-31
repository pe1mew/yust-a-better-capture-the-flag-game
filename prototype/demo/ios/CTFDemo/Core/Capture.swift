import CryptoKit
import Foundation

/// What the phone remembers. Every call must be stored for good before it returns.
protocol TokenStore: AnyObject {
    func pending(_ uid: String) -> [UInt8]?
    func setPending(_ uid: String, _ token: [UInt8]) throws
    /// Forget a pending token that someone else turned out to have taken.
    func dropPending(_ uid: String) throws
    func isCollected(_ serial: String) -> Bool
    /// Keeps the token for the hand-in and drops the pending entry, in one step.
    func collect(_ serial: String, uid: String, token: [UInt8]) throws
}

/// Takes a token off a card: read, verify, save as pending, empty the card, confirm.
struct Capture {
    static let fieldsSize = 25, tokenSize = fieldsSize + 64, receiptSize = 26 + 64

    private let tokenFileKey: [UInt8]
    private let teamKey: P256.Signing.PublicKey
    private let team: Int

    init(tokenFileKey: [UInt8], teamPublicKey: [UInt8], team: Int) throws {
        guard tokenFileKey.count == 16 else { throw CardError.problem("token file key has the wrong size") }
        self.tokenFileKey = tokenFileKey
        teamKey = try P256.Signing.PublicKey(x963Representation: teamPublicKey)
        self.team = team
    }

    /// Returns a description of the captured token. CardError.lost means: tap the same card again.
    func run(_ card: GameCard, uid: [UInt8], store: TokenStore, step: (String) -> Void) throws -> String {
        let uidText = hex(uid)
        let shown = try card.status()
        guard shown.gameCard else { throw CardError.refused("This card is not onboarded", empty: false) }
        step(try card.open(tokenFileKey: tokenFileKey, uid: uid))

        let contents = try card.contents()
        var pending = store.pending(uidText)
        let length = Int(contents[0])
        if length == Self.receiptSize, let own = pending, Self.serial(own) == Self.receiptSerial(contents) {
            // Our tap failed before the card was emptied, and then a flag took the token.
            try store.dropPending(uidText)
            pending = nil
        }
        if length == 0 || length == Self.receiptSize {  // a flag's receipt stays on the card for the issuer
            guard let pending else {
                card.markEmpty(shown)
                throw CardError.refused("This card is empty", empty: true)
            }
            // An earlier tap emptied the card, but the connection broke before we heard so.
            step("Card was already emptied by the previous tap")
            try store.collect(Self.serial(pending), uid: uidText, token: pending)
            card.markEmpty(shown)
            return Self.describe(pending)
        }
        guard length == Self.tokenSize else {
            throw CardError.refused("The card holds something that is not a token", empty: false)
        }
        let token = Array(contents[1..<1 + length])
        try verify(token, uid: uid)
        step("Signature is valid and belongs to this card")
        guard !store.isCollected(Self.serial(token)) else {
            throw CardError.refused("This token was already collected", empty: false)
        }

        try store.setPending(uidText, token)
        try card.empty()
        step("Card is empty")
        try store.collect(Self.serial(token), uid: uidText, token: token)
        card.markEmpty(shown)
        return Self.describe(token)
    }

    private func verify(_ token: [UInt8], uid: [UInt8]) throws {
        let signature = try? P256.Signing.ECDSASignature(rawRepresentation: token[Self.fieldsSize...])
        guard let signature, teamKey.isValidSignature(signature, for: token[..<Self.fieldsSize]) else {
            throw CardError.refused("The signature is not valid: forged or damaged token", empty: false)
        }
        guard token[0] == 2, Int(token[1]) == team else {
            throw CardError.refused("The token is for another team or game version", empty: false)
        }
        guard Array(token[10..<17]) == uid else {
            throw CardError.refused("The token was copied from another card", empty: false)
        }
    }

    static func serial(_ token: [UInt8]) -> String {
        "\(token[1])-\(number(token, at: 2))"
    }

    /// Number of the token that a receipt is for: team at byte 10, counter at 11, after the length byte.
    private static func receiptSerial(_ contents: [UInt8]) -> String {
        "\(contents[11])-\(number(contents, at: 12))"
    }

    private static func describe(_ token: [UInt8]) -> String {
        let time = Date(timeIntervalSince1970: TimeInterval(number(token, at: 6)))
        return "Team \(token[1]), token number \(number(token, at: 2))\nIssued at "
            + DateFormatter.localizedString(from: time, dateStyle: .none, timeStyle: .medium)
    }
}
