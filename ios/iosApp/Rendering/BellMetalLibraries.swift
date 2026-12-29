// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation
@preconcurrency import Metal
import os

// Both UIKit renderers reuse a single immutable, already compiled library for
// their Metal device. This loader has no shader-source compilation path.
final class BellCompiledMetalLibrary: @unchecked Sendable {
    let value: MTLLibrary
    init(_ value: MTLLibrary) { self.value = value }
}

@MainActor
enum BellMetalLibraries {
    static let device = MTLCreateSystemDefaultDevice()
    private static var pending: [ObjectIdentifier: Task<BellCompiledMetalLibrary?, Never>] = [:]
    nonisolated private static let log = Logger(subsystem: "com.mocharealm.bell", category: "MetalLibrary")
    nonisolated private static let functions: Set<String> = [
        "bell_mesh_album_tone", "bell_mesh_grid", "bell_mesh_scene", "bell_mesh_gaussian",
        "bell_mesh_vertex", "bell_mesh_fragment",
    ]

    static func prepare(on gpu: MTLDevice) -> Task<BellCompiledMetalLibrary?, Never> {
        let identity = ObjectIdentifier(gpu as AnyObject)
        if let ready = pending[identity] { return ready }
        guard pending.count < 2 else { return Task { nil } }
        let work = Task.detached(priority: .utility) { load(on: gpu) }
        pending[identity] = work
        return work
    }

    nonisolated private static func load(on gpu: MTLDevice) -> BellCompiledMetalLibrary? {
        // Both Apple offline producer paths stage this exact named
        // library. No default, shader source, AIR, or alternate resource.
        if let url = Bundle.main.url(forResource: "BellMesh", withExtension: "metallib", subdirectory: "MetalBundle"),
           let value = try? gpu.makeLibrary(URL: url), expected(value) {
            return BellCompiledMetalLibrary(value)
        }
        log.error("The precompiled Bell Metal library is unavailable. Native fallbacks remain active.")
        return nil
    }

    nonisolated private static func expected(_ value: MTLLibrary) -> Bool {
        functions.isSubset(of: Set(value.functionNames))
    }
}
