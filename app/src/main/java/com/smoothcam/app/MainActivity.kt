package com.smoothcam.app

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.media.MediaScannerConnection
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.smoothcam.app.audit.RuntimeCodecAudit
import com.smoothcam.app.camera.Camera2Controller
import com.smoothcam.app.graphics.CameraChromeView
import com.smoothcam.app.graphics.PreviewRenderer
import java.io.File

class MainActivity : Activity() {

    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: PreviewRenderer
    private lateinit var chromeView: CameraChromeView

    @Volatile
    private var activeSurfaceTexture: SurfaceTexture? = null

    @Volatile
    private var cameraController: Camera2Controller? = null

    @Volatile
    private var activityResumed = false
    private var videoOutput: java.io.Closeable? = null
    private var pendingVideoFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        glView = GLSurfaceView(this)

        renderer = PreviewRenderer(
            requestRender = { glView.requestRender() },
            listener = object : PreviewRenderer.Listener {

                override fun onSurfaceTextureAvailable(
                    surfaceTexture: SurfaceTexture
                ) {
                    activeSurfaceTexture = surfaceTexture
                    runOnUiThread {
                        if (activityResumed) {
                            startCameraForSurface(surfaceTexture)
                        }
                    }
                }

                override fun onSurfaceTextureDestroyed(
                    surfaceTexture: SurfaceTexture
                ) {
                    if (activeSurfaceTexture === surfaceTexture) {
                        activeSurfaceTexture = null
                    }

                    val current = cameraController
                    if (current?.usesSurfaceTexture(surfaceTexture) == true) {
                        cameraController = null
                        current.close()
                    }
                }

                override fun onRendererError(message: String) {
                    runOnUiThread {
                        chromeView.setStatus(
                            getString(R.string.preview_error, message)
                        )
                    }
                }
            }
        )

        glView.apply {
            setEGLContextClientVersion(3)
            preserveEGLContextOnPause = true
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }

        chromeView = CameraChromeView(
            this,
            onShutter = {
                val controller = cameraController
                if (controller == null || !activityResumed) {
                    chromeView.setStatus("KAMERA BELUM SIAP")
                    Toast.makeText(this, "Kamera belum siap", Toast.LENGTH_SHORT).show()
                } else if (activeMode == "VIDEO") {
                    if (recording) {
                        controller.stopVideoRecording()
                    } else {
                        requestVideoRecording(controller)
                    }
                } else {
                    controller.takePhoto()
                }
            },
            onModeSelected = { mode ->
                activeMode = mode
                chromeView.setActiveMode(mode)
                when (mode) {
                    "PHOTO" -> chromeView.setStatus("MODE FOTO AKTIF")
                    "VIDEO" -> chromeView.setStatus("MODE VIDEO · SIAP")

                    "PRO" -> {
                        chromeView.setStatus("MODE PRO BELUM TERSEDIA")
                        Toast.makeText(
                            this,
                            "Manual camera controls belum tersedia",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )

        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF080B12.toInt())

            addView(
                glView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )

            addView(
                chromeView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }

        setContentView(root)

        Log.i(
            "SmoothCamAuditBoot",
            "onCreate reached; DEBUG=${BuildConfig.DEBUG}"
        )

        if (BuildConfig.DEBUG) {
            Thread(
                {
                    Log.i("SmoothCamAuditBoot", "Audit thread started")
                    try {
                        RuntimeCodecAudit.dump(applicationContext)
                        Log.i(
                            "SmoothCamAuditBoot",
                            "Audit returned successfully"
                        )
                    } catch (t: Throwable) {
                        Log.e("SmoothCamAuditBoot", "Audit failed", t)
                    }
                },
                "smoothcam-hardware-audit"
            ).apply {
                isDaemon = true
                start()
            }
        } else {
            Log.w(
                "SmoothCamAuditBoot",
                "Audit skipped: DEBUG is false"
            )
        }
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true

        if (::glView.isInitialized) {
            glView.onResume()
        }

        if (hasCameraPermission()) {
            activeSurfaceTexture?.let(::startCameraForSurface)
        } else {
            requestCameraPermission()
        }
    }

    override fun onPause() {
        activityResumed = false
        stopCamera()

        if (::glView.isInitialized) {
            glView.onPause()
        }

        super.onPause()
    }

    override fun onDestroy() {
        stopCamera()
        super.onDestroy()
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

    private fun requestCameraPermission() {
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.CAMERA),
            CAMERA_PERMISSION_REQUEST
        )
    }

    private fun startCameraForSurface(surfaceTexture: SurfaceTexture) {
        if (!activityResumed || activeSurfaceTexture !== surfaceTexture) {
            return
        }

        if (!hasCameraPermission()) {
            requestCameraPermission()
            return
        }

        stopCamera()
        chromeView.setStatus(getString(R.string.preview_starting))

        lateinit var controller: Camera2Controller

        controller = Camera2Controller(
            this,
            surfaceTexture,
            object : Camera2Controller.Callback {

                override fun onPreviewStarted(
                    cameraId: String,
                    previewSize: android.util.Size
                ) {
                    if (
                        cameraController !== controller ||
                        !activityResumed
                    ) return

                    chromeView.setStatus(
                        getString(
                            R.string.preview_ready,
                            cameraId,
                            previewSize.width,
                            previewSize.height
                        )
                    )
                }

                override fun onCameraError(message: String) {
                    if (
                        cameraController !== controller ||
                        !activityResumed
                    ) return

                    chromeView.setStatus(
                        getString(R.string.preview_error, message)
                    )
                }

                override fun onPhotoCaptureStarted() {
                    if (cameraController !== controller || !activityResumed) return
                    chromeView.setStatus("MENGAMBIL FOTO...")
                }

                override fun onPhotoCaptured(jpeg: ByteArray) {
                    if (
                        cameraController !== controller ||
                        !activityResumed
                    ) return

                    chromeView.setStatus("JPEG DITERIMA · MENYIMPAN...")
                    savePhoto(jpeg)
                }

                override fun onVideoRecordingStarted() {
                    if (cameraController !== controller || !activityResumed) return
                    recording = true
                    chromeView.setStatus("● VIDEO RECORDING")
                    Toast.makeText(this@MainActivity, "Recording dimulai", Toast.LENGTH_SHORT).show()
                }

                override fun onVideoRecordingStopped() {
                    recording = false
                    finalizeVideo()
                }
            }
        )

        cameraController = controller
        controller.start()
    }


    private fun requestVideoRecording(controller: Camera2Controller) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                AUDIO_PERMISSION_REQUEST
            )
            return
        }
        createVideoOutput(controller)
    }

    private fun createVideoOutput(controller: Camera2Controller) {
        try {
            val name = "SmoothCam_${System.currentTimeMillis()}.mp4"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SmoothCam")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("MediaStore gagal membuat video")
                pendingVideoUri = uri
                val descriptor = contentResolver.openFileDescriptor(uri, "w")
                    ?: error("Gagal membuka output video")
                videoOutput = descriptor
                controller.startVideoRecording(descriptor.fileDescriptor)
            } else {
                val dir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "SmoothCam")
                if (!dir.exists() && !dir.mkdirs()) error("Gagal membuat direktori video")
                val file = File(dir, name)
                val stream = file.outputStream()
                pendingVideoFile = file
                videoOutput = stream
                controller.startVideoRecording(stream.fd)
            }
        } catch (e: Exception) {
            runCatching { videoOutput?.close() }
            videoOutput = null
            pendingVideoUri?.let { runCatching { contentResolver.delete(it, null, null) } }
            pendingVideoUri = null
            pendingVideoFile?.delete()
            pendingVideoFile = null
            Log.e("SmoothCamVideo", "Video setup failed", e)
            chromeView.setStatus("GAGAL MEMULAI VIDEO")
            Toast.makeText(this, e.message ?: "Video gagal dimulai", Toast.LENGTH_LONG).show()
        }
    }

    private fun finalizeVideo() {
        runCatching { videoOutput?.close() }
        videoOutput = null
        val uri = pendingVideoUri
        if (uri != null) {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                contentResolver.update(uri, values, null, null)
            }.onSuccess {
                chromeView.setStatus("VIDEO TERSIMPAN")
                Toast.makeText(this, "Video tersimpan", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Log.e("SmoothCamVideo", "Finalize failed", it)
                chromeView.setStatus("GAGAL MENYIMPAN VIDEO")
            }
        }
        pendingVideoFile?.let { file ->
            if (file.exists() && file.length() > 0L) {
                MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf("video/mp4"), null)
                chromeView.setStatus("VIDEO TERSIMPAN")
                Toast.makeText(this, "Video tersimpan", Toast.LENGTH_SHORT).show()
            }
        }
        pendingVideoUri = null
        pendingVideoFile = null
    }

    private fun savePhoto(jpeg: ByteArray) {
        Thread({
            var savedLocation: String? = null

            try {
                val filename =
                    "SmoothCam_${System.currentTimeMillis()}.jpg"

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(
                            MediaStore.Images.Media.DISPLAY_NAME,
                            filename
                        )
                        put(
                            MediaStore.Images.Media.MIME_TYPE,
                            "image/jpeg"
                        )
                        put(
                            MediaStore.Images.Media.RELATIVE_PATH,
                            "${Environment.DIRECTORY_PICTURES}/SmoothCam"
                        )
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }

                    val uri = contentResolver.insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        values
                    ) ?: error("MediaStore gagal membuat file foto")

                    try {
                        contentResolver.openOutputStream(uri)?.use {
                            output ->
                            output.write(jpeg)
                        } ?: error("Tidak dapat membuka output stream")

                        val completed = ContentValues().apply {
                            put(MediaStore.Images.Media.IS_PENDING, 0)
                        }

                        contentResolver.update(
                            uri,
                            completed,
                            null,
                            null
                        )

                        savedLocation = uri.toString()
                    } catch (error: Exception) {
                        contentResolver.delete(uri, null, null)
                        throw error
                    }
                } else {
                    val directory = File(
                        getExternalFilesDir(
                            Environment.DIRECTORY_PICTURES
                        ),
                        "SmoothCam"
                    )

                    if (!directory.exists() && !directory.mkdirs()) {
                        error("Tidak dapat membuat direktori foto")
                    }

                    val file = File(directory, filename)
                    file.writeBytes(jpeg)

                    MediaScannerConnection.scanFile(
                        this,
                        arrayOf(file.absolutePath),
                        arrayOf("image/jpeg"),
                        null
                    )

                    savedLocation = file.absolutePath
                }
            } catch (error: Exception) {
                Log.e("SmoothCamPhoto", "Photo save failed", error)
            }

            runOnUiThread {
                if (savedLocation != null) {
                    chromeView.setStatus(
                        "FOTO TERSIMPAN · ${jpeg.size / 1024} KB"
                    )
                    Toast.makeText(
                        this,
                        "Foto berhasil disimpan",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    chromeView.setStatus("GAGAL MENYIMPAN FOTO")
                    Toast.makeText(
                        this,
                        "Penyimpanan foto gagal",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }, "SmoothCam-PhotoSave").start()
    }

    private fun stopCamera() {
        val current = cameraController
        cameraController = null
        recording = false
        current?.close()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (requestCode == AUDIO_PERMISSION_REQUEST) {
            if (
                grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            ) {
                cameraController?.let(::createVideoOutput)
            } else {
                chromeView.setStatus("IZIN MIKROFON DITOLAK")
                Toast.makeText(this, "Izin mikrofon diperlukan untuk merekam video dengan audio", Toast.LENGTH_LONG).show()
            }
            return
        }

        if (requestCode != CAMERA_PERMISSION_REQUEST) return

        if (
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            val texture = activeSurfaceTexture

            if (activityResumed && texture != null) {
                startCameraForSurface(texture)
            }
        } else {
            chromeView.setStatus(
                getString(R.string.preview_permission)
            )
            Toast.makeText(
                this,
                R.string.camera_permission_required,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    companion object {
        private const val CAMERA_PERMISSION_REQUEST = 501
        private const val AUDIO_PERMISSION_REQUEST = 502
    }
}
