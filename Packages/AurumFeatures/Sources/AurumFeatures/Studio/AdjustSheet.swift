import SwiftUI
import AurumCore
import AurumDesign

/// One control at a time: pick it from the row of names, then turn the
/// dial. Changed controls are marked with a gold dot.
struct AdjustSheet: View {
    @ObservedObject var model: StudioViewModel
    @State private var control: AdjustmentControl = .exposure

    var body: some View {
        VStack(spacing: Spacing.xs) {
            ControlNames(
                items: AdjustmentSet.sliderControls.map { ControlNames.Item(id: $0, name: $0.localizedName, isChanged: model.adjustment($0) != 0) },
                selection: $control
            )
            FilmDial(
                control.localizedName,
                value: model.binding({ model.adjustment(control) }, { model.setAdjustment(control, $0) }),
                in: control.range,
                format: { Self.format($0, control: control) },
                onEditingChanged: model.sliderEditing
            )
            .id(control)
            Button("Reset all") { model.resetAdjustments() }
                .buttonStyle(TextActionButtonStyle())
                .disabled(model.document.adjustments.isNeutral)
        }
        .padding(.bottom, Spacing.s)
        .animation(Motion.respectingReduceMotion(Motion.atelier), value: model.document.adjustments.isNeutral)
    }

    /// Bipolar controls read −100…+100; others 0…100.
    static func format(_ value: Double, control: AdjustmentControl) -> String {
        let scaled = Int((value / max(abs(control.range.upperBound), 0.0001) * 100).rounded())
        return control.isBipolar && scaled > 0 ? "+\(scaled)" : "\(scaled)"
    }
}
