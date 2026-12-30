import SwiftUI
import UIKit
import AurumCore
import AurumDesign
import AurumServices

/// The trial, day by day. The gold line runs down from today and slows to a
/// stop; with Reduce Motion it is simply there.
struct TrialSteps: View {
    /// Nil for a plan without a trial.
    let timeline: TrialTimeline?
    /// What is charged when the trial ends, formatted by the store.
    let price: String
    let reminder: ReminderPermission
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var hasRun = false

    private struct Step {
        var title: String
        var date: Date?
        var text: String
        var offersSettings = false
    }

    private var steps: [Step] {
        guard let timeline else {
            return [Step(title: String(localized: "Today"), text: String(localized: "Membership starts and is charged right away. Cancel anytime; it stays open until the end of the paid period."))]
        }
        var steps = [Step(title: String(localized: "Today"), text: String(localized: "Everything opens. Nothing is charged."))]
        if let at = timeline.reminderAt, let day = timeline.reminderDay {
            let title = String(localized: "Day \(day)")
            switch reminder {
            case .granted:
                steps.append(Step(title: title, date: at, text: String(localized: "We remind you two days before it ends.")))
            case .canAsk:
                steps.append(Step(title: title, date: at, text: String(localized: "We remind you two days before it ends, if you allow notifications.")))
            case .refused:
                steps.append(Step(title: title, date: at, text: String(localized: "Notifications are off, so we can't remind you. Two days left to decide."), offersSettings: true))
            }
        }
        steps.append(Step(title: String(localized: "Day \(timeline.days)"), date: timeline.endsAt, text: String(localized: "Membership starts and \(price) is charged. Cancel at least a day before and you pay nothing.")))
        return steps
    }

    var body: some View {
        let steps = self.steps
        VStack(alignment: .leading, spacing: 0) {
            ForEach(steps.indices, id: \.self) { index in
                row(steps[index], index: index, isLast: index == steps.count - 1)
            }
        }
        .onAppear { hasRun = true }
    }

    private func animation(_ index: Int) -> Animation? {
        reduceMotion || !Motion.loopsEnabled ? nil : Motion.settle.delay(0.25 + Double(index) * 0.35)
    }

    private func row(_ step: Step, index: Int, isLast: Bool) -> some View {
        HStack(alignment: .top, spacing: Spacing.m) {
            VStack(spacing: 0) {
                Circle()
                    .strokeBorder(step.offersSettings ? AurumColor.textTertiary : AurumColor.accent, lineWidth: step.offersSettings ? 1.5 : 6)
                    .frame(width: 12, height: 12)
                    .padding(.vertical, 4)
                    .scaleEffect(hasRun ? 1 : 0.01)
                    .animation(animation(index), value: hasRun)
                if !isLast {
                    Rectangle()
                        .fill(AurumColor.accent.opacity(index == 0 ? 1 : 0.55))
                        .frame(width: 2)
                        .frame(maxHeight: .infinity)
                        .scaleEffect(x: 1, y: hasRun ? 1 : 0.001, anchor: .top)
                        .animation(animation(index), value: hasRun)
                }
            }
            .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                HStack(alignment: .firstTextBaseline) {
                    Text(step.title).aurumText(.headline)
                    Spacer()
                    if let date = step.date {
                        Text(date.formatted(.dateTime.day().month(.wide))).aurumText(.caption, color: AurumColor.textTertiary)
                    }
                }
                Text(step.text)
                    .aurumText(.body, color: AurumColor.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                if step.offersSettings {
                    Button("Turn on notifications") {
                        if let url = URL(string: UIApplication.openNotificationSettingsURLString) { UIApplication.shared.open(url) }
                    }
                    .buttonStyle(TextActionButtonStyle())
                }
            }
            .padding(.bottom, isLast ? 0 : Spacing.m)
            .accessibilityElement(children: step.offersSettings ? .contain : .combine)
        }
        .fixedSize(horizontal: false, vertical: true)
    }
}
