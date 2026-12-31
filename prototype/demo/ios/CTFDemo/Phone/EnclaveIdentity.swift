import CryptoKit
import Foundation

/// Keeps the phone's key in the Secure Enclave: this app can use it, but nobody can copy it out. What is stored in the
/// file is encrypted by the chip and worthless elsewhere. The simulator has no such chip, so there it is a normal key.
struct EnclaveIdentity: Identity {
    #if targetEnvironment(simulator)
    private typealias Key = P256.Signing.PrivateKey
    #else
    private typealias Key = SecureEnclave.P256.Signing.PrivateKey
    #endif
    private let key: Key

    /// Makes the key on first use.
    init(_ store: SavedStore) throws {
        if let saved = store.contents.phoneKey {
            #if targetEnvironment(simulator)
            key = try Key(rawRepresentation: saved)
            #else
            key = try Key(dataRepresentation: saved)
            #endif
            return
        }
        #if targetEnvironment(simulator)
        let new = Key(), data = new.rawRepresentation
        #else
        let new = try Key(), data = new.dataRepresentation
        #endif
        try store.change { $0.phoneKey = data }
        key = new
    }

    var publicKey: [UInt8] { Array(key.publicKey.x963Representation) }

    func sign(_ data: [UInt8]) throws -> [UInt8] {
        Array(try key.signature(for: data).rawRepresentation)
    }
}
