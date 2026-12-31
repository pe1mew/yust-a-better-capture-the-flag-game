import SwiftUI

@main
struct CTFDemoApp: App {
    @StateObject private var demo = Demo()

    var body: some Scene {
        WindowGroup {
            DemoView(demo: demo).preferredColorScheme(.light)
        }
    }
}

/// One screen, with the same parts as the Android demo app.
struct DemoView: View {
    @ObservedObject var demo: Demo

    private var color: Color {
        switch demo.tone {
        case .good: return Color(red: 27 / 255, green: 120 / 255, blue: 55 / 255)
        case .bad: return Color(red: 180 / 255, green: 40 / 255, blue: 30 / 255)
        case .warning: return Color(red: 150 / 255, green: 82 / 255, blue: 0)
        case .neutral: return Color(white: 80 / 255)
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text(demo.title)
                    .font(.title).foregroundColor(.white).multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity).padding(.horizontal, 16).padding(.vertical, 32)
                    .background(color)
                    .accessibilityAddTraits(.isHeader)
                Text(demo.text)
                Text(demo.counts)
                button(demo.cardButton, main: true) { demo.readCard(onlyCheck: false) }.disabled(!demo.canRead)
                button(demo.talkButton) { demo.talkPressed() }.disabled(!demo.canTalk)
                button("Scan setup QR") { demo.scanSetup() }.disabled(!demo.canTalk || demo.talking)
                button("Check a card") { demo.readCard(onlyCheck: true) }.disabled(!demo.canRead)
            }
            .font(.body)
            .padding(16)
        }
        .sheet(isPresented: $demo.scanning) {
            NavigationStack {
                QRScanner { demo.scanned($0) }
                    .ignoresSafeArea(edges: .bottom)
                    .navigationTitle("Scan the QR on the Master").navigationBarTitleDisplayMode(.inline)
                    .toolbar { Button("Cancel") { demo.scanning = false } }
            }
        }
    }

    @ViewBuilder
    private func button(_ title: String, main: Bool = false, action: @escaping () -> Void) -> some View {
        let label = Text(title).frame(maxWidth: .infinity)
        if main {
            Button(action: action) { label }.buttonStyle(.borderedProminent).controlSize(.large)
        } else {
            Button(action: action) { label }.buttonStyle(.bordered).controlSize(.large)
        }
    }
}
