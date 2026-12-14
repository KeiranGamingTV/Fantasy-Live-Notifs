package com.keiranhaas.fantasymatchupnotifications

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class IslandAccessibilityService : AccessibilityService() {

    private var controller: IslandWindowController? = null
    private var scope: CoroutineScope? = null
    private var logoJob: Job? = null
    private var loadedLogoKey = ""

    private val handler = Handler(Looper.getMainLooper())
    private val windowBounds = Rect()
    private val checkSystemUi = Runnable { updateSystemUiCovering() }

    override fun onServiceConnected() {
        super.onServiceConnected()

        teardown()
        IslandState.setDisplayMode(AppPrefs(this).displayMode)

        val islandController = IslandWindowController(this)
        controller = islandController

        scope = MainScope().also { mainScope ->
            mainScope.launch {
                combine(
                    IslandState.trackingActive,
                    IslandState.snapshot,
                    IslandState.displayMode
                ) { active, snapshot, mode ->
                    if (active && mode == DisplayMode.ISLAND) snapshot else null
                }.collect { snapshot ->
                    if (snapshot == null) {
                        loadedLogoKey = ""
                        logoJob?.cancel()
                        islandController.hide()
                    } else {
                        updateSystemUiCovering()
                        islandController.show(snapshot)
                        loadLogos(snapshot)
                    }
                }
            }
            mainScope.launch {
                IslandState.alignPreview.collect { islandController.setAlignPreview(it) }
            }
            mainScope.launch {
                IslandState.layoutVersion.collect { islandController.onConfigurationChanged() }
            }
        }
    }

    private fun loadLogos(snapshot: FantasySnapshot) {
        val key = "${snapshot.myLogoUrl}|${snapshot.opponentLogoUrl}"
        if (key == loadedLogoKey) return
        loadedLogoKey = key

        logoJob?.cancel()
        logoJob = scope?.launch {
            val session = withContext(Dispatchers.IO) {
                SecureSessionStore(applicationContext).getSession()
            }
            val mine = withContext(Dispatchers.IO) {
                LogoLoader.load(snapshot.myLogoUrl, "Mine", session)
            }
            val opponent = withContext(Dispatchers.IO) {
                LogoLoader.load(snapshot.opponentLogoUrl, "Opponent", session)
            }

            if (mine == null && opponent == null) {
                loadedLogoKey = ""
            }

            controller?.setLogos(mine, opponent)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                handler.removeCallbacks(checkSystemUi)
                updateSystemUiCovering()
                handler.postDelayed(checkSystemUi, 350L)
            }
        }
    }

    private fun updateSystemUiCovering() {
        val islandController = controller ?: return
        val threshold = resources.displayMetrics.heightPixels / 6

        val covering = runCatching {
            windows.any { window ->
                if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) {
                    false
                } else {
                    window.getBoundsInScreen(windowBounds)
                    windowBounds.height() > threshold
                }
            }
        }.getOrDefault(false)

        islandController.setSystemUiCovering(covering)
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        controller?.onConfigurationChanged()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        handler.removeCallbacks(checkSystemUi)
        logoJob?.cancel()
        logoJob = null
        loadedLogoKey = ""
        scope?.cancel()
        scope = null
        controller?.hide()
        controller = null
    }
}