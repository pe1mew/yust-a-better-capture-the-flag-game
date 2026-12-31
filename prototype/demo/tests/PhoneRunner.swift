import CryptoKit
import Foundation

/// Runs the iPhone app's real card and message code on a Mac, with the same commands as PhoneRunner.java.
/// It also uses the app's real storage, in a temporary folder, and reads the file back from disk for every command.
@main
struct PhoneRunner {
    struct MemoryIdentity: Identity {
        let key = P256.Signing.PrivateKey()
        var publicKey: [UInt8] { Array(key.publicKey.x963Representation) }
        func sign(_ data: [UInt8]) throws -> [UInt8] { Array(try key.signature(for: data).rawRepresentation) }
    }

    struct FixedIdentity: Identity {
        let publicKey: [UInt8] = []
        let signature: [UInt8]
        func sign(_ data: [UInt8]) -> [UInt8] { signature }
    }

    struct Pipe: CardLink {
        func transceive(_ command: [UInt8]) throws -> [UInt8] {
            say("apdu " + hex(command))
            guard let reply = readLine(), reply != "cut", let data = hex(reply) else { throw CardError.lost("card lost") }
            return data
        }
    }

    static func say(_ text: String) {
        print(text)
        fflush(stdout)
    }

    static func main() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        var file = folder.appendingPathComponent("0.json"), phones = 0
        var phone = MemoryIdentity()
        var grant: [UInt8]?, content: [UInt8] = [], tokens: [[UInt8]] = []
        var role = Role.hunter
        var exchange: Exchange!, answer: Exchange.Answer!

        while let line = readLine() {
            let p = line.split(separator: " ").map(String.init)
            let bytes = { (index: Int) in hex(p[index])! }
            let store = try SavedStore(file: file)  // as if the app was started again
            switch p[0] {
            case "newphone":
                phones += 1
                file = folder.appendingPathComponent("\(phones).json")
                phone = MemoryIdentity()
                grant = nil
            case "token":
                try store.change { $0.tokens[Capture.serial(bytes(1))] = p[1] }
            case "join":
                role = Role(rawValue: Int(p[3])!)!
                content = Exchange.joinRequest(invite: bytes(2), phoneKey: phone.publicKey)
                exchange = try Exchange(masterKey: bytes(1), content: content, phone: phone)
            case "handin":
                tokens = store.tokensToHandIn
                content = try Exchange.handIn(grant: grant!, tokens: tokens)
                exchange = try Exchange(masterKey: bytes(1), content: content, phone: phone)
            case "fixed":
                exchange = try Exchange(masterKey: bytes(1), content: bytes(2), phone: FixedIdentity(signature: bytes(3)),
                                        key: .init(rawRepresentation: bytes(4)))
            case "pending":
                try store.setPending(p[1], bytes(2))
            case "content":
                say("=" + hex(content))
            case "key":
                say(hex(phone.publicKey))
            case "grant":
                if p.count > 1 { grant = bytes(1) }
                say(grant.map { hex($0) } ?? "none")
            case "count":
                say(String(store.contents.tokens.count))
            case "setup":  // the rest of the line: what this app makes of a setup QR
                let setup = Setup(String(line.dropFirst(6)))
                say(setup.map { "\($0.role.rawValue) \($0.team) \(hex($0.teamKey)) \(hex($0.masterKey)) \(hex($0.invite))" }
                    ?? "wrong")
            case "connect":
                answer = exchange.newAnswer()
            case "chunk":
                say("=" + hex(exchange.chunk(Int(p[1])!)))
            case "answer":
                do {
                    if let reason = Exchange.plainRefusal(bytes(1)) {
                        say("notice \(reason)")
                    } else if let plain = try answer.add(bytes(1)) {
                        if let reason = Exchange.refusal(plain) {
                            say("done refusal \(reason)")
                        } else if plain[0] == 3 {
                            let joined = try Exchange.readJoined(plain, phoneKey: phone.publicKey, role: role)
                            grant = joined?.grant
                            say(joined.map { "done joined " + hex($0.tokenFileKey) } ?? "done refused")
                        } else {
                            let results = try Exchange.readReceipt(plain, tokens: tokens)
                            try store.change { saved in results.forEach { saved.tokens[$0.serial] = nil } }
                            say("done {" + results.map { "\($0.serial)=\($0.status.rawValue)" }.joined(separator: ", ") + "}")
                        }
                    } else {
                        say("more")
                    }
                } catch let error as ExchangeError {
                    say("bad " + error.message)
                }
            default:
                let card: GameCard = p[0].hasSuffix("21x") ? Ntag21xCard(Pipe()) : Ntag424Card(Pipe())
                if p[0].hasPrefix("check") {
                    say((try? card.status().description) ?? "again")
                    continue
                }
                var result: String
                do {
                    let capture = try Capture(tokenFileKey: bytes(1), teamPublicKey: bytes(2), team: Int(p[3])!)
                    result = "ok " + (try capture.run(card, uid: bytes(4), store: store) { _ in })
                        .replacingOccurrences(of: "\n", with: " ")
                } catch CardError.refused(let text, _) {
                    result = "refused " + text
                } catch CardError.lost(let text) {
                    result = "again " + text
                } catch {
                    result = "error \(error)"
                }
                say("\(result) | collected \(store.contents.collected.count)")
            }
        }
    }
}
