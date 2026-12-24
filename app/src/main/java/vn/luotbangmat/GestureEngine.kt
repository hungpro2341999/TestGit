package vn.luotbangmat

import kotlin.math.PI
import kotlin.math.abs

/** Số đo khuôn mặt của một khung hình. Không phụ thuộc Android để kiểm thử được. */
data class FaceSample(
    val tMs: Long,
    val vertical: Float, // dương = mắt nhìn lên, âm = nhìn xuống
    val blink: Float,
    val brow: Float,
    val jaw: Float,
    val pucker: Float,
    val yaw: Float,
    val pitch: Float,
)

data class Calibration(
    val centerV: Float, val upV: Float, val downV: Float,
    val downBlink: Float, val closedBlink: Float,
    val brow: Float, val yaw: Float, val pitch: Float,
) {
    /** null nếu dùng được, ngược lại là lý do để báo cho người dùng. */
    fun problem(): String? = when {
        upV - centerV < 0.06f -> "Chưa phân biệt được lúc nhìn lên"
        centerV - downV < 0.06f -> "Chưa phân biệt được lúc nhìn xuống"
        closedBlink - downBlink < 0.12f -> "Chưa phân biệt được lúc nhắm mắt"
        else -> null
    }
}

data class Tuning(
    val gazeFraction: Float = 0.65f, // phải nhìn xa bao nhiêu so với lúc hiệu chỉnh
    val dwellMs: Long = 600,
    val cursorSpeed: Float = 1f,
)

enum class Action { NEXT, PREV, TAP, BACK, PAUSE, RESUME, MODE }

/** Kích hoạt một lần khi tín hiệu giữ đủ lâu; phải thả ra mới kích hoạt lại. */
class Hold(private val ms: () -> Long) {
    private var since = -1L
    private var fired = false
    fun update(on: Boolean, off: Boolean, t: Long): Boolean {
        if (off) { reset(); return false }
        if (on && since < 0) since = t
        if (since >= 0 && !fired && t - since >= ms()) { fired = true; return true }
        return false
    }
    fun reset() { since = -1; fired = false }
}

class OneEuro(private val minCutoff: Float = 1.0f, private val beta: Float = 6f) {
    private var x = Float.NaN
    private var dx = 0f
    private var last = 0L
    private fun alpha(cut: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cut)
        return 1f / (1f + tau / dt)
    }
    fun filter(v: Float, t: Long): Float {
        if (x.isNaN() || t <= last) { if (x.isNaN()) { x = v; last = t }; return x }
        val dt = (t - last) / 1000f
        dx += alpha(1f, dt) * ((v - x) / dt - dx)
        x += alpha(minCutoff + beta * abs(dx), dt) * (v - x)
        last = t
        return x
    }
    fun reset() { x = Float.NaN; dx = 0f }
}

class GestureEngine(private val cal: Calibration, private val tune: Tuning) {
    var paused = false; private set
    var cursorMode = false; private set
    var cursorX = 0.5f; private set // 0..1 theo màn hình
    var cursorY = 0.5f; private set

    private val up = Hold { tune.dwellMs }
    private val down = Hold { tune.dwellMs }
    private val closed = Hold { 2000 }
    private val brow = Hold { 200 }
    private val jaw = Hold { 1000 }
    private val pucker = Hold { 1000 }
    private val fx = OneEuro()
    private val fy = OneEuro()
    private var closedSince = -1L
    private var openSince = -1L
    private var quietUntil = 0L
    private var edgeSince = -1L

    fun togglePause() { paused = !paused; resetHolds() }

    fun faceLost() { resetHolds(); closed.reset(); closedSince = -1; openSince = -1 }

    private fun resetHolds() {
        listOf(up, down, brow, jaw, pucker).forEach { it.reset() }
        edgeSince = -1
    }

    private fun fire(a: Action, t: Long): Action { quietUntil = t + 800; return a }

    fun update(s: FaceSample): Action? {
        val t = s.tMs
        val closedLevel = cal.downBlink + 0.55f * (cal.closedBlink - cal.downBlink)
        val isClosed = s.blink > closedLevel

        if (closed.update(isClosed, !isClosed, t)) {
            paused = !paused
            resetHolds()
            quietUntil = t + 800
            return if (paused) Action.PAUSE else Action.RESUME
        }
        if (isClosed) {
            if (closedSince < 0) closedSince = t
            openSince = -1
            // Chớp mắt ngắn thì giữ nguyên thời gian đang nhìn; nhắm lâu thì xoá.
            if (t - closedSince > 300) resetHolds()
            return null
        }
        closedSince = -1
        if (openSince < 0) openSince = t
        // Mắt vừa mở còn chuyển động, số đo chưa đáng tin.
        if (t - openSince < 120 || paused || t < quietUntil) return null

        if (jaw.update(s.jaw > 0.55f, s.jaw < 0.35f, t)) return fire(Action.BACK, t)
        if (pucker.update(s.pucker > 0.75f, s.pucker < 0.5f, t)) {
            cursorMode = !cursorMode
            resetHolds(); fx.reset(); fy.reset()
            return fire(Action.MODE, t)
        }
        return if (cursorMode) cursor(s, t) else gaze(s, t)
    }

    private fun gaze(s: FaceSample, t: Long): Action? {
        val upPart = (s.vertical - cal.centerV) / (cal.upV - cal.centerV)
        val downPart = (cal.centerV - s.vertical) / (cal.centerV - cal.downV)
        val f = tune.gazeFraction
        if (up.update(upPart > f, upPart < f * 0.6f, t)) return fire(Action.PREV, t)
        if (down.update(downPart > f, downPart < f * 0.6f, t)) return fire(Action.NEXT, t)
        return null
    }

    private fun cursor(s: FaceSample, t: Long): Action? {
        // Ảnh camera trước không lật gương nên quay phải làm yaw giảm.
        val yaw = fx.filter(s.yaw - cal.yaw, t)
        val pitch = fy.filter(s.pitch - cal.pitch, t)
        val browOn = s.brow - cal.brow > 0.35f
        // Giữ con trỏ đứng yên khi nhướng mày để chạm không bị lệch.
        if (s.brow - cal.brow < 0.15f) {
            cursorX = (0.5f - yaw * 2.5f * tune.cursorSpeed).coerceIn(0f, 1f)
            cursorY = (0.5f + pitch * 3.3f * tune.cursorSpeed).coerceIn(0f, 1f)
        }
        if (brow.update(browOn, s.brow - cal.brow < 0.2f, t)) return fire(Action.TAP, t)

        val atEdge = cursorY <= 0.02f || cursorY >= 0.98f
        if (!atEdge) { edgeSince = -1; return null }
        if (edgeSince < 0) edgeSince = t
        if (t - edgeSince >= 900) {
            edgeSince = -1
            return fire(if (cursorY > 0.5f) Action.NEXT else Action.PREV, t)
        }
        return null
    }
}

fun median(v: List<Float>): Float = v.sorted()[v.size / 2]

/** Bốn lần đo: nhìn giữa, nhìn lên, nhìn xuống, nhắm mắt. */
fun buildCalibration(
    center: List<FaceSample>, up: List<FaceSample>,
    down: List<FaceSample>, closed: List<FaceSample>,
) = Calibration(
    centerV = median(center.map { it.vertical }),
    upV = median(up.map { it.vertical }),
    downV = median(down.map { it.vertical }),
    downBlink = maxOf(median(center.map { it.blink }), median(down.map { it.blink })),
    closedBlink = median(closed.map { it.blink }),
    brow = median(center.map { it.brow }),
    yaw = median(center.map { it.yaw }),
    pitch = median(center.map { it.pitch }),
)
