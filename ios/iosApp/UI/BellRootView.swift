// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import ImageIO

struct BellRootView: View {
    @Bindable var model: BellModel
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        let appearance = BellAppearanceMode(model.appearance)
        Group {
            switch model.phase {
            case .starting:
                Color.clear.frame(maxWidth: .infinity, maxHeight: .infinity)
            case .signedOut: BellLogin(model: model)
            case .signedIn(let account):
                BellTabs(model: model, account: account).id(model.accountEpoch)
            }
        }
        .scrollEdgeEffectStyle(.soft, for: .top)
        .tint(BellChrome.accent)
        .background {
            BellWindowAppearance(style:appearance.interfaceStyle)
                .frame(width:0,height:0).accessibilityHidden(true).allowsHitTesting(false)
            BellOrientationReporter(model: model)
        }
        .task { await model.boot() }
        .onChange(of: scenePhase, initial: true) { _, phase in
            model.setSceneActive(phase == .active)
            if phase == .background { model.checkpoint() }
        }
        .preferredColorScheme(appearance.colorScheme)
        .alert("Bell", isPresented: Binding(get: { model.notice != nil }, set: { if !$0 { model.dismissNotice() } })) {
            Button(shellString("OK"), role: .cancel) { model.dismissNotice() }
        } message: { Text(model.notice ?? "") }
    }
}

/// The persisted preference is device-wide. Use one mapping for the SwiftUI
/// presentation and the UIKit window; "system" clears both overrides.
enum BellAppearanceMode {
    case system, light, dark

    init(_ value:String) {
        switch value {
        case "light": self = .light
        case "dark": self = .dark
        default: self = .system
        }
    }
    var colorScheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }
    var interfaceStyle: UIUserInterfaceStyle {
        switch self {
        case .system: .unspecified
        case .light: .light
        case .dark: .dark
        }
    }
}

/// UIKit's separately hosted tabs, native search, accessories, and presentation
/// controllers must receive the same traits as the SwiftUI root. Only mutate
/// the actual UIWindow containing this scene, never all connected windows.
@MainActor
private struct BellWindowAppearance: UIViewRepresentable {
    let style:UIUserInterfaceStyle

    final class Witness:UIView {
        private var style:UIUserInterfaceStyle = .unspecified
        private var pending=false

        func configure(_ style:UIUserInterfaceStyle) {
            self.style=style
            applyWhenAttached()
        }
        override func didMoveToWindow() {
            super.didMoveToWindow()
            applyWhenAttached()
        }
        private func applyWhenAttached() {
            guard window != nil, !pending else { return }
            pending=true
            // Coalesce the change with SwiftUI's presentation preference. Re-read
            // the current style/window so a rapid switch cannot apply a stale value.
            DispatchQueue.main.async { [weak self] in
                guard let self else { return }
                self.pending=false
                guard let window=self.window,window.overrideUserInterfaceStyle != self.style else { return }
                window.overrideUserInterfaceStyle=self.style
            }
        }
    }

    func makeUIView(context:Context) -> Witness {
        let view=Witness(frame:.zero)
        view.backgroundColor = .clear
        view.isUserInteractionEnabled=false
        view.isAccessibilityElement=false
        view.configure(style)
        return view
    }
    func updateUIView(_ view:Witness,context:Context) { view.configure(style) }
}
