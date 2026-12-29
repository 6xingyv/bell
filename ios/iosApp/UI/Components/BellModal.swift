// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

enum BellModalSize { case large, expandable, fitted }

// App-owned Glasmio sheets use a real SwiftUI presentation, so nested navigation,
// scene environment, focus restoration and @Environment(\.dismiss) keep their owner.
// ActivityViewController, PhotosPicker, alerts, route pickers and popovers remain native.
extension View {
    func bellSheet<V: View>(isPresented: Binding<Bool>, onDismiss: (() -> Void)? = nil,
                            @ViewBuilder content: @escaping () -> V) -> some View {
        fullScreenCover(isPresented: isPresented, onDismiss: onDismiss) {
            content().presentationBackground(.clear)
        }
    }
    func bellSheet<I: Identifiable,V: View>(item: Binding<I?>, onDismiss: (() -> Void)? = nil,
                                            @ViewBuilder content: @escaping (I) -> V) -> some View {
        fullScreenCover(item: item, onDismiss: onDismiss) { value in
            content(value).presentationBackground(.clear)
        }
    }
    func bellModal(_ size: BellModalSize, background: Color? = nil, underlapsHandle: Bool = false, dismissDisabled: Bool = false) -> some View {
        modifier(BellModalSurface(mode:size, fill:background, underlapsHandle:underlapsHandle, dismissDisabled:dismissDisabled))
    }
}

private struct BellModalSurface: ViewModifier {
    var mode: BellModalSize
    var fill: Color?
    var underlapsHandle: Bool
    var dismissDisabled: Bool
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var safe = UIEdgeInsets.zero
    @State private var keyboard: CGFloat = 0
    @State private var expanded = false
    @State private var preKeyboard: Bool?
    @State private var fitHeight: CGFloat = 0
    @State private var translation: CGFloat = 0
    @State private var dragOwns: Bool?
    @State private var scrollAtTop = true
    private var spring: Animation {
        reduceMotion ? .easeOut(duration:0.15) : .spring(response:0.3441442326,dampingFraction:1)
    }

    func body(content: Content) -> some View {
        GeometryReader { proxy in
            let window = proxy.size
            let full = window.height < 480
            let multi = mode == .expandable && !full
            let float = !full && window.width - max(safe.left,safe.right)*2 >= 840
            let width = float ? min(936,window.width-2*max(safe.left,safe.right)-50) : window.width
            let softBottom = float ? (multi ? safe.bottom : max(safe.top,safe.bottom)) : 0
            let bottom = max(1,window.height - max(softBottom,multi ? 0 : keyboard))
            let minimumTop = min(bottom-1,(multi ? safe.top : max(safe.top,safe.bottom)) + 44)
            let floatH = multi ? bottom-minimumTop : min(bottom-minimumTop,width*sqrt(2))
            let top = full ? 0 : float ? min(max(minimumTop,(window.height-floatH)/2), max(minimumTop,bottom-floatH)) : min(safe.top,bottom-1)
            let containerBottom = float ? top+floatH : bottom
            let usable = max(1,containerBottom-top)
            let bottomSafe = float ? 0 : safe.bottom
            let medium = min(usable,((usable-bottomSafe)*(window.height>568 ? 0.56 : 0.63)).rounded()+bottomSafe)
            let fitted = mode == .fitted && !full
            let large = fitted && fitHeight>0 ? min(usable,fitHeight) : usable
            let lowest = multi ? medium : large
            let resting = multi && !expanded ? medium : large
            let drag = full ? 0 : translation
            let raw = resting-drag
            let shown = min(large,max(lowest,raw))
            let fraction = large > lowest ? max(0,min(1,(shown-lowest)/(large-lowest))) : fitted ? 0 : 1
            let side: CGFloat = float || full ? 0 : fitted && large<=100 ? 28 : 8*(1-fraction)
            let platterScale = max(0.01,(width-2*side)/max(1,width))
            let beyond = max(0,lowest-raw)
            let excess = max(0,raw-large)
            let rubber = excess / (1 + excess / 48) * 0.55
            let visibleBottom = containerBottom-side+beyond
            let grab: CGFloat = full ? safe.top : 20
            let radius: CGFloat = full ? 0 : fitted && large<=100 ? large/2 : float ? 32 : 38
            let shape = RoundedRectangle(cornerRadius:radius,style:.continuous)
            let remainingKeyboard = multi ? max(0,keyboard-(window.height-containerBottom)) : 0
            ZStack(alignment:.topLeading) {
                Color.black.opacity((scheme == .dark ? 0.48 : 0.20)*max(0,1-beyond/max(1,lowest)))
                    .contentShape(Rectangle())
                    .onTapGesture { if !full && !dismissDisabled { dismiss() } }
                    .accessibilityHidden(true)
                ZStack(alignment:.top) {
                    // An expanded page uses its opaque table/artist fill. Translucency
                    // comes from the material itself, never from reducing the content alpha.
                    shape.fill(.regularMaterial)
                    if let fill { shape.fill(fill) }
                    else { shape.fill(scheme == .dark ? Color(white:28/255) : Color(red:245/255,green:245/255,blue:244/255)).opacity(fraction) }
                    let body = content
                        .onScrollGeometryChange(for: Bool.self) { g in g.contentOffset.y <= -g.contentInsets.top + 1 } action: { _,top in scrollAtTop=top }
                        .scrollEdgeEffectStyle(.soft,for:.top)
                        .padding(.horizontal,float ? 0 : max(safe.left,safe.right))
                        .padding(.top,underlapsHandle && !full ? 0 : grab)
                        .padding(.bottom,max(bottomSafe,remainingKeyboard))
                    if fitted {
                        ViewThatFits(in:.vertical) {
                            body.fixedSize(horizontal:false,vertical:true)
                                .onGeometryChange(for:CGFloat.self) { $0.size.height } action: { height in
                                    if height>0 && abs(fitHeight-height)>0.5 { fitHeight=height }
                                }
                            ScrollView { body.fixedSize(horizontal:false,vertical:true) }
                                .onAppear { if fitHeight == 0 { fitHeight=usable } }
                        }
                    } else { body.frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading) }
                    if !full {
                        VStack(spacing:0) {
                            Capsule().fill(Color.secondary.opacity(0.55)).frame(width:60,height:4).padding(.top,6)
                            Spacer(minLength:0)
                        }.frame(width:width,height:20).contentShape(Rectangle())
                            .accessibilityElement(children:.ignore)
                            .accessibilityLabel(Text("Sheet",tableName:"BellShell"))
                            .accessibilityAdjustableAction { delta in
                                if multi { withAnimation(spring) { expanded = delta == .increment } }
                            }
                    }
                }
                .frame(width:width,height:max(1,shown+rubber),alignment:.top)
                .clipShape(shape)
                .simultaneousGesture(resize(full:full,multi:multi,grab:grab,lowest:lowest,large:large,resting:resting))
                .scaleEffect(platterScale,anchor:.bottom)
                .position(x:window.width/2,y:visibleBottom-(shown+rubber)/2)
            }.accessibilityAction(.escape) { if !dismissDisabled { dismiss() } }
        }
        .background { BellModalWindowProbe { insets, overlap in
            if safe != insets { safe=insets }
            if keyboard != overlap {
                if mode == .expandable {
                    if overlap>0 && keyboard<=0 { preKeyboard=expanded; withAnimation(spring) { expanded=true } }
                    else if overlap<=0,let previous=preKeyboard { withAnimation(spring) { expanded=previous }; preKeyboard=nil }
                }
                keyboard=overlap
            }
        } }
        .ignoresSafeArea()
    }

    private func resize(full: Bool,multi: Bool,grab: CGFloat,lowest: CGFloat,large: CGFloat,resting: CGFloat) -> some Gesture {
        DragGesture(minimumDistance:7,coordinateSpace:.local)
            .onChanged { value in
                guard !full,keyboard<=0 else { return }
                if dragOwns == nil {
                    let vertical=abs(value.translation.height)>abs(value.translation.width)
                    let header=value.startLocation.y<=grab
                    dragOwns=vertical && (header || (scrollAtTop && (value.translation.height>0 || (multi && !expanded))))
                }
                if dragOwns == true { translation=value.translation.height }
            }
            .onEnded { value in
                defer { dragOwns=nil }
                guard dragOwns == true else { return }
                let speed=value.velocity.height
                let projected=resting-translation-(abs(speed)<250 ? 0 : speed*0.099)
                let targets: [(CGFloat,Bool)] = multi ? [(0,false),(lowest,false),(large,true)] : [(0,false),(large,true)]
                let target=targets.min { abs($0.0-projected)<abs($1.0-projected) }!
                if target.0 == 0 && !dismissDisabled { dismiss() }
                else { withAnimation(spring) { translation=0; expanded=target.1 } }
            }
    }
}

// Read only the window containing the presentation. A keyboard belonging to a
// different scene, or a floating iPad keyboard, does not resize this surface.
private struct BellModalWindowProbe: UIViewRepresentable {
    var update: (UIEdgeInsets,CGFloat)->Void
    func makeUIView(context:Context)->Probe { let v=Probe();v.changed=update;return v }
    func updateUIView(_ v:Probe, context:Context) { v.changed=update }
    @MainActor final class Probe:UIView {
        var changed:((UIEdgeInsets,CGFloat)->Void)?
        private var keyboard: CGRect = .null
        override init(frame:CGRect) {
            super.init(frame:frame)
            isUserInteractionEnabled=false
            NotificationCenter.default.addObserver(self,selector:#selector(keyboardChanged(_:)),name:UIResponder.keyboardWillChangeFrameNotification,object:nil)
            NotificationCenter.default.addObserver(self,selector:#selector(keyboardChanged(_:)),name:UIResponder.keyboardWillHideNotification,object:nil)
        }
        @available(*,unavailable) required init?(coder:NSCoder){fatalError()}
        deinit { NotificationCenter.default.removeObserver(self) }
        override func safeAreaInsetsDidChange(){super.safeAreaInsetsDidChange();publish()}
        override func didMoveToWindow(){super.didMoveToWindow();publish()}
        override func layoutSubviews(){super.layoutSubviews();publish()}
        @objc private func keyboardChanged(_ n:Notification){
            guard let w=window,w.isKeyWindow else{return}
            if let screen=n.object as? UIScreen, screen !== w.screen {return}
            keyboard = n.name == UIResponder.keyboardWillHideNotification ? .null :
                (n.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? NSValue)?.cgRectValue ?? .null
            publish()
        }
        private func publish(){
            guard let w=window else{return}
            let f=keyboard.isNull ? CGRect.null : w.convert(keyboard,from:w.screen.coordinateSpace)
            let overlap = f.isNull || f.maxY < w.bounds.maxY-1 ? 0 : w.bounds.intersection(f).height
            let insets=w.safeAreaInsets
            DispatchQueue.main.async { [weak self,weak w] in
                guard let self, let w, self.window === w else {return}
                self.changed?(insets,overlap)
            }
        }
    }
}
