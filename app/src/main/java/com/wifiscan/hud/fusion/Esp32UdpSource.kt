/*
 * Ported from wifi-3d-fusion (src/csi_sources/esp32_udp.py), Copyright (c) 2025 MaliosDark,
 * Apache License 2.0. Changes: Kotlin port on a background thread; also accepts the
 * ESP32-CSI-Tool CSV line format ("CSI_DATA,...,[i q i q ...]").
 */
package com.wifiscan.hud.fusion

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/** Listens for ESP32 CSI packets on UDP (default port 5566, as in wifi-3d-fusion). */
class Esp32UdpSource(private val engine: FusionEngine, val port: Int = 5566, private val mtu: Int = 2000) {

    @Volatile var packets = 0; private set
    @Volatile var lastPacketMs = 0L; private set
    @Volatile var error: String? = null; private set
    @Volatile private var running = false
    private var thread: Thread? = null
    private var socket: DatagramSocket? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "esp32-udp").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        thread = null
    }

    private fun loop() {
        try {
            val s = DatagramSocket(null).apply { reuseAddress = true; soTimeout = 1000; bind(InetSocketAddress(port)) }
            socket = s
            error = null
            val buf = ByteArray(mtu)
            while (running) {
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                val txt = String(p.data, 0, p.length, Charsets.UTF_8)
                for (line in txt.split('\n')) handle(line.trim(), p.address.hostAddress ?: "esp32")
            }
        } catch (e: Exception) {
            if (running) error = e.message
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun handle(line: String, from: String) {
        if (line.isEmpty()) return
        val parsed = if (line.startsWith("{")) parseJson(line) else parseCsv(line)
        val (mac, rssi, iq) = parsed ?: return
        if (iq.size < 4) return
        val (amp, ph) = CsiPreprocess.fromIq(iq)
        packets++
        lastPacketMs = android.os.SystemClock.elapsedRealtime()
        engine.onCsi("CSI:$mac", FusionEngine.Kind.CSI, "ESP32 ${mac.takeLast(8)} @$from", amp, ph, rssi)
    }

    private fun parseJson(s: String): Triple<String, Int, IntArray>? = try {
        val o = JSONObject(s)
        if (!o.optString("type").uppercase().startsWith("CSI")) null
        else {
            val arr = o.optJSONArray("csi") ?: o.optJSONArray("csi_data") ?: o.optJSONArray("data")
            if (arr == null) null
            else Triple(o.optString("mac", "esp32"), o.optInt("rssi", -127), IntArray(arr.length()) { arr.optInt(it) })
        }
    } catch (_: Exception) { null }

    private fun parseCsv(s: String): Triple<String, Int, IntArray>? {
        if (!s.startsWith("CSI_DATA")) return null
        val lb = s.indexOf('['); val rb = s.lastIndexOf(']')
        if (lb < 0 || rb <= lb) return null
        val iq = s.substring(lb + 1, rb).trim().split(Regex("[\\s,]+")).mapNotNull { it.toIntOrNull() }.toIntArray()
        val fields = s.substring(0, lb).split(',')
        val macIdx = fields.indexOfFirst { it.count { ch -> ch == ':' } == 5 }
        val mac = if (macIdx >= 0) fields[macIdx] else "esp32"
        val rssi = if (macIdx >= 0) fields.getOrNull(macIdx + 1)?.trim()?.toIntOrNull() ?: -127 else -127
        return Triple(mac, rssi, iq)
    }
}
