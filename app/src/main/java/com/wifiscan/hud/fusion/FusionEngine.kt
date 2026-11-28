package com.wifiscan.hud.fusion

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * The wifi-3d-fusion pipeline, re-hosted on the phone: every source (phone
 * WiFi RSSI, BLE RSSI, ESP32 CSI over UDP, simulator) feeds per-link
 * MovementDetectors. Their events and scores drive the HUD and the CSI scope.
 */
class FusionEngine {

    enum class Kind(val tag: String) { WIFI("WIFI"), BLE("BLE"), CSI("CSI"), SIM("SIM") }

    class Link(val id: String, val kind: Kind, @Volatile var label: String, threshold: Float) {
        val detector = MovementDetector(threshold = threshold)
        @Volatile var score = 0f
        @Volatile var rssi = -127
        @Volatile var lastSeen = 0L
        @Volatile var lastEvent = 0L
        @Volatile var events = 0
        @Volatile var frames = 0
        fun moving(now: Long) = now - lastEvent < HOLD_MS
    }

    class Event(val tsMs: Long, val wallMs: Long, val linkId: String, val label: String, val kind: Kind,
                val score: Float, val x: Float, val y: Float, val z: Float)

    val links = ConcurrentHashMap<String, Link>()
    private val events = ArrayList<Event>()

    /** 0 = LOW, 1 = MED, 2 = HIGH */
    @Volatile var sensitivity = 1
        set(v) { field = v; links.values.forEach { it.detector.threshold = thresholdFor(it.kind) } }

    /** Position supplier so events are stamped where they were sensed. */
    var position: () -> FloatArray = { floatArrayOf(0f, 0f, 0f) }
    var onEvent: ((Event) -> Unit)? = null

    // CSI waterfall (subcarrier x time) for the scope view.
    val wfCols = 64
    val wfRows = 48
    private val waterfall = Array(wfRows) { FloatArray(wfCols) }
    @Volatile private var wfHead = 0
    @Volatile var wfSource: String = ""; private set
    @Volatile var wfLastMs = 0L; private set

    // Base thresholds per kind (MED). RSSI uses wifi-3d-fusion's default 0.002 on the
    // [-100,-20] dBm -> [0,1] mapping (about 3.6 dB std); CSI uses relative amplitude.
    private fun thresholdFor(kind: Kind): Float {
        val base = when (kind) { Kind.WIFI, Kind.BLE -> 0.002f; Kind.CSI, Kind.SIM -> 0.004f }
        return when (sensitivity) { 0 -> base * 2.5f; 2 -> base * 0.45f; else -> base }
    }

    private fun link(id: String, kind: Kind, label: String): Link =
        links.getOrPut(id) { Link(id, kind, label, thresholdFor(kind)) }.also { if (label.isNotEmpty()) it.label = label }

    fun onRssi(id: String, kind: Kind, label: String, rssi: Int) {
        if (rssi <= -127 || rssi >= 0) return
        val l = link(id, kind, label)
        l.rssi = rssi
        feed(l, floatArrayOf(CsiPreprocess.rssiAmp(rssi)))
    }

    fun onCsi(id: String, kind: Kind, label: String, amp: FloatArray, phase: FloatArray?, rssi: Int) {
        if (amp.isEmpty()) return
        val l = link(id, kind, label)
        l.rssi = rssi
        val rel = CsiPreprocess.relative(amp)
        feed(l, rel)
        pushWaterfall(id, CsiPreprocess.features(amp, phase).first)
    }

    private fun feed(l: Link, amp: FloatArray) {
        val now = SystemClock.elapsedRealtime()
        l.lastSeen = now
        l.frames++
        val fired = synchronized(l.detector) { l.detector.update(now, amp) }
        l.score = l.detector.score
        if (fired) {
            l.lastEvent = now; l.events++
            val p = position()
            val e = Event(now, System.currentTimeMillis(), l.id, l.label, l.kind, l.score, p[0], p[1], p[2])
            synchronized(events) { events.add(e); if (events.size > 2000) events.removeAt(0) }
            onEvent?.invoke(e)
        }
    }

    private fun pushWaterfall(id: String, ampZ: FloatArray) {
        val row = waterfall[wfHead % wfRows]
        for (c in 0 until wfCols) {
            val src = ((c + 0.5f) / wfCols * ampZ.size).toInt().coerceIn(0, ampZ.size - 1)
            row[c] = ((ampZ[src] + 2.5f) / 5f).coerceIn(0f, 1f)
        }
        wfHead++
        wfSource = id
        wfLastMs = SystemClock.elapsedRealtime()
    }

    /** Waterfall as packed rows, newest first: [rows][cols]. */
    fun waterfallCopy(): Array<FloatArray> {
        val head = wfHead
        return Array(wfRows) { r -> waterfall[((head - 1 - r) % wfRows + wfRows) % wfRows].copyOf() }
    }

    fun hasCsi(now: Long = SystemClock.elapsedRealtime()) = wfHead > 0 && now - wfLastMs < 3000

    /** Links seen recently, strongest motion score (relative to threshold) first. */
    fun activeLinks(now: Long = SystemClock.elapsedRealtime()): List<Link> =
        links.values.filter { now - it.lastSeen < 15000 }
            .sortedByDescending { it.score / it.detector.threshold }

    /** Overall activity: best score/threshold ratio among live links. */
    fun activity(now: Long = SystemClock.elapsedRealtime()): Float =
        links.values.filter { now - it.lastSeen < 8000 && it.frames > 3 }
            .maxOfOrNull { it.score / it.detector.threshold } ?: 0f

    fun movingLink(now: Long = SystemClock.elapsedRealtime()): Link? =
        links.values.filter { it.moving(now) }.maxByOrNull { it.lastEvent }

    fun eventsCopy(): List<Event> = synchronized(events) { events.toList() }

    fun reset() {
        links.clear()
        synchronized(events) { events.clear() }
        wfHead = 0
    }

    companion object { const val HOLD_MS = 2500L }
}
