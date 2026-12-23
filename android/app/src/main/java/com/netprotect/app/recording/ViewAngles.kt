package com.netprotect.app.recording

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Log
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.min
import kotlin.math.round

/** How wide and tall the picture is, in degrees, as the phone stands. An estimate. */
data class ViewAngles(val horizontal: Double, val vertical: Double)

/**
 * Works the angles out from the sensor's size and the lens. Video is 16:9, so only the middle of a
 * squarer sensor is used. [portrait] turns the picture on its side. Lens bending is ignored.
 */
fun viewAngles(sensorWidth: Float, sensorHeight: Float, focalLength: Float, portrait: Boolean): ViewAngles? {
    if (sensorWidth <= 0 || sensorHeight <= 0 || focalLength <= 0) return null
    val width = min(sensorWidth.toDouble(), sensorHeight * 16.0 / 9)
    val height = min(sensorHeight.toDouble(), sensorWidth * 9.0 / 16)
    fun angle(size: Double) = round(2 * atan(size / (2 * focalLength)) * 180 / PI * 10) / 10
    return if (portrait) ViewAngles(angle(height), angle(width)) else ViewAngles(angle(width), angle(height))
}

/** The back camera's angles, or null if the phone doesn't describe it. */
fun backCameraAngles(context: Context, portrait: Boolean): ViewAngles? = try {
    val cameras = context.getSystemService(CameraManager::class.java)
    cameras.cameraIdList.asSequence()
        .map(cameras::getCameraCharacteristics)
        .firstOrNull { it.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
        ?.let {
            val sensor = it.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val focal = it.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            if (sensor == null || focal == null) null else viewAngles(sensor.width, sensor.height, focal, portrait)
        }
} catch (e: Exception) {
    Log.w("ViewAngles", "Could not read the camera's details", e)
    null
}

/** The last recording's angles, kept for the health reports. */
class ViewAngleStore(context: Context) {
    private val preferences = context.getSharedPreferences("view_angles", Context.MODE_PRIVATE)

    var angles: ViewAngles?
        get() {
            val horizontal = preferences.getFloat("horizontal", 0f)
            val vertical = preferences.getFloat("vertical", 0f)
            return if (horizontal > 0 && vertical > 0) ViewAngles(horizontal.toDouble(), vertical.toDouble()) else null
        }
        set(value) {
            preferences.edit().putFloat("horizontal", value?.horizontal?.toFloat() ?: 0f)
                .putFloat("vertical", value?.vertical?.toFloat() ?: 0f).apply()
        }
}
