package com.smoothcam.app.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.graphics.ImageFormat
import android.media.ImageReader
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import android.util.Size
import androidx.core.content.ContextCompat
import kotlin.math.abs

/** Owns one Camera2 device, one preview session and one SurfaceTexture output. */
class Camera2Controller(
    context: Context,
    private val surfaceTexture: SurfaceTexture,
    private val callback: Callback
) : AutoCloseable {

    interface Callback {
        fun onPreviewStarted(cameraId: String, previewSize: Size)
        fun onCameraError(message: String)
        fun onPhotoCaptureStarted()
        fun onPhotoCaptured(jpeg: ByteArray)
    }

    private val appContext = context.applicationContext
    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val cameraThread = HandlerThread("SmoothCam-Camera2").apply { start() }
    private val cameraHandler = Handler(cameraThread.looper)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var closed = false

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var imageReader: ImageReader? = null
    private var jpegOrientation = 90
    private var openPending = false

    fun usesSurfaceTexture(candidate: SurfaceTexture): Boolean = surfaceTexture === candidate

    fun start() {
        if (closed) return
        cameraHandler.post {
            if (!closed) openRearCamera()
        }
    }

    private fun openRearCamera() {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            fail("Camera permission has not been granted")
            return
        }

        try {
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cameraManager.cameraIdList.firstOrNull()
                ?: throw IllegalStateException("No camera is available on this device")

            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val streamMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: throw IllegalStateException("Camera has no stream configuration map")
            val sizes = streamMap.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
            if (sizes.isEmpty()) throw IllegalStateException("Camera does not support SurfaceTexture output")
            val selectedSize = choosePreviewSize(sizes)
            val jpegSizes = streamMap.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
            val jpegSize = jpegSizes
                .filter { it.width.toLong() * it.height <= 12_000_000L }
                .maxByOrNull { it.width.toLong() * it.height }
                ?: jpegSizes.maxByOrNull { it.width.toLong() * it.height }
                ?: throw IllegalStateException("Camera does not support JPEG output")

            jpegOrientation = characteristics.get(
                CameraCharacteristics.SENSOR_ORIENTATION
            ) ?: 90

            imageReader = ImageReader.newInstance(
                jpegSize.width,
                jpegSize.height,
                ImageFormat.JPEG,
                2
            ).apply {
                setOnImageAvailableListener({ reader ->
                    val image = reader.acquireNextImage() ?: return@setOnImageAvailableListener
                    val jpeg = try {
                        val buffer = image.planes[0].buffer
                        ByteArray(buffer.remaining()).also(buffer::get)
                    } finally {
                        image.close()
                    }
                    mainHandler.post {
                        if (!closed) callback.onPhotoCaptured(jpeg)
                    }
                }, cameraHandler)
            }

            surfaceTexture.setDefaultBufferSize(selectedSize.width, selectedSize.height)
            val surface = Surface(surfaceTexture)
            previewSurface = surface
            openPending = true

            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    openPending = false
                    if (closed) {
                        camera.close()
                        finishThreadIfClosed()
                        return
                    }
                    cameraDevice = camera
                    createPreviewSession(camera, characteristics, surface, cameraId, selectedSize)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    openPending = false
                    camera.close()
                    if (cameraDevice === camera) cameraDevice = null
                    releaseSessionAndSurface()
                    fail("Camera disconnected")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    openPending = false
                    camera.close()
                    if (cameraDevice === camera) cameraDevice = null
                    releaseSessionAndSurface()
                    fail("Camera2 error: ${cameraErrorName(error)}")
                }
            }, cameraHandler)
        } catch (error: Exception) {
            openPending = false
            releaseSessionAndSurface()
            fail(error.message ?: error.javaClass.simpleName)
        }
    }

    private fun createPreviewSession(
        camera: CameraDevice,
        characteristics: CameraCharacteristics,
        surface: Surface,
        cameraId: String,
        previewSize: Size
    ) {
        try {
            camera.createCaptureSession(
                listOf(surface, imageReader!!.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (closed) {
                            session.close()
                            camera.close()
                            finishThreadIfClosed()
                            return
                        }
                        captureSession = session
                        try {
                            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(surface)
                                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)

                                val afModes = characteristics.get(
                                    CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES
                                )
                                when {
                                    afModes?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true ->
                                        set(
                                            CaptureRequest.CONTROL_AF_MODE,
                                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                        )
                                    afModes?.contains(CaptureRequest.CONTROL_AF_MODE_AUTO) == true ->
                                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                                }

                                val aeModes = characteristics.get(
                                    CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES
                                )
                                if (aeModes?.contains(CaptureRequest.CONTROL_AE_MODE_ON) == true) {
                                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                }

                                val awbModes = characteristics.get(
                                    CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES
                                )
                                if (awbModes?.contains(CaptureRequest.CONTROL_AWB_MODE_AUTO) == true) {
                                    set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                                }
                            }.build()

                            session.setRepeatingRequest(request, null, cameraHandler)
                            mainHandler.post {
                                if (!closed) callback.onPreviewStarted(cameraId, previewSize)
                            }
                        } catch (error: Exception) {
                            fail(error.message ?: "Unable to start repeating preview request")
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        session.close()
                        fail("Camera2 could not configure the preview session")
                    }
                },
                cameraHandler
            )
        } catch (error: Exception) {
            fail(error.message ?: "Unable to create Camera2 preview session")
        }
    }

    fun takePhoto() {
        cameraHandler.post {
            if (closed) return@post

            val camera = cameraDevice ?: run {
                reportError("Camera device is not ready")
                return@post
            }
            val session = captureSession ?: run {
                reportError("Camera preview session is not ready")
                return@post
            }
            val reader = imageReader ?: run {
                reportError("Photo image reader is not ready")
                return@post
            }

            try {
                val request = camera.createCaptureRequest(
                    CameraDevice.TEMPLATE_STILL_CAPTURE
                ).apply {
                    addTarget(reader.surface)
                    set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                    set(
                        CaptureRequest.CONTROL_AF_MODE,
                        CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                    )
                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                }.build()

                mainHandler.post {
                    if (!closed) callback.onPhotoCaptureStarted()
                }

                session.capture(
                    request,
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureFailed(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            failure: android.hardware.camera2.CaptureFailure
                        ) {
                            reportError("Photo capture failed: ${failure.reason}")
                        }
                    },
                    cameraHandler
                )
            } catch (error: Exception) {
                reportError(error.message ?: "Photo capture failed")
            }
        }
    }

    private fun choosePreviewSize(sizes: List<Size>): Size {
        val bounded = sizes.filter { it.width <= MAX_PREVIEW_WIDTH && it.height <= MAX_PREVIEW_HEIGHT }
        val candidates = bounded.ifEmpty { sizes }
        val sixteenByNine = candidates.filter {
            abs(it.width.toDouble() / it.height.toDouble() - TARGET_ASPECT) < 0.08
        }
        return (sixteenByNine.ifEmpty { candidates }).maxByOrNull {
            it.width.toLong() * it.height.toLong()
        } ?: candidates.first()
    }

    private fun reportError(message: String) {
        // MainActivity checks controller identity so late callbacks from a stopped
        // camera instance cannot overwrite the state of a newer preview session.
        mainHandler.post { callback.onCameraError(message) }
    }

    private fun fail(message: String) {
        reportError(message)
        close()
    }

    private fun releaseSessionAndSurface() {
        runCatching { captureSession?.stopRepeating() }
        runCatching { captureSession?.abortCaptures() }
        captureSession?.close()
        captureSession = null
        previewSurface?.release()
        previewSurface = null
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null
    }

    private fun cameraErrorName(error: Int): String = when (error) {
        CameraDevice.StateCallback.ERROR_CAMERA_IN_USE -> "in use"
        CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE -> "maximum cameras in use"
        CameraDevice.StateCallback.ERROR_CAMERA_DISABLED -> "disabled by policy"
        CameraDevice.StateCallback.ERROR_CAMERA_DEVICE -> "device failure"
        CameraDevice.StateCallback.ERROR_CAMERA_SERVICE -> "camera service failure"
        else -> "code $error"
    }

    private fun finishThreadIfClosed() {
        if (closed && !openPending) {
            cameraThread.quitSafely()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        cameraHandler.post {
            releaseSessionAndSurface()
            cameraDevice?.close()
            cameraDevice = null
            if (!openPending) {
                cameraThread.quitSafely()
            } else {
                // Keep the callback looper alive long enough to receive a pending onOpened/onError.
                cameraHandler.postDelayed({
                    releaseSessionAndSurface()
                    cameraDevice?.close()
                    cameraDevice = null
                    cameraThread.quitSafely()
                }, OPEN_CALLBACK_TIMEOUT_MS)
            }
        }
    }

    companion object {
        private const val MAX_PREVIEW_WIDTH = 1920
        private const val MAX_PREVIEW_HEIGHT = 1080
        private const val TARGET_ASPECT = 16.0 / 9.0
        private const val OPEN_CALLBACK_TIMEOUT_MS = 2500L
    }
}
