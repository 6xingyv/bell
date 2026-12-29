// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import MediaPlayer
import SwiftUI
import UIKit

@MainActor
struct BellPlayerVolume: View {
    let model: BellModel
    let animatedBackground:Bool

    @ViewBuilder var body: some View {
        if let target=model.outputDevice, let level=target.volume {
            let scope=BellPlaybackContactOwner(model).scope
            BellRemoteVolume(level:level, enabled:target.canSetVolume,animatedBackground:animatedBackground) { value in
                guard BellPlaybackContactOwner(model).scope==scope,
                      model.remoteTargetID==target.id, model.outputDevice?.canSetVolume==true else { return }
                model.setRemoteVolume(target,value)
            }.id(scope)
        } else if model.remoteTargetID==nil {
            BellSystemVolume(animatedBackground:animatedBackground)
        }
    }
}

@MainActor
private enum BellVolumeAppearance {
    static func elapsed(_ animated:Bool)->UIColor {animated ? UIColor.white.withAlphaComponent(0.94):.systemGray}
    static func remaining(_ animated:Bool)->UIColor {animated ? UIColor.white.withAlphaComponent(0.18):.systemFill}
    static func apply(_ slider:UISlider,animated:Bool,tracking:Bool,inheritsTint:Bool) {
        slider.minimumTrackTintColor=tracking ? (animated ? .white:.label):elapsed(animated)
        slider.maximumTrackTintColor=remaining(animated)
        slider.tintColor=tracking ? .label:(inheritsTint ? nil:elapsed(animated))
    }
    static func configure(_ slider:UISlider,animated:@escaping ()->Bool={false},inheritsTint:Bool=false) {
        slider.sliderStyle = .thumbless
        let symbols=UIImage.SymbolConfiguration(pointSize:14)
        slider.minimumValueImage=UIImage(systemName:"speaker.fill",withConfiguration:symbols)
        slider.maximumValueImage=UIImage(systemName:"speaker.3.fill",withConfiguration:symbols)
            ?? UIImage(systemName:"speaker.wave.3.fill",withConfiguration:symbols)
        apply(slider,animated:animated(),tracking:slider.isTracking,inheritsTint:inheritsTint)
        slider.addAction(UIAction { [weak slider] _ in
            if let slider {apply(slider,animated:animated(),tracking:true,inheritsTint:inheritsTint)}
        },for:.touchDown)
        slider.addAction(UIAction { [weak slider] _ in
            if let slider {apply(slider,animated:animated(),tracking:false,inheritsTint:inheritsTint)}
        },for:[.touchUpInside,.touchUpOutside,.touchCancel])
    }

    static func positiveHeight(_ value:CGFloat)->CGFloat? {
        value.isFinite && value>0 && value<CGFloat.greatestFiniteMagnitude ? value:nil
    }

    static func nativeHeight(of view:UIView,width:CGFloat,availableHeight:CGFloat)->CGFloat? {
        positiveHeight(view.intrinsicContentSize.height) ??
            positiveHeight(view.sizeThatFits(CGSize(width:width,height:availableHeight)).height)
    }

    // A public UISlider measured using UIKit is the fitting reference, not
    // another on-screen volume control. Use the native fitting size even if
    // MPVolumeView has not constructed its slider subview yet.
    static func referenceHeight(_ slider:UISlider, width:CGFloat, traits:UITraitCollection)->CGFloat {
        let standardTouchSize=UIFontMetrics.default.scaledValue(for:44,compatibleWith:traits)
        return nativeHeight(of:slider,width:width,availableHeight:standardTouchSize) ?? standardTouchSize
    }


}

// MPVolumeView owns the audio route, availability, hardware keys, value and
// accessibility. Style the existing slider if MediaPlayer exposes it as such.
// Never substitute another local control or use a private volume setter.
@MainActor
private struct BellSystemVolume:UIViewRepresentable {
    let animatedBackground:Bool
    final class Host:UIView {
        let volume=MPVolumeView(frame:.zero)
        private weak var styledSlider:UISlider?
        private var animatedBackground=false
        private let fittingReference=UISlider(frame:.zero)

        override init(frame:CGRect) {
            super.init(frame:frame)
            volume.showsRouteButton=false
            volume.tintColor=BellVolumeAppearance.elapsed(false)
            BellVolumeAppearance.configure(fittingReference)
            addSubview(volume)
            styleExistingSlider()
        }
        @available(*,unavailable) required init?(coder:NSCoder) {fatalError()}

        private func measuredHeight(width:CGFloat)->CGFloat {
            let safeWidth=width.isFinite && width>0 ? width:320
            let fallback=BellVolumeAppearance.referenceHeight(fittingReference,width:safeWidth,traits:traitCollection)
            if let slider=styledSlider,
               let height=BellVolumeAppearance.positiveHeight(slider.intrinsicContentSize.height) {return height}
            if let height=BellVolumeAppearance.nativeHeight(of:volume,width:safeWidth,availableHeight:fallback) {return height}
            return fallback
        }

        override var intrinsicContentSize:CGSize {
            CGSize(width:UIView.noIntrinsicMetric,height:measuredHeight(width:bounds.width))
        }
        override func sizeThatFits(_ size:CGSize)->CGSize {
            let width=size.width.isFinite && size.width>=0 ? size.width:max(0,bounds.width)
            return CGSize(width:width,height:measuredHeight(width:width))
        }
        func updateAppearance(_ animated:Bool) {
            guard animatedBackground != animated else{return}
            animatedBackground=animated
            volume.tintColor=BellVolumeAppearance.elapsed(animated)
            if let styledSlider {
                BellVolumeAppearance.apply(styledSlider,animated:animated,tracking:styledSlider.isTracking,inheritsTint:true)
            }
        }
        override func layoutSubviews() {
            super.layoutSubviews()
            volume.frame=bounds
            styleExistingSlider()
        }
        private func findSlider(_ node:UIView)->UISlider? {
            if let slider=node as? UISlider {return slider}
            for child in node.subviews {
                if let slider=findSlider(child) {return slider}
            }
            return nil
        }
        private func styleExistingSlider() {
            if let current=styledSlider, current.isDescendant(of:volume) {return}
            guard let current=findSlider(volume) else{return}
            styledSlider=current
            BellVolumeAppearance.configure(current,animated:{[weak self] in self?.animatedBackground ?? false},inheritsTint:true)
            invalidateIntrinsicContentSize()
        }
    }
    func makeUIView(context:Context)->Host {
        let host=Host(frame:.zero)
        host.updateAppearance(animatedBackground)
        return host
    }
    func updateUIView(_ view:Host,context:Context){view.updateAppearance(animatedBackground)}
    func sizeThatFits(_ proposal:ProposedViewSize,uiView:Host,context:Context)->CGSize? {
        guard let width=proposal.width, width.isFinite, width>=0 else{return nil}
        return uiView.sizeThatFits(CGSize(width:width,height:0))
    }
}

@MainActor
private struct BellRemoteVolume:UIViewRepresentable {
    let level:Int
    let enabled:Bool
    let animatedBackground:Bool
    let send:(Int)->Void
    @Environment(\.locale) private var locale

    @MainActor final class Coordinator:NSObject {
        var send:((Int)->Void)?
        var sent:Int?
        var enabled=false
        var animatedBackground=false
        @objc func changed(_ slider:UISlider) {
            guard enabled else{return}
            let percent=Int((slider.value*100).rounded())
            guard sent != percent else{return}
            sent=percent;send?(percent)
        }
        @objc func ended(_ slider:UISlider) {sent=nil}
    }
    func makeCoordinator()->Coordinator {Coordinator()}
    func makeUIView(context:Context)->UISlider {
        let slider=UISlider(frame:.zero)
        slider.isContinuous=true
        context.coordinator.animatedBackground=animatedBackground
        BellVolumeAppearance.configure(slider,animated:{[weak coordinator=context.coordinator] in coordinator?.animatedBackground ?? false})
        slider.addTarget(context.coordinator,action:#selector(Coordinator.changed(_:)),for:.valueChanged)
        slider.addTarget(context.coordinator,action:#selector(Coordinator.ended(_:)),for:[.touchUpInside,.touchUpOutside,.touchCancel])
        return slider
    }
    func updateUIView(_ slider:UISlider,context:Context) {
        context.coordinator.send=send
        context.coordinator.enabled=enabled
        if context.coordinator.animatedBackground != animatedBackground {
            context.coordinator.animatedBackground=animatedBackground
            BellVolumeAppearance.apply(slider,animated:animatedBackground,tracking:slider.isTracking,inheritsTint:false)
        }
        slider.isEnabled=enabled
        slider.accessibilityLabel=String(localized:"Volume",locale:locale)
        // Native tracking owns the thumb. Never let an older server echo fight
        // the finger. Value-changed sends while dragging, including VoiceOver.
        if !slider.isTracking {
            let actual=Float(min(100,max(0,level)))/100
            if actual != slider.value {slider.setValue(actual,animated:false)}
            context.coordinator.sent=nil
        }
    }
    static func dismantleUIView(_ uiView:UISlider,coordinator:Coordinator) {
        coordinator.enabled=false
        coordinator.send=nil
        uiView.removeTarget(coordinator,action:nil,for:.allEvents)
    }
    func sizeThatFits(_ proposal:ProposedViewSize,uiView:UISlider,context:Context)->CGSize? {
        guard let width=proposal.width, width.isFinite, width>=0 else{return nil}
        return CGSize(width:width,height:BellVolumeAppearance.referenceHeight(uiView,width:width,traits:uiView.traitCollection))
    }
}
