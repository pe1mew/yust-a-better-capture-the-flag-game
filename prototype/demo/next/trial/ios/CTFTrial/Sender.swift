import CoreBluetooth

/// The hunter's side: looks for the leader, connects, sends a message and reads the answer. Runs on the main queue.
final class Sender: NSObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    private let log: (String) -> Void
    private let runs: Int
    private var manager: CBCentralManager?
    private var peripheral: CBPeripheral?
    private var timer: Timer?
    private var run = 1, attempt = 1, good = 0
    private var deadline = Date()

    private var message: [UInt8] = [], size = 20, part = 0
    private var answer = Formats.Joiner()
    private var started = Date(), found = Date(), ready = Date(), sent = Date()

    init(runs: Int, _ log: @escaping (String) -> Void) {
        self.runs = runs
        self.log = log
        super.init()
        manager = CBCentralManager(delegate: self, queue: .main)
    }

    func stop() {
        timer?.invalidate()
        if let manager, manager.state == .poweredOn {
            manager.stopScan()
            if let peripheral { manager.cancelPeripheralConnection(peripheral) }
        }
        manager?.delegate = nil
        manager = nil
    }

    func centralManagerDidUpdateState(_ manager: CBCentralManager) {
        guard manager.state == .poweredOn else {
            return log("Bluetooth state \(manager.state.rawValue) (3 = no permission, 4 = off)")
        }
        deadline = Date() + 60
        look()
    }

    private func look() {
        message = Formats.random(Formats.handIn)
        answer = Formats.Joiner()
        part = 0
        started = Date()
        // An iPhone can't look for a part of a UUID, so it looks at everything.
        manager?.scanForPeripherals(withServices: nil)
        wait(20, "a receiver")
    }

    private func wait(_ seconds: TimeInterval, _ what: String) {
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: seconds, repeats: false) { [weak self] _ in
            self?.failed("waited too long for \(what)")
        }
    }

    private func failed(_ reason: String) {
        log("run \(run), attempt \(attempt): \(reason)")
        attempt += 1
        if Date() > deadline {
            log("run \(run): FAIL, gave up")
            return next(after: 2)
        }
        close()
        timer = Timer.scheduledTimer(withTimeInterval: 2, repeats: false) { [weak self] _ in self?.look() }
    }

    private func close() {
        timer?.invalidate()
        manager?.stopScan()
        if let old = peripheral {
            peripheral = nil  // first, so that this doesn't count as a lost connection
            old.delegate = nil
            manager?.cancelPeripheralConnection(old)
        }
    }

    private func next(after seconds: TimeInterval) {
        close()
        run += 1
        attempt = 1
        guard run <= runs else { return log("DONE: \(good) of \(runs) went well") }
        timer = Timer.scheduledTimer(withTimeInterval: seconds, repeats: false) { [weak self] _ in
            self?.deadline = Date() + 60
            self?.look()
        }
    }

    func centralManager(_ manager: CBCentralManager, didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any], rssi: NSNumber) {
        let uuids = advertisementData[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []
        guard self.peripheral == nil, uuids.contains(where: Formats.isReceiver) else { return }
        found = Date()
        manager.stopScan()
        self.peripheral = peripheral
        peripheral.delegate = self
        manager.connect(peripheral)
        wait(15, "the connection")
    }

    func centralManager(_ manager: CBCentralManager, didConnect peripheral: CBPeripheral) {
        peripheral.discoverServices([Formats.service])
        wait(15, "the services")
    }

    func centralManager(_ manager: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        failed("could not connect: \(error?.localizedDescription ?? "?")")
    }

    func centralManager(_ manager: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        if peripheral === self.peripheral {
            failed("connection lost: \(error?.localizedDescription ?? "?")")
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard let service = peripheral.services?.first(where: { $0.uuid == Formats.service }) else {
            return failed("the service is not there")
        }
        peripheral.discoverCharacteristics(nil, for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard service.characteristics?.count == 3 else { return failed("the service is not complete") }
        ready = Date()
        size = min(Formats.part, peripheral.maximumWriteValueLength(for: .withoutResponse))  // fits in one packet
        write(Formats.message, Formats.part(message, 0, size))
    }

    private func characteristic(_ uuid: CBUUID) -> CBCharacteristic? {
        peripheral?.services?.first { $0.uuid == Formats.service }?.characteristics?.first { $0.uuid == uuid }
    }

    private func write(_ uuid: CBUUID, _ value: [UInt8]) {
        guard let characteristic = characteristic(uuid) else { return failed("the service is gone") }
        peripheral?.writeValue(Data(value), for: characteristic, type: .withResponse)
        wait(10, "a write")
    }

    private func read() {
        guard let characteristic = characteristic(Formats.answer) else { return failed("the service is gone") }
        peripheral?.readValue(for: characteristic)
        wait(10, "a read")
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard peripheral === self.peripheral else { return }
        if let error { return failed("a write failed: \(error.localizedDescription)") }
        guard characteristic.uuid == Formats.message else { return read() }
        part += 1
        if part < Formats.parts(message, size) {
            write(Formats.message, Formats.part(message, part, size))
        } else {
            sent = Date()
            part = 0
            write(Formats.select, [0, 0])
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard peripheral === self.peripheral else { return }
        if let error { return failed("a read failed: \(error.localizedDescription)") }
        let value = Array(characteristic.value ?? Data())
        if value.isEmpty {
            guard Date().timeIntervalSince(sent) < 20 else { return failed("the answer did not come") }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) { [weak self] in
                if peripheral === self?.peripheral { self?.read() }
            }
            return
        }
        let whole = answer.add(value)
        if answer.broken { return failed("a part of the answer is out of order") }
        guard let whole else {
            part += 1
            return write(Formats.select, [UInt8(part >> 8), UInt8(part & 0xFF)])
        }
        guard Formats.matches(whole, message) else { return failed("the message arrived damaged") }
        let ms = { (from: Date, to: Date) in "\(Int(to.timeIntervalSince(from) * 1000)) ms" }, end = Date()
        log("run \(run): OK, found \(ms(started, found)), connected \(ms(found, ready)), sent \(ms(ready, sent)) in "
            + "\(Formats.parts(message, size)) parts of \(size), answer \(ms(sent, end)), total \(ms(started, end))")
        good += 1
        next(after: 1)
    }
}
