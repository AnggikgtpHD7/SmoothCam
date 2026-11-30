package com.smoothcam.app.core

enum class CameraMode {
    TIME_LAPSE, SLO_MO, CINEMATIC, VIDEO, PHOTO, PORTRAIT, PRO, FILTER
}

enum class StabilizationMode {
    OFF, HARDWARE_OIS_EIS, GYRO_SOFT_EIS, HORIZON_LOCK_45, HORIZON_LOCK_360
}

enum class PerformanceTier { LITE_MODE, FULL_AI_MODE }

data class CaptureProfile(
    val width: Int,
    val height: Int,
    val fps: Int,
    val videoMime: String
)
