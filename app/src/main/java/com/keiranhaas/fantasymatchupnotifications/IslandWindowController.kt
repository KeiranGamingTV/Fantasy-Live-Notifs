package com.keiranhaas.fantasymatchupnotifications

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class IslandWindowController(
    private val service: AccessibilityService
) {

    companion object {
        private const val STIFFNESS = 420f
        private const val DAMPING_RATIO = 0.78f
        private const val MAX_FRAME_SECONDS = 1f / 30f
    }

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val displayManager = service.getSystemService(DisplayManager::class.java)

    private val view = DynamicIslandView(service).apply {
        onTapInside = { toggle() }
        onTapOutside = { collapse() }
    }

    private var params: WindowManager.LayoutParams? = null
    private var attached = false

    private var value = 0f
    private var velocity = 0f
    private var target = 0f
    private var lastFrameNanos = 0L
    private var frameScheduled = false

    private val damping = 2f * sqrt(STIFFNESS) * DAMPING_RATIO

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        frameScheduled = false
        stepSpring(frameTimeNanos)
    }

    fun show(snapshot: FantasySnapshot) {
        view.snapshot = snapshot
        updateGeometry(snapshot)

        if (!attached) {
            attach()
        } else {
            applyWindowBounds()
        }
    }

    fun hide() {
        cancelFrames()
        value = 0f
        velocity = 0f
        target = 0f
        view.progress = 0f

        if (attached) {
            runCatching { windowManager.removeView(view) }
            attached = false
        }
        params = null
    }

    fun onConfigurationChanged() {
        val snapshot = view.snapshot ?: return
        cancelFrames()
        value = 0f
        velocity = 0f
        target = 0f
        view.progress = 0f
        updateGeometry(snapshot)
        applyWindowBounds()
    }

    private fun toggle() {
        if (target >= 0.5f) collapse() else expand()
    }

    private fun expand() {
        if (!attached || target == 1f) return
        target = 1f
        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        applyWindowBounds()
        startFrames()
    }

    private fun collapse() {
        if (!attached || target == 0f) return
        target = 0f
        startFrames()
    }

    private fun attach() {
        val layoutParams = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            title = "FantasyLiveNotifsIsland"
        }

        params = layoutParams
        setBounds(layoutParams, currentWindowRect())

        try {
            windowManager.addView(view, layoutParams)
            attached = true
        } catch (_: Exception) {
            attached = false
            params = null
        }
    }

    private fun applyWindowBounds() {
        val layoutParams = params ?: return
        if (!attached) return

        val before = intArrayOf(layoutParams.x, layoutParams.y, layoutParams.width, layoutParams.height)
        setBounds(layoutParams, currentWindowRect())
        val after = intArrayOf(layoutParams.x, layoutParams.y, layoutParams.width, layoutParams.height)

        if (!before.contentEquals(after)) {
            runCatching { windowManager.updateViewLayout(view, layoutParams) }
        }
        view.invalidate()
    }

    private fun currentWindowRect(): RectF {
        val margin = view.dp(2f)
        val rect = RectF(view.compactRect)

        if (target > 0f || value > 0.001f) {
            rect.union(view.expandedRect)
            rect.inset(-view.dp(12f), -view.dp(12f))
        } else {
            rect.inset(-margin, -margin)
        }

        return rect
    }

    private fun setBounds(layoutParams: WindowManager.LayoutParams, rect: RectF) {
        val left = floor(rect.left).toInt()
        val top = max(0, floor(rect.top).toInt())
        val right = ceil(rect.right).toInt()
        val bottom = ceil(rect.bottom).toInt()

        layoutParams.x = left
        layoutParams.y = top
        layoutParams.width = max(1, right - left)
        layoutParams.height = max(1, bottom - top)

        view.windowOrigin.set(left.toFloat(), top.toFloat())
    }

    private fun updateGeometry(snapshot: FantasySnapshot) {
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val screenWidth = runCatching {
            windowManager.maximumWindowMetrics.bounds.width().toFloat()
        }.getOrElse {
            service.resources.displayMetrics.widthPixels.toFloat()
        }

        val hole = display?.cutout?.boundingRectTop
            ?.takeIf { !it.isEmpty }
            ?.let { RectF(it) }

        val edge = view.dp(8f)
        val holeHeight = hole?.height() ?: 0f
        val compactHeight = max(view.dp(34f), holeHeight + view.dp(10f))
        val centerX = hole?.centerX() ?: (screenWidth / 2f)
        val centerY = hole?.centerY() ?: (view.dp(6f) + compactHeight / 2f)

        val gap = (hole?.width() ?: view.dp(12f)) + view.dp(10f)
        val compactWidth = min(
            gap + view.compactSideWidth(snapshot) * 2f,
            screenWidth - edge * 2f
        )

        val compactTop = max(view.dp(2f), centerY - compactHeight / 2f)
        val compactLeft = (centerX - compactWidth / 2f)
            .coerceIn(edge, screenWidth - edge - compactWidth)

        view.compactRect.set(
            compactLeft,
            compactTop,
            compactLeft + compactWidth,
            compactTop + compactHeight
        )

        val expandedWidth = min(screenWidth - edge * 2f, view.dp(420f))
        val expandedHeight = compactHeight + view.dp(124f)
        val expandedLeft = (centerX - expandedWidth / 2f)
            .coerceIn(edge, screenWidth - edge - expandedWidth)

        view.expandedRect.set(
            expandedLeft,
            compactTop,
            expandedLeft + expandedWidth,
            compactTop + expandedHeight
        )

        view.cutoutRect = hole
    }

    private fun startFrames() {
        if (frameScheduled) return
        lastFrameNanos = 0L
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun cancelFrames() {
        if (frameScheduled) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            frameScheduled = false
        }
    }

    private fun stepSpring(frameTimeNanos: Long) {
        val seconds = if (lastFrameNanos == 0L) {
            1f / 60f
        } else {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, MAX_FRAME_SECONDS)
        }
        lastFrameNanos = frameTimeNanos

        val steps = 4
        val h = seconds / steps
        repeat(steps) {
            val acceleration = -STIFFNESS * (value - target) - damping * velocity
            velocity += acceleration * h
            value += velocity * h
        }

        val settled = abs(value - target) < 0.001f && abs(velocity) < 0.01f

        if (settled) {
            value = target
            velocity = 0f
            view.progress = value
            if (target == 0f) {
                applyWindowBounds()
            }
            return
        }

        view.progress = value
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }
}