package vn.luotbangmat

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class GazeService : AccessibilityService(), LifecycleOwner {

    companion object {
        const val START = "vn.luotbangmat.START"
        const val STOP = "vn.luotbangmat.STOP"
        private const val GREEN = 0xFF4ADE80.toInt()
        private const val BLUE = 0xFF60A5FA.toInt()
        private const val GREY = 0xFF9CA3AF.toInt()
        private const val AMBER = 0xFFFBBF24.toInt()

        /** Chỉ dùng trên luồng chính. */
        var running = false
            private set
        var connected = false
            private set
        /** Khi khác null, số đo được chuyển cho màn hiệu chỉnh và không phát lệnh nào. */
        var calibrationListener: ((FaceSample?) -> Unit)? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    private lateinit var wm: WindowManager
    private var executor: ExecutorService? = null
    private var tracker: FaceTracker? = null
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var engine: GestureEngine? = null
    @Volatile private var frameGap = 60L

    private var dot: View? = null
    private var cursor: View? = null
    private lateinit var cursorLp: WindowManager.LayoutParams

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!running) return
            if (i.action == Intent.ACTION_SCREEN_OFF) stopCamera()
            else if (executor == null) startCamera()
        }
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        registry.currentState = Lifecycle.State.RESUMED
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_USER_PRESENT) }
        ContextCompat.registerReceiver(this, screen, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onServiceConnected() { connected = true }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == START) {
            try {
                goForeground()
            } catch (e: RuntimeException) {
                Log.e("Gaze", "startForeground", e)
                toast("Hãy mở app rồi bấm Bắt đầu lại")
                stopSelf()
                return START_NOT_STICKY
            }
            if (connected) begin() else end()
        } else {
            end()
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("gaze", "Đang theo dõi ánh mắt", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, GazeService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(this, "gaze")
            .setSmallIcon(R.drawable.ic_status)
            .setContentTitle("Lướt Bằng Mắt đang bật")
            .setContentText("Camera trước đang hoạt động")
            .setContentIntent(open)
            .addAction(0, "Tắt", stop)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0
        ServiceCompat.startForeground(this, 1, n, type)
    }

    private fun begin() {
        // Luôn dựng lại bộ nhận cử chỉ để lấy hiệu chỉnh và cài đặt mới nhất.
        engine = Store.calibration(this)?.let { GestureEngine(it, Store.tuning(this)) }
        if (running) { render(true); return }
        running = true
        addOverlays()
        startCamera()
    }

    private fun end() {
        running = false
        stopCamera()
        removeOverlays()
        engine = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---- Camera ----

    @Suppress("DEPRECATION")
    private fun startCamera() {
        val ex = Executors.newSingleThreadExecutor()
        executor = ex
        val t = FaceTracker(applicationContext, { frameGap },
            onSample = { s -> main.post { if (executor === ex) onSample(s) } },
            onError = { e ->
                Log.e("Gaze", "tracker", e)
                main.post { if (executor === ex) { toast("Lỗi nhận diện: ${e.message}"); end() } }
            })
        tracker = t
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (executor !== ex) return@addListener
            try {
                val p = future.get()
                provider = p
                val a = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setTargetRotation(wm.defaultDisplay.rotation)
                    .build()
                a.setAnalyzer(ex, t)
                analysis = a
                p.unbindAll()
                p.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, a)
            } catch (e: Exception) {
                Log.e("Gaze", "camera", e)
                toast("Không mở được camera trước")
                end()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopCamera() {
        analysis?.clearAnalyzer()
        analysis = null
        provider?.unbindAll()
        provider = null
        val t = tracker
        tracker = null
        executor?.let { ex ->
            ex.execute { t?.close() }
            ex.shutdown()
        }
        executor = null
    }

    @Suppress("DEPRECATION")
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        analysis?.targetRotation = wm.defaultDisplay.rotation
    }

    // ---- Lệnh ----

    private fun onSample(s: FaceSample?) {
        calibrationListener?.let { it(s); return }
        val e = engine ?: return
        if (s == null) { e.faceLost(); render(false); return }
        val action = e.update(s)
        frameGap = if (e.paused) 150L else 60L
        render(true)
        when (action) {
            Action.NEXT -> swipe(0.72f, 0.28f)
            Action.PREV -> swipe(0.28f, 0.72f)
            Action.TAP -> tap(e.cursorX, e.cursorY)
            Action.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            Action.PAUSE -> toast("Tạm dừng. Nhắm mắt 2 giây để bật lại")
            Action.RESUME -> toast("Đã bật lại")
            Action.MODE -> toast(if (e.cursorMode) "Chế độ con trỏ" else "Chế độ lướt")
            null -> {}
        }
    }

    @Suppress("DEPRECATION")
    private fun screenSize() = Point().also { wm.defaultDisplay.getRealSize(it) }

    private fun swipe(from: Float, to: Float) {
        val p = screenSize()
        val path = Path().apply {
            moveTo(p.x * 0.5f, p.y * from)
            lineTo(p.x * 0.5f, p.y * to)
        }
        send(path, 220)
    }

    private fun tap(x: Float, y: Float) {
        val p = screenSize()
        val path = Path().apply {
            moveTo((x * p.x).coerceIn(1f, p.x - 2f), (y * p.y).coerceIn(1f, p.y - 2f))
        }
        send(path, 60)
    }

    private fun send(path: Path, ms: Long) {
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms))
            .build()
        dispatchGesture(g, null, null)
    }

    // ---- Chấm trạng thái và con trỏ ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun circle(fill: Int) = View(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke(dp(2), 0xFFFFFFFF.toInt())
        }
    }

    private fun lp(size: Int, extra: Int) = WindowManager.LayoutParams(
        size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or extra,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun addOverlays() {
        val d = circle(GREY).apply {
            contentDescription = "Tạm dừng hoặc bật lại Lướt Bằng Mắt"
            setOnClickListener { engine?.togglePause(); render(true) }
        }
        wm.addView(d, lp(dp(22), 0).apply { x = dp(6); y = dp(90) })
        dot = d
        cursorLp = lp(dp(28), WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        val c = circle(0x9960A5FA.toInt()).apply { visibility = View.GONE }
        wm.addView(c, cursorLp)
        cursor = c
    }

    private fun removeOverlays() {
        dot?.let { wm.removeView(it) }
        cursor?.let { wm.removeView(it) }
        dot = null
        cursor = null
    }

    /** Xanh lá: lướt. Xanh dương: con trỏ. Vàng: không thấy mặt. Xám: tạm dừng. */
    private fun render(face: Boolean) {
        val e = engine ?: return
        val d = dot ?: return
        val color = when {
            e.paused -> GREY
            !face -> AMBER
            e.cursorMode -> BLUE
            else -> GREEN
        }
        (d.background as GradientDrawable).setColor(color)
        d.keepScreenOn = face && !e.paused

        val c = cursor ?: return
        val show = e.cursorMode && !e.paused
        c.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            val p = screenSize()
            cursorLp.x = (e.cursorX * p.x).toInt() - cursorLp.width / 2
            cursorLp.y = (e.cursorY * p.y).toInt() - cursorLp.height / 2
            wm.updateViewLayout(c, cursorLp)
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onUnbind(intent: Intent?): Boolean {
        connected = false
        if (running) end()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        connected = false
        if (running) end()
        unregisterReceiver(screen)
        registry.currentState = Lifecycle.State.DESTROYED
        super.onDestroy()
    }
}
