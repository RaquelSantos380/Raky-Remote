package com.raky.remote

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject

class RemoteAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    companion object {
        @Volatile private var instance: RemoteAccessibilityService? = null
        private var touchStart: Pair<Float, Float>? = null
        fun handleRemoteCommand(json: JSONObject) {
            val service = instance ?: return
            when (json.optString("type")) {
                "control" -> when (json.optString("action")) {\n                    "touch" -> when (json.optString("touchAction")) {\n                        "down" -> touchStart = Pair(json.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f), json.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f))\n                        "cancel" -> touchStart = null\n                        "up" -> {\n                            val x = json.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f)\n                            val y = json.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f)\n                            val start = touchStart ?: Pair(x, y); touchStart = null\n                            val distance = kotlin.math.hypot(x - start.first, y - start.second)\n                            val duration = if (distance < 0.012f) 75L else (180L + distance * 220L).toLong().coerceIn(180L, 420L)\n                            service.swipe(start.first, start.second, x, y, duration)\n                        }\n                    }
                    "back" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    "home" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    "scroll_up" -> service.swipe(0.5f, 0.78f, 0.5f, 0.28f)
                    "scroll_down" -> service.swipe(0.5f, 0.28f, 0.5f, 0.78f)
                }
                "touch" -> {
                    val x = json.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f)
                    val y = json.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f)
                    when (json.optString("action")) {
                        "down" -> touchStart = Pair(x, y)
                        "cancel" -> touchStart = null
                        "up" -> {
                            val start = touchStart ?: Pair(x, y)
                            touchStart = null
                            val distance = kotlin.math.hypot(x - start.first, y - start.second)
                            val duration = if (distance < 0.012f) 75L else (180L + distance * 220L).toLong().coerceIn(180L, 420L)
                            service.swipe(start.first, start.second, x, y, duration)
                        }
                    }
                }
            }
        }
    }
    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long = 260L) {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val path = Path().apply {
            moveTo(x1 * metrics.widthPixels, y1 * metrics.heightPixels)
            lineTo(x2 * metrics.widthPixels, y2 * metrics.heightPixels)
        }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
        dispatchGesture(gesture, null, null)
    }
}