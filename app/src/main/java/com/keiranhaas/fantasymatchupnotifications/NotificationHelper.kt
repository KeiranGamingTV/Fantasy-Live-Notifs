package com.keiranhaas.fantasymatchupnotifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import com.keiranhaas.fantasymatchupnotifications.model.statusLabel
import android.app.Notification
import android.graphics.Color
import android.graphics.drawable.Icon
import androidx.annotation.RequiresApi
import kotlin.math.max
import kotlin.math.roundToInt
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import com.keiranhaas.fantasymatchupnotifications.model.shortPeriodLabel

class NotificationHelper(
    private val context: Context
) {

    companion object {
        const val CHANNEL_ID =
            "fantasy_live_matchup"

        const val NOTIFICATION_ID =
            1001
    }

    private val manager =
        context.getSystemService(
            Context.NOTIFICATION_SERVICE
        ) as NotificationManager

    init {
        createChannel()
    }

    private fun createChannel() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            val channel =
                NotificationChannel(
                    CHANNEL_ID,
                    "Fantasy Live Matchup",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description =
                        "Live ESPN Fantasy Football matchup score"
                    setShowBadge(true)
                }

            manager.createNotificationChannel(
                channel
            )
        }
    }

    fun placeholderNotification():
            android.app.Notification {

        return NotificationCompat.Builder(
            context,
            CHANNEL_ID
        )
            .setSmallIcon(
                com.keiranhaas.fantasymatchupnotifications.R.drawable.ic_stat_fantasy
            )
            .setContentTitle(
                "Fantasy Matchup"
            )
            .setContentText(
                "Live matchup tracking is on"
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(
                NotificationCompat.CATEGORY_PROGRESS
            )
            .setVisibility(
                NotificationCompat.VISIBILITY_PUBLIC
            )
            .build()
    }

    fun buildNotification(
        snapshot: FantasySnapshot,
        myLogo: Bitmap? = null,
        opponentLogo: Bitmap? = null,
        metrics: Boolean = false
    ): android.app.Notification {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            if (metrics && Build.VERSION.SDK_INT >= 37) {
                val built = runCatching {
                    buildMetricUpdate(snapshot, myLogo, opponentLogo)
                }.getOrNull()
                if (built != null) return built
            }
            return buildLiveUpdate(snapshot, myLogo, opponentLogo)
        }

        val mainIntent =
            Intent(
                context,
                MainActivity::class.java
            )

        val pendingIntent =
            android.app.PendingIntent.getActivity(
                context,
                1,
                mainIntent,
                android.app.PendingIntent.FLAG_IMMUTABLE or
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT
            )

        val stopIntent =
            Intent(
                context,
                LiveScoreService::class.java
            ).apply {
                action =
                    LiveScoreService.ACTION_STOP
            }

        val stopPendingIntent =
            android.app.PendingIntent.getService(
                context,
                2,
                stopIntent,
                android.app.PendingIntent.FLAG_IMMUTABLE or
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT
            )

        val titleText = if (snapshot.hasOpponent) {
            "${snapshot.myTeamAbbrev} ${formatScore(snapshot.myScore)} – " +
                    "${formatScore(snapshot.opponentScore)} ${snapshot.opponentTeamAbbrev}"
        } else {
            snapshot.myTeamName
        }

        val chipText = if (snapshot.hasOpponent) {
            "${snapshot.myScore.toInt()}-${snapshot.opponentScore.toInt()}".take(7)
        } else {
            "OFF"
        }

        val detailText =
            buildString {
                append(
                    "${snapshot.myTeamName}: " +
                            formatScore(snapshot.myScore)
                )

                append("\n")

                append(
                    "${snapshot.opponentTeamName}: " +
                            formatScore(snapshot.opponentScore)
                )

                append("\n\n")

                append(
                    "Projected: " +
                            formatScore(snapshot.myProjectedScore) +
                            " • " +
                            formatScore(snapshot.opponentProjectedScore)
                )

                append("\n")

                append(
                    "Week ${snapshot.matchupPeriod}"
                )
            }

        return NotificationCompat.Builder(
            context,
            CHANNEL_ID
        )
            .setSmallIcon(
                R.drawable.ic_stat_fantasy
            )
            .setContentTitle(titleText)
            .setContentText(snapshot.statusLabel())
            .setShortCriticalText(chipText)
            .setSubText(
                "Week ${snapshot.matchupPeriod} • " +
                        snapshot.opponentTeamName
            )
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(detailText)
            )
            .setContentIntent(
                pendingIntent
            )
            .addAction(
                R.drawable.ic_stat_fantasy,
                "Stop",
                stopPendingIntent
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setCategory(
                NotificationCompat.CATEGORY_PROGRESS
            )
            .setVisibility(
                NotificationCompat.VISIBILITY_PUBLIC
            )
            .setShowWhen(false)
            .setRequestPromotedOngoing(true)
            .build()
    }

    fun show(
        snapshot: FantasySnapshot,
        myLogo: Bitmap? = null,
        opponentLogo: Bitmap? = null,
        metrics: Boolean = false
    ) {
        manager.notify(
            NOTIFICATION_ID,
            buildNotification(snapshot, myLogo, opponentLogo, metrics)
        )
    }

    private fun circle(source: Bitmap, size: Int = 96): Bitmap {
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val scale = size.toFloat() / minOf(source.width, source.height)
        val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shader.setLocalMatrix(
            android.graphics.Matrix().apply {
                setScale(scale, scale)
                postTranslate(
                    (size - source.width * scale) / 2f,
                    (size - source.height * scale) / 2f
                )
            }
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
        Canvas(output).drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return output
    }

    private fun pair(mine: Bitmap?, opponent: Bitmap?): Bitmap {
        val size = 192
        val diameter = 128
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 24, 40) }

        opponent?.let {
            val offset = (size - diameter).toFloat()
            canvas.drawCircle(offset + diameter / 2f, offset + diameter / 2f, diameter / 2f + 4f, ring)
            canvas.drawBitmap(circle(it, diameter), offset, offset, null)
        }

        mine?.let {
            canvas.drawCircle(diameter / 2f, diameter / 2f, diameter / 2f + 4f, ring)
            canvas.drawBitmap(circle(it, diameter), 0f, 0f, null)
        }

        return output
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun buildLiveUpdate(
        snapshot: FantasySnapshot,
        myLogo: Bitmap?,
        opponentLogo: Bitmap?
    ): Notification {
        val openIntent = android.app.PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE or
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = android.app.PendingIntent.getService(
            context,
            2,
            Intent(context, LiveScoreService::class.java).apply {
                action = LiveScoreService.ACTION_STOP
            },
            android.app.PendingIntent.FLAG_IMMUTABLE or
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )

        val titleText = if (snapshot.hasOpponent) {
            "${snapshot.myTeamAbbrev} ${formatScore(snapshot.myScore)} – " +
                    "${formatScore(snapshot.opponentScore)} ${snapshot.opponentTeamAbbrev}"
        } else {
            snapshot.myTeamName
        }

        val chipText = if (snapshot.hasOpponent) {
            "${snapshot.myScore.toInt()}-${snapshot.opponentScore.toInt()}".take(7)
        } else {
            "OFF"
        }

        val total = snapshot.myScore + snapshot.opponentScore
        val share = if (total > 0.0) {
            ((snapshot.myScore / total) * 100.0).roundToInt().coerceIn(0, 100)
        } else {
            50
        }

        val style = Notification.ProgressStyle()
            .setStyledByProgress(false)
            .setProgressSegments(
                listOf(
                    Notification.ProgressStyle.Segment(max(share, 1))
                        .setColor(Color.rgb(100, 181, 246)),
                    Notification.ProgressStyle.Segment(max(100 - share, 1))
                        .setColor(Color.rgb(255, 69, 58))
                )
            )
            .setProgress(share)

        val largeIcon = if (myLogo != null || opponentLogo != null) {
            pair(myLogo, opponentLogo)
        } else {
            null
        }

        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_fantasy)
            .setColor(Color.rgb(100, 181, 246))
            .setContentTitle(
                if (snapshot.hasOpponent) {
                    "${snapshot.myTeamName}  ${formatScore(snapshot.myScore)}"
                } else {
                    snapshot.myTeamName
                }
            )
            .setSubText(
                if (snapshot.hasOpponent) {
                    "${snapshot.opponentTeamName}  ${formatScore(snapshot.opponentScore)}"
                } else {
                    snapshot.shortPeriodLabel()
                }
            )
            .setContentText(
                "${snapshot.statusLabel()} · Projected " +
                        "${formatScore(snapshot.myProjectedScore)} • " +
                        formatScore(snapshot.opponentProjectedScore)
            )
            .setLargeIcon(largeIcon)
            .setStyle(style)
            .setContentIntent(openIntent)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_stat_fantasy),
                    "Stop",
                    stopIntent
                ).build()
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setShortCriticalText(chipText)
            .setRequestPromotedOngoing(true)
            .build()
    }

    @RequiresApi(37)
    private fun metric(abbrev: String, name: String, score: Double): Notification.Metric {
        val label = abbrev.ifBlank { name }.take(10)
        return Notification.Metric(
            Notification.Metric.FixedFloat(score.toFloat(), null, 0, 2),
            label
        )
    }

    @RequiresApi(37)
    private fun buildMetricUpdate(
        snapshot: FantasySnapshot,
        myLogo: Bitmap?,
        opponentLogo: Bitmap?
    ): Notification {
        val openIntent = android.app.PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE or
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = android.app.PendingIntent.getService(
            context,
            2,
            Intent(context, LiveScoreService::class.java).apply {
                action = LiveScoreService.ACTION_STOP
            },
            android.app.PendingIntent.FLAG_IMMUTABLE or
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )

        val chipText = if (snapshot.hasOpponent) {
            "${snapshot.myScore.toInt()}-${snapshot.opponentScore.toInt()}".take(7)
        } else {
            "OFF"
        }

        val style = Notification.MetricStyle()
            .addMetric(metric(snapshot.myTeamAbbrev, snapshot.myTeamName, snapshot.myScore))
        if (snapshot.hasOpponent) {
            style.addMetric(
                metric(snapshot.opponentTeamAbbrev, snapshot.opponentTeamName, snapshot.opponentScore)
            )
        }

        val largeIcon = if (myLogo != null || opponentLogo != null) {
            pair(myLogo, opponentLogo)
        } else {
            null
        }

        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_fantasy)
            .setColor(Color.rgb(100, 181, 246))
            .setSubText("${snapshot.shortPeriodLabel()} · ${snapshot.statusLabel()}")
            .setLargeIcon(largeIcon)
            .setStyle(style)
            .setContentIntent(openIntent)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_stat_fantasy),
                    "Stop",
                    stopIntent
                ).build()
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setShortCriticalText(chipText)
            .setRequestPromotedOngoing(true)
            .build()
    }

    fun promotionStatus(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) {
            return "Android 16 or newer is required"
        }

        val active = manager.activeNotifications.firstOrNull { it.id == NOTIFICATION_ID }
            ?: return "No notification is showing"

        val notification = active.notification
        return when {
            notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0 ->
                "Android promoted it"
            !notification.hasPromotableCharacteristics() ->
                "Android says it doesn't meet the Live Update requirements"
            else ->
                "It meets the requirements, but Android hasn't promoted it"
        }
    }

    fun showTracking() {
        manager.notify(
            NOTIFICATION_ID,
            placeholderNotification()
        )
    }

    fun showError(
        message: String
    ) {
        val notification =
            NotificationCompat.Builder(
                context,
                CHANNEL_ID
            )
                .setSmallIcon(
                    R.drawable.ic_stat_fantasy
                )
                .setContentTitle(
                    "Fantasy Live Notifs"
                )
                .setContentText(
                    message
                )
                .setOngoing(false)
                .setOnlyAlertOnce(true)
                .setVisibility(
                    NotificationCompat.VISIBILITY_PUBLIC
                )
                .build()

        manager.notify(
            NOTIFICATION_ID,
            notification
        )
    }

    fun cancel() {
        manager.cancel(
            NOTIFICATION_ID
        )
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
}