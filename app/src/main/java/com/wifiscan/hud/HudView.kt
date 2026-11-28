package com.wifiscan.hud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioManager
import android.media.ToneGenerator
import android.opengl.Matrix
import android.os.SystemClock
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class HudView(ctx: Context, private val state: AppState) : View(ctx) {

    private val dp = resources.displayMetrics.density
    private val mono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = 11 * dp }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = 40 * dp }
    private val dash = DashPathEffect(floatArrayOf(6 * dp, 5 * dp), 0f)
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val start = SystemClock.elapsedRealtime()
    private val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 45) }.getOrNull()
    private var lastPing = 0L
    private val tmp4 = FloatArray(4)
    private val vp = FloatArray(16)
    var bottomInset = 0f

    private val boot = listOf(
        "SIGINT//3D  BIOS v1.0",
        "INIT RF FRONTEND ........ OK",
        "802.11 RECEIVER .......... OK",
        "SPATIAL TRACKING ......... %s",
        "VOXEL MATRIX 0.18 m ...... OK",
        "LOADING VISION MODULES ... OK",
        "> SWEEP THE AREA SLOWLY",
    )

    override fun onDraw(c: Canvas) {
        val t = (SystemClock.elapsedRealtime() - start) / 1000f
        val mode = state.mode
        val col = mode.hud
        val acc = mode.accent
        val w = width.toFloat(); val h = height.toFloat() - bottomInset

        if (t < 3.2f) { drawBoot(c, t, col); postInvalidateOnAnimation(); return }

        drawFrame(c, w, h, col, mode, t)
        if (state.viewMode == ViewMode.SCOPE) {
            drawFusionPanel(c, w, h, col, acc)
        } else {
            drawReticle(c, w / 2, h * 0.42f, col, mode, t)
            drawTelemetry(c, col, acc, t)
            drawApList(c, w, col, acc)
            drawTarget(c, w, h, col, acc, t)
            drawTracker(c, w, h, col, acc, t)
        }
        drawMotionBanner(c, w, t)
        if (mode == VisionMode.T800 || mode == VisionMode.NOSTROMO) drawDataStream(c, w, h, col, t)
        drawWarnings(c, w, h, t)
        postInvalidateOnAnimation()
    }

    // ---- pieces ---------------------------------------------------------------

    private fun drawBoot(c: Canvas, t: Float, col: Int) {
        c.drawColor(Color.argb(235, 0, 0, 0))
        text.color = col; text.textSize = 13 * dp
        val lines = (t / 0.4f).toInt().coerceAtMost(boot.size)
        for (i in 0 until lines) {
            var s = boot[i]
            if (s.contains("%s")) s = s.format(if (state.arAvailable) "ARCORE 6DOF" else "INERTIAL")
            c.drawText(s, 24 * dp, 120 * dp + i * 22 * dp, text)
        }
        if ((t * 3).toInt() % 2 == 0) c.drawText("_", 24 * dp, 120 * dp + lines * 22 * dp, text)
        text.textSize = 11 * dp
    }

    private fun drawFrame(c: Canvas, w: Float, h: Float, col: Int, mode: VisionMode, t: Float) {
        stroke.color = col; stroke.alpha = 200; stroke.pathEffect = null
        val m = 12 * dp; val l = 28 * dp
        val top = 30 * dp
        c.drawLine(m, top, m + l, top, stroke); c.drawLine(m, top, m, top + l, stroke)
        c.drawLine(w - m, top, w - m - l, top, stroke); c.drawLine(w - m, top, w - m, top + l, stroke)
        c.drawLine(m, h - m, m + l, h - m, stroke); c.drawLine(m, h - m, m, h - m - l, stroke)
        c.drawLine(w - m, h - m, w - m - l, h - m, stroke); c.drawLine(w - m, h - m, w - m, h - m - l, stroke)

        text.color = col; text.alpha = 255; text.textAlign = Paint.Align.LEFT
        text.textSize = 15 * dp
        c.drawText(mode.title, m + 8 * dp, top + 22 * dp, text)
        text.textSize = 10 * dp; text.alpha = 190
        c.drawText(mode.subtitle + "  //  " + state.viewMode.label, m + 8 * dp, top + 36 * dp, text)
        drawSources(c, m + 8 * dp, top + 50 * dp, col)
        text.textAlign = Paint.Align.RIGHT
        c.drawText(clock.format(Date()), w - m - 8 * dp, top + 22 * dp, text)
        c.drawText(String.format(Locale.US, "%.0f FPS", state.fps), w - m - 8 * dp, top + 36 * dp, text)
        text.textAlign = Paint.Align.LEFT; text.alpha = 255; text.textSize = 11 * dp

        // recording indicator
        if (state.scanning && (t * 2).toInt() % 2 == 0) {
            fill.color = Color.rgb(255, 40, 40)
            c.drawCircle(w / 2 - 30 * dp, top + 17 * dp, 4 * dp, fill)
        }
        text.textAlign = Paint.Align.CENTER
        text.color = col
        c.drawText(if (state.scanning) "REC" else "HOLD", w / 2, top + 21 * dp, text)
        text.textAlign = Paint.Align.LEFT
    }

    private fun drawReticle(c: Canvas, cx: Float, cy: Float, col: Int, mode: VisionMode, t: Float) {
        if (state.viewMode == ViewMode.ORBIT) return
        stroke.color = col; stroke.alpha = 170; stroke.pathEffect = null
        val r = 26 * dp
        when (mode) {
            VisionMode.T800 -> {
                c.drawRect(cx - r, cy - r, cx + r, cy + r, stroke)
                c.drawLine(cx - r * 1.8f, cy, cx - r * 0.4f, cy, stroke); c.drawLine(cx + r * 0.4f, cy, cx + r * 1.8f, cy, stroke)
                c.drawLine(cx, cy - r * 1.8f, cx, cy - r * 0.4f, stroke); c.drawLine(cx, cy + r * 0.4f, cx, cy + r * 1.8f, stroke)
            }
            VisionMode.OCP -> {
                c.drawCircle(cx, cy, r, stroke)
                stroke.pathEffect = dash; c.drawCircle(cx, cy, r * 1.7f, stroke); stroke.pathEffect = null
                c.drawLine(cx - 6 * dp, cy, cx + 6 * dp, cy, stroke); c.drawLine(cx, cy - 6 * dp, cx, cy + 6 * dp, stroke)
            }
            VisionMode.NOSTROMO -> {
                c.drawLine(cx - r, cy, cx + r, cy, stroke); c.drawLine(cx, cy - r, cx, cy + r, stroke)
            }
            else -> {
                c.save(); c.rotate(t * 30f, cx, cy)
                val p = Path()
                for (k in 0 until 3) {
                    val a0 = Math.toRadians((k * 120.0 + 10)).toFloat(); val a1 = Math.toRadians((k * 120.0 + 100)).toFloat()
                    p.reset(); p.addArc(RectF(cx - r, cy - r, cx + r, cy + r), Math.toDegrees(a0.toDouble()).toFloat(),
                        Math.toDegrees((a1 - a0).toDouble()).toFloat())
                    c.drawPath(p, stroke)
                }
                c.restore()
                fill.color = col; c.drawCircle(cx, cy, 2.5f * dp, fill)
            }
        }
    }

    private fun drawTelemetry(c: Canvas, col: Int, acc: Int, t: Float) {
        val x = 22 * dp; var y = 110 * dp
        val rssi = state.selectedRssi()
        text.color = col; text.alpha = 200
        c.drawText("TARGET  " + state.selectedSsid().ifEmpty { "<hidden>" }.take(18), x, y, text)
        y += 14 * dp
        val tag = if (state.selected != null && state.selected == state.linkBssid) "LINKED" else "PASSIVE"
        c.drawText((state.selected ?: "NO TARGET") + "  " + tag, x, y, text)
        y += 44 * dp
        big.color = acc
        c.drawText(if (rssi > -127) "$rssi" else "---", x, y, big)
        text.alpha = 255
        c.drawText("dBm", x + big.measureText(if (rssi > -127) "$rssi" else "---") + 6 * dp, y, text)
        y += 10 * dp
        // quality bar
        val q = SignalField.normalize(rssi.toFloat())
        val bw = 150 * dp
        stroke.color = col; stroke.alpha = 150
        c.drawRect(x, y, x + bw, y + 7 * dp, stroke)
        fill.color = acc
        val segs = 20
        for (k in 0 until (q * segs).toInt()) {
            val sx = x + 2 * dp + k * (bw - 4 * dp) / segs
            c.drawRect(sx, y + 2 * dp, sx + (bw - 4 * dp) / segs - 2 * dp, y + 5 * dp, fill)
        }
        y += 20 * dp
        drawSparkline(c, x, y, bw, 36 * dp, col, acc)
        y += 52 * dp
        val f = state.selectedField()
        text.color = col; text.alpha = 190
        val range = if (rssi > -127) String.format(Locale.US, "%.1f m", SignalField.distanceFor(rssi)) else "--"
        c.drawText("EST RANGE  $range", x, y, text); y += 14 * dp
        c.drawText("VOXELS     ${f?.cellCount ?: 0}", x, y, text); y += 14 * dp
        c.drawText("SAMPLES    ${f?.samples ?: 0}", x, y, text); y += 14 * dp
        if (f != null && f.samples > 0) { c.drawText("SPAN   ${f.minRssi}..${f.maxRssi} dBm", x, y, text); y += 14 * dp }
        val p = state.userPos
        c.drawText(String.format(Locale.US, "POS %+.2f %+.2f %+.2f", p[0], p[1], p[2]), x, y, text); y += 14 * dp
        c.drawText("TRK  " + state.tracking.take(26), x, y, text)
        if (state.linkSpeed > 0 && state.selected == state.linkBssid) {
            y += 14 * dp; c.drawText("LINK ${state.linkSpeed} Mbps  ${state.linkFreq} MHz", x, y, text)
        }
        text.alpha = 255
    }

    private fun drawSparkline(c: Canvas, x: Float, y: Float, w: Float, h: Float, col: Int, acc: Int) {
        stroke.color = col; stroke.alpha = 60
        c.drawRect(x, y, x + w, y + h, stroke)
        val n = state.history.size
        val head = state.historyHead
        val count = min(head, n)
        if (count < 2) return
        val p = Path()
        for (k in 0 until count) {
            val v = state.history[(head - count + k).mod(n)]
            val px = x + w * k / (n - 1)
            val py = y + h - SignalField.normalize(v) * h
            if (k == 0) p.moveTo(px, py) else p.lineTo(px, py)
        }
        stroke.color = acc; stroke.alpha = 230
        c.drawPath(p, stroke)
    }

    private fun drawApList(c: Canvas, w: Float, col: Int, acc: Int) {
        val aps = state.aps
        val x = w - 178 * dp; var y = 104 * dp
        text.color = col; text.alpha = 200
        c.drawText("NETWORKS ${aps.size}  SCAN#${state.scanCount}", x, y, text)
        y += 8 * dp
        for (ap in aps.take(6)) {
            val sel = ap.bssid == state.selected
            val boxH = 40 * dp
            stroke.color = if (sel) acc else col; stroke.alpha = if (sel) 255 else 90
            fill.color = Color.BLACK; fill.alpha = 110
            c.drawRect(x - 6 * dp, y, w - 16 * dp, y + boxH, fill)
            c.drawRect(x - 6 * dp, y, w - 16 * dp, y + boxH, stroke)
            if (sel) { fill.color = acc; fill.alpha = 255; c.drawRect(x - 6 * dp, y, x - 2 * dp, y + boxH, fill) }
            text.color = if (sel) acc else col; text.alpha = 255
            c.drawText(ap.ssid.ifEmpty { "<hidden>" }.take(16), x, y + 13 * dp, text)
            text.alpha = 170; text.textSize = 9 * dp
            c.drawText("${ap.bssid}", x, y + 24 * dp, text)
            c.drawText("CH${ap.channel} ${ap.band} ${ap.security}  ${ap.level}dBm", x, y + 35 * dp, text)
            text.textSize = 11 * dp
            // mini bars
            val q = SignalField.normalize(ap.level.toFloat())
            for (b in 0 until 4) {
                fill.color = if (q > b / 4f) acc else col; fill.alpha = if (q > b / 4f) 255 else 50
                val bx = w - 40 * dp + b * 5 * dp
                c.drawRect(bx, y + 14 * dp - (b + 1) * 3 * dp, bx + 3 * dp, y + 14 * dp, fill)
            }
            y += boxH + 4 * dp
        }
        text.alpha = 255
    }

    /** Project the estimated emitter into screen space and lock onto it. */
    private fun drawTarget(c: Canvas, w: Float, h: Float, col: Int, acc: Int, t: Float) {
        val src = state.selectedField()?.source ?: return
        Matrix.multiplyMM(vp, 0, state.renderProj, 0, state.renderView, 0)
        val v = floatArrayOf(src[0], src[1], src[2], 1f)
        Matrix.multiplyMV(tmp4, 0, vp, 0, v, 0)
        val behind = tmp4[3] <= 0f
        var sx = (tmp4[0] / tmp4[3] * 0.5f + 0.5f) * width
        var sy = (1f - (tmp4[1] / tmp4[3] * 0.5f + 0.5f)) * height
        val dx = src[0] - state.userPos[0]; val dy = src[1] - state.userPos[1]; val dz = src[2] - state.userPos[2]
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        val onScreen = !behind && sx in 0f..w && sy in 0f..h
        if (onScreen) {
            val s = (34 * dp + 6 * dp * sin(t * 6f))
            stroke.color = acc; stroke.alpha = 255; stroke.pathEffect = null
            val k = s * 0.45f
            c.drawLine(sx - s, sy - s, sx - s + k, sy - s, stroke); c.drawLine(sx - s, sy - s, sx - s, sy - s + k, stroke)
            c.drawLine(sx + s, sy - s, sx + s - k, sy - s, stroke); c.drawLine(sx + s, sy - s, sx + s, sy - s + k, stroke)
            c.drawLine(sx - s, sy + s, sx - s + k, sy + s, stroke); c.drawLine(sx - s, sy + s, sx - s, sy + s - k, stroke)
            c.drawLine(sx + s, sy + s, sx + s - k, sy + s, stroke); c.drawLine(sx + s, sy + s, sx + s, sy + s - k, stroke)
            fill.color = acc; c.drawCircle(sx, sy, 3 * dp, fill)
            text.color = acc
            val label = when (state.mode) {
                VisionMode.T800 -> "TARGET ACQUIRED"
                VisionMode.OCP -> "SUSPECT DEVICE"
                VisionMode.NOSTROMO -> "MOVEMENT"
                else -> "SOURCE LOCATED"
            }
            c.drawText(label, sx + s + 6 * dp, sy - s + 10 * dp, text)
            text.color = col
            c.drawText(String.format(Locale.US, "%.1f m  PEAK %.0f dBm", dist, src[3]), sx + s + 6 * dp, sy - s + 24 * dp, text)
            c.drawText(state.selectedSsid().take(16), sx + s + 6 * dp, sy - s + 38 * dp, text)
        } else {
            // edge arrow pointing toward the source
            if (behind) { sx = w - sx; sy = h - sy }
            val cx = w / 2; val cy = h / 2
            val ang = atan2(sy - cy, sx - cx)
            val ex = cx + cos(ang) * (w / 2 - 40 * dp)
            val ey = cy + sin(ang) * (h / 2 - 80 * dp)
            c.save(); c.translate(ex, ey); c.rotate(Math.toDegrees(ang.toDouble()).toFloat())
            val p = Path().apply { moveTo(16 * dp, 0f); lineTo(-6 * dp, -10 * dp); lineTo(-6 * dp, 10 * dp); close() }
            fill.color = acc; fill.alpha = (160 + 95 * sin(t * 8f)).toInt().coerceIn(0, 255)
            c.drawPath(p, fill); c.restore(); fill.alpha = 255
            text.color = acc; text.textAlign = Paint.Align.CENTER
            c.drawText(String.format(Locale.US, "%.1f m", dist), ex, ey + 26 * dp, text)
            text.textAlign = Paint.Align.LEFT
        }
    }

    /** Motion-tracker fan: the source and the strongest voxels relative to your heading. */
    private fun drawTracker(c: Canvas, w: Float, h: Float, col: Int, acc: Int, t: Float) {
        val cx = w / 2; val cy = h - 14 * dp
        val r = min(w * 0.36f, 150 * dp)
        val rect = RectF(cx - r, cy - r, cx + r, cy + r)
        fill.color = Color.BLACK; fill.alpha = 120
        c.drawArc(rect, 210f, 120f, true, fill)
        stroke.color = col; stroke.alpha = 140; stroke.pathEffect = null
        c.drawArc(rect, 210f, 120f, true, stroke)
        stroke.alpha = 60
        for (k in 1..3) {
            val rr = r * k / 4f
            c.drawArc(RectF(cx - rr, cy - rr, cx + rr, cy + rr), 210f, 120f, false, stroke)
        }
        // sweep
        val sweep = 210f + ((t * 0.7f) % 1f) * 120f
        stroke.color = acc; stroke.alpha = 200
        val sa = Math.toRadians(sweep.toDouble())
        c.drawLine(cx, cy, cx + cos(sa).toFloat() * r, cy + sin(sa).toFloat() * r, stroke)

        val range = 6f
        val fx = state.userFwd[0]; val fz = state.userFwd[2]
        val fl = sqrt(fx * fx + fz * fz).takeIf { it > 1e-3f } ?: return
        val hx = fx / fl; val hz = fz / fl
        fun toTracker(wx: Float, wz: Float): FloatArray? {
            val dx = wx - state.userPos[0]; val dz = wz - state.userPos[2]
            val fwd = dx * hx + dz * hz
            val right = dx * -hz + dz * hx
            val d = sqrt(dx * dx + dz * dz)
            if (d > range) return null
            val px = cx + right / range * r
            val py = cy - fwd / range * r
            return floatArrayOf(px, py, d)
        }
        val f = state.selectedField()
        if (f != null) {
            val cells = f.cellsCopy()
            fill.color = acc
            for (cell in cells) {
                val v = SignalField.normalize(cell.avg)
                if (v < 0.55f) continue
                val p = toTracker((cell.ix + 0.5f) * f.voxel, (cell.iz + 0.5f) * f.voxel) ?: continue
                fill.alpha = (v * 140).toInt()
                c.drawCircle(p[0], p[1], 1.6f * dp, fill)
            }
        }
        val now = SystemClock.elapsedRealtime()
        for (l in state.engine.activeLinks(now).take(16)) {
            if (!l.moving(now)) continue
            val s2 = state.fields.get(l.id)?.source ?: continue
            val p = toTracker(s2[0], s2[2]) ?: continue
            fill.color = Color.rgb(255, 50, 30); fill.alpha = 230
            c.drawCircle(p[0], p[1], 4 * dp + 2 * dp * sin(t * 14f), fill)
        }
        var nearest = -1f
        val src = f?.source
        if (src != null) {
            val p = toTracker(src[0], src[2])
            if (p != null) {
                nearest = p[2]
                fill.color = acc; fill.alpha = 255
                val pulse = 5 * dp + 3 * dp * sin(t * 9f)
                c.drawCircle(p[0], p[1], pulse, fill)
                stroke.color = acc; stroke.alpha = 120
                c.drawCircle(p[0], p[1], pulse * 2.2f, stroke)
            }
        }
        text.color = acc; text.textAlign = Paint.Align.CENTER; text.textSize = 18 * dp
        val readout = if (nearest >= 0) String.format(Locale.US, "%04.1f", nearest) else "--.-"
        c.drawText(readout, cx, cy - r - 8 * dp, text)
        text.textSize = 9 * dp; text.color = col
        c.drawText("RANGE m", cx, cy - r + 6 * dp, text)
        text.textSize = 11 * dp; text.textAlign = Paint.Align.LEFT

        // audio ping: faster and higher when the signal is stronger
        if (state.sound && state.scanning) {
            val q = SignalField.normalize(state.selectedRssi().toFloat())
            if (q > 0f) {
                val interval = (1400 - q * 1150).toLong()
                val now = SystemClock.elapsedRealtime()
                if (now - lastPing > interval) {
                    lastPing = now
                    tone?.startTone(if (q > 0.7f) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP, 60)
                }
            }
        }
    }

    private fun drawDataStream(c: Canvas, w: Float, h: Float, col: Int, t: Float) {
        text.color = col; text.alpha = 110; text.textSize = 9 * dp
        val x = w - 70 * dp
        val base = (t * 6).toInt()
        val y0 = h * 0.52f
        for (k in 0 until 12) {
            val seed = (base + k) * 2654435761L
            val s = String.format(Locale.US, "%04X %04X", (seed ushr 8) and 0xFFFF, (seed ushr 24) and 0xFFFF)
            c.drawText(s, x, y0 + k * 11 * dp, text)
        }
        text.alpha = 255; text.textSize = 11 * dp
    }

    private fun drawWarnings(c: Canvas, w: Float, h: Float, t: Float) {
        val msgs = ArrayList<String>()
        if (state.locationOff) msgs += "LOCATION SERVICES OFF: SCAN BLIND"
        if (!state.trackingOk) msgs += "TRACKING: " + state.tracking
        if (state.throttled) msgs += "OS SCAN THROTTLE ACTIVE"
        if (state.linkBssid == null) msgs += "NO WIFI LINK: PASSIVE SCAN ONLY"
        if (msgs.isEmpty()) return
        if ((t * 2).toInt() % 2 == 1 && msgs.size == 1 && state.throttled) return
        text.textAlign = Paint.Align.CENTER; text.color = Color.rgb(255, 60, 40)
        var y = h * 0.62f
        for (m in msgs) { c.drawText("[ $m ]", w / 2, y, text); y += 15 * dp }
        text.textAlign = Paint.Align.LEFT
    }

    private fun drawSources(c: Canvas, x: Float, y: Float, col: Int) {
        val now = SystemClock.elapsedRealtime()
        val e = state.engine
        fun dot(on: Boolean) = if (on) "\u25CF" else "\u25CB"
        val wifiOn = state.linkBssid != null || state.aps.isNotEmpty()
        val bleOn = state.bleStatus == "LIVE"
        val espOn = e.links.values.any { it.kind == com.wifiscan.hud.fusion.FusionEngine.Kind.CSI && now - it.lastSeen < 3000 }
        val s = "WIFI${dot(wifiOn)}  BLE${dot(bleOn)}${if (bleOn) state.bleDevices else ""}  ESP32${dot(espOn)}  SIM${dot(state.simOn)}"
        text.color = col; text.alpha = 170; text.textSize = 9 * dp
        c.drawText(s, x, y, text)
        text.alpha = 255; text.textSize = 11 * dp
    }

    private fun drawMotionBanner(c: Canvas, w: Float, t: Float) {
        val l = state.engine.movingLink() ?: return
        if ((t * 4).toInt() % 2 == 1) return
        val y = 96 * dp
        val label = "MOVEMENT  ${l.kind.tag} ${l.label.take(14)}  " +
            String.format(Locale.US, "%.1fx", l.score / l.detector.threshold)
        text.textSize = 12 * dp; text.textAlign = Paint.Align.CENTER
        val tw = text.measureText(label) + 24 * dp
        fill.color = Color.rgb(200, 20, 10); fill.alpha = 200
        c.drawRect(w / 2 - tw / 2, y - 14 * dp, w / 2 + tw / 2, y + 5 * dp, fill)
        text.color = Color.WHITE
        c.drawText(label, w / 2, y, text)
        text.textSize = 11 * dp; text.textAlign = Paint.Align.LEFT
    }

    /** wifi-3d-fusion's realtime detector, one row per link. */
    private fun drawFusionPanel(c: Canvas, w: Float, h: Float, col: Int, acc: Int) {
        val e = state.engine
        val now = SystemClock.elapsedRealtime()
        val x = 22 * dp; var y = 118 * dp
        text.color = acc; text.textSize = 12 * dp
        c.drawText("MOVEMENT DETECTOR  //  WIFI-3D-FUSION", x, y, text); y += 15 * dp
        text.textSize = 10 * dp; text.color = col; text.alpha = 190
        val sens = arrayOf("LOW", "MED", "HIGH")[e.sensitivity]
        val scopeSrc = if (e.hasCsi(now)) "CSI " + (e.links[e.wfSource]?.label ?: e.wfSource)
            else "RSSI MATRIX (${e.activeLinks(now).count { it.kind != com.wifiscan.hud.fusion.FusionEngine.Kind.CSI }} links)"
        c.drawText("SCOPE  $scopeSrc".take(46), x, y, text); y += 13 * dp
        c.drawText(String.format(Locale.US, "SENS %s   WINDOW 3.0 s   ACTIVITY %.2fx", sens, e.activity(now)), x, y, text); y += 13 * dp
        val ip = state.localIp.ifEmpty { "<phone ip>" }
        c.drawText("ESP32 CSI -> udp://$ip:5566   rx ${state.esp32Packets}", x, y, text); y += 13 * dp
        state.esp32Error?.let { text.color = Color.rgb(255, 80, 60); c.drawText("UDP: $it".take(46), x, y, text); y += 13 * dp; text.color = col }
        y += 8 * dp
        text.alpha = 255
        for (l in e.activeLinks(now).take(9)) {
            val ratio = l.score / l.detector.threshold
            val moving = l.moving(now)
            text.color = if (moving) Color.rgb(255, 70, 50) else col
            text.textSize = 10 * dp
            c.drawText(String.format(Locale.US, "%-4s %-16s %4d", l.kind.tag, l.label.take(16), l.rssi), x, y, text)
            // ratio bar: threshold marked at 1x
            val bx = w - 150 * dp; val bw = 110 * dp
            stroke.color = col; stroke.alpha = 80
            c.drawRect(bx, y - 8 * dp, bx + bw, y, stroke)
            fill.color = if (moving) Color.rgb(255, 50, 30) else acc
            c.drawRect(bx, y - 8 * dp, bx + bw * min(ratio / 2f, 1f), y, fill)
            stroke.color = Color.WHITE; stroke.alpha = 200
            c.drawLine(bx + bw / 2, y - 10 * dp, bx + bw / 2, y + 2 * dp, stroke)
            text.textSize = 9 * dp
            c.drawText(if (moving) "MOTION" else "${l.events}", bx + bw + 4 * dp, y, text)
            y += 17 * dp
        }
        text.color = col; text.alpha = 150; text.textSize = 9 * dp
        c.drawText("bar = windowed amplitude variance / threshold   | = trigger", x, h - 24 * dp, text)
        text.alpha = 255; text.textSize = 11 * dp
    }

    fun onMotion() {
        if (state.sound) tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 120)
    }

    fun release() { tone?.release() }

    @Suppress("unused") private fun clamp(v: Float) = max(0f, min(1f, abs(v)))
}
