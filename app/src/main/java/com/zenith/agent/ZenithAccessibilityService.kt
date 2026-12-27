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
import androidx.annotation.RequiresApi
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import com.zenith.agent.safety.ZenithSafetyController

class ZenithAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ZenithAccessibilityService? = null

        private val SENSITIVE_KEYWORDS = listOf(
            "pay", "payment", "buy", "purchase", "order", "checkout",
            "send", "transfer", "delete", "remove", "confirm purchase"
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

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        // Do not leave a stale service reference after the user disables access.
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        screenshotExecutor.shutdown()
        super.onDestroy()
    }

    fun isProtectedScreen(): Boolean {
        val root = rootInActiveWindow ?: return true
        val pkg = root.packageName?.toString()?.lowercase().orEmpty()
        if (pkg.isBlank()) return true
        return PROTECTED_PACKAGES.any { pkg.startsWith(it) } ||
            ZenithSafetyController.isProtectedPackage(pkg)
    }

    /**
     * Returns visible text and actionable controls from the current window.
     * Password values are deliberately never read or included.
     */
    fun readScreenElements(): List<UiNodeItem> {
        val root = rootInActiveWindow ?: return emptyList()
        val items = mutableListOf<UiNodeItem>()
        val seen = mutableSetOf<String>()
        collectNodes(root, items, seen)
        return items
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<UiNodeItem>,
        seen: MutableSet<String>
    ) {
        if (!node.isVisibleToUser || out.size >= 120) return

        val rect = Rect()
        node.getBoundsInScreen(rect)
        val isPassword = node.isPassword
        val label = if (isPassword) {
            ""
        } else {
            sequenceOf(
                node.text?.toString(),
                node.contentDescription?.toString(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString() else null
            ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
        }

        val hasUsefulInfo = label.isNotEmpty() || node.isClickable || node.isEditable || node.isScrollable
        if (hasUsefulInfo && !rect.isEmpty) {
            val safeLabel = when {
                isPassword -> "Password field (value hidden)"
                label.isNotEmpty() -> label.take(100)
                node.isEditable -> "Unlabelled text field"
                node.isScrollable -> "Scrollable area"
                else -> "Unlabelled control"
            }
            val key = "${safeLabel.lowercase()}|${rect.flattenToString()}|${node.className}"
            if (seen.add(key)) {
                out.add(
                    UiNodeItem(
                        id = out.size + 1,
                        label = safeLabel,
                        viewId = node.viewIdResourceName.orEmpty(),
                        clickable = node.isClickable && node.isEnabled,
                        editable = node.isEditable && node.isEnabled && !isPassword,
                        bounds = Rect(rect),
                        packageName = node.packageName?.toString().orEmpty(),
                        className = node.className?.toString().orEmpty(),
                        enabled = node.isEnabled,
                        focusable = node.isFocusable,
                        scrollable = node.isScrollable,
                        selected = node.isSelected,
                        password = isPassword,
                        focused = node.isFocused,
                        checkable = node.isCheckable,
                        checked = node.isChecked
                    )
                )
            }
        }

        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child -> collectNodes(child, out, seen) }
        }
    }

    fun screenContextSummary(elements: List<UiNodeItem> = readScreenElements()): String {
        val root = rootInActiveWindow
        val metrics = resources.displayMetrics
        return buildString {
            append("Package: ${root?.packageName ?: "unknown"}\n")
            append("Window class: ${root?.className ?: "unknown"}\n")
            append("Display: ${metrics.widthPixels}x${metrics.heightPixels}\n")
            append("Visible nodes: ${elements.size}\n")
            append("Actionable controls: ${elements.count { it.clickable || it.editable }}\n")
            append("Scrollable areas: ${elements.count { it.scrollable }}\n")
            val focused = elements.firstOrNull { it.focused }
            append("Focused control: ${focused?.label ?: "none"}\n")
            append("Selected controls: ${elements.filter { it.selected }.take(8).joinToString { it.label }.ifBlank { "none" }}\n")
            append("Checked controls: ${elements.filter { it.checkable && it.checked }.take(8).joinToString { it.label }.ifBlank { "none" }}")
        }
    }

    fun isSensitiveLabel(label: String): Boolean =
        ZenithSafetyController.isSensitiveControl(label) ||
            SENSITIVE_KEYWORDS.any {
                Regex("\\b${Regex.escape(it)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(label)
            }

    fun tapBounds(rect: Rect, onDone: (Boolean) -> Unit = {}) {
        if (rect.isEmpty) {
            onDone(false)
            return
        }
        val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 90L))
            .build()
        val started = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = onDone(true)
            override fun onCancelled(gestureDescription: GestureDescription?) = onDone(false)
        }, null)
        if (!started) onDone(false)
    }

    fun activePackageName(): String = rootInActiveWindow?.packageName?.toString().orEmpty()

    suspend fun tapBoundsAwait(rect: Rect): Boolean =
        kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            tapBounds(rect) { success ->
                if (continuation.isActive) continuation.resumeWith(Result.success(success))
            }
        }

    suspend fun scrollScreenAwait(direction: String): Boolean =
        kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            scrollScreen(direction) { success ->
                if (continuation.isActive) continuation.resumeWith(Result.success(success))
            }
        }

    /**
     * Submits the currently focused, non-password text field (for example a search box).
     * It never reads or submits password fields.
     */
    fun submitFocusedTextField(): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findFocusedEditable(root) ?: return false
        if (!target.isEnabled || target.isPassword) return false

        // Enter can send a chat message or submit a form in many apps.
        // Automatic submission is therefore restricted to explicitly labelled
        // search/query fields; other fields require a deliberate user action.
        if (ZenithSearchMatcher.score(searchMetadata(target)) == 0) return false

        return (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && performImeEnterIfSupported(target)) ||
            findSearchSubmitControl(root)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun findFocusedEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isEnabled && !node.isPassword && node.isFocused) return node
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child ->
                findFocusedEditable(child)?.let { return it }
            }
        }
        return null
    }

    /** Types dictated text into the focused field, or the only safe editable field. */
    fun typeIntoFocusedField(text: String): Boolean {
        if (text.isBlank() || text.length > 500) return false
        val root = rootInActiveWindow ?: return false
        val focused = findFocusedEditable(root)
        val target = focused ?: findOnlyEditable(root) ?: return false
        return setTextOnNode(target, text)
    }

    /**
     * Searches inside the current app without an AI request. It opens a clearly
     * labelled Search control when necessary, then fills and submits its field.
     */
    suspend fun searchInCurrentApp(query: String): Boolean {
        if (query.isBlank() || query.length > 300) return false
        var root = rootInActiveWindow ?: return false
        var field = findBestSearchEditable(root)

        if (field == null) {
            val searchControl = findSearchControl(root) ?: return false
            val rect = Rect().also { searchControl.getBoundsInScreen(it) }
            if (rect.isEmpty || !tapBoundsAwait(rect)) return false
            delay(300L)
            root = rootInActiveWindow ?: return false
            field = findBestSearchEditable(root) ?: return false
        }

        if (!setTextOnNode(field, query)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && performImeEnterIfSupported(field)) {
            return true
        }

        val submit = findSearchSubmitControl(rootInActiveWindow ?: return false) ?: return false
        return submit.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /**
     * ACTION_IME_ENTER was added in API 30. Older Android versions fall back
     * to an explicitly labelled Search/Go/Enter control instead of invoking
     * a newer platform API or claiming that a search was submitted.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun performImeEnterIfSupported(node: AccessibilityNodeInfo): Boolean =
        node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)

    private fun setTextOnNode(node: AccessibilityNodeInfo, value: String): Boolean {
        if (!node.isEnabled || node.isPassword || !node.isEditable) return false
        if (!node.isFocused) {
            val focused = node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (!focused) node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findOnlyEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val found = mutableListOf<AccessibilityNodeInfo>()
        collectEditable(root, found)
        return found.singleOrNull()
    }

    private fun collectEditable(node: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        if (out.size > 1) return
        if (node.isVisibleToUser && node.isEditable && node.isEnabled && !node.isPassword) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectEditable(it, out) }
        }
    }

    private fun searchMetadata(node: AccessibilityNodeInfo): String = buildString {
        append(node.text?.toString().orEmpty()).append(' ')
        append(node.contentDescription?.toString().orEmpty()).append(' ')
        append(node.viewIdResourceName.orEmpty()).append(' ')
        append(node.className?.toString().orEmpty()).append(' ')
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            append(node.hintText?.toString().orEmpty())
        }
    }.lowercase()

    private fun findBestSearchEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
        fun visit(node: AccessibilityNodeInfo) {
            if (node.isVisibleToUser && node.isEditable && node.isEnabled && !node.isPassword) {
                val metadata = searchMetadata(node)
                val score = ZenithSearchMatcher.score(metadata)
                if (score > 0) candidates.add(node to score)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
        }
        visit(root)
        return candidates.maxByOrNull { it.second }?.first
    }

    private fun findSearchControl(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && node.isEnabled && node.isClickable &&
                "search" in searchMetadata(node)
            ) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { visit(it)?.let { match -> return match } }
            }
            return null
        }
        return visit(root)
    }

    private fun findSearchSubmitControl(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val label = sequenceOf(
                node.text?.toString(),
                node.contentDescription?.toString()
            ).firstOrNull { !it.isNullOrBlank() }?.trim()?.lowercase().orEmpty()
            if (node.isVisibleToUser && node.isEnabled && node.isClickable &&
                label in setOf("search", "go", "enter")
            ) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { visit(it)?.let { match -> return match } }
            }
            return null
        }
        return visit(root)
    }

    fun typeIntoBounds(rect: Rect, text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findEditableAt(root, rect) ?: return false
        // Some apps expose editable search boxes that are not marked clickable.
        // Explicitly focus the field before setting text so the input action is reliable.
        if (!target.isFocused) {
            val focused = target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (!focused) target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findEditableAt(node: AccessibilityNodeInfo, targetRect: Rect): AccessibilityNodeInfo? {
        val r = Rect()
        node.getBoundsInScreen(r)
        if (node.isEditable && node.isEnabled && !node.isPassword && r == targetRect) return node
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
        val (startY, endY) = if (direction.equals("up", true)) {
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

    /**
     * Accessibility screenshots are supported on Android 11+ when the OS permits
     * the service to capture the active display. Older versions return null.
     */
    fun captureVisualFallback(onResult: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    screenshotExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val bitmap = try {
                                val hardware = Bitmap.wrapHardwareBuffer(
                                    screenshot.hardwareBuffer,
                                    screenshot.colorSpace
                                )
                                hardware?.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                screenshot.hardwareBuffer.close()
                            }
                            onResult(bitmap)
                        }

                        override fun onFailure(errorCode: Int) = onResult(null)
                    }
                )
            }.onFailure { onResult(null) }
        } else {
            onResult(null)
        }
    }
}
