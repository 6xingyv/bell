// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import ImageIO

private struct BellRootAccountKey: EnvironmentKey {
    static let defaultValue: (@MainActor () -> AnyView)? = nil
}

private struct BellSidebarVisibleKey: EnvironmentKey { static let defaultValue = false }

extension EnvironmentValues {
    var bellSidebarVisible: Bool {
        get { self[BellSidebarVisibleKey.self] }
        set { self[BellSidebarVisibleKey.self] = newValue }
    }
    var bellRootAccount: (@MainActor () -> AnyView)? {
        get { self[BellRootAccountKey.self] }
        set { self[BellRootAccountKey.self] = newValue }
    }
}

/// Put this immediately after the page's last trailing action. A fixed toolbar
/// spacer splits the system glass into two groups without adding a second capsule.
struct BellRootAccountToolbarContent: ToolbarContent {
    @Environment(\.bellRootAccount) private var account
    @Environment(\.bellSidebarVisible) private var sidebar
    var body: some ToolbarContent {
        if let account, !sidebar {
            ToolbarSpacer(.fixed, placement: .topBarTrailing)
            ToolbarItem(id: "bell.bar.account", placement: .topBarTrailing, showsByDefault: true) { account().foregroundStyle(.primary) }
                .sharedBackgroundVisibility(.visible)
        }
    }
}

private struct BellPageToolbar: ViewModifier {
    @Environment(\.bellRootAccount) private var account
    let isRoot: Bool
    let title: String?
    let includeAccount: Bool
    @ViewBuilder func body(content: Content) -> some View {
        if account != nil {
            content
                .bellNavigationToolbarForeground()
                .navigationBarTitleDisplayMode(isRoot ? .large : .inline)
                .toolbar {
                    // Only a real page title occupies principal, never another tab bar.
                    // The system sizes the item between Back and page-specific actions.
                    if let title, !title.isEmpty {
                        ToolbarItem(id: "bell.bar.pageTitle", placement: .principal, showsByDefault: true) {
                            BellHeaderTitle(title: title)
                                .accessibilityElement(children: .ignore)
                                .accessibilityLabel(Text(verbatim: title)).accessibilityAddTraits(.isHeader)
                        }
                    }
                    if isRoot && includeAccount { BellRootAccountToolbarContent() }
                }
        } else { content.bellNavigationToolbarForeground() }
    }
}

extension View {
    func bellShellRoute(root: Bool = false, title: String? = nil, includeAccount: Bool = true) -> some View {
        modifier(BellPageToolbar(isRoot: root, title: title, includeAccount: includeAccount))
    }
}

// SwiftUI supplies the full proposed width only after UIKit has allocated
// leading/back and page actions. Do not guess available width from UIScreen.
private struct BellHeaderTitle: UIViewRepresentable {
    let title: String
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var phase
    func makeUIView(context: Context) -> BellTitleViewport { BellTitleViewport() }
    func updateUIView(_ view: BellTitleViewport, context: Context) {
        view.configure(title, animated: !reduceMotion && phase == .active)
    }
    func sizeThatFits(_ proposal: ProposedViewSize, uiView: BellTitleViewport, context: Context) -> CGSize? {
        let ideal = uiView.intrinsicContentSize
        return CGSize(width: min(ideal.width, max(0, proposal.width ?? ideal.width)), height: ideal.height)
    }
}

private final class BellTitleViewport: UIView {
    private let label = UILabel()
    private var animated = false
    private var lastKey = ""
    private var wasHidden = false
    init() {
        super.init(frame: .zero)
        isUserInteractionEnabled = false; isAccessibilityElement = false; clipsToBounds = true
        label.numberOfLines = 1; label.textColor = .label; label.isAccessibilityElement = false
        label.font = UIFontMetrics(forTextStyle: .headline).scaledFont(for: .systemFont(ofSize: 17, weight: .semibold))
        label.adjustsFontForContentSizeCategory = true
        addSubview(label)
        setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        setContentHuggingPriority(.required, for: .horizontal)
    }
    required init?(coder: NSCoder) { return nil }
    func configure(_ title: String, animated: Bool) {
        guard label.text != title || self.animated != animated else { return }
        label.text = title; self.animated = animated; invalidateIntrinsicContentSize()
        lastKey = ""; setNeedsLayout()
    }
    override var intrinsicContentSize: CGSize {
        CGSize(width: ceil(label.intrinsicContentSize.width), height: ceil(label.font.lineHeight + 2))
    }
    override func didMoveToWindow() {
        super.didMoveToWindow(); label.layer.removeAnimation(forKey: "bell.title")
        lastKey = ""; setNeedsLayout()
    }
    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        lastKey = ""; invalidateIntrinsicContentSize(); setNeedsLayout()
    }
    override func layoutSubviews() {
        super.layoutSubviews()
        let ideal = intrinsicContentSize.width, w = bounds.width
        let rtl = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let overflow = max(0, ideal - w)
        let key = "\(ideal)/\(w)/\(bounds.height)/\(rtl)/\(animated)/\(window != nil)"
        guard lastKey != key else { return }
        lastKey = key
        label.layer.removeAnimation(forKey: "bell.title")
        let threshold: CGFloat = wasHidden ? 100 : 96
        wasHidden = overflow > 1 && w < threshold
        label.isHidden = wasHidden
        label.alpha = overflow > 1 ? min(1, max(0, (w - 96) / 12)) : 1
        label.frame = CGRect(x: rtl ? -overflow : max(0, (w - ideal)/2), y: 0, width: ideal, height: bounds.height)
        guard !wasHidden, overflow > 1, animated, window != nil else { return }
        let travel = max(1.5, Double(overflow / 33)), hold = 1.2
        let duration = 2 * (travel + hold)
        let a = CAKeyframeAnimation(keyPath: "transform.translation.x")
        let end = rtl ? overflow : -overflow
        a.values = [0, 0, end, end, 0]
        a.keyTimes = [0, hold/duration, 0.5, 0.5 + hold/duration, 1].map { NSNumber(value: $0) }
        a.duration = duration; a.repeatCount = .infinity; a.calculationMode = .linear
        label.layer.add(a, forKey: "bell.title")
    }
}

/// SwiftUI's application tint is intended for interactive content, not the
/// navigation bar. Scope the dynamic label color to this owning UIKit bar so
/// the system Back button and native bar actions share the normal foreground.
@MainActor
private struct BellNavigationToolbarInk:UIViewControllerRepresentable {
    final class Witness:UIViewController {
        override func viewDidLoad() {
            super.viewDidLoad();view.backgroundColor = .clear;view.isUserInteractionEnabled = false
            view.isAccessibilityElement=false
        }
        override func viewWillAppear(_ animated:Bool) { super.viewWillAppear(animated);apply() }
        override func viewDidAppear(_ animated:Bool) { super.viewDidAppear(animated);apply() }
        func apply() {
            var owner:UIViewController?=self
            while let current=owner {
                if let navigation = current as? UINavigationController ?? current.navigationController {
                    if navigation.navigationBar.tintColor != UIColor.label {
                        navigation.navigationBar.tintColor = .label
                    }
                    return
                }
                owner=current.parent
            }
        }
    }
    func makeUIViewController(context:Context) -> Witness { Witness() }
    func updateUIViewController(_ controller:Witness,context:Context) { controller.apply() }
}
extension View {
    func bellNavigationToolbarForeground() -> some View {
        background { BellNavigationToolbarInk().frame(width:0,height:0).allowsHitTesting(false).accessibilityHidden(true) }
    }
}
