import SwiftUI
import AurumCore
import AurumDesign
import AurumServices

/// What the Salon shows about drops at a given moment. Pure,
/// so tests can check it without the UI.
struct DropsSummary: Equatable {
    var active: Drop?
    var upcoming: [Drop]

    init(schedule: DropSchedule, date: Date, upcomingLimit: Int = 2) {
        active = schedule.active(at: date).first
        upcoming = Array(schedule.upcoming(after: date).prefix(upcomingLimit))
    }

    var isEmpty: Bool { active == nil && upcoming.isEmpty }

    /// "4 looks · 2 templates · 3 stickers", leaving out empty kinds.
    static func contents(of drop: Drop) -> String {
        var parts: [String] = []
        if !drop.lookIDs.isEmpty {
            parts.append(drop.lookIDs.count == 1 ? String(localized: "1 look") : String(localized: "\(drop.lookIDs.count) looks"))
        }
        if !drop.templateIDs.isEmpty {
            parts.append(drop.templateIDs.count == 1 ? String(localized: "1 template") : String(localized: "\(drop.templateIDs.count) templates"))
        }
        if !drop.stickerIDs.isEmpty {
            parts.append(drop.stickerIDs.count == 1 ? String(localized: "1 sticker") : String(localized: "\(drop.stickerIDs.count) stickers"))
        }
        return parts.joined(separator: " · ")
    }

    /// The last day a drop is available (its end is exclusive).
    static func lastDay(of drop: Drop) -> Date { drop.endsAt.addingTimeInterval(-1) }
}

/// The Salon's drops section: the drop running now and what's next.
struct DropsSection: View {
    @ObservedObject var app: AppModel

    var body: some View {
        let summary = DropsSummary(schedule: app.deps.drops.schedule, date: Date())
        if !summary.isEmpty {
            VStack(alignment: .leading, spacing: Spacing.s) {
                Text("Drops").aurumText(.headline)
                    .padding(.horizontal, Spacing.m)
                if let drop = summary.active {
                    activeCard(drop)
                }
                ForEach(Array(summary.upcoming.enumerated()), id: \.element.id) { index, drop in
                    upcomingRow(drop)
                        .aurumEntrance(index + 1, distance: 8)
                }
            }
        }
    }

    private func activeCard(_ drop: Drop) -> some View {
        let looks = drop.lookIDs.compactMap { app.catalog.look(id: $0) }
        let until = DropsSummary.lastDay(of: drop).formatted(.dateTime.day().month(.wide))
        return VStack(alignment: .leading, spacing: Spacing.s) {
            HStack(spacing: Spacing.xs) {
                Text("NOW SHOWING").aurumText(.label, color: AurumColor.accent)
                if drop.tier == .member { CrownBadge(size: 14) }
            }
            Text(Localized.dynamic(drop.title)).aurumText(.title)
            Text(String(localized: "Until \(until)") + " · " + DropsSummary.contents(of: drop))
                .aurumText(.caption, color: AurumColor.textSecondary)
            if !looks.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: Spacing.s) {
                        ForEach(looks) { look in
                            Button { app.startCreating(withLook: look.id) } label: {
                                SampleLookTile(gallery: app.gallery, sample: .umbrellas, look: look)
                            }
                            .buttonStyle(.pressable)
                            .accessibilityHint("Pick a photo to edit with this look")
                        }
                    }
                    .padding(.vertical, 3)
                }
            }
            if !drop.templateIDs.isEmpty {
                Button("See the templates") { app.openTemplates() }
                    .buttonStyle(TextActionButtonStyle())
            }
        }
        .padding(Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: Radius.card)
                .fill(LinearGradient(colors: [AurumColor.surfaceRaised, AurumColor.surface], startPoint: .topLeading, endPoint: .bottomTrailing))
                .overlay(alignment: .topTrailing) {
                    Circle()
                        .fill(RadialGradient(colors: [AurumColor.accent.opacity(0.14), .clear], center: .center, startRadius: 0, endRadius: 110))
                        .frame(width: 220, height: 220)
                        .offset(x: 70, y: -90)
                }
                .clipShape(RoundedRectangle(cornerRadius: Radius.card))
        )
        .overlay(RoundedRectangle(cornerRadius: Radius.card).stroke(AurumColor.goldHairline, lineWidth: 1))
        .shadow(color: .black.opacity(0.3), radius: 14, y: 8)
        .padding(.horizontal, Spacing.m)
    }

    private func upcomingRow(_ drop: Drop) -> some View {
        let starts = drop.startsAt.formatted(.dateTime.day().month(.wide))
        return HStack(spacing: Spacing.s) {
            VStack(alignment: .leading, spacing: 2) {
                Text(Localized.dynamic(drop.title)).aurumText(.editorial)
                Text(DropsSummary.contents(of: drop)).aurumText(.caption, color: AurumColor.textTertiary)
            }
            Spacer()
            Text(String(localized: "From \(starts)")).aurumText(.caption, color: AurumColor.textSecondary)
        }
        .padding(Spacing.s)
        .background(RoundedRectangle(cornerRadius: Radius.thumbnail).fill(AurumColor.surface.opacity(0.6)))
        .overlay(RoundedRectangle(cornerRadius: Radius.thumbnail).stroke(AurumColor.hairline, lineWidth: 0.5))
        .padding(.horizontal, Spacing.m)
        .accessibilityElement(children: .combine)
    }
}
