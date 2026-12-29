// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

struct BellChangePassword: View {
    let model: BellModel
    @Environment(\.dismiss) private var dismiss
    @State private var current = ""
    @State private var replacement = ""
    @State private var confirmation = ""
    @State private var working = false

    var body: some View {
        List {
            BellSettingsSection {
            SecureField(bs("Current Password"), text: $current).textContentType(.password)
            SecureField(bs("New Password"), text: $replacement).textContentType(.newPassword)
            SecureField(bs("Confirm New Password"), text: $confirmation).textContentType(.newPassword)
            }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
            Button(bs("Change Password")) {
                guard !replacement.isEmpty, replacement == confirmation else { return }
                let old = current, next = replacement, epoch = model.accountEpoch
                working = true
                Task {
                    defer { working = false }
                    guard model.accountEpoch == epoch else { return }
                    do { try await model.updatePassword(current: old, replacement: next); if epoch == model.accountEpoch { current = ""; replacement = ""; confirmation = ""; dismiss() } }
                    catch is CancellationError {} catch { if model.accountEpoch == epoch { model.show(error) } }
                }
            }.disabled(working || replacement.isEmpty || confirmation != replacement)
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("Change Password"))
    }
}

