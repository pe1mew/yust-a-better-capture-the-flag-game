import CoreNFC

/// Reads one card each time the player presses a button: an iPhone shows its own panel for that and can't do it by itself.
final class CardReader: NSObject, NFCTagReaderSessionDelegate {
    /// What to do after a tap.
    enum Next {
        case done(String)
        case failed(String)
        /// Something went wrong halfway: keep reading, so that the player can hold the card there again at once.
        case again(String)
    }

    private let handle: (GameCard, [UInt8]) -> Next
    private let closed: (_ problem: String?) -> Void
    private let work = DispatchQueue(label: "card")
    private var session: NFCTagReaderSession?
    private var finished = false  // only used on the queue of the session
    private static let callbacks = DispatchQueue(label: "nfc")

    /// `handle` runs in the background. `closed` runs on the main queue, with a text if no card was handled to the end.
    init(handle: @escaping (GameCard, [UInt8]) -> Next, closed: @escaping (String?) -> Void) {
        self.handle = handle
        self.closed = closed
    }

    static var available: Bool { NFCTagReaderSession.readingAvailable }

    func start(_ text: String) {
        session = NFCTagReaderSession(pollingOption: .iso14443, delegate: self, queue: Self.callbacks)
        guard let session else {
            closed("NFC is not available now.")
            return
        }
        session.alertMessage = text
        session.begin()
    }

    func tagReaderSessionDidBecomeActive(_ session: NFCTagReaderSession) {}

    func tagReaderSession(_ session: NFCTagReaderSession, didDetect tags: [NFCTag]) {
        guard tags.count == 1, let tag = tags.first else {
            return again(session, "Hold only one card against the phone.")
        }
        guard let (link, uid, simple) = Self.link(to: tag) else {
            return finish(session, .failed("This kind of card can't be used. The game uses NTAG424 DNA, or NTAG213, 215 "
                                           + "and 216."))
        }
        session.connect(to: tag) { error in
            if error != nil {
                return self.again(session, "Hold the card still against the top of the phone.")
            }
            self.work.async {  // the card's answers come in on the queue of the session, so don't block that
                let next = self.handle(simple ? Ntag21xCard(link) : Ntag424Card(link), uid)
                Self.callbacks.async { self.finish(session, next) }
            }
        }
    }

    func tagReaderSession(_ session: NFCTagReaderSession, didInvalidateWithError error: Error) {
        let done = finished
        self.session = nil
        let code = (error as? NFCReaderError)?.code
        let problem: String? = done || code == .readerSessionInvalidationErrorUserCanceled ? nil
            : code == .readerSessionInvalidationErrorSessionTimeout ? "No card was read. Press the button and try again."
            : "Reading stopped: \(error.localizedDescription)"
        DispatchQueue.main.async { self.closed(problem) }
    }

    private func finish(_ session: NFCTagReaderSession, _ next: Next) {
        switch next {
        case .again(let text):
            again(session, text)
        case .done(let text):
            finished = true
            session.alertMessage = text
            session.invalidate()
        case .failed(let text):
            finished = true
            session.invalidate(errorMessage: text)
        }
    }

    private func again(_ session: NFCTagReaderSession, _ text: String) {
        session.alertMessage = text
        session.restartPolling()
    }

    /// Nil for a kind of card that the game can't use. An iPhone doesn't report MIFARE Classic cards at all.
    private static func link(to tag: NFCTag) -> (CardLink, uid: [UInt8], simple: Bool)? {
        switch tag {
        case .iso7816(let card):
            return (Link { data, done in
                guard let command = NFCISO7816APDU(data: data) else { return done(nil) }
                card.sendCommand(apdu: command) { reply, sw1, sw2, error in
                    done(error == nil ? reply + [sw1, sw2] : nil)
                }
            }, Array(card.identifier), false)
        case .miFare(let card) where card.mifareFamily == .desfire:
            return (Link { data, done in
                guard let command = NFCISO7816APDU(data: data) else { return done(nil) }
                card.sendMiFareISO7816Command(command) { reply, sw1, sw2, error in
                    done(error == nil ? reply + [sw1, sw2] : nil)
                }
            }, Array(card.identifier), false)
        case .miFare(let card) where card.mifareFamily == .ultralight:
            return (Link { data, done in
                card.sendMiFareCommand(commandPacket: data) { reply, error in done(error == nil ? reply : nil) }
            }, Array(card.identifier), true)
        default:
            return nil
        }
    }

    /// Waits for each answer, so that the card code can go step by step, as on Android.
    private struct Link: CardLink {
        let send: (Data, @escaping (Data?) -> Void) -> Void

        func transceive(_ command: [UInt8]) throws -> [UInt8] {
            final class Box { var reply: Data? }
            let box = Box(), answered = DispatchSemaphore(value: 0)
            send(Data(command)) { reply in
                box.reply = reply
                answered.signal()
            }
            guard answered.wait(timeout: .now() + 3) == .success, let reply = box.reply else {
                throw CardError.lost("no reply from the card")
            }
            return Array(reply)
        }
    }
}
