package com.wifiscan.hud

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.wifiscan.hud.fusion.FusionEngine

/**
 * Two signal sources:
 *  - the connected AP's RSSI, polled quickly (the framework refreshes it every few seconds)
 *  - full scan results for every AP nearby. Android throttles scans to about
 *    4 every 2 minutes unless "Wi-Fi scan throttling" is off in developer options.
 * Every reading is stamped with the phone's current 3D position and voxelised.
 */
class WifiSampler(private val ctx: Context, private val state: AppState) {

    private val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val thread = HandlerThread("wifi-sampler").apply { start() }
    private val handler = Handler(thread.looper)
    private var running = false
    private var lastScanRequest = 0L
    private val lastLinkPos = floatArrayOf(Float.NaN, 0f, 0f)
    private var lastLinkRssi = 0
    private var lastLinkTime = 0L
    private var lastFedRssi = 0
    private var lastFedTime = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            handler.post { onScanResults() }
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            if (!running) return
            pollLink()
            val now = SystemClock.elapsedRealtime()
            if (state.scanning && now - lastScanRequest > SCAN_INTERVAL_MS) {
                lastScanRequest = now
                requestScan()
            }
            handler.postDelayed(this, POLL_MS)
        }
    }

    fun start() {
        if (running) return
        running = true
        ctx.registerReceiver(receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
        handler.post { onScanResults() } // cached results from earlier scans
        handler.post(poll)
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        runCatching { ctx.unregisterReceiver(receiver) }
    }

    fun forceScan() = handler.post { lastScanRequest = SystemClock.elapsedRealtime(); requestScan() }

    @Suppress("DEPRECATION")
    private fun requestScan() {
        val ok = runCatching { wifi.startScan() }.getOrDefault(false)
        state.throttled = !ok
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        state.locationOff = !runCatching { lm.isLocationEnabled }.getOrDefault(true)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun pollLink() {
        val info = runCatching { wifi.connectionInfo }.getOrNull()
        val bssid = info?.bssid?.takeIf { it != "02:00:00:00:00:00" && it != "00:00:00:00:00:00" }
        if (info == null || bssid == null || info.rssi <= -127) {
            state.linkBssid = null; state.linkRssi = -127
            return
        }
        val ssid = info.ssid?.removeSurrounding("\"")?.takeIf { it != "<unknown ssid>" } ?: ""
        state.linkBssid = bssid
        state.linkSsid = ssid
        state.linkRssi = info.rssi
        state.linkSpeed = info.linkSpeed
        state.linkFreq = info.frequency
        @Suppress("DEPRECATION") val ip = info.ipAddress
        if (ip != 0) state.localIp = "${ip and 0xFF}.${(ip shr 8) and 0xFF}.${(ip shr 16) and 0xFF}.${(ip shr 24) and 0xFF}"
        if (info.rssi != lastFedRssi || SystemClock.elapsedRealtime() - lastFedTime > 900) {
            lastFedRssi = info.rssi; lastFedTime = SystemClock.elapsedRealtime()
            state.engine.onRssi(bssid, FusionEngine.Kind.WIFI, ssid, info.rssi)
        }
        if (state.autoSelect && state.selected == null) state.selected = bssid
        if (state.selected == bssid) state.pushHistory(info.rssi.toFloat())

        if (!state.scanning || !state.trackingOk) return
        val p = state.userPos
        val x = p[0]; val y = p[1]; val z = p[2]
        val now = SystemClock.elapsedRealtime()
        val moved = lastLinkPos[0].isNaN() ||
            sq(x - lastLinkPos[0]) + sq(y - lastLinkPos[1]) + sq(z - lastLinkPos[2]) > 0.0016f
        // Skip samples while standing still with an unchanged reading so stale
        // values don't pile up in one voxel.
        if (!moved && info.rssi == lastLinkRssi && now - lastLinkTime < 1500) return
        lastLinkPos[0] = x; lastLinkPos[1] = y; lastLinkPos[2] = z
        lastLinkRssi = info.rssi; lastLinkTime = now
        state.fields.field(bssid, ssid).add(x, y, z, info.rssi)
    }

    @SuppressLint("MissingPermission")
    private fun onScanResults() {
        val results: List<ScanResult> = runCatching { wifi.scanResults }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        val bootNow = SystemClock.elapsedRealtime()
        val list = results.map {
            ApInfo(
                bssid = it.BSSID ?: "",
                ssid = ssidOf(it),
                level = it.level,
                freq = it.frequency,
                security = securityOf(it.capabilities ?: ""),
                seenAt = now,
            )
        }.filter { it.bssid.isNotEmpty() }.sortedByDescending { it.level }
        state.aps = list
        state.scanCount++
        if (state.autoSelect && state.selected == null) state.selected = list.firstOrNull()?.bssid

        for (r in results) {
            val age = bootNow - r.timestamp / 1000
            if (age < 4000 && r.BSSID != null && r.BSSID != state.linkBssid)
                state.engine.onRssi(r.BSSID, FusionEngine.Kind.WIFI, ssidOf(r), r.level)
        }
        if (!state.scanning || !state.trackingOk) return
        val p = state.userPos
        for (r in results) {
            // Only fold in fresh results (< 4 s old) so the position stamp is meaningful.
            val ageMs = bootNow - r.timestamp / 1000
            if (ageMs > 4000 || r.BSSID == null) continue
            if (r.BSSID == state.linkBssid) continue // the fast link poll covers it
            state.fields.field(r.BSSID, ssidOf(r)).add(p[0], p[1], p[2], r.level)
            if (r.BSSID == state.selected) state.pushHistory(r.level.toFloat())
        }
    }

    @Suppress("DEPRECATION")
    private fun ssidOf(r: ScanResult): String =
        if (Build.VERSION.SDK_INT >= 33) r.wifiSsid?.toString()?.removeSurrounding("\"") ?: ""
        else r.SSID ?: ""

    private fun securityOf(caps: String): String = when {
        caps.contains("SAE") -> "WPA3"
        caps.contains("EAP") -> "802.1X"
        caps.contains("WPA2") || caps.contains("RSN") -> "WPA2"
        caps.contains("WPA") -> "WPA"
        caps.contains("WEP") -> "WEP"
        else -> "OPEN"
    }

    private fun sq(v: Float) = v * v

    companion object {
        const val POLL_MS = 200L
        const val SCAN_INTERVAL_MS = 4000L
    }
}
