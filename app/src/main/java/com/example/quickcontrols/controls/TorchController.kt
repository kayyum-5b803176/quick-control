package com.example.quickcontrols.controls

import android.content.Context
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler

/**
 * Toggles the flash unit via [CameraManager.setTorchMode], which needs no CAMERA
 * permission and no open camera session. Torch state is tracked through a system
 * callback so the panel stays correct even when another app changes it.
 */
class TorchController(context: Context, private val handler: Handler) {

    private val cameraManager: CameraManager =
        context.applicationContext.getSystemService(CameraManager::class.java)

    private val cameraId: String? = findFlashCamera()

    /** False on devices with no flash unit; callers should disable the button. */
    val isAvailable: Boolean get() = cameraId != null

    var isOn: Boolean = false
        private set

    /** Invoked on the handler's thread whenever the torch state changes. */
    var onStateChanged: ((Boolean) -> Unit)? = null

    private var registered = false

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) {
            if (id != cameraId) return
            isOn = enabled
            onStateChanged?.invoke(enabled)
        }

        override fun onTorchModeUnavailable(id: String) {
            if (id != cameraId) return
            isOn = false
            onStateChanged?.invoke(false)
        }
    }

    fun start() {
        if (registered || !isAvailable) return
        cameraManager.registerTorchCallback(torchCallback, handler)
        registered = true
    }

    fun stop() {
        if (!registered) return
        cameraManager.unregisterTorchCallback(torchCallback)
        registered = false
    }

    /** Returns true if the toggle was accepted; false if unavailable or in use. */
    fun toggle(): Boolean {
        val id = cameraId ?: return false
        return try {
            cameraManager.setTorchMode(id, !isOn)
            true
        } catch (e: CameraAccessException) {
            // Thrown when the camera is in use by another app, or torch is disallowed.
            false
        } catch (e: IllegalArgumentException) {
            false
        }
    }

    private fun findFlashCamera(): String? = try {
        val ids = cameraManager.cameraIdList.filter { id ->
            val chars = cameraManager.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        // Prefer the rear camera's flash, which is the one users mean by "flashlight".
        ids.firstOrNull { id ->
            cameraManager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: ids.firstOrNull()
    } catch (e: CameraAccessException) {
        null
    }
}
