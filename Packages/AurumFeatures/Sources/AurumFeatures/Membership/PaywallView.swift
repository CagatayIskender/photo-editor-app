import SwiftUI
import AurumCore
import AurumDesign
import AurumServices

/// What the user was finishing when membership came up, so the page is about their photo.
struct PaywallSubject {
    /// The free way to finish, always on screen.
    struct FreeWay {
        var picture: CGImage?
        var lookName: String
        var onUse: () -> Void
    }

    /// Their photo as it would be saved with membership.
    var picture: CGImage?
    /// One sentence, already in the user's language.
    var headline: String
    var freeWay: FreeWay?
}

/// The membership paywall. Close is visible from the start, prices come from
/// the App Store, the trial is laid out day by day, and the lines above the
/// button say exactly what will be charged and when.
struct PaywallView: View {
    @StateObject private var model: PaywallViewModel
    @ObservedObject var app: AppModel
    let subject: PaywallSubject?
    let onClose: () -> Void
    @Environment(\.scenePhase) private var scenePhase

    init(app: AppModel, trigger: String, subject: PaywallSubject? = nil, onClose: @escaping () -> Void) {
        _model = StateObject(wrappedValue: PaywallViewModel(purchases: app.deps.purchases, analytics: app.deps.analytics, config: app.config, trigger: trigger, reminder: app.deps.reminder))
        self.app = app
        self.subject = subject
        self.onClose = onClose
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Spacer()
                IconButton(.close, label: String(localized: "Close"), action: onClose)
                    .accessibilityIdentifier("paywall.close")
            }
            .padding(.horizontal, Spacing.s)
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.m) {
                    header
                    if model.selectedPlan != nil {
                        TrialSteps(timeline: model.timeline, price: model.selectedPlan?.displayPrice ?? "", reminder: model.reminderPermission)
                            .id(model.selectedPlanID)
                            .transition(.aurumRise)
                    }
                    plans.aurumEntrance(3)
                    purchaseArea.aurumEntrance(4)
                }
                .padding(.horizontal, Spacing.l)
                .padding(.bottom, Spacing.l)
            }
            // Outside the scroll, so the way out without paying never has to be looked for.
            if let way = subject?.freeWay {
                freeWayCard(way)
                    .padding(.horizontal, Spacing.l)
                    .padding(.vertical, Spacing.xs)
            }
        }
        .formSheetWidth()
        .background(
            ZStack {
                AurumColor.background
                AmbientGlow(intensity: 0.7)
            }
            .ignoresSafeArea()
        )
        .preferredColorScheme(.dark)
        .task { await model.load() }
        .onChange(of: scenePhase) { phase in
            if phase == .active { Task { await model.refreshReminderPermission() } }
        }
        .onChange(of: model.state) { state in
            if state == .purchased {
                app.membershipDidChange()
                Haptics.success()
                onClose()
            }
        }
    }

    /// The user's own print beside the promise, or the plain headline and benefits when there is no photo.
    @ViewBuilder
    private var header: some View {
        if let subject, let picture = subject.picture {
            let size = PrintCard.size(of: picture, maxWidth: 124, maxHeight: 148)
            HStack(spacing: Spacing.m) {
                PrintCard(picture: picture)
                    .frame(width: size.width, height: size.height)
                    .aurumEntrance(0, distance: 22)
                VStack(alignment: .leading, spacing: Spacing.xs) {
                    Text(subject.headline).aurumText(.title).accessibilityAddTraits(.isHeader)
                    Text("All \(app.catalog.looks.count) looks, without the 2048 px limit or the mark.")
                        .aurumText(.caption, color: AurumColor.textSecondary)
                }
                .fixedSize(horizontal: false, vertical: true)
                .aurumEntrance(1)
            }
        } else {
            VStack(alignment: .leading, spacing: Spacing.m) {
                CrownBadge(size: 28)
                Text(subject?.headline ?? Localized.dynamic(model.config.paywallHeadline)).aurumText(.display)
                    .accessibilityAddTraits(.isHeader)
                    .aurumEntrance(1)
                benefits
            }
        }
    }

    /// Saving with the closest free look: as easy to find as the purchase.
    private func freeWayCard(_ way: PaywallSubject.FreeWay) -> some View {
        Button(action: way.onUse) {
            HStack(spacing: Spacing.s) {
                if let picture = way.picture {
                    Image(decorative: picture, scale: 1).resizable().scaledToFill()
                        .frame(width: 48, height: 60)
                        .clipShape(RoundedRectangle(cornerRadius: 3))
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text("Save with \(way.lookName)").aurumText(.headline)
                    Text("The closest free look").aurumText(.caption, color: AurumColor.textSecondary)
                }
                Spacer(minLength: 0)
                IconView(.back, size: 18).rotationEffect(.degrees(180)).foregroundColor(AurumColor.accent)
            }
            .padding(Spacing.s)
            .background(RoundedRectangle(cornerRadius: Radius.thumbnail).fill(AurumColor.surface))
        }
        .buttonStyle(.pressable)
        .disabled(model.state == .purchasing)
        .accessibilityIdentifier("paywall.free")
    }

    private var benefits: some View {
        let list = Array(model.config.paywallBenefits.enumerated())
        return VStack(alignment: .leading, spacing: Spacing.s) {
            ForEach(list, id: \.element) { index, benefit in
                HStack(alignment: .firstTextBaseline, spacing: Spacing.s) {
                    IconView(.check, size: 16).foregroundColor(AurumColor.accent)
                    Text(Localized.dynamic(benefit)).aurumText(.body)
                }
                .aurumEntrance(index + 2, distance: 8)
            }
        }
    }

    @ViewBuilder
    private var plans: some View {
        if model.state == .loading {
            HStack(spacing: Spacing.s) {
                SkeletonBlock(cornerRadius: Radius.thumbnail).frame(height: 92)
                SkeletonBlock(cornerRadius: Radius.thumbnail).frame(height: 92)
            }
            .transition(.opacity)
        } else {
            HStack(spacing: Spacing.s) {
                ForEach(model.plans) { plan in planCard(plan) }
            }
            .fixedSize(horizontal: false, vertical: true)
            .transition(.opacity)
        }
    }

    private func planCard(_ plan: MembershipPlan) -> some View {
        let isSelected = model.selectedPlanID == plan.id
        let isYearly = plan.period == .yearly
        let hasTrial = (plan.trialDays ?? 0) > 0
        return Button {
            guard !isSelected else { return }
            withAnimation(Motion.respectingReduceMotion(Motion.atelier)) { model.selectedPlanID = plan.id }
            Haptics.detent()
        } label: {
            VStack(alignment: .leading, spacing: 3) {
                Text(isYearly ? String(localized: "Yearly") : String(localized: "Weekly"))
                    .aurumText(.caption, color: isSelected ? AurumColor.accent : AurumColor.textSecondary)
                Text(isYearly ? String(localized: "\(plan.displayPrice) / year") : String(localized: "\(plan.displayPrice) / week"))
                    .aurumText(.headline)
                if isYearly, let perWeek = plan.pricePerWeek {
                    Text("\(perWeek) a week").aurumText(.caption, color: AurumColor.textTertiary)
                } else if !hasTrial {
                    Text("No free trial").aurumText(.caption, color: AurumColor.textTertiary)
                }
            }
            .multilineTextAlignment(.leading)
            .padding(14)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .background(RoundedRectangle(cornerRadius: Radius.thumbnail).fill(AurumColor.surface))
            .overlay(RoundedRectangle(cornerRadius: Radius.thumbnail).strokeBorder(isSelected ? AurumColor.accent : AurumColor.hairline, lineWidth: isSelected ? 1.5 : 0.5))
        }
        .buttonStyle(.pressable)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }

    /// What will be charged, when, how often and how to stop it, right above
    /// the button that agrees to it. The billed amount is the largest price on
    /// the page and the free days are said below it, smaller (App Review 3.1.2(c)).
    private func billedPrice(_ plan: MembershipPlan) -> some View {
        VStack(spacing: 2) {
            Text(verbatim: "\(app.deps.brand.membershipName), \((plan.period == .yearly ? String(localized: "Yearly") : String(localized: "Weekly")).lowercased(with: .current))")
                .aurumText(.caption, color: AurumColor.textSecondary)
            Text(model.billedPrice)
                .font(.custom(app.deps.brand.fonts.textSemibold, size: 30, relativeTo: .title))
                .foregroundColor(AurumColor.textPrimary)
                .accessibilityIdentifier("paywall.price")
            Text(model.firstPaymentLine).aurumText(.body)
            Text(model.renewalLine).aurumText(.caption, color: AurumColor.textSecondary)
        }
        .multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }

    private var purchaseArea: some View {
        VStack(spacing: Spacing.s) {
            if case .failed(let message) = model.state {
                Text(message).aurumText(.caption, color: AurumColor.textSecondary)
                    .transition(.aurumRise)
            }
            if model.state == .pending {
                Text("Your purchase is waiting for approval. We'll unlock membership as soon as it's approved.")
                    .aurumText(.caption, color: AurumColor.textSecondary)
                    .transition(.aurumRise)
            }
            if model.hasNothingToSell {
                Button("Try again") { Task { await model.load() } }
                    .buttonStyle(GoldButtonStyle())
                    .disabled(model.state == .purchasing)
                    .accessibilityIdentifier("paywall.retry")
            } else {
                if let plan = model.selectedPlan { billedPrice(plan) }
                Button {
                    Task { await model.purchase() }
                } label: {
                    if model.state == .purchasing { ProgressView().tint(AurumColor.onAccent) } else { Text("Join") }
                }
                .buttonStyle(GoldSheenButtonStyle())
                .disabled(model.selectedPlan == nil || model.state == .purchasing)
                .accessibilityIdentifier("paywall.purchase")
                .animation(Motion.respectingReduceMotion(Motion.velvet), value: model.state == .purchasing)
            }
            // With a free way to finish on screen, that card already says it.
            if model.selectedPlan != nil, subject?.freeWay == nil {
                Text("AURUM works without membership too: free looks, saved up to 2048 px with a small mark.")
                    .aurumText(.caption, color: AurumColor.textSecondary)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
            }
            HStack(spacing: Spacing.l) {
                Button("Restore") { Task { await model.restore() } }
                LegalLinks(links: app.deps.brand.links)
            }
            .buttonStyle(TextActionButtonStyle())
            .font(AurumTextStyle.caption.font)
            .foregroundColor(AurumColor.textSecondary)
        }
    }
}
