// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

/// Index and text files are provided by this iOS build, never by the server or Android/JVM bundles.
struct BellLegalView: View {
    struct Notice: Decodable, Identifiable, Sendable {
        let id: String
        let name: String
        let license: String
        let files: [String]
    }

    // The bundle is immutable; this small index is read once, independently of
    // appearance callbacks. In particular the list cannot start as an empty Group
    // and depend on that nonexistent view mounting to initiate its own load.
    private static let bundledNotices: [Notice]? = {
        guard let uri = resourceURL("index", fileExtension: "json"),
              let data = try? Data(contentsOf: uri),
              let entries = try? JSONDecoder().decode([Notice].self, from: data),
              !entries.isEmpty,
              Set(entries.map(\.id)).count == entries.count,
              entries.allSatisfy({ !$0.id.isEmpty && !$0.name.isEmpty && !$0.files.isEmpty })
        else { return nil }
        return entries
    }()

    // Xcode copies BellLegal as a folder reference into the app's Resources.
    // Resolve that exact directory, including when the development IPA is re-signed.
    nonisolated static func resourceURL(_ name: String, fileExtension ext: String) -> URL? {
        guard !name.isEmpty, !name.contains("/"), !name.contains("\\"), !name.contains(".."),
              let root = Bundle.main.resourceURL else { return nil }
        return root.appendingPathComponent("BellLegal", isDirectory: true)
            .appendingPathComponent(name).appendingPathExtension(ext)
    }

    var body: some View {
        List {
            if let notices = Self.bundledNotices {
                BellSettingsSection {
                    NavigationLink(bs("Full Licenses")) { BellLicenseTextPage(title: bs("Full Licenses"), notices: notices) }
                }.listSectionMargins(.horizontal, 16)
                ForEach(notices) { notice in
                    BellSettingsSection {
                        NavigationLink { BellLicenseTextPage(title: notice.name, notices: [notice]) } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(verbatim: notice.name).font(.body)
                                Text(verbatim: notice.license).font(.subheadline).foregroundStyle(.secondary)
                            }.frame(minHeight: 52)
                        }
                    }.listSectionMargins(.horizontal, 16)
                }
            } else {
                Text(bs("Notices Not Included in This Build")).foregroundStyle(.secondary)
                    .listRowSeparator(.hidden).listRowBackground(Color.clear)
            }
        }.bellSettingsPage(bs("Third-Party Licenses")).listSectionSpacing(32)
    }
}
