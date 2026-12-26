import SwiftUI

/// A row of tools that says when there are more: the last one in sight is cut
/// in half and the edge it runs under fades.
struct HintedRail<Content: View>: View {
    let count: Int
    /// The tools, given how wide each one has to be.
    @ViewBuilder let content: (CGFloat) -> Content
    @State private var offset: CGFloat = 0

    private static var space: String { "hintedRail" }
    private static var fade: CGFloat { 28 }

    var body: some View {
        GeometryReader { geo in
            let width = geo.size.width
            let item = RailMetrics.itemWidth(in: width, count: count)
            let hidden = item * CGFloat(count) - width
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 0) { content(item) }
                    .frame(minWidth: width, minHeight: geo.size.height)
                    .background(GeometryReader { row in
                        Color.clear.preference(key: RailOffset.self, value: -row.frame(in: .named(Self.space)).minX)
                    })
            }
            .coordinateSpace(name: Self.space)
            .onPreferenceChange(RailOffset.self) { offset = $0 }
            .mask(edges(width: width, before: offset > 4, after: hidden - offset > 4))
        }
    }

    private func edges(width: CGFloat, before: Bool, after: Bool) -> some View {
        let part = min(0.4, Self.fade / max(width, 1))
        return LinearGradient(
            stops: [
                .init(color: .black.opacity(before ? 0 : 1), location: 0),
                .init(color: .black, location: part),
                .init(color: .black, location: 1 - part),
                .init(color: .black.opacity(after ? 0 : 1), location: 1)
            ],
            startPoint: .leading, endPoint: .trailing
        )
    }
}

enum RailMetrics {
    /// The narrowest a tool may be.
    static let smallest: CGFloat = 64

    /// Shares the row out evenly when everything fits; otherwise leaves the last tool in sight half shown.
    static func itemWidth(in width: CGFloat, count: Int) -> CGFloat {
        guard count > 0, width > 0 else { return smallest }
        guard CGFloat(count) * smallest > width else { return min(width / CGFloat(count), 96) }
        let whole = max(1, (width / smallest - 0.5).rounded(.down))
        return width / (whole + 0.5)
    }
}

private struct RailOffset: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
}
