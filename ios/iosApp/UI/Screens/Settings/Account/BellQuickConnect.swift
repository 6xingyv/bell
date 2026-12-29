// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

struct BellQuickConnect: ViewModifier {
    let model: BellModel
    @Binding var showing: Bool
    @State private var code = ""
    @State private var owner: Int?
    @State private var disabledNotice = false
    @State private var checking = false
    @State private var enabledPrompt = false
    func body(content: Content) -> some View {
        content
            .disabled(checking)
            .onChange(of: showing) { _, active in
                guard active else { return }
                showing = false; code = ""; checking = true
                let epoch = model.accountEpoch
                owner = epoch
                Task {
                    defer { checking = false }
                    do {
                        let profile = try await model.accountProfile()
                        guard model.accountEpoch == epoch else { return }
                        if profile.hasQuickConnect { enabledPrompt = true } else { disabledNotice = true }
                    } catch { if model.accountEpoch == epoch { model.show(error) } }
                }
            }
            .alert(bs("Quick Connect"), isPresented: $enabledPrompt) {
                TextField(bs("Quick Connect code"), text: Binding(get:{ code },set:{ code=String($0.filter { $0.isASCII && $0.isNumber }.prefix(6)) })).keyboardType(.numberPad).textContentType(.oneTimeCode)
                Button(bs("Cancel"), role: .cancel) { code = "" }
                Button(bs("Authorize Device")) {
                    let entered = code; code = ""
                    guard let epoch = owner, epoch == model.accountEpoch else { return }
                    checking = true
                    Task {
                        defer { checking = false }
                        guard epoch == model.accountEpoch else { return }
                        do { try await model.authorizeQuickConnect(entered) }
                        catch { if epoch == model.accountEpoch { model.show(error) } }
                    }
                }.disabled(code.count != 6 || !code.allSatisfy { $0.isASCII && $0.isNumber })
            }
            .alert(bs("Quick Connect"), isPresented: $disabledNotice) {
                Button(bs("Cancel"), role: .cancel) {}
            } message: { Text(bs("Enable Quick Connect in your server settings to use this feature.")) }
    }
}
