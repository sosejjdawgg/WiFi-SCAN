package com.wifiscan.hud.fusion

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.SystemClock
import com.wifiscan.hud.AppState

/**
 * BLE advertisements arrive several times a second, far faster than WiFi scans.
 * That makes stationary BLE devices (TVs, speakers, hubs) useful RSSI links for
 * the movement detector: wifi-3d-fusion's monitor-mode RSSI path, without monitor mode.
 */
class BleSource(ctx: Context, private val engine: FusionEngine, private val state: AppState) {
    private val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    @Volatile var status = "OFF"; private set
    @Volatile var devices = 0; private set
    private val lastMap = HashMap<String, Long>()
    private var scanning = false

    private val cb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) = handle(r)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { handle(it) }
        override fun onScanFailed(code: Int) { status = "FAIL $code"; scanning = false }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (scanning) return
        val a = adapter ?: run { status = "NO BT"; return }
        if (!a.isEnabled) { status = "BT OFF"; return }
        val scanner = a.bluetoothLeScanner ?: run { status = "NO LE"; return }
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
            scanning = true
            status = "LIVE"
        } catch (e: SecurityException) { status = "NO PERM" }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!scanning) return
        runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
        scanning = false
        status = "OFF"
    }

    @SuppressLint("MissingPermission")
    private fun handle(r: ScanResult) {
        val addr = r.device?.address ?: return
        val name = runCatching { r.scanRecord?.deviceName ?: r.device.name }.getOrNull() ?: ""
        val id = "BLE:$addr"
        val label = name.ifEmpty { "BLE " + addr.takeLast(5) }
        engine.onRssi(id, FusionEngine.Kind.BLE, label, r.rssi)
        devices = engine.links.values.count { it.kind == FusionEngine.Kind.BLE }
        // Also map the device into 3D space (throttled to 5 Hz per device).
        if (state.scanning && state.trackingOk) {
            val now = SystemClock.elapsedRealtime()
            if (now - (lastMap[id] ?: 0L) >= 200) {
                lastMap[id] = now
                val p = state.userPos
                state.fields.field(id, label).add(p[0], p[1], p[2], r.rssi)
            }
        }
    }
}
