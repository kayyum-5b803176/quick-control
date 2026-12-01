package com.example.quickcontrols.util

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.example.quickcontrols.QuickControlsService

object ServiceUtils {

    /**
     * Reads the system's list of enabled accessibility services. There is no API to
     * enable the service programmatically — the user must toggle it themselves — so the
     * settings screen polls this to show live status.
     */
    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val component = ComponentName(context, QuickControlsService::class.java)
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val flattened = component.flattenToString()
        val short = component.flattenToShortString()
        return enabled.split(':').any { it.equals(flattened, true) || it.equals(short, true) }
    }
}
