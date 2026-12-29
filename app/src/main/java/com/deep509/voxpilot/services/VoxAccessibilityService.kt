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
import com.deep509.voxpilot.core.CrashLogger
import com.deep509.voxpilot.core.ScreenNodeSnapshot
import com.deep509.voxpilot.core.ScreenTreeFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * System-wide Accessibility Agent Service that lets VoxPilot inspect the
 * currently visible app (including dialogs & bottom sheets, skipping VoxPilot's own
 * floating overlay) and tap, select, search, type, scroll, or navigate inside ANY app.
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
     * Collects visible windows belonging to the foreground app (skipping VoxPilot's
     * own overlay bubble/capture activity and empty system bars).
     */
    private fun findTargetRoots(): List<AccessibilityNodeInfo> {
        val roots = ArrayList<AccessibilityNodeInfo>()
        runCatching {
            val allWindows = windows
            if (!allWindows.isNullOrEmpty()) {
                for (w in allWindows) {
                    val r = runCatching { w.root }.getOrNull() ?: continue
                    val pkg = runCatching { r.packageName?.toString().orEmpty() }.getOrDefault("")
                    if (pkg.isBlank() || pkg == packageName || pkg == "com.android.systemui") continue
                    if (w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION ||
                        w.isFocused || w.isActive
                    ) {
                        roots.add(r)
                    }
                }
            }
        }
        if (roots.isEmpty()) {
            runCatching { rootInActiveWindow }.getOrNull()?.let { r ->
                val pkg = runCatching { r.packageName?.toString().orEmpty() }.getOrDefault("")
                if (pkg != packageName) roots.add(r)
            }
        }
        return roots
    }

    /**
     * Captures a compact indexed list of visible interactive/meaningful UI nodes.
     * Aggregates child text onto clickable containers (crucial for YouTube video cards,
     * WhatsApp rows, Instagram posts, and Settings options!).
     */
    fun captureScreen(): Pair<String, List<ScreenNodeSnapshot>> {
        val roots = findTargetRoots()
        if (roots.isEmpty()) return Pair(_activePackage.value, emptyList())

        var detectedPkg = _activePackage.value
        val snapshots = ArrayList<ScreenNodeSnapshot>(110)
        val refs = HashMap<Int, AccessibilityNodeInfo>(110)
        val seenKeys = HashSet<String>()
        val rect = Rect()

        fun aggregateChildText(node: AccessibilityNodeInfo, depth: Int, acc: MutableList<String>) {
            if (depth > 3 || acc.size >= 4) return
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                val t = runCatching { child.text?.toString()?.trim().orEmpty() }.getOrDefault("")
                val d = runCatching { child.contentDescription?.toString()?.trim().orEmpty() }.getOrDefault("")
                val best = t.ifBlank { d }
                if (best.isNotBlank() && best.length >= 2 && best !in acc) {
                    acc.add(best.take(60))
                }
                if (acc.size < 4) aggregateChildText(child, depth + 1, acc)
            }
        }

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 28 || snapshots.size >= 110) return
            val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
            if (!visible) return

            runCatching { node.getBoundsInScreen(rect) }.onFailure { return }
            val validSize = rect.width() > 8 && rect.height() > 8
            val pkg = runCatching { node.packageName?.toString().orEmpty() }.getOrDefault("")
            if (pkg.isNotBlank() && pkg != packageName && detectedPkg.isBlank()) {
                detectedPkg = pkg
            }

            val clickable = runCatching { node.isClickable }.getOrDefault(false)
            val editable = runCatching { node.isEditable }.getOrDefault(false)
            val scrollable = runCatching { node.isScrollable }.getOrDefault(false)
            val checkable = runCatching { node.isCheckable }.getOrDefault(false)
            val checked = if (checkable) runCatching { node.isChecked }.getOrNull() else null
            var text = runCatching { node.text?.toString()?.trim().orEmpty() }.getOrDefault("")
            val desc = runCatching { node.contentDescription?.toString()?.trim().orEmpty() }.getOrDefault("")
            val id = runCatching { node.viewIdResourceName?.trim().orEmpty() }.getOrDefault("")
            val cls = runCatching { node.className?.toString().orEmpty() }.getOrDefault("")

            // Crucial for YouTube/WhatsApp/Settings: lift child title text up onto empty clickable cards!
            if (clickable && text.isBlank() && desc.isBlank()) {
                val lifted = mutableListOf<String>()
                aggregateChildText(node, 0, lifted)
                if (lifted.isNotEmpty()) text = lifted.joinToString(" • ").take(120)
            }

            val isInteresting = validSize && (
                clickable || editable || scrollable || checkable || text.isNotBlank() || desc.isNotBlank()
                )

            if (isInteresting) {
                val dedupeKey = "${rect.centerX() / 12}:${rect.centerY() / 12}:${text.take(20)}:${desc.take(20)}"
                if (seenKeys.add(dedupeKey)) {
                    val idx = snapshots.size
                    snapshots.add(
                        ScreenNodeSnapshot(
                            index = idx,
                            text = text,
                            contentDesc = desc,
                            resourceId = id,
                            className = cls,
                            clickable = clickable,
                            editable = editable,
                            scrollable = scrollable,
                            checked = checked,
                            centerX = rect.centerX(),
                            centerY = rect.centerY()
                        )
                    )
                    runCatching {
                        refs[idx] = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            node
                        } else {
                            @Suppress("DEPRECATION")
                            AccessibilityNodeInfo.obtain(node)
                        }
                    }
                }
            }

            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                traverse(child, depth + 1)
            }
        }

        // Prefer the topmost/last root first (dialogs & bottom sheets overlay main window)
        roots.asReversed().forEach { root ->
            val pkg = runCatching { root.packageName?.toString().orEmpty() }.getOrDefault("")
            if (pkg.isNotBlank() && pkg != packageName) detectedPkg = pkg
            runCatching { traverse(root, 0) }
        }

        synchronized(snapshotLock) {
            clearCachedRefsLocked()
            lastNodes = snapshots
            lastNodeRefs = refs
        }
        return Pair(detectedPkg, snapshots)
    }

    fun clickNodeByIndex(index: Int): Boolean {
        val (node, snap) = synchronized(snapshotLock) {
            lastNodeRefs[index] to lastNodes.firstOrNull { it.index == index }
        }
        if (node != null) {
            val clicked = runCatching { tryClickNodeOrParent(node) }.getOrDefault(false)
            if (clicked) return true
        }
        return if (snap != null && snap.centerX > 0 && snap.centerY > 0) {
            tapCoordinates(snap.centerX.toFloat(), snap.centerY.toFloat())
        } else {
            false
        }
    }

    fun clickNodeByText(query: String): String? {
        val (_, snapshots) = captureScreen()
        val match = ScreenTreeFormatter.findBestNodeByText(query, snapshots) ?: return null
        val clicked = clickNodeByIndex(match.index)
        return if (clicked) match.displayLabel() else null
    }

    fun clickOrdinal(ordinal: Int, categoryHint: String = ""): String? {
        val (_, snapshots) = captureScreen()
        val match = ScreenTreeFormatter.findOrdinalTarget(snapshots, ordinal, categoryHint) ?: return null
        val clicked = clickNodeByIndex(match.index)
        return if (clicked) match.displayLabel() else null
    }

    fun searchInActiveApp(query: String): Boolean {
        val (_, snapshots) = captureScreen()
        val searchNode = ScreenTreeFormatter.findSearchNode(snapshots)
        if (searchNode != null) {
            if (!searchNode.editable) {
                clickNodeByIndex(searchNode.index)
                Thread.sleep(650)
                captureScreen()
            }
            val typed = typeText(query, null)
            if (typed) {
                Thread.sleep(250)
                pressEnter()
                return true
            }
        }
        // Fallback: try typing directly into any focused/editable input field
        return if (typeText(query, null)) {
            Thread.sleep(250)
            pressEnter()
            true
        } else {
            false
        }
    }

    fun readScreenSummary(): String {
        val (pkg, snapshots) = captureScreen()
        return ScreenTreeFormatter.summarizeForSpeech(pkg, snapshots)
    }

    fun typeText(text: String, targetIndex: Int? = null): Boolean {
        val root = findTargetRoots().lastOrNull() ?: return false
        val targetNode: AccessibilityNodeInfo? = when {
            targetIndex != null -> synchronized(snapshotLock) { lastNodeRefs[targetIndex] }
            else -> findFocusedOrFirstEditable(root)
        }
        val editable = targetNode?.let { runCatching { findEditableSelfOrChild(it) }.getOrNull() }
            ?: runCatching { findFocusedOrFirstEditable(root) }.getOrNull()
        if (editable != null) {
            return runCatching {
                editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                editable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                if (editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    return@runCatching true
                }
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("VoxPilot", text))
                editable.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }.getOrDefault(false)
        }
        return false
    }

    fun pressEnter(): Boolean {
        val root = findTargetRoots().lastOrNull() ?: return false
        val focused = runCatching { findFocusedOrFirstEditable(root) }.getOrNull() ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }.getOrDefault(false)
        } else {
            false
        }
    }

    fun scroll(direction: String): Boolean {
        val dir = direction.lowercase().trim()
        val root = findTargetRoots().lastOrNull()
        val scrollable = root?.let { runCatching { findScrollableNode(it) }.getOrNull() }
        if (scrollable != null) {
            val action = when (dir) {
                "up", "backward", "prev", "previous", "top" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            }
            if (runCatching { scrollable.performAction(action) }.getOrDefault(false)) return true
        }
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

    fun tapCoordinates(x: Float, y: Float): Boolean = runCatching {
        val path = Path().apply { moveTo(x.coerceAtLeast(1f), y.coerceAtLeast(1f)) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 70L)
        dispatchGestureSync(GestureDescription.Builder().addStroke(stroke).build())
    }.getOrDefault(false)

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 320L): Boolean = runCatching {
        val path = Path().apply {
            moveTo(x1.coerceAtLeast(1f), y1.coerceAtLeast(1f))
            lineTo(x2.coerceAtLeast(1f), y2.coerceAtLeast(1f))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        dispatchGestureSync(GestureDescription.Builder().addStroke(stroke).build())
    }.getOrDefault(false)

    fun goBack(): Boolean = runCatching { performGlobalAction(GLOBAL_ACTION_BACK) }.getOrDefault(false)
    fun goHome(): Boolean = runCatching { performGlobalAction(GLOBAL_ACTION_HOME) }.getOrDefault(false)
    fun openRecents(): Boolean = runCatching { performGlobalAction(GLOBAL_ACTION_RECENTS) }.getOrDefault(false)
    fun openNotifications(): Boolean = runCatching { performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) }.getOrDefault(false)
    fun openQuickSettings(): Boolean = runCatching { performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) }.getOrDefault(false)
    fun toggleSplitScreen(): Boolean = runCatching { performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN) }.getOrDefault(false)

    fun lockScreen(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }.getOrDefault(false)
        } else false
    }

    fun takeScreenshotAction(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) }.getOrDefault(false)
        } else false
    }

    private fun dispatchGestureSync(gesture: GestureDescription): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return runCatching { dispatchGesture(gesture, null, mainHandler) }.getOrDefault(false)
        }
        val latch = CountDownLatch(1)
        var completed = false
        val started = runCatching {
            dispatchGesture(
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
        }.getOrElse { err ->
            CrashLogger.logNonFatal(this, "Accessibility.gesture", err)
            false
        }
        if (!started) return false
        latch.await(1500, TimeUnit.MILLISECONDS)
        return completed
    }

    private fun tryClickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 6) {
            if (current.isClickable && runCatching { current.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
                return true
            }
            current = runCatching { current.parent }.getOrNull()
            hops++
        }
        return false
    }

    private fun findFocusedOrFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.let {
            if (runCatching { it.isEditable }.getOrDefault(false)) return it
        }
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 240) {
            val n = queue.removeFirst()
            visited++
            if (runCatching { n.isEditable && n.isVisibleToUser }.getOrDefault(false)) return n
            val count = runCatching { n.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                runCatching { n.getChild(i) }.getOrNull()?.let(queue::addLast)
            }
        }
        return null
    }

    private fun findEditableSelfOrChild(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (runCatching { node.isEditable }.getOrDefault(false)) return node
        val count = runCatching { node.childCount }.getOrDefault(0)
        for (i in 0 until count) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            if (runCatching { child.isEditable }.getOrDefault(false)) return child
        }
        return null
    }

    private fun findScrollableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 240) {
            val n = queue.removeFirst()
            visited++
            if (runCatching { n.isScrollable && n.isVisibleToUser }.getOrDefault(false)) return n
            val count = runCatching { n.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                runCatching { n.getChild(i) }.getOrNull()?.let(queue::addLast)
            }
        }
        return null
    }

    private fun clearCachedRefs() {
        synchronized(snapshotLock) { clearCachedRefsLocked() }
    }

    @Suppress("DEPRECATION")
    private fun clearCachedRefsLocked() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            lastNodeRefs.values.forEach { runCatching { it.recycle() } }
        }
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
