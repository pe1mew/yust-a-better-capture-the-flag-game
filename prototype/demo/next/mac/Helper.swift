// Bluetooth and QR codes for the Game Master of the next version on a Mac. mac_link.py builds and starts this.
//
// It knows nothing of the game: it announces what it is told, and passes every read and write of a phone on to Python, which decides. Both
// sides send lines of JSON over a local socket. A request of Python has an id, and gets one answer with that id. A request of a phone
// has a number in "ask", and gets one answer with that number.
//
// It is an app of its own, because macOS gives permission for Bluetooth to apps, not to Python scripts.
import AppKit
import CoreBluetooth
import CoreImage

func part(_ number: Int) -> CBUUID { CBUUID(string: "7c9e001\(number)-5a1d-4c3b-9f27-c7fde3000001") }
let service = part(1), message = part(2), select = part(3), answer = part(4)

final class Helper: NSObject, CBPeripheralManagerDelegate {
    private let socket: FileHandle
    private var manager: CBPeripheralManager?
    private var wanted = "", announced = "", problem = ""
    private var ready = false  // the service is there
    private var open: [Int: CBATTRequest] = [:]
    private var asked = 0
    private var awake: NSObjectProtocol?

    init(socket: FileHandle) {
        self.socket = socket
    }

    private func send(_ values: [String: Any]) {
        guard var data = try? JSONSerialization.data(withJSONObject: values) else { return }
        data.append(10)
        do { try socket.write(contentsOf: data) } catch { exit(0) }
    }

    func handle(_ line: Data) {
        guard let request = try? JSONSerialization.jsonObject(with: line) as? [String: Any] else { return }
        if let number = request["ask"] as? Int {
            return respond(number, request)
        }
        guard let id = request["id"] as? Int else { return }
        switch request["command"] as? String {
        case "qr":
            send(["id": id, "rows": qr(request["text"] as? String ?? "") ?? []])
        case "announce":  // an empty text: nothing. Safe to repeat
            wanted = request["uuid"] as? String ?? ""
            if manager == nil {
                manager = CBPeripheralManager(delegate: self, queue: .main)  // the first time, macOS asks the user
            }
            if manager!.state == .poweredOn, !ready, !problem.isEmpty {
                addService(manager!)  // it failed before
            }
            announce()
            send(["id": id, "state": state(), "announcing": manager!.isAdvertising && announced == wanted && !wanted.isEmpty, "problem": problem])
        default:
            send(["id": id, "error": "unknown request"])
        }
    }

    // MARK: announcing

    private func state() -> String {
        if CBManager.authorization == .denied || CBManager.authorization == .restricted { return "denied" }
        switch manager!.state {
        case .poweredOn: return "on"
        case .poweredOff: return "off"
        case .unsupported: return "unsupported"
        default: return CBManager.authorization == .notDetermined ? "asking" : "starting"
        }
    }

    private func announce() {
        guard let manager, manager.state == .poweredOn, ready,
              announced != wanted || !wanted.isEmpty && (!problem.isEmpty || !manager.isAdvertising) else { return }
        manager.stopAdvertising()
        announced = wanted
        problem = ""
        if let awake { ProcessInfo.processInfo.endActivity(awake) }
        awake = nil
        if !wanted.isEmpty, UUID(uuidString: wanted) != nil {
            manager.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [CBUUID(string: wanted)]])
            awake = ProcessInfo.processInfo.beginActivity(options: .userInitiated, reason: "phones can connect")  // a Mac that sleeps can't
        }
    }

    func peripheralManagerDidUpdateState(_ manager: CBPeripheralManager) {
        ready = false
        announced = ""
        problem = ""
        open = [:]
        if manager.state == .poweredOn { addService(manager) }
    }

    private func addService(_ manager: CBPeripheralManager) {
        problem = ""
        let ours = CBMutableService(type: service, primary: true)
        ours.characteristics = [
            CBMutableCharacteristic(type: message, properties: .write, value: nil, permissions: .writeable),
            CBMutableCharacteristic(type: select, properties: .write, value: nil, permissions: .writeable),
            CBMutableCharacteristic(type: answer, properties: .read, value: nil, permissions: .readable),
        ]
        manager.removeAllServices()
        manager.add(ours)
    }

    func peripheralManager(_ manager: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        ready = error == nil
        problem = error?.localizedDescription ?? ""
        announce()
    }

    func peripheralManagerDidStartAdvertising(_ manager: CBPeripheralManager, error: Error?) {
        problem = error?.localizedDescription ?? ""
    }

    // MARK: phones

    private func pass(_ request: CBATTRequest, _ what: String) {
        asked += 1
        open[asked] = request
        send(["ask": asked, "what": what, "phone": request.central.identifier.uuidString, "offset": request.offset,
              "room": request.central.maximumUpdateValueLength, "data": (request.value ?? Data()).base64EncodedString()])
    }

    func peripheralManager(_ manager: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        // Every part fits in one packet. macOS wants one response, to the first request.
        guard requests.count == 1, requests[0].offset == 0 else {
            return manager.respond(to: requests[0], withResult: .requestNotSupported)
        }
        let request = requests[0]
        if request.characteristic.uuid == message, (request.value ?? Data()).prefix(2) == Data([0, 0]) {
            manager.setDesiredConnectionLatency(.low, for: request.central)  // seems to break fewer connections, see trial/README.md
        }
        pass(request, request.characteristic.uuid == message ? "message" : "select")
    }

    func peripheralManager(_ manager: CBPeripheralManager, didReceiveRead request: CBATTRequest) {
        pass(request, "read")
    }

    private func respond(_ number: Int, _ values: [String: Any]) {
        guard let request = open.removeValue(forKey: number) else { return }  // Bluetooth was off meanwhile
        guard values["good"] as? Bool == true else {
            return manager!.respond(to: request, withResult: .unlikelyError)
        }
        if let text = values["data"] as? String {
            request.value = Data(base64Encoded: text)
        }
        manager!.respond(to: request, withResult: .success)
    }

    // MARK: QR code

    /// Rows of 0 and 1, where 1 is dark. The window draws them.
    private func qr(_ text: String) -> [String]? {
        guard let filter = CIFilter(name: "CIQRCodeGenerator") else { return nil }
        filter.setValue(Data(text.utf8), forKey: "inputMessage")
        filter.setValue("L", forKey: "inputCorrectionLevel")
        guard let image = filter.outputImage else { return nil }
        let width = Int(image.extent.width), height = Int(image.extent.height)
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        CIContext(options: [.workingColorSpace: NSNull()]).render(
            image, toBitmap: &pixels, rowBytes: width * 4, bounds: image.extent, format: .RGBA8, colorSpace: nil)
        return (0..<height).map { y in (0..<width).map { x in pixels[(y * width + x) * 4] < 128 ? "1" : "0" }.joined() }
    }
}

func connectTo(_ path: String) -> FileHandle? {
    let handle = Darwin.socket(AF_UNIX, SOCK_STREAM, 0)
    var address = sockaddr_un()
    address.sun_family = sa_family_t(AF_UNIX)
    guard handle >= 0, path.utf8.count < MemoryLayout.size(ofValue: address.sun_path) else { return nil }
    withUnsafeMutableBytes(of: &address.sun_path) { $0.copyBytes(from: path.utf8) }
    let result = withUnsafePointer(to: &address) {
        $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { connect(handle, $0, socklen_t(MemoryLayout<sockaddr_un>.size)) }
    }
    return result == 0 ? FileHandle(fileDescriptor: handle) : nil
}

signal(SIGPIPE, SIG_IGN)
guard CommandLine.arguments.count > 1, let socket = connectTo(CommandLine.arguments[1]) else {
    print("This is a part of the CTF Game Master. Start mac_master.py instead.")
    exit(1)
}
let helper = Helper(socket: socket)
Thread.detachNewThread {
    var buffer = Data()
    while true {
        let data = socket.availableData
        if data.isEmpty { exit(0) }  // the window has closed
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
