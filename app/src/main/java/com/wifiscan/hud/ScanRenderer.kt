package com.wifiscan.hud

import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class ScanRenderer(private val state: AppState, private val sensors: SensorPose) : GLSurfaceView.Renderer {

    @Volatile var session: Session? = null
    @Volatile private var geometryDirty = true

    private var bgProg = 0
    private var pointProg = 0
    private var lineProg = 0
    private var camTex = 0
    private var width = 1
    private var height = 1

    private val ndc = floatBuf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val uv = floatBuf(FloatArray(8))
    private var uvReady = false
    private val texel = floatArrayOf(1f / 640f, 1f / 480f)

    private val camWorld = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val view = FloatArray(16)
    private val proj = FloatArray(16)
    private val arProj = FloatArray(16)
    private val vp = FloatArray(16)

    private var pointBuf: FloatBuffer = floatBuf(FloatArray(4))
    private var pointCount = 0
    private var pointVersion = -1
    private var pointField: String? = null
    private var lineBuf: FloatBuffer = floatBuf(FloatArray(3 * 4096))

    private val t0 = SystemClock.elapsedRealtime()
    private var frames = 0
    private var fpsT = 0L

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        camTex = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        bgProg = Shaders.program(Shaders.BG_VS, Shaders.BG_FS)
        pointProg = Shaders.program(Shaders.POINT_VS, Shaders.POINT_FS)
        lineProg = Shaders.program(Shaders.LINE_VS, Shaders.LINE_FS)
        pointVersion = -1
        uvReady = false
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w; height = h
        state.viewW = w; state.viewH = h
        GLES20.glViewport(0, 0, w, h)
        geometryDirty = true
    }

    fun onSessionChanged() { geometryDirty = true; uvReady = false }

    override fun onDrawFrame(gl: GL10?) {
        val time = (SystemClock.elapsedRealtime() - t0) / 1000f
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        countFps()

        // 1. Pose
        var cameraFrameOk = false
        val s = session
        if (s != null) {
            try {
                s.setCameraTextureName(camTex)
                if (geometryDirty) { s.setDisplayGeometry(Surface.ROTATION_0, width, height); geometryDirty = false }
                val frame = s.update()
                if (frame.hasDisplayGeometryChanged() || !uvReady) {
                    ndc.position(0); uv.position(0)
                    frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndc,
                        Coordinates2d.TEXTURE_NORMALIZED, uv)
                    uvReady = true
                }
                val cam = frame.camera
                val dims = cam.textureIntrinsics.imageDimensions
                if (dims[0] > 0) { texel[0] = 1f / dims[0]; texel[1] = 1f / dims[1] }
                cameraFrameOk = frame.timestamp != 0L
                if (cam.trackingState == TrackingState.TRACKING) {
                    cam.displayOrientedPose.toMatrix(camWorld, 0)
                    cam.getProjectionMatrix(arProj, 0, 0.05f, 100f)
                    state.trackingOk = true
                    state.tracking = "6DOF LOCK"
                } else {
                    state.trackingOk = false
                    state.tracking = if (cam.trackingState == TrackingState.PAUSED)
                        "ACQUIRING: " + cam.trackingFailureReason.name.replace('_', ' ') else "LOST"
                }
            } catch (e: Exception) {
                Log.w("ScanRenderer", "ARCore frame failed", e)
                state.trackingOk = false
                state.tracking = "AR FAULT"
            }
        } else {
            sensors.camWorld(camWorld)
            state.trackingOk = sensors.hasRotation
            state.tracking = if (sensors.hasRotation) "INERTIAL / ${sensors.steps} STEPS" else "NO SENSORS"
        }

        state.userPos[0] = camWorld[12]; state.userPos[1] = camWorld[13]; state.userPos[2] = camWorld[14]
        state.userFwd[0] = -camWorld[8]; state.userFwd[1] = -camWorld[9]; state.userFwd[2] = -camWorld[10]
        if (state.trackingOk && state.scanning) state.addPathPoint(camWorld[12], camWorld[13], camWorld[14])

        val aspect = width.toFloat() / height
        val mode = state.mode
        val field = state.selectedField()
        val src = field?.source

        // 2. View
        if (state.viewMode == ViewMode.SCOPE) {
            val yaw = state.orbitYaw; val pitch = state.orbitPitch.coerceIn(0.15f, 1.3f); val d = state.orbitDist.coerceIn(2.5f, 8f)
            Matrix.setLookAtM(view, 0, d * cos(pitch) * sin(yaw), d * sin(pitch), d * cos(pitch) * cos(yaw), 0f, -0.3f, 0f, 0f, 1f, 0f)
            Matrix.perspectiveM(proj, 0, 55f, aspect, 0.05f, 100f)
            Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
            drawScope(mode, time)
            System.arraycopy(view, 0, state.renderView, 0, 16)
            System.arraycopy(proj, 0, state.renderProj, 0, 16)
            return
        }
        if (state.viewMode == ViewMode.FIRST_PERSON) {
            if (s != null && cameraFrameOk && uvReady) drawCamera(time, mode)
            Matrix.invertM(view, 0, camWorld, 0)
            if (s != null) System.arraycopy(arProj, 0, proj, 0, 16)
            else Matrix.perspectiveM(proj, 0, 62f, aspect, 0.05f, 100f)
            Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
            if (s == null) drawFloorGrid(mode, 0.25f)
        } else {
            val cx = src?.get(0) ?: camWorld[12]
            val cy = src?.get(1) ?: camWorld[13]
            val cz = src?.get(2) ?: camWorld[14]
            val yaw = state.orbitYaw; val pitch = state.orbitPitch; val d = state.orbitDist
            val ex = cx + d * cos(pitch) * sin(yaw)
            val ey = cy + d * sin(pitch)
            val ez = cz + d * cos(pitch) * cos(yaw)
            Matrix.setLookAtM(view, 0, ex, ey, ez, cx, cy, cz, 0f, 1f, 0f)
            Matrix.perspectiveM(proj, 0, 55f, aspect, 0.05f, 200f)
            Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
            drawFloorGrid(mode, 0.45f)
            drawUserFrustum(mode)
        }

        // 3. Signal space
        drawPath(mode)
        if (field != null) {
            drawPoints(field, mode, time, src)
            if (src != null) drawRipples(src, mode, time)
        }
        drawLinkBeams(mode)

        System.arraycopy(view, 0, state.renderView, 0, 16)
        System.arraycopy(proj, 0, state.renderProj, 0, 16)
    }

    private fun drawCamera(time: Float, mode: VisionMode) {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(bgProg)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(bgProg, "uTex"), 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(bgProg, "uTexel"), texel[0], texel[1])
        GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uTime"), time)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uMode"), mode.shaderId.toFloat())
        GLES20.glUniform2f(GLES20.glGetUniformLocation(bgProg, "uRes"), width.toFloat(), height.toFloat())
        val aPos = GLES20.glGetAttribLocation(bgProg, "aPos")
        val aUv = GLES20.glGetAttribLocation(bgProg, "aUv")
        ndc.position(0); uv.position(0)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, ndc)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, uv)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
    }

    private fun drawPoints(field: SignalField, mode: VisionMode, time: Float, src: FloatArray?) {
        if (field.bssid != pointField || field.version != pointVersion) {
            val data = field.snapshot()
            pointCount = data.size / 4
            if (pointBuf.capacity() < data.size) pointBuf = floatBuf(FloatArray(data.size * 2))
            pointBuf.clear(); pointBuf.put(data); pointBuf.flip()
            pointVersion = field.version
            pointField = field.bssid
        }
        if (pointCount == 0) return
        val scale = proj[5] * height * 0.5f * SignalField.VOXEL * 1.6f
        drawPointBuffer(pointBuf, pointCount, scale, if (state.viewMode == ViewMode.ORBIT) 1.0f else 0.8f, src, mode, time)
    }

    private fun drawPointBuffer(buf: FloatBuffer, count: Int, scale: Float, gain: Float, src: FloatArray?,
                                mode: VisionMode, time: Float) {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE) // additive glow
        GLES20.glUseProgram(pointProg)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(pointProg, "uMVP"), 1, false, vp, 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(pointProg, "uScale"), scale)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(pointProg, "uTime"), time)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(pointProg, "uGain"), gain)
        if (src != null) GLES20.glUniform4f(GLES20.glGetUniformLocation(pointProg, "uSrc"), src[0], src[1], src[2], 1f)
        else GLES20.glUniform4f(GLES20.glGetUniformLocation(pointProg, "uSrc"), 0f, 0f, 0f, 0f)
        GLES20.glUniform3fv(GLES20.glGetUniformLocation(pointProg, "uLow"), 1, mode.low, 0)
        GLES20.glUniform3fv(GLES20.glGetUniformLocation(pointProg, "uMid"), 1, mode.mid, 0)
        GLES20.glUniform3fv(GLES20.glGetUniformLocation(pointProg, "uHigh"), 1, mode.high, 0)
        val aPos = GLES20.glGetAttribLocation(pointProg, "aPos")
        val aVal = GLES20.glGetAttribLocation(pointProg, "aVal")
        buf.position(0)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 16, buf)
        buf.position(3)
        GLES20.glVertexAttribPointer(aVal, 1, GLES20.GL_FLOAT, false, 16, buf)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aVal)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, count)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aVal)
    }

    private fun drawLines(data: FloatArray, count: Int, glMode: Int, r: Float, g: Float, b: Float, a: Float) {
        if (count < 2) return
        if (lineBuf.capacity() < count * 3) lineBuf = floatBuf(FloatArray(count * 3 * 2))
        lineBuf.clear(); lineBuf.put(data, 0, count * 3); lineBuf.flip()
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(lineProg)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(lineProg, "uMVP"), 1, false, vp, 0)
        GLES20.glUniform4f(GLES20.glGetUniformLocation(lineProg, "uColor"), r, g, b, a)
        val aPos = GLES20.glGetAttribLocation(lineProg, "aPos")
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, lineBuf)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glLineWidth(2f)
        GLES20.glDrawArrays(glMode, 0, count)
        GLES20.glDisableVertexAttribArray(aPos)
    }

    private fun accent(mode: VisionMode): FloatArray {
        val c = mode.hud
        return floatArrayOf(((c shr 16) and 0xFF) / 255f, ((c shr 8) and 0xFF) / 255f, (c and 0xFF) / 255f)
    }

    private fun drawPath(mode: VisionMode) {
        val p = state.pathCopy()
        val c = accent(mode)
        drawLines(p, p.size / 3, GLES20.GL_LINE_STRIP, c[0], c[1], c[2], 0.45f)
    }

    private fun drawFloorGrid(mode: VisionMode, alpha: Float) =
        drawFloorGridAt(mode, alpha, Math.round(camWorld[12]).toFloat(), Math.round(camWorld[14]).toFloat(), FLOOR_Y)

    private fun drawFloorGridAt(mode: VisionMode, alpha: Float, cx: Float, cz: Float, floorY: Float) {
        val n = 10
        val data = FloatArray((n * 2 + 1) * 4 * 3)
        var i = 0
        for (k in -n..n) {
            val o = k.toFloat()
            data[i++] = cx - n; data[i++] = floorY; data[i++] = cz + o
            data[i++] = cx + n; data[i++] = floorY; data[i++] = cz + o
            data[i++] = cx + o; data[i++] = floorY; data[i++] = cz - n
            data[i++] = cx + o; data[i++] = floorY; data[i++] = cz + n
        }
        val c = accent(mode)
        drawLines(data, i / 3, GLES20.GL_LINES, c[0], c[1], c[2], alpha * 0.35f)
    }

    private fun drawUserFrustum(mode: VisionMode) {
        val local = floatArrayOf(
            0f, 0f, 0f, 1f, -0.12f, 0.2f, -0.3f, 1f, 0.12f, 0.2f, -0.3f, 1f,
            0.12f, -0.2f, -0.3f, 1f, -0.12f, -0.2f, -0.3f, 1f,
        )
        val w = FloatArray(15)
        val tmp = FloatArray(4)
        for (k in 0 until 5) {
            Matrix.multiplyMV(tmp, 0, camWorld, 0, local, k * 4)
            w[k * 3] = tmp[0]; w[k * 3 + 1] = tmp[1]; w[k * 3 + 2] = tmp[2]
        }
        val idx = intArrayOf(0, 1, 0, 2, 0, 3, 0, 4, 1, 2, 2, 3, 3, 4, 4, 1)
        val data = FloatArray(idx.size * 3)
        for (k in idx.indices) { data[k * 3] = w[idx[k] * 3]; data[k * 3 + 1] = w[idx[k] * 3 + 1]; data[k * 3 + 2] = w[idx[k] * 3 + 2] }
        val c = accent(mode)
        drawLines(data, idx.size, GLES20.GL_LINES, c[0], c[1], c[2], 0.95f)
        // drop line to the floor
        drawLines(floatArrayOf(camWorld[12], camWorld[13], camWorld[14], camWorld[12], FLOOR_Y, camWorld[14]),
            2, GLES20.GL_LINES, c[0], c[1], c[2], 0.4f)
    }

    /** Expanding rings around the estimated emitter: the "you can see the waves" moment. */
    private fun drawRipples(src: FloatArray, mode: VisionMode, time: Float) {
        val seg = 64
        val c = accent(mode)
        for (ring in 0 until 4) {
            val ph = ((time * 0.6f + ring / 4f) % 1f)
            val r = 0.1f + ph * 2.4f
            val data = FloatArray(seg * 3)
            for (k in 0 until seg) {
                val a = k * 6.2832f / seg
                data[k * 3] = src[0] + r * cos(a); data[k * 3 + 1] = src[1]; data[k * 3 + 2] = src[2] + r * sin(a)
            }
            drawLines(data, seg, GLES20.GL_LINE_LOOP, c[0], c[1], c[2], (1f - ph) * 0.7f)
        }
        // vertical beacon
        drawLines(floatArrayOf(src[0], FLOOR_Y, src[2], src[0], src[1] + 1.5f, src[2]),
            2, GLES20.GL_LINES, c[0], c[1], c[2], 0.8f)
    }

    // ---- wifi-3d-fusion scope ---------------------------------------------------

    private val rssiRows = ArrayDeque<FloatArray>()
    private var rssiCols: List<String> = emptyList()
    private var rssiRowT = 0L
    private var scopeBuf: FloatBuffer = floatBuf(FloatArray(4 * 64 * 48 + 4 * 800))
    private val groundSeed = FloatArray(800 * 2).also {
        val r = java.util.Random(7)
        for (k in 0 until 800) { it[k * 2] = sqrt(r.nextFloat()) * 2.4f; it[k * 2 + 1] = r.nextFloat() * 6.2832f }
    }

    /** RSSI of every live link, one row per 150 ms: the scope when no CSI source is present. */
    private fun rssiWaterfall(): Array<FloatArray> {
        val now = SystemClock.elapsedRealtime()
        if (now - rssiRowT > 150) {
            rssiRowT = now
            val live = state.engine.activeLinks(now).filter { it.kind != com.wifiscan.hud.fusion.FusionEngine.Kind.CSI }
            if (rssiCols.size < 32 || live.any { it.id !in rssiCols }) {
                val keep = rssiCols.filter { id -> live.any { it.id == id } }
                rssiCols = (keep + live.map { it.id }.filter { it !in keep }).take(32)
            }
            val row = FloatArray(rssiCols.size) { c ->
                state.engine.links[rssiCols[c]]?.let { SignalField.normalize(it.rssi.toFloat()) } ?: 0f
            }
            rssiRows.addFirst(row)
            while (rssiRows.size > 48) rssiRows.removeLast()
        }
        return rssiRows.toTypedArray()
    }

    private fun drawScope(mode: VisionMode, time: Float) {
        val engine = state.engine
        val rows = if (engine.hasCsi()) engine.waterfallCopy() else rssiWaterfall()
        scopeBuf.clear()
        var n = 0
        val nr = rows.size
        for (r in 0 until nr) {
            val row = rows[r]
            val nc = row.size
            if (nc == 0) continue
            for (c in 0 until nc) {
                val v = row[c]
                val x = if (nc == 1) 0f else (c / (nc - 1f) - 0.5f) * 2.6f
                val z = (0.5f - r / (max(nr, 2) - 1f)) * 2.6f
                scopeBuf.put(x); scopeBuf.put(-0.55f + v * 1.0f); scopeBuf.put(z); scopeBuf.put(v)
                n++
            }
        }
        // ground noise particles, rippling with overall activity
        val act = min(engine.activity() / 3f, 1f)
        for (k in 0 until 800) {
            val rr = groundSeed[k * 2]; val a = groundSeed[k * 2 + 1]
            val wave = sin(rr * 7f - time * 5f)
            scopeBuf.put(rr * cos(a)); scopeBuf.put(-0.8f + act * 0.12f * wave); scopeBuf.put(rr * sin(a))
            scopeBuf.put(0.12f + act * 0.5f * (0.5f + 0.5f * wave))
            n++
        }
        scopeBuf.flip()
        drawFloorGridAt(mode, 0.35f, 0f, 0f, -0.82f)
        val scale = proj[5] * height * 0.5f * 0.06f
        drawPointBuffer(scopeBuf, n, scale, 1.0f, null, mode, time)
    }

    /** Beam from the phone to each mapped emitter; it burns when its link sees motion. */
    private fun drawLinkBeams(mode: VisionMode) {
        val now = SystemClock.elapsedRealtime()
        val c = accent(mode)
        for (l in state.engine.activeLinks(now).take(12)) {
            val src = state.fields.get(l.id)?.source ?: continue
            val ratio = (l.score / l.detector.threshold).coerceIn(0f, 2f)
            if (ratio < 0.25f && !l.moving(now)) continue
            val data = floatArrayOf(camWorld[12], camWorld[13] - 0.15f, camWorld[14], src[0], src[1], src[2])
            if (l.moving(now)) drawLines(data, 2, GLES20.GL_LINES, 1f, 0.15f, 0.1f, 0.9f)
            else drawLines(data, 2, GLES20.GL_LINES, c[0], c[1], c[2], 0.15f + 0.3f * ratio)
        }
    }

    private fun countFps() {
        frames++
        val now = SystemClock.elapsedRealtime()
        if (now - fpsT > 1000) { state.fps = frames * 1000f / (now - fpsT); frames = 0; fpsT = now }
    }

    companion object {
        const val FLOOR_Y = -1.35f
        fun floatBuf(a: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }
        @Suppress("unused") fun len(x: Float, y: Float, z: Float) = sqrt(x * x + y * y + z * z)
    }
}
