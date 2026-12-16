package com.keiranhaas.fantasymatchupnotifications

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DisplayMode { ISLAND, LIVE_UPDATE, LIVE_METRICS }

object IslandState {

    private val _trackingActive = MutableStateFlow(false)
    val trackingActive: StateFlow<Boolean> = _trackingActive.asStateFlow()

    private val _snapshot = MutableStateFlow<FantasySnapshot?>(null)
    val snapshot: StateFlow<FantasySnapshot?> = _snapshot.asStateFlow()

    private val _displayMode = MutableStateFlow(DisplayMode.ISLAND)
    val displayMode: StateFlow<DisplayMode> = _displayMode.asStateFlow()

    fun setDisplayMode(mode: DisplayMode) {
        _displayMode.value = mode
    }

    private val _alignPreview = MutableStateFlow(false)
    val alignPreview: StateFlow<Boolean> = _alignPreview.asStateFlow()

    private val _layoutVersion = MutableStateFlow(0)
    val layoutVersion: StateFlow<Int> = _layoutVersion.asStateFlow()

    fun setAlignPreview(on: Boolean) {
        _alignPreview.value = on
    }

    fun notifyLayoutChanged() {
        _layoutVersion.value = _layoutVersion.value + 1
    }

    fun startTracking() {
        _trackingActive.value = true
    }

    fun publish(snapshot: FantasySnapshot) {
        if (_trackingActive.value) {
            _snapshot.value = snapshot
        }
    }

    fun stopTracking() {
        _trackingActive.value = false
        _snapshot.value = null
    }

    fun isServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val component = ComponentName(context, IslandAccessibilityService::class.java)

        return enabled.split(':').any {
            ComponentName.unflattenFromString(it) == component
        }
    }
}