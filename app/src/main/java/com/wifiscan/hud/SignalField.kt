package com.wifiscan.hud

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Sparse voxel grid of RSSI samples for one access point. Like the reference
 * gantry scanner it records RSSI at known 3D positions, but here the positions
 * come from the phone's own motion tracking.
 */
class SignalField(val bssid: String, var ssid: String, val voxel: Float = VOXEL) {

    class Cell(val ix: Int, val iy: Int, val iz: Int) {
        var sum = 0.0
        var n = 0
        var peak = -127
        val avg: Float get() = (sum / n).toFloat()
    }

    private val cells = HashMap<Long, Cell>()
    @Volatile var version = 0; private set
    @Volatile var minRssi = 0; private set
    @Volatile var maxRssi = -127; private set
    @Volatile var samples = 0; private set
    @Volatile var source: FloatArray? = null; private set

    private fun key(ix: Int, iy: Int, iz: Int): Long =
        ((ix and 0xFFFF).toLong() shl 32) or ((iy and 0xFFFF).toLong() shl 16) or (iz and 0xFFFF).toLong()

    @Synchronized
    fun add(x: Float, y: Float, z: Float, rssi: Int) {
        if (rssi <= -127 || rssi >= 0) return
        val ix = floor(x / voxel).toInt()
        val iy = floor(y / voxel).toInt()
        val iz = floor(z / voxel).toInt()
        val c = cells.getOrPut(key(ix, iy, iz)) { Cell(ix, iy, iz) }
        c.sum += rssi; c.n++; c.peak = max(c.peak, rssi)
        if (samples == 0) { minRssi = rssi; maxRssi = rssi }
        minRssi = min(minRssi, rssi); maxRssi = max(maxRssi, rssi)
        samples++
        version++
        if (samples % 4 == 1) source = computeSource()
    }

    /** Packed [x, y, z, normalizedSignal] per voxel, voxel centres in metres. */
    @Synchronized
    fun snapshot(): FloatArray {
        val out = FloatArray(cells.size * 4)
        var i = 0
        for (c in cells.values) {
            out[i++] = (c.ix + 0.5f) * voxel
            out[i++] = (c.iy + 0.5f) * voxel
            out[i++] = (c.iz + 0.5f) * voxel
            out[i++] = normalize(c.avg)
        }
        return out
    }

    @Synchronized
    fun cellsCopy(): List<Cell> = cells.values.toList()

    val cellCount: Int @Synchronized get() = cells.size

    /**
     * Estimated emitter position: power-weighted centroid of the strongest
     * voxels. Biased toward the walked path, but it converges as you circle
     * the source.
     */
    private fun computeSource(): FloatArray? {
        if (cells.size < 6) return null
        val sorted = cells.values.sortedByDescending { it.avg }
        val top = sorted.take(max(4, sorted.size / 12))
        var wx = 0.0; var wy = 0.0; var wz = 0.0; var w = 0.0
        val ref = top.first().avg
        for (c in top) {
            val wt = 10.0.pow((c.avg - ref) / 6.0) // 6 dB falloff in weight
            wx += (c.ix + 0.5) * voxel * wt
            wy += (c.iy + 0.5) * voxel * wt
            wz += (c.iz + 0.5) * voxel * wt
            w += wt
        }
        return floatArrayOf((wx / w).toFloat(), (wy / w).toFloat(), (wz / w).toFloat(), ref)
    }

    @Synchronized
    fun csvRows(sb: StringBuilder) {
        for (c in cells.values) {
            sb.append(String.format(java.util.Locale.US, "%.3f,%.3f,%.3f,%.2f,%d,%d,%s,\"%s\"\n",
                (c.ix + 0.5f) * voxel, (c.iy + 0.5f) * voxel, (c.iz + 0.5f) * voxel,
                c.avg, c.peak, c.n, bssid, ssid.replace("\"", "'")))
        }
    }

    companion object {
        const val VOXEL = 0.18f
        const val RSSI_FLOOR = -92f
        const val RSSI_CEIL = -30f
        fun normalize(rssi: Float): Float =
            ((rssi - RSSI_FLOOR) / (RSSI_CEIL - RSSI_FLOOR)).coerceIn(0f, 1f)

        /** Log-distance path loss estimate. Rough: assumes -40 dBm at 1 m, n = 2.7. */
        fun distanceFor(rssi: Int): Float = 10.0.pow((-40.0 - rssi) / 27.0).toFloat()
    }
}

class FieldStore {
    private val fields = LinkedHashMap<String, SignalField>()

    @Synchronized
    fun field(bssid: String, ssid: String): SignalField =
        fields.getOrPut(bssid) { SignalField(bssid, ssid) }.also { if (ssid.isNotEmpty()) it.ssid = ssid }

    @Synchronized
    fun get(bssid: String?): SignalField? = bssid?.let { fields[it] }

    @Synchronized
    fun all(): List<SignalField> = fields.values.toList()

    @Synchronized
    fun clear() = fields.clear()
}
