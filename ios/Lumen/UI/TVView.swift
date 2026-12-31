import LumosEngine
import SwiftUI

/**
 * The TV tab: Live TV from the account's providers (added here or on the TV; the gear lists them), laid out as the TV app's
 * is: one big picture, then rows to swipe. Three pages, named along the top over the picture: Now (what's on, by channel),
 * the Guide (a grid: channels down the side, the day along the top) and Sports. The magnifying glass finds channels and
 * programmes. Tapping something on now plays it.
 */
struct TVView: View {
    @Environment(Stremio.self) private var stremio
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var live = LiveTV.shared
    @AppStorage("tv.part") private var part = Part.now
    @State private var query = ""
    @State private var searching = false
    @State private var providers = false
    @State private var adding = false
    /** Scrolled off the picture: the names along the top need something behind them */
    @State private var past = false

    enum Part: String, CaseIterable { case now = "Now", guide = "Guide", sports = "Sports" }

    var body: some View {
        GeometryReader { g in
            let tall = g.size.height + g.safeAreaInsets.top
            let hero = sizeClass == .regular ? min(tall * 0.56, 620) : min(max(tall * 0.55, 380), 500)
            ZStack(alignment: .top) {
                if searching {
                    ScrollView { TVSearchResults(query: query).padding(.top, TVTopBar.height + 14).padding(.bottom, 30) }
                        .scrollDismissesKeyboard(.immediately)
                } else if !live.hasSources && live.state == .ready && part != .sports {
                    // (Sports needs none: replays come from the addons, fixtures from the web)
                    noProviders.frame(maxHeight: .infinity)
                } else if part == .guide {
                    TVGuide()
                } else {
                    ScrollView {
                        Group { if part == .now { TVNow(heroHeight: hero) } else { TVSports(heroHeight: hero) } }
                            .padding(.bottom, 30)
                    }
                    .id(part)
                    .scrollEdgeEffectHidden(true, for: .top)
                    .ignoresSafeArea(edges: .top)
                    .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y > hero * 0.45 } action: { _, now in withAnimation(.easeOut(duration: 0.2)) { past = now } }
                    .refreshable { await live.load(force: true); if part == .sports { await live.loadSports() } }
                }
                TVTopBar(part: $part, searching: $searching, query: $query, solid: past || searching || part == .guide, below: searching || part != .guide) { providers = true }
            }
        }
        .screenBackground()
        .navigationTitle("TV")
        .toolbarVisibility(.hidden, for: .navigationBar)
        .navigationDestination(isPresented: $providers) { LiveProvidersView() }
        .onChange(of: part) { past = false }
        .sheet(isPresented: $adding, onDismiss: { Task { await live.load() } }) { NavigationStack { AddProviderView() } }
        .task { await live.load() }
        .onChange(of: stremio.viewer?.id) { Task { await live.load() } }
        .alert("Someone else is watching", isPresented: Binding(get: { live.conflict != nil }, set: { if !$0 { live.conflict = nil } }), presenting: live.conflict) { c in
            Button("Watch Anyway") { live.playOver(c) }
            Button("Cancel", role: .cancel) {}
        } message: { c in
            Text("\(c.text) Watching here may stop theirs.")
        }
    }

    private var noProviders: some View {
        ContentUnavailableView {
            Label("No Live TV Yet", systemImage: "tv")
        } description: {
            Text("Add your IPTV provider (an Xtream login, M3U link or Stalker portal) and your channels, guide and sport show here, and on your other devices too.")
        } actions: {
            Button("Add a Provider") { adding = true }.buttonStyle(.borderedProminent)
        }
    }
}

/** The page names over the picture, with search and the providers beside them; or the search field */
private struct TVTopBar: View {
    static let height: CGFloat = 52
    @Binding var part: TVView.Part
    @Binding var searching: Bool
    @Binding var query: String
    var solid: Bool
    /** The page runs on under it (the Guide starts below, with its days) */
    var below = true
    var providers: () -> Void
    @FocusState private var typing: Bool

    var body: some View {
        HStack(spacing: 10) {
            if searching {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass").foregroundStyle(Dx.muted)
                    TextField("Channels and programmes", text: $query).focused($typing).submitLabel(.search).autocorrectionDisabled()
                    if !query.isEmpty { Button { query = "" } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(Dx.muted) }.buttonStyle(.plain).accessibilityLabel("Clear") }
                }
                .padding(.horizontal, 14).frame(height: 44)
                .glassEffect(.regular, in: .capsule)
                Button("Cancel") { typing = false; query = ""; withAnimation(.smooth) { searching = false } }.buttonStyle(.plain).padding(.trailing, 6)
            } else {
                HStack(spacing: 18) {
                    ForEach(TVView.Part.allCases, id: \.self) { p in
                        Button { withAnimation(.smooth(duration: 0.25)) { part = p } } label: {
                            Text(p.rawValue).font(.title2.bold()).tracking(-0.3).lineLimit(1).minimumScaleFactor(0.6)
                                .foregroundStyle(.white.opacity(p == part ? 1 : 0.6))
                                .shadow(color: .black.opacity(0.45), radius: 6)
                                .frame(minHeight: 44).contentShape(.rect)
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(p == part ? .isSelected : [])
                    }
                }
                Spacer(minLength: 8)
                GlassCircle(icon: "magnifyingglass", label: "Search", size: 44) { withAnimation(.smooth) { searching = true }; typing = true }
                GlassCircle(icon: "gearshape", label: "Live TV Providers", size: 44, action: providers)
            }
        }
        .padding(.leading, searching ? 14 : Dx.gutter).padding(.trailing, 14)
        .frame(height: Self.height)
        .background {
            ZStack {
                LinearGradient(colors: [.black.opacity(0.7), .clear], startPoint: .top, endPoint: .bottom)
                LinearGradient(stops: [.init(color: .black, location: 0.7), .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom).opacity(solid ? 1 : 0)
            }
            .padding(.bottom, below ? -18 : 0)
            .ignoresSafeArea(edges: .top)
            .allowsHitTesting(false)
        }
        .onChange(of: searching) { _, on in if on { typing = true } }
    }
}

// MARK: - Pieces

/** A channel's logo on a dark tile (the logos are often white marks, made for dark) */
struct ChannelLogo: View {
    var id: String?
    var url: URL?
    var name: String
    var size: CGSize = CGSize(width: 64, height: 40)

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 8).fill(Color(white: 0.16))
            if let logo = LiveTV.sharper(id.flatMap { LiveTV.shared.guideLogos[$0] } ?? url) {
                Art(url: logo, contentMode: .fit).padding(6)
            } else {
                Text(name).font(.caption2.weight(.bold)).lineLimit(2).multilineTextAlignment(.center).padding(4)
            }
        }
        .frame(width: size.width, height: size.height)
    }
}

/** How far through a programme it is: a thin white line */
struct LiveProgress: View {
    var value: Double
    var body: some View {
        GeometryReader { g in
            ZStack(alignment: .leading) {
                Capsule().fill(.white.opacity(0.2))
                Capsule().fill(.white).frame(width: g.size.width * value)
            }
        }
        .frame(height: 3)
    }
}

/** A row of cards under a heading, with something at its right when there is */
struct TVShelf<Content: View, Trailing: View>: View {
    var title: String
    @ViewBuilder var trailing: Trailing
    @ViewBuilder var content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(title).font(.title2.bold()).lineLimit(1)
                Spacer(minLength: 8)
                trailing
            }
            .padding(.horizontal, Dx.gutter)
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 12) { content }.scrollTargetLayout()
            }
            .contentMargins(.horizontal, Dx.gutter, for: .scrollContent)
            .scrollTargetBehavior(.viewAligned(limitBehavior: .never))
            .scrollIndicators(.hidden)
        }
    }
}

extension TVShelf where Trailing == EmptyView {
    init(title: String, @ViewBuilder content: () -> Content) {
        self.init(title: title, trailing: { EmptyView() }, content: content)
    }
}

/** Long-press on a channel: favourite it, or see its schedule */
private struct ChannelMenu: ViewModifier {
    var channelId: String
    var name: String
    var favourite: Bool

    func body(content: Content) -> some View {
        content.contextMenu {
            Button { LiveTV.shared.play(channelId, name: name) } label: { Label("Watch Live", systemImage: "play.fill") }
            Button { LiveTV.shared.toggleFavourite(channelId) } label: {
                Label(favourite ? "Remove from Favourites" : "Add to Favourites", systemImage: favourite ? "star.slash" : "star")
            }
            NavigationLink { ChannelSchedule(channelId: channelId, name: name) } label: { Label("Schedule", systemImage: "list.bullet.rectangle") }
        }
    }
}

extension View {
    func channelMenu(_ id: String, name: String, favourite: Bool) -> some View { modifier(ChannelMenu(channelId: id, name: name, favourite: favourite)) }
}

// MARK: - Now

private struct TVNow: View {
    var heroHeight: CGFloat
    @State private var live = LiveTV.shared
    @Environment(\.horizontalSizeClass) private var sizeClass

    var body: some View {
        if live.state == .loading && live.channelCount == 0 {
            HStack(spacing: 10) { ProgressView(); Text("Finding your channels…").foregroundStyle(Dx.muted) }
                .frame(maxWidth: .infinity).padding(.top, heroHeight * 0.7)
        } else if let error = live.error, live.channelCount == 0 {
            ContentUnavailableView("Live TV Didn't Load", systemImage: "wifi.exclamationmark", description: Text(error)).padding(.top, heroHeight * 0.4)
        } else {
            VStack(alignment: .leading, spacing: 30) {
                if let (c, p) = top { hero(c, p) } else { TVHero(art: .symbol("tv"), kicker: "Live TV", title: "\(live.channelCount.formatted()) channels", line: "Tap a group to see what's on.", height: heroHeight * 0.75) { EmptyView() } }
                if !live.favourites.isEmpty { shelf("Favourites", live.favourites) }
                if !live.sportNow.isEmpty {
                    shelf("Sport On Now", live.sportNow.map { item in var c = item.channel; c.now = item.programme; return c })
                }
                if !live.recents.isEmpty { shelf("Recently Watched", live.recents) }
                VStack(alignment: .leading, spacing: 12) {
                    Text("Browse Channels").font(.title2.bold())
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 12)], spacing: 12) {
                        ForEach(live.groups, id: \.name) { g in
                            NavigationLink { ChannelGroup(group: g.name) } label: {
                                VStack(alignment: .leading) {
                                    Text(g.name).font(.headline).lineLimit(1)
                                    Spacer(minLength: 0)
                                    Text("\(g.count) channel\(g.count == 1 ? "" : "s")").font(.footnote.weight(.medium)).foregroundStyle(.white.opacity(0.78))
                                }
                                .padding(14)
                                .frame(maxWidth: .infinity, minHeight: 84, maxHeight: 84, alignment: .topLeading)
                                .background(Color(argb: LivePages.shared.groupColour(label: g.name)), in: .rect(cornerRadius: 16))
                                .contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(.horizontal, Dx.gutter)
            }
        }
    }

    /** What the big picture shows: live sport with a photo, then something with one on a channel you watch, then whatever's on */
    private var top: (LiveChannel, Programme?)? {
        if let s = live.sportNow.first(where: { $0.programme.icon != nil }) { return (s.channel, s.programme) }
        let mine = (live.recents + live.favourites).compactMap { c in c.now.map { (c, $0) } }
        if let m = mine.first(where: { $0.1.icon != nil }) ?? mine.first ?? live.sportNow.first.map({ ($0.channel, $0.programme) }) { return (m.0, m.1) }
        // (the guide takes a moment longer than the channels do)
        return (live.recents.first ?? live.favourites.first).map { ($0, nil) }
    }

    private func hero(_ c: LiveChannel, _ p: Programme?) -> some View {
        let favourite = live.favourites.contains { $0.id == c.id }
        let photo = p.flatMap { $0.icon ?? live.backdrops[$0.id] }
        return TVHero(art: photo.map { .photo($0, spare: nil, tint: .channel(c.name)) } ?? .channel(name: c.name, logo: live.guideLogos[c.id] ?? c.logo),
                      kicker: p == nil ? "Last watched" : c.name, title: p?.title ?? c.name, line: p.map { "On now until \(LiveTV.clock($0.end))" } ?? "On now", live: true, height: heroHeight) {
            PrimaryPill(label: "Watch Live") { live.play(c.id, name: c.name) }
            GlassCircle(icon: favourite ? "star.fill" : "star", label: favourite ? "Remove from Favourites" : "Add to Favourites") { live.toggleFavourite(c.id) }
        }
        .task(id: p?.id) { if let p { await live.findBackdrop(p) } }
    }

    private func shelf(_ title: String, _ list: [LiveChannel]) -> some View {
        TVShelf(title: title) { ForEach(list) { c in ChannelCard(channel: c).frame(width: sizeClass == .regular ? 200 : 164) } }
    }
}

/** A channel in a list: logo, what's on now (with how far through) and what's next */
struct ChannelLine: View {
    var channel: LiveChannel

    var body: some View {
        HStack(spacing: 14) {
            ChannelLogo(id: channel.id, url: channel.logo, name: channel.name)
            VStack(alignment: .leading, spacing: 3) {
                Text(channel.now?.title ?? channel.name).font(.subheadline.weight(.semibold)).lineLimit(1)
                if let now = channel.now {
                    LiveProgress(value: now.progress()).frame(maxWidth: 140)
                }
                Text(channel.next.map { "Then \(LiveTV.clock($0.start)) \($0.title)" } ?? channel.name)
                    .font(.caption).foregroundStyle(Dx.muted).lineLimit(1)
            }
            Spacer(minLength: 0)
            if channel.favourite { Image(systemName: "star.fill").font(.caption).foregroundStyle(Dx.muted) }
        }
        .padding(.vertical, 6)
        .contentShape(.rect)
    }
}

/** Every channel in a group (Entertainment, Sports, News…), as tiles */
private struct ChannelGroup: View {
    var group: String
    @State private var channels: [LiveChannel] = []

    var body: some View {
        ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 14, alignment: .top)], spacing: 22) {
                ForEach(channels) { ChannelCard(channel: $0) }
            }
            .padding(.horizontal, Dx.gutter)
            .padding(.vertical, 10)
        }
        .screenBackground()
        .navigationTitle(group)
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { channels = LiveTV.shared.channels(in: group) }
    }
}

// MARK: - Guide

/** The guide as a grid, as the TV's: channels stay at the left, the day runs along the top, and a red line is now */
private struct TVGuide: View {
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var live = LiveTV.shared
    /** Days from today */
    @State private var day = 0
    @State private var rows: [GuideRow] = []
    @State private var ready = false
    @State private var shown: ProgrammeSheet.Item?

    /** How wide a minute is: pinched wider to read the names, as a video editor's timeline is, and kept */
    @AppStorage("tv.guide.minute") private var kept = 4.0
    @State private var pinched: CGFloat?
    /** Where the pinch began: the width then, and the minute between the fingers */
    @State private var hold: (width: CGFloat, at: CGFloat)?
    @State private var position = ScrollPosition()
    @State private var offset = Offset()
    private final class Offset { var point = CGPoint.zero }
    private static let widths: ClosedRange<CGFloat> = 2.5...16
    private var minute: CGFloat { pinched ?? CGFloat(kept) }
    private let rowHeight: CGFloat = 70
    private var labels: CGFloat { sizeClass == .regular ? 128 : 88 }

    /** A day runs from six in the morning to six the next; today's goes back at least five */
    private var window: (from: Date, to: Date) {
        let cal = Calendar.current, now = Date()
        func six(_ d: Int) -> Date { cal.date(bySettingHour: 6, minute: 0, second: 0, of: cal.date(byAdding: .day, value: d, to: now)!)! }
        return (day == 0 ? min(six(0), Self.half(now.addingTimeInterval(-5.5 * 3600))) : six(day), six(day + 1))
    }
    private static func half(_ d: Date) -> Date { Date(timeIntervalSince1970: (d.timeIntervalSince1970 / 1800).rounded(.down) * 1800) }

    /** How far back there's anything to catch up on, in days (what the provider keeps, a week at most) */
    private var back: Int { min(live.guide.map(\.catchupDays).max() ?? 0, 7) }

    /** Today opens at now, with the day so far to its left; another day where its programmes begin (a quarter of the channels', not one odd early one) */
    private func opening(_ from: Date) -> CGPoint {
        let firsts = rows.compactMap { $0.programmes.first?.start }.sorted()
        let at = day == 0 ? Self.half(Date()) : firsts.isEmpty ? from : max(Self.half(firsts[firsts.count / 4]), from)
        return CGPoint(x: CGFloat(at.timeIntervalSince(from) / 60) * minute, y: 0)
    }

    var body: some View {
        let w = window
        let length = CGFloat(w.to.timeIntervalSince(w.from) / 60) * minute
        VStack(alignment: .leading, spacing: 0) {
            Color.clear.frame(height: 56)
            days
            if rows.isEmpty {
                Group {
                    if !ready || live.state == .loading { ProgressView() }
                    else { ContentUnavailableView("No Guide", systemImage: "list.bullet.rectangle", description: Text("The TV guide didn't load. Try again in a moment.")) }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView([.horizontal, .vertical]) {
                    LazyVStack(alignment: .leading, spacing: 6, pinnedViews: .sectionHeaders) {
                        Section {
                            ForEach(rows) { row in line(row, w.from, w.to).frame(width: labels + length, height: rowHeight, alignment: .leading) }
                        } header: { ruler(w.from, w.to).frame(width: labels + length, height: 30, alignment: .leading).background(.black).zIndex(2) }
                    }
                    .frame(width: labels + length, alignment: .topLeading)
                    .overlay(alignment: .topLeading) { if day == 0 { nowLine(w.from) } }
                }
                .scrollIndicators(.hidden)
                .scrollPosition($position)
                .onScrollGeometryChange(for: CGPoint.self) { $0.contentOffset } action: { _, now in offset.point = now }
                .simultaneousGesture(stretch)
                .sensoryFeedback(.impact(weight: .light), trigger: minute == Self.widths.lowerBound || minute == Self.widths.upperBound) { _, end in end }
                .accessibilityZoomAction { a in kept = Double(min(max(CGFloat(kept) * (a.direction == .zoomIn ? 1.5 : 1 / 1.5), Self.widths.lowerBound), Self.widths.upperBound)) }
                .id(day)
                .onAppear { position.scrollTo(point: opening(w.from)) }
            }
        }
        .task(id: "\(day):\(live.guide.count):\(live.state)") {
            // (the chip lights at once; a day's guide takes a moment to put together)
            await Task.yield()
            guard live.state != .loading || !live.guide.isEmpty else { return }
            let had = live.rows(from: w.from, to: w.to)
            if day == 0, had.contains(where: { !$0.programmes.isEmpty }) { rows = had }
            await live.loadDay(from: w.from, to: w.to)
            guard !Task.isCancelled else { return }
            rows = live.rows(from: w.from, to: w.to)
            ready = true
        }
        .sheet(item: $shown) { ProgrammeSheet(item: $0).presentationDetents([.medium, .large]) }
    }

    /** Two fingers apart widen the day, together squeeze it; the time between them stays where it is */
    private var stretch: some Gesture {
        MagnifyGesture(minimumScaleDelta: 0.02)
            .onChanged { v in
                let x = max(v.startLocation.x, labels)
                let from = hold ?? (minute, (offset.point.x + x - labels) / minute)
                if hold == nil { hold = from }
                let wide = min(max(from.width * v.magnification, Self.widths.lowerBound), Self.widths.upperBound)
                pinched = wide
                position.scrollTo(point: CGPoint(x: max(0, from.at * wide + labels - x), y: offset.point.y))
            }
            .onEnded { _ in
                if let pinched { kept = Double(pinched) }
                pinched = nil
                hold = nil
            }
    }

    private var days: some View {
        ScrollViewReader { reader in
            ScrollView(.horizontal) {
                HStack(spacing: 8) {
                    ForEach(-back..<6, id: \.self) { d in
                        let date = Calendar.current.date(byAdding: .day, value: d, to: Date())!
                        let on = d == day
                        Button {
                            if d != day { rows = []; ready = false; day = d }
                            else { withAnimation(.smooth) { position.scrollTo(point: CGPoint(x: opening(window.from).x, y: offset.point.y)) } }
                        } label: {
                            Text(d == 0 ? "Today" : d == 1 ? "Tomorrow" : d == -1 ? "Yesterday" : date.formatted(.dateTime.weekday(.wide)))
                                .font(.subheadline.weight(.semibold))
                                .padding(.horizontal, 16).frame(minHeight: 44)
                                .foregroundStyle(on ? .black : .white)
                                .background(on ? .white : .white.opacity(0.12), in: .capsule)
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(on ? .isSelected : [])
                        .accessibilityHint(on && d == 0 ? "Goes back to now" : "")
                        .id(d)
                    }
                }
                .padding(.horizontal, Dx.gutter)
            }
            .scrollIndicators(.hidden)
            // (a peek of yesterday beside Today: there's a way back)
            .onAppear { reader.scrollTo(day, anchor: UnitPoint(x: 0.3, y: 0.5)) }
            .onChange(of: back) { reader.scrollTo(day, anchor: UnitPoint(x: 0.3, y: 0.5)) }
            .onChange(of: day) { withAnimation(.smooth) { reader.scrollTo(day, anchor: .center) } }
        }
        .fixedSize(horizontal: false, vertical: true)
        .padding(.bottom, 10)
    }

    private func ruler(_ from: Date, _ to: Date) -> some View {
        ZStack(alignment: .leading) {
            ForEach(0..<Int(to.timeIntervalSince(from) / 1800), id: \.self) { i in
                Text(LiveTV.clock(from.addingTimeInterval(Double(i) * 1800)))
                    .font(.footnote.weight(.semibold).monospacedDigit()).foregroundStyle(Dx.muted)
                    .offset(x: labels + CGFloat(i) * 30 * minute + 2)
            }
        }
    }

    private func nowLine(_ from: Date) -> some View {
        TimelineView(.everyMinute) { t in
            Rectangle().fill(.red).frame(width: 2)
                .offset(x: labels + CGFloat(t.date.timeIntervalSince(from) / 60) * minute)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        }
        .padding(.top, 28)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        // (under the channels as the day is swiped along)
        .mask(alignment: .leading) {
            Rectangle().visualEffect { [labels] c, p in c.offset(x: max(0, -p.frame(in: .scrollView(axis: .horizontal)).minX) + labels) }
        }
    }

    private func line(_ row: GuideRow, _ from: Date, _ to: Date) -> some View {
        ZStack(alignment: .leading) {
            let list = row.programmes.filter { $0.end > from && $0.start < to }
            if list.isEmpty {
                Text("No information").font(.subheadline).foregroundStyle(Dx.faint).padding(.leading, 12)
                    .frame(width: 60 * minute, height: rowHeight, alignment: .leading).background(Color(white: 0.09), in: .rect(cornerRadius: 12)).offset(x: labels)
            }
            ForEach(list) { p in
                let start = max(p.start, from), end = min(p.end, to)
                block(row, p, width: max(CGFloat(end.timeIntervalSince(start) / 60) * minute - 4, 10))
                    .offset(x: labels + CGFloat(start.timeIntervalSince(from) / 60) * minute)
            }
            // (the logo alone, as the TV's guide has it)
            ChannelMark(name: row.name, logo: LiveTV.sharper(row.logo))
                .padding(.vertical, 9)
                .padding(.leading, sizeClass == .regular ? Dx.gutter : 14).padding(.trailing, 12)
                .frame(width: labels, height: rowHeight)
                .background(.black)
                .contentShape(.rect)
                .onTapGesture { if let id = row.channelId { live.play(id, name: row.name) } }
                .accessibilityElement(children: .ignore).accessibilityLabel(row.name).accessibilityAddTraits(.isButton)
                .contextMenu { menu(row) }
                .visualEffect { c, p in c.offset(x: max(0, -p.frame(in: .scrollView(axis: .horizontal)).minX)) }
        }
    }

    private func block(_ row: GuideRow, _ p: Programme, width: CGFloat) -> some View {
        let on = p.isOn(), gone = p.end <= Date(), replay = gone && row.keeps(p)
        return Button {
            if on || replay, let id = row.channelId { live.play(id, name: row.name, programme: replay ? p : nil) } else { shown = .init(row: row, programme: p) }
        } label: {
            VStack(alignment: .leading, spacing: 2) {
                Text(p.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                HStack(spacing: 4) {
                    if replay { Image(systemName: "gobackward").font(.caption2.weight(.bold)) }
                    Text(LiveTV.clock(p.start)).font(.footnote).lineLimit(1).fixedSize()
                }
                .foregroundStyle(Dx.muted)
            }
            // (no room for words in a five-minute slot)
            .opacity(width < 62 ? 0 : gone && !replay ? 0.4 : 1)
            // (a long programme's name stays in sight as the day is swiped along)
            .visualEffect { [labels] c, g in c.offset(x: min(max(0, labels - g.frame(in: .scrollView(axis: .horizontal)).minX + 12), max(0, width - 24 - min(g.size.width, 90)))) }
            .padding(.horizontal, 12)
            .frame(width: width, height: rowHeight, alignment: .leading)
            .background(Color(white: on ? 0.23 : 0.105), in: .rect(cornerRadius: 12))
            .clipShape(.rect(cornerRadius: 12))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(p.title), \(row.name), \(p.times)")
        .accessibilityHint(replay ? "Plays it from the start" : "")
        .contextMenu {
            if let id = row.channelId, replay || (on && row.keeps(p)) {
                Button { live.play(id, name: row.name, programme: p, fromStart: true) } label: { Label("Watch from the Start", systemImage: "gobackward") }
            }
            menu(row)
            Button { shown = .init(row: row, programme: p) } label: { Label("About This Programme", systemImage: "info.circle") }
        }
    }

    @ViewBuilder private func menu(_ row: GuideRow) -> some View {
        if let id = row.channelId {
            Button { live.play(id, name: row.name) } label: { Label("Watch Live", systemImage: "play.fill") }
            Button { live.toggleFavourite(id) } label: {
                Label(row.favourite ? "Remove from Favourites" : "Add to Favourites", systemImage: row.favourite ? "star.slash" : "star")
            }
            NavigationLink { ChannelSchedule(channelId: id, name: row.name) } label: { Label("Schedule", systemImage: "list.bullet.rectangle") }
        }
    }
}

/** A programme: what it is, when, and Watch (live now, or from the provider's catch-up when it's over) */
private struct ProgrammeSheet: View {
    struct Item: Identifiable { var row: GuideRow; var programme: Programme; var id: String { programme.id } }
    var item: Item
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let p = item.programme
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 12) {
                    ChannelLogo(id: item.row.channelId, url: item.row.logo, name: item.row.name)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(item.row.name).font(.subheadline.weight(.semibold))
                        Text(dayText(p.start) + " · " + p.times).font(.caption).foregroundStyle(Dx.muted)
                    }
                }
                Text(p.title).font(.title2.bold())
                if let sub = p.subtitle { Text(sub).font(.headline).foregroundStyle(Dx.muted) }
                if let d = p.description { Text(d).font(.body).foregroundStyle(.white.opacity(0.85)) }
                if let id = item.row.channelId {
                    if p.isOn() {
                        watch("Watch Live", "play.fill") { LiveTV.shared.play(id, name: item.row.name) }
                        if item.row.keeps(p) { watch("Watch from the Start", "gobackward") { LiveTV.shared.play(id, name: item.row.name, programme: p, fromStart: true) } }
                    } else if p.end < Date(), !item.row.keeps(p) {
                        Text("Your provider doesn't keep this one to catch up on.").font(.subheadline).foregroundStyle(Dx.muted)
                    } else if p.end < Date() {
                        watch("Watch from the Start", "gobackward") { LiveTV.shared.play(id, name: item.row.name, programme: p) }
                    } else if p.start > Date() {
                        Text("Starts in \(LiveTV.wait(until: p.start)).").font(.subheadline).foregroundStyle(Dx.muted)
                    }
                }
            }
            .padding(Dx.gutter)
            .padding(.top, 10)
        }
    }

    private func watch(_ text: String, _ icon: String, action: @escaping () -> Void) -> some View {
        Button { dismiss(); action() } label: {
            Label(text, systemImage: icon).font(.headline).frame(maxWidth: .infinity).frame(height: 44)
        }
        .buttonStyle(.glassProminent)
        .tint(.white)
        .foregroundStyle(.black)
        .padding(.top, 6)
    }

    private func dayText(_ d: Date) -> String {
        Calendar.current.isDateInToday(d) ? "Today" : Calendar.current.isDateInTomorrow(d) ? "Tomorrow" : Calendar.current.isDateInYesterday(d) ? "Yesterday" : d.formatted(.dateTime.weekday(.wide).day().month(.wide))
    }
}

extension LiveTV {
    /** "2 hours 10 minutes", "25 minutes" */
    nonisolated static func wait(until d: Date) -> String {
        let m = max(Int(d.timeIntervalSinceNow / 60), 1)
        if m < 60 { return "\(m) minute\(m == 1 ? "" : "s")" }
        let h = m / 60, rest = m % 60
        return "\(h) hour\(h == 1 ? "" : "s")" + (rest > 0 ? " \(rest) min" : "")
    }
}

/** A channel's programmes: what's been on (to catch up on, when the provider keeps it), on now, and coming up */
struct ChannelSchedule: View {
    var channelId: String
    var name: String
    @State private var list: [Programme] = []
    @State private var channel: LiveChannel?

    var body: some View {
        ScrollViewReader { proxy in
            List {
                ForEach(groupedDays, id: \.0) { day, programmes in
                    Section(day) {
                        ForEach(programmes) { p in
                            row(p).id(p.id).listRowBackground(p.isOn() ? Color.white.opacity(0.08) : Color.clear)
                        }
                    }
                }
            }
            .listStyle(.plain)
            .onChange(of: list.count) {
                if let on = list.first(where: { $0.isOn() }) { proxy.scrollTo(on.id, anchor: .top) }
            }
        }
        .screenBackground()
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { _ = LiveTV.shared.toggleFavourite(channelId); channel = LiveTV.shared.channel(channelId) } label: {
                    Image(systemName: channel?.favourite == true ? "star.fill" : "star")
                }
                .accessibilityLabel(channel?.favourite == true ? "Remove from Favourites" : "Add to Favourites")
            }
        }
        .onAppear {
            channel = LiveTV.shared.channel(channelId)
            let back = Double(max(channel?.catchupDays ?? 0, 0)) * 86400
            list = LiveTV.shared.programmes(channelId, from: Date().addingTimeInterval(-max(back, 3 * 3600)), to: Date().addingTimeInterval(2 * 86400))
        }
    }

    private var groupedDays: [(String, [Programme])] {
        var out: [(String, [Programme])] = []
        for p in list {
            let d = Calendar.current.isDateInToday(p.start) ? "Today" : Calendar.current.isDateInTomorrow(p.start) ? "Tomorrow" : Calendar.current.isDateInYesterday(p.start) ? "Yesterday" : p.start.formatted(.dateTime.weekday(.wide).day().month(.wide))
            if out.last?.0 == d { out[out.count - 1].1.append(p) } else { out.append((d, [p])) }
        }
        return out
    }

    private func row(_ p: Programme) -> some View {
        let past = p.end < Date()
        let canCatchUp = past && (channel?.catchupDays ?? 0) > 0
        return Button {
            if p.isOn() { LiveTV.shared.play(channelId, name: name) }
            else if canCatchUp { LiveTV.shared.play(channelId, name: name, programme: p) }
        } label: {
            HStack(alignment: .top, spacing: 14) {
                Text(LiveTV.clock(p.start)).font(.subheadline.monospacedDigit()).foregroundStyle(Dx.muted).frame(width: 48, alignment: .leading)
                VStack(alignment: .leading, spacing: 3) {
                    Text(p.title).font(.subheadline.weight(.semibold)).foregroundStyle(past && !canCatchUp ? Dx.muted : .white)
                    if p.isOn() { LiveProgress(value: p.progress()).frame(maxWidth: 160) }
                    if let d = p.description { Text(d).font(.caption).foregroundStyle(Dx.muted).lineLimit(2) }
                }
                Spacer(minLength: 0)
                if p.isOn() { Text("LIVE").font(.caption2.weight(.heavy)).padding(.horizontal, 6).padding(.vertical, 2).background(.white, in: .capsule).foregroundStyle(.black) }
                else if canCatchUp { Image(systemName: "gobackward").foregroundStyle(Dx.muted) }
            }
            .padding(.vertical, 4)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Search

private struct TVSearchResults: View {
    var query: String
    @State private var results = LiveTV.SearchResults()

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 10) {
            if results.isEmpty {
                ContentUnavailableView.search(text: query)
            }
            if !results.channels.isEmpty {
                Text("Channels").font(.title3.bold())
                ForEach(results.channels) { c in
                    Button { LiveTV.shared.play(c.id, name: c.name) } label: { ChannelLine(channel: c) }
                        .buttonStyle(.plain)
                        .channelMenu(c.id, name: c.name, favourite: c.favourite)
                }
            }
            if !results.onNow.isEmpty { programmes("On Now", results.onNow) }
            if !results.upcoming.isEmpty { programmes("Coming Up", results.upcoming) }
        }
        .padding(.horizontal, Dx.gutter)
        .task(id: query) {
            try? await Task.sleep(for: .milliseconds(250))
            if !Task.isCancelled { results = LiveTV.shared.search(query) }
        }
    }

    private func programmes(_ title: String, _ list: [(LiveChannel, Programme)]) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.title3.bold()).padding(.top, 12)
            ForEach(list, id: \.1.id) { c, p in
                Button { if p.isOn() { LiveTV.shared.play(c.id, name: c.name) } } label: {
                    HStack(spacing: 14) {
                        ChannelLogo(id: c.id, url: c.logo, name: c.name)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(p.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                            Text((p.isOn() ? "Now" : (Calendar.current.isDateInToday(p.start) ? "" : p.start.formatted(.dateTime.weekday(.abbreviated)) + " ") + LiveTV.clock(p.start)) + " · \(c.name)")
                                .font(.caption).foregroundStyle(Dx.muted).lineLimit(1)
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(.vertical, 4)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
            }
        }
    }
}

/** Find a team (football clubs, US sport) and follow it: synced, so the TV shows it too */
struct FollowTeamSheet: View {
    @State private var query = ""
    @State private var found: [JSON] = []
    @State private var searching = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                if searching { ProgressView().frame(maxWidth: .infinity) }
                ForEach(found.indices, id: \.self) { i in
                    let t = found[i]
                    let on = LiveTV.shared.isFollowing(t)
                    Button { Task { await LiveTV.shared.toggleTeam(t); dismiss() } } label: {
                        HStack(spacing: 12) {
                            Art(url: t.text("logoUrl").flatMap(URL.init(string:)), contentMode: .fit).frame(width: 30, height: 30)
                            VStack(alignment: .leading, spacing: 1) {
                                Text(t.string("name")).font(.body.weight(.medium))
                                Text(t.string("leagueName")).font(.caption).foregroundStyle(Dx.muted)
                            }
                            Spacer()
                            Image(systemName: on ? "checkmark.circle.fill" : "plus.circle").font(.title3)
                        }
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                }
            }
            .listStyle(.plain)
            .navigationTitle("Follow a Team")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Spurs, Arsenal, Lakers…")
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } } }
            .task(id: query) {
                let q = query.trimmingCharacters(in: .whitespaces)
                guard q.count >= 3 else { found = []; return }
                try? await Task.sleep(for: .milliseconds(400))
                guard !Task.isCancelled else { return }
                searching = true
                found = await LiveTV.shared.searchTeams(q)
                searching = false
            }
        }
    }
}
