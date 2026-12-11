package com.keiranhaas.fantasymatchupnotifications

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot

class FantasyOverlayService : Service() {

    companion object {

        const val ACTION_SHOW =
            "com.keiranhaas.fantasymatchupnotifications.SHOW_OVERLAY"

        const val ACTION_UPDATE =
            "com.keiranhaas.fantasymatchupnotifications.UPDATE_OVERLAY"

        private const val OVERLAY_WIDTH_DP = 220
        private const val OVERLAY_HEIGHT_DP = 52

        @Volatile
        private var latestSnapshot: FantasySnapshot? = null

        fun show(context: Context) {
            if (!android.provider.Settings.canDrawOverlays(context)) {
                return
            }

            runCatching {
                context.startService(
                    Intent(context, FantasyOverlayService::class.java).apply {
                        action = ACTION_SHOW
                    }
                )
            }
        }

        fun update(
            context: Context,
            snapshot: FantasySnapshot
        ) {
            latestSnapshot = snapshot

            if (!android.provider.Settings.canDrawOverlays(context)) {
                return
            }

            runCatching {
                context.startService(
                    Intent(context, FantasyOverlayService::class.java).apply {
                        action = ACTION_UPDATE
                    }
                )
            }
        }

        fun hide(context: Context) {
            latestSnapshot = null
            context.stopService(
                Intent(context, FantasyOverlayService::class.java)
            )
        }
    }

    private lateinit var windowManager: WindowManager

    private var overlayView: View? = null
    private var windowParams: WindowManager.LayoutParams? = null

    private var scoreLeft: TextView? = null
    private var scoreRight: TextView? = null

    override fun onCreate() {
        super.onCreate()

        windowManager =
            getSystemService(
                WINDOW_SERVICE
            ) as WindowManager
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        showOverlay()
        latestSnapshot?.let(::updateScore)

        return START_NOT_STICKY
    }

    private fun showOverlay() {

        if (overlayView != null) {
            return
        }

        if (
            !android.provider.Settings.canDrawOverlays(this)
        ) {
            stopSelf()
            return
        }

        val root =
            FrameLayout(this).apply {
                setBackgroundColor(Color.TRANSPARENT)
            }

        val capsule =
            createCapsule()

        root.addView(
            capsule,
            FrameLayout.LayoutParams(
                dp(OVERLAY_WIDTH_DP),
                dp(OVERLAY_HEIGHT_DP)
            )
        )

        root.alpha = 0f

        root.setOnClickListener {

            val intent =
                Intent(
                    this,
                    MainActivity::class.java
                ).apply {
                    flags =
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                }

            startActivity(intent)
        }

        val type =
            if (
                Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.O
            ) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

        val params =
            WindowManager.LayoutParams(
                dp(OVERLAY_WIDTH_DP),
                dp(OVERLAY_HEIGHT_DP),
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {

                gravity =
                    Gravity.TOP or
                            Gravity.CENTER_HORIZONTAL

                x = 0

                y = calculateTopOffset()
            }

        try {

            windowManager.addView(
                root,
                params
            )

            overlayView = root
            windowParams = params

            root.animate()
                .alpha(1f)
                .setDuration(220)
                .setInterpolator(
                    DecelerateInterpolator()
                )
                .start()

        } catch (_: Exception) {

            overlayView = null
            windowParams = null

            stopSelf()
        }
    }

    private fun createCapsule(): View {

        val capsule =
            android.widget.LinearLayout(this).apply {

                orientation =
                    android.widget.LinearLayout.HORIZONTAL

                gravity =
                    Gravity.CENTER

                setPadding(
                    dp(14),
                    0,
                    dp(14),
                    0
                )

                background =
                    android.graphics.drawable.GradientDrawable().apply {

                        shape =
                            android.graphics.drawable.GradientDrawable.RECTANGLE

                        cornerRadius =
                            dp(26).toFloat()

                        setColor(
                            Color.BLACK
                        )
                    }
            }

        scoreLeft =
            createScoreText()

        scoreRight =
            createScoreText()

        val divider =
            View(this).apply {

                setBackgroundColor(
                    Color.argb(
                        100,
                        255,
                        255,
                        255
                    )
                )
            }

        capsule.addView(
            scoreLeft,
            android.widget.LinearLayout.LayoutParams(
                0,
                dp(40),
                1f
            )
        )

        capsule.addView(
            divider,
            android.widget.LinearLayout.LayoutParams(
                dp(1),
                dp(22)
            )
        )

        capsule.addView(
            scoreRight,
            android.widget.LinearLayout.LayoutParams(
                0,
                dp(40),
                1f
            )
        )

        return capsule
    }

    private fun createScoreText():
            TextView {

        return TextView(this).apply {

            gravity =
                Gravity.CENTER

            setTextColor(
                Color.WHITE
            )

            textSize = 17f

            typeface =
                android.graphics.Typeface.DEFAULT_BOLD

            text = "—"
        }
    }

    fun updateScore(
        snapshot: FantasySnapshot
    ) {

        val view =
            overlayView
                ?: return

        val left =
            scoreLeft
                ?: return

        val right =
            scoreRight
                ?: return

        val newLeft =
            formatScore(
                snapshot.myScore
            )

        val newRight =
            formatScore(
                snapshot.opponentScore
            )

        animateScoreChange(
            left,
            newLeft
        )

        animateScoreChange(
            right,
            newRight
        )
    }

    private fun animateScoreChange(
        textView: TextView,
        newText: String
    ) {

        if (textView.text.toString() == newText) {
            return
        }

        textView.animate()
            .scaleX(1.12f)
            .scaleY(1.12f)
            .setDuration(100)
            .withEndAction {

                textView.text =
                    newText

                textView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(160)
                    .setInterpolator(
                        DecelerateInterpolator()
                    )
                    .start()
            }
            .start()
    }

    private fun calculateTopOffset(): Int {

        val topInset =
            if (
                Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.R
            ) {

                val metrics =
                    windowManager.currentWindowMetrics

                val insets =
                    metrics.windowInsets.getInsets(
                        WindowInsets.Type.statusBars() or
                                WindowInsets.Type.displayCutout()
                    )

                insets.top

            } else {

                resources.displayMetrics.heightPixels / 30
            }

        /*
         * The capsule is intentionally positioned slightly
         * below the physical cutout/status-bar area.
         *
         * This works across different punch-hole sizes instead
         * of hard-coding a Samsung-specific coordinate.
         */
        return topInset + dp(2)
    }

    private fun removeOverlay() {

        overlayView?.let {

            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }

        overlayView = null
        windowParams = null
        scoreLeft = null
        scoreRight = null
    }

    private fun dp(
        value: Int
    ): Int {

        return (
                value *
                        resources.displayMetrics.density
                ).toInt()
    }

    private fun formatScore(
        score: Double
    ): String {

        return if (
            score % 1.0 == 0.0
        ) {
            score.toInt().toString()
        } else {
            "%.2f".format(score)
        }
    }

    override fun onDestroy() {

        removeOverlay()

        super.onDestroy()
    }

    override fun onBind(
        intent: Intent?
    ): IBinder? = null
}