package vn.luotbangmat

import android.content.Context

object Store {
    private fun p(c: Context) = c.getSharedPreferences("gaze", Context.MODE_PRIVATE)

    fun calibration(c: Context): Calibration? {
        val v = p(c).getString("cal", null)?.split(",")?.mapNotNull { it.toFloatOrNull() } ?: return null
        if (v.size != 8) return null
        return Calibration(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7])
    }

    fun save(c: Context, k: Calibration) {
        val v = listOf(k.centerV, k.upV, k.downV, k.downBlink, k.closedBlink, k.brow, k.yaw, k.pitch)
        p(c).edit().putString("cal", v.joinToString(",")).apply()
    }

    fun slider(c: Context, key: String) = p(c).getInt(key, 50)
    fun slider(c: Context, key: String, v: Int) = p(c).edit().putInt(key, v).apply()

    fun tuning(c: Context) = Tuning(
        gazeFraction = 0.90f - 0.50f * slider(c, "sense") / 100f,
        dwellMs = 300L + 6L * slider(c, "dwell"),
        cursorSpeed = 0.5f + slider(c, "speed") / 100f,
    )
}
