import SwiftUI

/**
 * The Calendar, as the TV's: a month of days, each marked with what comes out on it, and the chosen day's list underneath
 * (on a phone the list goes below the month rather than beside it). What comes out: new episodes of the Library's shows
 * (Cinemeta's episode dates) and the Library's films out on digital (the dvdsreleasedates.com months Discover reads).
 * "Everything" adds the popular shows' episodes and every film out on digital, for what isn't in the Library yet.
 * Last month to two months ahead.
 */
struct CalendarView: View {
    @Environment(Stremio.self) private var stremio
    @AppStorage("calendar.everything") private var everything = false
    /** The month shown: 0 this one, -1 last month, up to 2 ahead */
    @State private var shift = 0
    @State private var entries: [Entry]?
    @State private var chosen = Calendar.current.startOfDay(for: Date())

    struct Entry: Identifiable, Hashable {
        var day: Date
        var title: Title
        var line: String
        var mine: Bool
        var id: String { title.id + line + day.description }
    }

    private var calendar: Calendar {
        var c = Calendar.current
        c.firstWeekday = 2
        return c
    }
    private var today: Date { calendar.startOfDay(for: Date()) }
    private var month: Date {
        let first = calendar.date(from: calendar.dateComponents([.year, .month], from: today))!
        return calendar.date(byAdding: .month, value: shift, to: first)!
    }
    private var byDay: [Date: [Entry]] {
        Dictionary(grouping: entries ?? [], by: \.day).mapValues { $0.sorted { ($0.mine ? 0 : 1, $0.title.name) < ($1.mine ? 0 : 1, $1.title.name) } }
    }

    var body: some View {
        let days = byDay
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Picker("Show", selection: $everything) {
                    Text("My Library").tag(false)
                    Text("Everything").tag(true)
                }
                .pickerStyle(.segmented)
                header
                grid(days)
                dayList(days[chosen] ?? [])
            }
            .padding(.horizontal, Dx.gutter)
            .padding(.bottom, 30)
        }
        .screenBackground()
        .navigationTitle("Calendar")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { stremio.loadLibrary() }
        .task(id: "\(everything)-\(stremio.library.map(\.id).joined(separator: ","))") {
            entries = nil
            entries = await Self.gather(library: stremio.library, everything: everything)
        }
    }

    // MARK: - The month

    private var header: some View {
        HStack {
            Text(month.formatted(.dateTime.month(.wide).year())).font(.title2.bold())
            Spacer()
            Button { withAnimation(.snappy) { shift -= 1 } } label: { Image(systemName: "chevron.left").frame(width: 30, height: 30) }
                .buttonStyle(.glass).buttonBorderShape(.circle).disabled(shift <= -1)
                .accessibilityLabel("Last month")
            Button { withAnimation(.snappy) { shift += 1 } } label: { Image(systemName: "chevron.right").frame(width: 30, height: 30) }
                .buttonStyle(.glass).buttonBorderShape(.circle).disabled(shift >= 2)
                .accessibilityLabel("Next month")
        }
    }

    private func grid(_ days: [Date: [Entry]]) -> some View {
        let count = calendar.range(of: .day, in: .month, for: month)!.count
        let lead = (calendar.component(.weekday, from: month) - calendar.firstWeekday + 7) % 7
        let names = ["M", "T", "W", "T", "F", "S", "S"]
        return LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: 7), spacing: 4) {
            ForEach(0..<7, id: \.self) { i in
                Text(names[i]).font(.caption.weight(.semibold)).foregroundStyle(Dx.muted)
            }
            ForEach(0..<(lead + count), id: \.self) { i in
                if i < lead {
                    Color.clear.frame(height: 62)
                } else {
                    let day = calendar.date(byAdding: .day, value: i - lead, to: month)!
                    dayCell(day, number: i - lead + 1, items: days[day] ?? [])
                }
            }
        }
    }

    /** A day: its number (today's in a white circle), and the poster of what comes out then with how many more */
    private func dayCell(_ day: Date, number: Int, items: [Entry]) -> some View {
        let isToday = day == today
        let on = day == chosen
        return Button { withAnimation(.snappy) { chosen = day } } label: {
            VStack(spacing: 3) {
                Text("\(number)")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(isToday ? .black : day < today ? Dx.muted : .white)
                    .frame(width: 20, height: 20)
                    .background(isToday ? AnyShapeStyle(.white) : AnyShapeStyle(.clear), in: .circle)
                if let first = items.first {
                    Art(url: first.title.art)
                        .frame(width: 22, height: 33)
                        .clipShape(.rect(cornerRadius: 4))
                        .overlay(alignment: .topTrailing) {
                            if items.count > 1 {
                                Text("\(items.count)")
                                    .font(.system(size: 9, weight: .bold))
                                    .foregroundStyle(.black)
                                    .padding(.horizontal, 3)
                                    .background(.white, in: .capsule)
                                    .offset(x: 6, y: -4)
                            }
                        }
                } else {
                    Spacer().frame(height: 33)
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: 62)
            .background(.white.opacity(on ? 0.2 : items.isEmpty ? 0.03 : 0.07), in: .rect(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(.white.opacity(on ? 0.8 : 0), lineWidth: 1.5))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(day.formatted(.dateTime.weekday(.wide).day().month(.wide)) + (items.isEmpty ? "" : ", \(items.count) out"))
    }

    // MARK: - The chosen day

    private func dayList(_ items: [Entry]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(dayHeading(chosen)).font(.headline)
            if entries == nil {
                HStack(spacing: 8) { ProgressView(); Text("Looking up dates…").foregroundStyle(Dx.muted) }
            } else if items.isEmpty {
                Text("Nothing out on this day.").foregroundStyle(Dx.muted)
            }
            ForEach(items) { e in
                NavigationLink(value: Route.title(e.title.ref)) {
                    HStack(spacing: 12) {
                        Art(url: e.title.art).frame(width: 40, height: 60).clipShape(.rect(cornerRadius: 6))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(e.title.name).font(.subheadline.bold()).lineLimit(2)
                            Text(e.line + (e.mine ? " · In your Library" : "")).font(.caption).foregroundStyle(Dx.muted).lineLimit(1)
                        }
                        Spacer(minLength: 0)
                        Image(systemName: "chevron.right").font(.caption.weight(.bold)).foregroundStyle(Dx.muted)
                    }
                    .padding(8)
                    .background(.white.opacity(0.05), in: .rect(cornerRadius: 12))
                }
                .buttonStyle(.plain)
                .titleMenu(e.title)
            }
        }
    }

    /** "Today", "Tomorrow", "Yesterday", then "Thursday 13 November" */
    private func dayHeading(_ day: Date) -> String {
        let date = day.formatted(.dateTime.weekday(.wide).day().month(.wide))
        switch calendar.dateComponents([.day], from: today, to: day).day ?? 0 {
        case 0: return "Today · \(date)"
        case 1: return "Tomorrow · \(date)"
        case -1: return "Yesterday · \(date)"
        default: return date
        }
    }

    // MARK: - What comes out

    /** The episodes and the films, each with its day; [everything]: the popular shows and every film too */
    static func gather(library: [Title], everything: Bool) async -> [Entry] {
        var cal = Calendar.current
        cal.firstWeekday = 2
        let thisMonth = cal.date(from: cal.dateComponents([.year, .month], from: Date()))!
        let from = cal.date(byAdding: .month, value: -1, to: thisMonth)!
        let to = cal.date(byAdding: .month, value: 3, to: thisMonth)!
        let mine = Set(library.map(\.id))

        var shows = library.filter { $0.type == "series" && $0.id.hasPrefix("tt") }.map { ($0, true) }
        if everything {
            let popular = await DiscoverFeed.shared.popular("series").map(\.title).filter { $0.id.hasPrefix("tt") && !mine.contains($0.id) }.prefix(30)
            shows += popular.map { ($0, false) }
        }
        var seenShow = Set<String>()
        shows = shows.filter { seenShow.insert($0.0.id).inserted }

        var out: [Entry] = []
        await withTaskGroup(of: [Entry].self) { group in
            for (show, isMine) in shows {
                group.addTask {
                    guard let meta = await Extras.meta("series", show.id) else { return [] }
                    let iso = ISO8601DateFormatter()
                    iso.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
                    let plain = ISO8601DateFormatter()
                    let eps: [(s: Int, e: Int, day: Date)] = meta.objects("videos").compactMap { v in
                        let s = v.int("season")
                        guard s > 0, let text = v.text("released"), let when = iso.date(from: text) ?? plain.date(from: text), when >= from, when < to else { return nil }
                        return (s, v.int("episode"), cal.startOfDay(for: when))
                    }
                    // (a show's episodes on one day as one entry: "Season 2, Episodes 7–9")
                    return Dictionary(grouping: eps, by: \.day).map { day, list in
                        let sorted = list.sorted { ($0.s, $0.e) < ($1.s, $1.e) }
                        let first = sorted[0]
                        let seasons = Set(list.map(\.s))
                        let numbers = sorted.map(\.e)
                        let line: String
                        if list.count == 1 { line = "Season \(first.s), Episode \(first.e)" }
                        else if seasons.count == 1, numbers.last! - numbers.first! == numbers.count - 1 { line = "Season \(first.s), Episodes \(numbers.first!)–\(numbers.last!)" }
                        else if seasons.count == 1 { line = "Season \(first.s), \(list.count) episodes" }
                        else { line = "\(list.count) episodes" }
                        var t = show
                        t.type = "series"
                        return Entry(day: day, title: t, line: line, mine: isMine)
                    }
                }
            }
            for await list in group { out += list }
        }

        // films out on digital, last month to two ahead
        var seen = Set<String>()
        for shift in -1...2 {
            let m = cal.date(byAdding: .month, value: shift, to: thisMonth)!
            let parts = cal.dateComponents([.year, .month], from: m)
            for r in await DiscoverFeed.shared.digital(year: parts.year!, month: parts.month!) {
                let isMine = mine.contains(r.id)
                guard isMine || everything, seen.insert(r.id).inserted else { continue }
                out.append(Entry(day: cal.startOfDay(for: r.date), title: r.title, line: "Film · Out on digital", mine: isMine))
            }
        }
        return out
    }
}
