package com.example.quickcontrols

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.example.quickcontrols.overlay.OverlayCoordinator
import com.example.quickcontrols.settings.SettingsStore

/**
 * The foundation of the app.
 *
 * Being a bound AccessibilityService is what legitimately grants three things this app
 * needs and would otherwise have to ask for separately:
 *
 *  1. Drawing TYPE_ACCESSIBILITY_OVERLAY windows, with no "display over other apps"
 *     permission.
 *  2. performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN), with no device-admin role.
 *  3. A callback when the system Accessibility Button is tapped.
 *
 * It also supplies the window and foreground-package signals used to get the panel out
 * of the way when the keyboard opens or a hidden app comes to the front.
 */
class QuickControlsService : AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    private val handler = Handler(Looper.getMainLooper())

    private lateinit var store: SettingsStore
    private lateinit var overlay: OverlayCoordinator

    private var foregroundPackage: String? = null
    private var imeVisible = false
    private var suppressed = false

    /** Coalesces rapid window/IME churn so the panel does not flicker during app switches. */
    private val suppressionRunnable = Runnable { applySuppression() }

    private val accessibilityButtonCallback =
        object : AccessibilityButtonController.AccessibilityButtonCallback() {
            override fun onClicked(controller: AccessibilityButtonController) {
                Log.d(TAG, "accessibility button onClicked")
                overlay.onAccessibilityButtonTapped()
            }

            override fun onAvailabilityChanged(
                controller: AccessibilityButtonController,
                available: Boolean
            ) {
                Log.d(TAG, "accessibility button availability changed: $available")
                if (!available) overlay.hidePanel()
            }
        }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "onServiceConnected")

        // The real, effective declaration is flagRequestAccessibilityButton inside
        // android:accessibilityFlags in accessibility_service_config.xml — required, not
        // optional, for any service targeting API 30+ (this one targets 34). The platform
        // ignores this runtime flag entirely for such services; it's set here only as a
        // harmless no-op fallback for the (currently impossible, since minSdk is 29) case
        // of targeting Q or below.
        try {
            serviceInfo = (serviceInfo ?: AccessibilityServiceInfo()).apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_ACCESSIBILITY_BUTTON
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set FLAG_REQUEST_ACCESSIBILITY_BUTTON", e)
        }

        store = SettingsStore(this)
        overlay = OverlayCoordinator(this, store, handler)
        overlay.start()

        store.registerListener(this)

        // flagRequestAccessibilityButton in the XML config's accessibilityFlags is what
        // makes this controller functional; registering here wires the tap to the panel.
        val isButtonAvailable = accessibilityButtonController.isAccessibilityButtonAvailable
        Log.d(TAG, "isAccessibilityButtonAvailable=$isButtonAvailable")
        accessibilityButtonController.registerAccessibilityButtonCallback(
            accessibilityButtonCallback,
            handler
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = e.packageName?.toString()
                if (!pkg.isNullOrEmpty() && pkg != packageName) {
                    foregroundPackage = pkg
                }
                scheduleSuppressionUpdate()
            }

            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> scheduleSuppressionUpdate()
        }
    }

    override fun onInterrupt() {
        // Nothing to interrupt: this service produces no spoken or haptic feedback.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        handler.removeCallbacksAndMessages(null)
        if (this::store.isInitialized) store.unregisterListener(this)
        if (this::overlay.isInitialized) overlay.stop()
        runCatching {
            accessibilityButtonController
                .unregisterAccessibilityButtonCallback(accessibilityButtonCallback)
        }
    }

    // ---------------------------------------------------------------- global actions

    /** Locks the screen. Requires no device-admin privileges when done from here. */
    fun lockScreen() {
        performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
    }

    /**
     * Synthesizes a tap at display coordinates [x], [y] so the float bubble can replay a
     * touch onto the app underneath it.
     *
     * Requires android:canPerformGestures="true" in the service config. Returns false if
     * the gesture could not be dispatched at all; [onFinished] runs on completion or
     * cancellation so the caller can restore the bubble's touchability.
     *
     * NOTE: the platform silently refuses to inject touches into windows marked
     * FLAG_SECURE (password fields, banking and DRM screens). Tap-through will do nothing
     * on those screens. That is an intentional OS security boundary, not a defect here,
     * and must not be "worked around".
     */
    fun dispatchTap(x: Float, y: Float, onFinished: () -> Unit): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, TAP_DURATION_MS)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onFinished()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.d(TAG, "dispatchTap cancelled (FLAG_SECURE window, or superseded)")
                onFinished()
            }
        }

        return try {
            dispatchGesture(gesture, callback, handler)
        } catch (e: Exception) {
            Log.e(TAG, "dispatchTap failed", e)
            false
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Log.d(TAG, "onConfigurationChanged: orientation=${newConfig.orientation}")
        if (this::overlay.isInitialized) overlay.onOrientationChanged()
    }

    // ------------------------------------------------------------------ suppression

    private fun scheduleSuppressionUpdate() {
        handler.removeCallbacks(suppressionRunnable)
        handler.postDelayed(suppressionRunnable, SUPPRESSION_DEBOUNCE_MS)
    }

    private fun applySuppression() {
        imeVisible = isImeWindowPresent()
        val hidden = foregroundPackage?.let { store.hiddenApps.contains(it) } ?: false
        val shouldSuppress = imeVisible || hidden
        Log.d(
            TAG,
            "applySuppression: ime=$imeVisible fg=$foregroundPackage hidden=$hidden " +
                "shouldSuppress=$shouldSuppress (was $suppressed)"
        )
        if (shouldSuppress == suppressed) return
        suppressed = shouldSuppress
        overlay.setSuppressed(shouldSuppress)
    }

    /**
     * Detects the on-screen keyboard by looking for an input-method window among the
     * currently active windows. Requires flagRetrieveInteractiveWindows in the config.
     */
    private fun isImeWindowPresent(): Boolean = try {
        windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    } catch (e: Exception) {
        Log.e(TAG, "isImeWindowPresent failed", e)
        false
    }

    // -------------------------------------------------------------- prefs listening

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        when (key) {
            // Position writes come from the user dragging the handle; rebuilding the
            // overlay in response would yank the view out from under their finger.
            SettingsStore.KEY_SIDEBAR_Y -> Unit

            SettingsStore.KEY_HIDDEN_APPS -> applySuppression()

            else -> overlay.applyMode()
        }
    }

    companion object {
        private const val TAG = "QuickControls"
        private const val SUPPRESSION_DEBOUNCE_MS = 200L
        private const val TAP_DURATION_MS = 50L
    }
}
