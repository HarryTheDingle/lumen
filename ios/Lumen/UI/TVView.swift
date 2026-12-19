import SwiftUI

/**
 * The TV tab: Live TV from the account's providers (added here or on the TV; the gear lists them), as the TV's Live TV has it, laid out for a phone.
 * Three parts, picked at the top: Now (sport on now, favourites, recently watched, every channel by group, and search),
 * the Guide (a time chosen along the top, each channel's programme then: a phone's width can't hold the TV's grid), and
 * Sports (the profile's teams, what's live, today's fixtures, each with where it's on). Tapping something on now plays it.
 */
struct TVView: View {
    @Environment(Stremio.self) private var stremio
    @State private var live = LiveTV.shared
    @AppStorage("tv.part") private var part = Part.now
    @State private var query = ""
    @State private var adding = false

    enum Part: String, CaseIterable { case now = "Now", guide = "Guide", sports = "Sports" }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                Picker("Show", selection: $part) {
                    ForEach(Part.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                // (an iPad's is a short bar in the middle, not right across)
                .frame(maxWidth: 480)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, Dx.gutter)
                if !query.trimmingCharacters(in: .whitespaces).isEmpty {
                    TVSearchResults(query: query)
                } else if !live.hasSources && live.state == .ready {
                    noProviders
                } else {
                    switch part {
                    case .now: TVNow()
                    case .guide: TVGuide()
                    case .sports: TVSports()
                    }
                }
            }
            .padding(.bottom, 30)
        }
        .screenBackground()
        .navigationTitle("TV")
        .searchable(text: $query, prompt: "Channels and programmes")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                NavigationLink { LiveProvidersView() } label: { Image(systemName: "gearshape") }
                    .accessibilityLabel("Live TV Providers")
            }
        }
        .sheet(isPresented: $adding, onDismiss: { Task { await live.load() } }) { NavigationStack { AddProviderView() } }
        .refreshable { await live.load(force: true); if part == .sports { await live.loadSports() } }
        .task { await live.load() }
        .onChange(of: stremio.viewer?.id) { Task { await live.load() } }
        .alert("Someone else is watching", isPresented: Binding(get: { live.conflict != nil }, set: { if !$0 { live.conflict = nil } }), presenting: live.conflict) { c in
            Button("Watch Anyway") { live.play(c.channel, name: c.name, anyway: true) }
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
        .padding(.top, 40)
    }
}

// MARK: - Pieces

/** A channel's logo on a dark tile (the logos are often white marks, made for dark) */
struct ChannelLogo: View {
    var url: URL?
    var name: String
    var size: CGSize = CGSize(width: 64, height: 40)

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 8).fill(Color(white: 0.16))
            if let url {
                Art(url: url, contentMode: .fit).padding(6)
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

/** A channel as a card: its logo, what's on and how far through */
struct ChannelCard: View {
    var channel: LiveChannel
    var width: CGFloat = 200

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ZStack(alignment: .topLeading) {
                RoundedRectangle(cornerRadius: 14).fill(Color(white: 0.11))
                VStack(alignment: .leading, spacing: 6) {
                    ChannelLogo(url: channel.logo, name: channel.name, size: CGSize(width: 84, height: 48))
                    Spacer(minLength: 0)
                    Text(channel.now?.title ?? channel.name).font(.subheadline.weight(.semibold)).lineLimit(2)
                    if let now = channel.now {
                        LiveProgress(value: now.progress())
                        Text("\(now.minutesLeft) min left").font(.caption2).foregroundStyle(Dx.muted)
                    }
                }
                .padding(12)
            }
            .frame(width: width, height: width * 0.62)
        }
        .contentShape(.rect)
    }
}

/** A row of cards under a heading */
private struct TVShelf<Content: View>: View {
    var title: String
    @ViewBuilder var content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.title3.bold()).padding(.horizontal, Dx.gutter)
            ScrollView(.horizontal) {
                LazyHStack(spacing: 12) { content }
                    .padding(.horizontal, Dx.gutter)
            }
            .scrollIndicators(.hidden)
        }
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
    @State private var live = LiveTV.shared

    var body: some View {
        if live.state == .loading && live.channelCount == 0 {
            HStack(spacing: 10) { ProgressView(); Text("Finding your channels…").foregroundStyle(Dx.muted) }
                .frame(maxWidth: .infinity).padding(.top, 60)
        } else if let error = live.error, live.channelCount == 0 {
            ContentUnavailableView("Live TV Didn't Load", systemImage: "wifi.exclamationmark", description: Text(error))
        } else {
            LazyVStack(alignment: .leading, spacing: 28) {
                if !live.sportNow.isEmpty {
                    TVShelf(title: "Sport On Now") {
                        ForEach(live.sportNow, id: \.channel.id) { item in
                            Button { live.play(item.channel.id, name: item.channel.name) } label: {
                                var c = item.channel
                                let _ = (c.now = item.programme)
                                ChannelCard(channel: c, width: 240)
                            }
                            .buttonStyle(.plain)
                            .channelMenu(item.channel.id, name: item.channel.name, favourite: item.channel.favourite)
                        }
                    }
                }
                if !live.favourites.isEmpty { shelf("Favourites", live.favourites) }
                if !live.recents.isEmpty { shelf("Recently Watched", live.recents) }
                VStack(alignment: .leading, spacing: 4) {
                    Text("All Channels").font(.title3.bold()).padding(.bottom, 6)
                    ForEach(live.groups, id: \.name) { g in
                        NavigationLink { ChannelGroup(group: g.name) } label: {
                            HStack {
                                Text(g.name).font(.body.weight(.medium))
                                Spacer()
                                Text("\(g.count)").foregroundStyle(Dx.muted)
                                Image(systemName: "chevron.right").font(.caption.weight(.bold)).foregroundStyle(Dx.faint)
                            }
                            .padding(.vertical, 12)
                            .contentShape(.rect)
                        }
                        .buttonStyle(.plain)
                        Divider().opacity(0.4)
                    }
                }
                .padding(.horizontal, Dx.gutter)
            }
        }
    }

    private func shelf(_ title: String, _ list: [LiveChannel]) -> some View {
        TVShelf(title: title) {
            ForEach(list) { c in
                Button { live.play(c.id, name: c.name) } label: { ChannelCard(channel: c) }
                    .buttonStyle(.plain)
                    .channelMenu(c.id, name: c.name, favourite: c.favourite)
            }
        }
    }
}

/** A channel in a list: logo, what's on now (with how far through) and what's next */
struct ChannelLine: View {
    var channel: LiveChannel

    var body: some View {
        HStack(spacing: 14) {
            ChannelLogo(url: channel.logo, name: channel.name)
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

/** Every channel in a group (Entertainment, Sports, News…) */
private struct ChannelGroup: View {
    var group: String
    @State private var channels: [LiveChannel] = []

    var body: some View {
        List(channels) { c in
            Button { LiveTV.shared.play(c.id, name: c.name) } label: { ChannelLine(channel: c) }
                .buttonStyle(.plain)
                .channelMenu(c.id, name: c.name, favourite: c.favourite)
                .listRowBackground(Color.clear)
        }
        .listStyle(.plain)
        .screenBackground()
        .navigationTitle(group)
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { channels = LiveTV.shared.channels(in: group) }
    }
}

// MARK: - Guide

private struct TVGuide: View {
    @Environment(\.horizontalSizeClass) private var width
    @State private var live = LiveTV.shared
    /** The time chosen along the top: nil is now */
    @State private var at: Date?
    @State private var shown: (GuideRow, Programme)?

    /** Now, then each half hour for a day */
    private var times: [Date] {
        let cal = Calendar.current
        let now = Date()
        let minute = cal.component(.minute, from: now)
        let first = cal.date(bySettingHour: cal.component(.hour, from: now), minute: minute < 30 ? 30 : 0, second: 0, of: now)!
            .addingTimeInterval(minute < 30 ? 0 : 3600)
        return (0..<48).map { first.addingTimeInterval(Double($0) * 1800) }
    }

    var body: some View {
        let when = at ?? Date()
        VStack(alignment: .leading, spacing: 12) {
            ScrollView(.horizontal) {
                HStack(spacing: 8) {
                    chip("Now", on: at == nil) { at = nil }
                    ForEach(times, id: \.self) { t in
                        chip(day(t) + LiveTV.clock(t), on: at == t) { at = t }
                    }
                }
                .padding(.horizontal, Dx.gutter)
            }
            .scrollIndicators(.hidden)
            if live.guide.isEmpty {
                if live.state == .loading {
                    ProgressView().frame(maxWidth: .infinity).padding(.top, 40)
                } else {
                    ContentUnavailableView("No Guide", systemImage: "list.bullet.rectangle", description: Text("The TV guide didn't load. Pull down to try again."))
                }
            }
            LazyVStack(spacing: 0) {
                ForEach(live.guide) { row in
                    line(row, at: when)
                    Divider().opacity(0.35).padding(.leading, Dx.gutter + 78)
                }
            }
        }
        .task(id: at) { await live.loadGuide(around: when) }
        .sheet(item: Binding(get: { shown.map { ProgrammeSheet.Item(row: $0.0, programme: $0.1) } }, set: { if $0 == nil { shown = nil } })) { item in
            ProgrammeSheet(item: item)
                .presentationDetents([.medium, .large])
        }
    }

    /** A programme after this one (iPad): its time and title, tapped for more */
    private func later(_ row: GuideRow, _ p: Programme) -> some View {
        Button { shown = (row, p) } label: {
            VStack(alignment: .leading, spacing: 3) {
                Text(p.title).font(.subheadline).foregroundStyle(Dx.muted).lineLimit(1)
                Text(p.times).font(.caption).foregroundStyle(Dx.faint)
            }
            .frame(width: 220, alignment: .leading)
            .padding(.leading, 12)
            .overlay(alignment: .leading) { Rectangle().fill(.white.opacity(0.12)).frame(width: 1) }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }

    private func day(_ t: Date) -> String {
        Calendar.current.isDateInToday(t) ? "" : Calendar.current.isDateInTomorrow(t) ? "Tomorrow " : t.formatted(.dateTime.weekday(.abbreviated)) + " "
    }

    private func chip(_ text: String, on: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(text)
                .font(.subheadline.weight(.semibold))
                .padding(.horizontal, 14).padding(.vertical, 8)
                .foregroundStyle(on ? .black : .white)
                .background(on ? AnyShapeStyle(.white) : AnyShapeStyle(Color(white: 0.16)), in: .capsule)
        }
        .buttonStyle(.plain)
    }

    private func line(_ row: GuideRow, at when: Date) -> some View {
        let p = row.on(at: when)
        let next = row.after(p)
        let onNow = p?.isOn() == true
        return Button {
            if onNow, let id = row.channelId { LiveTV.shared.play(id, name: row.name) }
            else if let p { shown = (row, p) }
        } label: {
            HStack(spacing: 14) {
                ChannelLogo(url: row.logo, name: row.name)
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 5) {
                        // (Christmas: a gold mark on a Christmas programme)
                        if Festive.shared.marks && Festive.looksFestive(p?.title) { Image(systemName: "snowflake").font(.caption.weight(.semibold)).foregroundStyle(Festive.gold) }
                        Text(p?.title ?? "No information").font(.subheadline.weight(.semibold)).lineLimit(1)
                            .foregroundStyle(p == nil ? Dx.muted : .white)
                    }
                    if let p {
                        HStack(spacing: 8) {
                            Text(p.times).font(.caption).foregroundStyle(Dx.muted)
                            if onNow { LiveProgress(value: p.progress()).frame(width: 60) }
                        }
                    }
                    if let next, width != .regular { Text("Then \(next.title)").font(.caption).foregroundStyle(Dx.faint).lineLimit(1) }
                }
                .frame(maxWidth: width == .regular ? 320 : .infinity, alignment: .leading)
                // An iPad's width: what's on after, side by side, like a TV guide
                if width == .regular, let next {
                    later(row, next)
                    if let then = row.after(next) { later(row, then) }
                }
                Spacer(minLength: 0)
                if row.channelId == nil {
                    Text("Not on your providers").font(.caption2).foregroundStyle(Dx.faint)
                } else if onNow {
                    Image(systemName: "play.circle.fill").font(.title2).foregroundStyle(.white.opacity(0.9))
                }
            }
            .padding(.horizontal, Dx.gutter)
            .padding(.vertical, 10)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .contextMenu {
            if let id = row.channelId {
                Button { LiveTV.shared.play(id, name: row.name) } label: { Label("Watch Live", systemImage: "play.fill") }
                Button { LiveTV.shared.toggleFavourite(id) } label: {
                    Label(row.favourite ? "Remove from Favourites" : "Add to Favourites", systemImage: row.favourite ? "star.slash" : "star")
                }
                NavigationLink { ChannelSchedule(channelId: id, name: row.name) } label: { Label("Schedule", systemImage: "list.bullet.rectangle") }
            }
            if let p { Button { shown = (row, p) } label: { Label("About This Programme", systemImage: "info.circle") } }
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
                    ChannelLogo(url: item.row.logo, name: item.row.name)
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
                    } else if p.end < Date(), item.row.catchup {
                        watch("Watch from Catch-Up", "gobackward") { LiveTV.shared.play(id, name: item.row.name, programme: p) }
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
                        ChannelLogo(url: c.logo, name: c.name)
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

// MARK: - Sports

private struct TVSports: View {
    @State private var live = LiveTV.shared
    @State private var follow = false

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 26) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text("My Teams").font(.title3.bold())
                    Spacer()
                    Button { follow = true } label: { Label("Follow", systemImage: "plus") }
                        .font(.subheadline.weight(.semibold))
                        .buttonStyle(.glass)
                }
                .padding(.horizontal, Dx.gutter)
                if live.teams.isEmpty && live.sportsState == .ready {
                    Text("Follow your teams to see their next matches and where they're on.")
                        .font(.subheadline).foregroundStyle(Dx.muted).padding(.horizontal, Dx.gutter)
                }
                ScrollView(.horizontal) {
                    LazyHStack(spacing: 12) {
                        ForEach(live.teams) { TeamCard(schedule: $0) }
                    }
                    .padding(.horizontal, Dx.gutter)
                }
                .scrollIndicators(.hidden)
            }
            if live.sportsState == .loading && live.fixtures.isEmpty {
                ProgressView().frame(maxWidth: .infinity).padding(30)
            }
            let liveNow = live.fixtures.filter { $0.status == .live }
            if !liveNow.isEmpty { fixtureList("Live Now", liveNow) }
            ForEach(leagues, id: \.0) { name, list in fixtureList(name, list) }
            if live.sportsState == .ready && live.fixtures.isEmpty {
                Text("No fixtures today.").foregroundStyle(Dx.muted).padding(.horizontal, Dx.gutter)
            }
        }
        .task { await live.loadSports() }
        .sheet(isPresented: $follow) { FollowTeamSheet() }
    }

    /** Today's other fixtures by competition, those with somewhere to watch here first */
    private var leagues: [(String, [Fixture])] {
        let rest = live.fixtures.filter { $0.status != .live }
        var out: [(String, [Fixture])] = []
        for f in rest {
            let name = f.leagueName.isEmpty ? f.sport.capitalized : f.leagueName
            if let i = out.firstIndex(where: { $0.0 == name }) { out[i].1.append(f) } else { out.append((name, [f])) }
        }
        return out.sorted { ($0.1.contains { !$0.channels.isEmpty } ? 0 : 1) < ($1.1.contains { !$0.channels.isEmpty } ? 0 : 1) }
    }

    private func fixtureList(_ title: String, _ list: [Fixture]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.title3.bold())
            ForEach(list) { FixtureLine(fixture: $0, hideScores: live.hideScores) }
        }
        .padding(.horizontal, Dx.gutter)
    }
}

/** A match: the teams (badges, scores unless hidden), when or how far in, where it's on. Tap: watch it there */
private struct FixtureLine: View {
    var fixture: Fixture
    var hideScores: Bool

    var body: some View {
        Button {
            if let c = fixture.channels.first { LiveTV.shared.play(c.id, name: c.name) }
        } label: {
            VStack(alignment: .leading, spacing: 8) {
                if let home = fixture.home, let away = fixture.away {
                    side(home)
                    side(away)
                } else {
                    Text(fixture.name).font(.subheadline.weight(.semibold))
                }
                HStack(spacing: 8) {
                    if fixture.status == .live {
                        Text("LIVE").font(.caption2.weight(.heavy)).padding(.horizontal, 6).padding(.vertical, 2).background(.white, in: .capsule).foregroundStyle(.black)
                        if let clock = fixture.clock ?? fixture.detail { Text(clock).font(.caption).foregroundStyle(Dx.muted) }
                    } else if fixture.status == .final {
                        Text(fixture.detail ?? "Full time").font(.caption).foregroundStyle(Dx.muted)
                    } else {
                        Text(LiveTV.clock(fixture.start)).font(.caption.weight(.semibold))
                    }
                    if let w = fixture.whereText { Text(w).font(.caption).foregroundStyle(Dx.muted).lineLimit(1) }
                    Spacer(minLength: 0)
                    if !fixture.channels.isEmpty && fixture.status != .final { Image(systemName: "play.circle.fill").font(.title3) }
                }
            }
            .padding(12)
            .background(Color(white: 0.1), in: .rect(cornerRadius: 14))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }

    private func side(_ s: Fixture.Side) -> some View {
        HStack(spacing: 10) {
            Art(url: s.logo, contentMode: .fit).frame(width: 22, height: 22)
            Text(s.name).font(.subheadline.weight(s.winner ? .bold : .medium)).lineLimit(1)
            Spacer(minLength: 0)
            if !hideScores, fixture.status != .upcoming, let score = s.score { Text(score).font(.subheadline.weight(.bold).monospacedDigit()) }
        }
    }
}

/** A followed team: its badge, and its live or next match with where it's on */
private struct TeamCard: View {
    var schedule: TeamSchedule

    var body: some View {
        let match = schedule.live.first ?? schedule.upcoming.first
        Button {
            if let c = match?.channels.first { LiveTV.shared.play(c.id, name: c.name) }
        } label: {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 10) {
                    Art(url: schedule.logo, contentMode: .fit).frame(width: 36, height: 36)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(schedule.name).font(.headline).lineLimit(1)
                        Text(schedule.league).font(.caption).foregroundStyle(Dx.muted).lineLimit(1)
                    }
                }
                Spacer(minLength: 0)
                if let m = match {
                    Text(opponent(m)).font(.subheadline.weight(.semibold)).lineLimit(1)
                    Text(m.status == .live ? "Live now" : when(m.start)).font(.caption).foregroundStyle(m.status == .live ? .white : Dx.muted)
                    if let w = m.whereText { Text(w).font(.caption).foregroundStyle(Dx.muted).lineLimit(1) }
                } else {
                    Text("No matches coming up").font(.caption).foregroundStyle(Dx.muted)
                }
            }
            .padding(14)
            .frame(width: 230, height: 150, alignment: .topLeading)
            .background(Color(white: 0.1), in: .rect(cornerRadius: 16))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .contextMenu {
            Button(role: .destructive) { Task { await LiveTV.shared.toggleTeam(schedule.team) } } label: { Label("Stop Following", systemImage: "minus.circle") }
        }
    }

    private func opponent(_ m: Fixture) -> String {
        guard let h = m.home, let a = m.away else { return m.name }
        return h.name == schedule.name ? "v \(a.name)" : a.name == schedule.name ? "at \(h.name)" : "\(h.name) v \(a.name)"
    }

    private func when(_ d: Date) -> String {
        let cal = Calendar.current
        let day = cal.isDateInToday(d) ? "Today" : cal.isDateInTomorrow(d) ? "Tomorrow" : d.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated))
        return "\(day) · \(LiveTV.clock(d))"
    }
}

/** Find a team (football clubs, US sport) and follow it: synced, so the TV shows it too */
private struct FollowTeamSheet: View {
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
