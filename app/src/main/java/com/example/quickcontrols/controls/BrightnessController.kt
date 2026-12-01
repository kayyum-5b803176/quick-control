package com.example.quickcontrols.controls

import android.content.Context
import android.provider.Settings

/**
 * Steps the system screen brightness up and down in fixed increments.
 *
 * Brightness lives in [Settings.System.SCREEN_BRIGHTNESS], which is guarded by the
 * special WRITE_SETTINGS permission. That permission cannot be requested with the normal
 * runtime-permission dialog: the user has to toggle it on a dedicated Settings screen,
 * which is why every write is gated behind [canWrite].
 */
class BrightnessController(private val context: Context) {

    /** True when the user has granted "Modify system settings" for this app. */
    fun canWrite(): Boolean = Settings.System.canWrite(context)

    /** Current brightness as 0..100, or -1 if it cannot be read. */
    fun currentPercent(): Int {
        val raw = Settings.System.getInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS,
            -1
        )
        return if (raw < 0) -1 else rawToPercent(raw)
    }

    /**
     * Adjusts brightness by [deltaPercent] (clamped to 0..100) and returns the new
     * percentage, or -1 when the write permission is missing.
     */
    fun step(deltaPercent: Int): Int {
        if (!canWrite()) return -1

        val current = currentPercent().let { if (it < 0) DEFAULT_PERCENT else it }
        val target = (current + deltaPercent).coerceIn(MIN_PERCENT, 100)

        // Adaptive brightness would immediately fight our manual value, so turn it off.
        disableAutoBrightness()

        return try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                percentToRaw(target)
            )
            target
        } catch (e: SecurityException) {
            -1
        }
    }

    private fun disableAutoBrightness() {
        try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
        } catch (e: SecurityException) {
            // Ignored: the brightness write below will fail loudly enough on its own.
        }
    }

    private fun rawToPercent(raw: Int): Int =
        ((raw.coerceIn(0, MAX_RAW) * 100f) / MAX_RAW).toInt().coerceIn(0, 100)

    private fun percentToRaw(percent: Int): Int =
        ((percent.coerceIn(0, 100) / 100f) * MAX_RAW).toInt().coerceIn(1, MAX_RAW)

    companion object {
        /**
         * The platform does not expose the per-device maximum backlight value publicly.
         * 255 is the AOSP default and is correct on the overwhelming majority of devices;
         * on the few that differ, the mapping is still monotonic so stepping still works.
         */
        private const val MAX_RAW = 255

        private const val MIN_PERCENT = 1
        private const val DEFAULT_PERCENT = 50
    }
}
