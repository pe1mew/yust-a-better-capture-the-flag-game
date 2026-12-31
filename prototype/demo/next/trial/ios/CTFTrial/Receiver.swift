import CoreBluetooth

/// The leader's side: announces itself, and takes messages from everyone who connects.
final class Receiver: NSObject, CBPeripheralManagerDelegate {
    private struct Session {
        var message = Formats.Joiner()
        var answer: [UInt8]?
        var part = 0
        var started = Date()
    }

    private let log: (String) -> Void
    private var manager: CBPeripheralManager?
    private var sessions: [UUID: Session] = [:]

    init(_ log: @escaping (String) -> Void) {
        self.log = log
        super.init()
        manager = CBPeripheralManager(delegate: self, queue: .main)
    }

    func stop() {
        if manager?.state == .poweredOn {
            manager?.stopAdvertising()
            manager?.removeAllServices()
        }
        manager?.delegate = nil
        manager = nil
    }

    func peripheralManagerDidUpdateState(_ manager: CBPeripheralManager) {
        guard manager.state == .poweredOn else {
            return log("Bluetooth state \(manager.state.rawValue) (3 = no permission, 4 = off)")
        }
        let service = CBMutableService(type: Formats.service, primary: true)
        service.characteristics = [
            CBMutableCharacteristic(type: Formats.message, properties: .write, value: nil, permissions: .writeable),
            CBMutableCharacteristic(type: Formats.select, properties: .write, value: nil, permissions: .writeable),
            CBMutableCharacteristic(type: Formats.answer, properties: .read, value: nil, permissions: .readable),
        ]
        manager.add(service)
    }

    func peripheralManager(_ manager: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        manager.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [Formats.announced]])
    }

    func peripheralManagerDidStartAdvertising(_ manager: CBPeripheralManager, error: Error?) {
        log(error.map { "FAIL: could not announce, \($0.localizedDescription)" } ?? "announcing")
    }

    func peripheralManager(_ manager: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        guard let first = requests.first else { return }
        guard requests.count == 1, first.offset == 0, let value = first.value.map(Array.init), value.count >= 2 else {
            log("FAIL: a write came in \(requests.count) pieces")
            return manager.respond(to: first, withResult: .invalidOffset)
        }
        let id = first.central.identifier
        var session = sessions[id] ?? Session(), whole: [UInt8]?
        if first.characteristic.uuid == Formats.message {
            if value[0] == 0 && value[1] == 0 {
                session = Session()
                log("receiving, parts of \(value.count)")
            }
            whole = session.message.add(value)
            if session.message.broken { log("FAIL: a part is out of order") }
        } else {
            session.part = Int(value[0]) << 8 | Int(value[1])
        }
        sessions[id] = session
        manager.respond(to: first, withResult: session.message.broken ? .unlikelyError : .success)
        if let whole {
            log("received \(whole.count) bytes in \(Int(Date().timeIntervalSince(session.started) * 1000)) ms")
            sessions[id]?.answer = Formats.receipt(whole)
        }
    }

    func peripheralManager(_ manager: CBPeripheralManager, didReceiveRead request: CBATTRequest) {
        var value: [UInt8] = []
        if let session = sessions[request.central.identifier], let answer = session.answer,
           session.part < Formats.parts(answer, Formats.part) {
            value = Formats.part(answer, session.part, Formats.part)
        }
        guard request.offset <= value.count else { return manager.respond(to: request, withResult: .invalidOffset) }
        request.value = Data(value[request.offset...])
        manager.respond(to: request, withResult: .success)
    }
}
