import Foundation

/// The public status on a card: readable by any phone, without joining. Information, not proof.
struct CardStatus {
    static let empty = 1, carries = 2

    /// False for cards that were not prepared for the game.
    let gameCard: Bool
    /// 0 if the card has no status that this app understands.
    let team, value: Int

    static let notAGameCard = CardStatus(gameCard: false, team: 0, value: 0)

    var description: String {
        guard gameCard else { return "Not a game card" }
        let status = value == Self.empty ? "empty" : value == Self.carries ? "carries a token" : nil
        guard team != 0, let status else { return "Game card, unknown status" }
        let name = team <= 26 ? String(UnicodeScalar(UInt8(64 + team))) : String(team)
        return "Team \(name), \(status)"
    }
}

/// What the game needs from a card, so that every kind of card follows the same steps in Capture.
protocol GameCard {
    /// The public status. Works without a key.
    func status() throws -> CardStatus
    /// Get access to the token. Returns a short text for the player.
    func open(tokenFileKey: [UInt8], uid: [UInt8]) throws -> String
    /// Length byte, then the token or receipt. Only the first byte counts if it is 0.
    func contents() throws -> [UInt8]
    /// Remove the token and check that it is gone.
    func empty() throws
    /// Correct the public status after emptying, if this kind of card has a separate one. Never fails.
    func markEmpty(_ shown: CardStatus)
}

/// The normal game card: the token is behind a key, and the public status is separate.
final class Ntag424Card: GameCard {
    private static let statusFile: UInt8 = 2, statusOffset = 253, statusFormat: UInt8 = 1
    private static let tokenFile: UInt8 = 3, size = 128
    private static let onboarded = 0x42

    private let card: Ntag424

    init(_ link: CardLink) {
        card = Ntag424(link)
    }

    func status() throws -> CardStatus {
        do {
            try card.select()
            guard try card.keyVersion(3) == Self.onboarded else { return .notAGameCard }
            let raw = try card.readPublic(Self.statusFile, offset: Self.statusOffset, length: 3)
            let known = raw.count == 3 && raw[0] == Self.statusFormat && raw[1] != 0
            return CardStatus(gameCard: true, team: known ? Int(raw[1]) : 0, value: known ? Int(raw[2]) : 0)
        } catch CardError.card {
            return .notAGameCard
        }
    }

    func open(tokenFileKey: [UInt8], uid: [UInt8]) throws -> String {
        do {
            try card.login(3, cmac(tokenFileKey, [1] + uid + [3]))
        } catch CardError.card(_, status: 0x91AE) {
            throw CardError.refused("This card belongs to another game", empty: false)
        }
        return "Card is genuine"
    }

    func contents() throws -> [UInt8] {
        try card.read(Self.tokenFile, length: Self.size)
    }

    func empty() throws {
        let zeros = [UInt8](repeating: 0, count: Self.size)
        try card.write(Self.tokenFile, zeros)
        guard try contents() == zeros else { throw CardError.lost("the card is not empty yet") }
    }

    /// The token is what counts, so an error is ignored: the next game app that reads this card corrects the status.
    func markEmpty(_ shown: CardStatus) {
        if shown.team != 0 && shown.value != CardStatus.empty {
            try? card.write(Self.statusFile, offset: Self.statusOffset + 2, [UInt8(CardStatus.empty)])
        }
    }
}

/// An NTAG213, 215 or 216. It has no key: anyone can read, copy or erase its token. The signature on the token and
/// the Master's count still hold. See CONTRACT.md, section 7, for the layout and why the marker is special.
final class Ntag21xCard: GameCard {
    private static let sizes: Set<UInt8> = [0x12, 0x3E, 0x6D]  // NTAG213, 215 and 216
    private static let capability: UInt8 = 3, game: UInt8 = 15, marker: UInt8 = 16, body: UInt8 = 17
    private static let bodySize = 4 * 23

    private let link: CardLink

    init(_ link: CardLink) {
        self.link = link
    }

    /// Reads four pages at once; the card always gives that many.
    private func read(_ page: UInt8) throws -> [UInt8] {
        let reply = try link.transceive([0x30, page])
        guard reply.count == 16 else { throw CardError.lost("no good answer from the card") }
        return reply
    }

    func status() throws -> CardStatus {
        guard Self.sizes.contains(try read(Self.capability)[2]) else { return .notAGameCard }
        let pages = try read(Self.game)
        guard Array(pages[0..<3]) == [0x43, 0x46, 2], pages[3] != 0 else { return .notAGameCard }
        let length = Int(pages[4])
        let value = length == Capture.tokenSize ? CardStatus.carries
            : length == 0 || length == Capture.receiptSize ? CardStatus.empty : 0
        return CardStatus(gameCard: true, team: Int(pages[3]), value: value)
    }

    func open(tokenFileKey: [UInt8], uid: [UInt8]) -> String {
        "Card can be used"
    }

    func contents() throws -> [UInt8] {
        let length = try read(Self.marker)[0]
        var data: [UInt8] = []
        // A write that broke off can leave zeros, and those count as empty.
        while length != 0 && data.count < Self.bodySize {
            data += try read(Self.body + UInt8(data.count / 4))
        }
        return [length] + data.prefix(Self.bodySize) + [UInt8](repeating: 0, count: max(0, Self.bodySize - data.count))
    }

    /// One page decides. Never write it for another reason: if that breaks off, the token is gone.
    func empty() throws {
        let reply = try link.transceive([0xA2, Self.marker, 0, 0, 0, 0])
        guard reply.count == 1, reply[0] & 0x0F == 0x0A else {
            throw CardError.card("the card refused to be emptied", status: 0)
        }
        guard try read(Self.marker).prefix(4).allSatisfy({ $0 == 0 }) else {
            throw CardError.lost("the card is not empty yet")
        }
    }

    /// The length is the public status as well.
    func markEmpty(_ shown: CardStatus) {}
}
