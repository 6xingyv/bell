// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import ImageIO
import OSLog

// Logical points; iOS supplies its own materials, text, safe areas and hit testing.
enum BellChrome {
    static let pageInset: CGFloat = 20
    static let accent = Color(uiColor: UIColor { traits in
        if traits.accessibilityContrast == .high {
            return traits.userInterfaceStyle == .dark
                ? UIColor(red: 1, green: 0.57, blue: 0.65, alpha: 1)
                : UIColor(red: 0.65, green: 0.04, blue: 0.20, alpha: 1)
        }
        return UIColor(red: 1, green: 45.0/255, blue: 85.0/255, alpha: 1)
    })
}

private struct BellGlassModifier<S: InsettableShape>: ViewModifier {
    let shape: S
    let interactive: Bool
    @Environment(\.accessibilityReduceTransparency) private var solid
    @Environment(\.colorSchemeContrast) private var contrast

    @ViewBuilder func body(content: Content) -> some View {
        if solid {
            content
                .background(Color(uiColor: .secondarySystemBackground), in: shape)
                .overlay { border }
        } else {
            content.glassEffect(.regular.interactive(interactive), in: shape)
        }
    }

    private var border: some View {
        shape.strokeBorder(Color.primary.opacity(contrast == .increased ? 0.34 : 0.10), lineWidth: contrast == .increased ? 1 : 0.5)
            .allowsHitTesting(false)
    }
}

private struct BellOpenLyricsKey: EnvironmentKey {
    static let defaultValue: (@MainActor () -> Void)? = nil
}

private struct BellMiniPlayerReturnFocusKey: EnvironmentKey { static let defaultValue = 0 }

extension EnvironmentValues {
    var bellOpenLyrics: (@MainActor () -> Void)? {
        get { self[BellOpenLyricsKey.self] }
        set { self[BellOpenLyricsKey.self] = newValue }
    }
    var bellMiniPlayerReturnFocus: Int {
        get { self[BellMiniPlayerReturnFocusKey.self] }
        set { self[BellMiniPlayerReturnFocusKey.self] = newValue }
    }
}

extension View {
    // Application-specific surfaces only; never layer this on system bars or the tab accessory.
    func bellGlass<S: InsettableShape>(_ shape: S, interactive: Bool = false) -> some View {
        modifier(BellGlassModifier(shape: shape, interactive: interactive))
    }
}

/// Bell's private system symbols are resolved by SwiftUI at runtime.
enum BellShellGlyph {
    static var home: Image { Image(_internalSystemName: "home.fill") }

    // UITab requires a UIImage; use SwiftUI's own renderer to preserve the
    // glyph's system font metrics. UIKit applies the live tab bar tint.
    private struct RenderKey:Hashable { let pointSize:CGFloat; let scale:CGFloat }
    @MainActor private static var homeTabImages:[RenderKey:UIImage] = [:]
    @MainActor static func homeTabImage(pointSize:CGFloat=24,displayScale:CGFloat) -> UIImage? {
        let key=RenderKey(pointSize:pointSize,scale:max(1,displayScale))
        if let cached=homeTabImages[key] { return cached }
        let renderer=ImageRenderer(content:home
            .renderingMode(.template)
            .symbolRenderingMode(.monochrome)
            .font(.system(size:pointSize,weight:.regular))
            .foregroundStyle(.black))
        renderer.scale=key.scale
        renderer.isOpaque=false
        if let image=renderer.uiImage,image.size.width>0,image.size.height>0,containsVisibleInk(image) {
            let template=image.withRenderingMode(.alwaysTemplate)
            homeTabImages[key]=template
            return template
        }
        // A missing glyph must not remove the navigation destination.
        Logger(subsystem:"com.mocharealm.bell",category:"UI").error("Unable to render private Home glyph; using the public Home fallback.")
        let fallback=UIImage(systemName:"house.fill",withConfiguration:UIImage.SymbolConfiguration(pointSize:pointSize,weight:.regular))
        homeTabImages[key]=fallback
        return fallback
    }

    // ImageRenderer can return a non-zero but entirely transparent image
    // for a missing symbol. Inspect alpha only, once per cached key.
    private static func containsVisibleInk(_ image:UIImage) -> Bool {
        guard let cg=image.cgImage,cg.width>0,cg.height>0,cg.width<=512,cg.height<=512,
              let context=CGContext(data:nil,width:cg.width,height:cg.height,bitsPerComponent:8,
                                    bytesPerRow:cg.width*4,space:CGColorSpaceCreateDeviceRGB(),
                                    bitmapInfo:CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue),
              let data=context.data else { return true }
        context.clear(CGRect(x:0,y:0,width:cg.width,height:cg.height))
        context.draw(cg,in:CGRect(x:0,y:0,width:cg.width,height:cg.height))
        let bytes=data.assumingMemoryBound(to:UInt8.self)
        return (0..<(cg.width*cg.height)).contains { bytes[$0*4+3] != 0 }
    }
}

private struct BellPlayerCatalogDetailKey: EnvironmentKey {
    static let defaultValue: (@MainActor (DetailKey) -> Void)? = nil
}
extension EnvironmentValues {
    var bellOpenPlayerCatalogDetail: (@MainActor (DetailKey) -> Void)? {
        get { self[BellPlayerCatalogDetailKey.self] }
        set { self[BellPlayerCatalogDetailKey.self] = newValue }
    }
}

// Use on decorative foreground ink only. Let the source measure and hit-test in
// its original hierarchy. The blur never covers the rectangular bounds around a glyph.
extension View {
    func bellVibrantForeground() -> some View { modifier(BellVibrantForeground()) }
}

private struct BellVibrantForeground: ViewModifier {
    @Environment(\.accessibilityReduceTransparency) private var reduce
    @ViewBuilder func body(content: Content) -> some View {
        if reduce { content }
        else {
            // Draw ink once, against the live background. Native UIKit labels
            // that need material vibrancy belong directly in a vibrancy view.
            // SwiftUI decorations instead composite their own foreground.
            content.overlay {
                content.blendMode(.plusLighter).opacity(0.22)
                    .allowsHitTesting(false).accessibilityHidden(true)
            }
        }
    }
}
