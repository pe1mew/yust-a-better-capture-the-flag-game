import Foundation

/// Everything the phone remembers, in one file. Every change is on disk before the call returns, because the card is
/// changed right after it.
final class SavedStore: TokenStore {
    struct Contents: Codable {
        var phoneKey: Data?  // on an iPhone only usable by the chip that made it
        var setup, master, grant, tokenFileKey: String?
        var pending: [String: String] = [:]  // card UID to token
        var tokens: [String: String] = [:]  // still to hand in: number to token
        var collected: Set<String> = []
        var count = 0, handed = 0
    }

    private let file: URL
    private let lock = NSLock()
    private var current: Contents

    init(file: URL) throws {
        self.file = file
        // A file that can't be read stops the app: starting empty would throw away tokens.
        current = FileManager.default.fileExists(atPath: file.path)
            ? try JSONDecoder().decode(Contents.self, from: Data(contentsOf: file)) : Contents()
    }

    var contents: Contents {
        lock.withLock { current }
    }

    /// Nothing changes if saving fails.
    func change(_ edit: (inout Contents) -> Void) throws {
        try lock.withLock {
            var next = current
            edit(&next)
            let new = file.appendingPathExtension("new")
            var options: Data.WritingOptions = []
            #if os(iOS)
            options = .completeFileProtectionUnlessOpen
            #endif
            try JSONEncoder().encode(next).write(to: new, options: options)
            var location = new
            var noBackup = URLResourceValues()
            noBackup.isExcludedFromBackup = true  // it holds the token file key
            try location.setResourceValues(noBackup)
            let handle = try FileHandle(forWritingTo: new)
            try handle.synchronize()
            try handle.close()
            guard rename(new.path, file.path) == 0 else { throw CardError.problem("The phone could not save the token") }
            current = next
        }
    }

    func pending(_ uid: String) -> [UInt8]? {
        contents.pending[uid].flatMap { hex($0) }
    }

    func setPending(_ uid: String, _ token: [UInt8]) throws {
        try change { $0.pending[uid] = hex(token) }
    }

    func dropPending(_ uid: String) throws {
        try change { $0.pending[uid] = nil }
    }

    func isCollected(_ serial: String) -> Bool {
        contents.collected.contains(serial)
    }

    func collect(_ serial: String, uid: String, token: [UInt8]) throws {
        try change {
            $0.count += $0.collected.insert(serial).inserted ? 1 : 0
            $0.tokens[serial] = hex(token)
            $0.pending[uid] = nil
        }
    }

    var tokensToHandIn: [[UInt8]] {
        contents.tokens.sorted { $0.key < $1.key }.prefix(Exchange.maxTokens).compactMap { hex($0.value) }
    }
}
