// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

struct BellLicenseTextPage: View {
    let title: String
    let notices: [BellLegalView.Notice]
    @State private var paragraphs: [String]?
    @State private var failed = false

    var body: some View {
        // Keep the scroll view mounted while reading the (possibly large) full
        // notices, so the task has a stable appearance and cancellation owner.
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                if failed {
                    ContentUnavailableView(bs("Notice Unavailable"), systemImage: "doc.text.magnifyingglass")
                } else if let paragraphs {
                    ForEach(paragraphs.indices, id: \.self) { index in
                        Text(verbatim: paragraphs[index]).font(.system(size: 14)).textSelection(.enabled)
                    }
                }
            }.frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16)
        }.contentMargins(.horizontal, 16, for: .scrollContent)
            .navigationTitle(title).navigationBarTitleDisplayMode(.inline)
            .task(id: notices.map(\.id)) {
                failed = false
                paragraphs = nil
                let input = notices
                let result = await Task.detached(priority: .utility) {
                    Self.readParagraphs(input)
                }.value
                guard !Task.isCancelled else { return }
                paragraphs = result
                failed = result == nil
            }
    }

    nonisolated private static func readParagraphs(_ notices: [BellLegalView.Notice]) -> [String]? {
        guard !notices.isEmpty else { return nil }
        var lines: [String] = [], seen = Set<String>()
        for notice in notices {
            guard !notice.files.isEmpty else { return nil }
            lines += [notice.name + " · " + notice.license, ""]
            for filename in notice.files where seen.insert(filename).inserted {
                guard let url = BellLegalView.resourceURL(filename, fileExtension: "txt"),
                      let body = try? String(contentsOf: url, encoding: .utf8), !body.isEmpty
                else { return nil }
                lines += body.components(separatedBy: .newlines)
                lines.append("")
            }
        }
        return stride(from: 0, to: lines.count, by: 24).map { start in
            lines[start..<min(start + 24, lines.count)].joined(separator: "\n")
        }
    }
}
