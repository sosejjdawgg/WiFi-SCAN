package com.wifiscan.hud

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.wifiscan.hud.fusion.BleSource
import com.wifiscan.hud.fusion.Esp32UdpSource
import com.wifiscan.hud.fusion.SimCsiSource
import android.os.Handler
import android.os.Looper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val state = AppState()
    private lateinit var sensors: SensorPose
    private lateinit var sampler: WifiSampler
    private lateinit var renderer: ScanRenderer
    private lateinit var glView: GLSurfaceView
    private lateinit var hud: HudView
    private val buttons = HashMap<String, TextView>()
    private var session: Session? = null
    private var installRequested = false
    private var arChecked = false
    private lateinit var ble: BleSource
    private lateinit var esp32: Esp32UdpSource
    private lateinit var sim: SimCsiSource
    private val ui = Handler(Looper.getMainLooper())
    private val statusTick = object : Runnable {
        override fun run() {
            state.bleStatus = ble.status
            state.bleDevices = ble.devices
            state.esp32Packets = esp32.packets
            state.esp32Error = esp32.error
            if (ble.status != "LIVE" && hasBlePerm()) ble.start() // BT may have been switched on
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensors = SensorPose(this)
        sampler = WifiSampler(this, state)
        renderer = ScanRenderer(state, sensors)
        ble = BleSource(this, state.engine, state)
        esp32 = Esp32UdpSource(state.engine)
        sim = SimCsiSource(state.engine)

        glView = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        hud = HudView(this, state)
        val root = FrameLayout(this)
        root.addView(glView)
        root.addView(hud)
        root.addView(buildControls(), FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)
        hud.bottomInset = 96 * resources.displayMetrics.density
        setupGestures()
        state.engine.onEvent = { hud.post { hud.onMotion() } }
        requestPerms()
    }

    // ---- controls -------------------------------------------------------------

    private fun buildControls(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(10))
            setBackgroundColor(Color.argb(170, 0, 0, 0))
        }
        val row1 = row(); val row2 = row()
        addBtn(row1, "MODE") { state.mode = state.mode.next(); refreshButtons() }
        addBtn(row1, "VIEW") { state.viewMode = state.viewMode.next(); refreshButtons() }
        addBtn(row1, "TARGET") { cycleTarget() }
        addBtn(row1, "SCAN") { state.scanning = !state.scanning; if (state.scanning) sampler.forceScan(); refreshButtons() }
        addBtn(row1, "SENS") { state.engine.sensitivity = (state.engine.sensitivity + 1) % 3; refreshButtons() }
        addBtn(row2, "SIM") {
            state.simOn = !state.simOn
            if (state.simOn) sim.start() else sim.stop()
            toast(if (state.simOn) "Simulated CSI on (demo data, not real sensing)" else "Simulator off")
            refreshButtons()
        }
        addBtn(row2, "SOUND") { state.sound = !state.sound; refreshButtons() }
        addBtn(row2, "PING") { sampler.forceScan(); toast("RF sweep requested") }
        addBtn(row2, "RESET") { state.reset(); sensors.reset(); toast("Voxel matrix purged") }
        addBtn(row2, "EXPORT") { export() }
        col.addView(row1); col.addView(row2)
        refreshButtons()
        return col
    }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    private fun addBtn(parent: LinearLayout, label: String, onClick: () -> Unit) {
        val tv = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 10f
            setPadding(dp(2), dp(9), dp(2), dp(9))
            isAllCaps = true
            setOnClickListener { onClick() }
        }
        parent.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(3), dp(3), dp(3), dp(3))
        })
        buttons[label] = tv
    }

    private fun refreshButtons() {
        val c = state.mode.hud
        for ((k, b) in buttons) {
            b.setTextColor(c)
            b.background = GradientDrawable().apply {
                setColor(Color.argb(60, Color.red(c), Color.green(c), Color.blue(c)))
                setStroke(dp(1), c)
                cornerRadius = dp(2).toFloat()
            }
            b.text = when (k) {
                "MODE" -> state.mode.title.take(9)
                "VIEW" -> when (state.viewMode) { ViewMode.FIRST_PERSON -> "AR VIEW"; ViewMode.ORBIT -> "ORBIT"; ViewMode.SCOPE -> "SCOPE" }
                "SENS" -> "SENS " + arrayOf("LO", "MED", "HI")[state.engine.sensitivity]
                "SIM" -> if (state.simOn) "SIM ON" else "SIM OFF"
                "SCAN" -> if (state.scanning) "■ HOLD" else "● SCAN"
                "SOUND" -> if (state.sound) "SND ON" else "SND OFF"
                else -> k
            }
        }
    }

    private fun cycleTarget() {
        val ids = LinkedHashSet<String>()
        state.linkBssid?.let { ids += it }
        state.aps.take(8).forEach { ids += it.bssid }
        state.engine.activeLinks().filter { it.kind == com.wifiscan.hud.fusion.FusionEngine.Kind.BLE }
            .sortedByDescending { it.rssi }.take(6).forEach { ids += it.id }
        if (ids.isEmpty()) { toast("No networks in range yet"); return }
        val list = ids.toList()
        val i = list.indexOf(state.selected)
        state.selected = list[(i + 1) % list.size]
        state.autoSelect = false
        state.history.fill(0f); state.historyHead = 0
        val name = state.engine.links[state.selected]?.label ?: state.selectedSsid()
        toast("Target: " + name.ifEmpty { state.selected ?: "" })
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                state.orbitDist = (state.orbitDist / d.scaleFactor).coerceIn(0.8f, 30f); return true
            }
        })
        var lx = 0f; var ly = 0f
        glView.setOnTouchListener { _, e ->
            if (state.viewMode == ViewMode.FIRST_PERSON) return@setOnTouchListener false
            scale.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y }
                MotionEvent.ACTION_MOVE -> if (e.pointerCount == 1 && !scale.isInProgress) {
                    state.orbitYaw -= (e.x - lx) * 0.008f
                    state.orbitPitch = (state.orbitPitch + (e.y - ly) * 0.006f).coerceIn(-0.2f, 1.45f)
                    lx = e.x; ly = e.y
                }
            }
            true
        }
    }

    // ---- export ----------------------------------------------------------------

    private fun export() {
        val all = state.fields.all()
        val events = state.engine.eventsCopy()
        if (all.isEmpty() && events.isEmpty()) { toast("Nothing scanned yet"); return }
        val sb = StringBuilder("x_m,y_m,z_m,rssi_avg_dbm,rssi_peak_dbm,samples,id,name\n")
        all.forEach { it.csvRows(sb) }
        val ev = StringBuilder("unix_ms,kind,link_id,label,score,threshold_ratio,phone_x,phone_y,phone_z\n")
        for (e in events) {
            val thr = state.engine.links[e.linkId]?.detector?.threshold ?: 1f
            ev.append(String.format(Locale.US, "%d,%s,%s,\"%s\",%.6f,%.2f,%.3f,%.3f,%.3f\n", e.wallMs, e.kind.tag,
                e.linkId, e.label.replace("\"", "'"), e.score, e.score / thr, e.x, e.y, e.z))
        }
        val dir = File(getExternalFilesDir(null), "scans").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val mapFile = File(dir, "wifi3d_map_$stamp.csv").apply { writeText(sb.toString()) }
        val evFile = File(dir, "wifi3d_motion_$stamp.csv").apply { writeText(ev.toString()) }
        val uris = arrayListOf(
            FileProvider.getUriForFile(this, "$packageName.files", mapFile),
            FileProvider.getUriForFile(this, "$packageName.files", evFile))
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/csv"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "wifi3d_$stamp")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Export 3D WiFi scan"))
    }

    // ---- permissions & lifecycle ----------------------------------------------

    private fun requestPerms() {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 29) perms += Manifest.permission.ACTIVITY_RECOGNITION
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.NEARBY_WIFI_DEVICES
        if (Build.VERSION.SDK_INT >= 31) { perms += Manifest.permission.BLUETOOTH_SCAN; perms += Manifest.permission.BLUETOOTH_CONNECT }
        val missing = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            toast("Location permission is required by Android to read WiFi scans")
        sampler.forceScan()
        if (hasBlePerm()) ble.start()
        // Camera may have just been granted: retry AR.
        if (session == null) { arChecked = false; installRequested = false; startAr() }
    }

    override fun onResume() {
        super.onResume()
        startAr()
        if (session == null) sensors.start()
        glView.onResume()
        sampler.start()
        esp32.start()
        if (state.simOn) sim.start()
        if (hasBlePerm()) ble.start()
        ui.post(statusTick)
    }

    private fun hasBlePerm(): Boolean =
        if (Build.VERSION.SDK_INT >= 31) checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        else checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun startAr() {
        if (session != null) {
            runCatching { session?.resume() }.onFailure { failAr("AR resume failed: ${it.message}") }
            return
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            state.arStatus = "NO CAMERA PERMISSION"; return
        }
        if (arChecked) return
        try {
            val avail = ArCoreApk.getInstance().checkAvailability(this)
            if (avail.isUnsupported) { failAr("ARCore unsupported: inertial mode"); return }
            when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> { installRequested = true; return }
                ArCoreApk.InstallStatus.INSTALLED -> {}
                null -> {}
            }
            val s = Session(this)
            val cfg = Config(s).apply {
                updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                focusMode = Config.FocusMode.AUTO
                planeFindingMode = Config.PlaneFindingMode.DISABLED
                lightEstimationMode = Config.LightEstimationMode.DISABLED
            }
            s.configure(cfg)
            s.resume()
            session = s
            arChecked = true
            state.arAvailable = true
            state.arStatus = "ARCORE 6DOF"
            sensors.stop()
            renderer.session = s
            renderer.onSessionChanged()
        } catch (e: Exception) {
            failAr("ARCore unavailable (${e.javaClass.simpleName}): inertial mode")
        }
    }

    private fun failAr(msg: String) {
        arChecked = true
        state.arAvailable = false
        state.arStatus = msg
        renderer.session = null
        session?.close(); session = null
        sensors.start()
        toast(msg)
    }

    override fun onPause() {
        super.onPause()
        sampler.stop()
        ui.removeCallbacks(statusTick)
        ble.stop()
        esp32.stop()
        sim.stop()
        glView.onPause()
        session?.pause()
        sensors.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        hud.release()
        renderer.session = null
        session?.close()
        session = null
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
