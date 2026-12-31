import CoreBluetooth
import os

/// Offers one message over Bluetooth LE. The Master connects, reads the parts and writes the answer.
/// Everything here runs on the main queue.
final class MessageServer: NSObject, CBPeripheralManagerDelegate {
    enum Event {
        case connected
        /// The other side says it can't read our message. Not proven, so keep waiting.
        case notReadable(Int)
        case failed(title: String, text: String)
    }

    // Waiting times, as agreed in PROTOCOL.md.
    /// How long to offer a message to the Master.
    static let offer: TimeInterval = 120
    /// The Master is gone if nothing happens for this long. An iPhone can't close the connection itself.
    static let idle: TimeInterval = 15
    /// Wait this long after confirming the last part, so that the confirmation still gets out.
    static let close: TimeInterval = 0.5

    private static let service = CBUUID(string: "7c9e0001-5a1d-4c3b-9f27-c7fde3000001")
    private static let select = CBUUID(string: "7c9e0002-5a1d-4c3b-9f27-c7fde3000001")
    private static let data = CBUUID(string: "7c9e0003-5a1d-4c3b-9f27-c7fde3000001")
    private static let answer = CBUUID(string: "7c9e0004-5a1d-4c3b-9f27-c7fde3000001")
    private static let log = Logger(subsystem: "nl.pe1mew.ctfdemo", category: "bluetooth")

    private struct Session {
        var chunk = 0
        var answer: Exchange.Answer
    }

    private let exchange: Exchange
    private let finished: ([UInt8]) throws -> Void
    private let event: (Event) -> Void
    private var manager: CBPeripheralManager?
    private var sessions: [UUID: Session] = [:]
    private var done = false
    private var lastRequest = Date.distantPast

    /// `finished` must store the result before it returns: the Master is told right after.
    init(_ exchange: Exchange, finished: @escaping ([UInt8]) throws -> Void, event: @escaping (Event) -> Void) {
        self.exchange = exchange
        self.finished = finished
        self.event = event
        super.init()
        manager = CBPeripheralManager(delegate: self, queue: .main)  // asks for permission the first time
    }

    /// True while the Master is busy with our message.
    var busy: Bool { Date().timeIntervalSince(lastRequest) < Self.idle }

    /// Safe to call more than once.
    func stop() {
        done = true
        if manager?.state == .poweredOn {
            manager?.stopAdvertising()
            manager?.removeAllServices()
        }
        manager?.delegate = nil
        manager = nil
    }

    private func fail(_ title: String, _ text: String) {
        if !done {
            done = true
            event(.failed(title: title, text: text))
        }
    }

    func peripheralManagerDidUpdateState(_ manager: CBPeripheralManager) {
        switch manager.state {
        case .poweredOn:
            let service = CBMutableService(type: Self.service, primary: true)
            service.characteristics = [
                CBMutableCharacteristic(type: Self.select, properties: .write, value: nil, permissions: .writeable),
                CBMutableCharacteristic(type: Self.data, properties: .read, value: nil, permissions: .readable),
                CBMutableCharacteristic(type: Self.answer, properties: .write, value: nil, permissions: .writeable),
            ]
            manager.removeAllServices()
            manager.add(service)  // continues in didAdd
        case .poweredOff:
            fail("Bluetooth is off", "Switch on Bluetooth and try again.")
        case .unauthorized:
            fail("No permission", "Talking to the Master needs Bluetooth. Allow it in Settings, under CTF demo.")
        case .unsupported:
            fail("Bluetooth problem", "This device can't announce itself over Bluetooth.")
        default:
            break  // starting up, or a short interruption: another state follows
        }
    }

    func peripheralManager(_ manager: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        if let error {
            return fail("Bluetooth problem", "The phone could not start Bluetooth: \(error.localizedDescription)")
        }
        manager.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [Self.service]])
    }

    func peripheralManagerDidStartAdvertising(_ manager: CBPeripheralManager, error: Error?) {
        if let error {
            fail("Bluetooth problem", "The phone could not announce itself: \(error.localizedDescription)")
        }
    }

    func peripheralManager(_ manager: CBPeripheralManager, didReceiveRead request: CBATTRequest) {
        lastRequest = Date()
        guard request.characteristic.uuid == Self.data else {
            return manager.respond(to: request, withResult: .readNotPermitted)
        }
        let value = exchange.chunk(sessions[request.central.identifier]?.chunk ?? 0)
        // Long values are read in several requests, each with a higher offset.
        guard request.offset <= value.count else {
            return manager.respond(to: request, withResult: .invalidOffset)
        }
        request.value = Data(value[request.offset...])
        manager.respond(to: request, withResult: .success)
    }

    /// Several requests at once are the pieces of one long write. They get one reply, to the first.
    func peripheralManager(_ manager: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        guard let first = requests.first else { return }
        lastRequest = Date()
        var value: [UInt8] = []
        for request in requests {
            guard request.characteristic.uuid == first.characteristic.uuid, request.offset == value.count else {
                return manager.respond(to: first, withResult: .invalidOffset)
            }
            value += request.value ?? Data()
        }
        manager.respond(to: first, withResult: write(value, to: first.characteristic.uuid, from: first.central.identifier))
    }

    private func write(_ value: [UInt8], to characteristic: CBUUID, from central: UUID) -> CBATTError.Code {
        if characteristic == Self.select, value.count == 2 {
            let chunk = number(value, at: 0, size: 2)
            if chunk == 0 || sessions[central] == nil {
                // An iPhone doesn't say when a connection starts, but the Master always starts with part 0.
                sessions[central] = Session(answer: exchange.newAnswer())
                if !done { event(.connected) }
            }
            sessions[central]?.chunk = chunk
            return .success
        }
        guard characteristic == Self.answer, !done else { return .unlikelyError }
        if let reason = Exchange.plainRefusal(value) {
            event(.notReadable(reason))
            return .success
        }
        do {
            guard let session = sessions[central] else { return .unlikelyError }
            if let plain = try session.answer.add(value) {
                try finished(plain)
                done = true  // only now: if saving failed, the Master may try again
            }
            return .success
        } catch {
            Self.log.warning("answer refused: \(String(describing: error), privacy: .public)")
            return .unlikelyError
        }
    }
}
