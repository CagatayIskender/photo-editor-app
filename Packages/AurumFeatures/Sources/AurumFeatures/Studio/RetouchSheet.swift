import SwiftUI
import AurumCore
import AurumDesign

/// Face retouching, one control at a time, like Adjust. "Natural" sets a
/// subtle starting point in one tap. Settings apply to every face. Retouch
/// is for members: it can be tried freely, and membership is asked for
/// only at export.
struct RetouchSheet: View {
    @ObservedObject var model: StudioViewModel
    @State private var control: RetouchControl = .smoothing

    struct RetouchGroup: Identifiable {
        let id: String
        let title: String
        let controls: [RetouchControl]
    }

    static var groups: [RetouchGroup] {
        [
            RetouchGroup(id: "skin", title: String(localized: "Skin"), controls: [.smoothing, .blemishRemoval, .underEye]),
            RetouchGroup(id: "features", title: String(localized: "Features"), controls: [.teethWhitening, .eyeBrightening]),
            RetouchGroup(id: "shape", title: String(localized: "Shape"), controls: [.jaw, .cheeks, .nose, .eyes, .lips, .forehead])
        ]
    }

    var body: some View {
        VStack(spacing: Spacing.xs) {
            ControlNames(
                items: Self.groups.flatMap { group in
                    group.controls.map { c in
                        ControlNames.Item(id: c, name: Localized.dynamic(c.displayName), isChanged: model.retouchValue(c) != 0, heading: c == group.controls.first ? group.title : nil)
                    }
                },
                selection: $control
            )
            FilmDial(
                Localized.dynamic(control.displayName),
                value: model.binding({ model.retouchValue(control) }, { model.setRetouch(control, $0) }),
                in: control.range,
                format: { Self.format($0, control: control) },
                onEditingChanged: model.sliderEditing
            )
            .id(control)
            HStack(spacing: Spacing.m) {
                Button("Natural") {
                    model.applyNaturalRetouch()
                    Haptics.apply()
                }
                .buttonStyle(TextActionButtonStyle())
                .accessibilityHint("Applies a light, natural retouch")
                Button("Reset") { model.resetRetouch() }
                    .buttonStyle(TextActionButtonStyle())
                    .disabled(model.retouch.isNeutral)
            }

            HStack(spacing: Spacing.xxs) {
                CrownBadge(size: 14)
                Text("Retouch is for members. Try it freely; you'll be asked only when you export.")
                    .aurumText(.caption, color: AurumColor.textTertiary)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, Spacing.m)
            .accessibilityElement(children: .combine)
        }
        .padding(.bottom, Spacing.s)
    }

    /// Strengths read 0…100; reshape controls −100…+100.
    static func format(_ value: Double, control: RetouchControl) -> String {
        let scaled = Int((value * 100).rounded())
        return control.isReshape && scaled > 0 ? "+\(scaled)" : "\(scaled)"
    }
}
