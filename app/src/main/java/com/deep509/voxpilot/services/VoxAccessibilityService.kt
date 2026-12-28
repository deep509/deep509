package com.deep509.voxpilot.services

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.deep509.voxpilot.core.ScreenNodeSnapshot
import com.deep509.voxpilot.core.ScreenTreeFormatter
import com.deep509.voxpilot.core.SensitiveAppGuard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * System-wide Accessibility Agent Service that lets VoxPilot inspect the
 * currently visible screen and tap, type, scroll, or navigate inside ANY app.
 * Enforces [SensitiveAppGuard] so banking, UPI, wallet, password, and 2FA apps
 * are never read, tapped, typed into, or captured.
 */
class VoxAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val snapshotLock = Any()
    private var lastNodes: List<ScreenNodeSnapshot> = emptyList()
    private var lastNodeRefs: Map<Int, AccessibilityNodeInfo> = emptyMap()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank() && pkg != packageName) {
            _activePackage.value = pkg
            if (SensitiveAppGuard.isSensitivePackage(pkg)) {
                clearCachedRefs()
            }
        }
    }

    override fun onInterrupt() {
        // Nothing ongoing to tear down
    }

    override fun onDestroy() {
        clearCachedRefs()
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        super.onDestroy()
    }

    /**
     * Returns true when the currently visible window belongs to a protected
     * banking, payment/UPI, wallet, password-manager, or 2FA app.
     */
    fun isCurrentScreenProtected(): Boolean {
        val root = rootInActiveWindow
        val pkg = try {
            root?.packageName?.toString().orEmpty().ifBlank { _activePackage.value }
        } finally {
            recycleIfLegacy(root)
        }
        return SensitiveAppGuard.isSensitivePackage(pkg)
    }

    /**
     * Captures a compact indexed list of visible interactive/meaningful UI nodes.
     * Refuses to inspect protected banking/payment/security apps and skips password fields.
     */
    fun captureScreen(): Pair<String, List<ScreenNodeSnapshot>> {
        val root = rootInActiveWindow ?: return Pair(_activePackage.value, emptyList())
        val pkg = root.packageName?.toString().orEmpty().ifBlank { _activePackage.value }
        if (SensitiveAppGuard.isSensitivePackage(pkg)) {
            recycleIfLegacy(root)
            clearCachedRefs()
            return Pair(pkg, emptyList())
        }
        val snapshots = ArrayList<ScreenNodeSnapshot>(80)
        val refs = HashMap<Int, AccessibilityNodeInfo>(80)
        val rect = Rect()

        fun traverse(node: AccessibilityNodeInfo?, depth: Int, shouldRecycle: Boolean) {
            if (node == null) return
            try {
                if (depth > 28 || snapshots.size >= 90 || !node.isVisibleToUser) return
                // Never inspect or expose password inputs (or cache refs to them)
                if (node.isPassword) return

                node.getBoundsInScreen(rect)
                val validSize = rect.width() > 6 && rect.height() > 6
                val rawText = node.text?.toString()?.trim().orEmpty()
                val rawDesc = node.contentDescription?.toString()?.trim().orEmpty()
                val text = SensitiveAppGuard.redactSensitiveText(rawText)
                val desc = SensitiveAppGuard.redactSensitiveText(rawDesc)
                val id = node.viewIdResourceName?.trim().orEmpty()
                val isInteresting = validSize && (
                    node.isClickable ||
                        node.isEditable ||
                        node.isScrollable ||
                        node.isCheckable ||
                        text.isNotBlank() ||
                        desc.isNotBlank()
                    )

                if (isInteresting) {
                    val idx = snapshots.size
                    snapshots.add(
                        ScreenNodeSnapshot(
                            index = idx,
                            text = text,
                            contentDesc = desc,
                            resourceId = id,
                            className = node.className?.toString().orEmpty(),
                            clickable = node.isClickable,
                            editable = node.isEditable,
                            scrollable = node.isScrollable,
                            checked = if (node.isCheckable) node.isChecked else null,
                            centerX = rect.centerX(),
                            centerY = rect.centerY()
                        )
                    )
                    refs[idx] = obtainCopy(node)
                }

                for (i in 0 until node.childCount) {
                    if (snapshots.size >= 90) break
                    traverse(node.getChild(i), depth + 1, shouldRecycle = true)
                }
            } finally {
                if (shouldRecycle) recycleIfLegacy(node)
            }
        }

        traverse(root, 0, shouldRecycle = true)
        synchronized(snapshotLock) {
            clearCachedRefsLocked()
            lastNodes = snapshots
            lastNodeRefs = refs
        }
        return Pair(pkg, snapshots)
    }

    fun clickNodeByIndex(index: Int): Boolean {
        if (isCurrentScreenProtected()) {
            clearCachedRefs()
            return false
        }
        val (nodeCopy, snap) = synchronized(snapshotLock) {
            val copy = lastNodeRefs[index]?.let { runCatching { obtainCopy(it) }.getOrNull() }
            copy to lastNodes.firstOrNull { it.index == index }
        }
        try {
            if (nodeCopy != null && !nodeCopy.isPassword &&
                runCatching { tryClickNodeOrParent(nodeCopy) }.getOrDefault(false)
            ) {
                return true
            }
        } finally {
            recycleIfLegacy(nodeCopy)
        }
        return if (snap != null) tapCoordinates(snap.centerX.toFloat(), snap.centerY.toFloat()) else false
    }

    fun clickNodeByText(query: String): String? {
        val (_, snapshots) = captureScreen()
        val match = ScreenTreeFormatter.findBestNodeByText(query, snapshots) ?: return null
        val clicked = clickNodeByIndex(match.index)
        return if (clicked) match.displayLabel() else null
    }

    fun typeText(text: String, targetIndex: Int? = null): Boolean {
        if (isCurrentScreenProtected()) {
            clearCachedRefs()
            return false
        }
        val root = rootInActiveWindow ?: return false
        var cachedCopy: AccessibilityNodeInfo? = null
        var editable: AccessibilityNodeInfo? = null
        var editableIsCopy = false
        try {
            cachedCopy = if (targetIndex != null) {
                synchronized(snapshotLock) {
                    lastNodeRefs[targetIndex]?.let { runCatching { obtainCopy(it) }.getOrNull() }
                }
            } else {
                null
            }
            editable = cachedCopy?.let { findEditableSelfOrChild(it) }
            if (editable != null) {
                editableIsCopy = (editable === cachedCopy)
            } else {
                editable = findFocusedOrFirstEditable(root)
                editableIsCopy = (editable === root)
            }

            if (editable != null && !editable.isPassword) {
                editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                editable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                if (editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    return true
                }
                // Fallback: copy to clipboard and paste (works reliably in WebViews & chats)
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("VoxPilot", text))
                if (editable.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                    return true
                }
            }
            return false
        } finally {
            if (editable != null && !editableIsCopy && editable !== root) recycleIfLegacy(editable)
            recycleIfLegacy(cachedCopy)
            recycleIfLegacy(root)
        }
    }

    fun pressEnter(): Boolean {
        if (isCurrentScreenProtected()) {
            clearCachedRefs()
            return false
        }
        val root = rootInActiveWindow ?: return false
        var focused: AccessibilityNodeInfo? = null
        return try {
            focused = findFocusedOrFirstEditable(root) ?: return false
            if (focused.isPassword) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            } else {
                false
            }
        } finally {
            if (focused !== root) recycleIfLegacy(focused)
            recycleIfLegacy(root)
        }
    }

    fun scroll(direction: String): Boolean {
        if (isCurrentScreenProtected()) {
            clearCachedRefs()
            return false
        }
        val dir = direction.lowercase().trim()
        val root = rootInActiveWindow
        var scrollable: AccessibilityNodeInfo? = null
        try {
            scrollable = root?.let { findScrollableNode(it) }
            if (scrollable != null) {
                val action = when (dir) {
                    "up", "backward", "prev", "previous", "top" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                }
                if (scrollable.performAction(action)) return true
            }
        } finally {
            if (scrollable !== root) recycleIfLegacy(scrollable)
            recycleIfLegacy(root)
        }
        // Fallback: dispatch realistic swipe gesture across screen
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        return when (dir) {
            "up", "top" -> swipe(w * 0.5f, h * 0.30f, w * 0.5f, h * 0.78f, 320L)
            "left" -> swipe(w * 0.20f, h * 0.5f, w * 0.85f, h * 0.5f, 300L)
            "right" -> swipe(w * 0.85f, h * 0.5f, w * 0.20f, h * 0.5f, 300L)
            else -> swipe(w * 0.5f, h * 0.78f, w * 0.5f, h * 0.28f, 320L)
        }
    }

    fun tapCoordinates(x: Float, y: Float): Boolean {
        if (isCurrentScreenProtected()) {
            clearCachedRefs()
            return false
        }
        val path = Path().apply { moveTo(x.coerceAtLeast(1f), y.coerceAtLeast(1f)) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
        return dispatchGestureSync(GestureDescription.Builder().addStroke(stroke).build())
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 320L): Boolean {
        if (isCurrentScreenProtected()) {
            clearCachedRefs()
            return false
        }
        val path = Path().apply {
            moveTo(x1.coerceAtLeast(1f), y1.coerceAtLeast(1f))
            lineTo(x2.coerceAtLeast(1f), y2.coerceAtLeast(1f))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return dispatchGestureSync(GestureDescription.Builder().addStroke(stroke).build())
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun openQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
    fun toggleSplitScreen(): Boolean = performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)

    fun lockScreen(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } else {
            false
        }
    }

    fun takeScreenshotAction(): Boolean {
        if (isCurrentScreenProtected()) {
            clearCachedRefs()
            return false
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        } else {
            false
        }
    }

    private fun dispatchGestureSync(gesture: GestureDescription): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return dispatchGesture(gesture, null, mainHandler)
        }
        val latch = CountDownLatch(1)
        var completed = false
        val started = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    completed = true
                    latch.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    completed = false
                    latch.countDown()
                }
            },
            mainHandler
        )
        if (!started) return false
        latch.await(1500, TimeUnit.MILLISECONDS)
        return completed
    }

    private fun tryClickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 6) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                if (current !== node) recycleIfLegacy(current)
                return true
            }
            val nextParent = current.parent
            if (current !== node) recycleIfLegacy(current)
            current = nextParent
            hops++
        }
        if (current !== node) recycleIfLegacy(current)
        return false
    }

    private fun findFocusedOrFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { focused ->
            if (focused.isEditable && focused.isVisibleToUser && !focused.isPassword) return focused
            recycleIfLegacy(focused)
        }
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited < 220) {
                val n = queue.removeFirst()
                visited++
                if (n.isEditable && n.isVisibleToUser && !n.isPassword) return n
                for (i in 0 until n.childCount) {
                    n.getChild(i)?.let(queue::addLast)
                }
                if (n !== root) recycleIfLegacy(n)
            }
            return null
        } finally {
            while (queue.isNotEmpty()) {
                val leftover = queue.removeFirst()
                if (leftover !== root) recycleIfLegacy(leftover)
            }
        }
    }

    private fun findEditableSelfOrChild(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isVisibleToUser && !node.isPassword) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (child.isEditable && child.isVisibleToUser && !child.isPassword) return child
            recycleIfLegacy(child)
        }
        return null
    }

    private fun findScrollableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited < 200) {
                val n = queue.removeFirst()
                visited++
                if (n.isScrollable && n.isVisibleToUser) return n
                for (i in 0 until n.childCount) {
                    n.getChild(i)?.let(queue::addLast)
                }
                if (n !== root) recycleIfLegacy(n)
            }
            return null
        } finally {
            while (queue.isNotEmpty()) {
                val leftover = queue.removeFirst()
                if (leftover !== root) recycleIfLegacy(leftover)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun obtainCopy(node: AccessibilityNodeInfo): AccessibilityNodeInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            AccessibilityNodeInfo(node)
        } else {
            AccessibilityNodeInfo.obtain(node)
        }
    }

    @Suppress("DEPRECATION")
    private fun recycleIfLegacy(node: AccessibilityNodeInfo?) {
        if (node != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { node.recycle() }
        }
    }

    private fun clearCachedRefs() {
        synchronized(snapshotLock) { clearCachedRefsLocked() }
    }

    private fun clearCachedRefsLocked() {
        lastNodeRefs.values.forEach { recycleIfLegacy(it) }
        lastNodeRefs = emptyMap()
        lastNodes = emptyList()
    }

    companion object {
        @Volatile
        var instance: VoxAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _activePackage = MutableStateFlow("")
        val activePackage: StateFlow<String> = _activePackage.asStateFlow()
    }
}
