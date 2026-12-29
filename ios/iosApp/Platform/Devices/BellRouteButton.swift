// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import AVKit
import MediaPlayer
import SwiftUI
import UIKit

struct BellRouteButton: UIViewRepresentable {
    var onPresentation: (Bool) -> Void = { _ in }

    final class RouteObserver: NSObject, AVRoutePickerViewDelegate {
        var notify: (Bool) -> Void = { _ in }
        func routePickerViewWillBeginPresentingRoutes(_ routePickerView: AVRoutePickerView) { notify(true) }
        func routePickerViewDidEndPresentingRoutes(_ routePickerView: AVRoutePickerView) { notify(false) }
    }

    func makeCoordinator() -> RouteObserver { RouteObserver() }
    func makeUIView(context: Context) -> AVRoutePickerView {
        let picker = AVRoutePickerView()
        picker.tintColor = .label
        picker.activeTintColor = .systemBlue
        picker.prioritizesVideoDevices = false
        picker.delegate = context.coordinator
        return picker
    }
    func updateUIView(_ uiView: AVRoutePickerView, context: Context) { context.coordinator.notify = onPresentation }
}
