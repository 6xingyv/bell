// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

@MainActor
struct BellLyricTypographySettings: View {
    let model: BellModel
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.locale) private var locale

    // Same values as LyricsStyleSettings and the effective player typography.
    private struct Role: Identifiable {
        let id: String
        let defaultSize: Int
        let defaultWeight: String
        var prefix: String { "lyrics." + id }
    }
    private let roles = [
        Role(id:"content",defaultSize:34,defaultWeight:"bold"),
        Role(id:"translation",defaultSize:18,defaultWeight:"bold"),
        Role(id:"pronunciation",defaultSize:18,defaultWeight:"semibold")
    ]
    private let weights = ["regular","medium","semibold","bold","heavy"]
    private struct ArtworkIdentity: Equatable {
        let epoch: Int
        let track: String?
        let artwork: String?
        let image: ObjectIdentifier?
    }
    @State private var resolvedGradient: (key:ArtworkIdentity,colors:[Color])?

    var body: some View {
        List {
            Section {
                preview.listRowInsets(EdgeInsets()).listRowBackground(Color.clear).listRowSeparator(.hidden)
            }.listSectionMargins(.horizontal,20)
            ForEach(roles) { role in
                typographySection(role)
            }
        }.listSectionSpacing(24).bellSettingsPage(bs("Style"))
    }

    private func roleTitle(_ role:Role) -> String {
        switch role.id {
        case "translation": bs("Translation")
        case "pronunciation": bs("Pronunciation")
        default: bs("Content")
        }
    }
    private func weightTitle(_ weight:String) -> String {
        switch weight {
        case "regular": bs("Regular")
        case "medium": bs("Medium Weight")
        case "semibold": bs("Semibold")
        case "heavy": bs("Heavy")
        default: bs("Bold")
        }
    }

    @ViewBuilder private func typographySection(_ role:Role) -> some View {
        let sizeKey=role.prefix+".size",weightKey=role.prefix+".weight"
        if let definition=model.nativeSettings.first(where:{$0.key==sizeKey}) {
            let size=min(48,max(12,Int(model.appliedSettings[sizeKey] ?? definition.defaultValue) ?? role.defaultSize))
            let weightRule=model.nativeSettings.first(where:{$0.key==weightKey})
            let options=weights.filter { weightRule?.options.contains($0) == true }
            let stored=model.appliedSettings[weightKey] ?? weightRule?.defaultValue ?? role.defaultWeight
            let selection=Binding<String>(
                get:{ options.contains(stored) ? stored:(options.first ?? role.defaultWeight) },
                set:{ model.setNativeSetting(weightKey,value:$0) })
            BellSettingsSection {
                HStack(spacing:12) {
                    Text(bs("Text Size"))
                    Spacer(minLength:4)
                    Text(verbatim:String(format:bs("%d sp"),size)).foregroundStyle(.secondary).monospacedDigit()
                    sizeStepper(size,key:sizeKey)
                }
                if !options.isEmpty {
                    Picker(selection:selection) {
                        ForEach(options,id:\.self) { weight in
                            Text(verbatim:weightTitle(weight)).tag(weight)
                        }
                    } label: { Text(bs("Text Weight")) }
                    .pickerStyle(.menu)
                }
            } header: {
                Text(verbatim:roleTitle(role))
            }.listSectionMargins(.horizontal,20)
        }
    }

    // Android uses a 32dp-high capsule with two 44dp halves and a .5dp divider.
    // Keep the two actual buttons independent inside native list rows.
    private func sizeStepper(_ size:Int,key:String) -> some View {
        let control=CatalogRGB(hex:scheme == .dark ? 0x2C2C2E:0xF2F2F7).color
        let divider=CatalogRGB(hex:scheme == .dark ? 0x48484A:0xC7C7CC).color
        return HStack(spacing:0) {
            Button { model.setNativeSetting(key,value:String(max(12,size-1))) } label: {
                Image(systemName:"minus").font(.system(size:17)).frame(width:44,height:32)
                    .contentShape(Rectangle())
            }.buttonStyle(.borderless)
                .disabled(size<=12)
                .accessibilityLabel(Text(verbatim:bs("Decrease text size")))
            Rectangle().fill(divider).frame(width:0.5,height:20).accessibilityHidden(true)
            Button { model.setNativeSetting(key,value:String(min(48,size+1))) } label: {
                Image(systemName:"plus").font(.system(size:17)).frame(width:44,height:32)
                    .contentShape(Rectangle())
            }.buttonStyle(.borderless)
                .disabled(size>=48)
                .accessibilityLabel(Text(verbatim:bs("Increase text size")))
        }.foregroundStyle(scheme == .dark ? Color.white:Color.black)
            .background(control,in:Capsule())
    }

    private var previewDocument:Lyrics {
        func text(_ key:String.LocalizationValue)->String {
            String(localized:key,table:"BellSettings",locale:locale)
        }
        // Existing strings are the Android preview's localized 3-line document,
        // not lyrics fetched from the active music item. The current item supplies color only.
        let before=text("The world is falling quiet")
        let original=text("I can find my way home")
        let translation=text("我终会找到回家的路")
        let pronunciation=text("aɪ kæn faɪnd maɪ weɪ hoʊm")
        let after=text("There’s a light to guide us home")
        func line(_ id:String,_ content:String,_ start:Double,_ end:Double,
                  translation:String?=nil,reading:String?=nil,language:String?=nil)->Lyrics.Line {
            Lyrics.Line(id:id,text:content,start:start,end:end,translation:translation,
                       romanization:reading,alignRight:false,isBackground:false,language:language,
                       parentID:nil,words:[])
        }
        return Lyrics(kind:.synced,language:nil,translationLanguage:nil,translationLanguages:[],lines:[
            line("preview-before",before,0,2),
            line("preview-focus",original,2,5,translation:translation,reading:pronunciation,language:"en"),
            line("preview-after",after,5,8)
        ])
    }

    private var preview: some View {
        let typography=BellLyricTypography(model.appliedSettings)
        let document=previewDocument
        let quiet=reduceMotion || voiceOver
        // 3 seconds is a static preview position, not a native presentation clock.
        let timing=PlaybackSnapshot(status:.paused,position:3,duration:8,outputQuiescent:true,elapsedKnown:true)
        let item=model.displayItem
        let cover=model.currentArtworkImage?.cgImage
        let identity=ArtworkIdentity(epoch:model.accountEpoch,track:item?.id,artwork:item?.artworkKey,
                                     image:cover.map { ObjectIdentifier($0 as AnyObject) })
        let background=CatalogRGB(hex:scheme == .dark ? 0x252527:0x77777A).color
        let palette=resolvedGradient.flatMap { $0.key==identity ? $0.colors:nil } ?? [CatalogRGB.neutral.color,CatalogRGB.neutral.dark]
        return Color.clear.aspectRatio(1.5,contentMode:.fit)
            .overlay {
                ZStack {
                    background
                    if item != nil {
                        LinearGradient(colors:palette,startPoint:.top,endPoint:.bottom)
                    }
                    Color.black.opacity(0.28)
                    BellLyricViewport(revision:0,jump:BellLyricJump(),document:document,timing:timing,wide:false,
                        active:model.sceneActive,motion:!quiet,follow:true,clearEdges:reduceTransparency || voiceOver,
                        blur:model.appliedSettings["lyrics.blurEffect"] != "false" && !reduceTransparency && !voiceOver,
                        typography:typography,reading:true,translation:true,karaoke:false,canSeek:false,
                        horizontalMargins:EdgeInsets(top:0,leading:16,bottom:0,trailing:16),interaction:{},browsingChanged:{_ in},backgroundTap:{}) { index,focus,time in
                            guard document.entries.indices.contains(index),
                                  case let .line(line,_) = document.entries[index] else { return AnyView(EmptyView()) }
                            return AnyView(previewLine(line,typography:typography,
                                                focused:focus.active.contains(index),time:time,reduced:quiet))
                        }
                        .id(document.lines.flatMap {[$0.text,$0.translation ?? "",$0.romanization ?? ""]})
                        .blendMode(reduceTransparency ? .normal:.plusLighter)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius:28))
            .shadow(color:.black.opacity(0.18),radius:12)
            .task(id:identity) {
                guard let item,let cover else { resolvedGradient=nil;return }
                guard resolvedGradient?.key != identity else{return}
                let colors=await bellCatalogArtworkGradient(model:model,item:item,cover:cover)
                guard !Task.isCancelled,model.accountEpoch==identity.epoch else{return}
                withAnimation(quiet ? nil:.easeInOut(duration:0.65)) {
                    resolvedGradient=(identity,colors)
                }
            }
    }

    private func previewLine(_ line:Lyrics.Line,typography:BellLyricTypography,
                             focused:Bool,time:PlaybackSnapshot,reduced:Bool)->some View {
        // Match the ordinary synced-line rendering of BellLyricsView:
        // single shaped glyph layer, translation below content, then reading.
        VStack(alignment:.leading,spacing:0) {
            BellShapedLyricLine(line:line,typography:typography,karaoke:false,reading:true,
                               position:time.displayClockPosition,focused:focused,reduced:reduced,enhancedPaint:false)
            if let translation=line.translation,!translation.isEmpty {
                Text(verbatim:translation).font(typography.annotation(false)).foregroundStyle(.white.opacity(0.2))
                    .padding(.top,8)
            }
            if let pronunciation=line.romanization,!pronunciation.isEmpty {
                Text(verbatim:pronunciation).font(typography.annotation(true)).foregroundStyle(.white)
                    .padding(.top,line.translation?.isEmpty == false ? 0:8)
            }
        }.multilineTextAlignment(.leading)
            .frame(maxWidth:.infinity,alignment:.leading)
            .scaleEffect(focused || reduced ? 1:0.98,anchor:.bottomLeading)
            .animation(reduced ? nil:focused ? .timingCurve(0,0,0.2,1,duration:0.6):.timingCurve(0.42,0,0.58,1,duration:0.3),value:focused)
            .opacity(focused ? 1:0.4)
            .padding(.bottom,16).padding(.horizontal,16)
    }
}
