package com.keiranhaas.fantasymatchupnotifications

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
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

    private val islandView = DynamicIslandView(service)

    private val touchView = TouchView(service).apply {
        onTapInside = { toggle() }
        onTapOutside = { collapse() }
    }

    private var drawParams: WindowManager.LayoutParams? = null
    private var touchParams: WindowManager.LayoutParams? = null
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
        islandView.snapshot = snapshot
        touchView.contentDescription = islandView.contentDescription
        updateGeometry(snapshot)

        if (!attached) {
            attach()
        } else {
            applyDrawBounds()
            applyTouchBounds()
        }
    }

    fun hide() {
        cancelFrames()
        resetSpring()

        if (attached) {
            runCatching { windowManager.removeView(touchView) }
            runCatching { windowManager.removeView(islandView) }
            attached = false
        }
        drawParams = null
        touchParams = null
    }

    fun onConfigurationChanged() {
        val snapshot = islandView.snapshot ?: return
        cancelFrames()
        resetSpring()
        updateGeometry(snapshot)
        applyDrawBounds()
        applyTouchBounds()
    }

    private fun resetSpring() {
        value = 0f
        velocity = 0f
        target = 0f
        islandView.collapsing = false
        islandView.progress = 0f
    }

    private fun toggle() {
        if (target >= 0.5f) collapse() else expand()
    }

    private fun expand() {
        if (!attached || target == 1f) return
        target = 1f
        islandView.collapsing = false
        touchView.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        applyTouchBounds()
        startFrames()
    }

    private fun collapse() {
        if (!attached || target == 0f) return
        target = 0f
        islandView.collapsing = true
        applyTouchBounds()
        startFrames()
    }

    private fun baseParams(flags: Int): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        }
    }

    private fun attach() {
        val draw = baseParams(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply {
            title = "FantasyLiveNotifsIsland"
        }
        val touch = baseParams(
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        ).apply {
            title = "FantasyLiveNotifsIslandTouch"
        }

        drawParams = draw
        touchParams = touch
        setBounds(draw, drawWindowRect())
        setBounds(touch, touchWindowRect())

        try {
            windowManager.addView(islandView, draw)
            windowManager.addView(touchView, touch)
            attached = true
        } catch (_: Exception) {
            runCatching { windowManager.removeView(touchView) }
            runCatching { windowManager.removeView(islandView) }
            attached = false
            drawParams = null
            touchParams = null
        }
    }

    private fun applyDrawBounds() {
        val params = drawParams ?: return
        if (!attached) return
        if (setBounds(params, drawWindowRect())) {
            runCatching { windowManager.updateViewLayout(islandView, params) }
        }
        islandView.invalidate()
    }

    private fun applyTouchBounds() {
        val params = touchParams ?: return
        if (!attached) return
        if (setBounds(params, touchWindowRect())) {
            runCatching { windowManager.updateViewLayout(touchView, params) }
        }
    }

    private fun drawWindowRect(): RectF {
        return RectF(
            0f,
            0f,
            screenWidth(),
            islandView.expandedRect.bottom + islandView.dp(16f)
        )
    }

    private fun touchWindowRect(): RectF {
        return if (target > 0f) {
            RectF(islandView.expandedRect)
        } else {
            RectF(islandView.compactRect).apply {
                inset(-islandView.dp(4f), -islandView.dp(4f))
            }
        }
    }

    private fun setBounds(params: WindowManager.LayoutParams, rect: RectF): Boolean {
        val left = max(0, floor(rect.left).toInt())
        val top = max(0, floor(rect.top).toInt())
        val width = max(1, ceil(rect.right).toInt() - left)
        val height = max(1, ceil(rect.bottom).toInt() - top)

        val changed = params.x != left || params.y != top ||
                params.width != width || params.height != height

        params.x = left
        params.y = top
        params.width = width
        params.height = height
        return changed
    }

    private fun screenWidth(): Float {
        return runCatching {
            windowManager.maximumWindowMetrics.bounds.width().toFloat()
        }.getOrElse {
            service.resources.displayMetrics.widthPixels.toFloat()
        }
    }

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun statusBarHeight(): Float {
        val fromInsets = runCatching {
            windowManager.maximumWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
                .top
        }.getOrDefault(0)

        if (fromInsets > 0) return fromInsets.toFloat()

        val id = service.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id != 0) {
            service.resources.getDimensionPixelSize(id).toFloat()
        } else {
            islandView.dp(24f)
        }
    }

    private fun updateGeometry(snapshot: FantasySnapshot) {
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val screenWidth = screenWidth()
        val statusBar = statusBarHeight()

        val hole = display?.cutout?.boundingRectTop
            ?.takeIf { !it.isEmpty }
            ?.let { RectF(it) }

        val edge = islandView.dp(8f)
        val verticalGap = islandView.dp(2f)
        val compactHeight = max(islandView.dp(20f), statusBar - verticalGap * 2f)
        val centerX = hole?.centerX() ?: (screenWidth / 2f)

        islandView.setCompactHeight(compactHeight)

        val holeWidth = hole?.width()?.coerceAtMost(compactHeight) ?: islandView.dp(12f)
        val gap = holeWidth + islandView.dp(10f)
        val compactWidth = min(
            gap + islandView.compactSideWidth(snapshot) * 2f,
            screenWidth - edge * 2f
        )

        val compactTop = verticalGap
        val compactLeft = (centerX - compactWidth / 2f)
            .coerceIn(edge, screenWidth - edge - compactWidth)

        islandView.compactRect.set(
            compactLeft,
            compactTop,
            compactLeft + compactWidth,
            compactTop + compactHeight
        )

        val expandedWidth = min(screenWidth - edge * 2f, islandView.dp(420f))
        val expandedHeight = compactHeight + islandView.dp(124f)
        val expandedLeft = (centerX - expandedWidth / 2f)
            .coerceIn(edge, screenWidth - edge - expandedWidth)

        islandView.expandedRect.set(
            expandedLeft,
            compactTop,
            expandedLeft + expandedWidth,
            compactTop + expandedHeight
        )

        islandView.windowOrigin.set(0f, 0f)
        islandView.cutoutRect = hole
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

        if (abs(value - target) < 0.001f && abs(velocity) < 0.01f) {
            value = target
            velocity = 0f
            islandView.progress = value
            return
        }

        islandView.progress = value
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private class TouchView(context: Context) : View(context) {

        var onTapInside: (() -> Unit)? = null
        var onTapOutside: (() -> Unit)? = null

        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f

        init {
            isClickable = true
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> onTapOutside?.invoke()

                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                }

                MotionEvent.ACTION_UP -> {
                    if (hypot(event.x - downX, event.y - downY) <= touchSlop) {
                        performClick()
                    }
                }
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            onTapInside?.invoke()
            return true
        }
    }
}