package com.example.quickcontrols.settings

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.quickcontrols.R
import com.example.quickcontrols.util.ScreenUtils

/**
 * Semi-transparent full-screen overlay for setting the float bubble's fixed position.
 *
 * The user taps once where they want the bubble; the preview jumps there and a Save
 * button confirms it. The position is stored as a fraction of the screen so it survives
 * a change of device or density.
 *
 * The activity locks itself to the orientation being calibrated, so the two coordinate
 * pairs are each captured against the screen dimensions they'll actually be used with.
 */
class CalibrationActivity : AppCompatActivity() {

    private lateinit var store: SettingsStore
    private lateinit var preview: View
    private lateinit var instructions: TextView
    private lateinit var saveButton: Button

    private var landscape = false
    private var pendingXFraction = -1f
    private var pendingYFraction = -1f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        landscape = intent.getBooleanExtra(EXTRA_LANDSCAPE, false)
        requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        setContentView(R.layout.activity_calibration)
        store = SettingsStore(this)

        preview = findViewById(R.id.v_bubble_preview)
        instructions = findViewById(R.id.tv_calibration_instructions)
        saveButton = findViewById(R.id.btn_calibration_save)

        instructions.setText(
            if (landscape) R.string.calibrate_instructions_landscape
            else R.string.calibrate_instructions_portrait
        )

        saveButton.isEnabled = false
        saveButton.setOnClickListener { save() }
        findViewById<Button>(R.id.btn_calibration_cancel).setOnClickListener { finish() }

        findViewById<View>(R.id.root_calibration).setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                placePreview(event.rawX, event.rawY)
            }
            true
        }

        showExistingPosition()
    }

    override fun onResume() {
        super.onResume()
        // Tell the running service to pull its live bubble off screen while calibrating,
        // so it doesn't sit on top of the spot the user is aiming at.
        store.calibrating = true
    }

    override fun onPause() {
        super.onPause()
        store.calibrating = false
    }

    private fun showExistingPosition() {
        val existing = store.floatPosition(landscape) ?: return
        val screen = ScreenUtils.screenSize(this)
        preview.post {
            positionPreviewAt(
                existing.xFraction * screen.x,
                existing.yFraction * screen.y
            )
        }
    }

    private fun placePreview(rawX: Float, rawY: Float) {
        val screen = ScreenUtils.screenSize(this)
        pendingXFraction = (rawX / screen.x).coerceIn(0f, 1f)
        pendingYFraction = (rawY / screen.y).coerceIn(0f, 1f)
        positionPreviewAt(rawX, rawY)
        saveButton.isEnabled = true
    }

    private fun positionPreviewAt(x: Float, y: Float) {
        preview.visibility = View.VISIBLE
        preview.x = x - preview.width / 2f
        preview.y = y - preview.height / 2f
    }

    private fun save() {
        if (pendingXFraction < 0f || pendingYFraction < 0f) return
        store.setFloatPosition(landscape, pendingXFraction, pendingYFraction)
        setResult(RESULT_OK)
        finish()
    }

    companion object {
        private const val EXTRA_LANDSCAPE = "extra_landscape"

        fun intent(context: Context, landscape: Boolean): Intent =
            Intent(context, CalibrationActivity::class.java)
                .putExtra(EXTRA_LANDSCAPE, landscape)
    }
}
