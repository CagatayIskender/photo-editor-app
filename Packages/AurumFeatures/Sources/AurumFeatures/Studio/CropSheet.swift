import SwiftUI
import AurumCore
import AurumDesign

/// Aspect presets, straighten, rotate and flip, beside the frame on `CropStage`.
struct CropSheet: View {
    @ObservedObject var model: StudioViewModel

    var body: some View {
        VStack(spacing: Spacing.s) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: Spacing.xs) {
                    ForEach(AspectPreset.allCases, id: \.self) { aspect in
                        Chip(Localized.dynamic(aspect.label), isSelected: model.document.crop.aspect == aspect) {
                            model.setAspect(aspect)
                            Haptics.detent()
                        }
                    }
                }
                .padding(.horizontal, Spacing.m)
            }

            AurumSlider(
                value: model.binding({ model.document.crop.straightenDegrees }, { model.setStraighten($0) }),
                in: -45...45,
                detentStep: 5,
                label: String(localized: "Straighten"),
                onEditingChanged: { editing in
                    model.isStraightening = editing
                    model.sliderEditing(editing)
                }
            )
            .padding(.horizontal, Spacing.m)

            HStack(spacing: Spacing.l) {
                IconButton(.rotate, label: String(localized: "Rotate 90 degrees")) { model.rotateQuarterTurn() }
                IconButton(.flip, label: String(localized: "Flip horizontally")) { model.flipHorizontal() }
                Spacer()
                Button("Reset") { model.resetCrop() }
                    .buttonStyle(TextActionButtonStyle())
                    .disabled(model.document.crop.isIdentity)
            }
            .padding(.horizontal, Spacing.m)
        }
        .padding(.bottom, Spacing.s)
        .animation(Motion.respectingReduceMotion(Motion.atelier), value: model.document.crop.aspect)
    }
}
