// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import AVFAudio
import Combine

struct BellSpatialSettings: View {
    let model: BellModel
    @State private var bluetoothUID: String?
    @State private var bluetoothName: String?
    @State private var systemSpatialEnabled=false
    private func refreshRoute() {
        let ports=AVAudioSession.sharedInstance().currentRoute.outputs
        let port=ports.count == 1 ? ports.first:nil
        bluetoothUID=port?.portType == .bluetoothA2DP ? port?.uid:nil
        bluetoothName=bluetoothUID != nil ? port?.portName:nil
        systemSpatialEnabled=ports.contains{$0.isSpatialAudioEnabled}
    }
    var body: some View {
        List {
            BellSettingsSection {
                BellPrefToggle(model: model, key: "audio.spatialAudio.enabled", title: bs("Spatial Audio for Headphones"))
                if model.appliedSettings["audio.spatialAudio.enabled"] == "true", let setting = model.nativeSettings.first(where: { $0.key == "audio.spatialAudio.roomStrength" }) {
                    let strength = Int(model.appliedSettings[setting.key] ?? setting.defaultValue) ?? 0
                    BellAudioSlider(title: bs("Room Effect"), detail: (Double(strength) / 100).formatted(.percent),
                                    value: strength, range: 0...100, unit: "%") { value in
                        model.setNativeSetting(setting.key, value: String(value))
                    }
                }
                if model.appliedSettings["audio.spatialAudio.enabled"] == "true" {
                    BellSettingsSwitch(bs("Head Tracking"),isOn:Binding(get:{model.headphoneTrackingEnabled},set:{model.setHeadphoneTrackingEnabled($0)}))
                    if let bluetoothUID,let bluetoothName {
                        Button {
                            model.confirmCurrentBluetoothHeadphones(model.confirmedBluetoothHeadphoneUID != bluetoothUID,expectedUID:bluetoothUID)
                        } label:{
                            VStack(alignment:.leading,spacing:4) {
                                Text(model.confirmedBluetoothHeadphoneUID == bluetoothUID ? bs("Remove Bluetooth Headphone Confirmation"):bs("Use This Bluetooth Output as Headphones"))
                                Text(verbatim:bluetoothName).font(.footnote).foregroundStyle(.secondary)
                            }
                        }.buttonStyle(.plain)
                    }
                }
            } footer: {
                if systemSpatialEnabled {
                    Text(bs("Turn off system Spatial Audio in Control Center to use Bell’s renderer."))
                } else {
                    Text(bs("Supports verified stereo headphones. Confirm a Bluetooth output only if you are wearing headphones. Head tracking requires compatible motion-enabled headphones and permission."))
                }
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("Spatial Audio"))
        .onAppear {refreshRoute()}
        .onReceive(NotificationCenter.default.publisher(for:AVAudioSession.routeChangeNotification).receive(on:RunLoop.main)) {_ in refreshRoute()}
        .onReceive(NotificationCenter.default.publisher(for:AVAudioSession.spatialPlaybackCapabilitiesChangedNotification).receive(on:RunLoop.main)) {_ in refreshRoute()}
    }
}
