package com.keiranhaas.fantasymatchupnotifications

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class DynamicIslandView(context: Context) : View(context) {

    companion object {
        private val ACCENT = Color.rgb(100, 181, 246)
        private val LEADING = Color.rgb(52, 199, 89)
        private val TRAILING = Color.rgb(255, 69, 58)
        private val MUTED = Color.rgb(160, 160, 168)
    }

    val compactRect = RectF()
    val expandedRect = RectF()
    val shape = RectF()
    var cutoutRect: RectF? = null

    var compactAlpha = 1f
    var expandedAlpha = 0f
    var expandedScale = 1f

    var snapshot: FantasySnapshot? = null
        set(value) {
            field = value
            contentDescription = value?.let { describe(it) }
            invalidate()
        }

    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }

    private val compactPaint = textPaint(13f, Color.WHITE, bold = true)
    private val smallPaint = textPaint(12f, MUTED, bold = false)
    private val namePaint = textPaint(14f, Color.WHITE, bold = true)
    private val scorePaint = textPaint(30f, Color.WHITE, bold = true)
    private val statusPaint = textPaint(13f, Color.WHITE, bold = true)

    private val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT)
    private val maxCompactTextSize = compactPaint.textSize
    private val compactPadding = dp(12f)

    fun dp(value: Float): Float = value * resources.displayMetrics.density

    fun setCompactHeight(height: Float) {
        compactPaint.textSize = min(maxCompactTextSize, height * 0.42f)
    }

    fun compactSideWidth(snapshot: FantasySnapshot): Float {
        val left = compactPaint.measureText("${snapshot.myTeamAbbrev} ${formatScore(snapshot.myScore)}")
        val right = compactPaint.measureText("${formatScore(snapshot.opponentScore)} ${snapshot.opponentTeamAbbrev}")
        return max(left, right) + compactPadding
    }

    override fun onDraw(canvas: Canvas) {
        if (shape.width() < 1f || shape.height() < 1f) return

        val compactHeight = compactRect.height()
        val expandedHeight = expandedRect.height()
        val growth = if (expandedHeight > compactHeight) {
            ((shape.height() - compactHeight) / (expandedHeight - compactHeight)).coerceIn(0f, 1f)
        } else {
            0f
        }

        val radius = min(
            lerp(compactHeight / 2f, dp(32f), growth),
            min(shape.width(), shape.height()) / 2f
        )
        canvas.drawRoundRect(shape, radius, radius, shapePaint)

        val data = snapshot ?: return

        canvas.save()
        canvas.clipRect(shape)

        if (compactAlpha > 0.01f) {
            drawCompact(canvas, shape, data, compactAlpha)
        }

        if (expandedAlpha > 0.01f) {
            canvas.save()
            canvas.scale(expandedScale, expandedScale, expandedRect.centerX(), expandedRect.top)
            drawExpanded(canvas, expandedRect, data, expandedAlpha)
            canvas.restore()
        }

        canvas.restore()
    }

    private fun drawCompact(canvas: Canvas, r: RectF, data: FantasySnapshot, alpha: Float) {
        val baseline = centeredBaseline(compactPaint, r.centerY())
        val myAbbrev = "${data.myTeamAbbrev} "
        val opponentAbbrev = " ${data.opponentTeamAbbrev}"

        compactPaint.textAlign = Paint.Align.LEFT
        drawText(canvas, myAbbrev, r.left + compactPadding, baseline, compactPaint, ACCENT, alpha)
        drawText(
            canvas,
            formatScore(data.myScore),
            r.left + compactPadding + compactPaint.measureText(myAbbrev),
            baseline,
            compactPaint,
            Color.WHITE,
            alpha
        )

        compactPaint.textAlign = Paint.Align.RIGHT
        drawText(canvas, opponentAbbrev, r.right - compactPadding, baseline, compactPaint, MUTED, alpha)
        drawText(
            canvas,
            formatScore(data.opponentScore),
            r.right - compactPadding - compactPaint.measureText(opponentAbbrev),
            baseline,
            compactPaint,
            Color.WHITE,
            alpha
        )
    }

    private fun drawExpanded(canvas: Canvas, r: RectF, data: FantasySnapshot, alpha: Float) {
        val padX = dp(20f)
        val compactHeight = compactRect.height()
        val hole = cutoutRect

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