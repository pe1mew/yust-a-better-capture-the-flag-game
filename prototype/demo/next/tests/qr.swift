// Reads lines of text and answers each with a QR code: a line of rows of 0 and 1, with a space between. For phone_game.py, on a Mac.
import CoreImage
import Foundation

while let text = readLine() {
    let filter = CIFilter(name: "CIQRCodeGenerator")!
    filter.setValue(Data(text.utf8), forKey: "inputMessage")
    filter.setValue("L", forKey: "inputCorrectionLevel")
    let image = filter.outputImage!
    let width = Int(image.extent.width), height = Int(image.extent.height)
    var pixels = [UInt8](repeating: 0, count: width * height * 4)
    CIContext(options: [.workingColorSpace: NSNull()]).render(
        image, toBitmap: &pixels, rowBytes: width * 4, bounds: image.extent, format: .RGBA8, colorSpace: nil)
    print((0..<height).map { y in
        (0..<width).map { x in pixels[(y * width + x) * 4] < 128 ? "1" : "0" }.joined()
    }.joined(separator: " "))
    fflush(stdout)
}
