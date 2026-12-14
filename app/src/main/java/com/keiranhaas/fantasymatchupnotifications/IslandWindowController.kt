package com.keiranhaas.fantasymatchupnotifications

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Bitmap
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
import kotlin.math.PI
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

    private enum class Mode { HIDDEN, COMPACT, EXPANDED }

    private class Spring {
        var value = 0f
        var velocity = 0f
        var target = 0f
        var stiffness = 250f
        var dampingRatio = 0.8f

        fun configure(responseSeconds: Float, damping: Float) {
            val omega = (2.0 * PI / responseSeconds).toFloat()
            stiffness = omega * omega
            dampingRatio = damping
        }

        fun snap(to: Float) {
            value = to
            target = to
            velocity = 0f
        }

        fun step(seconds: Float): Boolean {
            val steps = 4
            val h = seconds / steps
            val damping = 2f * sqrt(stiffness) * dampingRatio
            repeat(steps) {
                val acceleration = -stiffness * (value - target) - damping * velocity
                velocity += acceleration * h
                value += velocity * h
            }
            if (abs(value - target) < 0.5f && abs(velocity) < 8f) {
                value = target
                velocity = 0f
                return true
            }
            return false
        }
    }

    companion object {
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

    private var mode = Mode.HIDDEN
    private var systemUiCovering = false
    private var alignPreview = false
    private val hiddenRect = RectF()

    private val left = Spring()
    private val top = Spring()
    private val right = Spring()
    private val bottom = Spring()
    private val springs = listOf(left, top, right, bottom)

    private var lastFrameNanos = 0L
    private var frameScheduled = false

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        frameScheduled = false
        stepFrame(frameTimeNanos)
    }

    fun show(snapshot: FantasySnapshot) {
        islandView.snapshot = snapshot
        touchView.contentDescription = islandView.contentDescription
        updateGeometry(snapshot)

        if (!attached) {
            snapShapeTo(hiddenRect)
            attach()
            if (!attached) return
            mode = Mode.HIDDEN
            setMode(if (systemUiCovering || alignPreview) Mode.HIDDEN else Mode.COMPACT)
        } else {
            applyDrawBounds()
            retarget()
        }
    }

    fun hide() {
        cancelFrames()
        mode = Mode.HIDDEN

        if (attached) {
            runCatching { windowManager.removeView(touchView) }
            runCatching { windowManager.removeView(islandView) }
            attached = false
        }
        drawParams = null
        touchParams = null
    }

    fun setSystemUiCovering(covering: Boolean) {
        if (systemUiCovering == covering) return
        systemUiCovering = covering
        if (!attached) return
        setMode(if (covering || alignPreview) Mode.HIDDEN else Mode.COMPACT)
    }

    fun setAlignPreview(on: Boolean) {
        if (alignPreview == on) return
        alignPreview = on
        islandView.alignPreview = on
        if (!attached) return
        setMode(if (on || systemUiCovering) Mode.HIDDEN else Mode.COMPACT)
    }

    fun onConfigurationChanged() {
        val snapshot = islandView.snapshot ?: return
        cancelFrames()
        updateGeometry(snapshot)
        applyDrawBounds()
        mode = if (systemUiCovering || alignPreview) Mode.HIDDEN else Mode.COMPACT
        snapShapeTo(targetRect())
        updateContent()
        applyTouchBounds()
    }

    fun setLogos(mine: Bitmap?, opponent: Bitmap?) {
        islandView.myLogo = mine
        islandView.opponentLogo = opponent
    }

    private fun toggle() {
        when (mode) {
            Mode.COMPACT -> {
                touchView.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                setMode(Mode.EXPANDED)
            }
            Mode.EXPANDED -> setMode(Mode.COMPACT)
            Mode.HIDDEN -> Unit
        }
    }

    private fun collapse() {
        if (mode == Mode.EXPANDED) {
            setMode(Mode.COMPACT)
        }
    }

    private fun setMode(newMode: Mode) {
        val previous = mode
        mode = newMode

        when {
            newMode == Mode.EXPANDED -> {
                left.configure(0.42f, 0.74f)
                right.configure(0.42f, 0.74f)
                top.configure(0.48f, 0.8f)
                bottom.configure(0.5f, 0.76f)
            }
            newMode == Mode.HIDDEN -> {
                springs.forEach { it.configure(0.34f, 0.92f) }
            }
            previous == Mode.EXPANDED -> {
                left.configure(0.44f, 0.8f)
                right.configure(0.44f, 0.8f)
                top.configure(0.4f, 0.9f)
                bottom.configure(0.38f, 0.86f)
            }
            else -> {
                left.configure(0.42f, 0.7f)
                right.configure(0.42f, 0.7f)
                top.configure(0.36f, 0.82f)
                bottom.configure(0.36f, 0.82f)
            }
        }

        retarget()
        applyTouchBounds()
    }

    private fun retarget() {
        val target = targetRect()
        left.target = target.left
        top.target = target.top
        right.target = target.right
        bottom.target = target.bottom
        startFrames()
    }

    private fun targetRect(): RectF {
        return when (mode) {
            Mode.HIDDEN -> hiddenRect
            Mode.COMPACT -> islandView.compactRect
            Mode.EXPANDED -> islandView.expandedRect
        }
    }

    private fun snapShapeTo(rect: RectF) {
        left.snap(rect.left)
        top.snap(rect.top)
        right.snap(rect.right)
        bottom.snap(rect.bottom)
        updateContent()
    }

    private fun updateContent() {
        val shape = islandView.shape
        shape.set(left.value, top.value, right.value, bottom.value)

        val compact = islandView.compactRect
        val expanded = islandView.expandedRect

        val growth = ((shape.height() - compact.height()) /
                max(1f, expanded.height() - compact.height())).coerceIn(0f, 1f)

        val widthRange = max(1f, compact.width() - hiddenRect.width())
        val widthFactor = ((shape.width() - hiddenRect.width()) / widthRange).coerceIn(0f, 1f)

        val compactFromGrowth = (1f - growth / 0.3f).coerceIn(0f, 1f)
        val compactFromWidth = ((widthFactor - 0.7f) / 0.3f).coerceIn(0f, 1f)
        islandView.compactAlpha = compactFromGrowth * compactFromWidth

        val expandedAlpha = if (mode == Mode.EXPANDED) {
            ((growth - 0.15f) / 0.5f).coerceIn(0f, 1f)
        } else {
            ((growth - 0.55f) / 0.35f).coerceIn(0f, 1f)
        }
        islandView.expandedAlpha = expandedAlpha * expandedAlpha
        islandView.expandedScale = 0.9f + 0.1f * growth

        islandView.invalidate()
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

        val touchable = mode != Mode.HIDDEN
        val flags = if (touchable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        val flagsChanged = flags != params.flags
        params.flags = flags

        if (setBounds(params, touchWindowRect()) || flagsChanged) {
            runCatching { windowManager.updateViewLayout(touchView, params) }
        }
    }

    private fun drawWindowRect(): RectF {
        return RectF(
            0f,
            0f,
            screenWidth(),
            islandView.expandedRect.bottom + islandView.dp(24f)
        )
    }

    private fun touchWindowRect(): RectF {
        return when (mode) {
            Mode.EXPANDED -> RectF(islandView.expandedRect)
            Mode.COMPACT -> RectF(islandView.compactRect).apply {
                inset(-islandView.dp(4f), -islandView.dp(4f))
            }
            Mode.HIDDEN -> RectF(hiddenRect)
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

        val prefs = AppPrefs(service)
        val side = prefs.cameraSide

        val edge = islandView.dp(8f)
        val verticalGap = islandView.dp(2f)
        val compactHeight = max(islandView.dp(20f), statusBar - verticalGap * 2f)

        val holeCenterX = hole?.centerX()
        val baseCenterX = when (side) {
            CameraSide.LEFT ->
                holeCenterX?.takeIf { it < screenWidth / 3f } ?: islandView.dp(32f)
            CameraSide.RIGHT ->
                holeCenterX?.takeIf { it > screenWidth * 2f / 3f }
                    ?: (screenWidth - islandView.dp(32f))
            CameraSide.CENTER -> holeCenterX ?: (screenWidth / 2f)
        }
        val centerX = baseCenterX + prefs.islandOffsetX

        islandView.setCompactHeight(compactHeight)

        val baseDiameter = hole?.let { min(min(it.width(), it.height()), compactHeight) }
            ?: islandView.dp(12f)
        val hiddenWidth = max(2f, baseDiameter + prefs.islandWidthAdjust)
        val hiddenHeight = max(2f, baseDiameter + prefs.islandHeightAdjust)

        val sideWidth = islandView.compactSideWidth(snapshot)
        val cameraBlock = hiddenWidth + islandView.dp(12f)
        val holeWidth = hole?.width()?.coerceAtMost(compactHeight) ?: islandView.dp(12f)

        val compactWidth = min(
            if (side == CameraSide.CENTER) {
                holeWidth + islandView.dp(6f) + sideWidth * 2f
            } else {
                sideWidth * 2f - islandView.dp(3f) + cameraBlock
            },
            screenWidth - edge * 2f
        )

        val compactTop = verticalGap + prefs.islandOffsetY
        val compactLeft = when (side) {
            CameraSide.CENTER -> centerX - compactWidth / 2f
            CameraSide.LEFT -> centerX - hiddenWidth / 2f - islandView.dp(6f)
            CameraSide.RIGHT -> centerX + hiddenWidth / 2f + islandView.dp(6f) - compactWidth
        }.coerceIn(edge, screenWidth - edge - compactWidth)

        islandView.compactRect.set(
            compactLeft,
            compactTop,
            compactLeft + compactWidth,
            compactTop + compactHeight
        )

        val expandedWidth = min(screenWidth - edge * 2f, islandView.dp(420f))
        val expandedHeight = compactHeight + islandView.dp(112f)
        val expandedLeft = when (side) {
            CameraSide.CENTER -> centerX - expandedWidth / 2f
            CameraSide.LEFT -> compactLeft
            CameraSide.RIGHT -> compactLeft + compactWidth - expandedWidth
        }.coerceIn(edge, screenWidth - edge - expandedWidth)

        islandView.expandedRect.set(
            expandedLeft,
            compactTop,
            expandedLeft + expandedWidth,
            compactTop + expandedHeight
        )

        val hiddenCenterY = (hole?.centerY() ?: islandView.compactRect.centerY()) +
                prefs.islandOffsetY
        hiddenRect.set(
            centerX - hiddenWidth / 2f,
            hiddenCenterY - hiddenHeight / 2f,
            centerX + hiddenWidth / 2f,
            hiddenCenterY + hiddenHeight / 2f
        )

        islandView.cameraSide = side
        islandView.cameraBlock = cameraBlock
        islandView.cameraRect.set(hiddenRect)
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

    private fun stepFrame(frameTimeNanos: Long) {
        val seconds = if (lastFrameNanos == 0L) {
            1f / 60f
        } else {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, MAX_FRAME_SECONDS)
        }
        lastFrameNanos = frameTimeNanos

        var settled = true
        springs.forEach { spring ->
            if (!spring.step(seconds)) settled = false
        }

        updateContent()

        if (!settled) {
            frameScheduled = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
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