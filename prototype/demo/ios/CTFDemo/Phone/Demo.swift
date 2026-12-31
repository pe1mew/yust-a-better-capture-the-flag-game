import AVFoundation
import SwiftUI
import os

/// Everything behind the one screen: join, take tokens off cards, check a card, and hand the tokens in.
/// Used on the main queue only, except where a card is handled.
final class Demo: ObservableObject {
    enum Tone {
        case good, bad, warning, neutral
    }

    @Published private(set) var tone = Tone.neutral
    @Published private(set) var title = ""
    @Published private(set) var text = ""
    @Published private(set) var talking = false
    @Published private(set) var reading = false
    @Published var scanning = false

    private var store: SavedStore?
    private var setup: Setup?
    private var server: MessageServer?
    private var reader: CardReader?
    private var timeout: Timer?
    private static let log = Logger(subsystem: "nl.pe1mew.ctfdemo", category: "cards")

    init() {
        do {
            let folder = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                     appropriateFor: nil, create: true)
            let store = try SavedStore(file: folder.appendingPathComponent("demo.json"))
            self.store = store
            setup = store.contents.setup.flatMap(Setup.init)
            showReady()
        } catch {
            show(.bad, "Error", "The saved data could not be read, so nothing was changed. \(error.localizedDescription)")
        }
    }

    // MARK: What the screen shows

    var counts: String {
        let saved = store?.contents ?? .init()
        return "Tokens collected: \(saved.count)\nStill to hand in: \(saved.tokens.count)\nHanded in: \(saved.handed)"
    }

    var talkButton: String { talking ? "Stop" : setup != nil && grant == nil ? "Join the game" : "Hand in tokens" }
    var cardButton: String { grant == nil ? "Scan a card" : "Take a token" }
    /// Cards stay as they are while the phone is busy with the Master.
    var canRead: Bool { store != nil && CardReader.available && !talking && !reading }
    var canTalk: Bool { store != nil && !reading }

    private var grant: [UInt8]? { store?.contents.grant.flatMap { hex($0) } }

    private func show(_ tone: Tone, _ title: String, _ text: String) {
        self.tone = tone
        self.title = title
        self.text = text
    }

    private func showReady() {
        if !CardReader.available {
            show(.bad, "No NFC", "This device has no NFC, so it can't read cards.")
        } else if setup == nil {
            show(.neutral, "Not set up", "Scan the setup QR shown by the Master, or scan a card to see its status.")
        } else if grant == nil {
            show(.warning, "Not joined yet", "Stay close to the Master and press \"Join the game\".")
        } else {
            show(.neutral, "Ready", "\(setup!.role.name): press \"Take a token\" and hold a card against the top of the phone.")
        }
    }

    // MARK: Setup QR

    func scanSetup() {
        AVCaptureDevice.requestAccess(for: .video) { allowed in
            DispatchQueue.main.async {
                if allowed && AVCaptureDevice.default(for: .video) != nil {
                    self.scanning = true
                } else {
                    self.show(.warning, allowed ? "No camera" : "No permission", allowed ? "This device has no camera."
                        : "Scanning the QR needs the camera. Allow it in Settings, under CTF demo.")
                }
            }
        }
    }

    func scanned(_ text: String) {
        scanning = false
        guard let store, let new = Setup(text) else {
            return show(.bad, "Wrong QR", "This is not a setup QR from the demo Master.")
        }
        let master = hex(new.teamKey)
        do {
            try store.change {
                if $0.master != nil && $0.master != master {
                    $0 = SavedStore.Contents(phoneKey: $0.phoneKey)  // another Master numbers its tokens from 1 again
                }
                // The old grant may be for another role. Tokens that were not handed in yet are kept.
                $0.setup = text
                $0.master = master
                $0.grant = nil
                $0.tokenFileKey = nil
            }
        } catch {
            return show(.bad, "Error", "The phone could not save the setup.")
        }
        setup = new
        stopTalking()
        talkToMaster()
    }

    // MARK: Cards

    func readCard(onlyCheck: Bool) {
        guard canRead, let store else { return }
        var capture: Capture?
        if !onlyCheck, let setup, grant != nil, let key = store.contents.tokenFileKey.flatMap({ hex($0) }) {
            capture = try? Capture(tokenFileKey: key, teamPublicKey: setup.teamKey, team: setup.team)
        }
        reading = true
        if capture == nil {
            show(.neutral, "Check a card", "Hold a card against the phone. Nothing is taken from it.")
        } else {
            show(.neutral, "Take a token", "Hold a card against the phone.")
        }
        let reader = CardReader(handle: { card, uid in
            capture.map { self.take(card, uid, $0, store) } ?? self.check(card)
        }, closed: { problem in
            self.reading = false
            self.reader = nil
            if let problem {
                // A half taken token matters more than why reading stopped.
                if self.title != Self.halfTaken { self.show(.warning, "No card read", problem) }
            } else if self.title == "Check a card" || self.title == "Take a token" {
                self.showReady()  // cancelled
            }
        })
        self.reader = reader
        reader.start(capture == nil ? "Hold a card against the top of the phone. Nothing is taken from it."
                     : "Hold a card against the top of the phone.")
    }

    private static let halfTaken = "Scan this card again!"

    /// Runs in the background.
    private func take(_ card: GameCard, _ uid: [UInt8], _ capture: Capture, _ store: SavedStore) -> CardReader.Next {
        var steps = ""
        let start = Date()
        do {
            let token = try capture.run(card, uid: uid, store: store) { steps += "✓ \($0)\n" }
            let ms = Int(Date().timeIntervalSince(start) * 1000)
            Self.log.info("token taken in \(ms) ms")
            later(.good, "Token captured", "\(steps)\n\(token)\n\nTime: \(ms) ms")
            return .done("Token captured")
        } catch CardError.refused(let text, let empty) {
            later(empty ? .neutral : .bad, empty ? "Empty card" : "Refused",
                  empty ? "There is no token on this card." : "\(steps)\n\(text)")
            return .failed(text)
        } catch CardError.lost {
            if store.pending(hex(uid)) != nil {
                later(.bad, Self.halfTaken, "The token is only half taken. Hold the SAME card against the phone until it "
                      + "says that the token is captured.")
                return .again("Half taken! Hold the SAME card against the phone again.")
            }
            later(.warning, "Card moved too early", "Nothing was taken. Hold the card still until the phone is done.")
            return .again("Moved too early. Hold the card still.")
        } catch {
            let text = (error as? CardError)?.message ?? error.localizedDescription
            later(.bad, "Error", "\(steps)\n\(text)")
            return .failed(text)
        }
    }

    /// What a phone can do without joining: read the public status. Never changes the card. Runs in the background.
    private func check(_ card: GameCard) -> CardReader.Next {
        guard let status = try? card.status() else {
            later(.warning, "Card moved too early", "Hold the card still until the phone is done.")
            return .again("Moved too early. Hold the card still.")
        }
        guard status.gameCard else {
            later(.bad, "Not a game card", "This card was not prepared for the game.")
            return .failed("Not a game card")
        }
        later(status.value == CardStatus.carries ? .good : .neutral, status.description,
              "Checked. Nothing was taken from this card.")
        return .done(status.description)
    }

    private func later(_ tone: Tone, _ title: String, _ text: String) {
        DispatchQueue.main.async { self.show(tone, title, text) }
    }

    // MARK: Talking to the Master

    func talkPressed() {
        if talking {
            stopTalking()
            showReady()
        } else {
            talkToMaster()
        }
    }

    /// Join the game if this phone has no grant yet, and otherwise hand in the tokens.
    private func talkToMaster() {
        guard let store, let setup else {
            return show(.warning, "Not set up", "Scan the setup QR shown by the Master first.")
        }
        let tokens = store.tokensToHandIn, grant = grant
        if grant != nil && tokens.isEmpty {
            return show(.neutral, "Nothing to hand in", "Take a token off a card first.")
        }
        do {
            let phone = try EnclaveIdentity(store)
            let content = try grant.map { try Exchange.handIn(grant: $0, tokens: tokens) }
                ?? Exchange.joinRequest(invite: setup.invite, phoneKey: phone.publicKey)
            let exchange = try Exchange(masterKey: setup.masterKey, content: content, phone: phone)
            show(.warning, grant == nil ? "Joining…" : "Handing in…",
                 grant == nil ? "Stay close to the Master and leave the QR on its screen."
                 : "Click \"Receive tokens\" on the Master and stay close to it.")
            talking = true
            UIApplication.shared.isIdleTimerDisabled = true
            server = MessageServer(exchange, finished: { answer in
                if let reason = Exchange.refusal(answer) {
                    self.finish(.bad, "Refused", Self.refusalText(reason) + "\nNothing is lost.")
                } else if grant == nil {
                    try self.joined(answer, phone.publicKey, setup, store)
                } else {
                    try self.handedIn(answer, tokens, store)
                }
            }, event: { event in
                switch event {
                case .connected:
                    self.show(.warning, "Connected…", "Stay close to the Master.")
                case .notReadable(let reason):
                    self.show(.warning, "Not understood", Self.refusalText(reason) + "\nStill waiting for the right Master.")
                case .failed(let title, let text):
                    self.stopTalking()
                    self.show(.warning, title, text + "\nNothing is lost.")
                }
            })
            giveUp(after: MessageServer.offer)
        } catch {
            stopTalking()
            show(.bad, "Error", (error as? ExchangeError)?.message ?? error.localizedDescription)
        }
    }

    private func giveUp(after seconds: TimeInterval) {
        timeout = Timer.scheduledTimer(withTimeInterval: seconds, repeats: false) { _ in
            if self.server?.busy == true {
                return self.giveUp(after: 1)  // not in the middle of an exchange
            }
            self.stopTalking()
            self.show(.warning, "No answer", "The Master did not answer. Nothing is lost, so try again.")
        }
    }

    private func stopTalking() {
        timeout?.invalidate()
        timeout = nil
        server?.stop()
        server = nil
        talking = false
        UIApplication.shared.isIdleTimerDisabled = false
    }

    /// A little later, so that the Master still gets our reply before Bluetooth closes.
    private func finish(_ tone: Tone, _ title: String, _ text: String) {
        let finished = server
        DispatchQueue.main.asyncAfter(deadline: .now() + MessageServer.close) {
            guard let finished, finished === self.server else { return }  // stopped, and perhaps started again
            self.stopTalking()
            self.show(tone, title, text)
            UINotificationFeedbackGenerator().notificationOccurred(tone == .good ? .success : .warning)
        }
    }

    private func joined(_ answer: [UInt8], _ phoneKey: [UInt8], _ setup: Setup, _ store: SavedStore) throws {
        guard let joined = try Exchange.readJoined(answer, phoneKey: phoneKey, role: setup.role) else {
            return finish(.bad, "Not accepted", "This QR was already used, or a newer one has replaced it. Ask for a new QR.")
        }
        try store.change {
            $0.grant = hex(joined.grant)
            $0.tokenFileKey = hex(joined.tokenFileKey)
        }
        finish(.good, "You are a \(setup.role.name.lowercased())",
               "Press \"Take a token\" and hold a card against the top of the phone.")
    }

    private func handedIn(_ answer: [UInt8], _ tokens: [[UInt8]], _ store: SavedStore) throws {
        let results = try Exchange.readReceipt(answer, tokens: tokens)
        let amount = { (status: Exchange.Status) in results.filter { $0.status == status }.count }
        let counted = amount(.counted), already = amount(.alreadyCounted), refused = amount(.refused)
        try store.change { saved in
            results.forEach { saved.tokens[$0.serial] = nil }
            saved.handed += counted
        }
        finish(already + refused > 0 ? .warning : .good, "Tokens handed in", "\(counted) counted by the Master"
               + (already > 0 ? "\n\(already) already counted earlier" : "") + (refused > 0 ? "\n\(refused) refused" : ""))
    }

    private static func refusalText(_ reason: Int) -> String {
        switch reason {
        case Exchange.notReadable:
            return "This Master can't read messages from this phone. Is it the Master whose QR you scanned?"
        case Exchange.noGrant:
            return "The Master doesn't accept this phone's role. Ask for a new QR and join again."
        case Exchange.notSigned:
            return "The Master could not confirm that the message is from this phone. Ask for a new QR."
        case Exchange.masterProblem:
            return "The Master had a problem. Try again in a moment."
        default:
            return "The Master did not understand this app. Are both up to date?"
        }
    }
}
