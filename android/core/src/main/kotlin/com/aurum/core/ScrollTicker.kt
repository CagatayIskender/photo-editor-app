package com.aurum.core

/**
 * Decides which steps of a scroll are felt. A slow finger feels every one; a
 * fast throw passes more than a hand can tell apart, so there the ticks keep
 * their distance and never run together into a buzz.
 *
 * Mirrors `ScrollTicker.swift`.
 */
class ScrollTicker {
    private var place: Int? = null
    private var last: Long? = null

    /** Where the scroll is when a finger takes hold of it. */
    fun start(at: Int) {
        place = at
    }

    /** True when arriving at step [at], at [millis], should be felt. */
    fun moved(at: Int, millis: Long): Boolean {
        val from = place
        place = at
        if (from == null || from == at) return false
        last?.let { if (millis - it < GAP_MILLIS) return false }
        last = millis
        return true
    }

    companion object {
        /** The least time between two ticks: about eighteen a second. */
        const val GAP_MILLIS = 55L
    }
}
