package com.zenith.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.Executors

class ZenithAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ZenithAccessibilityService? = null

        private val SENSITIVE_KEYWORDS = listOf(
            "pay", "buy", "purchase", "order", "checkout", "send", "transfer", "delete", "remove"
        )
        private val PROTECTED_PACKAGES = listOf(
            "com.android.systemui",
            "com.google.android.apps.walletnfcrel",
            "com.phonepe.app",
            "net.one97.paytm",
            "com.google.android.apps.nbu.paisa.user"
        )
    }

    private val screenshotExecutor = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        screenshotExecutor.shutdown()
        super.onDestroy()
    }

    fun isProtectedScreen(): Boolean {
        val pkg = rootInActiveWindow?.packageName?.toString()?.lowercase() ?: return false
        return PROTECTED_PACKAGES.any { pkg.startsWith(it) }
    }

    fun readScreenElements(): List<UiNodeItem> {
        val root = rootInActiveWindow ?: return emptyList()
        val items = mutableListOf<UiNodeItem>()
        collectNodes(root, items)
        return items
    }

    private fun collectNodes(node: AccessibilityNodeInfo, out: MutableList<UiNodeItem>) {
        if (!node.isVisibleToUser || out.size >= 80) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val label = sequenceOf(
            node.text?.toString(),
            node.contentDescription?.toString(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString() else null
        ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()

        if ((node.isClickable || node.isEditable) && !rect.isEmpty && label.isNotEmpty()) {
            out.add(
                UiNodeItem(
                    id = out.size + 1,
                    label = label.take(60),
                    viewId = node.viewIdResourceName.orEmpty(),
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    bounds = rect
                )
            )
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectNodes(it, out) }
        }
    }

    fun isSensitiveLabel(label: String): Boolean {
        val lower = label.lowercase()
        return SENSITIVE_KEYWORDS.any { Regex("\\b$it\\b").containsMatchIn(lower) }
    }

    fun tapBounds(rect: Rect, onDone: (Boolean) -> Unit = {}) {
        val path = Path().apply {
            moveTo(rect.exactCenterX(), rect.exactCenterY())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 90L))
            .build()
        val started = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = onDone(true)
            override fun onCancelled(gestureDescription: GestureDescription?) = onDone(false)
        }, null)
        if (!started) onDone(false)
    }

    fun typeIntoBounds(rect: Rect, text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findEditableAt(root, rect) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findEditableAt(node: AccessibilityNodeInfo, targetRect: Rect): AccessibilityNodeInfo? {
        val r = Rect()
        node.getBoundsInScreen(r)
        if (node.isEditable && r == targetRect) return node
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child ->
                findEditableAt(child, targetRect)?.let { return it }
            }
        }
        return null
    }

    fun scrollScreen(direction: String, onDone: (Boolean) -> Unit = {}) {
        val metrics = resources.displayMetrics
        val cx = metrics.widthPixels * 0.5f
        val (startY, endY) = if (direction == "up") {
            metrics.heightPixels * 0.28f to metrics.heightPixels * 0.76f
        } else {
            metrics.heightPixels * 0.76f to metrics.heightPixels * 0.28f
        }
        val path = Path().apply {
            moveTo(cx, startY)
            lineTo(cx, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 280L))
            .build()
        val started = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = onDone(true)
            override fun onCancelled(gestureDescription: GestureDescription?) = onDone(false)
        }, null)
        if (!started) onDone(false)
    }

    fun captureVisualFallback(onResult: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hw = Bitmap.wrapHardwareBuffer(
                            screenshot.hardwareBuffer,
                            screenshot.colorSpace
                        )
                        val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        screenshot.hardwareBuffer.close()
                        onResult(soft)
                    }

                    override fun onFailure(errorCode: Int) = onResult(null)
                }
            )
        } else {
            onResult(null)
        }
    }
}
