package com.wifiscan.hud

import android.graphics.Color

/**
 * Each vision mode drives the camera post-process shader, the voxel palette
 * and the HUD chrome. Palettes are low -> mid -> high signal strength.
 */
enum class VisionMode(
    val title: String,
    val subtitle: String,
    val shaderId: Int,
    val hud: Int,
    val accent: Int,
    val low: FloatArray,
    val mid: FloatArray,
    val high: FloatArray,
) {
    DEDSEC(
        "PROFILER", "CTOS NETWORK OVERLAY", 0,
        Color.rgb(232, 255, 255), Color.rgb(0, 229, 255),
        floatArrayOf(0.10f, 0.20f, 1.00f), floatArrayOf(0.0f, 0.90f, 1.0f), floatArrayOf(1f, 1f, 1f),
    ),
    T800(
        "CYBERDYNE", "THREAT ASSESSMENT", 1,
        Color.rgb(255, 70, 50), Color.rgb(255, 210, 190),
        floatArrayOf(0.35f, 0.0f, 0.0f), floatArrayOf(1.0f, 0.15f, 0.05f), floatArrayOf(1f, 0.92f, 0.75f),
    ),
    OCP(
        "OCP DIRECTIVE", "PRIME DIRECTIVES ONLINE", 2,
        Color.rgb(140, 200, 255), Color.rgb(255, 255, 255),
        floatArrayOf(0.0f, 0.10f, 0.55f), floatArrayOf(0.2f, 0.6f, 1.0f), floatArrayOf(0.9f, 1f, 1f),
    ),
    NOSTROMO(
        "MOTION TRACKER", "MU/TH/UR 6000 LINK", 3,
        Color.rgb(90, 255, 120), Color.rgb(200, 255, 160),
        floatArrayOf(0.0f, 0.25f, 0.05f), floatArrayOf(0.1f, 0.9f, 0.3f), floatArrayOf(0.85f, 1f, 0.6f),
    ),
    SPECTRUM(
        "SPECTRUM", "RSSI HEATMAP", 4,
        Color.rgb(255, 255, 255), Color.rgb(255, 220, 0),
        floatArrayOf(0.2f, 0.1f, 1.0f), floatArrayOf(0.0f, 1.0f, 0.3f), floatArrayOf(1f, 0.1f, 0.1f),
    );

    fun next(): VisionMode = entries[(ordinal + 1) % entries.size]
}

enum class ViewMode(val label: String) {
    FIRST_PERSON("AR"), ORBIT("ORBIT"), SCOPE("CSI SCOPE");
    fun next(): ViewMode = entries[(ordinal + 1) % entries.size]
}
