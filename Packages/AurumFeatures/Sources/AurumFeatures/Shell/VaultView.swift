import SwiftUI
import AurumCore
import AurumDesign
import AurumServices

/// The user's own things: finished prints by month, edits still waiting, and
/// presets to reuse or share.
struct VaultView: View {
    @ObservedObject var app: AppModel
    @State private var isHelpPresented = false

    /// Someone who has printed nothing yet starts at the edits they left.
    private var section: VaultSection {
        app.vaultSection ?? (app.prints.isEmpty && !app.unfinished.isEmpty ? .drafts : .prints)
    }

    private func title(_ section: VaultSection) -> String {
        switch section {
        case .prints: return String(localized: "Prints")
        case .drafts: return String(localized: "Drafts")
        case .presets: return String(localized: "Presets")
        }
    }

    private let columns = [GridItem(.adaptive(minimum: 104), spacing: Spacing.s)]

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.m) {
            HStack {
                Text("Vault").aurumText(.title)
                    .aurumEntrance(0, distance: 8)
                Spacer()
                Button { isHelpPresented = true } label: {
                    Text("Membership and help").aurumText(.headline, color: AurumColor.textSecondary)
                        .multilineTextAlignment(.trailing)
                        .frame(minHeight: Size.touch)
                }
                .buttonStyle(.pressable)
                .accessibilityIdentifier("vault.help")
            }
            HStack(spacing: Spacing.xs) {
                ForEach(VaultSection.allCases, id: \.self) { s in
                    Chip(title(s), isSelected: section == s) {
                        withAnimation(Motion.respectingReduceMotion(Motion.velvet)) { app.vaultSection = s }
                    }
                }
            }
            .aurumEntrance(1, distance: 8)
            ScrollView {
                Group {
                    switch section {
                    case .prints: prints
                    case .drafts: drafts
                    case .presets: presets
                    }
                }
                .transition(.opacity)
                .id(section)
            }
        }
        .padding(.horizontal, Spacing.m)
        .padding(.top, Spacing.m)
        .background(
            ZStack {
                AurumColor.background
                AmbientGlow(intensity: 0.45)
            }
            .ignoresSafeArea()
        )
        .task { await app.refreshVault() }
        .sheet(isPresented: $isHelpPresented) {
            MembershipHelpView(app: app) { isHelpPresented = false }
        }
    }

    /// Every finished print, newest month first. A month that is over carries its nine-frame print.
    @ViewBuilder
    private var prints: some View {
        if app.prints.isEmpty {
            EmptyVaultMessage(icon: .vault, title: String(localized: "No prints yet"), message: String(localized: "Photos you save from AURUM are kept here, month by month."))
        } else {
            let months = Dictionary(grouping: app.prints) { MonthStamp(date: $0.record.createdAt, calendar: .current) }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 9)], alignment: .leading, spacing: 9) {
                ForEach(months.keys.sorted(by: >), id: \.self) { month in
                    let monthPrints = months[month] ?? []
                    Section {
                        ForEach(Array(monthPrints.enumerated()), id: \.element.id) { index, print in
                            PrintTile(app: app, print: print).aurumEntrance(min(index, 8), distance: 10)
                        }
                    } header: {
                        monthHeader(month, prints: monthPrints)
                    }
                }
            }
            .padding(.bottom, Spacing.xl)
            .animation(Motion.respectingReduceMotion(Motion.velvet), value: app.prints.map(\.id))
        }
    }

    private func monthHeader(_ month: MonthStamp, prints: [PrintSummary]) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: month.name).aurumText(.title)
                Text(verbatim: printCount(prints.count)).aurumText(.caption, color: AurumColor.textSecondary)
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)
            Spacer()
            if MonthlySheet.isReady(month, today: DayStamp(date: Date(), calendar: .current)),
               prints.contains(where: { $0.record.kind != PrintRecord.video }) {
                Button { app.showMonth(month) } label: {
                    Text("Month's print").aurumText(.headline, color: AurumColor.accent).frame(minHeight: Size.touch)
                }
                .buttonStyle(.pressable)
            }
        }
        .padding(.top, Spacing.xs)
    }

    /// Edits the user left before printing them.
    @ViewBuilder
    private var drafts: some View {
        let work = app.unfinished
        if work.isEmpty {
            EmptyVaultMessage(icon: .vault, title: String(localized: "No drafts yet"), message: String(localized: "Edits you leave unfinished are kept here."))
        } else {
            LazyVGrid(columns: columns, alignment: .leading, spacing: Spacing.m) {
                ForEach(Array(work.enumerated()), id: \.element.id) { index, draft in
                    Button { app.open(draft) } label: { DraftTile(work: draft) }
                        .buttonStyle(.pressable)
                        .contextMenu {
                            Button(role: .destructive) { delete(draft) } label: { Label("Delete draft", systemImage: "trash") }
                        }
                        .accessibilityAction(named: "Delete draft") { delete(draft) }
                        .overlay(alignment: .topTrailing) {
                            // A dark disc keeps the bin readable on a bright photo.
                            BinButton(label: "Delete draft", onDisc: true) { delete(draft) }
                        }
                        .aurumEntrance(min(index, 8), distance: 10)
                }
            }
            .padding(.bottom, Spacing.xl)
            .animation(Motion.respectingReduceMotion(Motion.velvet), value: work.map(\.id))
        }
    }

    private func delete(_ draft: UnfinishedWork) {
        // Stays here when this was the last one, so "Undo" brings it back in sight.
        app.vaultSection = .drafts
        app.removeDraft(id: draft.id)
    }

    @ViewBuilder
    private var presets: some View {
        if app.presets.isEmpty {
            EmptyVaultMessage(icon: .sparkle, title: String(localized: "No presets yet"), message: String(localized: "Save an edit as a preset in the Studio to reuse it on any photo."))
        } else {
            VStack(spacing: 0) {
                ForEach(Array(app.presets.enumerated()), id: \.element.id) { index, preset in
                    PresetRow(preset: preset, app: app)
                        .aurumEntrance(min(index, 8), distance: 8)
                    Divider().overlay(AurumColor.hairline)
                }
            }
            .animation(Motion.respectingReduceMotion(Motion.velvet), value: app.presets.map(\.id))
        }
    }
}

struct PresetRow: View {
    let preset: Preset
    @ObservedObject var app: AppModel

    private var shareURL: URL? {
        try? PresetLinkCodec(scheme: app.deps.brand.urlScheme).link(for: preset)
    }

    private var lookNames: String {
        let names = preset.operations.compactMap { op -> String? in
            if case .look(let l) = op.kind { return app.catalog.look(id: l.lookID)?.name }
            return nil
        }
        return names.isEmpty ? String(localized: "Adjustments only") : names.joined(separator: " + ")
    }

    var body: some View {
        HStack(spacing: Spacing.s) {
            VStack(alignment: .leading, spacing: 2) {
                Text(preset.name).aurumText(.headline)
                Text(lookNames).aurumText(.caption, color: AurumColor.textTertiary)
            }
            Spacer()
            if let shareURL {
                ShareLink(item: shareURL, subject: Text(preset.name), message: Text("A preset made in AURUM")) {
                    IconView(.share, size: 20).foregroundColor(AurumColor.textSecondary).frame(width: Size.touch, height: Size.touch)
                }
                .accessibilityLabel("Share \(preset.name)")
            }
            Button("Use") { app.usePreset(preset) }
                .buttonStyle(GoldButtonStyle(compact: true))
                .accessibilityLabel("Use \(preset.name) on a photo")
            BinButton(label: "Delete preset") { app.removePreset(id: preset.id) }
        }
        .padding(.vertical, Spacing.s)
    }
}

/// Deletes at once; the line with "Undo" is the way back.
struct BinButton: View {
    let label: LocalizedStringKey
    var onDisc = false
    let action: () -> Void

    var body: some View {
        Button {
            Haptics.detent()
            action()
        } label: {
            Image(systemName: "trash").font(.system(size: onDisc ? 14 : 17, weight: .light))
                .foregroundColor(AurumColor.textPrimary)
                .frame(width: 30, height: 30)
                .background(Circle().fill(AurumColor.background.opacity(onDisc ? 0.6 : 0)))
                .frame(width: Size.touch, height: Size.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .accessibilityLabel(label)
    }
}

struct EmptyVaultMessage: View {
    var icon: AurumIcon = .vault
    let title: String
    let message: String

    var body: some View {
        VStack(spacing: Spacing.xs) {
            emblem
                .padding(.bottom, Spacing.s)
                .aurumEntrance(0)
            Text(title).aurumText(.editorial)
                .aurumEntrance(1, distance: 8)
            Text(message).aurumText(.body, color: AurumColor.textTertiary).multilineTextAlignment(.center)
                .aurumEntrance(2, distance: 8)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, Spacing.xxl)
    }

    /// An icon in two quiet rings, drawn from shapes.
    private var emblem: some View {
        ZStack {
            Circle().stroke(AurumColor.hairline, lineWidth: 1).frame(width: 104, height: 104)
            Circle().stroke(AurumColor.goldHairline, lineWidth: 1).frame(width: 76, height: 76)
            Circle().fill(AurumColor.accent.opacity(0.07)).frame(width: 76, height: 76)
            IconView(icon, size: 30).foregroundColor(AurumColor.accent)
        }
        .frame(width: 104, height: 104)
        .accessibilityHidden(true)
    }
}
