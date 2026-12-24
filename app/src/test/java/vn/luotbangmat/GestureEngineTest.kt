package vn.luotbangmat

import org.junit.Assert.*
import org.junit.Test

class GestureEngineTest {
    private val cal = Calibration(-0.1f, 0.2f, -0.5f, 0.3f, 0.8f, 0.05f, 0f, 0.4f)
    private var t = 0L
    private val e = GestureEngine(cal, Tuning())

    /** Chạy một tư thế trong ms, 15 khung/giây, trả về các lệnh đã phát. */
    private fun run(
        ms: Long, v: Float = -0.1f, blink: Float = 0.05f, brow: Float = 0.05f,
        jaw: Float = 0f, pucker: Float = 0f, yaw: Float = 0f, pitch: Float = 0.4f,
    ): List<Action> {
        val end = t + ms
        val out = mutableListOf<Action>()
        while (t < end) {
            t += 66
            e.update(FaceSample(t, v, blink, brow, jaw, pucker, yaw, pitch))?.let { out += it }
        }
        return out
    }

    @Test fun lookDownScrollsOncePerLook() {
        assertEquals(emptyList<Action>(), run(1000))
        assertEquals(listOf(Action.NEXT), run(4000, v = -0.5f, blink = 0.3f))
        run(1000)
        assertEquals(listOf(Action.NEXT), run(1500, v = -0.5f, blink = 0.3f))
    }
    @Test fun lookUpGoesBack() { run(1000); assertEquals(listOf(Action.PREV), run(1500, v = 0.2f)) }
    @Test fun quickGlanceIgnored() { run(1000); assertTrue(run(350, v = -0.5f).isEmpty()); assertTrue(run(1000).isEmpty()) }
    @Test fun readingInsideScreenIgnored() { run(1000); assertTrue(run(5000, v = -0.3f).isEmpty()) }
    @Test fun blinksDoNothing() {
        repeat(20) { assertTrue(run(1500).isEmpty()); assertTrue(run(200, blink = 0.9f, v = -0.6f).isEmpty()) }
    }
    @Test fun blinkWhileLookingDownStillScrolls() {
        run(1000)
        val a = run(300, v = -0.5f) + run(150, v = -0.5f, blink = 0.9f) + run(600, v = -0.5f)
        assertEquals(listOf(Action.NEXT), a)
    }
    @Test fun longCloseTogglesPause() {
        run(500)
        assertEquals(listOf(Action.PAUSE), run(5000, blink = 0.9f))
        run(500)
        assertTrue(run(2000, v = -0.5f).isEmpty())
        assertEquals(listOf(Action.RESUME), run(2500, blink = 0.9f))
        run(1500)
        assertEquals(listOf(Action.NEXT), run(1500, v = -0.5f))
    }
    @Test fun openMouthIsBack() { run(500); assertEquals(listOf(Action.BACK), run(3000, jaw = 0.7f)) }
    @Test fun talkingIsIgnored() { repeat(10) { assertTrue((run(300, jaw = 0.7f) + run(300, jaw = 0.1f)).isEmpty()) } }
    @Test fun cursorMovesTapsAndScrolls() {
        run(500)
        assertEquals(listOf(Action.MODE), run(1300, pucker = 0.9f))
        run(1500, yaw = -0.1f, pitch = 0.45f)
        assertTrue(e.cursorX > 0.7f); assertTrue(e.cursorY > 0.6f)
        val x = e.cursorX
        assertEquals(listOf(Action.TAP), run(1500, yaw = -0.1f, pitch = 0.47f, brow = 0.7f))
        assertEquals(x, e.cursorX, 0.001f)
        run(1000)
        assertTrue(run(1500, pitch = 0.7f).contains(Action.NEXT))
    }
    @Test fun badCalibrationRejected() {
        assertNull(cal.problem())
        assertNotNull(cal.copy(upV = -0.08f).problem())
        assertNotNull(cal.copy(closedBlink = 0.35f).problem())
    }
}
