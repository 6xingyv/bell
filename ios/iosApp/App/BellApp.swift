// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

@main
@MainActor
struct BellApp: App {
    @State private var app = BellModel(core: KotlinBellCore(deviceName: UIDevice.current.name),
                                      playback: NativeBellPlayer())

    var body: some Scene {
        WindowGroup {
            BellRootView(model: app)
        }
        .commands { BellNavigationCommands() }
    }
}

