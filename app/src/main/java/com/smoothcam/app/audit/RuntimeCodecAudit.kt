package com.smoothcam.app.audit

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import java.util.Locale

object RuntimeCodecAudit {

    private const val TAG = "SmoothCamCodecAudit"

    private data class VideoProbe(
        val width: Int,
        val height: Int,
        val fps: Int
    )

    private val videoProbes = listOf(
        VideoProbe(1920, 1080, 30),
        VideoProbe(1920, 1080, 60),
        VideoProbe(3840, 2160, 30),
        VideoProbe(3840, 2160, 60)
    )

    fun dump(context: Context) {
        Log.i(TAG, "========== HARDWARE AUDIT ==========")
        Log.i(TAG, "SDK=${Build.VERSION.SDK_INT}")
        Log.i(TAG, "MODEL=${Build.MODEL}")

        runCatching {
            dumpSensors(context.applicationContext)
        }.onFailure {
            Log.e(TAG, "Sensor audit failed", it)
        }

        runCatching {
            dumpVideoEncoders()
        }.onFailure {
            Log.e(TAG, "Video encoder audit failed", it)
        }

        Log.i(TAG, "========== AUDIT COMPLETE ==========")
    }

    private fun dumpSensors(context: Context) {
        val manager = context.getSystemService(
            Context.SENSOR_SERVICE
        ) as SensorManager

        val types = intArrayOf(
            Sensor.TYPE_GYROSCOPE,
            Sensor.TYPE_GYROSCOPE_UNCALIBRATED,
            Sensor.TYPE_ACCELEROMETER,
            Sensor.TYPE_ROTATION_VECTOR,
            Sensor.TYPE_GAME_ROTATION_VECTOR
        )

        for (type in types) {
            val sensors = manager.getSensorList(type)

            for (sensor in sensors) {
                val minDelay = sensor.minDelay

                val estimatedMaxHz = if (minDelay > 0) {
                    String.format(
                        Locale.US,
                        "%.1f",
                        1_000_000.0 / minDelay
                    )
                } else {
                    "unknown"
                }

                Log.i(
                    TAG,
                    "SENSOR type=${sensor.type}" +
                        " name=${sensor.name}" +
                        " vendor=${sensor.vendor}" +
                        " minDelayUs=$minDelay" +
                        " maxDelayUs=${sensor.maxDelay}" +
                        " estimatedLimitHz=$estimatedMaxHz" +
                        " resolution=${sensor.resolution}" +
                        " maxRange=${sensor.maximumRange}" +
                        " fifoMax=${sensor.fifoMaxEventCount}"
                )
            }
        }
    }

    private fun dumpVideoEncoders() {
        val codecs = runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        }.onFailure {
            Log.e(TAG, "MediaCodecList enumeration failed", it)
        }.getOrDefault(emptyArray())

        Log.i(TAG, "TOTAL_CODECS=${codecs.size}")

        val encoders = codecs.filter { it.isEncoder }

        Log.i(TAG, "TOTAL_ENCODERS=${encoders.size}")

        for (codec in encoders.sortedBy { it.name }) {
            val hardware = if (Build.VERSION.SDK_INT >= 29) {
                codec.isHardwareAccelerated
            } else {
                false
            }

            val software = if (Build.VERSION.SDK_INT >= 29) {
                codec.isSoftwareOnly
            } else {
                false
            }

            for (mime in codec.supportedTypes) {
                val capabilities = runCatching {
                    codec.getCapabilitiesForType(mime)
                }.getOrNull() ?: continue

                if (!mime.startsWith("video/")) continue

                val video = capabilities.videoCapabilities
                    ?: continue

                val results = videoProbes.joinToString(" | ") { probe ->
                    val supported = runCatching {
                        video.areSizeAndRateSupported(
                            probe.width,
                            probe.height,
                            probe.fps.toDouble()
                        )
                    }.getOrDefault(false)

                    "${probe.width}x${probe.height}@" +
                        "${probe.fps}=$supported"
                }

                val profiles = capabilities.profileLevels
                    .joinToString(",") {
                        "${it.profile}:${it.level}"
                    }

                Log.i(
                    TAG,
                    "ENCODER name=${codec.name}" +
                        " mime=$mime" +
                        " hardware=$hardware" +
                        " software=$software" +
                        " bitrate=${video.bitrateRange}" +
                        " profiles=[$profiles]" +
                        " tests=[$results]"
                )
            }
        }
    }
}
