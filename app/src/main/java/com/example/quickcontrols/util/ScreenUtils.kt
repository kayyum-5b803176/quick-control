package com.example.quickcontrols.util

import android.content.Context
import android.graphics.Point
import android.os.Build
import android.view.WindowManager

/**
 * Single source of truth for display bounds.
 *
 * Calibration stores positions as fractions of the screen, and the overlay converts those
 * fractions back to pixels. If the two sides measured the screen differently (one using
 * full display bounds, the other excluding system bars) every calibrated bubble would sit
 * slightly off from where the user tapped, so both go through here.
 */
object ScreenUtils {

    fun screenSize(context: Context): Point {
        val windowManager = context.getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            Point(bounds.width(), bounds.height())
        } else {
            val metrics = context.resources.displayMetrics
            Point(metrics.widthPixels, metrics.heightPixels)
        }
    }

    fun isLandscape(context: Context): Boolean {
        val size = screenSize(context)
        return size.x > size.y
    }
}
