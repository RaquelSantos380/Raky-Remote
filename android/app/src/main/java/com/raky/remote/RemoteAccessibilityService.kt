package com.raky.remote

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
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

        fun isConnected(): Boolean = instance != null

        fun handleRemoteCommand(json: JSONObject) {
            val service = instance ?: return
            when (json.optString("type")) {
                "control" -> when (json.optString("action")) {
                    "touch" -> {
                        val x = json.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f)
                        val y = json.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f)
                        when (json.optString("touchAction")) {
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
                    "text" -> service.pasteIntoFocusedField(json.optString("text"))
                    "key" -> service.handleVirtualKey(json.optString("key"))
                    "back" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    "home" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    "scroll_up" -> service.swipe(0.5f, 0.78f, 0.5f, 0.28f)
                    "scroll_down" -> service.swipe(0.5f, 0.28f, 0.5f, 0.78f)
                }
            }
        }
    }

    private fun handleVirtualKey(key: String) {
        val target = rootInActiveWindow?.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        when (key) {
            "backspace" -> {
                val current = target.text?.toString() ?: return
                val start = target.textSelectionStart.coerceAtLeast(0)
                val end = target.textSelectionEnd.coerceAtLeast(0)
                val from = minOf(start, end).coerceIn(0, current.length)
                val to = maxOf(start, end).coerceIn(0, current.length)
                if (from == 0 && to == 0) return
                val removeFrom = if (from == to) (from - 1).coerceAtLeast(0) else from
                val updated = current.removeRange(removeFrom, to)
                val args = android.os.Bundle().apply {
                    putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
                }
                target.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
            "enter" -> target.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            "space" -> pasteIntoFocusedField(" ")
            else -> if (key.length == 1) pasteIntoFocusedField(key)
        }
    }

    private fun pasteIntoFocusedField(text: String) {
        if (text.isEmpty()) return
        val target = rootInActiveWindow?.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Raky Remote", text))
        target.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_PASTE)
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long = 260L) {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val path = Path().apply {
            moveTo(x1 * metrics.widthPixels, y1 * metrics.heightPixels)
            lineTo(x2 * metrics.widthPixels, y2 * metrics.heightPixels)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
        dispatchGesture(gesture, null, null)
    }
}
