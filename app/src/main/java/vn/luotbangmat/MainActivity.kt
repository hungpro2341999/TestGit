package vn.luotbangmat

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private lateinit var root: LinearLayout
    private lateinit var camera: Button
    private lateinit var access: Button
    private lateinit var calibrate: Button
    private lateinit var start: Button

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.CAMERA] == false &&
            !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) openAppInfo()
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(20)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply { addView(root, MATCH_PARENT, WRAP_CONTENT) })

        text("Lướt Bằng Mắt", 28f)
        text("Làm lần lượt từ trên xuống.", 16f)
        camera = button { ask.launch(permissions()) }
        access = button { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        text("Nếu máy báo \"Cài đặt bị hạn chế\": bấm nút dưới, chọn dấu ⋮ ở góc trên, chọn \"Cho phép cài đặt bị hạn chế\", rồi quay lại bước 2.", 14f)
        button { openAppInfo() }.text = "Mở thông tin ứng dụng"
        calibrate = button { startActivity(Intent(this, CalibrationActivity::class.java)) }
        start = button {
            if (GazeService.running) startService(service(GazeService.STOP))
            else ContextCompat.startForegroundService(this, service(GazeService.START))
            root.postDelayed({ refresh() }, 400)
        }

        text("Cử chỉ", 20f)
        text(
            "• Nhìn xuống dưới mép máy: bài tiếp theo\n" +
                "• Nhìn lên trên mép máy: bài trước\n" +
                "• Há miệng 1 giây: quay lại\n" +
                "• Nhắm mắt 2 giây: tạm dừng hoặc bật lại\n" +
                "• Chu môi 1 giây: đổi sang con trỏ hoặc về lướt\n\n" +
                "Ở chế độ con trỏ: xoay đầu để di chuyển, nhướng mày để chạm, đưa con trỏ sát mép trên hoặc dưới để cuộn.\n\n" +
                "Chấm nổi: xanh lá là lướt, xanh dương là con trỏ, vàng là không thấy mặt, xám là tạm dừng. Chạm vào chấm cũng tạm dừng được.", 16f
        )

        text("Tinh chỉnh (có tác dụng ở lần Bắt đầu sau)", 20f)
        slider("Độ nhạy ánh mắt", "sense")
        slider("Thời gian phải nhìn giữ", "dwell")
        slider("Tốc độ con trỏ", "speed")
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val cam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val acc = GazeService.connected
        val cal = Store.calibration(this) != null
        camera.text = if (cam) "1. Camera: đã cho phép" else "1. Cho phép camera"
        camera.isEnabled = !cam
        access.text = if (acc) "2. Hỗ trợ tiếp cận: đã bật" else "2. Bật trong Hỗ trợ tiếp cận"
        calibrate.text = if (cal) "3. Hiệu chỉnh lại mắt" else "3. Hiệu chỉnh mắt"
        calibrate.isEnabled = cam && acc
        start.text = if (GazeService.running) "Tắt" else "4. Bắt đầu"
        start.isEnabled = cam && acc && cal
    }

    private fun permissions() =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)
        else arrayOf(Manifest.permission.CAMERA)

    private fun service(action: String) = Intent(this, GazeService::class.java).setAction(action)

    private fun openAppInfo() = startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float) = root.addView(TextView(this).apply {
        text = s
        textSize = size
        setTextColor(Color.WHITE)
        setPadding(0, dp(10), 0, dp(6))
    })

    private fun button(click: () -> Unit) = Button(this).apply {
        isAllCaps = false
        textSize = 17f
        minHeight = dp(56)
        setOnClickListener { click() }
        root.addView(this, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun slider(label: String, key: String) {
        text(label, 16f)
        root.addView(SeekBar(this).apply {
            max = 100
            progress = Store.slider(this@MainActivity, key)
            contentDescription = label
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) {
                    if (user) Store.slider(this@MainActivity, key, v)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }, MATCH_PARENT, WRAP_CONTENT)
    }
}
