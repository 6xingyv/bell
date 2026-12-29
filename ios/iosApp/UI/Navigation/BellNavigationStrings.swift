// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import ImageIO

func shellText(_ key: LocalizedStringKey) -> Text { Text(key, tableName: "BellShell") }

func shellString(_ key: String) -> String { NSLocalizedString(key, tableName: "BellShell", comment: "") }
