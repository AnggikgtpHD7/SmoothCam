package com.smoothcam.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.smoothcam.app.audit.RuntimeCodecAudit
import com.smoothcam.app.camera.Camera2Controller
import com.smoothcam.app.graphics.PreviewRenderer

class MainActivity : Activity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: PreviewRenderer
    private lateinit var statusText: TextView

    @Volatile
    private var activeSurfaceTexture: SurfaceTexture? = null

    @Volatile
    private var cameraController: Camera2Controller? = null

    @Volatile
    private var activityResumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        glView = GLSurfaceView(this)
        renderer = PreviewRenderer(
            requestRender = { glView.requestRender() },
            listener = object : PreviewRenderer.Listener {
                override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture) {
                    activeSurfaceTexture = surfaceTexture
                    runOnUiThread {
                        if (activityResumed) startCameraForSurface(surfaceTexture)
                    }
                }

                override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture) {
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
                        statusText.text = getString(R.string.preview_error, message)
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

        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF090B10.toInt())
            addView(
                glView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(24), dp(22), dp(16))
            setBackgroundColor(0x66303440)
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.app_name)
                textSize = 23f
                setTextColor(0xFFFFFFFF.toInt())
            })
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.preview_subtitle)
                textSize = 12f
                setTextColor(0xFFCBD2E1.toInt())
            })
        }
        root.addView(
            header,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )

        statusText = TextView(this).apply {
            text = getString(R.string.preview_waiting)
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setBackgroundColor(0x99090B10.toInt())
        }
        root.addView(
            statusText,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )

        setContentView(root)

        Log.i("SmoothCamAuditBoot", "onCreate reached; DEBUG=${BuildConfig.DEBUG}")

        if (BuildConfig.DEBUG) {
            Thread(
                {
                    Log.i("SmoothCamAuditBoot", "Audit thread started")
                    try {
                        RuntimeCodecAudit.dump(applicationContext)
                        Log.i("SmoothCamAuditBoot", "Audit returned successfully")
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
            Log.w("SmoothCamAuditBoot", "Audit skipped: DEBUG is false")
        }
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        if (::glView.isInitialized) glView.onResume()
        if (hasCameraPermission()) {
            activeSurfaceTexture?.let(::startCameraForSurface)
        } else {
            requestCameraPermission()
        }
    }

    override fun onPause() {
        activityResumed = false
        stopCamera()
        if (::glView.isInitialized) glView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        stopCamera()
        super.onDestroy()
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestCameraPermission() {
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.CAMERA),
            CAMERA_PERMISSION_REQUEST
        )
    }

    private fun startCameraForSurface(surfaceTexture: SurfaceTexture) {
        if (!activityResumed || activeSurfaceTexture !== surfaceTexture) return
        if (!hasCameraPermission()) {
            requestCameraPermission()
            return
        }

        stopCamera()
        statusText.text = getString(R.string.preview_starting)

        lateinit var controller: Camera2Controller
        controller = Camera2Controller(
            this,
            surfaceTexture,
            object : Camera2Controller.Callback {
                override fun onPreviewStarted(cameraId: String, previewSize: android.util.Size) {
                    if (cameraController !== controller || !activityResumed) return
                    statusText.text = getString(
                        R.string.preview_ready,
                        cameraId,
                        previewSize.width,
                        previewSize.height
                    )
                }

                override fun onCameraError(message: String) {
                    if (cameraController !== controller || !activityResumed) return
                    statusText.text = getString(R.string.preview_error, message)
                }
            }
        )
        cameraController = controller
        controller.start()
    }

    private fun stopCamera() {
        val current = cameraController
        cameraController = null
        current?.close()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != CAMERA_PERMISSION_REQUEST) return

        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            val texture = activeSurfaceTexture
            if (activityResumed && texture != null) {
                startCameraForSurface(texture)
            }
        } else {
            statusText.text = getString(R.string.preview_permission)
            Toast.makeText(this, R.string.camera_permission_required, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val CAMERA_PERMISSION_REQUEST = 501
    }
}
