import AVFoundation
import CoreImage.CIFilterBuiltins
import SwiftUI

/// Tries two parts of the draft protocol: a join code from phone to phone, and Bluetooth with the receiver announcing.
/// Can be started by a computer: -mode receive|send|show|scan [-runs 5]
@main
struct TrialApp: App {
    @StateObject private var trial = Trial()

    var body: some Scene {
        WindowGroup {
            TrialView(trial: trial).preferredColorScheme(.light)
        }
    }
}

final class Trial: ObservableObject {
    enum Stage { case nothing, code(UIImage), camera }

    @Published private(set) var lines: [String] = []
    @Published private(set) var stage = Stage.nothing
    private var receiver: Receiver?, sender: Sender?, refresh: Timer?
    private var dim = false, scanned = 0, scanStarted = Date(), lastCode = ""

    init() {
        UIApplication.shared.isIdleTimerDisabled = true
        let runs = max(1, UserDefaults.standard.integer(forKey: "runs"))
        switch UserDefaults.standard.string(forKey: "mode") {
        case "receive": receive()
        case "send": send(runs: runs)
        case "show": showCode()
        case "scan": scanCode()
        default: break
        }
    }

    func log(_ line: String) {
        print("ctftrial:", line)
        fflush(stdout)
        lines.insert(line, at: 0)
    }

    func stop() {
        refresh?.invalidate()
        receiver?.stop()
        receiver = nil
        sender?.stop()
        sender = nil
        stage = .nothing
    }

    func toggleDim() {
        dim.toggle()
        UIScreen.main.brightness = dim ? 0.02 : 1
        log(dim ? "screen at 2%" : "screen at 100%")
    }

    func receive() {
        stop()
        receiver = Receiver { [weak self] in self?.log($0) }
    }

    func send(runs: Int) {
        stop()
        log("looking for a receiver")
        sender = Sender(runs: runs) { [weak self] in self?.log($0) }
    }

    func showCode() {
        stop()
        newCode()
        refresh = Timer.scheduledTimer(withTimeInterval: 30, repeats: true) { [weak self] _ in self?.newCode() }
    }

    private func newCode() {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(Formats.code(Int(Date().timeIntervalSince1970)).utf8)
        filter.correctionLevel = "L"
        guard let image = filter.outputImage, let small = CIContext().createCGImage(image, from: image.extent) else {
            return log("FAIL: no code")
        }
        stage = .code(UIImage(cgImage: small))
        log("new code of \(small.width - 2) modules")
    }

    func scanCode() {
        AVCaptureDevice.requestAccess(for: .video) { allowed in
            DispatchQueue.main.async {
                guard allowed else { return self.log("FAIL: no permission for the camera") }
                self.stop()
                (self.scanned, self.scanStarted, self.lastCode) = (0, Date(), "")
                self.stage = .camera
                self.log("scanning")
            }
        }
    }

    func found(_ text: String) {
        guard text != lastCode else { return }
        lastCode = text
        guard let age = Formats.age(text, Int(Date().timeIntervalSince1970)) else { return log("scan: FAIL, not a good code") }
        scanned += 1
        log("scan \(scanned): OK, \(age) s old by this clock, after \(Int(Date().timeIntervalSince(scanStarted) * 1000)) ms")
    }
}

struct TrialView: View {
    @ObservedObject var trial: Trial

    var body: some View {
        VStack {
            HStack {
                Button("Show code") { trial.showCode() }
                Button("Scan code") { trial.scanCode() }
                Button("Dim") { trial.toggleDim() }
            }
            HStack {
                Button("Receive") { trial.receive() }
                Button("Send") { trial.send(runs: 1) }
                Button("Stop") { trial.stop() }
            }
            switch trial.stage {
            case .nothing:
                EmptyView()
            case .code(let image):
                Image(uiImage: image).interpolation(.none).resizable().scaledToFit().padding(20).background(Color.white)
            case .camera:
                Scanner(found: trial.found).aspectRatio(1, contentMode: .fit)
            }
            ScrollView {
                Text(trial.lines.joined(separator: "\n")).font(.footnote).frame(maxWidth: .infinity, alignment: .leading).padding()
            }
        }
        .buttonStyle(.bordered)
    }
}

/// The camera, reporting every QR code that it sees.
struct Scanner: UIViewRepresentable {
    let found: (String) -> Void

    func makeUIView(context: Context) -> Preview { Preview(found) }
    func updateUIView(_ view: Preview, context: Context) {}
    static func dismantleUIView(_ view: Preview, coordinator: ()) { view.stop() }

    final class Preview: UIView, AVCaptureMetadataOutputObjectsDelegate {
        private let session = AVCaptureSession(), found: (String) -> Void, queue = DispatchQueue(label: "camera")
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }

        init(_ found: @escaping (String) -> Void) {
            self.found = found
            super.init(frame: .zero)
            let output = AVCaptureMetadataOutput()
            guard let camera = AVCaptureDevice.default(for: .video), let input = try? AVCaptureDeviceInput(device: camera),
                  session.canAddInput(input), session.canAddOutput(output) else { return }
            session.addInput(input)
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: .main)
            output.metadataObjectTypes = [.qr]
            let layer = layer as! AVCaptureVideoPreviewLayer
            layer.session = session
            layer.videoGravity = .resizeAspectFill
            queue.async { self.session.startRunning() }
        }

        required init?(coder: NSCoder) { fatalError("not used") }

        func stop() { queue.async { self.session.stopRunning() } }

        func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject],
                            from connection: AVCaptureConnection) {
            if let text = (objects.first as? AVMetadataMachineReadableCodeObject)?.stringValue { found(text) }
        }
    }
}
