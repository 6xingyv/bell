// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation

struct Lyrics: Equatable, Sendable {
    enum Kind: String, Sendable { case karaoke, synced, unsynced }

    struct Word: Equatable, Sendable {
        let text: String
        let textStartUtf16: Int
        let textLengthUtf16: Int
        let start: TimeInterval?
        let end: TimeInterval?
        let phonetic: String?
    }

    struct Line: Identifiable, Equatable, Sendable {
        let id: String
        let text: String
        let start: TimeInterval?
        let end: TimeInterval?
        let translation: String?
        let romanization: String?
        let alignRight: Bool
        let isBackground: Bool
        let language: String?
        let parentID: String?
        let words: [Word]
    }

    enum Entry: Identifiable, Equatable, Sendable {
        case line(Line, background: [Line])
        var id: String {
            switch self {
            case .line(let line, _): "line:" + line.id
            }
        }
        var start: TimeInterval? {
            switch self {
            case .line(let line, _): line.start
            }
        }
    }

    let kind: Kind
    let language: String?
    let translationLanguage: String?
    let translationLanguages: [String]
    let lines: [Line]
    let entries: [Entry]
    struct Focus: Equatable, Sendable {
        let first: Int
        let active: [Int]
        let interlude: Int?
    }
    private let boundaries: [Double]
    private let states: [Focus]
    let hasPronunciation: Bool
    var isTimed: Bool { kind != .unsynced && !boundaries.isEmpty }

    init(kind: Kind, language: String?, translationLanguage: String?, translationLanguages: [String], lines: [Line]) {
        self.kind = kind
        self.language = language
        self.translationLanguage = translationLanguage
        self.translationLanguages = translationLanguages
        self.lines = lines
        hasPronunciation = lines.contains { $0.romanization?.isEmpty == false || $0.words.contains { $0.phonetic?.isEmpty == false } }
        let parentIDs = Set(lines.filter { !$0.isBackground }.map(\.id))
        var children: [String: [Line]] = [:]
        for line in lines where line.isBackground {
            if let parent = line.parentID, parentIDs.contains(parent) { children[parent, default: []].append(line) }
        }
        var display: [Entry] = []
        for line in lines {
            if line.isBackground, let parent = line.parentID, parentIDs.contains(parent) { continue }
            display.append(.line(line, background: children[line.id] ?? []))
        }
        entries = display
        // Attach an interlude to the following list item. Its shrinking height must not
        // steal focus or introduce an additional scroll target when playback resumes.
        struct Change { var start:[Int]=[]; var end:[Int]=[]; var gap:Int?; var gapEnds=false }
        var events:[Double:Change]=[:], gaps:[Int:Range<Double>]=[:]
        var previousEnd: Double? = 0
        var order:[(Double,Int)] = []
        for (i,entry) in display.enumerated() {
            guard case let .line(line,backing) = entry,
                  let s = ([line.start] + backing.map(\.start)).compactMap({$0}).min(), s.isFinite else {continue}
            let end = ([line.end] + backing.map(\.end)).compactMap({$0}).max() ?? s
            order.append((s,i))
            if let previousEnd, s - previousEnd > 5 {
                gaps[i]=previousEnd..<s
                events[previousEnd,default:Change()].gap=i
                events[s,default:Change()].gapEnds=true
            }
            events[s,default:Change()].start.append(i)
            events[max(s,end),default:Change()].end.append(i)
            previousEnd=max(previousEnd ?? 0,end)
        }
        self.gaps = gaps
        order.sort { ($0.0,$0.1) < ($1.0,$1.1) }
        let times=events.keys.sorted()
        // Standalone accompaniment also focuses its nearest main row.
        let main=order.filter { index in
            if case .line(let line, _) = display[index.1] { return !line.isBackground }
            return false
        }
        var anchors:[Int:Int]=[:]
        for (time,index) in order {
            guard case .line(let line, _) = display[index], line.isBackground, !main.isEmpty else {continue}
            var lo=0,hi=main.count
            while lo<hi {let mid=lo+(hi-lo)/2;if main[mid].0<time {lo=mid+1}else{hi=mid}}
            let before=main[max(0,lo-1)],after=main[min(lo,main.count-1)]
            anchors[index]=abs(before.0-time)<=abs(after.0-time) ? before.1:after.1
        }
        var active=Set<Int>(), counts:[Int:Int]=[:], gap:Int?=nil, cursor=0
        func changeFocus(_ index:Int,_ delta:Int) {
            counts[index,default:0]+=delta
            if counts[index,default:0]>0 {active.insert(index)} else {active.remove(index)}
        }
        var values:[Focus]=[]
        for t in times {
            guard let event=events[t] else {continue}
            for i in event.end where !event.start.contains(i) {
                changeFocus(i,-1)
                if let anchor=anchors[i],anchor != i {changeFocus(anchor,-1)}
            }
            for i in event.start where !event.end.contains(i) {
                changeFocus(i,1)
                if let anchor=anchors[i],anchor != i {changeFocus(anchor,1)}
            }
            if event.gapEnds {gap=nil}
            if let start=event.gap {gap=start}
            while cursor < order.count && order[cursor].0 <= t {cursor += 1}
            let indices=active.sorted()
            values.append(Focus(first:indices.first ?? (cursor < order.count ? order[cursor].1 : order.last?.1 ?? 0),
                                active:indices,interlude:gap))
        }
        boundaries=times;states=values
    }
    let gaps:[Int:Range<Double>]
    func focus(at position:TimeInterval?) -> Focus {
        guard let position, position.isFinite else {return Focus(first:0,active:[],interlude:nil)}
        var lo=0,hi=boundaries.count
        while lo<hi {
            let mid=lo+(hi-lo)/2
            if boundaries[mid]<=position {lo=mid+1} else {hi=mid}
        }
        return lo>0 ? states[lo-1] : Focus(first:0,active:[],interlude:nil)
    }
}
