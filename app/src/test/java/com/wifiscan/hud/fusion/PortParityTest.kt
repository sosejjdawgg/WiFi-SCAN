package com.wifiscan.hud.fusion

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Expected values were produced with numpy using wifi-3d-fusion's own formulas. */
class PortParityTest {
    private val phi = floatArrayOf(0.1f, 2.9f, -3.0f, -2.5f, 3.1f, 0.4f, 1.0f, -1.2f)

    @Test fun unwrapMatchesNumpy() = assertArrayEquals(
        floatArrayOf(0.10000f, 2.90000f, 3.28319f, 3.78319f, 3.10000f, 0.40000f, 1.00000f, -1.20000f),
        CsiPreprocess.unwrap(phi), 1e-4f)

    @Test fun detrendMatchesPolyfit() = assertArrayEquals(
        floatArrayOf(-2.73466f, 0.39787f, 1.11359f, 1.94612f, 1.59547f, -0.77200f, 0.16054f, -1.70693f),
        CsiPreprocess.detrend(CsiPreprocess.unwrap(phi)), 1e-4f)

    @Test fun detectorScoreMatchesNumpyVariance() {
        val d = MovementDetector(winMs = 10_000, threshold = 1f)
        val rows = arrayOf(floatArrayOf(0.5f, 0.6f), floatArrayOf(0.55f, 0.62f), floatArrayOf(0.45f, 0.58f), floatArrayOf(0.6f, 0.7f))
        rows.forEachIndexed { i, r -> d.update(i * 100L, r) }
        assertEquals(0.0026f, d.score, 1e-6f)
    }

    @Test fun detectorFiresOnFluctuationNotOnSteadySignal() {
        val steady = MovementDetector()
        var fired = false
        for (i in 0 until 50) fired = fired or steady.update(i * 100L, floatArrayOf(CsiPreprocess.rssiAmp(-55)))
        assertFalse(fired)
        val moving = MovementDetector()
        fired = false
        // +-6 dB swings, like a person crossing the link
        for (i in 0 until 50) fired = fired or moving.update(i * 100L, floatArrayOf(CsiPreprocess.rssiAmp(if (i % 4 < 2) -50 else -62)))
        assertTrue(fired)
    }

    @Test fun debounceLimitsEventRate() {
        val d = MovementDetector(debounceMs = 1000)
        var events = 0
        for (i in 0 until 100) if (d.update(i * 50L, floatArrayOf(if (i % 2 == 0) 0f else 1f))) events++
        assertTrue("events=$events", events in 4..6) // 5 s of data, 1 s debounce
    }

    @Test fun iqToAmplitude() {
        val (amp, _) = CsiPreprocess.fromIq(intArrayOf(3, 4, 0, -2))
        assertArrayEquals(floatArrayOf(5f, 2f), amp, 1e-6f)
    }
}
