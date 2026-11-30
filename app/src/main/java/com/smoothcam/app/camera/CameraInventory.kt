package com.smoothcam.app.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.StreamConfigurationMap
import android.util.Size
import android.media.MediaCodecList
import android.media.MediaFormat

data class CameraDescriptor(
    val id: String,
    val hardwareLevel: Int?,
    val facing: Int?,
    val focalLengthsMm: List<Float>,
    val jpegSizes: List<Size>,
    val highSpeedSizes: List<Size>,
    val supportsLogicalMultiCamera: Boolean
)

class CameraInventory(context: Context) {
    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    fun enumerate(): List<CameraDescriptor> =
        manager.cameraIdList.mapNotNull { id ->
            runCatching {
                val c = manager.getCameraCharacteristics(id)
                val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                CameraDescriptor(
                    id = id,
                    hardwareLevel = c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL),
                    facing = c.get(CameraCharacteristics.LENS_FACING),
                    focalLengthsMm = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                        ?.toList().orEmpty(),
                    jpegSizes = map?.getOutputSizes(android.graphics.ImageFormat.JPEG)
                        ?.toList().orEmpty(),
                    highSpeedSizes = map?.highSpeedVideoSizes?.toList().orEmpty(),
                    supportsLogicalMultiCamera =
                        (c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                            ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
                            == true)
                )
            }.getOrNull()
        }

    fun supportsVideoEncoder(mime: String, width: Int, height: Int, fps: Int): Boolean {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        return list.codecInfos
            .filter { it.isEncoder }
            .filter { info -> info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }
            .any { info ->
                runCatching {
                    val caps = info.getCapabilitiesForType(mime).videoCapabilities
                    caps.areSizeAndRateSupported(width, height, fps.toDouble())
                }.getOrDefault(false)
            }
    }

    companion object {
        const val MIME_AVC = MediaFormat.MIMETYPE_VIDEO_AVC
        const val MIME_HEVC = MediaFormat.MIMETYPE_VIDEO_HEVC
    }
}
