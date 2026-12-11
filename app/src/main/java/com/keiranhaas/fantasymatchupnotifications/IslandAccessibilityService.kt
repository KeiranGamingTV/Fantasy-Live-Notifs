package com.keiranhaas.fantasymatchupnotifications

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class IslandAccessibilityService : AccessibilityService() {

    private var controller: IslandWindowController? = null
    private var scope: CoroutineScope? = null

    override fun onServiceConnected() {
        super.onServiceConnected()

        teardown()

        val islandController = IslandWindowController(this)
        controller = islandController

        scope = MainScope().also { mainScope ->
            mainScope.launch {
                combine(IslandState.trackingActive, IslandState.snapshot) { active, snapshot ->
                    if (active) snapshot else null
                }.collect { snapshot ->
                    if (snapshot == null) {
                        islandController.hide()
                    } else {
                        islandController.show(snapshot)
                    }
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        controller?.onConfigurationChanged()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        scope?.cancel()
        scope = null
        controller?.hide()
        controller = null
    }
}