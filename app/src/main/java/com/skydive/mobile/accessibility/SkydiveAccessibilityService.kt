package com.skydive.mobile.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Base64
import android.util.DisplayMetrics
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.skydive.mobile.SkydiveApp
import com.skydive.mobile.agent.ActionType
import com.skydive.mobile.agent.AgentAction
import com.skydive.mobile.agent.DeviceController
import com.skydive.mobile.agent.ScreenSnapshot
import com.skydive.mobile.agent.UiNodeInfo
import com.skydive.mobile.overlay.CursorAnimatorBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.roundToInt

class SkydiveAccessibilityService : AccessibilityService(), DeviceController {

    private var lastScreenshotTimeMs = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        SkydiveApp.instance.agentEngine.attachController(this)
        SkydiveApp.instance.typlessEngine.attachController(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Live snapshots are pulled on-demand in the Skydive agent loop
    }

    override fun onInterrupt() {
        SkydiveApp.instance.agentEngine.stop()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val settings = SkydiveApp.instance.settingsStore.settings.value
        if (settings.volumeDownKillSwitch &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN &&
            SkydiveApp.instance.agentEngine.uiState.value.isRunning
        ) {
            SkydiveApp.instance.agentEngine.stop()
            return true
        }
        return super.onKeyEvent(event)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        _isConnected.value = false
        SkydiveApp.instance.agentEngine.attachController(null)
        SkydiveApp.instance.typlessEngine.attachController(null)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        _isConnected.value = false
        SkydiveApp.instance.agentEngine.attachController(null)
        SkydiveApp.instance.typlessEngine.attachController(null)
        super.onDestroy()
    }

    override fun isReady(): Boolean = _isConnected.value

    override fun getForegroundAppPackage(): String {
        return findTargetWindowRoot()?.packageName?.toString().orEmpty()
    }

    override suspend fun showCursorMove(xNorm: Int, yNorm: Int, durationMs: Long, isTap: Boolean) {
        CursorAnimatorBridge.animateTo(xNorm, yNorm, durationMs, isTap)
        if (durationMs > 0) {
            delay(durationMs.coerceAtMost(450L))
        }
    }

    override suspend fun captureScreen(includeScreenshot: Boolean): ScreenSnapshot? {
        val (widthPx, heightPx) = getScreenSizePx()
        val (pkgName, nodes, summary) = extractUiTree(widthPx, heightPx)

        val screenshotB64 = if (includeScreenshot) {
            captureScreenshotBase64()
        } else {
            null
        }

        return ScreenSnapshot(
            packageName = pkgName,
            widthPx = widthPx,
            heightPx = heightPx,
            screenshotBase64 = screenshotB64,
            uiTreeSummary = summary,
            nodes = nodes
        )
    }

    private suspend fun captureScreenshotBase64(): String? {
        // Respect Android's ~1s minimum screenshot cadence when running in Fast mode
        val elapsed = System.currentTimeMillis() - lastScreenshotTimeMs
        if (elapsed in 0..950L) {
            delay(950L - elapsed)
        }

        val firstAttempt = takeSingleScreenshotBase64()
        if (firstAttempt != null) {
            lastScreenshotTimeMs = System.currentTimeMillis()
            return firstAttempt
        }

        // Retry once after a short backoff (handles ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT)
        delay(450L)
        val retry = takeSingleScreenshotBase64()
        if (retry != null) {
            lastScreenshotTimeMs = System.currentTimeMillis()
        }
        return retry
    }

    private suspend fun takeSingleScreenshotBase64(): String? = withTimeoutOrNull(5000L) {
        val rawBitmap = suspendCancellableCoroutine<Bitmap?> { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val hwBuffer = screenshot.hardwareBuffer
                            val colorSpace = screenshot.colorSpace
                            val bmp = try {
                                val wrapped = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                                wrapped?.copy(Bitmap.Config.ARGB_8888, false)?.also {
                                    wrapped.recycle()
                                }
                            } catch (_: Exception) {
                                null
                            } finally {
                                hwBuffer.close()
                            }
                            if (cont.isActive) cont.resume(bmp)
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        } ?: return@withTimeoutOrNull null

        withContext(Dispatchers.Default) {
            try {
                val maxWidth = 720
                val scaled = if (rawBitmap.width > maxWidth) {
                    val ratio = maxWidth.toFloat() / rawBitmap.width.toFloat()
                    val targetH = (rawBitmap.height * ratio).roundToInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(rawBitmap, maxWidth, targetH, true)
                } else {
                    rawBitmap
                }

                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
                if (scaled !== rawBitmap) scaled.recycle()
                rawBitmap.recycle()
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            } catch (_: Exception) {
                runCatching { rawBitmap.recycle() }
                null
            }
        }
    }

    private fun extractUiTree(widthPx: Int, heightPx: Int): Triple<String, List<UiNodeInfo>, String> {
        val activeRoot = findTargetWindowRoot() ?: return Triple("unknown", emptyList(), "")
        val pkgName = activeRoot.packageName?.toString().orEmpty().ifBlank { "unknown" }

        val collected = mutableListOf<UiNodeInfo>()
        var nextId = 1

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 24 || collected.size >= 90) return
            val nodePkg = node.packageName?.toString().orEmpty()
            if (nodePkg.startsWith(packageName)) return

            if (!node.isVisibleToUser) return

            val rect = Rect()
            node.getBoundsInScreen(rect)
            val validBounds = rect.width() > 6 && rect.height() > 6 &&
                rect.right > 0 && rect.bottom > 0 &&
                rect.left < widthPx && rect.top < heightPx

            val text = node.text?.toString()?.trim()?.replace("\n", " ").orEmpty()
            val desc = node.contentDescription?.toString()?.trim()?.replace("\n", " ").orEmpty()
            val resId = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            val cls = node.className?.toString()?.substringAfterLast('.').orEmpty()
            val interesting = node.isClickable || node.isEditable || node.isScrollable ||
                node.isCheckable || text.isNotEmpty() || desc.isNotEmpty()

            if (validBounds && interesting) {
                val l = (rect.left.coerceIn(0, widthPx) * 1000f / widthPx).roundToInt()
                val t = (rect.top.coerceIn(0, heightPx) * 1000f / heightPx).roundToInt()
                val r = (rect.right.coerceIn(0, widthPx) * 1000f / widthPx).roundToInt()
                val b = (rect.bottom.coerceIn(0, heightPx) * 1000f / heightPx).roundToInt()
                val cx = ((l + r) / 2).coerceIn(0, 1000)
                val cy = ((t + b) / 2).coerceIn(0, 1000)

                collected.add(
                    UiNodeInfo(
                        id = nextId++,
                        text = text.take(80),
                        contentDesc = desc.take(60),
                        className = cls,
                        resourceId = resId.take(40),
                        clickable = node.isClickable,
                        editable = node.isEditable,
                        scrollable = node.isScrollable,
                        checked = if (node.isCheckable) node.isChecked else null,
                        leftNorm = l,
                        topNorm = t,
                        rightNorm = r,
                        bottomNorm = b,
                        centerXNorm = cx,
                        centerYNorm = cy,
                        leftPx = rect.left,
                        topPx = rect.top,
                        rightPx = rect.right,
                        bottomPx = rect.bottom
                    )
                )
            }

            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                traverse(child, depth + 1)
            }
        }

        traverse(activeRoot, 0)

        val summary = buildString {
            for (n in collected) {
                append("[${n.id}] ${n.className}")
                if (n.text.isNotEmpty()) append(" \"${n.text}\"")
                if (n.contentDesc.isNotEmpty() && n.contentDesc != n.text) {
                    append(" desc=\"${n.contentDesc}\"")
                }
                val flags = buildList {
                    if (n.clickable) add("click")
                    if (n.editable) add("edit")
                    if (n.scrollable) add("scroll")
                    if (n.checked != null) add(if (n.checked) "checked" else "unchecked")
                }
                if (flags.isNotEmpty()) append(" (${flags.joinToString(",")})")
                append(" @(${n.centerXNorm},${n.centerYNorm}) [${n.leftNorm},${n.topNorm},${n.rightNorm},${n.bottomNorm}]")
                appendLine()
            }
        }

        return Triple(pkgName, collected, summary)
    }

    private fun findTargetWindowRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && !active.packageName?.toString().orEmpty().startsWith(packageName)) {
            return active
        }
        // If our overlay bar briefly held focus, pick the top-most non-Skydive application window
        return windows
            ?.filter { it.root != null }
            ?.sortedByDescending { it.layer }
            ?.firstOrNull { w ->
                val pkg = w.root?.packageName?.toString().orEmpty()
                pkg.isNotBlank() && !pkg.startsWith(packageName) &&
                    w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
            }?.root ?: active
    }

    override suspend fun executeAction(
        action: AgentAction,
        snapshot: ScreenSnapshot
    ): Pair<Boolean, String> {
        val (w, h) = snapshot.widthPx to snapshot.heightPx

        fun resolvePx(): Pair<Float, Float>? {
            action.elementId?.let { id ->
                snapshot.nodes.firstOrNull { it.id == id }?.let { node ->
                    return ((node.leftPx + node.rightPx) / 2f) to ((node.topPx + node.bottomPx) / 2f)
                }
            }
            val x = action.x
            val y = action.y
            if (x != null && y != null) {
                return (x / 1000f * w) to (y / 1000f * h)
            }
            return null
        }

        return when (action.type) {
            ActionType.TAP -> {
                val pt = resolvePx() ?: return false to "Missing tap target"
                val ok = performTapGesture(pt.first, pt.second, 70L)
                ok to "Tap (${pt.first.toInt()}, ${pt.second.toInt()})"
            }

            ActionType.DOUBLE_TAP -> {
                val pt = resolvePx() ?: return false to "Missing double-tap target"
                val ok1 = performTapGesture(pt.first, pt.second, 55L)
                delay(90L)
                val ok2 = performTapGesture(pt.first, pt.second, 55L)
                (ok1 && ok2) to "Double-tap (${pt.first.toInt()}, ${pt.second.toInt()})"
            }

            ActionType.LONG_PRESS -> {
                val pt = resolvePx() ?: return false to "Missing long-press target"
                val ok = performTapGesture(pt.first, pt.second, action.durationMs ?: 650L)
                ok to "Long-press (${pt.first.toInt()}, ${pt.second.toInt()})"
            }

            ActionType.TYPE -> {
                val inputText = action.text.orEmpty()
                val pt = resolvePx()
                if (pt != null) {
                    performTapGesture(pt.first, pt.second, 60L)
                    delay(260L)
                }
                val typed = setTextOnFocusedOrEditableNode(inputText, action.pressEnter)
                typed to "Type \"$inputText\""
            }

            ActionType.SWIPE -> {
                val x1 = (action.x ?: 500) / 1000f * w
                val y1 = (action.y ?: 750) / 1000f * h
                val x2 = (action.x2 ?: 500) / 1000f * w
                val y2 = (action.y2 ?: 250) / 1000f * h
                val ok = performSwipeGesture(x1, y1, x2, y2, action.durationMs ?: 320L)
                ok to "Swipe (${action.x},${action.y}) -> (${action.x2},${action.y2})"
            }

            ActionType.SCROLL -> {
                val dir = (action.direction ?: "down").lowercase()
                val (sx, sy, ex, ey) = when (dir) {
                    "up" -> listOf(w * 0.5f, h * 0.30f, w * 0.5f, h * 0.78f)
                    "left" -> listOf(w * 0.80f, h * 0.5f, w * 0.20f, h * 0.5f)
                    "right" -> listOf(w * 0.20f, h * 0.5f, w * 0.80f, h * 0.5f)
                    else -> listOf(w * 0.5f, h * 0.78f, w * 0.5f, h * 0.28f)
                }
                val ok = performSwipeGesture(sx, sy, ex, ey, 340L)
                ok to "Scroll $dir"
            }

            ActionType.BACK -> performGlobalAction(GLOBAL_ACTION_BACK) to "Back"
            ActionType.HOME -> performGlobalAction(GLOBAL_ACTION_HOME) to "Home"
            ActionType.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS) to "Recents"
            ActionType.NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) to "Notifications"

            ActionType.OPEN_APP -> {
                val query = action.appName.orEmpty().trim()
                val launched = launchAppByName(query)
                launched to "Open app \"$query\""
            }

            ActionType.WAIT -> {
                val ms = (action.durationMs ?: 1000L).coerceIn(200L, 4000L)
                delay(ms)
                true to "Waited ${ms}ms"
            }

            ActionType.ANNOTATE, ActionType.ASK_USER, ActionType.DONE -> true to action.type.wireName
        }
    }

    private suspend fun performTapGesture(x: Float, y: Float, durationMs: Long): Boolean =
        suspendCancellableCoroutine { cont ->
            val path = Path().apply { moveTo(x.coerceAtLeast(1f), y.coerceAtLeast(1f)) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(30L, 2000L))
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) cont.resume(false)
        }

    private suspend fun performSwipeGesture(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long
    ): Boolean = suspendCancellableCoroutine { cont ->
        val path = Path().apply {
            moveTo(x1.coerceAtLeast(1f), y1.coerceAtLeast(1f))
            lineTo(x2.coerceAtLeast(1f), y2.coerceAtLeast(1f))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(120L, 1800L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null
        )
        if (!dispatched && cont.isActive) cont.resume(false)
    }

    private fun setTextOnFocusedOrEditableNode(text: String, pressEnter: Boolean): Boolean {
        val root = findTargetWindowRoot() ?: return false
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditable(root)
            ?: return false

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (ok && pressEnter) {
            target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return ok
    }

    /**
     * Typless lossless text insertion (UR FR-07):
     * Inserts polished text right at the cursor (or replaces highlighted selection) via ACTION_PASTE
     * while backing up and restoring the user's previous clipboard content.
     * Falls back to ACTION_SET_TEXT append, or copies to clipboard if no editable box exists.
     */
    override suspend fun insertTextAtCursor(text: String, pressEnter: Boolean): Pair<Boolean, String> {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val root = findTargetWindowRoot()
        val target = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: root?.let { findFirstEditable(it) }

        if (target == null) {
            withContext(Dispatchers.Main) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Typless", text))
            }
            return false to "找不到輸入框，已複製到剪貼簿"
        }

        // 1. Try clipboard-preserving ACTION_PASTE so existing text and cursor position stay intact
        val previousClip: ClipData? = withContext(Dispatchers.Main) {
            runCatching { clipboard.primaryClip }.getOrNull()
        }

        val pasted = withContext(Dispatchers.Main) {
            runCatching {
                clipboard.setPrimaryClip(ClipData.newPlainText("Typless", text))
                target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }.getOrDefault(false)
        }

        if (pasted) {
            if (pressEnter) {
                delay(120L)
                withContext(Dispatchers.Main) {
                    target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }
            }
            // Restore original clipboard cleanly after target app reads paste
            delay(260L)
            if (previousClip != null) {
                withContext(Dispatchers.Main) {
                    runCatching { clipboard.setPrimaryClip(previousClip) }
                }
            }
            return true to "pasted"
        }

        // 2. Fallback: ACTION_SET_TEXT appending to existing content if any
        val setOk = withContext(Dispatchers.Main) {
            val existing = target.text?.toString().orEmpty()
            val hint = target.hintText?.toString().orEmpty()
            val cleanExisting = if (existing == hint) "" else existing
            val merged = if (cleanExisting.isBlank()) text else "$cleanExisting$text"
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, merged)
            }
            val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (ok && pressEnter) {
                target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
            ok
        }

        if (previousClip != null && setOk) {
            withContext(Dispatchers.Main) {
                runCatching { clipboard.setPrimaryClip(previousClip) }
            }
        }

        return if (setOk) true to "set_text" else false to "無法寫入目標欄位（已複製到剪貼簿）"
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun launchAppByName(query: String): Boolean {
        if (query.isBlank()) return false
        val pm = packageManager
        val qLower = query.lowercase()

        // Direct package name match first
        pm.getLaunchIntentForPackage(query)?.let { intent ->
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            return true
        }

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)

        val exact = apps.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase()
            label == qLower || info.activityInfo.packageName.lowercase() == qLower
        }
        val fuzzy = exact ?: apps.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase()
            label.contains(qLower) || qLower.contains(label) ||
                info.activityInfo.packageName.lowercase().contains(qLower)
        }

        val targetPkg = fuzzy?.activityInfo?.packageName ?: return false
        val launch = pm.getLaunchIntentForPackage(targetPkg) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        return true
    }

    private fun getScreenSizePx(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val bounds = wm.currentWindowMetrics.bounds
        if (bounds.width() > 0 && bounds.height() > 0) {
            return bounds.width() to bounds.height()
        }
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        return metrics.widthPixels.coerceAtLeast(1080) to metrics.heightPixels.coerceAtLeast(1920)
    }

    companion object {
        @Volatile
        var instance: SkydiveAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    }
}
