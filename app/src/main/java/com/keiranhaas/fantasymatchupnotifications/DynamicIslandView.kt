package com.keiranhaas.fantasymatchupnotifications

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

class DynamicIslandView(context: Context) : View(context) {

    companion object {
        private val ACCENT = Color.rgb(100, 181, 246)
        private val LEADING = Color.rgb(52, 199, 89)
        private val TRAILING = Color.rgb(255, 69, 58)
        private val MUTED = Color.rgb(160, 160, 168)
    }

    var onTapInside: (() -> Unit)? = null
    var onTapOutside: (() -> Unit)? = null

    val compactRect = RectF()
    val expandedRect = RectF()
    val windowOrigin = PointF()
    var cutoutRect: RectF? = null

    var progress = 0f
        set(value) {
            field = value
            invalidate()
        }

    var snapshot: FantasySnapshot? = null
        set(value) {
            field = value
            contentDescription = value?.let { describe(it) }
            invalidate()
        }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val currentRect = RectF()

    private var downX = 0f
    private var downY = 0f
    private var downInside = false

    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }

    private val compactPaint = textPaint(13f, Color.WHITE, bold = true)
    private val smallPaint = textPaint(12f, MUTED, bold = false)
    private val namePaint = textPaint(14f, Color.WHITE, bold = true)
    private val scorePaint = textPaint(30f, Color.WHITE, bold = true)
    private val statusPaint = textPaint(13f, Color.WHITE, bold = true)

    private val separatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 255, 255, 255)
        strokeWidth = dp(1f)
    }

    private val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT)

    fun dp(value: Float): Float = value * resources.displayMetrics.density

    fun compactSideWidth(snapshot: FantasySnapshot): Float {
        val template = "888.88"
        val left = compactPaint.measureText("${snapshot.myTeamAbbrev} $template")
        val right = compactPaint.measureText("$template ${snapshot.opponentTeamAbbrev}")
        return max(left, right) + dp(14f) + dp(8f)
    }

    override fun onDraw(canvas: Canvas) {
        val p = progress.coerceIn(-0.05f, 1.05f)
        val contentProgress = p.coerceIn(0f, 1f)

        currentRect.set(
            lerp(compactRect.left, expandedRect.left, p) - windowOrigin.x,
            lerp(compactRect.top, expandedRect.top, p) - windowOrigin.y,
            lerp(compactRect.right, expandedRect.right, p) - windowOrigin.x,
            lerp(compactRect.bottom, expandedRect.bottom, p) - windowOrigin.y
        )

        val radius = lerp(compactRect.height() / 2f, dp(30f), contentProgress)
        canvas.drawRoundRect(currentRect, radius, radius, shapePaint)

        val data = snapshot ?: return

        val compactAlpha = (1f - contentProgress / 0.35f).coerceIn(0f, 1f)
        val expandedAlpha = ((contentProgress - 0.55f) / 0.45f).coerceIn(0f, 1f)

        canvas.save()
        canvas.clipRect(currentRect)

        if (compactAlpha > 0f) {
            drawCompact(canvas, currentRect, data, compactAlpha)
        }

        if (expandedAlpha > 0f) {
            drawExpanded(canvas, currentRect, data, expandedAlpha)
        }

        canvas.restore()
    }

    private fun drawCompact(canvas: Canvas, r: RectF, data: FantasySnapshot, alpha: Float) {
        val pad = dp(14f)
        val baseline = centeredBaseline(compactPaint, r.centerY())
        val myAbbrev = "${data.myTeamAbbrev} "
        val myScore = formatScore(data.myScore)
        val opponentScore = formatScore(data.opponentScore)
        val opponentAbbrev = " ${data.opponentTeamAbbrev}"

        compactPaint.textAlign = Paint.Align.LEFT
        drawText(canvas, myAbbrev, r.left + pad, baseline, compactPaint, ACCENT, alpha)
        drawText(
            canvas,
            myScore,
            r.left + pad + compactPaint.measureText(myAbbrev),
            baseline,
            compactPaint,
            Color.WHITE,
            alpha
        )

        compactPaint.textAlign = Paint.Align.RIGHT
        drawText(canvas, opponentAbbrev, r.right - pad, baseline, compactPaint, MUTED, alpha)
        drawText(
            canvas,
            opponentScore,
            r.right - pad - compactPaint.measureText(opponentAbbrev),
            baseline,
            compactPaint,
            Color.WHITE,
            alpha
        )

        if (cutoutRect == null) {
            separatorPaint.alpha = (90 * alpha).toInt()
            val half = r.height() * 0.28f
            canvas.drawLine(r.centerX(), r.centerY() - half, r.centerX(), r.centerY() + half, separatorPaint)
        }
    }

    private fun drawExpanded(canvas: Canvas, r: RectF, data: FantasySnapshot, alpha: Float) {
        val padX = dp(20f)
        val compactHeight = compactRect.height()
        val hole = cutoutRect?.let {
            RectF(
                it.left - windowOrigin.x,
                it.top - windowOrigin.y,
                it.right - windowOrigin.x,
                it.bottom - windowOrigin.y
            )
        }

        val headerBaseline = centeredBaseline(smallPaint, r.top + compactHeight / 2f)
        val headerLeftLimit = (hole?.left ?: r.centerX()) - dp(10f)
        val headerRightStart = (hole?.right ?: r.centerX()) + dp(10f)

        val header = "${data.leagueName} · Week ${data.matchupPeriod}"
        smallPaint.textAlign = Paint.Align.LEFT
        drawText(
            canvas,
            ellipsize(header, smallPaint, headerLeftLimit - (r.left + padX)),
            r.left + padX,
            headerBaseline,
            smallPaint,
            MUTED,
            alpha
        )

        val updated = "Updated ${timeFormat.format(Date(data.updatedAt))}"
        smallPaint.textAlign = Paint.Align.RIGHT
        drawText(
            canvas,
            ellipsize(updated, smallPaint, (r.right - padX) - headerRightStart),
            r.right - padX,
            headerBaseline,
            smallPaint,
            MUTED,
            alpha
        )

        val columnWidth = (r.width() - padX * 2f - dp(16f)) / 2f
        val columnTop = r.top + compactHeight + dp(6f)
        val nameBaseline = columnTop + dp(18f)
        val scoreBaseline = columnTop + dp(54f)
        val projectedBaseline = columnTop + dp(76f)

        namePaint.textAlign = Paint.Align.LEFT
        scorePaint.textAlign = Paint.Align.LEFT
        smallPaint.textAlign = Paint.Align.LEFT
        val leftX = r.left + padX
        drawText(canvas, ellipsize(data.myTeamName, namePaint, columnWidth), leftX, nameBaseline, namePaint, ACCENT, alpha)
        drawText(canvas, formatScore(data.myScore), leftX, scoreBaseline, scorePaint, Color.WHITE, alpha)
        drawText(canvas, "Proj ${formatScore(data.myProjectedScore)}", leftX, projectedBaseline, smallPaint, MUTED, alpha)

        namePaint.textAlign = Paint.Align.RIGHT
        scorePaint.textAlign = Paint.Align.RIGHT
        smallPaint.textAlign = Paint.Align.RIGHT
        val rightX = r.right - padX
        drawText(canvas, ellipsize(data.opponentTeamName, namePaint, columnWidth), rightX, nameBaseline, namePaint, Color.WHITE, alpha)
        drawText(canvas, formatScore(data.opponentScore), rightX, scoreBaseline, scorePaint, Color.WHITE, alpha)
        drawText(canvas, "Proj ${formatScore(data.opponentProjectedScore)}", rightX, projectedBaseline, smallPaint, MUTED, alpha)

        val difference = data.myScore - data.opponentScore
        val (statusText, statusColor) = when {
            abs(difference) < 0.005 -> "Tied" to MUTED
            difference > 0 -> "Leading by ${formatScore(difference)}" to LEADING
            else -> "Trailing by ${formatScore(-difference)}" to TRAILING
        }

        statusPaint.textAlign = Paint.Align.CENTER
        drawText(canvas, statusText, r.centerX(), r.bottom - dp(16f), statusPaint, statusColor, alpha)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> onTapOutside?.invoke()

            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downInside = currentRect.contains(event.x, event.y)
            }

            MotionEvent.ACTION_UP -> {
                if (hypot(event.x - downX, event.y - downY) <= touchSlop) {
                    if (downInside) {
                        performClick()
                    } else {
                        onTapOutside?.invoke()
                    }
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

    private fun drawText(
        canvas: Canvas,
        text: CharSequence,
        x: Float,
        y: Float,
        paint: Paint,
        color: Int,
        alpha: Float
    ) {
        paint.color = color
        paint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
        canvas.drawText(text, 0, text.length, x, y, paint)
    }

    private fun ellipsize(text: String, paint: TextPaint, width: Float): CharSequence {
        if (width <= 0f) return ""
        return TextUtils.ellipsize(text, paint, width, TextUtils.TruncateAt.END)
    }

    private fun centeredBaseline(paint: Paint, centerY: Float): Float {
        val metrics = paint.fontMetrics
        return centerY - (metrics.ascent + metrics.descent) / 2f
    }

    private fun textPaint(sizeSp: Float, color: Int, bold: Boolean): TextPaint {
        return TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.color = color
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                sizeSp,
                resources.displayMetrics
            )
            typeface = if (bold) {
                Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            } else {
                Typeface.DEFAULT
            }
            fontFeatureSettings = "tnum"
        }
    }

    private fun describe(data: FantasySnapshot): String {
        return "${data.myTeamName} ${formatScore(data.myScore)}, " +
                "${data.opponentTeamName} ${formatScore(data.opponentScore)}"
    }

    private fun formatScore(score: Double): String {
        return if (score % 1.0 == 0.0) {
            score.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", score)
        }
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float {
        return start + (end - start) * fraction
    }
}