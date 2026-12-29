// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import AVFAudio
import OSLog

@MainActor
struct BellAboutPage: View {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.displayScale) private var scale

    private static let iconCache = NSCache<NSString, UIImage>()
    private static var unavailableIconKeys = Set<String>()
    private static let desiredIconSide: CGFloat = 128

    // UIImage.size alone is not proof of raster resolution: an image may
    // have a smaller native point size or an unrelated source scale.
    private func availableIconSide(_ image: UIImage) -> CGFloat {
        guard let pixels = image.cgImage else { return 0 }
        return min(CGFloat(pixels.width), CGFloat(pixels.height)) / max(1, scale)
    }

    private var appIcon: UIImage? {
        let key = "\(scheme)/\(contrast)/\(scale)"
        if let cached = Self.iconCache.object(forKey: key as NSString) { return cached }
        if Self.unavailableIconKeys.contains(key) { return nil }
        let traits = UITraitCollection(traitsFrom: [
            UITraitCollection.current,
            UITraitCollection(userInterfaceStyle: scheme == .dark ? .dark : .light),
            UITraitCollection(accessibilityContrast: contrast == .increased ? .high : .normal),
            UITraitCollection(displayScale: max(1, scale))
        ])
        var best: UIImage?
        if let identifier = Bundle.main.bundleIdentifier,
           let icon = BellSettingsNativeAppIcon(identifier, Self.desiredIconSide, traits),
           availableIconSide(icon) > 0 {
            if availableIconSide(icon) >= Self.desiredIconSide {
                Self.iconCache.setObject(icon, forKey: key as NSString)
                return icon
            }
            best = icon
        }
        Logger(subsystem: "com.mocharealm.bell", category: "UI")
            .notice("Full-resolution native Settings application icon unavailable; checking compiled primary icon.")

        // Prefer the compiled primary icon with enough actual pixels over a
        // small Settings tile. Use only the actool-generated bundle metadata.
        let keys = UIDevice.current.userInterfaceIdiom == .pad ? ["CFBundleIcons~ipad", "CFBundleIcons"] : ["CFBundleIcons"]
        for metadataKey in keys {
            guard let names = Bundle.main.infoDictionary?[metadataKey] as? [String: Any],
                  let primary = names["CFBundlePrimaryIcon"] as? [String: Any] else { continue }
            var candidates = (primary["CFBundleIconFiles"] as? [String] ?? []).reversed().map { $0 }
            if let name = primary["CFBundleIconName"] as? String { candidates.insert(name, at: 0) }
            for name in candidates {
                guard let icon = UIImage(named: name, in: .main, compatibleWith: traits),
                      availableIconSide(icon) > 0 else { continue }
                if availableIconSide(icon) >= Self.desiredIconSide {
                    Self.iconCache.setObject(icon, forKey: key as NSString)
                    return icon
                }
                if availableIconSide(icon) > (best.map(availableIconSide) ?? 0) { best = icon }
            }
        }
        if let best {
            Self.iconCache.setObject(best, forKey: key as NSString)
        } else {
            Self.unavailableIconKeys.insert(key)
        }
        return best
    }

    private var version: String { Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "—" }
    

    var body: some View {
        List {
            Section {
                VStack(spacing: 0) {
                    if let icon = appIcon {
                        // Use the Settings factory's native mask; never draw a
                        // substitute icon or upscale a low-resolution fallback.
                        let side = min(Self.desiredIconSide, availableIconSide(icon))
                        Image(uiImage: icon).renderingMode(.original).resizable().scaledToFit()
                            .frame(width: side, height: side)
                            .frame(width: Self.desiredIconSide, height: Self.desiredIconSide)
                            .accessibilityHidden(true)
                    }
                    Text(bs("Bell")).font(.largeTitle.bold()).padding(.top, 12)
                    Text(verbatim: String(format: bs("Version %@"), version)).font(.system(size: 16)).foregroundStyle(.secondary)
                }.frame(maxWidth: .infinity).padding(.vertical, 8).listRowInsets(EdgeInsets())
            }.listSectionMargins(.horizontal, 20).listRowBackground(Color.clear).listRowSeparator(.hidden)
            BellSettingsSection(separators: .tall) {
                contributor("6xingyv", role: bs("Developer"))
                ForEach(translators, id: \.self) { contributor($0, role: bs("Translator for this language")) }
            } header: { Text(bs("Contributors")) } footer: { Text(bs("Bell wouldn't be possible without its contributors.")) }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                external(bs("Telegram Channel"), "paperplane.fill", 0x229ED9, "https://t.me/mocha_pot")
                external(bs("Source Code"), "chevron.left.forwardslash.chevron.right", 0x8E8E93, "https://github.com/6xingyv/bell")
                external(bs("Donate Bell"), "heart.fill", 0xFF3B30, "https://ko-fi.com/6xingyv")
            } footer: { Text(bs("If you enjoy using Bell, consider supporting its continued development.")) }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                NavigationLink { BellLegalView() } label: {
                    BellSettingsLabel(bs("Third-Party Licenses"), symbol: "text.document.fill", rgb: 0x8E8E93)
                }.bellSettingRow().bellSettingsDivider(leading:56)
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("About Bell"))
    }

    // Mirrors GeneratedTranslationContributors.byLocale from the shared build.
    private var translators: [String] {
        let locale = Locale(identifier: Bundle.main.preferredLocalizations.first ?? "en")
        return locale.language.languageCode?.identifier == "pt" && locale.region?.identifier == "BR"
            ? ["6xingyv", "heavenlysoblue"] : ["6xingyv"]
    }
    private func contributor(_ name: String, role: String) -> some View {
        Link(destination: URL(string: "https://github.com/" + name)!) {
            BellSettingsTallLabel(title: name, subtitle: role)
        }.buttonStyle(.plain).bellSettingRow(horizontal: 0)
    }

    @ViewBuilder private func external(_ title: String, _ symbol: String, _ rgb: UInt32, _ url: String, detail: String? = nil) -> some View {
        if let destination = URL(string: url) {
            Link(destination: destination) {
                HStack {
                    BellSettingsLabel(title, symbol: symbol, rgb: rgb)
                    Spacer()
                    if let detail { Text(verbatim: detail).font(.subheadline).foregroundStyle(.secondary) }
                    Image(systemName: "chevron.forward").font(.footnote.weight(.semibold)).foregroundStyle(.secondary)
                }
            }.buttonStyle(.plain).bellSettingRow().bellSettingsDivider(leading:56)
        }
    }
}
