import SwiftUI
import UIKit
import AurumCore
import AurumDesign

/// An eraser for what shouldn't be in the photo, then face retouching, one
/// control at a time, like Adjust. "Natural" sets a subtle starting point in
/// one tap. Settings apply to every face. Face retouching is for members: it
/// can be tried freely, and membership is asked for only at export.
struct RetouchSheet: View {
    @ObservedObject var model: StudioViewModel
    @State private var control: RetouchControl = .smoothing

    private enum Choice: Hashable {
        case eraser
        case face(RetouchControl)
    }

    private var choice: Binding<Choice> {
        Binding {
            model.isEraserOut ? .eraser : .face(control)
        } set: { next in
            if case .face(let next) = next { control = next }
            model.isEraserOut = next == .eraser
        }
    }

    private var names: [ControlNames<Choice>.Item] {
        let eraser = ControlNames<Choice>.Item(id: .eraser, name: String(localized: "Erase"), isChanged: model.document.touch(.remove) != nil)
        return [eraser] + Self.groups.flatMap { group in
            group.controls.map { c in
                ControlNames<Choice>.Item(id: .face(c), name: Localized.dynamic(c.displayName), isChanged: model.hasFace == true && model.retouchValue(c) != 0, heading: c == group.controls.first ? group.title : nil, isEnabled: model.hasFace == true)
            }
        }
    }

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
            ControlNames(items: names, selection: choice)
            if model.hasFace == false {
                Text("No face was found in this photo, so skin retouching is off.")
                    .aurumText(.caption, color: AurumColor.textSecondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, Spacing.m)
            }
            if model.isEraserOut {
                eraser
            } else if model.hasFace == nil {
                Text("Looking at your photo…").aurumText(.caption, color: AurumColor.textSecondary).padding(.vertical, Spacing.l)
            } else {
                face
            }
        }
        .padding(.bottom, Spacing.s)
        .task { await model.analyse() }
        .onAppear(perform: pickUpEraser)
        .onChange(of: model.hasFace) { _ in pickUpEraser() }
    }

    /// Nothing to smooth without a face, so the eraser is what comes to hand.
    private func pickUpEraser() {
        guard model.hasFace == false else { return }
        model.isEraserOut = true
        UIAccessibility.post(notification: .announcement, argument: String(localized: "No face was found in this photo, so skin retouching is off."))
    }

    private var eraser: some View {
        VStack(spacing: Spacing.xs) {
            FilmDial(String(localized: "Eraser size"), value: $model.eraserSize, in: 0...1, onEditingChanged: { _ in })
            Text(model.didTouchFail
                ? String(localized: "That didn't work on this photo. Please try another.")
                : String(localized: "Brush over what should go. It disappears when you lift your finger."))
                .aurumText(.caption, color: AurumColor.textTertiary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, Spacing.m)
            Button("Bring back") { model.removeTouch(.remove) }
                .buttonStyle(TextActionButtonStyle())
                .disabled(model.document.touch(.remove) == nil)
        }
    }

    private var face: some View {
        VStack(spacing: Spacing.xs) {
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
    }

    /// Strengths read 0…100; reshape controls −100…+100.
    static func format(_ value: Double, control: RetouchControl) -> String {
        let scaled = Int((value * 100).rounded())
        return control.isReshape && scaled > 0 ? "+\(scaled)" : "\(scaled)"
    }
}
