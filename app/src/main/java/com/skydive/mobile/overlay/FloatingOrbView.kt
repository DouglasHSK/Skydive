package com.skydive.mobile.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

enum class OrbVisualState {
    IDLE,
    SKYDIVE_LISTEN,
    SKYDIVE_SPEAKING,
    TYPLESS_LISTEN,
    WORKING,
    SPEAKING
}

/**
 * Dual-contrast animated waveform Floating Orb inspired by SkyDive UR (FR-09):
 * - IDLE: matte slate dark orb (#131B2B) with subtle ring (clearly OFF)
 * - SKYDIVE_LISTEN: bright electric sky blue (#0EA5E9) + 5 live RMS waveform bars
 * - SKYDIVE_SPEAKING: bright coral red (#F43F5E) + reactive waveform bars
 * - TYPLESS_LISTEN: vivid emerald green (#10B981) + live waveform bars
 * - WORKING: luminous amber gold (#F59E0B) + rotating energy arc
 * - SPEAKING: royal purple (#8B5CF6) + rhythmic TTS bars
 */
class FloatingOrbView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())

    private var visualState: OrbVisualState = OrbVisualState.IDLE
    private var audioLevel: Float = 0f
    private var smoothedLevel: Float = 0f
    private var countdownText: String? = null
    private var animPhase: Float = 0f
    private var animating = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 9.5f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#CC0F172A")
    }

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!animating) return
            animPhase += 0.16f
            if (animPhase > (2f * PI).toFloat() * 100f) animPhase = 0f
            smoothedLevel += (audioLevel - smoothedLevel) * 0.35f
            invalidate()
            mainHandler.postDelayed(this, 33L) // ~30fps smooth & battery-friendly
        }
    }

    fun setState(state: OrbVisualState, remainingSec: Int? = null) {
        mainHandler.post {
            visualState = state
            countdownText = remainingSec?.let { "${it}s" }
            val shouldAnimate = state != OrbVisualState.IDLE
            if (shouldAnimate && !animating) {
                animating = true
                mainHandler.post(frameRunnable)
            } else if (!shouldAnimate && animating) {
                animating = false
                mainHandler.removeCallbacks(frameRunnable)
            }
            invalidate()
        }
    }

    fun updateAudioLevel(level: Float) {
        audioLevel = level.coerceIn(0f, 1f)
    }

    override fun onDetachedFromWindow() {
        animating = false
        mainHandler.removeCallbacks(frameRunnable)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = (minOf(width, height) / 2f) - (5f * density)

        val (fillHex, ringHex) = when (visualState) {
            OrbVisualState.IDLE -> "#131B2B" to "#475569"
            OrbVisualState.SKYDIVE_LISTEN -> "#0284C7" to "#7DD3FC"
            OrbVisualState.SKYDIVE_SPEAKING -> "#E11D48" to "#FDA4AF"
            OrbVisualState.TYPLESS_LISTEN -> "#059669" to "#6EE7B7"
            OrbVisualState.WORKING -> "#D97706" to "#FDE68A"
            OrbVisualState.SPEAKING -> "#7C3AED" to "#DDD6FE"
        }

        val fillColor = Color.parseColor(fillHex)
        val ringColor = Color.parseColor(ringHex)

        // Outer soft glow when active
        if (visualState != OrbVisualState.IDLE) {
            val pulse = 1f + 0.08f * sin(animPhase * 1.4f) + 0.12f * smoothedLevel
            glowPaint.color = Color.argb(
                75,
                Color.red(ringColor),
                Color.green(ringColor),
                Color.blue(ringColor)
            )
            canvas.drawCircle(cx, cy, (radius * pulse).coerceAtMost(minOf(width, height) / 2f), glowPaint)
        }

        // Main circular orb body
        bgPaint.color = fillColor
        canvas.drawCircle(cx, cy, radius, bgPaint)

        // Outer ring (static or rotating energy arc in WORKING state)
        val arcRect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        if (visualState == OrbVisualState.WORKING) {
            ringPaint.color = Color.argb(80, 253, 230, 138)
            canvas.drawCircle(cx, cy, radius, ringPaint)
            ringPaint.color = ringColor
            val sweepStart = (animPhase * 70f) % 360f
            canvas.drawArc(arcRect, sweepStart, 120f, false, ringPaint)
            canvas.drawArc(arcRect, (sweepStart + 180f) % 360f, 65f, false, ringPaint)
        } else {
            ringPaint.color = ringColor
            canvas.drawCircle(cx, cy, radius, ringPaint)
        }

        // Center visual motif
        when (visualState) {
            OrbVisualState.IDLE -> {
                // Clean subtle dormant 3-dot/mic motif signaling OFF
                barPaint.alpha = 150
                val barW = 3f * density
                val gap = 5.5f * density
                val heights = floatArrayOf(7f, 13f, 7f)
                for (i in heights.indices) {
                    val bx = cx + (i - 1) * gap
                    val bh = heights[i] * density
                    val r = RectF(bx - barW / 2f, cy - bh / 2f, bx + barW / 2f, cy + bh / 2f)
                    canvas.drawRoundRect(r, barW, barW, barPaint)
                }
                barPaint.alpha = 255
            }

            OrbVisualState.SKYDIVE_LISTEN,
            OrbVisualState.SKYDIVE_SPEAKING,
            OrbVisualState.TYPLESS_LISTEN,
            OrbVisualState.SPEAKING -> {
                // 5 live dancing waveform bars
                val barW = 3f * density
                val gap = 5.4f * density
                val baseWeights = floatArrayOf(0.45f, 0.78f, 1.0f, 0.78f, 0.45f)
                val levelBoost = if (visualState == OrbVisualState.SPEAKING) 0.55f else (0.28f + smoothedLevel * 0.72f)
                for (i in 0 until 5) {
                    val wave = 0.5f + 0.5f * sin(animPhase * 2.1f + i * 0.9f)
                    val maxH = radius * 0.85f
                    val h = (5f * density + maxH * baseWeights[i] * levelBoost * (0.45f + 0.55f * wave))
                        .coerceAtMost(radius * 1.15f)
                    val bx = cx + (i - 2) * gap
                    val rect = RectF(bx - barW / 2f, cy - h / 2f, bx + barW / 2f, cy + h / 2f)
                    canvas.drawRoundRect(rect, barW, barW, barPaint)
                }
            }

            OrbVisualState.WORKING -> {
                // Spinning center core dot + pulse ring
                val coreR = (6f + 2.5f * sin(animPhase * 2f)) * density
                barPaint.alpha = 240
                canvas.drawCircle(cx, cy, coreR, barPaint)
                barPaint.alpha = 255
            }
        }

        // Optional idle countdown badge at bottom edge
        countdownText?.let { cd ->
            val pillW = 28f * density
            val pillH = 13f * density
            val py = cy + radius - 2f * density
            val rect = RectF(cx - pillW / 2f, py - pillH / 2f, cx + pillW / 2f, py + pillH / 2f)
            canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, badgeBgPaint)
            val baseline = py - (badgePaint.descent() + badgePaint.ascent()) / 2f
            canvas.drawText(cd, cx, baseline, badgePaint)
        }
    }
}
