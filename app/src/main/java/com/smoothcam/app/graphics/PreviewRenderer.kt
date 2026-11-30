package com.smoothcam.app.graphics

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.Looper
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Renders the Camera2 SurfaceTexture through one GLES external-OES texture. */
class PreviewRenderer(
    private val requestRender: () -> Unit,
    private val listener: Listener
) : android.opengl.GLSurfaceView.Renderer {

    interface Listener {
        fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture)
        fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture)
        fun onRendererError(message: String)
    }

    @Volatile
    var currentSurfaceTexture: SurfaceTexture? = null
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private val frameAvailable = AtomicBoolean(false)
    private var oesTextureId = 0
    private var program = 0
    private var positionLocation = -1
    private var texCoordLocation = -1
    private var textureMatrixLocation = -1
    private var samplerLocation = -1
    private var surfaceTextureMatrix = FloatArray(16)

    private val vertices: FloatBuffer = floatBuffer(
        floatArrayOf(
            -1f, -1f, 0f,
             1f, -1f, 0f,
            -1f,  1f, 0f,
             1f,  1f, 0f
        )
    )
    private val textureCoordinates: FloatBuffer = floatBuffer(
        floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )
    )

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        currentSurfaceTexture?.let { oldTexture ->
            listener.onSurfaceTextureDestroyed(oldTexture)
            oldTexture.setOnFrameAvailableListener(null)
            runCatching { oldTexture.release() }
        }
        currentSurfaceTexture = null
        frameAvailable.set(false)
        hasReceivedFrame = false

        GLES30.glClearColor(0.035f, 0.043f, 0.063f, 1f)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)

        try {
            program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            positionLocation = GLES30.glGetAttribLocation(program, "aPosition")
            texCoordLocation = GLES30.glGetAttribLocation(program, "aTexCoord")
            textureMatrixLocation = GLES30.glGetUniformLocation(program, "uTexMatrix")
            samplerLocation = GLES30.glGetUniformLocation(program, "uTexture")
            createExternalTexture()

            val texture = SurfaceTexture(oesTextureId)
            texture.setOnFrameAvailableListener({
                frameAvailable.set(true)
                requestRender()
            }, mainHandler)
            currentSurfaceTexture = texture
            listener.onSurfaceTextureAvailable(texture)
            requestRender()
        } catch (error: Exception) {
            listener.onRendererError(error.message ?: error.javaClass.simpleName)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val texture = currentSurfaceTexture ?: return
        if (program == 0 || oesTextureId == 0) return
        if (frameAvailable.getAndSet(false)) {
            try {
                texture.updateTexImage()
                texture.getTransformMatrix(surfaceTextureMatrix)
                hasReceivedFrame = true
            } catch (error: RuntimeException) {
                listener.onRendererError(error.message ?: "SurfaceTexture update failed")
                return
            }
        } else if (!hasReceivedFrame) {
            return
        }

        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glUniform1i(samplerLocation, 0)
        GLES30.glUniformMatrix4fv(textureMatrixLocation, 1, false, surfaceTextureMatrix, 0)

        vertices.position(0)
        GLES30.glEnableVertexAttribArray(positionLocation)
        GLES30.glVertexAttribPointer(positionLocation, 3, GLES30.GL_FLOAT, false, 0, vertices)

        textureCoordinates.position(0)
        GLES30.glEnableVertexAttribArray(texCoordLocation)
        GLES30.glVertexAttribPointer(texCoordLocation, 2, GLES30.GL_FLOAT, false, 0, textureCoordinates)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(positionLocation)
        GLES30.glDisableVertexAttribArray(texCoordLocation)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
    }

    @Volatile
    private var hasReceivedFrame = false

    private fun createExternalTexture() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        oesTextureId = ids[0]
        check(oesTextureId != 0) { "Failed to allocate external OES texture" }
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_MIN_FILTER,
            GLES30.GL_LINEAR
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_MAG_FILTER,
            GLES30.GL_LINEAR
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_WRAP_S,
            GLES30.GL_CLAMP_TO_EDGE
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_WRAP_T,
            GLES30.GL_CLAMP_TO_EDGE
        )
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vertex = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fragment = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        val result = GLES30.glCreateProgram()
        check(result != 0) { "Failed to create GLES program" }
        GLES30.glAttachShader(result, vertex)
        GLES30.glAttachShader(result, fragment)
        GLES30.glBindAttribLocation(result, 0, "aPosition")
        GLES30.glBindAttribLocation(result, 1, "aTexCoord")
        GLES30.glLinkProgram(result)
        val status = IntArray(1)
        GLES30.glGetProgramiv(result, GLES30.GL_LINK_STATUS, status, 0)
        GLES30.glDeleteShader(vertex)
        GLES30.glDeleteShader(fragment)
        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(result)
            GLES30.glDeleteProgram(result)
            error("GLES program link failed: $log")
        }
        return result
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        check(shader != 0) { "Failed to create GLES shader" }
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            error("GLES shader compile failed: $log")
        }
        return shader
    }

    private fun floatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(values); position(0) }

    companion object {
        private const val VERTEX_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """
    }
}
