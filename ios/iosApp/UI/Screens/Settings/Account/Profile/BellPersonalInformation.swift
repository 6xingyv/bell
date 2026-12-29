// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import PhotosUI
import ImageIO
import UIKit

struct BellPersonalInformation: View {
    let model: BellModel
    let account: Account
    let profile: AccountProfile?
    @Binding var avatar: UIImage?
    var body: some View {
        List {
            BellSettingsSection {
                LabeledContent(bs("Username"), value: account.name)
                if account.service == ServerKind.plex.rawValue { plexLink(bs("Change Avatar")) }
                else {
                    NavigationLink(bs("Change Avatar")) {
                        BellChangeAvatar(model: model, owner: model.accountEpoch, avatar: $avatar)
                    }.disabled(profile?.canEditAvatar != true)
                }
            }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                if account.service == ServerKind.plex.rawValue { plexLink(bs("Change Password")) }
                else { NavigationLink(bs("Change Password")) { BellChangePassword(model: model) }.disabled(profile?.canChangePassword != true) }
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("Personal Information"))
    }
    private func plexLink(_ title: String) -> some View {
        Link(title, destination: URL(string: "https://app.plex.tv/desktop/#!/settings/account")!)
    }
}
