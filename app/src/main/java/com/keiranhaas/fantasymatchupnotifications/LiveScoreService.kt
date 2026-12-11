package com.keiranhaas.fantasymatchupnotifications

import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LiveScoreService : Service() {

    companion object {

        const val ACTION_START =
            "com.keiranhaas.fantasymatchupnotifications.START"

        const val ACTION_STOP =
            "com.keiranhaas.fantasymatchupnotifications.STOP"

        private const val POLL_INTERVAL_MS =
            60_000L

        fun start(context: android.content.Context) {
            val intent =
                Intent(
                    context,
                    LiveScoreService::class.java
                ).apply {
                    action = ACTION_START
                }

            ContextCompat.startForegroundService(
                context,
                intent
            )
        }

        fun stop(context: android.content.Context) {
            val intent =
                Intent(
                    context,
                    LiveScoreService::class.java
                ).apply {
                    action = ACTION_STOP
                }

            context.startService(intent)
        }
    }

    private val serviceScope =
        CoroutineScope(
            SupervisorJob() +
                    Dispatchers.IO
        )

    private var pollingJob: Job? = null

    private lateinit var notificationHelper:
            NotificationHelper

    private lateinit var sessionStore:
            SecureSessionStore

    private lateinit var prefs:
            AppPrefs

    private lateinit var repository:
            FantasyRepository

    override fun onCreate() {
        super.onCreate()

        notificationHelper =
            NotificationHelper(this)

        sessionStore =
            SecureSessionStore(this)

        prefs =
            AppPrefs(this)

        repository =
            FantasyRepository(
                api = EspnApiClient(
                    sessionStore
                ),
                sessionStore = sessionStore
            )
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        when (intent?.action) {

            ACTION_STOP -> {
                stopTracking()
            }

            ACTION_START,
            null -> {
                startTracking()
            }
        }

        return START_NOT_STICKY
    }

    private fun startTracking() {

        if (pollingJob?.isActive == true) {
            return
        }

        startForeground(
            NotificationHelper.NOTIFICATION_ID,
            notificationHelper.placeholderNotification()
        )

        pollingJob =
            serviceScope.launch {

                while (isActive) {

                    pollOnce()

                    delay(
                        POLL_INTERVAL_MS
                    )
                }
            }
    }

    private suspend fun pollOnce() {

        val leagueId =
            prefs.leagueId

        val season =
            prefs.season

        val teamId =
            prefs.teamId

        if (
            leagueId == null ||
            season == null ||
            teamId == null
        ) {
            notificationHelper.showError(
                "Open Fantasy Live Notifs and configure your league."
            )

            return
        }

        try {

            val snapshot =
                repository.fetchSnapshot(
                    season = season,
                    leagueId = leagueId,
                    preferredTeamId = teamId
                )

            FantasyOverlayService.update(
                this@LiveScoreService,
                snapshot
            )

        } catch (exception: EspnApiException) {

            if (
                exception.statusCode == 401
            ) {

                notificationHelper.showError(
                    "Your ESPN session expired. Reconnect ESPN."
                )

                stopTracking()

            } else {

                notificationHelper.showError(
                    "ESPN update failed. Retrying…"
                )
            }

        } catch (_: Exception) {

            notificationHelper.showError(
                "Unable to update matchup. Retrying…"
            )
        }
    }

    private fun stopTracking() {

        pollingJob?.cancel()
        pollingJob = null

        FantasyOverlayService.hide(this)
        notificationHelper.cancel()

        ServiceCompat.stopForeground(
            this,
            ServiceCompat.STOP_FOREGROUND_REMOVE
        )

        stopSelf()
    }

    override fun onTimeout(
        startId: Int,
        fgsType: Int
    ) {
        pollingJob?.cancel()
        pollingJob = null

        FantasyOverlayService.hide(this)

        notificationHelper.showError(
            "Live tracking paused by Android. Reopen the app to resume."
        )

        stopSelf()
    }

    override fun onDestroy() {

        pollingJob?.cancel()
        serviceScope.cancel()

        super.onDestroy()
    }

    override fun onBind(
        intent: Intent?
    ): IBinder? = null
}