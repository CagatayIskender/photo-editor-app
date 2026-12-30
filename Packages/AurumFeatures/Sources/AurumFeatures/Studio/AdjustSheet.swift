import SwiftUI
import AurumCore
import AurumDesign

/// Where the person is in Adjust.
struct FineColour {
    enum ToneTab: String, CaseIterable {
        case pairs = "Pairs", shadows = "Shadows", highlights = "Highlights", balance = "Balance"
    }

    /// Where the photo was touched for its colour, and what was found there; nil for hardly any colour.
    struct Pick {
        let id = UUID()
        let point: NormalizedPoint
        let band: HSLAdjustments.Band?
    }

    var group = AdjustmentGroup.light
    /// The control on the dial, for each group.
    var controls: [AdjustmentGroup: AdjustmentControl] = [:]
    /// The fine control that is open.
    var tool: ColourTool?

    var band = HSLAdjustments.Band.orange
    var property = MixProperty.saturation
    var channel = CurveChannel.all
    var zone = CurveHandles.Zone.midtones
    var tone = ToneTab.pairs
    private(set) var pick: Pick?

    var control: AdjustmentControl { controls[group] ?? group.controls[0] }

    mutating func picked(_ point: NormalizedPoint, _ found: HSLAdjustments.Band?) {
        pick = Pick(point: point, band: found)
        if let found { band = found }
    }
}

extension ColourTool {
    var icon: AurumIcon {
        switch self {
        case .mix: return .mix
        case .curve: return .curve
        case .splitTone: return .splitTone
        }
    }
}

extension CurveShape {
    var icon: AurumIcon {
        switch self {
        case .soft: return .curve
        case .deep: return .curveDeep
        case .faded: return .curveFaded
        case .lifted: return .curveLifted
        }
    }
}

extension Color {
    /// A colour as `ColorCube` gives it.
    init(cube c: (Double, Double, Double)) { self.init(.sRGB, red: c.0, green: c.1, blue: c.2, opacity: 1) }
}

/// The plain controls in four groups, one on the dial at a time, and the
/// doors to the fine ones: curve, colour mix and split tone. Each of those
/// takes the same room, so the photo never changes size.
struct AdjustSheet: View {
    @ObservedObject var model: StudioViewModel

    var body: some View {
        Group {
            switch model.fine.tool {
            case nil: PlainControls(model: model)
            case .mix?: MixControls(model: model)
            case .curve?: CurveControls(model: model)
            case .splitTone?: ToneControls(model: model)
            }
        }
        .transition(.opacity)
        .padding(.bottom, Spacing.s)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: model.fine.tool)
    }

    /// Bipolar controls read −100…+100; others 0…100.
    static func format(_ value: Double, control: AdjustmentControl) -> String {
        let scaled = Int((value / max(abs(control.range.upperBound), 0.0001) * 100).rounded())
        return control.isBipolar && scaled > 0 ? "+\(scaled)" : "\(scaled)"
    }

    static func signed(_ value: Double) -> String {
        let scaled = Int((value * 100).rounded())
        return scaled > 0 ? "+\(scaled)" : "\(scaled)"
    }
}

private struct PlainControls: View {
    /// What a tap in the row of names reaches.
    private enum Entry: Hashable {
        case tool(ColourTool), control(AdjustmentControl)
    }

    @ObservedObject var model: StudioViewModel

    var body: some View {
        let group = model.fine.group
        let control = model.fine.control
        let adjustments = model.document.adjustments
        VStack(spacing: Spacing.xxs) {
            HStack(spacing: 0) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 0) {
                        ForEach(AdjustmentGroup.allCases, id: \.self) { g in
                            GroupName(
                                name: Localized.dynamic(g.displayName), isSelected: g == group,
                                isChanged: g.controls.contains { model.adjustment($0) != 0 } || g.tools.contains { $0.isChanged(in: adjustments) }
                            ) { model.fine.group = g }
                        }
                    }
                    .padding(.leading, Spacing.xs)
                }
                Button("Reset all") { model.resetAdjustments() }
                    .buttonStyle(TextActionButtonStyle())
                    .disabled(adjustments.isNeutral)
                    .padding(.trailing, Spacing.s)
            }
            ControlNames(
                items: group.tools.map { ControlNames.Item(id: Entry.tool($0), name: Localized.dynamic($0.displayName), isChanged: $0.isChanged(in: adjustments), icon: $0.icon) }
                    + group.controls.map { ControlNames.Item(id: Entry.control($0), name: $0.localizedName, isChanged: model.adjustment($0) != 0) },
                selection: Binding(
                    get: { .control(control) },
                    set: { entry in
                        switch entry {
                        case .tool(let tool): model.fine.tool = tool
                        case .control(let next): model.fine.controls[group] = next
                        }
                    }
                )
            )
            .id(group)
            FilmDial(
                control.localizedName,
                value: model.binding({ model.adjustment(control) }, { model.setAdjustment(control, $0) }),
                in: control.range,
                format: { AdjustSheet.format($0, control: control) },
                onEditingChanged: model.sliderEditing
            )
            .id(control)
        }
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: group)
    }
}

/// A group of controls: the open one in ivory over a gold line.
private struct GroupName: View {
    let name: String
    let isSelected: Bool
    let isChanged: Bool
    let action: () -> Void

    var body: some View {
        Button {
            guard !isSelected else { return }
            action()
            Haptics.detent()
        } label: {
            Text(name)
                .aurumText(.headline, color: isSelected ? AurumColor.textPrimary : AurumColor.textTertiary)
                .lineLimit(1)
                .padding(.horizontal, 10)
                .frame(minHeight: Size.touch)
                .overlay(alignment: .top) { if isChanged { ChangedDot() } }
                .overlay(alignment: .bottom) {
                    Rectangle().fill(AurumColor.accent).frame(height: 1)
                        .scaleEffect(x: isSelected ? 1 : 0, y: 1)
                        .padding(.horizontal, 10).padding(.bottom, 8)
                }
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .accessibilityValue(isChanged ? String(localized: "Changed") : "")
    }
}

private struct ChangedDot: View {
    var body: some View {
        Circle().fill(AurumColor.accent).frame(width: 4, height: 4).padding(.top, 5).accessibilityHidden(true)
    }
}

/// The way back, the parts of the open control, and its own reset.
private struct ToolHeader<ID: Hashable>: View {
    @ObservedObject var model: StudioViewModel
    let tool: ColourTool
    let items: [ControlNames<ID>.Item]
    @Binding var selection: ID

    var body: some View {
        HStack(spacing: 0) {
            IconButton(.back, label: String(localized: "Back to Adjust")) { model.closeColourTool() }
                .keyboardShortcut(.cancelAction)
            ControlNames(items: items, selection: $selection)
            Button("Reset") { model.reset(tool) }
                .buttonStyle(TextActionButtonStyle())
                .disabled(!tool.isChanged(in: model.document.adjustments))
                .padding(.trailing, Spacing.s)
        }
        .padding(.leading, Spacing.xxs)
    }
}

/// The height of the row between a fine control's header and its dial.
private let rowHeight: CGFloat = 44

// MARK: - Colour mix

private struct MixControls: View {
    @ObservedObject var model: StudioViewModel

    var body: some View {
        let hsl = model.document.adjustments.hsl
        let band = model.fine.band
        let property = model.fine.property
        let shift = hsl[band]
        VStack(spacing: Spacing.xxs) {
            ToolHeader(
                model: model, tool: .mix,
                items: MixProperty.allCases.map { .init(id: $0, name: Localized.dynamic($0.displayName), isChanged: $0.value(in: shift) != 0) },
                selection: $model.fine.property
            )
            HStack(spacing: 0) {
                ForEach(HSLAdjustments.Band.allCases, id: \.self) { b in
                    let isChanged = hsl.shifts[b.rawValue] != nil
                    DiscButton(
                        name: Localized.dynamic(b.displayName),
                        // As it is now, and beside it as it was.
                        main: Color(cube: ColorCube.sample(of: b, hsl)), other: isChanged ? Color(cube: ColorCube.sample(of: b)) : nil,
                        size: 22, isSelected: b == band, isChanged: isChanged
                    ) { model.fine.band = b }
                }
            }
            .padding(.horizontal, Spacing.xxs)
            FilmDial(
                Localized.dynamic(band.displayName),
                value: model.binding(
                    { property.value(in: model.document.adjustments.hsl[band]) },
                    { value in model.edit { $0.adjustments.hsl[band] = property.setting(value, in: $0.adjustments.hsl[band]) } }
                ),
                in: -1...1, format: AdjustSheet.signed, onEditingChanged: model.sliderEditing
            )
            .id("\(band.rawValue).\(property.rawValue)")
        }
    }
}

/// A disc to choose, half of it in `other` when there is one.
private struct DiscButton: View {
    let name: String
    let main: Color
    let other: Color?
    let size: CGFloat
    let isSelected: Bool
    var isChanged = false
    let action: () -> Void

    var body: some View {
        Button {
            action()
            Haptics.detent()
        } label: {
            ZStack {
                Circle().fill(main)
                if let other { HalfDisc().fill(other) }
            }
            .frame(width: size, height: size)
            .overlay {
                Circle().stroke(AurumColor.accent, lineWidth: 1.5)
                    .frame(width: size + 8, height: size + 8)
                    .scaleEffect(isSelected ? 1 : 0.8)
                    .opacity(isSelected ? 1 : 0)
            }
            .frame(maxWidth: .infinity, minHeight: rowHeight)
            .overlay(alignment: .top) { if isChanged { Circle().fill(AurumColor.accent).frame(width: 4, height: 4) } }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: isSelected)
        .accessibilityLabel(name)
        .accessibilityValue(isChanged ? String(localized: "Changed") : "")
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

/// The lower left half of a disc.
private struct HalfDisc: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.addArc(center: CGPoint(x: rect.midX, y: rect.midY), radius: rect.width / 2, startAngle: .degrees(45), endAngle: .degrees(225), clockwise: false)
        path.closeSubpath()
        return path
    }
}

// MARK: - Curve

private struct CurveControls: View {
    @ObservedObject var model: StudioViewModel

    var body: some View {
        let curves = model.document.adjustments.curves
        let channel = model.fine.channel
        let zone = model.fine.zone
        let handles = CurveHandles(saved: curves[channel])
        VStack(spacing: Spacing.xxs) {
            ToolHeader(
                model: model, tool: .curve,
                items: CurveChannel.allCases.map { .init(id: $0, name: Localized.dynamic($0.displayName), isChanged: !curves[$0].isEmpty) },
                selection: $model.fine.channel
            )
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: Spacing.xs) {
                    ForEach(CurveShape.allCases, id: \.self) { shape in
                        Chip(Localized.dynamic(shape.displayName), isSelected: curves.master == shape.points, leadingIcon: shape.icon) { model.setCurve(shape) }
                    }
                }
                .padding(.horizontal, Spacing.m)
            }
            .frame(minHeight: rowHeight)
            FilmDial(
                Localized.dynamic(zone.displayName),
                value: model.binding(
                    { CurveHandles(saved: model.document.adjustments.curves[channel]).amount(zone) },
                    { model.setCurve(zone, to: $0) }
                ),
                in: handles.range(zone), format: AdjustSheet.signed, onEditingChanged: model.curveEditing
            )
            .id("\(channel.rawValue).\(zone.rawValue)")
        }
    }
}

// MARK: - Split tone

private struct ToneControls: View {
    @ObservedObject var model: StudioViewModel

    var body: some View {
        let toning = model.document.adjustments.splitToning
        let tab = model.fine.tone
        VStack(spacing: Spacing.xxs) {
            ToolHeader(
                model: model, tool: .splitTone,
                items: FineColour.ToneTab.allCases.map { .init(id: $0, name: Localized.dynamic($0.rawValue), isChanged: isChanged($0, toning)) },
                selection: $model.fine.tone
            )
            Group {
                switch tab {
                case .pairs:
                    HStack(spacing: 0) {
                        ForEach(TonePair.allCases, id: \.self) { pair in
                            DiscButton(
                                name: Localized.dynamic(pair.displayName),
                                main: Color(cube: ColorCube.swatch(hue: pair.toning.highlightHue, saturation: 0.62, lightness: 0.7)),
                                other: Color(cube: ColorCube.swatch(hue: pair.toning.shadowHue, saturation: 0.5, lightness: 0.32)),
                                size: 30, isSelected: pair.isIn(toning)
                            ) { model.setTones(pair) }
                        }
                    }
                    .padding(.horizontal, Spacing.s)
                case .shadows:
                    HueStrip(label: String(localized: "Shadow colour"), hue: toning.shadowHue, isOn: toning.shadowSaturation > 0,
                             onChange: { set($0) { $0.withShadowHue($1) } }, onEditingChanged: model.sliderEditing)
                case .highlights:
                    HueStrip(label: String(localized: "Highlight colour"), hue: toning.highlightHue, isOn: toning.highlightSaturation > 0,
                             onChange: { set($0) { $0.withHighlightHue($1) } }, onEditingChanged: model.sliderEditing)
                case .balance:
                    BalanceBar(toning: toning)
                }
            }
            .frame(height: rowHeight)
            FilmDial(
                tab == .balance ? Localized.dynamic(tab.rawValue) : String(localized: "Strength"),
                value: model.binding({ value(tab) }, { setValue(tab, $0) }),
                in: tab == .balance ? -1...1 : 0...1,
                format: tab == .balance ? AdjustSheet.signed : { "\(Int(($0 * 100).rounded()))" },
                onEditingChanged: model.sliderEditing
            )
            .id(tab)
        }
    }

    private func isChanged(_ tab: FineColour.ToneTab, _ t: SplitToning) -> Bool {
        switch tab {
        case .pairs: return false
        case .shadows: return t.shadowSaturation > 0
        case .highlights: return t.highlightSaturation > 0
        case .balance: return t.balance != 0
        }
    }

    private func value(_ tab: FineColour.ToneTab) -> Double {
        let t = model.document.adjustments.splitToning
        switch tab {
        case .pairs: return t.strength
        case .shadows: return t.shadowSaturation
        case .highlights: return t.highlightSaturation
        case .balance: return t.balance
        }
    }

    private func setValue(_ tab: FineColour.ToneTab, _ value: Double) {
        set(value) { t, value in
            var next = t
            switch tab {
            case .pairs: next = t.withStrength(value)
            case .shadows: next.shadowSaturation = value
            case .highlights: next.highlightSaturation = value
            case .balance: next.balance = value
            }
            return next
        }
    }

    private func set(_ value: Double, _ change: (SplitToning, Double) -> SplitToning) {
        model.edit { $0.adjustments.splitToning = change($0.adjustments.splitToning, value) }
    }
}

/// How far the ends of a strip are from the edge of the sheet.
private let stripInset: CGFloat = 28

/// Every hue in a row. The ring sits on the chosen one, and is hollow while the tint has no strength.
private struct HueStrip: View {
    let label: String
    let hue: Double
    let isOn: Bool
    let onChange: (Double) -> Void
    let onEditingChanged: (Bool) -> Void
    @GestureState private var isTouched = false
    @State private var last: Int?

    var body: some View {
        GeometryReader { geo in
            let width = max(geo.size.width - stripInset * 2, 1)
            ZStack {
                Capsule()
                    .fill(LinearGradient(colors: (0...12).map { Color(cube: ColorCube.swatch(hue: Double($0) * 30)) }, startPoint: .leading, endPoint: .trailing))
                    .frame(width: width + 14, height: 14)
                    .opacity(isOn ? 1 : 0.55)
                ZStack {
                    Circle().fill(AurumColor.background)
                    if isOn { Circle().fill(Color(cube: ColorCube.swatch(hue: hue))).padding(3) }
                    Circle().stroke(isOn ? AurumColor.textPrimary : AurumColor.textTertiary, lineWidth: 1.5).padding(1)
                }
                .frame(width: 26, height: 26)
                .position(x: stripInset + width * CGFloat(min(max(hue / 359, 0), 1)), y: geo.size.height / 2)
            }
            .frame(width: geo.size.width, height: geo.size.height)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .updating($isTouched) { _, touched, _ in touched = true }
                    .onChanged { place(($0.location.x - stripInset) / width) }
            )
        }
        // Also when the system takes the touch away.
        .onChange(of: isTouched) { touched in
            guard !touched else { return }
            last = nil
            onEditingChanged(false)
        }
        .onDisappear { if last != nil { onEditingChanged(false) } }
        .accessibilityElement()
        .accessibilityLabel(label)
        .accessibilityValue(Localized.dynamic(nearest.displayName))
        .accessibilityAdjustableAction { direction in
            onChange(min(max(hue + (direction == .increment ? 10 : -10), 0), 359))
        }
    }

    private var nearest: HSLAdjustments.Band {
        HSLAdjustments.Band.allCases.max { ColorCube.weight(hue: hue, of: $0) < ColorCube.weight(hue: hue, of: $1) } ?? .red
    }

    private func place(_ share: CGFloat) {
        let degrees = Int((min(max(Double(share), 0), 1) * 359).rounded())
        guard degrees != last else { return }
        if last == nil { onEditingChanged(true) }
        if last.map({ $0 / 15 != degrees / 15 }) ?? true { Haptics.detent() }
        last = degrees
        onChange(Double(degrees))
    }
}

/// From the darkest part of the photo to the lightest: how far each tint reaches.
private struct BalanceBar: View {
    let toning: SplitToning

    var body: some View {
        let pivot = 0.5 + toning.balance * 0.25
        GeometryReader { geo in
            let width = max(geo.size.width - stripInset * 2, 1)
            ZStack {
                Capsule()
                    .fill(LinearGradient(
                        stops: [
                            .init(color: tint(toning.shadowHue, toning.shadowSaturation, 0.22), location: 0),
                            .init(color: Color(.sRGB, red: 0.45, green: 0.45, blue: 0.45, opacity: 1), location: CGFloat(pivot)),
                            .init(color: tint(toning.highlightHue, toning.highlightSaturation, 0.78), location: 1),
                        ],
                        startPoint: .leading, endPoint: .trailing
                    ))
                    .frame(width: width, height: 14)
                Rectangle().fill(AurumColor.textPrimary).frame(width: 1.5, height: 26)
                    .position(x: stripInset + width * CGFloat(pivot), y: geo.size.height / 2)
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .accessibilityHidden(true)
    }

    private func tint(_ hue: Double, _ saturation: Double, _ lightness: Double) -> Color {
        Color(cube: ColorCube.swatch(hue: hue, saturation: saturation > 0 ? 0.2 + saturation * 0.7 : 0, lightness: lightness))
    }
}
