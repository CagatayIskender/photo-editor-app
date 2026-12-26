package com.aurum.core

/** Simple statistics about a photo, measured on device. */
data class ImageStats(
    /** Average luminance, 0...1. */
    val luminance: Double,
    /** Average saturation, 0...1. */
    val saturation: Double,
    /** Red minus blue of the average colour, -1...1. Positive is warm. */
    val warmth: Double,
    /** Standard deviation of luminance, 0...0.5. Low is flat light. */
    val contrast: Double = 0.22,
)
