package com.keiranhaas.fantasymatchupnotifications

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
import com.keiranhaas.fantasymatchupnotifications.model.MatchupState
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot

class LiveScoreService : Service() {

    companion object {
        const val ACTION_START = "com.keiranhaas.fantasymatchupnotifications.START"
        const val ACTION_STOP = "com.keiranhaas.fantasymatchupnotifications.STOP"

        private const val LIVE_POLL_MS = 60_000L
        private const val IDLE_POLL_MS = 15 * 60_000L

        fun start(context: Context) {
            val intent = Intent(context, LiveScoreService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            IslandState.stopTracking()
            context.stopService(Intent(context, LiveScoreService::class.java))
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollingJob: Job? = null
    private var lastPollFailed = false
    private val screenOn = MutableStateFlow(true)
    private var lastSnapshot: FantasySnapshot? = null
    private var modeJob: Job? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn.value = intent.action == Intent.ACTION_SCREEN_ON
        }
    }

    private lateinit var notificationHelper: NotificationHelper
    private lateinit var prefs: AppPrefs
    private lateinit var repository: FantasyRepository

    override fun onCreate() {
        super.onCreate()
        screenOn.value = getSystemService(PowerManager::class.java).isInteractive
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        notificationHelper = NotificationHelper(this)
        prefs = AppPrefs(this)
        IslandState.setDisplayMode(prefs.displayMode)
        val sessionStore = SecureSessionStore(this)
        repository = FantasyRepository(
            api = EspnApiClient(sessionStore),
            sessionStore = sessionStore
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTracking()
        } else {
            startTracking()
        }
        return START_NOT_STICKY
    }

    private fun startTracking() {
        ServiceCompat.startForeground(
            this,
            NotificationHelper.NOTIFICATION_ID,
            notificationHelper.placeholderNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )

        if (pollingJob?.isActive == true) {
            return
        }

        IslandState.startTracking()

        modeJob = serviceScope.launch {
            IslandState.displayMode.collect { renderNotification() }
        }

        pollingJob = serviceScope.launch {
            while (isActive) {
                screenOn.first { it }
                val wait = pollOnce()
                withTimeoutOrNull(wait) {
                    screenOn.first { !it }
                    screenOn.first { it }
                }
            }
        }
    }

    private suspend fun pollOnce(): Long {
        val leagueId = prefs.leagueId
        val season = prefs.season
        val teamId = prefs.teamId

        if (leagueId == null || season == null || teamId == null) {
            showFailure("Open Fantasy Live Notifs and choose your league.")
            return LIVE_POLL_MS
        }

        try {
            val snapshot = repository.fetchSnapshot(
                season = season,
                leagueId = leagueId,
                preferredTeamId = teamId
            )

            IslandState.publish(snapshot)
            lastSnapshot = snapshot

            val wasFailed = lastPollFailed
            lastPollFailed = false
            if (wasFailed || IslandState.displayMode.value != DisplayMode.ISLAND) {
                renderNotification()
            }

            return when (snapshot.state) {
                MatchupState.LIVE, MatchupState.PREGAME -> PollSchedule.liveIntervalMs(LIVE_POLL_MS)
                else -> IDLE_POLL_MS
            }
        } catch (exception: EspnApiException) {
            if (exception.isAuthFailure) {
                notificationHelper.showError("Your ESPN sign-in expired. Reconnect ESPN.")
                stopTracking(keepNotification = true)
            } else {
                showFailure("ESPN update failed. Retrying…")
            }
        } catch (_: Exception) {
            showFailure("Unable to update matchup. Retrying…")
        }

        return LIVE_POLL_MS
    }

    private fun renderNotification() {
        val snapshot = lastSnapshot ?: return
        val mode = IslandState.displayMode.value
        if (mode != DisplayMode.ISLAND) {
            val session = SecureSessionStore(this).getSession()
            val mine = LogoLoader.load(snapshot.myLogoUrl, "Mine", session)
            val opponent = LogoLoader.load(snapshot.opponentLogoUrl, "Opponent", session)
            notificationHelper.show(snapshot, mine, opponent, mode == DisplayMode.LIVE_METRICS)
        } else {
            notificationHelper.showTracking()
        }
    }

    private fun showFailure(message: String) {
        lastPollFailed = true
        notificationHelper.showError(message)
    }

    private fun stopTracking(keepNotification: Boolean = false) {
        pollingJob?.cancel()
        pollingJob = null
        modeJob?.cancel()
        modeJob = null
        lastSnapshot = null

        IslandState.stopTracking()

        ServiceCompat.stopForeground(
            this,
            if (keepNotification) {
                ServiceCompat.STOP_FOREGROUND_DETACH
            } else {
                ServiceCompat.STOP_FOREGROUND_REMOVE
            }
        )

        if (!keepNotification) {
            notificationHelper.cancel()
        }

        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        notificationHelper.showError("Live tracking paused by Android. Reopen the app to resume.")
        stopTracking(keepNotification = true)
    }

    override fun onDestroy() {
        pollingJob?.cancel()
        serviceScope.cancel()
        IslandState.stopTracking()
        super.onDestroy()
        runCatching { unregisterReceiver(screenReceiver) }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}