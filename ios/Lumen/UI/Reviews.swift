import SwiftUI

/** Scores and reviews: MDBList, Wikidata, TMDB (with keys set in Lumen settings) */
struct ReviewsView: View {
    var title: Title
    var reviews: Reviews?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                if let r = reviews {
                    if !r.scores.isEmpty {
                        Section("Scores") {
                            ForEach(r.scores) { s in
                                HStack {
                                    VStack(alignment: .leading) {
                                        Text(s.name).font(.headline)
                                        if !s.note.isEmpty { Text(s.note).font(.footnote).foregroundStyle(Dx.muted) }
                                    }
                                    Spacer()
                                    Text(s.value).font(.title3.bold())
                                }
                            }
                        }
                    }
                    if !r.critics.isEmpty {
                        Section("Critics") { ForEach(r.critics, id: \.self) { Text($0).font(.subheadline) } }
                    }
                    Section(r.audienceTotal > 0 ? "Audience · \(r.audienceTotal)" : "Audience") {
                        if r.audience.isEmpty {
                            Text(r.audienceProblem ?? "No audience reviews for this one.").foregroundStyle(Dx.muted)
                        }
                        ForEach(r.audience) { review in
                            VStack(alignment: .leading, spacing: 6) {
                                HStack {
                                    Text(review.author).font(.headline)
                                    if let rating = review.rating { Label(String(format: "%.0f", rating), systemImage: "star.fill").font(.footnote).foregroundStyle(.yellow) }
                                    Spacer()
                                    Text(review.date).font(.caption).foregroundStyle(Dx.muted)
                                }
                                Text(review.text).font(.subheadline).lineLimit(12)
                            }
                            .padding(.vertical, 4)
                        }
                    }
                    if let p = r.problem { Section { Text(p).font(.footnote).foregroundStyle(Dx.muted) } }
                } else {
                    ProgressView()
                }
            }
            .navigationTitle(title.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done", systemImage: "checkmark") { dismiss() } } }
        }
    }
}
