package com.raky.remote

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Gestures will only be dispatched after explicit user opt-in and authenticated pairing.
 * No hidden control or background surveillance is implemented.
 */
class RemoteAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}
