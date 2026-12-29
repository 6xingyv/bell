// SPDX-License-Identifier: LicenseRef-Mocha-1.0
// A Kotlin one-use transport ticket is captured by Sendable native playback code;
// all accesses remain on the MainActor and retain the existing identity checks.
struct BridgeObject<Value>: @unchecked Sendable {
    let value: Value
    init(_ value: Value) { self.value = value }
}
