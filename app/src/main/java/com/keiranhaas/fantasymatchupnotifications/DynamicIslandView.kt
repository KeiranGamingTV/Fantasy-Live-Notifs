package com.keiranhaas.fantasymatchupnotifications

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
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
import com.keiranhaas.fantasymatchupnotifications.model.shortPeriodLabel
import com.keiranhaas.fantasymatchupnotifications.model.statusLabel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class CameraSide { LEFT, CENTER, RIGHT }

class DynamicIslandView(context: Context) : View(context) {

    companion object {
        private val ACCENT = Color.rgb(100, 181, 246)
        private val LEADING = Color.rgb(52, 199, 89)
        private val TRAILING = Color.rgb(255, 69, 58)
        private val MUTED = Color.rgb(160, 160, 168)
        private val FALLBACK = Color.rgb(44, 44, 52)

        private const val COLOR_IN_MS = 150L
        private const val ROLL_MS = 900L
        private const val HOLD_MS = 500L
        private const val COLOR_OUT_MS = 450L
        private const val TOTAL_MS = COLOR_IN_MS + ROLL_MS + HOLD_MS + COLOR_OUT_MS
    }

    val compactRect = RectF()
    val expandedRect = RectF()
    val shape = RectF()
    val cameraRect = RectF()
    var cameraSide = CameraSide.CENTER
    var cameraBlock = 0f

    var alignPreview = false

    private val alignPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = android.graphics.Color.RED
    }

    var compactAlpha = 1f
    var expandedAlpha = 0f
    var expandedScale = 1f

    private var myShader: BitmapShader? = null
    private var opponentShader: BitmapShader? = null

    var myLogo: Bitmap? = null
        set(value) {
            field = value
            myShader = value?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            invalidate()
        }

    var opponentLogo: Bitmap? = null
        set(value) {
            field = value
            opponentShader = value?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            invalidate()
        }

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

    private val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = FALLBACK }
    private val logoMatrix = Matrix()

    private val letterPaint = textPaint(14f, Color.WHITE, bold = true)
    private val namePaint = textPaint(14f, Color.WHITE, bold = true)
    private val compactPaint = textPaint(13f, Color.WHITE, bold = true)
    private val smallPaint = textPaint(12f, MUTED, bold = false)
    private val scorePaint = textPaint(34f, Color.WHITE, bold = true)
    private val messagePaint = textPaint(20f, Color.WHITE, bold = true)
    private val statusPaint = textPaint(13f, Color.WHITE, bold = true)

    private val maxCompactTextSize = compactPaint.textSize
    private val baseScoreSize = scorePaint.textSize
    private val compactPadding = dp(12f)
    private val compactInset = dp(3f)
    private var compactLogoSize = dp(24f)

    fun dp(value: Float): Float = value * resources.displayMetrics.density

    fun setCompactHeight(height: Float) {
        compactPaint.textSize = min(maxCompactTextSize, height * 0.42f)
        compactLogoSize = max(dp(14f), height - compactInset * 2f)
    }

    fun compactSideWidth(snapshot: FantasySnapshot): Float {
        val logoBlock = compactInset + compactLogoSize + dp(6f)

        return if (snapshot.hasOpponent) {
            val score = max(
                compactPaint.measureText(formatPoints(snapshot.myScore)),
                compactPaint.measureText(formatPoints(snapshot.opponentScore))
            )
            logoBlock + score + dp(10f)
        } else {
            max(
                logoBlock + dp(4f),
                compactPaint.measureText(compactRightText(snapshot)) + compactPadding
            )
        }
    }

    private fun compactRightText(data: FantasySnapshot): String {
        return when (data.state) {
            MatchupState.BYE -> "BYE"
            MatchupState.SEASON_OVER -> "END"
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
        if (alignPreview) {
            canvas.drawRoundRect(shape, radius, radius, alignPaint)
        }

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
        val radius = compactLogoSize / 2f
        val cy = r.centerY()
        val baseline = centeredBaseline(compactPaint, cy)
        val leftEdge = r.left + if (cameraSide == CameraSide.LEFT) cameraBlock else compactInset
        val rightEdge = r.right - if (cameraSide == CameraSide.RIGHT) cameraBlock else compactInset

        drawLogo(
            canvas,
            myLogo,
            myShader,
            data.myTeamAbbrev,
            leftEdge + radius,
            cy,
            radius,
            alpha
        )

        if (!data.hasOpponent) {
            compactPaint.textAlign = Paint.Align.RIGHT
            drawText(
                canvas,
                compactRightText(data),
                rightEdge - (compactPadding - compactInset),
                baseline,
                compactPaint,
                MUTED,
                alpha
            )
            return
        }

        myRoll.draw(
            canvas,
            compactPaint,
            leftEdge + compactLogoSize + dp(6f),
            baseline,
            Paint.Align.LEFT,
            data.myScore,
            Color.WHITE,
            alpha,
            now
        )

        drawLogo(
            canvas,
            opponentLogo,
            opponentShader,
            data.opponentTeamAbbrev,
            rightEdge - radius,
            cy,
            radius,
            alpha
        )

        opponentRoll.draw(
            canvas,
            compactPaint,
            rightEdge - compactLogoSize - dp(6f),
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
        val headerBaseline = centeredBaseline(smallPaint, r.top + compactHeight / 2f)
        val camLeft = cameraRect.left - dp(10f)
        val camRight = cameraRect.right + dp(10f)

        val periodLeft: Float
        val leagueRight: Float
        val periodMax: Float
        when (cameraSide) {
            CameraSide.LEFT -> {
                periodLeft = camRight
                leagueRight = r.right - padX
                periodMax = (leagueRight - periodLeft) * 0.5f
            }
            CameraSide.RIGHT -> {
                periodLeft = r.left + padX
                leagueRight = camLeft
                periodMax = (leagueRight - periodLeft) * 0.5f
            }
            CameraSide.CENTER -> {
                periodLeft = r.left + padX
                leagueRight = r.right - padX
                periodMax = camLeft - periodLeft
            }
        }

        smallPaint.textAlign = Paint.Align.LEFT
        val periodText = ellipsize(data.shortPeriodLabel(), smallPaint, periodMax)
        drawText(canvas, periodText, periodLeft, headerBaseline, smallPaint, MUTED, alpha)

        val leagueMax = if (cameraSide == CameraSide.CENTER) {
            leagueRight - camRight
        } else {
            leagueRight - (periodLeft + smallPaint.measureText(periodText.toString()) + dp(12f))
        }

        smallPaint.textAlign = Paint.Align.RIGHT
        drawText(
            canvas,
            ellipsize(data.leagueName, smallPaint, leagueMax),
            leagueRight,
            headerBaseline,
            smallPaint,
            MUTED,
            alpha
        )

        val rowTop = r.top + compactHeight + dp(4f)
        val logoSize = dp(56f)
        val logoRadius = logoSize / 2f
        val gap = dp(10f)
        val leftX = r.left + padX
        val rightX = r.right - padX
        val logoCy = rowTop + logoRadius

        drawLogo(canvas, myLogo, myShader, data.myTeamAbbrev, leftX + logoRadius, logoCy, logoRadius, alpha)
        val nameBaseline = rowTop + logoSize + dp(18f)
        val nameWidth = (r.width() - padX * 2f - dp(16f)) / 2f

        namePaint.textAlign = Paint.Align.LEFT
        drawText(canvas, ellipsize(data.myTeamName, namePaint, nameWidth), leftX, nameBaseline, namePaint, ACCENT, alpha)

        if (!data.hasOpponent) {
            messagePaint.textAlign = Paint.Align.LEFT
            drawText(
                canvas,
                ellipsize(data.statusLabel(), messagePaint, rightX - (leftX + logoSize + gap)),
                leftX + logoSize + gap,
                centeredBaseline(messagePaint, logoCy),
                messagePaint,
                MUTED,
                alpha
            )
            return
        }

        drawLogo(canvas, opponentLogo, opponentShader, data.opponentTeamAbbrev, rightX - logoRadius, logoCy, logoRadius, alpha)
        namePaint.textAlign = Paint.Align.RIGHT
        drawText(canvas, ellipsize(data.opponentTeamName, namePaint, nameWidth), rightX, nameBaseline, namePaint, Color.WHITE, alpha)

        val available = (r.width() - padX * 2f - (logoSize + gap) * 2f - dp(12f)) / 2f
        val widest = max(
            baseScoreWidth(formatPoints(data.myScore)),
            baseScoreWidth(formatPoints(data.opponentScore))
        )
        scorePaint.textSize = if (widest > available && widest > 0f) baseScoreSize * available / widest else baseScoreSize

        val scoreBaseline = rowTop + dp(34f)
        val projectedBaseline = rowTop + dp(52f)

        val myScoreX = leftX + logoSize + gap
        myRoll.draw(canvas, scorePaint, myScoreX, scoreBaseline, Paint.Align.LEFT, data.myScore, Color.WHITE, alpha, now)
        smallPaint.textAlign = Paint.Align.LEFT
        drawText(canvas, formatPoints(data.myProjectedScore), myScoreX, projectedBaseline, smallPaint, MUTED, alpha)

        val opponentScoreX = rightX - logoSize - gap
        opponentRoll.draw(canvas, scorePaint, opponentScoreX, scoreBaseline, Paint.Align.RIGHT, data.opponentScore, Color.WHITE, alpha, now)
        smallPaint.textAlign = Paint.Align.RIGHT
        drawText(canvas, formatPoints(data.opponentProjectedScore), opponentScoreX, projectedBaseline, smallPaint, MUTED, alpha)

        scorePaint.textSize = baseScoreSize

        statusPaint.textAlign = Paint.Align.CENTER
        drawText(canvas, data.statusLabel(), r.centerX(), r.bottom - dp(14f), statusPaint, statusColor(data), alpha)
    }

    private fun baseScoreWidth(text: String): Float {
        scorePaint.textSize = baseScoreSize
        return scorePaint.measureText(text)
    }

    private fun drawLogo(
        canvas: Canvas,
        bitmap: Bitmap?,
        shader: BitmapShader?,
        abbrev: String,
        cx: Float,
        cy: Float,
        radius: Float,
        alpha: Float
    ) {
        if (bitmap != null && shader != null) {
            val side = min(bitmap.width, bitmap.height).toFloat()
            val scale = radius * 2f / side
            logoMatrix.setScale(scale, scale)
            logoMatrix.postTranslate(cx - bitmap.width * scale / 2f, cy - bitmap.height * scale / 2f)
            shader.setLocalMatrix(logoMatrix)
            logoPaint.shader = shader
            logoPaint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, radius, logoPaint)
            logoPaint.shader = null
        } else {
            fallbackPaint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, radius, fallbackPaint)

            letterPaint.textSize = radius * 0.95f
            letterPaint.textAlign = Paint.Align.CENTER
            val letter = abbrev.trim().take(1).uppercase().ifEmpty { "?" }
            drawText(canvas, letter, cx, centeredBaseline(letterPaint, cy), letterPaint, Color.WHITE, alpha)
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