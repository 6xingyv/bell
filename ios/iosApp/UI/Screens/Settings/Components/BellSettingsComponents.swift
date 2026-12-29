// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import AVFAudio
import ImageIO
import OSLog

/// Settings and the device picker have their own catalog; English literals are also the fallback.
func bs(_ key: String.LocalizationValue) -> String { String(localized: key, table: "BellSettings") }

/// A destructive row action belongs to the account and item that presented it.
struct BellConfirmationTarget: Equatable {
    let epoch: Int
    let id: String
}

extension Binding {
    /// Only this source can dismiss its prompt; a vanishing old row must not clear a newer one.
    func bellPresents<T: Equatable>(_ source: T) -> Binding<Bool> where Value == T? {
        Binding<Bool>(get: { wrappedValue == source }, set: { showing in
            if !showing && wrappedValue == source { wrappedValue = nil }
        })
    }
}

struct BellPrefOptions: View {
    let model: BellModel
    let key: String
    let title: String
    var body: some View {
        if let rule = model.nativeSettings.first(where: { $0.key == key }), !rule.options.isEmpty {
            let selected = model.appliedSettings[key] ?? rule.defaultValue
            NavigationLink {
                BellPreferenceChoices(title: title, values: rule.options, selected: selected, label: option) {
                    model.setNativeSetting(key, value: $0)
                }
            } label: { LabeledContent(title, value: option(selected)) }
        }
    }
    private func option(_ value: String) -> String {
        switch value {
        case "home": bs("Home")
        case "library": bs("Library")
        case "automatic": bs("Automatic")
        case "off": bs("Off")
        case "always": bs("Always")
        case "low": bs("Low")
        case "medium": bs("Medium")
        case "high": bs("High Quality")
        case "original": bs("Original Quality")
        case "regular": bs("Regular")
        case "semibold": bs("Semibold")
        case "bold": bs("Bold")
        case "heavy": bs("Heavy")
        case "plus": bs("Plus")
        case "vibrant": bs("Vibrant")
        case "track": bs("Track")
        case "album": bs("Album")
        default: value
        }
    }
}

/// Android GlasmioSwitch's default checked track is system green, not
/// LocalGlassColors.accent: GlassControls.kt chooses #34C759 / #30D158.
/// Scope the tint to this native Toggle so the app-wide accent still belongs
/// to links, navigation, sliders and other actions.
struct BellSettingsSwitch: View {
    let title: String
    @Binding var isOn: Bool
    init(_ title: String, isOn: Binding<Bool>) {
        self.title = title; self._isOn = isOn
    }
    private static let checkedTint = Color(uiColor: UIColor { traits in
        if traits.userInterfaceStyle == .dark {
            return UIColor(red: 48.0/255, green: 209.0/255, blue: 88.0/255, alpha: 1)
        }
        return UIColor(red: 52.0/255, green: 199.0/255, blue: 89.0/255, alpha: 1)
    })
    var body: some View {
        Toggle(title, isOn: $isOn)
            .toggleStyle(.switch)
            .tint(Self.checkedTint)
    }
}

struct BellPrefToggle: View {
    let model: BellModel
    let key: String
    let title: String
    var body: some View {
        if let rule = model.nativeSettings.first(where: { $0.key == key }) {
            BellSettingsSwitch(title, isOn: Binding(get: { (model.appliedSettings[key] ?? rule.defaultValue) == "true" },
                                         set: { model.setNativeSetting(key, value: $0 ? "true" : "false") }))
        }
    }
}

struct BellSettingsLabel: View {
    let title: String
    let symbol: String
    let rgb: UInt32
    init(_ title: String, symbol: String, rgb: UInt32) { self.title = title; self.symbol = symbol; self.rgb = rgb }

    var body: some View {
        HStack(spacing: 8) {
            BellSettingsTile(symbol: symbol, rgb: rgb)
            Text(verbatim: title).font(.body).foregroundStyle(.primary)
                .alignmentGuide(.listRowSeparatorLeading) { $0[.leading] }
        }.frame(minHeight: 52, alignment: .leading)
    }
}

/// Glasmio Tall row: 68pt minimum with a 12pt vertical inset for the
/// two-line label. The label may grow at larger dynamic type sizes.
struct BellSettingsTallLabel: View {
    let title: String
    let subtitle: String
    var showDisclosure = true

    var body: some View {
        HStack(alignment: .center, spacing: 0) {
            VStack(alignment: .leading, spacing: 0) {
                Text(verbatim: title).font(.body).foregroundStyle(.primary).lineLimit(1)
                Text(verbatim: subtitle).font(.subheadline).foregroundStyle(.secondary)
                    .padding(.trailing, showDisclosure ? 8 : 0)
            }
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, alignment: .leading)
            if showDisclosure {
                Image(systemName: "chevron.forward")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(Color(uiColor: .tertiaryLabel))
                    .frame(width: 8, height: 22)
                    .padding(.trailing, 2)
                    .accessibilityHidden(true)
            }
        }
        .frame(maxWidth: .infinity, minHeight: 68)
        .padding(.horizontal, 20)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

extension View {
    func bellSettingRow(horizontal: CGFloat = 20) -> some View {
        listRowInsets(EdgeInsets(top: 0, leading: horizontal, bottom: 0, trailing: horizontal))
            .alignmentGuide(.listRowSeparatorTrailing) { $0[.trailing] }
    }
}

extension Account {
    var settingsServerLabel: String {
        var label = address
        for scheme in ["https://", "http://"] where label.hasPrefix(scheme) { label.removeFirst(scheme.count); break }
        while label.last == "/" { label.removeLast() }
        return label
    }
}

/// Ink bounds, regular weight / medium optical master at the Android 18.29pt
/// reference size. The offset is relative to the catalog's metric centre,
/// not the centre of the visible ink. These aren't square fit boxes.
private struct BellTileInk {
    let width: CGFloat
    let height: CGFloat
    let dx: CGFloat
    let dy: CGFloat
    static let metrics: [String: Self] = [
        "gear": .init(width: 20.53235, height: 20.5199, dx: -0.00009, dy: 0.00359),
        "exclamationmark.bubble.fill": .init(width: 19.6798, height: 18.52871, dx: 0.00081, dy: 0.59515),
        "qrcode": .init(width: 16.4352, height: 16.44452, dx: 0.00037, dy: 0.00779),
        "text.document.fill": .init(width: 15.02114, height: 19.14231, dx: 0.00001, dy: -0.00153),
        "info.circle.fill": .init(width: 18.21702, height: 18.20563, dx: -0.00006, dy: -0.00569),
        "heart.fill": .init(width: 17.73113, height: 16.39571, dx: -0.00031, dy: 0.27139),
        "paperplane.fill": .init(width: 18.7039, height: 18.71322, dx: -0.45574, dy: 0.4253),
        "laptopcomputer.and.iphone": .init(width: 25.74596, height: 15.04889, dx: -0.00028, dy: 0.26831),
        "speaker.wave.2.fill": .init(width: 19.92825, height: 15.75038, dx: -0.00095, dy: 0.00363),
        "music.note.list": .init(width: 18.20763, height: 17.93623, dx: 0.00047, dy: 0.21083),
        "externaldrive.fill": .init(width: 20.54283, height: 14.95066, dx: -0.00044, dy: 0.00779),
        "person.text.rectangle.fill": .init(width: 21.04948, height: 16.44452, dx: -0.00026, dy: 0.00364),
        "chevron.left.forwardslash.chevron.right": .init(width: 25.02705, height: 16.89845, dx: -0.00054, dy: 0.00605),
    ]
}

private struct BellSettingsTile: View {
    @Environment(\.displayScale) private var scale
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.layoutDirection) private var direction

    @Environment(\.colorScheme) private var scheme
    let symbol: String
    let rgb: UInt32
    private static let config = UIImage.SymbolConfiguration(pointSize: 18.29, weight: .regular, scale: .medium)
    static let fallback: [String: String] = ["laptopcomputer.and.iphone": "macbook.and.iphone", "text.document.fill": "doc.text.fill", "person.text.rectangle.fill": "person.crop.rectangle.fill",
                                             "exclamationmark.bubble.fill": "bubble.left.fill"]
    var body: some View {
        if let image = Self.systemTile(symbol: symbol, rgb: rgb, scheme: scheme,
                                       contrast: contrast, direction: direction, scale: scale) {
            // The native Settings descriptor returns its real point dimensions.
            // No longest-edge fitting or manually computed optical offset.
            Image(uiImage: image).renderingMode(.original).accessibilityHidden(true)
        } else {
            portableTile
        }
    }

    @MainActor private static let nativeCache = NSCache<NSString, UIImage>()
    @MainActor private static var unavailableNativeKeys = Set<String>()

    @MainActor private static func systemTile(symbol: String, rgb: UInt32, scheme: ColorScheme,
                                              contrast: ColorSchemeContrast, direction: LayoutDirection,
                                              scale: CGFloat) -> UIImage? {
        let key = "\(symbol)/\(rgb)/\(scheme)/\(contrast)/\(direction)/\(scale)"
        if let cached = nativeCache.object(forKey: key as NSString) { return cached }
        if unavailableNativeKeys.contains(key) { return nil }
        let traits = UITraitCollection(traitsFrom: [
            UITraitCollection.current,
            UITraitCollection(userInterfaceStyle: scheme == .dark ? .dark : .light),
            UITraitCollection(accessibilityContrast: contrast == .increased ? .high : .normal),
            UITraitCollection(layoutDirection: direction == .rightToLeft ? .rightToLeft : .leftToRight),
            UITraitCollection(displayScale: max(1, scale))
        ])
        guard let image = BellSettingsNativeIcon(symbol, rgb, traits) else {
            unavailableNativeKeys.insert(key)
            Logger(subsystem: "com.mocharealm.bell", category: "UI")
                .notice("Native Settings icon unavailable; using portable renderer.")
            return nil
        }
        nativeCache.setObject(image, forKey: key as NSString)
        return image
    }

    private var portableTile: some View {
        let p = BellTilePalette.recipe(rgb, dark: scheme == .dark)
        return ZStack {
            RoundedRectangle(cornerRadius: 9, style: .continuous)
                .fill(LinearGradient(gradient: p.tile, startPoint: .top, endPoint: .bottom))
            if let symbolImage = Self.ink(for: symbol, scale: scale) {
                let metric = BellTileInk.metrics[symbol]
                let w = metric?.width ?? symbolImage.size.width
                let h = metric?.height ?? symbolImage.size.height
                let glyph = Image(uiImage: symbolImage).renderingMode(.template).resizable().frame(width: w, height: h)
                ZStack {
                    glyph.foregroundStyle(LinearGradient(colors: [p.inkTop, p.inkBottom], startPoint: .top, endPoint: .bottom))
                    ForEach(0..<8, id: \.self) { index in
                        let angle = Double(index) * .pi / 4
                        glyph.offset(x: 0.15 * cos(angle), y: 0.15 * sin(angle))
                    }.foregroundStyle(.white.opacity(0.16))
                        .mask { ZStack { Color.white; glyph.blendMode(.destinationOut) }.compositingGroup() }
                    innerEdges(glyph, x: 0, y: 0.35, top: .white.opacity(0.34), bottom: .white.opacity(0.18))
                    innerEdges(glyph, x: 0.35, y: 0, top: .black.opacity(0.10), bottom: .black.opacity(0.16))
                }.frame(width: w, height: h)
                    .shadow(color: .black.opacity(0.24), radius: 0, y: 0.55)
                    .offset(x: metric?.dx ?? 0, y: metric?.dy ?? 0)
            }
        }.frame(width: 28, height: 28).accessibilityHidden(true)
    }
    @MainActor private static let inkCache = NSCache<NSString, UIImage>()
    @MainActor private static func ink(for symbol: String, scale: CGFloat) -> UIImage? {
        let key = "\(symbol)/\(scale)" as NSString
        if let cached = inkCache.object(forKey: key) { return cached }
        guard let img = UIImage(systemName: symbol, withConfiguration: config)
                ?? fallback[symbol].flatMap({ UIImage(systemName: $0, withConfiguration: config) })
        else { return nil }
        let fmt = UIGraphicsImageRendererFormat()
        fmt.scale = max(scale, 1); fmt.opaque = false
        let raw = UIGraphicsImageRenderer(size: img.size, format: fmt).image { _ in
            img.withTintColor(.white, renderingMode: .alwaysOriginal).draw(in: CGRect(origin: .zero, size: img.size))
        }
        guard let cg = raw.cgImage else { return img }
        let w = cg.width, h = cg.height
        guard let ctx = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                                  space: CGColorSpaceCreateDeviceRGB(),
                                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue),
              let data = ctx.data else { return img }
        ctx.draw(cg, in: CGRect(x: 0, y: 0, width: w, height: h))
        let bytes = data.assumingMemoryBound(to: UInt8.self)
        var x0 = w, y0 = h, x1 = -1, y1 = -1
        for y in 0..<h {
            for x in 0..<w where bytes[(y*w+x)*4+3] != 0 {
                x0 = min(x0,x); x1 = max(x1,x); y0 = min(y0,y); y1 = max(y1,y)
            }
        }
        guard x1 >= x0, y1 >= y0,
              let trimmed = cg.cropping(to: CGRect(x: x0, y: y0, width: x1-x0+1, height: y1-y0+1))
        else { return img }
        let result = UIImage(cgImage: trimmed, scale: raw.scale, orientation: .up)
        inkCache.setObject(result, forKey: key)
        return result
    }

    private func innerEdges<G: View>(_ glyph: G, x: CGFloat, y: CGFloat, top: Color, bottom: Color) -> some View {
        LinearGradient(colors: [top, bottom], startPoint: .top, endPoint: .bottom)
            .mask {
                ZStack {
                    ZStack { glyph; glyph.offset(x: x, y: y).blendMode(.destinationOut) }.compositingGroup()
                    ZStack { glyph; glyph.offset(x: -x, y: -y).blendMode(.destinationOut) }.compositingGroup()
                }
            }
    }

}

/// Canonical Bell tile stops are specified in nonlinear Display P3; glyph stops use sRGB and Lab L*.
/// Each recipe is cached, not recomputed for every visible row/frame. SF symbols retain their native em metrics.
private enum BellTilePalette {
    struct Recipe { let tile: Gradient; let inkTop: Color; let inkBottom: Color }
    private struct RGB {
        let r: Double, g: Double, b: Double
        init(_ r: Double, _ g: Double, _ b: Double) { self.r = r; self.g = g; self.b = b }
        func map(_ f: (Double) -> Double) -> Self { Self(f(r), f(g), f(b)) }
        func mix(_ other: Self, _ t: Double) -> Self { Self(r+(other.r-r)*t, g+(other.g-g)*t, b+(other.b-b)*t) }
        func color(_ space: Color.RGBColorSpace, _ alpha: Double = 1) -> Color { Color(space, red: r, green: g, blue: b, opacity: alpha) }
        var p3: Self {
            let s = CGColor(srgbRed: r, green: g, blue: b, alpha: 1)
            guard let cs = CGColorSpace(name: CGColorSpace.displayP3),
                  let c = s.converted(to: cs, intent: .relativeColorimetric, options: nil)?.components, c.count >= 3
            else { return self }
            return Self(c[0], c[1], c[2])
        }
    }
    private static let standard: [UInt32] = [0xFF2D55,0x007AFF,0x8E8E93,0x00B8D4,0x34C759,0xAF52DE,0xFF9500,0x229ED9,0xFF3B30,0x30B0C7]
    private static let lightRecipes = Dictionary(uniqueKeysWithValues: standard.map { ($0, make($0, dark: false)) })
    private static let darkRecipes = Dictionary(uniqueKeysWithValues: standard.map { ($0, make($0, dark: true)) })
    static func recipe(_ rgb: UInt32, dark: Bool) -> Recipe { (dark ? darkRecipes : lightRecipes)[rgb] ?? make(rgb, dark: dark) }

    private static func make(_ rgb: UInt32, dark: Bool) -> Recipe {
        let base = RGB(Double(rgb >> 16 & 255)/255, Double(rgb >> 8 & 255)/255, Double(rgb & 255)/255)
        let p3 = base.p3
        let y = 0.2126*p3.r + 0.7152*p3.g + 0.0722*p3.b
        let k: Double = y <= 0.25 ? 0.04 : y <= 0.50 ? 0.08 : y <= 0.75 ? 0.15 : -0.05
        func clamp(_ v: Double) -> Double { min(1, max(0, v)) }
        let modified = p3.map { c in let s = c + 0.2 * (c-y); return clamp(s + k * (k < 0 ? s : 1-s)) }
        let top = dark ? RGB(0.224512,0.224512,0.224512) : (k < 0 ? p3 : modified)
        let bottom = dark ? RGB(0.1922,0.1922,0.1922) : (k < 0 ? modified : p3)
        let stops: [Gradient.Stop] = (0...16).map { i in
            let t = Double(i) / 16
            return Gradient.Stop(color: top.mix(bottom,t*t*(3-2*t)).color(.displayP3), location: t)
        }
        let ink = dark && rgb != 0 && rgb != 0xFFFFFF ? base : RGB(1,1,1)
        func lin(_ c: Double) -> Double { c <= 0.04045 ? c/12.92 : pow((c+0.055)/1.055, 2.4) }
        let luminance = 0.2225045*lin(ink.r) + 0.7168786*lin(ink.g) + 0.0606169*lin(ink.b)
        let l = clamp((luminance <= 0.00885645 ? 903.2963*luminance : 116*pow(luminance,1.0/3.0)-16)/100)
        func saturation(_ c: Double) -> Double {
            let d = c-l
            return d == 0 ? 0.2 : min(0.2, max(0, (d > 0 ? 1-c : -c)/d))
        }
        let s = min(saturation(min(ink.r,min(ink.g,ink.b))), saturation(max(ink.r,max(ink.g,ink.b))))
        let blend: Double = l <= 0.25 ? 0.2 : l <= 0.70 ? 0.25 : l <= 0.82 ? 0.34 : -0.11
        let end = ink.map { c in let a = c+(c-l)*s; return clamp(a+blend*(blend<0 ? a : 1-a)) }
        return Recipe(tile: Gradient(stops: stops), inkTop: (l <= 0.82 ? end : ink).color(.sRGB),
                      inkBottom: (l <= 0.82 ? ink : end).color(.sRGB,0.95))
    }
}


// Glasmio IosLists.kt: a single continuous 26pt silhouette per framed group.
// The first/last visible children supply the only rounded edges. SwiftUI keeps
// each child as a true List row, including swipe actions and disclosure.
struct BellSettingsRowDivider {
    var leading:CGFloat = 20
    var trailing:CGFloat = 20
    var visible = true
}
extension ContainerValues {
    @Entry var bellSettingsRowDivider: BellSettingsRowDivider = .init()
}
private struct BellSettingsRootDividerKey: EnvironmentKey {
    static let defaultValue = false
}
private extension EnvironmentValues {
    var bellSettingsRootDivider:Bool {
        get { self[BellSettingsRootDividerKey.self] }
        set { self[BellSettingsRootDividerKey.self] = newValue }
    }
}
extension View {
    func bellSettingsDivider(leading:CGFloat=20,trailing:CGFloat=20,visible:Bool=true)->some View {
        containerValue(\.bellSettingsRowDivider,
                       BellSettingsRowDivider(leading:leading,trailing:trailing,visible:visible))
    }
}
struct BellSettingsDisclosure: View {
    var body:some View {
        Image(systemName:"chevron.forward").font(.system(size:17,weight:.semibold))
            .foregroundStyle(Color(uiColor:.tertiaryLabel))
            .frame(width:8,height:22).padding(.trailing,2).accessibilityHidden(true)
    }
}
enum BellSettingsSectionSeparator: Equatable {
    case native
    /// Text-only Tall rows use the Glasmio boundary, inset 20pt on both ends.
    case tall
}

struct BellSettingsSection<Rows:View,Header:View,Footer:View>: View {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.bellSettingsRootDivider) private var preserveRoot
    let separators: BellSettingsSectionSeparator
    let rows:Rows
    let heading:Header
    let foot:Footer
    init(separators: BellSettingsSectionSeparator = .native,
         @ViewBuilder content:()->Rows,@ViewBuilder header:()->Header,@ViewBuilder footer:()->Footer) {
        self.separators=separators; rows=content(); heading=header(); foot=footer()
    }
    private var tallSeparator: Color {
        scheme == .dark ? .white.opacity(43.0 / 255.0) : Color(red: 230.0 / 255.0, green: 230.0 / 255.0, blue: 230.0 / 255.0)
    }
    var body:some View {
        Section {
            Group(subviews:rows) { children in
                ForEach(children) { row in
                    let first=row.id==children.first?.id,last=row.id==children.last?.id
                    let divider=row.containerValues.bellSettingsRowDivider
                    let surface = UnevenRoundedRectangle(
                        topLeadingRadius:first ? 26 : 0,bottomLeadingRadius:last ? 26 : 0,
                        bottomTrailingRadius:last ? 26 : 0,topTrailingRadius:first ? 26 : 0,style:.continuous
                    ).fill(Color(uiColor:.secondarySystemGroupedBackground))
                    if preserveRoot && separators == .native {
                        row.listRowBackground(surface)
                            .listRowSeparator(last ? .hidden : .visible,edges:.bottom)
                    } else {
                        // A Glasmio separator belongs to the following row's label body.
                        row.listRowBackground(surface.overlay(alignment: .top) {
                            if !first && divider.visible {
                                Rectangle().fill(tallSeparator).frame(height: 1)
                                    .padding(.leading,divider.leading)
                                    .padding(.trailing,divider.trailing)
                                    .allowsHitTesting(false)
                                    .accessibilityHidden(true)
                            }
                        }).listRowSeparator(.hidden,edges:.all)
                    }
                }
            }
        } header: { heading } footer: { foot }
        .listSectionSeparator(.hidden)
    }
}
extension BellSettingsSection where Footer==EmptyView {
    init(@ViewBuilder content:()->Rows,@ViewBuilder header:()->Header) { self.init(content:content,header:header,footer:{EmptyView()}) }
}
extension BellSettingsSection where Header==EmptyView {
    init(@ViewBuilder content:()->Rows,@ViewBuilder footer:()->Footer) { self.init(content:content,header:{EmptyView()},footer:footer) }
}
extension BellSettingsSection where Header==EmptyView,Footer==EmptyView {
    init(@ViewBuilder content:()->Rows) { self.init(content:content,header:{EmptyView()},footer:{EmptyView()}) }
}
extension BellSettingsSection where Header==Text,Footer==EmptyView {
    init(_ title:String,@ViewBuilder content:()->Rows) { self.init(content:content,header:{Text(verbatim:title)},footer:{EmptyView()}) }
}

extension View {
    /// Applied only to the grouped page, so SwiftUI retains native selection, swipe and disclosure.
    func bellSettingsPage(_ title: String, root: Bool = false) -> some View {
        self.listStyle(.grouped)
            .environment(\.bellSettingsRootDivider,root)
            .scrollContentBackground(.hidden)
            .background(Color(uiColor:.systemGroupedBackground))
            // Card edges are assigned on each Section. The scrolling canvas and
            // native large/inline bar do not add a second grouped margin.
            .contentMargins(.horizontal, 0, for: .scrollContent)
            .contentMargins(.top, root ? 6 : 0, for: .scrollContent)
            .contentMargins(.bottom, root ? 16 : 0, for: .scrollContent)
            .environment(\.defaultMinListHeaderHeight, 0)
            .listSectionSpacing(root ? 28 : 24)
            .environment(\.defaultMinListRowHeight, 52)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(root ? .large : .inline)
            .bellNavigationToolbarForeground()
    }
}

struct BellSettingsAvatar: View {
    let name: String
    let photo: UIImage?
    let side: CGFloat
    var body: some View {
        ZStack {
            Color(red: 135.0/255, green: 156.0/255, blue: 196.0/255)
            if let photo { Image(uiImage: photo).resizable().scaledToFill() }
            else { Text(verbatim: String(name.prefix(1))).font(.system(size: side < 60 ? 20 : 34, weight: .semibold)).foregroundStyle(.white) }
        }.frame(width: side, height: side).clipShape(Circle()).accessibilityHidden(true)
    }
    static func thumbnail(_ bytes: Data?, maximum: Int) -> UIImage? {
        guard let bytes, bytes.count <= 12 * 1024 * 1024,
              let source = CGImageSourceCreateWithData(bytes as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: maximum
              ] as CFDictionary) else { return nil }
        return UIImage(cgImage: image)
    }
}
