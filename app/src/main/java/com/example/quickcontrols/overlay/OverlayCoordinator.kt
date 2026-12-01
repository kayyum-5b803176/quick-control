package com.example.quickcontrols.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Point
import android.net.Uri
import android.os.Handler
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.view.ContextThemeWrapper
import com.example.quickcontrols.QuickControlsService
import com.example.quickcontrols.R
import com.example.quickcontrols.controls.BrightnessController
import com.example.quickcontrols.controls.TorchController
import com.example.quickcontrols.controls.VolumeController
import com.example.quickcontrols.settings.Edge
import com.example.quickcontrols.settings.Mode
import com.example.quickcontrols.settings.SettingsStore
import com.example.quickcontrols.util.ScreenUtils
import kotlin.math.hypot

/**
 * Owns every window this app puts on screen: the edge handle and the control panel.
 *
 * Both are TYPE_ACCESSIBILITY_OVERLAY windows added through WindowManager using the
 * accessibility service as their context. Neither is a dialog or an activity, so they
 * never take focus from, or pause, the app underneath.
 */
class OverlayCoordinator(
    private val service: QuickControlsService,
    private val store: SettingsStore,
    private val handler: Handler
) {

    private val themedContext: Context =
        ContextThemeWrapper(service, R.style.Theme_QuickControls_Overlay)

    private val windowManager: WindowManager =
        service.getSystemService(WindowManager::class.java)

    private val inflater: LayoutInflater = LayoutInflater.from(themedContext)

    private val brightness = BrightnessController(service)
    private val volume = VolumeController(service)
    private val torch = TorchController(service, handler)

    private val touchSlop = ViewConfiguration.get(service).scaledTouchSlop
    private val swipeThresholdPx = dp(SWIPE_THRESHOLD_DP)

    private var handleView: View? = null
    private var handleParams: WindowManager.LayoutParams? = null

    private var panelView: OutsideTouchFrameLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var suppressed = false
    private var lastOutsideDismissMs = 0L

    private val autoHideRunnable = Runnable { hidePanel() }

    // ------------------------------------------------------------------- lifecycle

    fun start() {
        Log.d(TAG, "start(): mode=${store.mode}")
        torch.onStateChanged = { on -> handler.post { updateTorchButton(on) } }
        torch.start()
        applyMode()
    }

    fun stop() {
        handler.removeCallbacks(autoHideRunnable)
        torch.onStateChanged = null
        torch.stop()
        hidePanel()
        removeHandle()
    }

    /** Rebuilds the on-screen furniture to match the currently selected mode. */
    fun applyMode() {
        hidePanel()
        removeHandle()
        removeBubble()
        if (suppressed) return
        // The calibration overlay draws its own preview bubble; a live one on top of it
        // would sit in the way of the exact spot the user is trying to tap.
        if (store.calibrating) return
        when (store.mode) {
            Mode.SIDEBAR -> addHandle()
            Mode.FLOAT -> addBubble()
            Mode.BUTTON -> Unit
        }
    }

    /**
     * Repositions the bubble to the coordinate pair calibrated for the new orientation,
     * with no user interaction. Other modes are rebuilt because their anchor (screen edge,
     * screen bottom) moves with the rotation too.
     */
    fun onOrientationChanged() {
        Log.d(TAG, "onOrientationChanged: mode=${store.mode}")
        hidePanel()
        if (store.mode == Mode.FLOAT && bubbleView != null) {
            val view = bubbleView ?: return
            val params = bubbleParams ?: return
            applyBubblePosition(params)
            try {
                windowManager.updateViewLayout(view, params)
                Log.d(TAG, "bubble repositioned to x=${params.x} y=${params.y}")
            } catch (e: Exception) {
                Log.e(TAG, "onOrientationChanged updateViewLayout failed", e)
            }
        } else {
            applyMode()
        }
    }

    /**
     * Called when the keyboard appears or a hidden app comes to the foreground.
     * Everything goes away and comes back as it was.
     */
    fun setSuppressed(value: Boolean) {
        if (suppressed == value) return
        suppressed = value
        if (value) {
            hidePanel()
            removeHandle()
            removeBubble()
        } else {
            applyMode()
        }
    }

    // ------------------------------------------------------------ button-mode entry

    fun onAccessibilityButtonTapped() {
        Log.d(TAG, "onAccessibilityButtonTapped: suppressed=$suppressed mode=${store.mode}")
        if (suppressed || store.mode != Mode.BUTTON) return
        if (panelView != null) hidePanel() else showPanel()
    }

    // ----------------------------------------------------------------- edge handle

    private fun addHandle() {
        if (handleView != null) return

        val view = inflater.inflate(R.layout.sidebar_handle, null)
        val screen = screenSize()
        val edge = store.sidebarEdge
        val handleHeight = dp(HANDLE_HEIGHT_DP)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (edge == Edge.LEFT) 0 else screen.x - dp(HANDLE_WIDTH_DP)
            y = store.sidebarY.takeIf { it >= 0 } ?: ((screen.y - handleHeight) / 2)
        }

        view.setOnTouchListener(HandleTouchListener(params))
        view.contentDescription = service.getString(R.string.handle_content_description)

        try {
            windowManager.addView(view, params)
            handleView = view
            handleParams = params
            Log.d(TAG, "addHandle: added at x=${params.x} y=${params.y}")
        } catch (e: Exception) {
            Log.e(TAG, "addHandle: windowManager.addView failed", e)
        }
    }

    private fun removeHandle() {
        handleView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                Log.e(TAG, "removeHandle: windowManager.removeView failed", e)
            }
        }
        handleView = null
        handleParams = null
    }

    /**
     * Handles three distinct gestures on the collapsed handle: tap to toggle the panel,
     * drag to reposition (if enabled), and a vertical swipe to open the panel — a bigger,
     * easier target than a precise tap on a thin edge strip, and the primary way to open
     * the panel on devices/skins that don't expose a usable system Accessibility Button.
     */
    private inner class HandleTouchListener(
        private val params: WindowManager.LayoutParams
    ) : View.OnTouchListener {

        private var downRawX = 0f
        private var downRawY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false
        private var swipeHandled = false

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    swipeHandled = false
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (swipeHandled) return true

                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY

                    // A clear vertical swipe wins over dragging, and works regardless of
                    // the drag-to-reposition setting — it's the primary open gesture.
                    if (!dragging &&
                        kotlin.math.abs(dy) > swipeThresholdPx &&
                        kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.5f
                    ) {
                        swipeHandled = true
                        Log.d(TAG, "handle swipe detected (dy=$dy), opening panel")
                        showPanel()
                        return true
                    }

                    if (!store.sidebarDraggable) return true

                    if (!dragging && hypot(dx, dy) > touchSlop) {
                        dragging = true
                        hidePanel()
                    }
                    if (dragging) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        try {
                            windowManager.updateViewLayout(view, params)
                        } catch (e: Exception) {
                            Log.e(TAG, "drag updateViewLayout failed", e)
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    when {
                        swipeHandled -> Unit
                        dragging -> snapToEdge(view, params)
                        else -> onHandleTapped()
                    }
                    dragging = false
                    swipeHandled = false
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) snapToEdge(view, params)
                    dragging = false
                    swipeHandled = false
                    return true
                }
            }
            return false
        }
    }

    private fun snapToEdge(view: View, params: WindowManager.LayoutParams) {
        val screen = screenSize()
        val width = if (view.width > 0) view.width else dp(HANDLE_WIDTH_DP)
        val height = if (view.height > 0) view.height else dp(HANDLE_HEIGHT_DP)

        val centreX = params.x + width / 2
        val edge = if (centreX < screen.x / 2) Edge.LEFT else Edge.RIGHT

        params.x = if (edge == Edge.LEFT) 0 else screen.x - width
        params.y = params.y.coerceIn(0, (screen.y - height).coerceAtLeast(0))

        try {
            windowManager.updateViewLayout(view, params)
        } catch (e: Exception) {
            Log.e(TAG, "snapToEdge updateViewLayout failed", e)
        }

        store.sidebarY = params.y
        if (store.sidebarEdge != edge) store.sidebarEdge = edge
    }

    private fun onHandleTapped() {
        when {
            panelView != null -> hidePanel()
            // An outside-touch dismissal already fired for this same tap; the user
            // meant to collapse, so leave it collapsed instead of reopening.
            System.currentTimeMillis() - lastOutsideDismissMs < REOPEN_GUARD_MS -> Unit
            else -> showPanel()
        }
    }

    // ----------------------------------------------------------------- float bubble

    private fun addBubble() {
        if (bubbleView != null) return

        val view = inflater.inflate(R.layout.float_bubble, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        applyBubblePosition(params)
        view.setOnTouchListener(BubbleTouchListener())
        view.contentDescription = service.getString(R.string.bubble_content_description)

        try {
            windowManager.addView(view, params)
            bubbleView = view
            bubbleParams = params
            Log.d(TAG, "addBubble: added at x=${params.x} y=${params.y}")
        } catch (e: Exception) {
            Log.e(TAG, "addBubble: windowManager.addView failed", e)
        }
    }

    private fun removeBubble() {
        handler.removeCallbacks(restoreTouchableRunnable)
        bubbleView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                Log.e(TAG, "removeBubble: windowManager.removeView failed", e)
            }
        }
        bubbleView = null
        bubbleParams = null
    }

    /**
     * Places the bubble at the position calibrated for the current orientation, falling
     * back to the right edge, vertically centred, when that orientation hasn't been
     * calibrated yet. Stored fractions are centre-of-bubble, so half the bubble size is
     * subtracted to get the window's top-left origin.
     */
    private fun applyBubblePosition(params: WindowManager.LayoutParams) {
        val screen = screenSize()
        val landscape = screen.x > screen.y
        val size = dp(BUBBLE_SIZE_DP)
        val position = store.floatPosition(landscape)

        if (position == null) {
            params.x = screen.x - size - dp(PANEL_EDGE_MARGIN_DP)
            params.y = (screen.y - size) / 2
        } else {
            params.x = (position.xFraction * screen.x).toInt() - size / 2
            params.y = (position.yFraction * screen.y).toInt() - size / 2
        }

        params.x = params.x.coerceIn(0, (screen.x - size).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (screen.y - size).coerceAtLeast(0))
    }

    /**
     * Tap versus hold, with no drag branch at all — the bubble never moves from its
     * calibrated position during normal use.
     */
    private inner class BubbleTouchListener : View.OnTouchListener {

        private var downRawX = 0f
        private var downRawY = 0f
        private var holdFired = false

        private val holdRunnable = Runnable {
            holdFired = true
            Log.d(TAG, "bubble hold fired, opening panel")
            showPanel()
        }

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    holdFired = false
                    handler.postDelayed(holdRunnable, HOLD_THRESHOLD_MS)
                    return true
                }

                // Movement is deliberately ignored: this mode has no drag behaviour.
                MotionEvent.ACTION_MOVE -> return true

                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(holdRunnable)
                    if (!holdFired) {
                        val moved = hypot(event.rawX - downRawX, event.rawY - downRawY)
                        if (moved <= touchSlop) {
                            tapThrough(downRawX, downRawY)
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(holdRunnable)
                    return true
                }
            }
            return false
        }
    }

    /**
     * Replays the tap onto whatever is underneath the bubble, so a quick tap feels like
     * the bubble isn't there.
     *
     * The bubble window is made untouchable for the duration of the dispatch. Without
     * that, the synthetic tap lands on this same overlay window again (it is topmost at
     * those coordinates) and re-enters this method forever.
     */
    private fun tapThrough(x: Float, y: Float) {
        val view = bubbleView ?: return
        val params = bubbleParams ?: return

        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try {
            windowManager.updateViewLayout(view, params)
        } catch (e: Exception) {
            Log.e(TAG, "tapThrough: could not make bubble untouchable", e)
            return
        }

        // Backstop: if the gesture callback never arrives the bubble must not be left
        // permanently untouchable, which would make the mode unusable until restart.
        handler.removeCallbacks(restoreTouchableRunnable)
        handler.postDelayed(restoreTouchableRunnable, TAP_RESTORE_TIMEOUT_MS)

        val dispatched = service.dispatchTap(x, y) {
            handler.removeCallbacks(restoreTouchableRunnable)
            restoreBubbleTouchable()
        }
        Log.d(TAG, "tapThrough at ($x, $y) dispatched=$dispatched")
        if (!dispatched) {
            handler.removeCallbacks(restoreTouchableRunnable)
            restoreBubbleTouchable()
        }
    }

    private val restoreTouchableRunnable = Runnable {
        Log.w(TAG, "tapThrough: gesture callback timed out, restoring bubble")
        restoreBubbleTouchable()
    }

    private fun restoreBubbleTouchable() {
        val view = bubbleView ?: return
        val params = bubbleParams ?: return
        params.flags = params.flags and
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        try {
            windowManager.updateViewLayout(view, params)
        } catch (e: Exception) {
            Log.e(TAG, "restoreBubbleTouchable failed", e)
        }
    }

    // ---------------------------------------------------------------------- panel

    private fun showPanel() {
        Log.d(TAG, "showPanel: panelView=${panelView != null} suppressed=$suppressed")
        if (panelView != null || suppressed) return

        val view = inflater.inflate(R.layout.panel_controls, null) as OutsideTouchFrameLayout
        view.onOutsideTouch = {
            lastOutsideDismissMs = System.currentTimeMillis()
            hidePanel()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )

        positionPanel(params)
        bindPanel(view)

        try {
            windowManager.addView(view, params)
            panelView = view
            panelParams = params
            refreshAll()
            scheduleAutoHide()
            Log.d(TAG, "showPanel: added at x=${params.x} y=${params.y} gravity=${params.gravity}")
        } catch (e: Exception) {
            Log.e(TAG, "showPanel: windowManager.addView failed", e)
        }
    }

    private fun positionPanel(params: WindowManager.LayoutParams) {
        if (store.mode == Mode.SIDEBAR) {
            val edge = store.sidebarEdge
            params.gravity = Gravity.TOP or
                (if (edge == Edge.LEFT) Gravity.START else Gravity.END)
            params.x = dp(HANDLE_WIDTH_DP) + dp(PANEL_EDGE_MARGIN_DP)

            val screen = screenSize()
            val handleY = handleParams?.y ?: (screen.y / 2)
            // Nudge the panel up so it reads as attached to the handle without
            // running off the bottom of the screen. The max is clamped against the min
            // so an unusually short display cannot produce an invalid range.
            val minY = dp(PANEL_EDGE_MARGIN_DP)
            val maxY = (screen.y - dp(PANEL_MIN_BOTTOM_DP)).coerceAtLeast(minY)
            params.y = (handleY - dp(PANEL_VERTICAL_OFFSET_DP)).coerceIn(minY, maxY)
        } else if (store.mode == Mode.FLOAT) {
            // Anchored vertically to the bubble and centred horizontally, which avoids
            // having to measure the wrap-content panel to keep it on screen. Opens below
            // the bubble in the top half of the screen, above it in the bottom half.
            val screen = screenSize()
            val bubbleSize = dp(BUBBLE_SIZE_DP)
            val bubbleY = bubbleParams?.y ?: ((screen.y - bubbleSize) / 2)

            params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            val minY = dp(PANEL_EDGE_MARGIN_DP)
            val maxY = (screen.y - dp(PANEL_MIN_BOTTOM_DP)).coerceAtLeast(minY)
            val desiredY = if (bubbleY < screen.y / 2) {
                bubbleY + bubbleSize + dp(PANEL_EDGE_MARGIN_DP)
            } else {
                bubbleY - dp(PANEL_VERTICAL_OFFSET_DP)
            }
            params.y = desiredY.coerceIn(minY, maxY)
        } else {
            params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            params.y = dp(PANEL_BOTTOM_OFFSET_DP)
        }
    }

    fun hidePanel() {
        handler.removeCallbacks(autoHideRunnable)
        panelView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                Log.e(TAG, "hidePanel: windowManager.removeView failed", e)
            }
        }
        panelView = null
        panelParams = null
    }

    private fun scheduleAutoHide() {
        handler.removeCallbacks(autoHideRunnable)
        if (store.autoHide) handler.postDelayed(autoHideRunnable, store.autoHideMillis)
    }

    // ------------------------------------------------------------ panel data binding

    private fun bindPanel(root: View) {
        val step = store.brightnessStepPercent

        root.findViewById<View>(R.id.btn_brightness_down).setOnClickListener {
            onInteraction(); applyBrightness(-step)
        }
        root.findViewById<View>(R.id.btn_brightness_up).setOnClickListener {
            onInteraction(); applyBrightness(step)
        }
        root.findViewById<View>(R.id.btn_volume_down).setOnClickListener {
            onInteraction(); applyVolume(false)
        }
        root.findViewById<View>(R.id.btn_volume_up).setOnClickListener {
            onInteraction(); applyVolume(true)
        }
        root.findViewById<View>(R.id.btn_torch).setOnClickListener {
            onInteraction(); onTorchTapped()
        }
        root.findViewById<View>(R.id.btn_lock).setOnClickListener {
            hidePanel()
            service.lockScreen()
        }
        root.findViewById<View>(R.id.btn_close).setOnClickListener { hidePanel() }

        root.findViewById<ImageButton>(R.id.btn_torch).isEnabled = torch.isAvailable
        root.findViewById<ImageButton>(R.id.btn_torch).alpha =
            if (torch.isAvailable) 1f else DISABLED_ALPHA
    }

    private fun onInteraction() = scheduleAutoHide()

    private fun refreshAll() {
        updateBrightnessLabel(brightness.currentPercent())
        updateVolumeLabel()
        updateTorchButton(torch.isOn)
    }

    private fun applyBrightness(delta: Int) {
        if (!brightness.canWrite()) {
            requestWriteSettings()
            return
        }
        updateBrightnessLabel(brightness.step(delta))
    }

    private fun updateBrightnessLabel(percent: Int) {
        val label = panelView?.findViewById<TextView>(R.id.tv_brightness) ?: return
        label.text = when {
            !brightness.canWrite() -> service.getString(R.string.brightness_needs_permission)
            percent < 0 -> service.getString(R.string.value_unknown)
            else -> service.getString(R.string.brightness_value, percent)
        }
    }

    private fun applyVolume(raise: Boolean) {
        val state = volume.adjust(raise)
        panelView?.findViewById<TextView>(R.id.tv_volume)?.text =
            service.getString(
                R.string.volume_value,
                service.getString(state.labelRes),
                state.percent
            )
    }

    private fun updateVolumeLabel() {
        val state = volume.state()
        panelView?.findViewById<TextView>(R.id.tv_volume)?.text =
            service.getString(
                R.string.volume_value,
                service.getString(state.labelRes),
                state.percent
            )
    }

    private fun onTorchTapped() {
        if (!torch.isAvailable) return
        if (!torch.toggle()) {
            toast(R.string.torch_unavailable)
        }
    }

    private fun updateTorchButton(on: Boolean) {
        val button = panelView?.findViewById<ImageButton>(R.id.btn_torch) ?: return
        button.isSelected = on
        button.setBackgroundResource(
            if (on) R.drawable.bg_action_button_active else R.drawable.bg_action_button
        )
        button.contentDescription = service.getString(
            if (on) R.string.torch_on else R.string.torch_off
        )
    }

    // ------------------------------------------------------------------- utilities

    /**
     * WRITE_SETTINGS cannot be granted from a dialog. Background activity starts are
     * restricted on Android 10+, so the toast is the reliable path and the intent is
     * a best-effort shortcut.
     */
    private fun requestWriteSettings() {
        toast(R.string.brightness_permission_required)
        val intent = Intent(
            Settings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:${service.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { service.startActivity(intent) }
        hidePanel()
    }

    private fun toast(resId: Int) {
        Toast.makeText(service, resId, Toast.LENGTH_SHORT).show()
    }

    // Delegates to ScreenUtils so bubble placement measures the screen identically to the
    // calibration flow that produced the stored fractions.
    private fun screenSize(): Point = ScreenUtils.screenSize(service)

    private fun dp(value: Int): Int =
        (value * service.resources.displayMetrics.density).toInt()

    companion object {
        private const val TAG = "QuickControls"

        private const val HANDLE_WIDTH_DP = 14
        private const val HANDLE_HEIGHT_DP = 72
        private const val PANEL_EDGE_MARGIN_DP = 8
        private const val PANEL_VERTICAL_OFFSET_DP = 80
        private const val PANEL_MIN_BOTTOM_DP = 260
        private const val PANEL_BOTTOM_OFFSET_DP = 96
        private const val REOPEN_GUARD_MS = 300L
        private const val DISABLED_ALPHA = 0.35f
        private const val SWIPE_THRESHOLD_DP = 24

        private const val BUBBLE_SIZE_DP = 52

        /**
         * Hold window for the float bubble. Every genuine tap-through is delayed by this
         * long, because the system cannot know a touch is a tap until the hold window has
         * elapsed without a release. Shorter feels snappier but makes holds harder to
         * trigger; 400ms is the middle of the specified 350–450ms range.
         */
        private const val HOLD_THRESHOLD_MS = 400L

        /** Safety net in case a dispatchGesture callback never arrives. */
        private const val TAP_RESTORE_TIMEOUT_MS = 1_500L
    }
}
