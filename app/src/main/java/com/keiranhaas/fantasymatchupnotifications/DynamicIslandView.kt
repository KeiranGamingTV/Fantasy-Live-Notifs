package com.keiranhaas.fantasymatchupnotifications

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import com.keiranhaas.fantasymatchupnotifications.model.MatchupResult
import com.keiranhaas.fantasymatchupnotifications.model.MatchupState
import com.keiranhaas.fantasymatchupnotifications.model.formatPoints
import com.keiranhaas.fantasymatchupnotifications.model.periodLabel
import com.keiranhaas.fantasymatchupnotifications.model.statusLabel
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class DynamicIslandView(context: Context) : View(context) {

    companion object {
        private val ACCENT = Color.rgb(100, 181, 246)
        private val LEADING = Color.rgb(52, 199, 89)
        private val TRAILING = Color.rgb(255, 69, 58)
        private val MUTED = Color.rgb(160, 160, 168)

        private const val COLOR_IN_MS = 150L
        private const val ROLL_MS = 900L
        private const val HOLD_MS = 500L
        private const val COLOR_OUT_MS = 450L
        private const val TOTAL_MS = COLOR_IN_MS + ROLL_MS + HOLD_MS + COLOR_OUT_MS
    }

    val compactRect = RectF()
    val expandedRect = RectF()
    val shape = RectF()
    var cutoutRect: RectF? = null

    var compactAlpha = 1f
    var expandedAlpha = 0f
    var expandedScale = 1f

    private val myRoll = ScoreRoll()
    private val opponentRoll = ScoreRoll()

    var snapshot: FantasySnapshot? = null
        set(value) {
            val previous = field
            field = value

            if (previous != null && value != null && isSameMatchup(previous, value)) {
                if (previous.myScore != value.myScore) {
                    myRoll.start(previous.myScore, value.myScore)
                }
                if (value.hasOpponent && previous.opponentScore != value.opponentScore) {
                    opponentRoll.start(previous.opponentScore, value.opponentScore)
                }
            } else {
                myRoll.cancel()
                opponentRoll.cancel()
            }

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
    private val messagePaint = textPaint(22f, Color.WHITE, bold = true)
    private val statusPaint = textPaint(13f, Color.WHITE, bold = true)

    private val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT)
    private val maxCompactTextSize = compactPaint.textSize
    private val compactPadding = dp(12f)

    fun dp(value: Float): Float = value * resources.displayMetrics.density

    fun setCompactHeight(height: Float) {
        compactPaint.textSize = min(maxCompactTextSize, height * 0.42f)
    }

    fun compactSideWidth(snapshot: FantasySnapshot): Float {
        val left = compactPaint.measureText(compactLeftText(snapshot))
        val right = compactPaint.measureText(compactRightText(snapshot))
        return max(left, right) + compactPadding
    }

    private fun compactLeftText(data: FantasySnapshot): String {
        return if (data.hasOpponent) {
            "${data.myTeamAbbrev} ${formatPoints(data.myScore)}"
        } else {
            data.myTeamAbbrev
        }
    }

    private fun compactRightText(data: FantasySnapshot): String {
        return when {
            data.hasOpponent -> "${formatPoints(data.opponentScore)} ${data.opponentTeamAbbrev}"
            data.state == MatchupState.BYE -> "BYE"
            data.state == MatchupState.SEASON_OVER -> "END"
            else -> "OFF"
        }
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
        val now = SystemClock.uptimeMillis()

        canvas.save()
        canvas.clipRect(shape)

        if (compactAlpha > 0.01f) {
            drawCompact(canvas, shape, data, compactAlpha, now)
        }

        if (expandedAlpha > 0.01f) {
            canvas.save()
            canvas.scale(expandedScale, expandedScale, expandedRect.centerX(), expandedRect.top)
            drawExpanded(canvas, expandedRect, data, expandedAlpha, now)
            canvas.restore()
        }

        canvas.restore()

        if (myRoll.isActive(now) || opponentRoll.isActive(now)) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawCompact(canvas: Canvas, r: RectF, data: FantasySnapshot, alpha: Float, now: Long) {
        val baseline = centeredBaseline(compactPaint, r.centerY())
        val myAbbrev = "${data.myTeamAbbrev} "
        val leftX = r.left + compactPadding
        val rightX = r.right - compactPadding

        compactPaint.textAlign = Paint.Align.LEFT
        drawText(canvas, myAbbrev, leftX, baseline, compactPaint, abbrevColor(data), alpha)

        if (!data.hasOpponent) {
            compactPaint.textAlign = Paint.Align.RIGHT
            drawText(canvas, compactRightText(data), rightX, baseline, compactPaint, MUTED, alpha)
            return
        }

        myRoll.draw(
            canvas,
            compactPaint,
            leftX + compactPaint.measureText(myAbbrev),
            baseline,
            Paint.Align.LEFT,
            data.myScore,
            Color.WHITE,
            alpha,
            now
        )

        val opponentAbbrev = " ${data.opponentTeamAbbrev}"
        compactPaint.textAlign = Paint.Align.RIGHT
        drawText(canvas, opponentAbbrev, rightX, baseline, compactPaint, MUTED, alpha)

        opponentRoll.draw(
            canvas,
            compactPaint,
            rightX - compactPaint.measureText(opponentAbbrev),
            baseline,
            Paint.Align.RIGHT,
            data.opponentScore,
            Color.WHITE,
            alpha,
            now
        )
    }

    private fun drawExpanded(canvas: Canvas, r: RectF, data: FantasySnapshot, alpha: Float, now: Long) {
        val padX = dp(20f)
        val compactHeight = compactRect.height()
        val hole = cutoutRect

        val headerBaseline = centeredBaseline(smallPaint, r.top + compactHeight / 2f)
        val headerLeftLimit = (hole?.left ?: r.centerX()) - dp(10f)
        val headerRightStart = (hole?.right ?: r.centerX()) + dp(10f)

        val header = "${data.leagueName} · ${data.periodLabel()}"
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

        val columnTop = r.top + compactHeight + dp(6f)
        val nameBaseline = columnTop + dp(18f)
        val scoreBaseline = columnTop + dp(54f)
        val projectedBaseline = columnTop + dp(76f)
        val leftX = r.left + padX
        val rightX = r.right - padX

        if (!data.hasOpponent) {
            namePaint.textAlign = Paint.Align.CENTER
            drawText(
                canvas,
                ellipsize(data.myTeamName, namePaint, r.width() - padX * 2f),
                r.centerX(),
                nameBaseline,
                namePaint,
                ACCENT,
                alpha
            )

            messagePaint.textAlign = Paint.Align.CENTER
            drawText(
                canvas,
                ellipsize(data.statusLabel(), messagePaint, r.width() - padX * 2f),
                r.centerX(),
                scoreBaseline,
                messagePaint,
                MUTED,
                alpha
            )
            return
        }

        val columnWidth = (r.width() - padX * 2f - dp(16f)) / 2f

        namePaint.textAlign = Paint.Align.LEFT
        smallPaint.textAlign = Paint.Align.LEFT
        drawText(canvas, ellipsize(data.myTeamName, namePaint, columnWidth), leftX, nameBaseline, namePaint, ACCENT, alpha)
        myRoll.draw(canvas, scorePaint, leftX, scoreBaseline, Paint.Align.LEFT, data.myScore, Color.WHITE, alpha, now)
        drawText(canvas, "Proj ${formatPoints(data.myProjectedScore)}", leftX, projectedBaseline, smallPaint, MUTED, alpha)

        namePaint.textAlign = Paint.Align.RIGHT
        smallPaint.textAlign = Paint.Align.RIGHT
        drawText(canvas, ellipsize(data.opponentTeamName, namePaint, columnWidth), rightX, nameBaseline, namePaint, Color.WHITE, alpha)
        opponentRoll.draw(canvas, scorePaint, rightX, scoreBaseline, Paint.Align.RIGHT, data.opponentScore, Color.WHITE, alpha, now)
        drawText(canvas, "Proj ${formatPoints(data.opponentProjectedScore)}", rightX, projectedBaseline, smallPaint, MUTED, alpha)

        statusPaint.textAlign = Paint.Align.CENTER
        drawText(canvas, data.statusLabel(), r.centerX(), r.bottom - dp(16f), statusPaint, statusColor(data), alpha)
    }

    private fun abbrevColor(data: FantasySnapshot): Int {
        return when (data.result) {
            MatchupResult.WON -> LEADING
            MatchupResult.LOST -> TRAILING
            else -> ACCENT
        }
    }

    private fun statusColor(data: FantasySnapshot): Int {
        val difference = data.myScore - data.opponentScore
        return when (data.state) {
            MatchupState.LIVE -> when {
                abs(difference) < 0.005 -> MUTED
                difference > 0 -> LEADING
                else -> TRAILING
            }
            MatchupState.FINAL, MatchupState.SEASON_OVER -> when (data.result) {
                MatchupResult.WON -> LEADING
                MatchupResult.LOST -> TRAILING
                else -> MUTED
            }
            else -> MUTED
        }
    }

    private fun isSameMatchup(a: FantasySnapshot, b: FantasySnapshot): Boolean {
        return a.leagueId == b.leagueId &&
                a.season == b.season &&
                a.matchupPeriod == b.matchupPeriod &&
                a.myTeamId == b.myTeamId &&
                a.opponentTeamId == b.opponentTeamId
    }

    private inner class ScoreRoll {

        private var from = ""
        private var to = ""
        private var direction = 0
        private var startTime = 0L

        fun start(oldScore: Double, newScore: Double) {
            val decimals = if (oldScore % 1.0 != 0.0 || newScore % 1.0 != 0.0) 2 else 0
            val oldText = String.format(Locale.US, "%.${decimals}f", oldScore)
            val newText = String.format(Locale.US, "%.${decimals}f", newScore)
            val length = max(oldText.length, newText.length)

            from = oldText.padStart(length, ' ')
            to = newText.padStart(length, ' ')
            direction = if (newScore > oldScore) 1 else -1
            startTime = SystemClock.uptimeMillis()
        }

        fun cancel() {
            direction = 0
        }

        fun isActive(now: Long): Boolean {
            return direction != 0 && now - startTime < TOTAL_MS
        }

        fun draw(
            canvas: Canvas,
            paint: TextPaint,
            x: Float,
            baseline: Float,
            align: Paint.Align,
            score: Double,
            baseColor: Int,
            alpha: Float,
            now: Long
        ) {
            if (!isActive(now)) {
                paint.textAlign = align
                drawText(canvas, formatPoints(score), x, baseline, paint, baseColor, alpha)
                return
            }

            val elapsed = now - startTime
            val highlight = if (direction > 0) LEADING else TRAILING
            val colorFraction = when {
                elapsed < COLOR_IN_MS -> elapsed.toFloat() / COLOR_IN_MS
                elapsed < COLOR_IN_MS + ROLL_MS + HOLD_MS -> 1f
                else -> 1f - (elapsed - COLOR_IN_MS - ROLL_MS - HOLD_MS).toFloat() / COLOR_OUT_MS
            }.coerceIn(0f, 1f)
            val color = blend(baseColor, highlight, colorFraction)

            val linear = ((elapsed - COLOR_IN_MS).toFloat() / ROLL_MS).coerceIn(0f, 1f)
            val progress = 1f - (1f - linear).pow(3)

            val digitWidth = paint.measureText("0")
            var total = 0f
            for (i in to.indices) {
                total += cellWidth(paint, from[i], to[i], digitWidth)
            }

            val startX = when (align) {
                Paint.Align.LEFT -> x
                Paint.Align.RIGHT -> x - total
                else -> x - total / 2f
            }

            val metrics = paint.fontMetrics
            val lineTop = baseline + metrics.ascent
            val lineBottom = baseline + metrics.descent
            val travel = lineBottom - lineTop

            paint.textAlign = Paint.Align.LEFT
            canvas.save()
            canvas.clipRect(startX - dp(2f), lineTop, startX + total + dp(2f), lineBottom)

            var cellX = startX
            for (i in to.indices) {
                val a = from[i]
                val b = to[i]
                val width = cellWidth(paint, a, b, digitWidth)

                if (a == b) {
                    drawChar(canvas, paint, a, cellX, baseline, color, alpha)
                } else if (a.isDigit() && b.isDigit()) {
                    val startDigit = a - '0'
                    val endDigit = b - '0'
                    val steps = if (direction > 0) {
                        (endDigit - startDigit + 10) % 10
                    } else {
                        (startDigit - endDigit + 10) % 10
                    }
                    val position = progress * steps
                    val passed = floor(position).toInt()

                    if (passed >= steps) {
                        drawChar(canvas, paint, b, cellX, baseline, color, alpha)
                    } else {
                        val offset = position - passed
                        val current = if (direction > 0) {
                            (startDigit + passed) % 10
                        } else {
                            (startDigit - passed + 10) % 10
                        }
                        val next = if (direction > 0) (current + 1) % 10 else (current + 9) % 10

                        drawChar(canvas, paint, '0' + current, cellX, baseline - direction * offset * travel, color, alpha)
                        drawChar(canvas, paint, '0' + next, cellX, baseline + direction * (1f - offset) * travel, color, alpha)
                    }
                } else {
                    drawChar(canvas, paint, a, cellX, baseline - direction * progress * travel, color, alpha)
                    drawChar(canvas, paint, b, cellX, baseline + direction * (1f - progress) * travel, color, alpha)
                }

                cellX += width
            }

            canvas.restore()
            paint.textAlign = align
        }

        private fun cellWidth(paint: Paint, a: Char, b: Char, digitWidth: Float): Float {
            val shown = if (b != ' ') b else a
            return when {
                shown == ' ' -> 0f
                shown.isDigit() || a.isDigit() || b.isDigit() -> max(digitWidth, paint.measureText(shown.toString()))
                else -> paint.measureText(shown.toString())
            }
        }

        private fun drawChar(canvas: Canvas, paint: Paint, char: Char, x: Float, y: Float, color: Int, alpha: Float) {
            if (char == ' ') return
            paint.color = color
            paint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
            canvas.drawText(char.toString(), x, y, paint)
        }
    }

    private fun blend(from: Int, to: Int, fraction: Float): Int {
        val inverse = 1f - fraction
        return Color.rgb(
            (Color.red(from) * inverse + Color.red(to) * fraction).toInt(),
            (Color.green(from) * inverse + Color.green(to) * fraction).toInt(),
            (Color.blue(from) * inverse + Color.blue(to) * fraction).toInt()
        )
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
        return if (data.hasOpponent) {
            "${data.myTeamName} ${formatPoints(data.myScore)}, " +
                    "${data.opponentTeamName} ${formatPoints(data.opponentScore)}. ${data.statusLabel()}"
        } else {
            "${data.myTeamName}. ${data.statusLabel()}"
        }
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float {
        return start + (end - start) * fraction
    }
}