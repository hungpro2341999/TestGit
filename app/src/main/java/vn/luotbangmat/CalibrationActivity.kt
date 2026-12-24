package vn.luotbangmat

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat

/** Bốn bước đo. Mỗi bước: chờ 1,5 giây để mắt ổn định rồi lấy 20 mẫu. */
class CalibrationActivity : ComponentActivity() {
    private class Step(val text: String, val gravity: Int)

    private val steps = listOf(
        Step("●\n\nGiữ yên đầu, nhìn vào chấm này", Gravity.CENTER),
        Step("▲\n\nChỉ đưa mắt lên, nhìn phía trên mép máy", Gravity.TOP or Gravity.CENTER_HORIZONTAL),
        Step("Chỉ đưa mắt xuống, nhìn phía dưới mép máy.\nMáy rung thì nhìn lại\n\n▼", Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL),
        Step("Nhắm mắt lại\n\nMở ra khi máy rung", Gravity.CENTER),
    )
    private lateinit var label: TextView
    private val taken = List(steps.size) { mutableListOf<FaceSample>() }
    private var index = 0
    private var readyAt = 0L
    private var wasRunning = false
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        label = TextView(this).apply {
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            text = "Đang mở camera…"
        }
        setContentView(FrameLayout(this).apply {
            setPadding(48, 48, 48, 48)
            addView(label, FrameLayout.LayoutParams(MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        })
    }

    override fun onStart() {
        super.onStart()
        wasRunning = GazeService.running
        restart()
        GazeService.calibrationListener = ::onSample
        ContextCompat.startForegroundService(this, intent(GazeService.START))
    }

    override fun onStop() {
        super.onStop()
        GazeService.calibrationListener = null
        // Đang bật từ trước thì nạp lại số đo mới, không thì tắt camera.
        startService(intent(if (wasRunning) GazeService.START else GazeService.STOP))
        if (!isFinishing) finish()
    }

    private fun intent(a: String) = Intent(this, GazeService::class.java).setAction(a)

    private fun restart() {
        taken.forEach { it.clear() }
        index = 0
        readyAt = 0
        done = false
    }

    private fun onSample(s: FaceSample?) {
        if (done) return
        val now = SystemClock.uptimeMillis()
        if (s == null) {
            label.text = "Không thấy khuôn mặt.\nĐưa máy ra trước mặt, chỗ đủ sáng"
            taken[index].clear()
            readyAt = 0
            return
        }
        if (readyAt == 0L) { show(); readyAt = now + 1500 }
        if (now < readyAt) return
        taken[index].add(s)
        if (taken[index].size < 20) return

        buzz()
        index++
        readyAt = 0
        if (index == steps.size) finishUp()
    }

    private fun show() {
        val step = steps[index]
        label.text = step.text
        (label.layoutParams as FrameLayout.LayoutParams).gravity = step.gravity
        label.requestLayout()
    }

    private fun finishUp() {
        done = true
        val c = buildCalibration(taken[0], taken[1], taken[2], taken[3])
        val problem = c.problem()
        (label.layoutParams as FrameLayout.LayoutParams).gravity = Gravity.CENTER
        label.requestLayout()
        if (problem == null) {
            Store.save(this, c)
            label.text = "Xong!\n\nChạm để quay về"
            label.setOnClickListener { finish() }
        } else {
            label.text = "$problem.\n\nThử chỗ sáng hơn và đưa mắt xa hơn.\nChạm để làm lại"
            label.setOnClickListener { label.setOnClickListener(null); restart() }
        }
    }

    @Suppress("DEPRECATION")
    private fun buzz() {
        (getSystemService(VIBRATOR_SERVICE) as Vibrator)
            .vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
