package com.smoothcam.app.graphics

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

class CameraChromeView(
    context: Context,
    private val onShutter: () -> Unit,
    private val onModeSelected: (String) -> Unit
) : View(context) {

    private val density = resources.displayMetrics.density
    private var status = "WAITING FOR CAMERA"
    private var shutterPressed = false
    private var pressedControl: String? = null
    private var activeMode = "PHOTO"

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    init {
        isClickable = true
        contentDescription = "SmoothCam camera controls"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setActiveMode(mode: String) {
        activeMode = mode
        postInvalidateOnAnimation()
    }

    fun setStatus(value: String) {
        status = value.uppercase().take(42)
        postInvalidateOnAnimation()
    }

    private fun dp(value: Float) = value * density

    private fun glass(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float
    ) {
        rect.set(left, top, right, bottom)

        paint.style = Paint.Style.FILL
        paint.shader = android.graphics.LinearGradient(
            left, top, left, bottom,
            intArrayOf(0xD9252D3B.toInt(), 0xC9141923.toInt()),
            null,
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.color = 0x42FFFFFF
        canvas.drawRoundRect(rect, radius, radius, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.color = 0x20FFFFFF
        canvas.drawLine(
            left + radius,
            top + dp(1f),
            right - radius,
            top + dp(1f),
            paint
        )
        paint.style = Paint.Style.FILL
    }

    private fun text(
        canvas: Canvas,
        value: String,
        x: Float,
        y: Float,
        size: Float,
        color: Int,
        bold: Boolean = false,
        align: Paint.Align = Paint.Align.LEFT
    ) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.textSize = dp(size)
        paint.textAlign = align
        paint.typeface = Typeface.create(
            if (bold) "sans-serif-semibold" else "sans-serif",
            Typeface.NORMAL
        )
        canvas.drawText(value, x, y, paint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        drawTopBar(canvas, w)
        drawFocusReticle(canvas, w, h)
        drawBottomControls(canvas, w, h)
    }

    private fun drawTopBar(canvas: Canvas, width: Float) {
        val margin = dp(18f)
        val top = dp(18f)
        val height = dp(62f)

        glass(
            canvas,
            margin,
            top,
            width - margin,
            top + height,
            dp(23f)
        )

        text(
            canvas,
            "SMOOTH",
            margin + dp(17f),
            top + dp(29f),
            17f,
            Color.WHITE,
            true
        )
        text(
            canvas,
            "CAM",
            margin + dp(18f),
            top + dp(45f),
            9f,
            0xFFB8C9E8.toInt(),
            true
        )

        val liveX = width - margin - dp(18f)
        paint.color = 0xFF73E0AF.toInt()
        canvas.drawCircle(liveX - dp(76f), top + dp(31f), dp(3.5f), paint)

        text(
            canvas,
            "CAMERA LIVE",
            liveX,
            top + dp(35f),
            10f,
            0xFFE5EAF4.toInt(),
            true,
            Paint.Align.RIGHT
        )
    }

    private fun drawFocusReticle(canvas: Canvas, width: Float, height: Float) {
        val cx = width / 2f
        val cy = height * 0.43f
        val half = dp(23f)
        val length = dp(10f)

        paint.color = 0x66FFFFFF
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.5f)

        // Focus brackets
        canvas.drawLine(cx - half, cy - half, cx - half + length, cy - half, paint)
        canvas.drawLine(cx - half, cy - half, cx - half, cy - half + length, paint)

        canvas.drawLine(cx + half, cy - half, cx + half - length, cy - half, paint)
        canvas.drawLine(cx + half, cy - half, cx + half, cy - half + length, paint)

        canvas.drawLine(cx - half, cy + half, cx - half + length, cy + half, paint)
        canvas.drawLine(cx - half, cy + half, cx - half, cy + half - length, paint)

        canvas.drawLine(cx + half, cy + half, cx + half - length, cy + half, paint)
        canvas.drawLine(cx + half, cy + half, cx + half, cy + half - length, paint)

        paint.style = Paint.Style.FILL
    }

    private fun drawBottomControls(canvas: Canvas, width: Float, height: Float) {
        val margin = dp(14f)
        val bottom = height - dp(12f)
        val panelTop = bottom - dp(190f)

        glass(
            canvas,
            margin,
            panelTop,
            width - margin,
            bottom,
            dp(31f)
        )

        val centerX = width / 2f

        // Capture status
        glass(
            canvas,
            centerX - dp(112f),
            panelTop + dp(12f),
            centerX + dp(112f),
            panelTop + dp(44f),
            dp(16f)
        )

        val displayStatus = when {
            status.length > 30 -> status.take(27) + "..."
            else -> status
        }

        text(
            canvas,
            displayStatus,
            centerX,
            panelTop + dp(32f),
            9f,
            0xFFDCE5F5.toInt(),
            true,
            Paint.Align.CENTER
        )

        // Mode selector.
        val modeY = panelTop + dp(76f)
        val modes = listOf(
            "VIDEO" to (centerX - dp(91f)),
            "PHOTO" to centerX,
            "PRO" to (centerX + dp(91f))
        )

        for ((mode, modeX) in modes) {
            if (mode == activeMode) {
                glass(
                    canvas,
                    modeX - dp(34f),
                    modeY - dp(22f),
                    modeX + dp(34f),
                    modeY + dp(9f),
                    dp(15f)
                )
            }

            text(
                canvas,
                mode,
                modeX,
                modeY,
                10f,
                if (mode == activeMode) Color.WHITE else 0xFF737D90.toInt(),
                true,
                Paint.Align.CENTER
            )
        }

        // Dedicated camera shutter
        val shutterY = bottom - dp(52f)
        val outerRadius = dp(34f)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2f)
        paint.color = 0xFFBBD0FA.toInt()
        canvas.drawCircle(centerX, shutterY, outerRadius, paint)

        paint.style = Paint.Style.FILL
        paint.color = if (shutterPressed) {
            0xFFD5E1F7.toInt()
        } else {
            Color.WHITE
        }
        canvas.drawCircle(
            centerX,
            shutterY,
            if (shutterPressed) dp(25f) else dp(28f),
            paint
        )

        paint.color = 0xFF202A3B.toInt()
        canvas.drawCircle(centerX, shutterY, dp(3f), paint)
    }

    private fun shutterCenterY(): Float = height - dp(12f + 52f)

    private fun modeAt(x: Float, y: Float): String? {
        val centerX = width / 2f
        val modeY = height - dp(12f + 190f) + dp(76f)

        if (y < modeY - dp(25f) || y > modeY + dp(12f)) return null

        return when {
            abs(x - (centerX - dp(91f))) <= dp(42f) -> "VIDEO"
            abs(x - centerX) <= dp(42f) -> "PHOTO"
            abs(x - (centerX + dp(91f))) <= dp(42f) -> "PRO"
            else -> null
        }
    }

    private fun controlAt(x: Float, y: Float): String? {
        val shutterInside =
            abs(x - width / 2f) <= dp(48f) &&
            abs(y - shutterCenterY()) <= dp(48f)

        if (shutterInside) return "SHUTTER"
        return modeAt(x, y)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedControl = controlAt(event.x, event.y)
                shutterPressed = pressedControl == "SHUTTER"
                invalidate()
                return pressedControl != null
            }

            MotionEvent.ACTION_UP -> {
                val pressed = pressedControl
                val released = controlAt(event.x, event.y)

                pressedControl = null
                shutterPressed = false
                invalidate()

                if (pressed != null && pressed == released) {
                    if (pressed == "SHUTTER") {
                        performClick()
                    } else {
                        onModeSelected(pressed)
                    }
                }
                return pressed != null
            }

            MotionEvent.ACTION_CANCEL -> {
                pressedControl = null
                shutterPressed = false
                invalidate()
                return true
            }
        }
        return pressedControl != null
    }

    override fun performClick(): Boolean {
        super.performClick()
        onShutter()
        return true
    }
}
