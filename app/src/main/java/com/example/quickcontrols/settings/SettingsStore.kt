package com.example.quickcontrols.settings

import android.content.Context
import android.content.SharedPreferences

/** Display mode for the control UI. Exactly one is active at a time. */
enum class Mode(val key: String) {
    BUTTON("button"),
    SIDEBAR("sidebar"),
    FLOAT("float");

    companion object {
        fun from(key: String?): Mode = entries.firstOrNull { it.key == key } ?: BUTTON
    }
}

/**
 * A calibrated bubble position, stored as a fraction of screen width/height rather than
 * raw pixels so the same calibration still lands in the right place across densities and
 * screen sizes.
 */
data class FloatPosition(val xFraction: Float, val yFraction: Float)

/** Screen edge the sidebar handle docks to. */
enum class Edge(val key: String) {
    LEFT("left"),
    RIGHT("right");

    companion object {
        fun from(key: String?): Edge = entries.firstOrNull { it.key == key } ?: RIGHT
    }
}

/**
 * Thin typed wrapper over SharedPreferences. Both the settings UI and the accessibility
 * service read and write through this; the service also listens for changes so edits
 * take effect without restarting anything.
 */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var mode: Mode
        get() = Mode.from(prefs.getString(KEY_MODE, Mode.BUTTON.key))
        set(value) = prefs.edit().putString(KEY_MODE, value.key).apply()

    var autoHide: Boolean
        get() = prefs.getBoolean(KEY_AUTO_HIDE, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_HIDE, value).apply()

    var autoHideMillis: Long
        get() = prefs.getLong(KEY_AUTO_HIDE_MS, DEFAULT_AUTO_HIDE_MS)
        set(value) = prefs.edit().putLong(KEY_AUTO_HIDE_MS, value).apply()

    var sidebarDraggable: Boolean
        get() = prefs.getBoolean(KEY_SIDEBAR_DRAGGABLE, true)
        set(value) = prefs.edit().putBoolean(KEY_SIDEBAR_DRAGGABLE, value).apply()

    var sidebarEdge: Edge
        get() = Edge.from(prefs.getString(KEY_SIDEBAR_EDGE, Edge.RIGHT.key))
        set(value) = prefs.edit().putString(KEY_SIDEBAR_EDGE, value.key).apply()

    /** Vertical handle position in pixels, or -1 for "vertically centred". */
    var sidebarY: Int
        get() = prefs.getInt(KEY_SIDEBAR_Y, -1)
        set(value) = prefs.edit().putInt(KEY_SIDEBAR_Y, value).apply()

    var brightnessStepPercent: Int
        get() = prefs.getInt(KEY_BRIGHTNESS_STEP, DEFAULT_BRIGHTNESS_STEP)
        set(value) = prefs.edit().putInt(KEY_BRIGHTNESS_STEP, value).apply()

    /** Package names where the control UI stays hidden. */
    var hiddenApps: Set<String>
        get() = prefs.getStringSet(KEY_HIDDEN_APPS, emptySet()) ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_HIDDEN_APPS, HashSet(value)).apply()

    /**
     * True while the calibration overlay is on screen, so the service can get the live
     * bubble out of the way instead of it fighting the calibration preview.
     */
    var calibrating: Boolean
        get() = prefs.getBoolean(KEY_CALIBRATING, false)
        set(value) = prefs.edit().putBoolean(KEY_CALIBRATING, value).apply()

    /** Returns the calibrated bubble position for the orientation, or null if unset. */
    fun floatPosition(landscape: Boolean): FloatPosition? {
        val xKey = if (landscape) KEY_FLOAT_X_LANDSCAPE else KEY_FLOAT_X_PORTRAIT
        val yKey = if (landscape) KEY_FLOAT_Y_LANDSCAPE else KEY_FLOAT_Y_PORTRAIT
        val x = prefs.getFloat(xKey, UNCALIBRATED)
        val y = prefs.getFloat(yKey, UNCALIBRATED)
        return if (x < 0f || y < 0f) null else FloatPosition(x, y)
    }

    fun setFloatPosition(landscape: Boolean, xFraction: Float, yFraction: Float) {
        val xKey = if (landscape) KEY_FLOAT_X_LANDSCAPE else KEY_FLOAT_X_PORTRAIT
        val yKey = if (landscape) KEY_FLOAT_Y_LANDSCAPE else KEY_FLOAT_Y_PORTRAIT
        prefs.edit()
            .putFloat(xKey, xFraction.coerceIn(0f, 1f))
            .putFloat(yKey, yFraction.coerceIn(0f, 1f))
            .apply()
    }

    fun clearFloatPosition(landscape: Boolean) {
        val xKey = if (landscape) KEY_FLOAT_X_LANDSCAPE else KEY_FLOAT_X_PORTRAIT
        val yKey = if (landscape) KEY_FLOAT_Y_LANDSCAPE else KEY_FLOAT_Y_PORTRAIT
        prefs.edit().remove(xKey).remove(yKey).apply()
    }

    fun addHiddenApps(packages: Collection<String>) {
        hiddenApps = hiddenApps + packages
    }

    fun removeHiddenApp(packageName: String) {
        hiddenApps = hiddenApps - packageName
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        const val FILE = "quick_controls_prefs"

        const val KEY_MODE = "mode"
        const val KEY_AUTO_HIDE = "auto_hide"
        const val KEY_AUTO_HIDE_MS = "auto_hide_ms"
        const val KEY_SIDEBAR_DRAGGABLE = "sidebar_draggable"
        const val KEY_SIDEBAR_EDGE = "sidebar_edge"
        const val KEY_SIDEBAR_Y = "sidebar_y"
        const val KEY_BRIGHTNESS_STEP = "brightness_step"
        const val KEY_HIDDEN_APPS = "hidden_apps"

        const val KEY_CALIBRATING = "calibrating"
        const val KEY_FLOAT_X_PORTRAIT = "float_x_portrait"
        const val KEY_FLOAT_Y_PORTRAIT = "float_y_portrait"
        const val KEY_FLOAT_X_LANDSCAPE = "float_x_landscape"
        const val KEY_FLOAT_Y_LANDSCAPE = "float_y_landscape"

        private const val UNCALIBRATED = -1f

        const val DEFAULT_AUTO_HIDE_MS = 5_000L
        const val DEFAULT_BRIGHTNESS_STEP = 7

        /** Timeout options offered in the settings spinner, in milliseconds. */
        val AUTO_HIDE_OPTIONS = longArrayOf(3_000L, 5_000L, 10_000L, 15_000L)
    }
}
