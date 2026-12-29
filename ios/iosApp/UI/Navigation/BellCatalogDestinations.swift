// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import ImageIO

enum BellCatalogPlace: Equatable {
    case root, collection(CollectionKind), item(String), leaf
}

private struct BellCatalogLocationKey: EnvironmentKey {
    static let defaultValue: (@MainActor (BellCatalogPlace) -> Void)? = nil
}

extension EnvironmentValues {
    var bellCatalogLocation: (@MainActor (BellCatalogPlace) -> Void)? {
        get { self[BellCatalogLocationKey.self] }
        set { self[BellCatalogLocationKey.self] = newValue }
    }
}

// SwiftUI's onAppear can fire at the start of an interactive back gesture which
// is later cancelled. React to completion of native appearance, not gesture begin.
private struct BellPagePresence: UIViewControllerRepresentable {
    let appeared: @MainActor () -> Void
    final class Witness: UIViewController {
        var appeared: (@MainActor () -> Void)?
        override func viewDidLoad() { super.viewDidLoad(); view.isUserInteractionEnabled = false; view.backgroundColor = .clear }
        override func viewDidAppear(_ animated: Bool) { super.viewDidAppear(animated); appeared?() }
    }
    func makeUIViewController(context: Context) -> Witness { Witness() }
    func updateUIViewController(_ view: Witness, context: Context) { view.appeared = appeared }
}

struct BellLocationMarker: ViewModifier {
    @Environment(\.bellCatalogLocation) private var report
    var place: BellCatalogPlace
    func body(content: Content) -> some View {
        content.background {
            if let report { BellPagePresence { report(place) }.accessibilityHidden(true).allowsHitTesting(false) }
        }
    }
}

// These are visible pages too, not anonymous view-source destinations. Route
// identity is account-scoped by the shell; snapshots retain their real item
// ordering for the page. Comparing a route never traverses a track collection.
enum BellCatalogLeaf: Hashable {
    case mix(BrowseMix), libraryEditor, artistSongs(CatalogDetail), credits(CatalogDetail), creditsItem(DetailKey)
    private var key: String {
        switch self {
        case .mix(let x): "mix/" + x.id + "/" + (x.coverOrigin?.uuidString ?? "-")
        case .libraryEditor: "editor"
        case .artistSongs(let x): "artistSongs/" + x.item.id
        case .credits(let x): "credits/" + x.item.id
        case .creditsItem(let key): "creditsItem/"+key.id+(key.offline ? "/offline":"/online")
        }
    }
    fileprivate var coverOrigin:UUID? {
        if case let .mix(x)=self {return x.coverOrigin};return nil
    }
    static func == (lhs: Self, rhs: Self) -> Bool { lhs.key == rhs.key }
    func hash(into hasher: inout Hasher) { hasher.combine(key) }
}

extension View {
    // Install on each owning stack, including the MiniPlayer's separate
    // track-information sheet; in non-catalog sheets bellShellRoute is a no-op.
    func bellCatalogLeafDestinations(model: BellModel) -> some View {
        navigationDestination(for: BellCatalogLeaf.self) { leaf in
            Group {
                switch leaf {
                case .mix(let mix): BellCatalogMixPage(model:model,mix:mix,ownsZoom:false)
                case .libraryEditor: BellLibraryEditor(model: model)
                case .artistSongs(let source): BellArtistSongsPage(model: model, detail: source)
                case .credits(let source): BellCatalogCredits(model: model, value: source)
                case .creditsItem(let key): BellCatalogCreditRoute(model:model,key:key)
                }
            }.modifier(BellLocationMarker(place: .leaf)).bellCatalogZoom(origin:leaf.coverOrigin)
        }
    }
}

// Each navigation stack resolves its own value links. Attach to the root content,
// never the lazy rows: Settings → Offline Library opens the same item detail.
struct BellCatalogDestinations: ViewModifier {
    let model: BellModel

    func body(content: Content) -> some View {
        content
            .bellCatalogLeafDestinations(model: model)
            .navigationDestination(for: DetailKey.self) { key in
                BellDetailView(model:model,detail:key,ownsZoom:false).bellShellRoute(title:key.title)
                    .modifier(BellLocationMarker(place:.item(key.id))).bellCatalogZoom(origin:key.coverOrigin)
            }
            .navigationDestination(for: CollectionKind.self) { kind in
                Group {
                    if kind == .downloaded { BellOfflineLibraryPage(model: model) }
                    else { BellCollectionView(model: model, kind: kind) }
                }.bellShellRoute()
                    .modifier(BellLocationMarker(place: .collection(kind)))
            }
    }
}
