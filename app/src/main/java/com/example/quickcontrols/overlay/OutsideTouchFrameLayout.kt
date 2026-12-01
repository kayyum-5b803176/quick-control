package com.example.quickcontrols.overlay

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.FrameLayout

/**
 * Panel root that reports taps landing outside its own window.
 *
 * The window is added with FLAG_WATCH_OUTSIDE_TOUCH, so the system delivers a synthetic
 * ACTION_OUTSIDE event here when the user touches anywhere else on screen. That is the
 * "tap outside to dismiss" affordance, without the panel having to be focusable or
 * touch-modal (which would swallow input meant for the app underneath).
 */
class OutsideTouchFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var onOutsideTouch: (() -> Unit)? = null

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_OUTSIDE) {
            onOutsideTouch?.invoke()
            return true
        }
        return super.onTouchEvent(event)
    }
}
