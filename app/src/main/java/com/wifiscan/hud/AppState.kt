package com.wifiscan.hud

import com.wifiscan.hud.fusion.FusionEngine

data class ApInfo(
    val bssid: String,
    val ssid: String,
    val level: Int,
    val freq: Int,
    val security: String,
    val seenAt: Long,
) {
    val channel: Int get() = when {
        freq == 2484 -> 14
        freq in 2412..2472 -> (freq - 2407) / 5
        freq in 5000..5900 -> (freq - 5000) / 5
        freq in 5925..7125 -> (freq - 5950) / 5
        else -> 0
    }
    val band: String get() = when {
        freq < 3000 -> "2.4G"
        freq < 5925 -> "5G"
        else -> "6G"
    }
}

/** State shared between the UI thread, the GL thread and the WiFi sampler. */
class AppState {
    @Volatile var mode = VisionMode.DEDSEC
    @Volatile var viewMode = ViewMode.FIRST_PERSON
    @Volatile var scanning = true
    @Volatile var sound = true

    val fields = FieldStore()
    val engine = FusionEngine().also { e -> e.position = { userPos.copyOf() } }
    @Volatile var localIp = ""
    @Volatile var bleStatus = "OFF"
    @Volatile var bleDevices = 0
    @Volatile var esp32Packets = 0
    @Volatile var esp32Error: String? = null
    @Volatile var simOn = false
    @Volatile var selected: String? = null
    @Volatile var autoSelect = true

    // Pose of the phone, written by the GL thread.
    val userPos = FloatArray(3)
    val userFwd = floatArrayOf(0f, 0f, -1f)
    @Volatile var tracking = "INIT"
    @Volatile var trackingOk = false
    @Volatile var arAvailable = false
    @Volatile var arStatus = "PROBING ARCORE"

    // Matrices of the frame just rendered, used by the HUD for projection.
    val renderView = FloatArray(16)
    val renderProj = FloatArray(16)
    @Volatile var viewW = 1
    @Volatile var viewH = 1
    @Volatile var fps = 0f

    // Orbit camera, driven by touch.
    @Volatile var orbitYaw = 0.6f
    @Volatile var orbitPitch = 0.55f
    @Volatile var orbitDist = 4f

    // WiFi telemetry.
    @Volatile var linkBssid: String? = null
    @Volatile var linkSsid = ""
    @Volatile var linkRssi = -127
    @Volatile var linkSpeed = 0
    @Volatile var linkFreq = 0
    @Volatile var aps: List<ApInfo> = emptyList()
    @Volatile var scanCount = 0
    @Volatile var throttled = false
    @Volatile var locationOff = false
    val history = FloatArray(160)
    @Volatile var historyHead = 0

    private val pathLock = Any()
    private val path = ArrayList<Float>()

    fun pushHistory(v: Float) {
        history[historyHead % history.size] = v
        historyHead++
    }

    fun addPathPoint(x: Float, y: Float, z: Float) {
        synchronized(pathLock) {
            val n = path.size
            if (n >= 3) {
                val dx = path[n - 3] - x; val dy = path[n - 2] - y; val dz = path[n - 1] - z
                if (dx * dx + dy * dy + dz * dz < 0.0025f) return
            }
            if (path.size > 30000) repeat(3) { path.removeAt(0) }
            path.add(x); path.add(y); path.add(z)
        }
    }

    fun pathCopy(): FloatArray = synchronized(pathLock) { path.toFloatArray() }

    fun reset() {
        fields.clear()
        engine.reset()
        synchronized(pathLock) { path.clear() }
        history.fill(0f); historyHead = 0
    }

    fun selectedField(): SignalField? = fields.get(selected)

    fun selectedSsid(): String =
        selectedField()?.ssid?.ifEmpty { null } ?: aps.firstOrNull { it.bssid == selected }?.ssid ?: "--"

    fun selectedRssi(): Int {
        val sel = selected ?: return -127
        if (sel == linkBssid) return linkRssi
        engine.links[sel]?.let { if (android.os.SystemClock.elapsedRealtime() - it.lastSeen < 10000) return it.rssi }
        return aps.firstOrNull { it.bssid == sel }?.level ?: -127
    }
}
