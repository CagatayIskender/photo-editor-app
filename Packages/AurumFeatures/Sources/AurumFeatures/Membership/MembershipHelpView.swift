import SwiftUI
import AurumCore
import AurumDesign
import AurumServices

/// Where someone sees their membership, cancels it, brings it back, and finds short answers.
struct MembershipHelpView: View {
    @ObservedObject var app: AppModel
    let onClose: () -> Void

    @Environment(\.openURL) private var openURL
    @State private var isPaywallPresented = false
    @State private var trial: TrialState = .unknown
    @State private var isRestoring = false
    @State private var restoreMessage: String?

    private static let subscriptions = URL(string: "https://apps.apple.com/account/subscriptions")!
    private var isMember: Bool { app.entitlement == .member }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Spacer()
                IconButton(.close, label: String(localized: "Close"), action: onClose)
            }
            .padding(.horizontal, Spacing.s)
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.l) {
                    Text("Membership and help").aurumText(.title).accessibilityAddTraits(.isHeader)
                    membership.aurumEntrance(0)
                    answers.aurumEntrance(1)
                    contact.aurumEntrance(2)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, Spacing.l)
                .padding(.bottom, Spacing.xl)
            }
        }
        .formSheetWidth()
        .background(AurumColor.background.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .task {
            // It may have been cancelled or bought somewhere else since the app was opened.
            await app.deps.purchases.refresh()
            trial = app.deps.purchases.trial
        }
        .sheet(isPresented: $isPaywallPresented) {
            PaywallView(app: app, trigger: "help") {
                isPaywallPresented = false
                trial = app.deps.purchases.trial
            }
        }
    }

    /// What the user has now, and everything that can be done about it.
    private var membership: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            VStack(alignment: .leading, spacing: Spacing.xxs) {
                HStack(spacing: Spacing.xs) {
                    if isMember { CrownBadge(size: 18) }
                    Text(isMember ? "You're a member" : "You're not a member").aurumText(.headline)
                }
                Text(statusLine).aurumText(.body, color: AurumColor.textSecondary)
            }
            .accessibilityElement(children: .combine)
            if !isMember {
                Button("See membership") { isPaywallPresented = true }
                    .buttonStyle(GoldButtonStyle())
            }
            // Also for someone the app does not know as a member: the store may know better.
            Button("Manage or cancel in the App Store") { openURL(Self.subscriptions) }
                .buttonStyle(GlassButtonStyle())
            Button { Task { await restore() } } label: {
                Text("Restore purchases").aurumText(.headline, color: AurumColor.accent)
                    .frame(maxWidth: .infinity, minHeight: Size.touch)
                    .opacity(isRestoring ? 0.4 : 1)
            }
            .buttonStyle(.pressable)
            .disabled(isRestoring)
            if let restoreMessage {
                Text(restoreMessage).aurumText(.body, color: AurumColor.textSecondary)
            }
        }
        .padding(Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: Radius.card).fill(AurumColor.surface))
    }

    private var statusLine: String {
        guard isMember else { return String(localized: "Editing is free. Membership opens every look and saves without the 2048 px limit or the mark.") }
        guard case .active(let endsAt, let renews) = trial else { return String(localized: "Every look and tool is open.") }
        let day = endsAt.formatted(.dateTime.day().month(.wide))
        return renews
            ? String(localized: "Your free trial ends on \(day). Membership starts then unless you cancel at least a day before.")
            : String(localized: "Your free trial ends on \(day). It is cancelled, so you won't be charged.")
    }

    private func restore() async {
        isRestoring = true
        restoreMessage = nil
        defer { isRestoring = false }
        do {
            try await app.deps.purchases.restore()
            app.membershipDidChange()
            trial = app.deps.purchases.trial
            restoreMessage = isMember ? String(localized: "Your membership is back.") : String(localized: "No membership was found for this Apple ID.")
        } catch {
            restoreMessage = String(localized: "Couldn't restore purchases. Please try again.")
        }
        if let restoreMessage { UIAccessibility.post(notification: .announcement, argument: restoreMessage) }
    }

    private var answers: some View {
        VStack(alignment: .leading, spacing: Spacing.m) {
            answer("How do I cancel?", "Open the App Store with the button above and cancel there. Membership stays open until the end of the paid period.")
            answer("I'm a member but the app doesn't know", "Sign in to the App Store with the Apple ID you bought it with, then tap “Restore purchases”.")
            answer("Where are my photos?", "Photos are edited on your phone; AURUM has no server. Finished ones are saved to your gallery.")
            answer("If I remove a print from the Vault, is the photo deleted?", "No. Saved photos and videos stay in your gallery. If removing a print will also delete its editable project, AURUM asks first. You can undo the removal for a short time.")
        }
    }

    private func answer(_ question: LocalizedStringKey, _ text: LocalizedStringKey) -> some View {
        VStack(alignment: .leading, spacing: Spacing.xxs) {
            Text(question).aurumText(.headline).accessibilityAddTraits(.isHeader)
            Text(text).aurumText(.body, color: AurumColor.textSecondary)
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    /// A way to write, the legal pages and the version. The first two show once `Brand/brand.json` has them.
    private var contact: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            if let support = app.deps.brand.links.supportURL {
                Button("Write to us") { openURL(support) }.buttonStyle(GlassButtonStyle())
            }
            HStack(spacing: Spacing.l) { LegalLinks(links: app.deps.brand.links) }
                .buttonStyle(TextActionButtonStyle())
            Text(verbatim: [app.deps.brand.appName, Self.version].compactMap { $0 }.joined(separator: " "))
                .aurumText(.caption, color: AurumColor.textTertiary)
        }
    }

    private static var version: String? { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String }
}

/// Terms and Privacy, as far as they exist.
struct LegalLinks: View {
    let links: Brand.Links

    var body: some View {
        if let terms = links.termsURL { Link("Terms", destination: terms) }
        if let privacy = links.privacyURL { Link("Privacy", destination: privacy) }
    }
}
