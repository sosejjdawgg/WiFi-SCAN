/*
 * Ported from wifi-3d-fusion (src/pipeline/realtime_detector.py), Copyright (c) 2025 MaliosDark,
 * Apache License 2.0. Changes: Kotlin port; millisecond clock supplied by the caller; returns the
 * score on every update so it can be visualised continuously.
 */
package com.wifiscan.hud.fusion

import java.util.ArrayDeque

/**
 * Amplitude variance over a sliding window as a motion proxy: per-subcarrier
 * temporal variance, averaged. A trigger fires when it crosses the threshold,
 * at most once per debounce period.
 */
class MovementDetector(
    var winMs: Long = 3000,
    var threshold: Float = 0.002f,
    var debounceMs: Long = 300,
) {
    private val buf = ArrayDeque<Pair<Long, FloatArray>>()
    private var lastTrigger = 0L
    var score = 0f; private set

    /** @return true when a movement event fires. */
    fun update(tsMs: Long, amp: FloatArray): Boolean {
        buf.addLast(tsMs to amp)
        while (buf.isNotEmpty() && tsMs - buf.peekFirst()!!.first > winMs) buf.pollFirst()
        if (buf.size < 3) return false
        val d = buf.minOf { it.second.size }
        var acc = 0.0
        for (k in 0 until d) {
            var m = 0.0
            for (f in buf) m += f.second[k]
            m /= buf.size
            var v = 0.0
            for (f in buf) { val e = f.second[k] - m; v += e * e }
            acc += v / buf.size
        }
        score = (acc / d).toFloat()
        if (score >= threshold && tsMs - lastTrigger > debounceMs) {
            lastTrigger = tsMs
            return true
        }
        return false
    }

    fun reset() { buf.clear(); score = 0f }
}
