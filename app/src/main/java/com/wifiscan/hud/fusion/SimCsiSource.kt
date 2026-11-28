/*
 * Ported from wifi-3d-fusion (src/csi_sources/dummy_sim.py), Copyright (c) 2025 MaliosDark,
 * Apache License 2.0. Changes: Kotlin port; adds labelled synthetic "walk-through" bursts so the
 * detector and scope can be demonstrated. Output is always tagged SIM: it is not real sensing.
 */
package com.wifiscan.hud.fusion

import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class SimCsiSource(private val engine: FusionEngine, private val d: Int = 64, private val fps: Float = 20f) {
    @Volatile private var running = false
    private val rng = Random()
    private val persons = 3
    private val bias = Array(persons) { floatArrayOf(rng.nextFloat() - 0.5f, rng.nextFloat() - 0.5f) }

    val isRunning get() = running

    fun start() {
        if (running) return
        running = true
        Thread({ loop() }, "csi-sim").apply { isDaemon = true; start() }
    }

    fun stop() { running = false }

    private fun loop() {
        var t = 0
        var cur = 0
        val switchEvery = (3 * fps).toInt()
        val amp = FloatArray(d); val ph = FloatArray(d); val iq = IntArray(d * 2)
        while (running) {
            if (t % switchEvery == 0) cur = (cur + 1) % persons
            val fb = bias[cur][0]; val pb = bias[cur][1]
            // A synthetic disturbance every ~8 s lasting ~2 s.
            val burst = if ((t / fps).toInt() % 8 in 5..6) 0.35f else 0f
            for (k in 0 until d) {
                val x = k / (d - 1f)
                var a = (1f + 0.2f * fb) * (1f + 0.03f * sin(2 * PI * (t / 100.0) * (1 + 0.2 * fb)).toFloat())
                a += 0.05f * sin(2 * PI * x * (1 + 0.1 * fb)).toFloat() + gauss(0.01f)
                a += burst * sin(2 * PI * (x * 3 + t / 6.0)).toFloat() * (0.5f + rng.nextFloat())
                val p = (2 * PI * pb * x).toFloat() + 0.3f * sin(2 * PI * (t / 80.0) * (1.5 + pb)).toFloat() + gauss(0.02f)
                amp[k] = a; ph[k] = p
                iq[2 * k] = (a * cos(p) * 1000).toInt(); iq[2 * k + 1] = (a * sin(p) * 1000).toInt()
            }
            val (am, phs) = CsiPreprocess.fromIq(iq)
            engine.onCsi("SIM:dummy", FusionEngine.Kind.SIM, "SIMULATED CSI", am, phs, -50)
            t++
            Thread.sleep((1000 / fps).toLong())
        }
    }

    private fun gauss(s: Float) = (rng.nextGaussian() * s).toFloat()
}
