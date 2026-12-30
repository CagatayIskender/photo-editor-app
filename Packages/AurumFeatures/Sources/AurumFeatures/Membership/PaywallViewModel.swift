import SwiftUI
import AurumCore
import AurumServices

/// Drives the membership paywall. Rules that keep it honest:
/// - It is only shown when the user asks to export member items, or taps "Join".
/// - Prices come from the App Store, with the billed amount shown first.
/// - The trial is laid out day by day, and a reminder is promised only when
///   notifications allow it.
/// - The close button is visible from the first frame, and restore is always offered.
@MainActor
public final class PaywallViewModel: ObservableObject {
    public enum State: Equatable {
        case loading
        case ready
        case purchasing
        case purchased
        case pending
        case failed(String)
    }

    @Published public private(set) var plans: [MembershipPlan] = []
    @Published public var selectedPlanID: String?
    @Published public private(set) var state: State = .loading

    let purchases: PurchaseService
    let analytics: Analytics
    public let config: RemoteConfigValues
    let trigger: String
    let reminder: TrialReminding
    @Published public private(set) var reminderPermission: ReminderPermission = .canAsk

    public init(purchases: PurchaseService, analytics: Analytics, config: RemoteConfigValues, trigger: String, reminder: TrialReminding = SilentTrialReminder()) {
        self.reminder = reminder
        self.purchases = purchases
        self.analytics = analytics
        self.config = config
        self.trigger = trigger
    }

    /// Read again on return, in case notifications were switched on in Settings.
    public func refreshReminderPermission() async {
        reminderPermission = await reminder.permission()
    }

    /// The selected plan's trial day by day, from the length the App Store gives.
    public var timeline: TrialTimeline? {
        guard let days = selectedPlan?.trialDays, days > 0 else { return nil }
        return TrialTimeline(startsAt: Date(), days: days)
    }

    public func load() async {
        state = .loading
        await refreshReminderPermission()
        do {
            plans = try await purchases.plans()
            selectedPlanID = plans.first { $0.period.rawValue == config.highlightedPlan }?.id ?? plans.first?.id
            state = plans.isEmpty ? .failed(String(localized: "Membership isn't available right now.")) : .ready
        } catch {
            state = .failed(String(localized: "Couldn't reach the App Store. Check your connection and try again."))
        }
    }

    /// The store gave nothing to buy, so the page offers to ask it again.
    public var hasNothingToSell: Bool { plans.isEmpty && state != .loading }

    public var selectedPlan: MembershipPlan? {
        plans.first { $0.id == selectedPlanID }
    }

    /// The amount the store will charge: the clearest price on the page, as both stores ask.
    public var billedPrice: String {
        guard let plan = selectedPlan else { return "" }
        return plan.period == .yearly ? String(localized: "\(plan.displayPrice) / year") : String(localized: "\(plan.displayPrice) / week")
    }

    /// When the first payment is taken, said below the price and smaller.
    public var firstPaymentLine: String {
        guard let timeline else { return String(localized: "The first payment is today.") }
        let day = timeline.endsAt.formatted(.dateTime.day().month(.wide))
        return String(localized: "First \(timeline.days) days free. First payment on \(day).")
    }

    /// How often it renews and how to stop it.
    public var renewalLine: String {
        selectedPlan?.period == .yearly
            ? String(localized: "Renews every year. Cancel anytime in Settings.")
            : String(localized: "Renews every week. Cancel anytime in Settings.")
    }

    public func purchase() async {
        guard let id = selectedPlanID else { return }
        let hasReminder = timeline?.reminderAt != nil
        state = .purchasing
        do {
            switch try await purchases.purchase(planID: id) {
            case .purchased:
                // Asked only once a trial has started: that is when a reminder means something.
                if hasReminder, await reminder.permission() == .canAsk { _ = await reminder.requestPermission() }
                await reminder.sync(purchases.trial)
                state = .purchased
                analytics.track(.purchaseCompleted(planID: id))
            case .pending:
                state = .pending
            case .cancelled:
                state = .ready
            }
        } catch {
            state = .failed(String(localized: "The purchase didn't go through. You haven't been charged."))
        }
    }

    public func restore() async {
        state = .purchasing
        do {
            try await purchases.restore()
            state = purchases.entitlement == .member ? .purchased : .failed(String(localized: "No membership was found for this Apple ID."))
        } catch {
            state = .failed(String(localized: "Couldn't restore purchases. Please try again."))
        }
    }
}
