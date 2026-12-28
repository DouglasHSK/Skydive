package com.skydive.mobile.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.skydive.mobile.agent.AnnotationType
import com.skydive.mobile.agent.OverlayAnnotation

/**
 * Lightweight bridge allowing AccessibilityService to drive the Skydive visual cursor
 * on the OverlayService's full-screen pass-through canvas.
 */
object CursorAnimatorBridge {
    @Volatile
    private var listener: ((xNorm: Int, yNorm: Int, durationMs: Long, isTap: Boolean) -> Unit)? = null

    fun attach(callback: ((xNorm: Int, yNorm: Int, durationMs: Long, isTap: Boolean) -> Unit)?) {
        listener = callback
    }

    fun animateTo(xNorm: Int, yNorm: Int, durationMs: Long, isTap: Boolean) {
        listener?.invoke(xNorm, yNorm, durationMs, isTap)
    }
}

class AnnotationOverlayView(context: Context) : View(context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var annotations: List<OverlayAnnotation> = emptyList()

    // Animated Skydive cursor state (normalized 0..1000)
    private var cursorVisible = false
    private var cursorX = 500f
    private var cursorY = 500f
    private var rippleProgress = 1f
    private var moveAnimator: ValueAnimator? = null
    private var rippleAnimator: ValueAnimator? = null
    private val hideCursorRunnable = Runnable {
        cursorVisible = false
        invalidate()
    }

    private val density = resources.displayMetrics.density

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#E60F172A")
    }

    private val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * density
        isFakeBoldText = true
    }

    private val cursorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#38BDF8")
    }

    private val cursorStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.WHITE
    }

    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = Color.parseColor("#38BDF8")
    }

    fun setAnnotations(items: List<OverlayAnnotation>) {
        mainHandler.post {
            annotations = items
            invalidate()
        }
    }

    fun clearAnnotations() {
        mainHandler.post {
            annotations = emptyList()
            mainHandler.removeCallbacks(hideCursorRunnable)
            moveAnimator?.cancel()
            rippleAnimator?.cancel()
            cursorVisible = false
            rippleProgress = 1f
            invalidate()
        }
    }

    fun animateCursorTo(xNorm: Int, yNorm: Int, durationMs: Long, isTap: Boolean) {
        mainHandler.post {
            mainHandler.removeCallbacks(hideCursorRunnable)
            val startX = if (cursorVisible) cursorX else xNorm.toFloat()
            val startY = if (cursorVisible) cursorY else yNorm.toFloat()
            cursorVisible = true

            moveAnimator?.cancel()
            moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs.coerceIn(60L, 600L)
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    cursorX = startX + (xNorm - startX) * f
                    cursorY = startY + (yNorm - startY) * f
                    invalidate()
                }
                start()
            }

            if (isTap) {
                rippleAnimator?.cancel()
                rippleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    startDelay = (durationMs * 0.65f).toLong()
                    duration = 420L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { anim ->
                        rippleProgress = anim.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }

            mainHandler.postDelayed(hideCursorRunnable, 1900L)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)

        // 1. Draw Guide Annotations
        for (ann in annotations) {
            val baseColor = parseColorSafe(ann.colorHex)
            val x = ann.xNorm / 1000f * w
            val y = ann.yNorm / 1000f * h
            val x2 = ann.x2Norm / 1000f * w
            val y2 = ann.y2Norm / 1000f * h
            val displayLabel = buildString {
                if (ann.stepBadge != null) append("${ann.stepBadge}. ")
                append(ann.label)
            }.trim()

            when (ann.type) {
                AnnotationType.CIRCLE -> {
                    val radius = 34f * density
                    fillPaint.color = Color.argb(46, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                    strokePaint.color = baseColor
                    canvas.drawCircle(x, y, radius, fillPaint)
                    canvas.drawCircle(x, y, radius, strokePaint)
                    if (displayLabel.isNotBlank()) {
                        drawLabelPill(canvas, displayLabel, x, (y - radius - 16f * density).coerceAtLeast(36f * density), baseColor)
                    }
                }

                AnnotationType.BOX -> {
                    val left = minOf(x, x2)
                    val top = minOf(y, y2)
                    val right = maxOf(x, x2).coerceAtLeast(left + 48f * density)
                    val bottom = maxOf(y, y2).coerceAtLeast(top + 36f * density)
                    val rect = RectF(left, top, right, bottom)
                    fillPaint.color = Color.argb(36, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                    strokePaint.color = baseColor
                    canvas.drawRoundRect(rect, 14f * density, 14f * density, fillPaint)
                    canvas.drawRoundRect(rect, 14f * density, 14f * density, strokePaint)
                    if (displayLabel.isNotBlank()) {
                        drawLabelPill(canvas, displayLabel, (left + right) / 2f, (top - 16f * density).coerceAtLeast(36f * density), baseColor)
                    }
                }

                AnnotationType.POINTER -> {
                    drawCursorArrow(canvas, x, y, baseColor)
                    if (displayLabel.isNotBlank()) {
                        drawLabelPill(canvas, displayLabel, x + 28f * density, y + 36f * density, baseColor)
                    }
                }

                AnnotationType.NOTE -> {
                    val text = displayLabel.ifBlank { "Skydive Note" }
                    drawLabelPill(canvas, text, x, y, baseColor)
                }
            }
        }

        // 2. Draw Skydive Agent Live Cursor
        if (cursorVisible) {
            val cx = cursorX / 1000f * w
            val cy = cursorY / 1000f * h

            if (rippleProgress < 1f) {
                val radius = (10f + 36f * rippleProgress) * density
                ripplePaint.alpha = ((1f - rippleProgress) * 230).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, radius, ripplePaint)
            }

            drawCursorArrow(canvas, cx, cy, Color.parseColor("#38BDF8"))
        }
    }

    private fun drawCursorArrow(canvas: Canvas, x: Float, y: Float, fillColor: Int) {
        val s = density
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 22f * s, y + 13f * s)
            lineTo(x + 11f * s, y + 15f * s)
            lineTo(x + 15f * s, y + 26f * s)
            lineTo(x + 10f * s, y + 28f * s)
            lineTo(x + 6f * s, y + 17f * s)
            lineTo(x - 1f * s, y + 22f * s)
            close()
        }
        cursorFillPaint.color = fillColor
        canvas.drawPath(path, cursorFillPaint)
        canvas.drawPath(path, cursorStrokePaint)
    }

    private fun drawLabelPill(canvas: Canvas, text: String, centerX: Float, centerY: Float, accentColor: Int) {
        val clipped = text.take(44)
        val textW = labelPaint.measureText(clipped)
        val padH = 12f * density
        val padV = 7f * density
        val halfW = textW / 2f + padH
        val halfH = labelPaint.textSize / 2f + padV

        val clampedX = centerX.coerceIn(halfW + 8f * density, (width - halfW - 8f * density).coerceAtLeast(halfW + 8f * density))
        val clampedY = centerY.coerceIn(halfH + 8f * density, (height - halfH - 8f * density).coerceAtLeast(halfH + 8f * density))

        val rect = RectF(clampedX - halfW, clampedY - halfH, clampedX + halfW, clampedY + halfH)
        canvas.drawRoundRect(rect, 18f * density, 18f * density, badgeBgPaint)
        badgeBorderPaint.color = accentColor
        canvas.drawRoundRect(rect, 18f * density, 18f * density, badgeBorderPaint)

        val baseline = clampedY - (labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText(clipped, clampedX - textW / 2f, baseline, labelPaint)
    }

    private fun parseColorSafe(hex: String): Int {
        return try {
            Color.parseColor(hex)
        } catch (_: Exception) {
            Color.parseColor("#38BDF8")
        }
    }
}
