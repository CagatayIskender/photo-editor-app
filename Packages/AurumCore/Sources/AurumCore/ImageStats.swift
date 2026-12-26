import Foundation

/// Simple statistics about a photo, measured on device by the renderer.
public struct ImageStats: Equatable, Sendable {
    /// Average luminance, 0...1.
    public var luminance: Double
    /// Average saturation, 0...1.
    public var saturation: Double
    /// Red minus blue of the average colour, -1...1. Positive is warm.
    public var warmth: Double
    /// Standard deviation of luminance, 0...0.5. Low is flat light.
    public var contrast: Double

    public init(luminance: Double, saturation: Double, warmth: Double, contrast: Double = 0.22) {
        self.luminance = luminance
        self.saturation = saturation
        self.warmth = warmth
        self.contrast = contrast
    }
}
