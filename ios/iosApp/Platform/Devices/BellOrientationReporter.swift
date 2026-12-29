// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

@MainActor
struct BellOrientationReporter: View {
    let model: BellModel
    @State private var watching = false
    @State private var last: Int?

    var body: some View {
        Color.clear.frame(width: 0, height: 0).accessibilityHidden(true)
            .task(id: model.sceneActive) {
                guard model.sceneActive else { stop(); return }
                if !watching { UIDevice.current.beginGeneratingDeviceOrientationNotifications(); watching = true }
                report()
            }
            .onReceive(NotificationCenter.default.publisher(for: UIDevice.orientationDidChangeNotification)) { _ in
                if watching { report() }
            }
            .onDisappear { stop() }
    }

    private func stop() {
        if watching { UIDevice.current.endGeneratingDeviceOrientationNotifications(); watching = false }
    }

    private func report() {
        let type: String
        switch UIDevice.current.userInterfaceIdiom {
        case .phone: type = "phone"
        case .pad: type = "tablet"
        default: type = "unknown"
        }
        let rotation: Int?
        switch UIDevice.current.orientation {
        case .portrait: rotation = 0
        case .landscapeLeft: rotation = 90
        case .portraitUpsideDown: rotation = 180
        case .landscapeRight: rotation = 270
        default: rotation = last
        }
        if let rotation {
            last = rotation
            model.updateDeviceAppearance(deviceType: type, rotation: rotation)
        } else if let windowScene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene })
            .first(where: { $0.activationState == .foregroundActive }) {
            switch windowScene.interfaceOrientation {
            case .portrait: rotationFallback(type, angle: 0)
            case .landscapeRight: rotationFallback(type, angle: 90)
            case .portraitUpsideDown: rotationFallback(type, angle: 180)
            case .landscapeLeft: rotationFallback(type, angle: 270)
            default: break
            }
        }
    }

    private func rotationFallback(_ type: String, angle: Int) {
        last = angle
        model.updateDeviceAppearance(deviceType: type, rotation: angle)
    }
}
