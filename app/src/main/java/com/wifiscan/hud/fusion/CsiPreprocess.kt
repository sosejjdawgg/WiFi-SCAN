/*
 * Ported from wifi-3d-fusion (src/preprocess/csi.py), Copyright (c) 2025 MaliosDark,
 * Apache License 2.0. Changes: rewritten in Kotlin, operates on amplitude/phase arrays.
 */
package com.wifiscan.hud.fusion

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sqrt

/** One CSI (or RSSI-as-amplitude) observation on a link. */
class CsiFrame(val tsMs: Long, val amp: FloatArray, val phase: FloatArray?)

object CsiPreprocess {

    /** Interleaved I/Q ints -> amplitude + phase (wifi-3d-fusion _parse_esp32_json). */
    fun fromIq(iq: IntArray): Pair<FloatArray, FloatArray> {
        val n = iq.size / 2
        val amp = FloatArray(n); val ph = FloatArray(n)
        for (k in 0 until n) {
            val i = iq[2 * k].toFloat(); val q = iq[2 * k + 1].toFloat()
            amp[k] = sqrt(i * i + q * q)
            ph[k] = atan2(q, i)
        }
        return amp to ph
    }

    fun unwrap(p: FloatArray): FloatArray {
        val out = p.copyOf()
        var offset = 0f
        for (k in 1 until p.size) {
            val d = p[k] - p[k - 1]
            if (d > PI) offset -= (2 * PI).toFloat() else if (d < -PI) offset += (2 * PI).toFloat()
            out[k] = p[k] + offset
        }
        return out
    }

    /** Remove the linear phase trend across subcarriers (mitigates CFO/SFO). */
    fun detrend(p: FloatArray): FloatArray {
        val n = p.size
        if (n < 2) return p.copyOf()
        var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
        for (k in 0 until n) { sx += k; sy += p[k]; sxx += k.toDouble() * k; sxy += k * p[k].toDouble() }
        val den = n * sxx - sx * sx
        val slope = if (den == 0.0) 0.0 else (n * sxy - sx * sy) / den
        val icpt = (sy - slope * sx) / n
        return FloatArray(n) { (p[it] - (slope * it + icpt)).toFloat() }
    }

    fun zscore(x: FloatArray): FloatArray {
        if (x.isEmpty()) return x
        var m = 0.0; for (v in x) m += v; m /= x.size
        var s = 0.0; for (v in x) s += (v - m) * (v - m); s = sqrt(s / x.size) + 1e-6
        return FloatArray(x.size) { ((x[it] - m) / s).toFloat() }
    }

    /** csi_frame_to_feat: (amp_z, phase_z) with phase unwrapped and detrended. */
    fun features(amp: FloatArray, phase: FloatArray?): Pair<FloatArray, FloatArray?> =
        zscore(amp) to phase?.let { zscore(detrend(unwrap(it))) }

    /** Amplitude relative to the frame mean, so CSI gain changes don't read as motion. */
    fun relative(amp: FloatArray): FloatArray {
        var m = 0f; for (v in amp) m += v; m /= amp.size.coerceAtLeast(1)
        if (m <= 1e-6f) return amp.copyOf()
        return FloatArray(amp.size) { amp[it] / m }
    }

    /** Monitor-mode RSSI path: map dBm [-100,-20] -> [0,1]. */
    fun rssiAmp(rssi: Int): Float = (rssi + 100f) / 80f
}
