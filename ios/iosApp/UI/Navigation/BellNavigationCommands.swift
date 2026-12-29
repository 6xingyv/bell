// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import ImageIO

struct BellSceneShortcuts {
    var enabled: Bool
    var home: @MainActor () -> Void
    var library: @MainActor () -> Void
    var find: @MainActor () -> Void
}

private struct BellSceneShortcutsKey: FocusedValueKey { typealias Value = BellSceneShortcuts }

extension FocusedValues {
    var bellSceneShortcuts: BellSceneShortcuts? {
        get { self[BellSceneShortcutsKey.self] }
        set { self[BellSceneShortcutsKey.self] = newValue }
    }
}

struct BellNavigationCommands: Commands {
    @FocusedValue(\.bellSceneShortcuts) private var actions
    var body: some Commands {
        CommandMenu(shellString("Navigation")) {
            Button(shellString("Home")) { if actions?.enabled == true { actions?.home() } }.keyboardShortcut("1", modifiers: .command)
                .disabled(actions?.enabled != true)
            Button(shellString("Library")) { if actions?.enabled == true { actions?.library() } }.keyboardShortcut("2", modifiers: .command)
                .disabled(actions?.enabled != true)
            Button(shellString("Search")) { if actions?.enabled == true { actions?.find() } }.keyboardShortcut("f", modifiers: .command)
                .disabled(actions?.enabled != true)
        }
    }
}
