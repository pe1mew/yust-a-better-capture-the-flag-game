// Bluetooth and QR codes for the Master on a Mac. mac_ble.py builds and starts this, and sends it one request at
// a time over a local socket: a line of JSON with an id, answered by a line of JSON with the same id.
//
// It is an app of its own, because macOS gives permission for Bluetooth to apps, not to Python scripts.
import AppKit
import CoreBluetooth
import CoreImage

let service = CBUUID(string: "7c9e0001-5a1d-4c3b-9f27-c7fde3000001")
let characteristics = [
    "select": CBUUID(string: "7c9e0002-5a1d-4c3b-9f27-c7fde3000001"),
    "data": CBUUID(string: "7c9e0003-5a1d-4c3b-9f27-c7fde3000001"),
    "answer": CBUUID(string: "7c9e0004-5a1d-4c3b-9f27-c7fde3000001"),
]

final class Helper: NSObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    private let socket: FileHandle
    private var central: CBCentralManager?
    private var found: [String: (peripheral: CBPeripheral, rssi: Int)] = [:]
    private var phone: CBPeripheral?
    private var parts: [String: CBCharacteristic] = [:]
    private var pending: (id: Int, command: String)?

    init(socket: FileHandle) {
        self.socket = socket
    }

    // MARK: requests

    func handle(_ line: Data) {
        guard let request = try? JSONSerialization.jsonObject(with: line) as? [String: Any],
              let id = request["id"] as? Int, let command = request["command"] as? String else { return }
        pending = (id, command)  // an older request that is still open was given up by the other side
        switch command {
        case "qr":
            qr(request["text"] as? String ?? "")
        case "state":
            state()
        case "scan":
            found = [:]
            central?.scanForPeripherals(withServices: [service],
                                        options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
            reply()
        case "found":
            let best = found.max { $0.value.rssi < $1.value.rssi }
            reply(["phone": best?.key as Any? ?? NSNull()])
        case "stop":
            if central?.state == .poweredOn { central?.stopScan() }
            reply()
        case "connect":
            guard let peripheral = found[request["phone"] as? String ?? ""]?.peripheral else {
                return fail("that phone is not there any more")
            }
            parts = [:]
            phone = peripheral
            peripheral.delegate = self
            central?.connect(peripheral)
        case "services":
            guard let phone, phone.state == .connected else { return fail("the phone broke the connection") }
            phone.discoverServices([service])
        case "read":
            guard let phone, phone.state == .connected, let part = parts["data"] else {
                return fail("the phone broke the connection")
            }
            phone.readValue(for: part)
        case "select", "answer":
            guard let phone, phone.state == .connected, let part = parts[command],
                  let data = Data(base64Encoded: request["data"] as? String ?? "") else {
                return fail("the phone broke the connection")
            }
            phone.writeValue(data, for: part, type: .withResponse)  // wait until the phone confirms
        case "disconnect":
            guard let phone, phone.state != .disconnected, central?.state == .poweredOn else { return reply() }
            central?.cancelPeripheralConnection(phone)
        default:
            fail("unknown request")
        }
    }

    private func reply(_ values: [String: Any] = [:]) {
        guard let id = pending?.id else { return }
        pending = nil
        var line = values
        line["id"] = id
        guard var data = try? JSONSerialization.data(withJSONObject: line) else { return }
        data.append(10)
        do { try socket.write(contentsOf: data) } catch { exit(0) }
    }

    private func fail(_ text: String) {
        reply(["error": text])
    }

    /// Only for the request it belongs to, so that a late event can't answer the next one.
    private func answer(_ commands: String..., with values: [String: Any] = [:], error: Error? = nil) {
        guard let command = pending?.command, commands.contains(command) else { return }
        if let error { fail(error.localizedDescription) } else { reply(values) }
    }

    // MARK: Bluetooth

    private func state() {
        if central == nil {
            central = CBCentralManager(delegate: self, queue: .main)  // the first time, macOS asks the user
        }
        if CBManager.authorization == .denied || CBManager.authorization == .restricted {
            return reply(["state": "denied"])
        }
        switch central!.state {
        case .poweredOn: reply(["state": "on"])
        case .poweredOff: reply(["state": "off"])
        case .unsupported: reply(["state": "unsupported"])
        case .unauthorized: reply(["state": "denied"])
        default: reply(["state": CBManager.authorization == .notDetermined ? "asking" : "starting"])
        }
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        if central.state != .poweredOn {
            answer("connect", "services", "read", "select", "answer", with: ["error": "Bluetooth was switched off"])
            answer("disconnect")
        }
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any], rssi: NSNumber) {
        let strength = rssi.intValue == 127 ? -127 : rssi.intValue  // 127 means unknown
        found[peripheral.identifier.uuidString] = (peripheral, strength)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        answer("connect")
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        answer("connect", with: ["error": error?.localizedDescription ?? "could not connect"])
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        guard peripheral === phone else { return }
        parts = [:]
        answer("disconnect")
        answer("connect", "services", "read", "select", "answer",
               with: ["error": error?.localizedDescription ?? "the phone broke the connection"])
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard error == nil, let ours = peripheral.services?.first(where: { $0.uuid == service }) else {
            return answer("services", with: ["error": error?.localizedDescription ?? "this is not a phone with the demo app"])
        }
        peripheral.discoverCharacteristics(Array(characteristics.values), for: ours)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor ours: CBService, error: Error?) {
        for (name, uuid) in characteristics {
            parts[name] = ours.characteristics?.first { $0.uuid == uuid }
        }
        guard error == nil, parts.count == characteristics.count else {
            return answer("services", with: ["error": error?.localizedDescription ?? "this is not a phone with the demo app"])
        }
        // The size of one packet. For .withResponse macOS gives 512 and cuts it up, which the app refuses.
        answer("services", with: ["size": peripheral.maximumWriteValueLength(for: .withoutResponse)])
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor part: CBCharacteristic, error: Error?) {
        answer("read", with: ["data": (part.value ?? Data()).base64EncodedString()], error: error)
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor part: CBCharacteristic, error: Error?) {
        guard let command = pending?.command, characteristics[command] == part.uuid else { return }
        answer(command, error: error)
    }

    // MARK: QR code

    /// Rows of 0 and 1, where 1 is dark. The window draws them.
    private func qr(_ text: String) {
        guard let filter = CIFilter(name: "CIQRCodeGenerator") else { return fail("no QR code") }
        filter.setValue(Data(text.utf8), forKey: "inputMessage")
        filter.setValue("M", forKey: "inputCorrectionLevel")
        guard let image = filter.outputImage else { return fail("too much for a QR code") }
        let width = Int(image.extent.width), height = Int(image.extent.height)
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        CIContext(options: [.workingColorSpace: NSNull()]).render(
            image, toBitmap: &pixels, rowBytes: width * 4, bounds: image.extent, format: .RGBA8, colorSpace: nil)
        reply(["rows": (0..<height).map { y in
            (0..<width).map { x in pixels[(y * width + x) * 4] < 128 ? "1" : "0" }.joined()
        }])
    }
}

func connectTo(_ path: String) -> FileHandle? {
    let handle = Darwin.socket(AF_UNIX, SOCK_STREAM, 0)
    var address = sockaddr_un()
    address.sun_family = sa_family_t(AF_UNIX)
    guard handle >= 0, path.utf8.count < MemoryLayout.size(ofValue: address.sun_path) else { return nil }
    withUnsafeMutableBytes(of: &address.sun_path) { $0.copyBytes(from: path.utf8) }
    let result = withUnsafePointer(to: &address) {
        $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
            connect(handle, $0, socklen_t(MemoryLayout<sockaddr_un>.size))
        }
    }
    return result == 0 ? FileHandle(fileDescriptor: handle) : nil
}

signal(SIGPIPE, SIG_IGN)
guard CommandLine.arguments.count > 1, let socket = connectTo(CommandLine.arguments[1]) else {
    print("This is a part of the CTF demo Master. Start mac_app.py instead.")
    exit(1)
}
let helper = Helper(socket: socket)
Thread.detachNewThread {
    var buffer = Data()
    while true {
        let data = socket.availableData
        if data.isEmpty { exit(0) }  // the Master has closed
        buffer.append(data)
        while let end = buffer.firstIndex(of: 10) {
            let line = Data(buffer[buffer.startIndex..<end])
            buffer = Data(buffer[(end + 1)...])
            DispatchQueue.main.async { helper.handle(line) }
        }
    }
}
NSApplication.shared.setActivationPolicy(.accessory)  // no icon in the Dock
NSApplication.shared.run()
