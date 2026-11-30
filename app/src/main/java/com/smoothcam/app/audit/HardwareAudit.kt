package com.smoothcam.app.audit

import android.app.ActivityManager
import android.content.Context
import android.opengl.EGL14
import android.opengl.GLES30
import android.os.Build
import android.hardware.Sensor
import android.hardware.SensorManager
import com.smoothcam.app.camera.CameraInventory

data class HardwareAuditResult(
    val socModel: String?,
    val cpuCoreCount: Int,
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val lowMemory: Boolean,
    val glRenderer: String?,
    val glVersion: String?,
    val maxTextureSize: Int,
    val hasGyroscope: Boolean,
    val hasRotationVector: Boolean,
    val cameraCount: Int,
    val supportsAvc4k60: Boolean,
    val supportsHevc4k60: Boolean
)

class HardwareAudit(private val context: Context) {
    fun collectGlInfo(): Triple<String?, String?, Int> {
        // GL strings are context-bound. Call this from a current GLES context.
        val renderer = GLES30.glGetString(GLES30.GL_RENDERER)
        val version = GLES30.glGetString(GLES30.GL_VERSION)
        val maxTexture = IntArray(1).also {
            GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0)
        }[0]
        return Triple(renderer, version, maxTexture)
    }

    fun collectNonGlInfo(gl: Triple<String?, String?, Int>? = null): HardwareAuditResult {
        val memory = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
            .getMemoryInfo(memory)
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val inventory = CameraInventory(context)
        val cameras = runCatching { inventory.enumerate() }.getOrDefault(emptyList())

        return HardwareAuditResult(
            socModel = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else null,
            cpuCoreCount = Runtime.getRuntime().availableProcessors(),
            totalRamBytes = memory.totalMem,
            availableRamBytes = memory.availMem,
            lowMemory = memory.lowMemory,
            glRenderer = gl?.first,
            glVersion = gl?.second,
            maxTextureSize = gl?.third ?: 0,
            hasGyroscope = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null,
            hasRotationVector = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null,
            cameraCount = cameras.size,
            supportsAvc4k60 = inventory.supportsVideoEncoder(
                CameraInventory.MIME_AVC, 3840, 2160, 60
            ),
            supportsHevc4k60 = inventory.supportsVideoEncoder(
                CameraInventory.MIME_HEVC, 3840, 2160, 60
            )
        )
    }
}
